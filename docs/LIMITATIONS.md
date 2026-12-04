# Known limitations and unsupported APIs

AppGuard runs inside the target app's process and changes what selected Java framework APIs return
there. Anything that does not go through those methods in that process is not affected.

## General

- **Process-local only.** Native code (JNI, `libc`, direct binder transactions), other processes the app talks to (Play services, system services, its own `:remote` processes in scope or not), and servers are unaffected.
- **Requires scope.** A policy only applies if the app is also in AppGuard's LSPosed/Vector scope.
- **Start-up evaluation.** Hooks are installed only if the app has an enabled policy when its process starts. After enabling a policy for the first time, restart the app.
- **Detectability.** Hooking frameworks and AppGuard's presence can be detected by determined apps. AppGuard is a privacy tool, not an anti-detection tool.
- **Audit delivery.** Hooked processes send audit batches as an explicit broadcast and nothing is granted, so a scoped app does not learn that AppGuard is installed through package visibility. The receiver checks the sending uid and the packages it owns before it decodes the payload, stores an event only for a package that has an enabled policy, and writes to the database on a worker thread because a broadcast arrives on the main thread. Sender identity comes from `BroadcastReceiver.getSentFromUid()`, which exists from Android 14, so AppGuard needs Android 14 or newer (`minSdk` 34).

## Android ID

- Hooked: `Settings.Secure.getString(ContentResolver, "android_id")`.
- Advertising: `AdvertisingIdClient.getAdvertisingIdInfo` answers as an opted-out user: a zero id with limit tracking on. `App Set ID` and the Play services measurement APIs are not touched.
- DRM: `MediaDrm.getPropertyByteArray("deviceUniqueId")` returns 32 stable bytes derived from the app's seed, so licence-bound playback keeps one identity until the identity is rotated. Turning simulation on changes that id, so licences and downloads the app already obtained can stop working until it refreshes them. Other DRM properties are unchanged.
- Not covered: `ContentResolver.query()`/`call()` on the settings provider, `Settings.Secure.getStringForUser` (hidden), `Settings.System`/`Global` lookups of other identifiers, native reads.
- Android 8+ already gives each signing key and user a distinct ANDROID_ID; simulation replaces this already-scoped value with a stable synthetic one derived from a per-app seed. "Rotate identity" changes it.
- Restrict is not offered: there is no meaningful "no ID" response apps expect.

## Device info

- Hooked and set once when the process starts: `Build.MANUFACTURER`, `BRAND`, `MODEL`, `DEVICE`, `PRODUCT`, `BOARD`, `HARDWARE` (the last two follow the profile's device codename), `FINGERPRINT` (composed from the profile and the real release, build id and incremental) and `DISPLAY` (set to the real build id).
- Developer state: `adb_enabled`, `development_settings_enabled` in `Settings.Global` and `mock_location` in `Settings.Secure` read as `0`.
- Not covered: `Build.ID`, `TAGS`, `TYPE`, `INCREMENTAL`, `Build.VERSION.*`, system properties (`ro.product.*`, `SystemProperties`, `getprop`, native `__system_property_get`), WebView user agent, GPU/CPU strings, and server-side fingerprinting. An app that reads the real system properties will see the real phone.

## Location

- Hooked: `LocationManager.getLastKnownLocation`, `getCurrentLocation` (API 30+), `requestLocationUpdates` and `requestSingleUpdate` (LocationListener / PendingIntent forms), and `removeUpdates`.
- **Not covered: Google Play services `FusedLocationProviderClient`**, which most apps use. Its fixes are computed in the Play services process. Intercepting it in the app process (`LocationResult`, `Task<Location>`) is planned work and is not done.
- Not covered: GNSS status/measurements/NMEA listeners, Wi-Fi and cell scan results, IP geolocation, `Geocoder`, and photo EXIF data.
- Simulated fixes are not flagged as mock (`isMock() == false`). Restrict delivers nothing; it does not raise an error or report the provider as disabled.
- Simulation never changes system location settings or the device's real location. System services (emergency location, `com.android.phone`, `system_server`) are on a hard-coded never-hook list.

## Clipboard

- Hooked (read side only): `ClipboardManager.getPrimaryClip`, `getPrimaryClipDescription`, `getText`, `hasPrimaryClip`, `hasText`. Restrict makes the app see an empty clipboard.
- Never affected: writes (`setPrimaryClip`, `setText`, `clearPrimaryClip`). Pasting through the keyboard or a text field's context menu is done by the system and the IME, so it keeps working.
- Not covered: native code, and a `ClipboardManager` binder used directly through hidden APIs.
- Android 10+ independently blocks clipboard reads by apps that are not in the foreground with focus.
- Clipboard contents are never inspected or logged.

## Sensors

- Allow is **audit only**: registrations are logged when auditing is on, and data is never changed.
- Restrict hides the selected groups. They are removed from `getSensorList`, `getDefaultSensor` returns null, and `registerListener`/`requestTriggerSensor` return `false` (also for `Sensor` objects obtained earlier).
- Not covered: the NDK `ASensorManager`, WebView/JavaScript `devicemotion`/`deviceorientation` events, `getDynamicSensorList`, and the deprecated `SensorListener` bitmask API (logged, not filtered).
- No sensor-data simulation is offered.

## Wi-Fi network identity

- Restrict reports what Android shows apps without location permission: SSID `<unknown ssid>`, BSSID and MAC `02:00:00:00:00:00`, IP `0`, and no scan results.
- Simulate reports a stable, made-up router name and BSSID derived from the app's identity seed (rotating the identity changes them). Values Android has already redacted, such as `NetworkCapabilities` copies without location info, stay redacted, so the spoofing is not given away. Scans are empty and the IP address is unchanged.
- Connectivity is never changed. The public IP, DNS, native code (ioctl/netlink) and scan-result callbacks are not covered.
- `NetworkInterface.getHardwareAddress` is hooked, but the verification emulator exposes no interfaces to apps, so that path is unverified.

## VPN visibility

- Network → VPN → Default leaves VPN status unchanged. Restrict masks `NetworkCapabilities.hasTransport(TRANSPORT_VPN)` and filters conventional `tun`-number names from `NetworkInterface.getNetworkInterfaces()` in the selected app process.
- Selected VPN or proxy clients are listed under the same section. Their confirmed loopback ports are rejected for the selected app through root firewall rules; the client itself and other apps keep working. Ports are only blocked where the user confirmed them, root is required, and the rules cover TCP and UDP. Discovery maps listeners bound to every address onto loopback, so blocking applies to `127.0.0.1` and `::1` only.
- The clients selected for a policy are also hidden from that app's package queries; every other app still sees them.
- A blocked UDP send fails with `EPERM` inside `sendto`, while a port that is genuinely closed answers with ICMP port unreachable (`ECONNREFUSED` on the next call). An app that inspects the socket error can tell a blocked port from a closed one; TCP is indistinguishable, since both cases get a reset.
- It does not change routing or hide other indicators such as network capabilities, interface details, DNS, and the public exit IP. It is not a guarantee against VPN detection.

## Isolation (empty profile)

- With the empty profile on, the app's package queries see system packages and itself only. Hidden:
  `getInstalledPackages`, `getInstalledApplications`, `getPackageInfo` (both the name and the
  `VersionedPackage` overload), `getApplicationInfo`, `getPackageUid`, `queryIntentActivities`,
  `queryIntentServices`, `resolveActivity`, `resolveService`, `getPackagesForUid` and
  `getLaunchIntentForPackage`. A hidden package answers `NameNotFoundException` or `null`, exactly as
  an uninstalled one does, and its uid no longer maps to it.
- Not touched: starting intents, the system chooser, the file picker, `MediaStore` and file access, because
  those go through the system and the other app rather than through the querying process. Verified with the
  profile on: `resolveActivity(ACTION_OPEN_DOCUMENT)` still returns DocumentsUI.
- Consequence: an app that first asks which apps can handle `ACTION_SEND` sees preinstalled apps only, so a
  share button that is shown only when a third-party target exists can disappear. The system chooser itself
  still lists every installed app.
- Not covered: native code, other processes, package calls made by system services on the app's behalf, and
  the system's own app list.

## Contacts, call log & calendar

- Restrict answers `ContentResolver.query` for the selected providers (`com.android.contacts`, `contacts`, `call_log`, `com.android.calendar`) with an empty cursor. Requested columns are kept so column lookups still work. Without a projection, the real query runs, only its column names are kept, and the cursor is closed before any row is read.
- The runtime permission is not revoked. Writes, `ContentProviderClient` queries, the system contact picker, and data the app copied earlier are not affected.
- An app without the permission gets an empty result instead of a `SecurityException` while Restrict is on.

## Phone & SIM info

- Hooked: the TelephonyManager operator, operator-name, country, phone-number, GID1 and carrier-id getters; the SubscriptionManager subscription queries; the ServiceState operator getters (numeric and alpha long/short); and the MCC/MNC and operator-name getters of CellIdentityLte/Gsm/Wcdma/Nr/Tdscdma.
- ServiceState and CellIdentity are parcelable value objects the framework builds in the app process, so they are intercepted wherever the app obtains them: getServiceState, getAllCellInfo, NetworkRegistrationInfo and TelephonyCallback/PhoneStateListener callbacks. Hooking only the manager would leave their MCC/MNC real while the manager answered with the simulated carrier.
- Restrict looks like no SIM is inserted: empty operator, operator name and country, no phone number or GID1, unknown carrier id, no active subscriptions, and no MCC/MNC in ServiceState or the serving cell. SIM state, calls and mobile data are untouched.
- Simulate reports one of the built-in carrier profiles (MCC/MNC, name, country) on every path. The phone number stays hidden and the subscription list is empty, since each record carries the real carrier and number.
- Not covered: the SIM state, TAC, CI/ECI, PCI, EARFCN, the radio technology, cell signal strengths, and native or binder-level reads in the phone process.
- Country can still be inferred from the locale, time zone, IP address or location.

## Crash-loop protection

- Only uncaught Java exceptions within 60 s of start-up count. Native crashes and ANRs do not.
- The policy is suspended after 3 consecutive early crashes, whatever the cause, including bugs in the app itself. Saving the policy again re-arms it.
- The counter is a small file in the app's own `no_backup` directory, readable by that app.

## Restricted identifiers (not offered)

IMEI/MEID, the hardware serial, and the IMSI/ICCID are behind `READ_PRIVILEGED_PHONE_STATE` for ordinary apps since Android 10. AppGuard makes no claims about them.

## Reliability

- Configuration changes reach running apps within about 2 s, polled on the app's own thread when a hooked API is called. A changed file triggers one synchronous re-read of a few KB.
- Besides the automatic crash guard, recovery is manual: switch the app's policy off, use the kill switch, or disable the module in the manager. All three take effect at the app's next start at the latest.
