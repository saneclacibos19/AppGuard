package io.github.imkamaran.appguard.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirewallOwnershipTest {
    @Test
    fun ownChainsWithoutAConfigEntryAreRemoved() {
        val record = FirewallOwnership(listOf("AGVPN_10339", "AGVPN_10342"))
        val decision = record.decide(installed = setOf("AGVPN_10339", "AGVPN_10342"), desired = setOf("AGVPN_10339"))
        assertEquals(setOf("AGVPN_10339"), decision.apply)
        assertEquals(setOf("AGVPN_10342"), decision.remove)
        assertEquals(emptySet<String>(), decision.unknown)
        assertEquals(listOf("AGVPN_10339"), decision.chains)
        assertTrue(decision.touchesKernel)
    }

    @Test
    fun aChainFromAnotherInstallationIsNotTouched() {
        val record = FirewallOwnership(listOf("AGVPN_10339"))
        // 10350 belongs to another build (preview vs release) or to rules made by hand.
        val decision = record.decide(installed = setOf("AGVPN_10339", "AGVPN_10350"), desired = setOf("AGVPN_10340"))
        // Our own stale chain goes, the other installation's stays, and only the new one is recorded.
        assertEquals(setOf("AGVPN_10339"), decision.remove)
        assertEquals(setOf("AGVPN_10350"), decision.unknown)
        assertEquals(listOf("AGVPN_10340"), decision.chains)
    }

    @Test
    fun nothingInstalledAndNothingDesiredTouchesNothing() {
        val decision = FirewallOwnership().decide(installed = emptySet(), desired = emptySet())
        assertFalse(decision.touchesKernel)
        assertEquals(emptyList<String>(), decision.chains)
    }

    @Test
    fun anOwnedChainThatVanishedIsJustDropped() {
        val record = FirewallOwnership(listOf("AGVPN_10339"))
        val decision = record.decide(installed = emptySet(), desired = emptySet())
        assertEquals(emptySet<String>(), decision.remove)
        assertEquals(emptyList<String>(), decision.chains)
        assertFalse(decision.touchesKernel)
    }

    @Test
    fun anUnownedInstalledChainIsNotClaimedEvenIfDesired() {
        val existing = "AGVPN_aabbccdd_10339"
        val new = "AGVPN_aabbccdd_10340"
        val decision = FirewallOwnership().decide(installed = setOf(existing), desired = setOf(existing, new))
        assertEquals(setOf(new), decision.apply)
        assertEquals(setOf(existing), decision.unknown)
        assertEquals(emptySet<String>(), decision.remove)
        assertEquals(listOf(new), decision.chains)
    }

    @Test
    fun newlyDesiredChainsAreRecorded() {
        val decision = FirewallOwnership().decide(installed = emptySet(), desired = setOf("AGVPN_10339"))
        assertEquals(setOf("AGVPN_10339"), decision.apply)
        assertEquals(listOf("AGVPN_10339"), decision.chains)
    }
}
