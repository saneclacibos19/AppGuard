package io.github.imkamaran.appguard.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirewallChainTest {
    @Test
    fun theTwoBuildsGetDifferentTags() {
        val preview = FirewallChain.tag("io.github.imkamaran.appguard.preview")
        val release = FirewallChain.tag("io.github.imkamaran.appguard")
        assertNotEquals(preview, release)
        assertEquals(6, preview.length)
        assertEquals(preview, FirewallChain.tag("io.github.imkamaran.appguard.preview"))
    }

    @Test
    fun aChainCarriesItsInstallationAndItsUid() {
        val tag = FirewallChain.tag("io.github.imkamaran.appguard.preview")
        val chain = FirewallChain.name(tag, 10342)
        assertTrue(chain.startsWith("AGVPN_${tag}_"))
        assertEquals(10342, FirewallChain.uidOf(chain))
        assertFalse(FirewallChain.isLegacy(chain))
    }

    @Test
    fun aLegacyChainStillYieldsItsUid() {
        assertEquals(10342, FirewallChain.uidOf("AGVPN_10342"))
        assertTrue(FirewallChain.isLegacy("AGVPN_10342"))
        assertNull(FirewallChain.uidOf("SOMETHING_ELSE"))
        assertNull(FirewallChain.uidOf("AGVPN_notanumber"))
    }

    @Test
    fun twoInstallationsNeverComputeTheSameName() {
        val a = FirewallChain.name(FirewallChain.tag("io.github.imkamaran.appguard.preview"), 10342)
        val b = FirewallChain.name(FirewallChain.tag("io.github.imkamaran.appguard"), 10342)
        assertNotEquals(a, b)
    }
}
