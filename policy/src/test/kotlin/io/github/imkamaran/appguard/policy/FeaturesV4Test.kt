package io.github.imkamaran.appguard.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TemplatesTest {
    private val seed = "00112233445566778899aabbccddeeff"
    private val existing = AppPolicy(
        packageName = "com.example.app",
        enabled = false,
        location = LocationPolicy(Mode.SIMULATE, 1.0, 2.0, 5f, 3.0),
        identifiers = IdentifierPolicy(androidId = Mode.SIMULATE, deviceInfo = Mode.SIMULATE, deviceProfile = "pixel_8", seed = seed),
    )
    private val custom = DeviceProfiles.byId("pixel_7")!!.copy(
        id = DeviceProfiles.THIS_PHONE_ID, label = "", brand = "custom", model = "My Phone",
        device = "sample", product = "sample_pro", board = "board-a", hardware = "hardware-a",
    )

    /** Every setting the editor can change, away from its default. */
    private val full = AppPolicy(
        packageName = "com.example.app",
        enabled = true,
        location = LocationPolicy(Mode.SIMULATE, 51.5007, -0.1246, 12f, 35.0, systemDenial = true),
        clipboard = ClipboardPolicy(Mode.RESTRICT),
        identifiers = IdentifierPolicy(
            androidId = Mode.SIMULATE,
            deviceInfo = Mode.SIMULATE,
            deviceProfile = DeviceProfiles.THIS_PHONE_ID,
            seed = seed,
            customDeviceProfile = custom,
        ),
        sensors = SensorPolicy(Mode.RESTRICT, setOf("environment", "body")),
        network = NetworkPolicy(Mode.SIMULATE),
        contacts = ContactsPolicy(Mode.RESTRICT, setOf("call_log"), systemDenial = true),
        telephony = TelephonyPolicy(
            Mode.SIMULATE, "orange_fr", mapOf(1 to SubscriptionCarrier("Orange F", "20801", "fr")),
        ),
        auditEnabled = false,
        vpnVisibility = VpnVisibilityPolicy(
            Mode.RESTRICT,
            listOf(VpnBlockedClient("org.amnezia.vpn", "Amnezia", listOf(VpnLoopbackPort("127.0.0.1", 56401)))),
        ),
        isolation = IsolationPolicy(emptyProfile = true),
        mediaSystemDenial = true,
    )

    @Test
    fun aTemplateReproducesTheSavedPolicyOneToOne() {
        val t = Templates.fromPolicy("u1", "Copy", full)
        val applied = Templates.apply(t, AppPolicy("com.example.other"))
        // Only the target package and the seed differ.
        assertEquals(
            full.copy(packageName = "com.example.other"),
            applied.copy(identifiers = applied.identifiers.copy(seed = seed)),
        )
    }

    @Test
    fun aSecondTemplateReplacesTheFirstOne() {
        val first = Templates.fromPolicy("u1", "First", full)
        val second = Templates.fromPolicy(
            "u2", "Second",
            AppPolicy(
                packageName = "com.example.app",
                clipboard = ClipboardPolicy(Mode.RESTRICT),
                vpnVisibility = VpnVisibilityPolicy(Mode.RESTRICT, listOf(VpnBlockedClient("org.fptn.vpn", "FPTN VPN"))),
            ),
        )
        val once = Templates.apply(first, AppPolicy("com.example.other"))
        val twice = Templates.apply(second, once)
        // Nothing of the first template survives: the second one replaces the policy outright.
        assertEquals(
            Templates.apply(second, AppPolicy("com.example.other")).copy(identifiers = twice.identifiers),
            twice,
        )
        assertEquals(Mode.DEFAULT, twice.location.mode)
        assertEquals(listOf("org.fptn.vpn"), twice.vpnVisibility.clients.map { it.packageName })
        assertEquals(DeviceProfiles.DEFAULT_ID, twice.identifiers.deviceProfile)
        assertTrue(twice.identifiers.customDeviceProfile == null)
    }

    @Test
    fun everyApplyGetsAFreshValidSeed() {
        val t = Templates.fromPolicy("u1", "Copy", full)
        val once = Templates.apply(t, full)
        val twice = Templates.apply(t, once)
        assertTrue(SyntheticIds.isValidSeed(once.identifiers.seed))
        assertNotEquals(seed, once.identifiers.seed)
        assertNotEquals(once.identifiers.seed, twice.identifiers.seed)
        // A new seed is a new Android ID.
        assertNotEquals(
            SyntheticIds.androidId(full.packageName, seed),
            SyntheticIds.androidId(full.packageName, once.identifiers.seed),
        )
    }

    @Test
    fun strictTemplateEnablesAndRestricts() {
        val strict = Templates.byId(emptyList(), "builtin.strict")!!
        val p = Templates.apply(strict, existing)
        assertTrue(p.enabled)
        assertEquals(Mode.RESTRICT, p.location.mode)
        assertEquals(Mode.RESTRICT, p.clipboard.mode)
        assertEquals(Mode.RESTRICT, p.sensors.mode)
        assertEquals(setOf("motion", "compass"), p.sensors.restrictedGroups)
    }

    @Test
    fun aPresetKeepsWhatItDoesNotDescribe() {
        val p = Templates.apply(Templates.BUILT_IN.first(), existing)
        // Identity, coordinates and clients are per app; a preset only states modes.
        assertEquals(existing.identifiers.copy(seed = p.identifiers.seed), p.identifiers)
        assertEquals(1.0, p.location.latitude, 0.0)
        assertEquals(existing.packageName, p.packageName)
    }

    @Test
    fun userTemplatesCannotClaimBuiltIn() {
        assertFalse(Templates.sanitize(PolicyTemplate("mine", "Mine", builtIn = true)).builtIn)
        assertTrue(Templates.sanitize(Templates.BUILT_IN.first()).builtIn)
    }

    @Test
    fun builtInPresetsAreExposedWithUniqueNames() {
        val ids = Templates.all(emptyList()).map { it.id }
        assertTrue(ids.containsAll(listOf("builtin.strict", "builtin.personal", "builtin.antitrack", "builtin.clipboard", "builtin.audit", "builtin.isolated", "builtin.novpn")))
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ids.size, Templates.all(emptyList()).map { it.name }.toSet().size)
    }

    @Test
    fun isolatedPresetTurnsOnTheEmptyProfileAndVpnRestriction() {
        val isolated = Templates.byId(emptyList(), "builtin.isolated")!!
        val p = Templates.apply(isolated, existing)
        assertTrue(p.isolation.emptyProfile)
        assertEquals(Mode.RESTRICT, p.vpnVisibility.mode)
        assertEquals(Mode.RESTRICT, p.contacts.mode)
    }

    @Test
    fun hidingVpnTouchesNothingElse() {
        val hideVpn = Templates.byId(emptyList(), "builtin.novpn")!!
        val p = Templates.apply(hideVpn, existing)
        assertEquals(Mode.RESTRICT, p.vpnVisibility.mode)
        assertEquals(Mode.DEFAULT, p.location.mode)
        assertFalse(p.isolation.emptyProfile)
    }

    @Test
    fun applyingAPresetKeepsTheChosenVpnClients() {
        val client = VpnBlockedClient("org.amnezia.vpn", "Amnezia", listOf(VpnLoopbackPort("127.0.0.1", 56401)))
        val withClient = existing.copy(vpnVisibility = VpnVisibilityPolicy(Mode.RESTRICT, listOf(client)))
        val p = Templates.apply(Templates.byId(emptyList(), "builtin.strict")!!, withClient)
        assertEquals(Mode.DEFAULT, p.vpnVisibility.mode) // strict leaves VPN alone
        assertEquals(listOf(client), p.vpnVisibility.clients)
    }

    @Test
    fun templatesCarryIsolationAndVpnButNeverSimulation() {
        val t = Templates.fromPolicy(
            "u2", "Full",
            existing.copy(
                isolation = IsolationPolicy(emptyProfile = true),
                vpnVisibility = VpnVisibilityPolicy(Mode.RESTRICT),
            ),
        )
        assertTrue(t.isolation)
        assertEquals(Mode.RESTRICT, t.vpn)
        assertEquals(Mode.DEFAULT, Templates.sanitize(PolicyTemplate("x", "y", vpn = Mode.SIMULATE)).vpn)
    }

    @Test
    fun simulationIsPartOfATemplate() {
        val t = Templates.fromPolicy("u1", "From app", existing)
        assertEquals(Mode.SIMULATE, t.location)
        assertEquals(1.0, t.latitude)
        assertEquals(Mode.SIMULATE, t.androidId)
        assertEquals("pixel_8", t.deviceProfile)
        // A category that has no SIMULATE mode is still normalized.
        val forged = Templates.sanitize(PolicyTemplate("x", "  ", clipboard = Mode.SIMULATE, sensorGroups = setOf("motion", "bogus")))
        assertEquals(Mode.DEFAULT, forged.clipboard)
        assertEquals(setOf("motion"), forged.sensorGroups)
        assertEquals("Template", forged.name)
    }

    @Test
    fun aBrokenFixOrProfileIsDropped() {
        val t = Templates.sanitize(
            PolicyTemplate(
                "x", "x",
                latitude = 91.0, longitude = 0.0, accuracyMeters = 0f,
                deviceProfile = DeviceProfiles.THIS_PHONE_ID,
                customDeviceProfile = custom.copy(brand = "a/b"),
                carrierProfile = "no_such_carrier",
                vpnClients = listOf(VpnBlockedClient("not a package", "x")),
            ),
        )
        assertNull(t.latitude)
        assertNull(t.longitude)
        assertNull(t.accuracyMeters)
        // "This phone" without a usable copy of it falls back to a built-in profile.
        assertEquals(DeviceProfiles.DEFAULT_ID, t.deviceProfile)
        assertNull(t.customDeviceProfile)
        assertEquals(CarrierProfiles.DEFAULT_ID, t.carrierProfile)
        assertTrue(t.vpnClients!!.isEmpty())
    }
}

class BackupCodecTest {
    private val config = ConfigState(
        global = GlobalSettings(auditLevel = AuditLevel.VERBOSE),
        policies = mapOf("com.example.a" to AppPolicy("com.example.a", enabled = true, clipboard = ClipboardPolicy(Mode.RESTRICT))),
        ui = UiSettings(ThemeMode.DARK),
        templates = listOf(PolicyTemplate("u1", "Mine", clipboard = Mode.RESTRICT)),
    )

    @Test
    fun roundTrip() {
        val r = BackupCodec.import(BackupCodec.export(config, 1L, "0.4.0")) as ImportResult.Ok
        assertEquals(config, r.config)
        assertTrue(r.notes.isEmpty())
    }

    @Test
    fun rejectsGarbageForeignAndFutureFiles() {
        assertTrue(BackupCodec.import("") is ImportResult.Rejected)
        assertTrue(BackupCodec.import("{oops") is ImportResult.Rejected)
        assertTrue(BackupCodec.import("""{"format":"something-else","config":{}}""") is ImportResult.Rejected)
        assertTrue(BackupCodec.import("""{"format":"appguard-backup","version":99,"config":{}}""") is ImportResult.Rejected)
        assertTrue(BackupCodec.import("""{"format":"appguard-backup","version":1,"config":{"schema":99}}""") is ImportResult.Rejected)
        assertTrue(BackupCodec.import("""{"model":"Pixel 7","brand":"google"}""") is ImportResult.Rejected)
        assertTrue(BackupCodec.import("""{}""") is ImportResult.Rejected)
        assertTrue(BackupCodec.import("""{"format":"appguard-backup","version":1}""") is ImportResult.Rejected)
    }

    @Test
    fun dropsUnsafeEntriesWithNotes() {
        val bad = config.copy(
            policies = config.policies +
                ("android" to AppPolicy("android", enabled = true)) +
                ("com.example.key" to AppPolicy("com.example.other", enabled = true)),
            templates = config.templates + config.templates.first(),
        )
        val r = BackupCodec.import(BackupCodec.export(bad, 1L, "x")) as ImportResult.Ok
        assertEquals(setOf("com.example.a"), r.config.policies.keys)
        assertEquals(1, r.config.templates.size)
        assertEquals(3, r.notes.size)
    }

    @Test
    fun roundTripKeepsIsolationAndVpnSettings() {
        val full = config.copy(
            policies = mapOf(
                "com.example.a" to AppPolicy(
                    "com.example.a",
                    enabled = true,
                    isolation = IsolationPolicy(emptyProfile = true),
                    vpnVisibility = VpnVisibilityPolicy(
                        Mode.RESTRICT,
                        listOf(VpnBlockedClient("org.amnezia.vpn", "Amnezia", listOf(VpnLoopbackPort("127.0.0.1", 56401)))),
                    ),
                    identifiers = IdentifierPolicy(androidId = Mode.SIMULATE, seed = "00112233445566778899aabbccddeeff"),
                ),
            ),
        )
        val r = BackupCodec.import(BackupCodec.export(full, 2L, "0.6.0")) as ImportResult.Ok
        assertEquals(full, r.config)
    }

    @Test
    fun roundTripKeepsEveryTemplateField() {
        val template = PolicyTemplate(
            "u9", "Everything",
            location = Mode.SIMULATE, latitude = 51.5007, longitude = -0.1246, accuracyMeters = 12f,
            altitudeMeters = 35.0, locationSystemDenial = true,
            clipboard = Mode.RESTRICT,
            androidId = Mode.SIMULATE, deviceInfo = Mode.SIMULATE,
            deviceProfile = DeviceProfiles.THIS_PHONE_ID,
            customDeviceProfile = DeviceProfiles.thisPhone(DeviceProfiles.byId("pixel_7")!!),
            sensors = Mode.RESTRICT, sensorGroups = setOf("body"),
            network = Mode.SIMULATE,
            contacts = Mode.RESTRICT, contactSources = setOf("calendar"), contactsSystemDenial = true,
            telephony = Mode.SIMULATE, carrierProfile = "orange_fr",
            subscriptionCarriers = mapOf(2 to SubscriptionCarrier("Orange F", "20801", "fr")),
            isolation = true, vpn = Mode.RESTRICT,
            vpnClients = listOf(VpnBlockedClient("org.amnezia.vpn", "Amnezia", listOf(VpnLoopbackPort("127.0.0.1", 56401)))),
            mediaSystemDenial = true, auditEnabled = false,
        )
        val withTemplate = config.copy(templates = listOf(template))
        val r = BackupCodec.import(BackupCodec.export(withTemplate, 2L, "0.61")) as ImportResult.Ok
        assertEquals(withTemplate, r.config)
    }

    @Test
    fun readsBackupsMadeBeforeIsolationAndVpnExisted() {
        val legacy = """{"format":"appguard-backup","version":1,"config":{"schema":1,"policies":{"com.example.a":{"packageName":"com.example.a","enabled":true}}}}"""
        val p = (BackupCodec.import(legacy) as ImportResult.Ok).config.policies.getValue("com.example.a")
        assertFalse(p.isolation.emptyProfile)
        assertEquals(Mode.DEFAULT, p.vpnVisibility.mode)
        assertTrue(p.vpnVisibility.clients.isEmpty())
    }
}

class RestartAdvisorTest {
    private val base = AppPolicy("com.example.a", enabled = true, startupChangedAt = 1_000L)

    @Test
    fun enablingAndDeviceProfileNeedRestartButLiveSettingsDoNot() {
        assertTrue(RestartAdvisor.startupFieldsDiffer(null, base))
        assertTrue(RestartAdvisor.startupFieldsDiffer(base.copy(enabled = false), base))
        assertTrue(RestartAdvisor.startupFieldsDiffer(base, base.copy(identifiers = IdentifierPolicy(deviceInfo = Mode.SIMULATE))))
        // The modelled build is start-up only as well, but switching the profile while the feature
        // is off changes nothing an app could read.
        val simulating = base.copy(identifiers = IdentifierPolicy(deviceInfo = Mode.SIMULATE, deviceProfile = "pixel_7"))
        assertTrue(
            RestartAdvisor.startupFieldsDiffer(
                simulating,
                simulating.copy(identifiers = simulating.identifiers.copy(deviceProfile = "galaxy_s23")),
            ),
        )
        // With the feature explicitly off, a different profile changes nothing an app can read;
        // with DEFAULT it may inherit a global SIMULATE, so the advisor stays conservative.
        val off = base.copy(identifiers = IdentifierPolicy(deviceInfo = Mode.ALLOW, deviceProfile = "pixel_7"))
        assertFalse(
            RestartAdvisor.startupFieldsDiffer(
                off,
                off.copy(identifiers = off.identifiers.copy(deviceProfile = "galaxy_s23")),
            ),
        )
        assertTrue(
            RestartAdvisor.startupFieldsDiffer(
                base,
                base.copy(identifiers = base.identifiers.copy(deviceProfile = "galaxy_s23")),
            ),
        )
        assertFalse(RestartAdvisor.startupFieldsDiffer(base, base.copy(clipboard = ClipboardPolicy(Mode.RESTRICT))))
        assertFalse(RestartAdvisor.startupFieldsDiffer(base, base.copy(enabled = false)))
    }

    @Test
    fun needsRestartComparesWithLastReport() {
        // An app that never reported still has to pick the policy up; a completed restart clears
        // the marker and ends that state.
        assertTrue(RestartAdvisor.needsRestart(base, null))
        assertFalse(RestartAdvisor.needsRestart(base.copy(startupChangedAt = 0L), null))
        assertTrue(RestartAdvisor.needsRestart(base, 999L))
        assertFalse(RestartAdvisor.needsRestart(base, 1_000L))
        assertFalse(RestartAdvisor.needsRestart(base.copy(enabled = false), 999L))
    }
}

class ThrottleAndReportTest {
    @Test
    fun throttleAllowsOncePerWindowPerAppAndCategory() {
        val t = NotificationThrottle(windowMs = 100)
        assertTrue(t.allow("a", Category.CLIPBOARD, 0))
        assertFalse(t.allow("a", Category.CLIPBOARD, 50))
        assertTrue(t.allow("a", Category.SENSORS, 50))
        assertTrue(t.allow("b", Category.CLIPBOARD, 50))
        assertTrue(t.allow("a", Category.CLIPBOARD, 100))
    }

    @Test
    fun dayIndexCountsCalendarDays() {
        val tz = TimeZone.getTimeZone("UTC")
        val now = 1_700_000_000_000L // 2023-11-14T22:13:20Z
        assertEquals(6, ReportMath.dayIndex(now, now, 7, tz))
        assertEquals(6, ReportMath.dayIndex(ReportMath.startOfDay(now, tz), now, 7, tz))
        assertEquals(5, ReportMath.dayIndex(now - 86_400_000L, now, 7, tz))
        assertEquals(0, ReportMath.dayIndex(now - 6 * 86_400_000L, now, 7, tz))
        assertEquals(-1, ReportMath.dayIndex(now - 7 * 86_400_000L, now, 7, tz))
    }

    @Test
    fun dayIndexIsDstSafe() {
        val tz = TimeZone.getTimeZone("Europe/London")
        // 2024-03-31 is a 23-hour day in London; noon on Apr 2 must be index 6 with Mar 27 as day 0.
        val now = 1_712_059_200_000L // 2024-04-02T12:00:00Z (13:00 BST)
        assertEquals(6, ReportMath.dayIndex(now, now, 7, tz))
        assertEquals(4, ReportMath.dayIndex(1_711_886_400_000L, now, 7, tz)) // 2024-03-31T12:00Z
        assertEquals(0, ReportMath.dayIndex(1_711_540_800_000L, now, 7, tz)) // 2024-03-27T12:00Z
    }
}
