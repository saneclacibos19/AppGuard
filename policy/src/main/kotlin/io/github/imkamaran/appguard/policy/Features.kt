package io.github.imkamaran.appguard.policy

/**
 * Build-time knowledge of what each feature does. The UI combines this with runtime hook status
 * reported by hooked processes; neither alone is shown as "working".
 */
enum class Implementation {
    /** Hooks exist and enforcement was checked against a probe app on a real runtime. */
    VERIFIED,
    /** Hooks exist but enforcement has not been checked on a device yet. */
    UNVERIFIED,
    /** No hooks in this build; the UI control is disabled. */
    NOT_IMPLEMENTED,
}

/** Probe-app verification environment; see docs/VERIFICATION.md. */
private const val VERIFIED_ON = "Android 14 (API 34) x86_64 emulator, Vector 2.2 (Xposed API 102), probe app"

enum class Feature(
    val category: Category,
    val title: String,
    val implementation: Implementation,
    /** Where the change is made in the target process. */
    val interceptionPoints: List<String>,
    val limitations: List<String>,
    /** Where verification was done, when [implementation] is VERIFIED. */
    val verifiedOn: String = "",
) {
    ANDROID_ID(
        Category.IDENTIFIERS,
        "Android ID & advertising ID",
        Implementation.VERIFIED,
        listOf(
            "Settings.Secure.getString(ContentResolver, \"android_id\")",
            "AdvertisingIdClient.getAdvertisingIdInfo: zero id, limit tracking on",
            "MediaDrm.getPropertyByteArray(\"deviceUniqueId\"): stable per-app id",
        ),
        listOf(
            "Reads that bypass the public helper (ContentResolver.query/call on the settings provider, Settings.Secure.getStringForUser, native code) see the real value.",
            "Android 8+ already scopes ANDROID_ID per signing key and user; this replaces that already-scoped value.",
            "Simulation answers the documented opt-out for ads; nothing else in Play services (App Set ID, measurement) is changed.",
            "The DRM id is synthetic but stable, so licence-bound playback keeps its identity until the identity is rotated.",
        ),
        VERIFIED_ON,
    ),
    DEVICE_INFO(
        Category.IDENTIFIERS,
        "Device model & manufacturer",
        Implementation.VERIFIED,
        listOf(
            "One build record per profile: Build.MANUFACTURER, BRAND, MODEL, DEVICE, PRODUCT, BOARD, HARDWARE, ID, DISPLAY, TAGS, TYPE, HOST, USER, SOC_MODEL and Build.VERSION.INCREMENTAL, plus a FINGERPRINT composed from the same values",
            "Settings.Global adb_enabled / development_settings_enabled and mock_location read as off",
        ),
        listOf(
            "System properties (getprop, native __system_property_get), the rest of Build.VERSION (RELEASE, SDK_INT, security patch) and native/GPU strings still report the real device.",
            "Fields are written and read back; a partial write is rolled back and reported as failed instead of looking applied.",
            "Changes apply when the app process starts; restart the app after editing.",
            "WebView user agents and server-side fingerprinting are not affected.",
        ),
        VERIFIED_ON,
    ),
    LOCATION(
        Category.LOCATION,
        "Location (LocationManager)",
        Implementation.VERIFIED,
        listOf(
            "LocationManager.getLastKnownLocation",
            "LocationManager.getCurrentLocation (API 30+)",
            "LocationManager.requestLocationUpdates with a LocationListener or PendingIntent",
            "LocationManager.removeUpdates",
            "LocationManager.requestSingleUpdate (hooked; not exercised by the probe app)",
        ),
        listOf(
            "Google Play services FusedLocationProviderClient is not intercepted; most apps use it.",
            "GNSS status/measurements, NMEA, Wi-Fi/cell scans and IP geolocation can still reveal position.",
            "Native code and other processes are not affected. Emergency location (system services) is never touched.",
            "Simulation does not mark fixes as mock; Restrict delivers no fixes instead of an error.",
            "The companion app can also withdraw the Android location permissions for this app (\"Deny location in Android too\"). That is a separate, reversible action, not a hook: Android then answers with SecurityException, may stop the process, and Play services fails as well. AppGuard writes down what it changes before changing it, and grants a permission back only while the app is unchanged.",
        ),
        VERIFIED_ON,
    ),
    CLIPBOARD(
        Category.CLIPBOARD,
        "Clipboard reads",
        Implementation.VERIFIED,
        listOf(
            "ClipboardManager.getPrimaryClip / getPrimaryClipDescription / getText (read side only)",
            "ClipboardManager.hasPrimaryClip / hasText",
        ),
        listOf(
            "Writes (setPrimaryClip/setText) are never affected.",
            "Restrict answers in the app process, so the system never sends the clip and shows no paste notice.",
            "Paste through the keyboard or a text field's context menu is performed by the system and the IME, not the app's ClipboardManager calls, and still works.",
            "Clipboard contents are never written to the audit log.",
        ),
        VERIFIED_ON,
    ),
    SENSORS(
        Category.SENSORS,
        "Sensors",
        Implementation.VERIFIED,
        listOf(
            "SensorManager.getSensorList / getDefaultSensor (restricted types removed)",
            "SensorManager.registerListener / requestTriggerSensor (restricted types refused, returns false)",
        ),
        listOf(
            "Allow is audit only: registrations are logged, sensor data is never changed.",
            "The legacy SensorListener API (bitmask overloads, deprecated since API 3) is logged but not filtered.",
            "Native ASensorManager (NDK), WebView/JavaScript device-motion events and other processes are not affected.",
            "Sensor objects obtained before a policy change are still refused at registration.",
        ),
        VERIFIED_ON,
    ),
    NETWORK(
        Category.NETWORK,
        "Wi-Fi network identity",
        Implementation.VERIFIED,
        listOf(
            "WifiInfo.getSSID / getBSSID / getMacAddress / getIpAddress (covers WifiManager.getConnectionInfo and NetworkCapabilities.getTransportInfo)",
            "WifiManager.getScanResults (nearby networks)",
            "NetworkInterface.getHardwareAddress (hooked; the verification emulator exposes no interfaces to apps)",
        ),
        listOf(
            "Restrict reports what Android shows apps without location permission: \"<unknown ssid>\", BSSID 02:00:00:00:00:00, no scan results.",
            "Simulate reports a stable synthetic router name and BSSID from the identity seed; nearby-network scans are empty, the IP address is unchanged.",
            "Connectivity itself is never changed. The public IP address, DNS and server-side checks are not affected.",
            "Native code (ioctl/netlink) and WifiManager callbacks that deliver ScanResult objects directly are not filtered.",
        ),
        VERIFIED_ON,
    ),
    VPN_VISIBILITY(
        Category.VPN_VISIBILITY,
        "VPN visibility",
        Implementation.VERIFIED,
        listOf(
            "NetworkCapabilities.hasTransport(TRANSPORT_VPN)",
            "NetworkCapabilities.hasCapability(NET_CAPABILITY_NOT_VPN)",
            "NetworkCapabilities.getTransportInfo()",
            "NetworkInterface.getNetworkInterfaces()",
            "ConnectivityManager capabilities copies",
            "PackageManager queries for the selected clients",
            "LinkProperties.getDnsServers (private resolvers)",
            "root firewall on selected loopback ports",
        ),
        listOf(
            "Restrict reports an ordinary network: no VPN transport, NOT_VPN present, no VpnTransportInfo, selected clients are hidden from package queries, and DNS servers inside private ranges are replaced with public ones. It also hides conventional tun-number interfaces and rejects this app's traffic to the confirmed loopback ports of the clients selected below, over TCP and UDP.",
            "Routing, VPN state, direct interface lookups, DNS, other SDK and native signals, and server-side observations are unchanged. Port blocking needs root and applies to newly opened connections.",
        ),
        "Android 16 (API 36) Nothing A001, Vector, probe apps",
    ),
    ISOLATION(
        Category.ISOLATION,
        "Empty profile",
        Implementation.VERIFIED,
        listOf(
            "PackageManager.getInstalledPackages / getInstalledApplications",
            "PackageManager.getPackageInfo / getApplicationInfo",
            "PackageManager.queryIntentActivities / queryIntentServices / resolveActivity / resolveService",
            "PackageManager.getPackagesForUid / getLaunchIntentForPackage",
        ),
        listOf(
            "Restrict keeps system packages and this app visible and hides every other package from package queries. Intents, the system chooser, the file picker and file access are not touched, so sharing and saving keep working.",
            "An app that looks for another app by name (a bank checking for its own service, a game looking for a companion app) finds nothing. Native code, other processes and the system's own package lists are unchanged.",
        ),
        "Android 16 (API 36) Nothing A001, Vector, probe apps",
    ),
    CONTACTS(
        Category.CONTACTS,
        "Contacts, call log & calendar",
        Implementation.VERIFIED,
        listOf(
            "ContentResolver.query and ContentProviderClient.query for the contacts, call log and calendar providers (all overloads)",
        ),
        listOf(
            "Restricted queries return an empty cursor with the requested columns, as if there were no entries; the permission is not revoked.",
            "Writes (insert/update/delete) and the system contact picker are not affected.",
            "A restricted query with an explicit projection never reaches the provider, so a denied permission or a provider error also arrives as an empty result.",
            "Provider-client queries are hooked, but only the ContentResolver path has been measured on a device.",
            "Data the app copied earlier, or receives from a server, is not affected.",
        ),
        VERIFIED_ON,
    ),
    TELEPHONY(
        Category.TELEPHONY,
        "Phone & SIM info",
        Implementation.VERIFIED,
        listOf(
            "TelephonyManager: SIM/network operator, operator name and country, phone number, GID1, carrier id",
            "SubscriptionManager.getActiveSubscriptionInfoList / getActiveSubscriptionInfo / ForSimSlotIndex",
            "ServiceState.getOperatorNumeric / getOperatorAlphaLong / getOperatorAlphaShort (covers getServiceState and TelephonyCallback/PhoneStateListener deliveries)",
            "CellIdentityLte/Gsm/Wcdma/Nr/Tdscdma getMcc, getMnc, getMccString, getMncString and operator name (covers getAllCellInfo and NetworkRegistrationInfo)",
        ),
        listOf(
            "Restrict looks like no SIM: empty operator and country, no phone number, no subscriptions, and no MCC/MNC in ServiceState or the serving cell. SIM state, calls and data still work.",
            "Simulate reports the chosen carrier's MCC/MNC, name and country on every path, including ServiceState and the serving cell; the phone number stays hidden.",
            "Subscription lists (SubscriptionManager) are empty in both modes, since each record carries the real carrier and number.",
            "IMEI, IMSI and SIM serial are already blocked for normal apps since Android 10 and are not hooked.",
            "Country can still be inferred from the locale, time zone, IP address or location.",
            "TAC, CI/ECI, PCI, EARFCN and the radio technology still describe the real network.",
        ),
        VERIFIED_ON,
    ),
    CRASH_GUARD(
        Category.SYSTEM,
        "Crash-loop protection",
        Implementation.VERIFIED,
        listOf("Default uncaught-exception handler of the app process (chained, never replaced)"),
        listOf(
            "After 3 consecutive crashes within 60 s of start-up, the app's policy is suspended until it is saved again.",
            "Native crashes and ANRs are not counted.",
            "Stores a small counter file in the app's own no_backup directory.",
        ),
        VERIFIED_ON,
    ),
    ;

    companion object {
        fun forCategory(category: Category): List<Feature> = entries.filter { it.category == category }

        /** Stable ids hooked processes use when reporting install status. */
        fun byId(id: String): Feature? = entries.firstOrNull { it.name == id }
    }
}
