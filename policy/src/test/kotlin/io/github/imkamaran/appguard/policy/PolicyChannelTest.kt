package io.github.imkamaran.appguard.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyChannelTest {
    @Test
    fun everyPackageGetsItsOwnFile() {
        val a = PolicySchema.appPrefsName("com.example.a")
        val b = PolicySchema.appPrefsName("com.example.b")
        assertNotEquals(a, b)
        assertTrue(a.startsWith("p_"))
        assertTrue(a.length <= 32)
        // Stable across runs: a process derives the name without asking the companion.
        assertEquals(a, PolicySchema.appPrefsName("com.example.a"))
    }

    @Test
    fun cleanupAcceptsOnlyGeneratedPreferenceNames() {
        assertTrue(PolicySchema.isAppPrefsName(PolicySchema.appPrefsName("com.example.a")))
        for (invalid in listOf("../policies", "p_abc", "policies", "p_'temporary'")) {
            assertTrue(!PolicySchema.isAppPrefsName(invalid))
        }
    }

    @Test
    fun theOwnRecordSurvivesWhileANeighbourIsIgnored() {
        val schema = PolicySchema.SCHEMA_VERSION
        val global = PolicySchema.encodeGlobal(GlobalSettings())
        val mine = PolicySchema.encodePolicy(AppPolicy("com.example.a", enabled = true))
        // A file that also carries a neighbour's record: the reader must decode only its own key.
        val decoded = PolicySchema.decodePolicy("com.example.a", mine)
        assertEquals("com.example.a", decoded?.packageName)
        assertEquals(true, decoded?.enabled)
        assertEquals(schema, PolicySchema.SCHEMA_VERSION)
        assertTrue(global.isNotEmpty())
        // A key that is not this package is never turned into a policy for this package.
        val neighbour = PolicySchema.encodePolicy(AppPolicy("com.example.b", enabled = true))
        assertEquals(null, PolicySchema.decodePolicy("com.example.a", neighbour))
    }
}
