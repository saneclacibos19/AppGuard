package io.github.imkamaran.appguard.policy

import org.junit.Assert.assertEquals
import org.junit.Test

class AuditRevisionTest {
    @Test
    fun aBatchKeepsTheAppliedRevision() {
        val event = AuditEvent(
            timestamp = 1L, packageName = "com.example.a", pid = 7, category = Category.SYSTEM,
            api = "hook:ANDROID_ID", policy = Mode.ALLOW, action = AuditAction.HOOK_INSTALLED,
            outcome = Outcome.SUCCEEDED, detail = "hooked", revision = 42L,
        )
        val decoded = AuditCodec.decodeBatch(AuditCodec.encodeBatch(listOf(event))).single()
        assertEquals(42L, decoded.revision)
        assertEquals("hook:ANDROID_ID", decoded.api)
    }

    @Test
    fun anOldBatchWithoutRevisionStillDecodes() {
        val legacy = """[{"timestamp":1,"packageName":"com.example.a","pid":7,"category":"SYSTEM","api":"hook:X","policy":"ALLOW","action":"HOOK_INSTALLED","outcome":"SUCCEEDED","detail":"hooked","count":1}]"""
        val decoded = AuditCodec.decodeBatch(legacy).single()
        assertEquals(0L, decoded.revision)
    }
}
