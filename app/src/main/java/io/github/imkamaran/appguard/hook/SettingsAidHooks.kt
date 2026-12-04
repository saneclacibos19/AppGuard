package io.github.imkamaran.appguard.hook

import android.content.ContentResolver
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import de.robv.android.xposed.XC_MethodHook
import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.EffectivePolicy
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.Outcome

/**
 * The same secure setting through every path an app can take.
 *
 * `Settings.Secure.getString` is only one of them: the settings provider is a public
 * ContentProvider, so an app can read `content://settings/secure/android_id` directly, query the
 * secure table with `name=?`, pass a Bundle, use `ContentResolver.call` with `GET_secure`, or hold
 * a provider client. All of those reached the real value while only the getter was simulated.
 *
 * The value is replaced after the real read, and only for rows that carry `name=android_id` (or for
 * the address URI of that one key): the selection string is never parsed, so a query for another
 * key, another table or another user is left exactly as the platform answered it.
 */
internal object SettingsAidHooks {
    private const val AUTHORITY = "settings"
    private const val SECURE = "secure"
    private const val NAME = "name"
    private const val VALUE = "value"
    private const val GET_SECURE = "GET_secure"
    private val depth = ThreadLocal<IntArray>()

    fun install(rt: HookRuntime): String {
        val counts = linkedMapOf(
            "call" to hookAllDeclared(ContentResolver::class.java, "call", Call(rt)),
            "query" to hookAllDeclared(ContentResolver::class.java, "query", Query(rt)),
        )
        counts["providerClient"] = hookAllDeclared(android.content.ContentProviderClient::class.java, "query", ClientQuery(rt))
        // A call that changes a query is a query; nothing else is touched.
        return "settings provider: " + counts.entries.joinToString { "${it.key}=${it.value}" }
    }

    /** `ContentResolver.call(Uri, method, arg, extras)` — how `Settings.Secure.getString` reads. */
    private class Call(rt: HookRuntime) : GuardedHook(rt, Feature.ANDROID_ID) {
        override fun before(param: MethodHookParam, policy: EffectivePolicy) {
            if (policy.androidId != Mode.SIMULATE) return
            val synthetic = policy.syntheticAndroidId ?: return
            val uri = param.args.getOrNull(0) as? Uri ?: return
            if (uri.authority != AUTHORITY) return
            if (param.args.getOrNull(1) != GET_SECURE) return
            if (param.args.getOrNull(2) != android.provider.Settings.Secure.ANDROID_ID) return
            param.result = Bundle().apply { putString(VALUE, synthetic) }
            runtime.record(policy, Category.IDENTIFIERS, "ContentResolver.call(GET_secure)", Mode.SIMULATE, AuditAction.SIMULATED, Outcome.SUCCEEDED, "android_id")
        }
    }

    private class Query(rt: HookRuntime) : GuardedHook(rt, Feature.ANDROID_ID, depth) {
        override val hasAfter = true

        override fun before(param: MethodHookParam, policy: EffectivePolicy) {
            // The rewrite happens after the real query; the pre-filter only rejects other authorities.
            if (policy.androidId != Mode.SIMULATE) return
            if ((param.args.getOrNull(0) as? Uri)?.authority != AUTHORITY) param.setObjectExtra(KEY_SKIP, true)
        }

        override fun after(param: MethodHookParam, policy: EffectivePolicy) {
            if (param.getObjectExtra(KEY_SKIP) == true) return
            if (policy.androidId != Mode.SIMULATE || param.hasThrowable()) return
            val uri = param.args.getOrNull(0) as? Uri ?: return
            val rewrite = rewrite(uri, selectionOf(param), param.result as? Cursor, policy)
            if (rewrite.changed) {
                param.result = rewrite.cursor
                runtime.record(policy, Category.IDENTIFIERS, "ContentResolver.query(settings)", Mode.SIMULATE, AuditAction.SIMULATED, Outcome.SUCCEEDED, "android_id")
            }
        }
    }

    private class ClientQuery(rt: HookRuntime) : GuardedHook(rt, Feature.ANDROID_ID) {
        override val hasAfter = true

        override fun before(param: MethodHookParam, policy: EffectivePolicy) {
            if (policy.androidId != Mode.SIMULATE) return
            if ((param.args.getOrNull(0) as? Uri)?.authority != AUTHORITY) param.setObjectExtra(KEY_SKIP, true)
        }

        override fun after(param: MethodHookParam, policy: EffectivePolicy) {
            if (param.getObjectExtra(KEY_SKIP) == true) return
            if (policy.androidId != Mode.SIMULATE || param.hasThrowable()) return
            val uri = param.args.getOrNull(0) as? Uri ?: return
            val rewrite = rewrite(uri, selectionOf(param), param.result as? Cursor, policy)
            if (rewrite.changed) {
                param.result = rewrite.cursor
                runtime.record(policy, Category.IDENTIFIERS, "ContentProviderClient.query(settings)", Mode.SIMULATE, AuditAction.SIMULATED, Outcome.SUCCEEDED, "android_id")
            }
        }
    }

    private const val KEY_SKIP = "appguard.settings.skip"

    /**
     * Returns the original cursor when nothing matched, otherwise a copy with the android_id value
     * replaced in the matching rows only. The copy keeps the column names, the order, every other
     * value and its type; the original is closed.
     */
    private data class Rewrite(val cursor: Cursor?, val changed: Boolean)

    /** The selection and its arguments, from the legacy slots or from a Bundle. */
    private fun selectionOf(param: XC_MethodHook.MethodHookParam): Pair<String?, List<String>?> {
        if (param.args.size <= 2) return null to null
        return when (val selection = param.args.getOrNull(2)) {
            is Bundle -> selection.getString(ContentResolver.QUERY_ARG_SQL_SELECTION) to
                selection.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS)?.toList()
            is String -> selection to (param.args.getOrNull(3) as? Array<*>)?.mapNotNull { it as? String }
            else -> null to null
        }
    }

    /**
     * A query without the name column can still be about this one key: the provider's documented
     * filter is `name=?` with the key as its argument. Only that exact shape counts — an arbitrary
     * SQL selection is never interpreted, and anything else is left alone.
     */
    private fun namesTheKey(selection: String?, args: List<String>?): Boolean {
        if (selection == null || args == null) return false
        if (!selection.trim().replace(" ", "").equals("name=?", ignoreCase = true)) return false
        return args.firstOrNull() == android.provider.Settings.Secure.ANDROID_ID
    }

    private fun rewrite(uri: Uri, selection: Pair<String?, List<String>?>, cursor: Cursor?, policy: EffectivePolicy): Rewrite {
        if (cursor == null) return Rewrite(null, false)
        val synthetic = policy.syntheticAndroidId ?: return Rewrite(cursor, false)
        val addressOfKey = uri.pathSegments.let { it.size == 2 && it[0] == SECURE && it[1] == android.provider.Settings.Secure.ANDROID_ID }
        val valueIndex = cursor.getColumnIndex(VALUE)
        if (valueIndex < 0) return Rewrite(cursor, false)
        val nameIndex = cursor.getColumnIndex(NAME)
        val keyIsFiltered = namesTheKey(selection.first, selection.second)
        if (!addressOfKey && !keyIsFiltered && nameIndex < 0) return Rewrite(cursor, false)
        val names = cursor.columnNames
        val copy = MatrixCursor(names, cursor.count)
        var changed = false
        try {
            while (cursor.moveToNext()) {
                val row = arrayOfNulls<Any?>(names.size)
                for (i in names.indices) row[i] = valueAt(cursor, i)
                val isKey = addressOfKey || keyIsFiltered ||
                    (nameIndex >= 0 && cursor.getString(nameIndex) == android.provider.Settings.Secure.ANDROID_ID)
                if (isKey) {
                    row[valueIndex] = synthetic
                    changed = true
                }
                copy.addRow(row)
            }
        } finally {
            runCatching { cursor.close() }
        }
        return if (changed) Rewrite(copy, true) else Rewrite(cursor, false)
    }

    private fun valueAt(cursor: Cursor, index: Int): Any? = when (cursor.getType(index)) {
        Cursor.FIELD_TYPE_NULL -> null
        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
        Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
        Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(index)
        else -> cursor.getString(index)
    }
}
