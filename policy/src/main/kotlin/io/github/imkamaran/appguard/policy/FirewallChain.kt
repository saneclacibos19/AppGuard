package io.github.imkamaran.appguard.policy

/**
 * Names of the firewall chains this installation owns.
 *
 * The kernel namespace is shared, so a chain cannot be named by the target UID alone: the preview
 * and the release build would compute the same name, each would consider it its own, and removing
 * a policy in one build would disarm the other. The name therefore carries a tag derived from the
 * installing application id, and [uidOf] accepts both the tagged form and the legacy `AGVPN_<uid>`
 * chains written before the tag existed.
 */
object FirewallChain {
    const val PREFIX = "AGVPN_"

    /** Stable short tag for one installation, e.g. "9f3a1c". */
    fun tag(applicationId: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(applicationId.toByteArray(Charsets.UTF_8))
        return digest.take(3).joinToString("") { "%02x".format(it) }
    }

    fun name(tag: String, uid: Int): String = "$PREFIX${tag}_$uid"

    /** The target UID encoded in [chain], or null when the name is not one of ours at all. */
    fun uidOf(chain: String): Int? {
        if (!chain.startsWith(PREFIX)) return null
        val rest = chain.removePrefix(PREFIX)
        return rest.substringAfterLast('_').toIntOrNull()
    }

    /** True for a chain written before chain names carried an installation tag. */
    fun isLegacy(chain: String): Boolean = chain.startsWith(PREFIX) && chain.removePrefix(PREFIX).all { it.isDigit() }
}
