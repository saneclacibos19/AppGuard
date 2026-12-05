package io.github.imkamaran.appguard.config

import io.github.imkamaran.appguard.policy.AppPolicy
import io.github.imkamaran.appguard.policy.ConfigState
import org.junit.Assert.assertEquals
import org.junit.Test

class ScopeSyncTest {
    @Test
    fun scopeCoversExactlyTheEnabledPolicies() {
        val config = ConfigState(
            policies = mapOf(
                "com.example.on" to AppPolicy("com.example.on", enabled = true),
                "com.example.off" to AppPolicy("com.example.off", enabled = false),
                "com.example.alsoOn" to AppPolicy("com.example.alsoOn", enabled = true),
            ),
        )
        assertEquals(listOf("com.example.alsoOn", "com.example.on"), ScopeSync.targets(config))
        assertEquals(emptyList<String>(), ScopeSync.targets(ConfigState()))
    }
}
