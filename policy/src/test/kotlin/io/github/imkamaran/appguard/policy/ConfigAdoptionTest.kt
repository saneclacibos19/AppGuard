package io.github.imkamaran.appguard.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigAdoptionTest {
    private fun policy(name: String) = AppPolicy(name, enabled = true)

    @Test
    fun aNewerSchemaIsNotAdopted() {
        assertThrows(IllegalArgumentException::class.java) {
            PolicySchema.adopt(ConfigState(schema = PolicySchema.SCHEMA_VERSION + 1))
        }
    }

    @Test
    fun recordsThatCannotBelongToAppGuardAreDropped() {
        val adopted = PolicySchema.adopt(
            ConfigState(
                policies = linkedMapOf(
                    "com.example.a" to policy("com.example.a"),
                    "com.example.b" to policy("com.example.c"),
                    "com.android.systemui" to policy("com.android.systemui"),
                    "bad name" to policy("bad name"),
                ),
            ),
        )
        assertEquals(setOf("com.example.a"), adopted.policies.keys)
    }

    @Test
    fun aBackupIsAdoptedWhole() {
        val config = ConfigState(
            global = GlobalSettings(masterEnabled = false, auditLevel = AuditLevel.OFF),
            policies = mapOf("com.example.a" to policy("com.example.a").copy(clipboard = ClipboardPolicy(Mode.RESTRICT))),
            ui = UiSettings(theme = ThemeMode.DARK),
        )
        val adopted = PolicySchema.adopt(config)
        assertEquals(false, adopted.global.masterEnabled)
        assertEquals(AuditLevel.OFF, adopted.global.auditLevel)
        assertEquals(Mode.RESTRICT, adopted.policies.getValue("com.example.a").clipboard.mode)
        assertEquals(ThemeMode.DARK, adopted.ui.theme)
        assertEquals(PolicySchema.SCHEMA_VERSION, adopted.schema)
    }

    @Test
    fun aCorruptGlobalIsSanitizedNotDropped() {
        val adopted = PolicySchema.adopt(ConfigState(global = GlobalSettings(maxEvents = Int.MAX_VALUE, retentionDays = 10_000)))
        assertTrue(adopted.global.maxEvents <= GlobalSettings.MAX_MAX_EVENTS)
        assertTrue(adopted.global.retentionDays <= GlobalSettings.MAX_RETENTION_DAYS)
    }

    @Test
    fun builtInTemplatesAreNotAdopted() {
        val adopted = PolicySchema.adopt(
            ConfigState(
                templates = listOf(
                    PolicyTemplate(id = "mine", name = "Mine", builtIn = false),
                    PolicyTemplate(id = "builtin", name = "Built in", builtIn = true),
                ),
            ),
        )
        assertEquals(listOf("mine"), adopted.templates.map { it.id })
        assertNull(adopted.templates.firstOrNull { it.builtIn })
    }
}
