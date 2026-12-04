package io.github.imkamaran.appguard.policy

import org.junit.Assert.*
import org.junit.Test

class CustomDeviceProfileTest {
    private val template = DeviceProfiles.byId(DeviceProfiles.DEFAULT_ID)!!
    private val custom = template.copy(brand = "custom", model = "My Phone", device = "sample", product = "sample_pro", board = "board-a", hardware = "hardware-a", build = template.build.copy(id = "NEW.1", incremental = "42", socModel = null))
    private val original = AppPolicy("com.example.target", enabled = true, identifiers = IdentifierPolicy(deviceInfo = Mode.SIMULATE))

    @Test
    fun roundTripResolvesCustomBuildAndRequiresRestart() {
        val policy = original.copy(identifiers = original.identifiers.copy(customDeviceProfile = custom))
        val decoded = PolicySchema.decodePolicy(policy.packageName, PolicySchema.encodePolicy(policy))!!
        assertEquals(policy, decoded)
        val resolved = PolicyResolver.resolve(policy.packageName, decoded, GlobalSettings())!!.effective.deviceProfile!!
        assertEquals(custom, resolved)
        assertEquals("custom/sample_pro/sample:16/NEW.1/42:user/release-keys", resolved.fingerprint("16"))
        assertEquals("NEW.1", resolved.display)
        assertTrue(RestartAdvisor.startupFieldsDiffer(original, decoded))
        assertTrue(RestartAdvisor.startupFieldsDiffer(decoded, original))
    }

    @Test
    fun thisPhoneSnapshotSupportsUnusualOemFieldsAndSurvivesRoundTrip() {
        val snapshot = DeviceProfiles.thisPhone(custom.copy(brand = "OEM / 品牌", model = "本机", hardware = ""))
        assertEquals("OEM_____", snapshot.brand)
        assertTrue(snapshot.isWellFormed())
        val ids = original.identifiers.copy(deviceProfile = DeviceProfiles.THIS_PHONE_ID, customDeviceProfile = snapshot)
        val saved = original.copy(identifiers = ids)
        val decoded = PolicySchema.decodePolicy(saved.packageName, PolicySchema.encodePolicy(saved))!!
        assertEquals(snapshot, decoded.identifiers.resolvedDeviceProfile())
        assertNull(ids.copy(customDeviceProfile = null).resolvedDeviceProfile())
        assertNull(ids.copy(customDeviceProfile = template).resolvedDeviceProfile())
    }

    @Test
    fun unknownTemplateAndMalformedFieldsFailOpen() {
        val malformed = listOf(
            custom.copy(id = "pixel_8"),
            custom.copy(brand = "a/b"),
            custom.copy(build = custom.build.copy(id = "a:b")),
            custom.copy(build = custom.build.copy(incremental = "x y")),
            custom.copy(build = custom.build.copy(socModel = "x".repeat(33))),
            custom.copy(hardware = ""),
        )
        for (profile in malformed) {
            val policy = original.copy(identifiers = original.identifiers.copy(customDeviceProfile = profile))
            val resolved = PolicyResolver.resolve(policy.packageName, policy, GlobalSettings())!!.effective
            assertEquals(Mode.ALLOW, resolved.deviceInfo)
            assertNull(resolved.deviceProfile)
        }
        assertEquals(template, original.identifiers.resolvedDeviceProfile())
    }
}
