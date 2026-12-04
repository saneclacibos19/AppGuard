package io.github.imkamaran.appguard.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemDenialTest {
    private val dumpsys = """
        requested permissions:
          android.permission.READ_CONTACTS
          android.permission.ACCESS_FINE_LOCATION
          android.permission.ACCESS_COARSE_LOCATION
        install permissions:
          android.permission.INTERNET: granted=true
        runtime permissions:
          android.permission.READ_CONTACTS: granted=false, flags=[ USER_SENSITIVE_WHEN_GRANTED]
          android.permission.ACCESS_FINE_LOCATION: granted=true, flags=[ USER_SET|USER_SENSITIVE_WHEN_GRANTED|524288]
          android.permission.ACCESS_COARSE_LOCATION: granted=false, flags=[ USER_SENSITIVE_WHEN_DENIED]
    """.trimIndent()

    @Test
    fun `parses both location grants and ignores other permissions`() {
        val grants = SystemDenial.parseGrants(dumpsys)
        assertEquals(2, grants.size)
        assertTrue(grants.getValue("android.permission.ACCESS_FINE_LOCATION").granted)
        assertEquals(false, grants.getValue("android.permission.ACCESS_COARSE_LOCATION").granted)
    }

    @Test
    fun `missing permission is not invented`() {
        val grants = SystemDenial.parseGrants("requested permissions:\n  android.permission.ACCESS_FINE_LOCATION")
        assertTrue(grants.isEmpty())
    }

    @Test
    fun `plan revokes what is granted and reports the rest`() {
        val plan = SystemDenial.planDenial(
            mapOf(
                "android.permission.ACCESS_FINE_LOCATION" to PermissionState("android.permission.ACCESS_FINE_LOCATION", true),
                "android.permission.ACCESS_COARSE_LOCATION" to PermissionState("android.permission.ACCESS_COARSE_LOCATION", false),
            ),
        )
        assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), plan.revoke)
        assertEquals(listOf("android.permission.ACCESS_COARSE_LOCATION"), plan.alreadyDenied)
        assertTrue(plan.skipped.isEmpty())
    }

    @Test
    fun `user fixed permission is left alone`() {
        val plan = SystemDenial.planDenial(
            mapOf(
                "android.permission.ACCESS_FINE_LOCATION" to PermissionState("android.permission.ACCESS_FINE_LOCATION", true, "USER_FIXED|USER_SET"),
                "android.permission.ACCESS_COARSE_LOCATION" to PermissionState("android.permission.ACCESS_COARSE_LOCATION", true),
            ),
        )
        assertEquals(listOf("android.permission.ACCESS_COARSE_LOCATION"), plan.revoke)
        assertEquals("android.permission.ACCESS_FINE_LOCATION", plan.skipped.single().first)
    }

    @Test
    fun `restore grants only what was granted before and is denied now`() {
        val record = record(originalFine = true, originalCoarse = false)
        val current = mapOf(
            "android.permission.ACCESS_FINE_LOCATION" to PermissionState("android.permission.ACCESS_FINE_LOCATION", false),
            "android.permission.ACCESS_COARSE_LOCATION" to PermissionState("android.permission.ACCESS_COARSE_LOCATION", false),
        )
        val plan = SystemDenial.planRestore(record, current, VERSION, UPDATED)
        assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), (plan as RestorePlan.Grant).permissions)
    }

    @Test
    fun `nothing was granted before means nothing to grant back`() {
        val record = record(originalFine = false, originalCoarse = false)
        val current = mapOf(
            "android.permission.ACCESS_FINE_LOCATION" to PermissionState("android.permission.ACCESS_FINE_LOCATION", false),
            "android.permission.ACCESS_COARSE_LOCATION" to PermissionState("android.permission.ACCESS_COARSE_LOCATION", false),
        )
        assertTrue(SystemDenial.planRestore(record, current, VERSION, UPDATED) is RestorePlan.Nothing)
    }

    @Test
    fun `an update after the change is a conflict`() {
        val record = record(originalFine = true, originalCoarse = true)
        val current = mapOf(
            "android.permission.ACCESS_FINE_LOCATION" to PermissionState("android.permission.ACCESS_FINE_LOCATION", false),
            "android.permission.ACCESS_COARSE_LOCATION" to PermissionState("android.permission.ACCESS_COARSE_LOCATION", false),
        )
        assertTrue(SystemDenial.planRestore(record, current, VERSION + 1, UPDATED) is RestorePlan.Conflict)
        assertTrue(SystemDenial.planRestore(record, current, VERSION, UPDATED + 1) is RestorePlan.Conflict)
    }

    @Test
    fun `a permission granted again outside AppGuard is not granted twice`() {
        val record = record(originalFine = true, originalCoarse = true)
        val current = mapOf(
            "android.permission.ACCESS_FINE_LOCATION" to PermissionState("android.permission.ACCESS_FINE_LOCATION", true),
            "android.permission.ACCESS_COARSE_LOCATION" to PermissionState("android.permission.ACCESS_COARSE_LOCATION", false),
        )
        val plan = SystemDenial.planRestore(record, current, VERSION, UPDATED)
        assertEquals(listOf("android.permission.ACCESS_COARSE_LOCATION"), (plan as RestorePlan.Grant).permissions)
    }

    @Test
    fun `a granted permission that is user-fixed does not block the other one`() {
        val record = record(originalFine = true, originalCoarse = true)
        val current = mapOf(
            "android.permission.ACCESS_FINE_LOCATION" to PermissionState("android.permission.ACCESS_FINE_LOCATION", true, "USER_SET|USER_FIXED"),
            "android.permission.ACCESS_COARSE_LOCATION" to PermissionState("android.permission.ACCESS_COARSE_LOCATION", false),
        )
        val plan = SystemDenial.planRestore(record, current, VERSION, UPDATED)
        assertEquals(listOf("android.permission.ACCESS_COARSE_LOCATION"), (plan as RestorePlan.Grant).permissions)
    }

    @Test
    fun `a permission fixed by the user blocks the automatic grant`() {
        val record = record(originalFine = true, originalCoarse = true)
        val current = mapOf(
            "android.permission.ACCESS_FINE_LOCATION" to PermissionState("android.permission.ACCESS_FINE_LOCATION", false, "USER_FIXED"),
            "android.permission.ACCESS_COARSE_LOCATION" to PermissionState("android.permission.ACCESS_COARSE_LOCATION", false),
        )
        assertTrue(SystemDenial.planRestore(record, current, VERSION, UPDATED) is RestorePlan.Conflict)
    }

    @Test
    fun `uid maps to the android user`() {
        assertEquals(0, SystemDenial.userId(10339))
        assertEquals(10, SystemDenial.userId(10 * 100_000 + 10_339))
    }

    @Test
    fun `journal round trips and keeps one record per package and user`() {
        val first = record(originalFine = true, originalCoarse = true)
        val journal = DenialJournal()
            .put(first)
            .put(first.copy(packageName = "com.example.other"))
            .put(first.copy(state = DenialState.RESTORED))
        val decoded = PolicySchema.json.decodeFromString(DenialJournal.serializer(), PolicySchema.json.encodeToString(DenialJournal.serializer(), journal))
        assertEquals(2, decoded.records.size)
        // The later record replaced the earlier one for the same package and user.
        assertEquals(DenialState.RESTORED, decoded.find(0, "a.b.c")!!.state)
        assertEquals(DenialState.APPLIED, decoded.find(0, "com.example.other")!!.state)
        assertEquals(null, decoded.find(1, "com.example.other"))
    }

    @Test
    fun `unknown fields from a newer version are ignored`() {
        val json = """{"records":[{"packageName":"a.b.c","state":"APPLIED","somethingNew":1}]}"""
        val decoded = PolicySchema.json.decodeFromString(DenialJournal.serializer(), json)
        assertEquals(DenialState.APPLIED, decoded.records.single().state)
    }

    private fun record(originalFine: Boolean, originalCoarse: Boolean) = DenialRecord(
        userId = 0,
        packageName = "a.b.c",
        versionCode = VERSION,
        lastUpdateTime = UPDATED,
        policyUpdatedAt = 1,
        appliedAt = 2,
        state = DenialState.APPLIED,
        original = listOf(
            PermissionState("android.permission.ACCESS_FINE_LOCATION", originalFine),
            PermissionState("android.permission.ACCESS_COARSE_LOCATION", originalCoarse),
        ),
    )

    private companion object {
        const val VERSION = 5L
        const val UPDATED = 1000L
    }
}
