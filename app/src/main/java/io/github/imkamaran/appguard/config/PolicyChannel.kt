package io.github.imkamaran.appguard.config

import android.content.Context
import io.github.imkamaran.appguard.BuildConfig
import io.github.imkamaran.appguard.apps.RootShell
import io.github.imkamaran.appguard.policy.ConfigState
import io.github.imkamaran.appguard.policy.PolicySchema

/**
 * Hands each package its own policy file instead of one file that carries every policy.
 *
 * The framework's preference backend is a directory that every process in the module's scope can
 * read, so a single file there exposes all records — measured: an app in scope could read
 * `policies.xml` and see every policy, seeds and client ports included. This channel writes one
 * file per package and asks root to make it readable by that application's UID only, which is the
 * access check the backend itself does not provide.
 *
 * A publication failure is reported without writing policies to a shared file.
 */
class PolicyChannel(private val context: Context) {
    private val module = BuildConfig.APPLICATION_ID
    data class Status(
        /** Per-package files with per-UID ownership are in place. */
        val perApp: Boolean = false,
        val published: Int = 0,
        val error: String? = null,
    )

    /**
     * Writes the current configuration and returns what actually happened. Blocking: root calls.
     */
    suspend fun publish(config: ConfigState): Status {
        val dir = prefsDir() ?: return Status(error = "The module preference directory was not found; old shared policies could not be removed")
        val legacy = PolicySchema.PREFS_NAME
        val cleanup = RootShell.run("rm -f -- '$dir/$legacy.xml' '$dir/$legacy.xml.bak'")
        if (cleanup.isFailure) return Status(error = "Could not remove the old shared policy file")
        val listing = RootShell.run("for file in '$dir'/p_*.xml; do [ ! -e \"\$file\" ] && [ ! -L \"\$file\" ] || printf '%s\\n' \"\${file##*/}\"; done")
        val previous = listing.getOrNull()?.lineSequence()
            ?.filter { it.endsWith(".xml") }?.map { it.removeSuffix(".xml") }
            ?.filter(PolicySchema::isAppPrefsName)?.toSet()
            ?: return Status(error = "Could not list existing policy files")
        val owners = config.policies.keys.mapNotNull { name -> uidOf(name)?.let { name to it } }.toMap()
        val obsolete = previous - owners.keys.map(PolicySchema::appPrefsName).toSet()
        for (fileName in obsolete) {
            val removed = RootShell.run("rm -f -- '$dir/$fileName.xml'")
            if (removed.isFailure) return Status(error = "Could not remove obsolete policy file: $fileName")
        }
        for ((name, uid) in owners) {
            val policy = config.policies.getValue(name)
            val target = "$dir/${PolicySchema.appPrefsName(name)}.xml"
            val write = writeFile(target, uid, xml(config, name, policy))
            if (write.isFailure) {
                return Status(
                    perApp = false,
                    error = "Could not write the policy of $name: ${write.exceptionOrNull()?.message}",
                )
            }
        }
        return Status(perApp = true, published = owners.size)
    }

    private suspend fun prefsDir(): String? {
        val listing = RootShell.run("ls -d /data/misc/*/prefs/$module 2>/dev/null").getOrNull().orEmpty()
        val expected = Regex("/data/misc/[A-Za-z0-9._-]+/prefs/${Regex.escape(module)}")
        return listing.lineSequence().map { it.trim() }.filter(expected::matches).singleOrNull()
    }

    private fun uidOf(packageName: String): Int? = try {
        val pm = context.packageManager
        val uid = pm.getApplicationInfo(packageName, 0).uid
        uid.takeIf { pm.getPackagesForUid(uid)?.singleOrNull() == packageName }
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        null
    }

    private fun xml(config: ConfigState, packageName: String, policy: io.github.imkamaran.appguard.policy.AppPolicy): String {
        val global = PolicySchema.encodeGlobal(config.global).escape()
        val record = PolicySchema.encodePolicy(policy).escape()
        return "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n" +
            "<map>\n" +
            "    <int name=\"${PolicySchema.KEY_SCHEMA}\" value=\"${PolicySchema.SCHEMA_VERSION}\" />\n" +
            "    <string name=\"${PolicySchema.KEY_GLOBAL}\">$global</string>\n" +
            "    <string name=\"${PolicySchema.policyKey(packageName)}\">$record</string>\n" +
            "</map>\n"
    }

    private suspend fun writeFile(path: String, uid: Int, content: String): Result<Unit> {
        val encoded = android.util.Base64.encodeToString(content.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        // Never expose a new record under the permissions or ownership of the previous file.
        return RootShell.run("umask 077; tmp=\$(mktemp '$path.XXXXXX') || exit 1; " +
            "trap 'rm -f -- \"\$tmp\"' EXIT; " +
            "printf '%s' '$encoded' | base64 -d > \"\$tmp\" && " +
            "chmod 0400 \"\$tmp\" && chcon u:object_r:xposed_data:s0 \"\$tmp\" && " +
            "chown $uid:$uid \"\$tmp\" && mv -fT -- \"\$tmp\" '$path'").map { }
    }

    private fun String.escape(): String = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

}
