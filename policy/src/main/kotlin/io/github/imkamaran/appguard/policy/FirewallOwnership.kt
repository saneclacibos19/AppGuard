package io.github.imkamaran.appguard.policy

import kotlinx.serialization.Serializable

/**
 * Which firewall chains this installation applied. The chains live in the kernel and are named by
 * UID, so two AppGuard builds (preview and release) can both own some of them; without a record a
 * reconcile pass cannot tell "mine, no longer wanted" from "another installation's, keep".
 *
 * Only chains written here are ever removed. A chain found in the kernel but missing from this
 * record is reported as unknown and left alone: deleting it could disarm another installation or
 * rules the user made by hand.
 */
@Serializable
data class FirewallOwnership(val chains: List<String> = emptyList()) {
    fun decide(installed: Set<String>, desired: Set<String>): FirewallDecision {
        val owned = chains.toSet()
        val remove = owned.intersect(installed) - desired
        val unknown = installed - owned
        val apply = desired - unknown
        // A chain that no longer exists is dropped from the record instead of being remembered forever.
        val keep = ((owned - remove) intersect installed) + apply
        return FirewallDecision(apply = apply, remove = remove, unknown = unknown, chains = keep.sorted())
    }
}

data class FirewallDecision(
    /** Chains that must exist with the endpoints of the current configuration. */
    val apply: Set<String>,
    /** Chains this installation owns and no longer needs. */
    val remove: Set<String>,
    /** Chains nobody here claims: reported, never deleted. */
    val unknown: Set<String>,
    /** What the record must say after the pass. */
    val chains: List<String>,
) {
    val touchesKernel: Boolean get() = apply.isNotEmpty() || remove.isNotEmpty()
}
