package io.github.imkamaran.appguard.hook

import android.content.ContentProviderClient
import android.content.ContentResolver
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.ContactSources
import io.github.imkamaran.appguard.policy.EffectivePolicy
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.Outcome

/**
 * Contacts, call log and calendar reads. Apps reach these providers two ways - ContentResolver.query,
 * and a ContentProviderClient they acquire and keep - so both are hooked. They share one depth
 * family: a resolver call that delegates to a client is decided and audited once, not twice.
 *
 * A restricted query is answered with an empty cursor that has the columns the app asked for, so
 * code that looks up column indexes keeps working.
 *
 * When the app passes no projection the columns are unknown up front: the real query runs, only
 * its column names are kept and the cursor is closed before the app can read a row.
 *
 * Known limit: with an explicit projection the provider is never asked, so a denied permission or a
 * provider error reaches a restricted app as an empty result instead of the original exception.
 */
internal object ContactsHooks {
    private val depth = ThreadLocal<IntArray>()
    private val WATCHED: Set<String> = ContactSources.authoritiesOf(ContactSources.ALL.map { it.id }.toSet())
    private const val KEY_EMPTY_AFTER = "appguard.contacts.empty"

    fun install(rt: HookRuntime): String {
        val query = Query(rt)
        val resolver = hookAllDeclared(ContentResolver::class.java, "query", query)
        check(resolver > 0) { "ContentResolver.query not found" }
        // Best effort: a runtime without the public client class still has the resolver path.
        val client = try {
            hookAllDeclared(ContentProviderClient::class.java, "query", query)
        } catch (t: Throwable) {
            HookLog.w("ContentProviderClient.query not hookable", t)
            0
        }
        return "ContentResolver.query overloads: $resolver; ContentProviderClient.query overloads: $client"
    }

    private class Query(rt: HookRuntime) : GuardedHook(rt, Feature.CONTACTS, depth) {
        override fun before(param: MethodHookParam, policy: EffectivePolicy) {
            val authority = (param.args.getOrNull(0) as? Uri)?.authority ?: return
            if (authority !in WATCHED) return
            val api = "${param.method.declaringClass.simpleName}.query($authority)"
            if (policy.contacts != Mode.RESTRICT || authority !in policy.restrictedContactAuthorities) {
                runtime.record(policy, Category.CONTACTS, api, policy.contacts, AuditAction.OBSERVED, Outcome.SUCCEEDED, "passed through")
                return
            }
            @Suppress("UNCHECKED_CAST")
            val projection = param.args.getOrNull(1) as? Array<String>
            if (projection != null) {
                param.result = MatrixCursor(projection)
                runtime.record(policy, Category.CONTACTS, api, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED, "returned no rows")
            } else {
                param.setObjectExtra(KEY_EMPTY_AFTER, api)
            }
        }

        override fun after(param: MethodHookParam, policy: EffectivePolicy) {
            val api = param.getObjectExtra(KEY_EMPTY_AFTER) as? String ?: return
            val cursor = param.result as? Cursor ?: return
            val columns = cursor.columnNames
            cursor.close()
            param.result = MatrixCursor(columns)
            runtime.record(policy, Category.CONTACTS, api, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED, "returned no rows")
        }
    }
}
