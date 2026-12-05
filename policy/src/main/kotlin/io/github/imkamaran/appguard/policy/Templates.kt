package io.github.imkamaran.appguard.policy

import kotlinx.serialization.Serializable

/**
 * A reusable copy of one app's protection settings. Everything the editor can set is captured, so
 * applying a template reproduces the saved policy one to one — except the identity seed, which is
 * never carried: every app, and every re-apply, gets a fresh one and therefore a different
 * synthetic Android ID.
 *
 * A value a built-in preset does not describe is null and keeps whatever the app already has; a
 * user template saved from a policy fills every field.
 */
@Serializable
data class PolicyTemplate(
    val id: String,
    val name: String,
    /** One of [LocationPolicy.SUPPORTED_MODES]. */
    val location: Mode = Mode.DEFAULT,
    /** One of [ClipboardPolicy.SUPPORTED_MODES]. */
    val clipboard: Mode = Mode.DEFAULT,
    /** One of [SensorPolicy.SUPPORTED_MODES]; ALLOW means audit only. */
    val sensors: Mode = Mode.DEFAULT,
    val sensorGroups: Set<String> = SensorGroups.DEFAULT_RESTRICTED,
    val network: Mode = Mode.DEFAULT,
    val contacts: Mode = Mode.DEFAULT,
    val contactSources: Set<String> = ContactSources.DEFAULT_RESTRICTED,
    val telephony: Mode = Mode.DEFAULT,
    /** Empty profile: third-party apps disappear from package queries. */
    val isolation: Boolean = false,
    val vpn: Mode = Mode.DEFAULT,
    val auditEnabled: Boolean = true,
    val builtIn: Boolean = false,
    // Per-app details: null means "not described, keep the app's own value".
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Float? = null,
    val altitudeMeters: Double? = null,
    val locationSystemDenial: Boolean? = null,
    val androidId: Mode? = null,
    val deviceInfo: Mode? = null,
    val deviceProfile: String? = null,
    val customDeviceProfile: DeviceProfile? = null,
    val contactsSystemDenial: Boolean? = null,
    val carrierProfile: String? = null,
    val subscriptionCarriers: Map<Int, SubscriptionCarrier>? = null,
    val vpnClients: List<VpnBlockedClient>? = null,
    val mediaSystemDenial: Boolean? = null,
)

object Templates {
    const val MAX_NAME = 40
    const val MAX_USER_TEMPLATES = 50

    val BUILT_IN: List<PolicyTemplate> = listOf(
        PolicyTemplate(
            id = "builtin.strict", name = "Strict",
            location = Mode.RESTRICT, clipboard = Mode.RESTRICT, sensors = Mode.RESTRICT,
            sensorGroups = setOf("motion", "compass"),
            network = Mode.RESTRICT, contacts = Mode.RESTRICT, telephony = Mode.RESTRICT, builtIn = true,
        ),
        PolicyTemplate(
            id = "builtin.isolated", name = "Isolated profile",
            location = Mode.RESTRICT, clipboard = Mode.RESTRICT, sensors = Mode.RESTRICT,
            sensorGroups = setOf("motion", "compass"),
            network = Mode.RESTRICT, contacts = Mode.RESTRICT, telephony = Mode.RESTRICT,
            isolation = true, vpn = Mode.RESTRICT, builtIn = true,
        ),
        PolicyTemplate(
            id = "builtin.novpn", name = "Hide VPN",
            vpn = Mode.RESTRICT, builtIn = true,
        ),
        PolicyTemplate(
            id = "builtin.personal", name = "Personal data guard",
            clipboard = Mode.RESTRICT, contacts = Mode.RESTRICT, builtIn = true,
        ),
        PolicyTemplate(
            id = "builtin.antitrack", name = "Anti-tracking",
            location = Mode.RESTRICT, network = Mode.RESTRICT, telephony = Mode.RESTRICT, builtIn = true,
        ),
        PolicyTemplate(
            id = "builtin.clipboard", name = "Clipboard guard",
            clipboard = Mode.RESTRICT, builtIn = true,
        ),
        PolicyTemplate(
            id = "builtin.audit", name = "Audit only",
            location = Mode.ALLOW, clipboard = Mode.ALLOW, sensors = Mode.ALLOW,
            network = Mode.ALLOW, contacts = Mode.ALLOW, telephony = Mode.ALLOW, builtIn = true,
        ),
    )

    fun all(user: List<PolicyTemplate>): List<PolicyTemplate> = BUILT_IN + user

    fun byId(user: List<PolicyTemplate>, id: String): PolicyTemplate? = all(user).firstOrNull { it.id == id }

    /** Captures every per-app setting of [policy]; the seed stays with the app. */
    fun fromPolicy(id: String, name: String, policy: AppPolicy): PolicyTemplate = sanitize(
        PolicyTemplate(
            id = id,
            name = name,
            location = policy.location.mode,
            latitude = policy.location.latitude,
            longitude = policy.location.longitude,
            accuracyMeters = policy.location.accuracyMeters,
            altitudeMeters = policy.location.altitudeMeters,
            locationSystemDenial = policy.location.systemDenial,
            clipboard = policy.clipboard.mode,
            androidId = policy.identifiers.androidId,
            deviceInfo = policy.identifiers.deviceInfo,
            deviceProfile = policy.identifiers.deviceProfile,
            customDeviceProfile = policy.identifiers.customDeviceProfile,
            sensors = policy.sensors.mode,
            sensorGroups = policy.sensors.restrictedGroups,
            network = policy.network.mode,
            contacts = policy.contacts.mode,
            contactSources = policy.contacts.restrictedSources,
            contactsSystemDenial = policy.contacts.systemDenial,
            telephony = policy.telephony.mode,
            carrierProfile = policy.telephony.carrierProfile,
            subscriptionCarriers = policy.telephony.subscriptionCarriers,
            isolation = policy.isolation.emptyProfile,
            vpn = policy.vpnVisibility.mode,
            vpnClients = policy.vpnVisibility.clients,
            mediaSystemDenial = policy.mediaSystemDenial,
            auditEnabled = policy.auditEnabled,
        ),
    )

    /**
     * Applies [template] to [existing] and enables the policy. Values the template leaves null keep
     * what [existing] has; the seed is always rotated, so the app gets a new Android ID.
     */
    fun apply(template: PolicyTemplate, existing: AppPolicy): AppPolicy {
        val t = sanitize(template)
        val ids = existing.identifiers
        return existing.copy(
            enabled = true,
            location = existing.location.copy(
                mode = t.location,
                latitude = t.latitude ?: existing.location.latitude,
                longitude = t.longitude ?: existing.location.longitude,
                // A template that carries a fix carries its accuracy and altitude as well, even
                // when the user left them empty: "unset" is a value here, not a missing field.
                accuracyMeters = if (t.latitude != null) t.accuracyMeters else existing.location.accuracyMeters,
                altitudeMeters = if (t.latitude != null) t.altitudeMeters else existing.location.altitudeMeters,
                systemDenial = t.locationSystemDenial ?: existing.location.systemDenial,
            ),
            clipboard = existing.clipboard.copy(mode = t.clipboard),
            identifiers = ids.copy(
                androidId = t.androidId ?: ids.androidId,
                deviceInfo = t.deviceInfo ?: ids.deviceInfo,
                deviceProfile = t.deviceProfile ?: ids.deviceProfile,
                customDeviceProfile = if (t.deviceProfile == null) ids.customDeviceProfile else t.customDeviceProfile,
                seed = SyntheticIds.newSeed(),
            ),
            sensors = SensorPolicy(mode = t.sensors, restrictedGroups = t.sensorGroups),
            network = existing.network.copy(mode = t.network),
            contacts = existing.contacts.copy(
                mode = t.contacts,
                restrictedSources = t.contactSources,
                systemDenial = t.contactsSystemDenial ?: existing.contacts.systemDenial,
            ),
            telephony = existing.telephony.copy(
                mode = t.telephony,
                carrierProfile = t.carrierProfile ?: existing.telephony.carrierProfile,
                subscriptionCarriers = t.subscriptionCarriers ?: existing.telephony.subscriptionCarriers,
            ),
            isolation = existing.isolation.copy(emptyProfile = t.isolation),
            vpnVisibility = VpnVisibilityPolicy(
                mode = t.vpn,
                clients = t.vpnClients ?: existing.vpnVisibility.clients,
            ),
            mediaSystemDenial = t.mediaSystemDenial ?: existing.mediaSystemDenial,
            auditEnabled = t.auditEnabled,
        )
    }

    fun sanitize(t: PolicyTemplate): PolicyTemplate {
        val profileId = t.deviceProfile?.let { id ->
            id.takeIf { it == DeviceProfiles.THIS_PHONE_ID || DeviceProfiles.byId(it) != null } ?: DeviceProfiles.DEFAULT_ID
        }
        val custom = profileId?.let { id -> t.customDeviceProfile?.takeIf { it.id == id && it.isWellFormed() } }
        // "This phone" without a usable copy of it would simulate nothing.
        val profile = if (profileId == DeviceProfiles.THIS_PHONE_ID && custom == null) DeviceProfiles.DEFAULT_ID else profileId
        // Coordinates only describe a fix as a whole; one invalid number drops the lot.
        val lat = t.latitude
        val lon = t.longitude
        val fix = lat?.let {
            if (lon != null && LocationSpec.validate(it, lon, t.accuracyMeters, t.altitudeMeters).isEmpty()) {
                LocationPolicy(latitude = it, longitude = lon, accuracyMeters = t.accuracyMeters, altitudeMeters = t.altitudeMeters)
            } else {
                null
            }
        }
        return t.copy(
            name = t.name.trim().take(MAX_NAME).ifEmpty { "Template" },
            location = t.location.allowed(LocationPolicy.SUPPORTED_MODES),
            latitude = fix?.latitude,
            longitude = fix?.longitude,
            accuracyMeters = fix?.accuracyMeters,
            altitudeMeters = fix?.altitudeMeters,
            clipboard = t.clipboard.allowed(ClipboardPolicy.SUPPORTED_MODES),
            androidId = t.androidId?.allowed(IdentifierPolicy.SUPPORTED_MODES),
            deviceInfo = t.deviceInfo?.allowed(IdentifierPolicy.SUPPORTED_MODES),
            deviceProfile = profile,
            customDeviceProfile = custom,
            sensors = t.sensors.allowed(SensorPolicy.SUPPORTED_MODES),
            sensorGroups = t.sensorGroups.filter { SensorGroups.byId(it) != null }.toSet(),
            network = t.network.allowed(NetworkPolicy.SUPPORTED_MODES),
            contacts = t.contacts.allowed(ContactsPolicy.SUPPORTED_MODES),
            contactSources = t.contactSources.filter { ContactSources.byId(it) != null }.toSet(),
            telephony = t.telephony.allowed(TelephonyPolicy.SUPPORTED_MODES),
            carrierProfile = t.carrierProfile?.let { id -> CarrierProfiles.byId(id)?.id ?: CarrierProfiles.DEFAULT_ID },
            subscriptionCarriers = t.subscriptionCarriers
                ?.filterKeys { it > 0 }
                ?.filterValues { it.profile() != null },
            vpn = t.vpn.allowed(VpnVisibilityPolicy.SUPPORTED_MODES),
            vpnClients = t.vpnClients?.let { VpnVisibilityPolicy.sanitizeClients(it) },
            builtIn = false,
        ).let { if (t.builtIn && BUILT_IN.any { b -> b.id == t.id }) it.copy(builtIn = true) else it }
    }

    private fun Mode.allowed(supported: List<Mode>): Mode = takeIf { it in supported } ?: Mode.DEFAULT
}
