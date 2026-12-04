# Known limitations and unsupported APIs

AppGuard runs inside the target app's process and changes what selected Java framework APIs return
there. Anything that does not go through those methods in that process is not affected.

## General

- **Process-local only.** Native code (JNI, `libc`, direct binder transactions), other processes the app talks to (Play services, system services, its own `:remote` processes in scope or not), and servers are unaffected.
- **Requires scope.** A policy only applies if the app is also in AppGuard's LSPosed/Vector scope.
- **Start-up evaluation.** Hooks are installed only if the app has an enabled policy when its process starts. After enabling a policy for the first time, restart the app.
- **Detectability.** Hooking frameworks and AppGuard's presence can be detected by determined apps. AppGuard is a privacy tool, not an anti-detection tool.
- **Audit delivery.** Hooked processes send audit batches as an explicit broadcast and nothing is granted, so a scoped app does not learn that AppGuard is installed through package visibility. The receiver checks the sending uid and the packages it owns before it decodes the payload, stores an event only for a package that has an enabled policy, and writes to the database on a worker thread because a broadcast arrives on the main thread. Sender identity comes from `BroadcastReceiver.getSentFromUid()`, which exists from Android 14, so AppGuard needs Android 14 or newer (`minSdk` 34).
- The intake is bounded: one process-wide budget of 600 events per minute, at most eight batches waiting for the store, and a shared counter of dropped batches. A batch that is dropped for budget or a full queue is counted and logged as `uid` plus a count only — never as a list of package names.
- Event details are redacted when the event is created, if "hide sensitive values" is on: with it on, the stored detail was `[redacted]` and the synthetic value appeared nowhere in the database; with it off, the value is stored as is (measured 04.12.2026). The JSON/CSV export serializes exactly what is stored, so the same rule applies to those files and to the access notification, which shows the package and the API, not the event detail.
- Exporting the audit log asks for confirmation first: the file leaves the app, and with redaction off it can contain the values a policy restricted or simulated.

## Android ID

- Hooked: `Settings.Secure.getString(ContentResolver, "android_id")`, `ContentResolver.call(..., "GET_secure", "android_id")` and the settings provider as a query target — the address URI `content://settings/secure/android_id`, the secure table with the documented `name=?` filter (legacy and Bundle arguments, with or without a projection), and the same through a provider client. Every one of those returns the same synthetic value (measured 04.12.2026, all forms `equal`).
- Advertising: `AdvertisingIdClient.getAdvertisingIdInfo` answers as an opted-out user: a zero id with limit tracking on. `App Set ID` and the Play services measurement APIs are not touched.
- DRM: `MediaDrm.getPropertyByteArray("deviceUniqueId")` returns 32 stable bytes derived from the app's seed, so licence-bound playback keeps one identity until the identity is rotated. Turning simulation on changes that id, so licences and downloads the app already obtained can stop working until it refreshes them. Other DRM properties are unchanged.
- Not covered: an unfiltered `[value]` projection over the whole secure table (there is no name column to match a row against, so nothing is rewritten; measured: 143 rows, the real id still among them), `Settings.Secure.getStringForUser` (hidden), the deprecated `ContentResolver.call(String authority, …)` overload, `Settings.System`/`Global` lookups of other identifiers, user-qualified URIs of another user, and native reads.
- Android 8+ already gives each signing key and user a distinct ANDROID_ID; simulation replaces this already-scoped value with a stable synthetic one derived from a per-app seed. "Rotate identity" changes it.
- Restrict is not offered: there is no meaningful "no ID" response apps expect.

## Policy channel

- Every package gets its own preference file (`p_<hash>.xml`) that holds only its own record plus the shared global settings. The companion writes the file through root and makes it readable by that application's UID only (`0400`), because the framework's preference backend has no per-app access check: before this, any app in the module's scope could read one shared file and see every policy, its seed and its VPN client ports (measured 04.12.2026).
- The file name is derived from the package name (a public value), so the isolation is the file's owner, not the name: an app cannot read a neighbour's file, but it can predict what it would be called. Requires root and a compatible framework preference directory. Publication errors are reported without creating a shared copy.
- On publication, AppGuard checks the existing per-app filenames and removes obsolete files.

## Device info

- Hooked and set once when the process starts, all from one build record per profile: `Build.MANUFACTURER`, `BRAND`, `MODEL`, `DEVICE`, `PRODUCT`, `BOARD`, `HARDWARE` (the last two follow the profile's device codename), `ID`, `DISPLAY`, `TAGS`, `TYPE`, `HOST`, `USER`, `SOC_MODEL` (Android 12+, when the profile names one), `Build.VERSION.INCREMENTAL`, and a `FINGERPRINT` composed as `brand/product/device:release/id/incremental:type/tags` from that same record. `Build.VERSION.SDK_INT`, `SDK` and `RELEASE` are not changed, so an app checking the API level still sees the real one.
- The fields are written and then read back; if any of them does not take the value, everything this call changed is put back and the attempt is recorded as failed, so a half-applied identity is never reported as applied. A live policy change cannot rewrite them (apps cache `Build`), so the editor reports "restart required" and the next start applies the new record.
- Developer state: `adb_enabled`, `development_settings_enabled` in `Settings.Global` and `mock_location` in `Settings.Secure` read as `0`.
- Not covered: the rest of `Build.VERSION` (`RELEASE`, `SDK_INT` and the security patch level stay real by design), system properties (`ro.product.*`, `SystemProperties`, `getprop`, native `__system_property_get`), WebView user agent, GPU/CPU strings, and server-side fingerprinting. An app that reads the real system properties will see the real phone.

## Location

- Hooked: `LocationManager.getLastKnownLocation`, `getCurrentLocation` (API 30+), `requestLocationUpdates` and `requestSingleUpdate` (LocationListener / PendingIntent forms), and `removeUpdates`.
- **Not covered by the hooks: Google Play services `FusedLocationProviderClient`**, which most apps use. Its fixes are computed in the Play services process. Intercepting it in the app process (`LocationResult`, `Task<Location>`) is planned work and is not done.
- Restrict can additionally revoke Android location permissions. This is a package-manager operation for the selected app and Android user, not a hook. Android may stop the process; coordinates the app already has are not erased. Disabling the policy does not grant any permission back. The app can ask again, or you can grant access in Android Settings. If access is granted while the restriction remains enabled, it can work until AppGuard checks the policy again.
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
- The dynamic sensor list (`getDynamicSensorList`) is filtered the same way as the normal list, but the test device has no dynamic sensor, so the filtering itself is unverified; only the hook installation was observed (`getDynamicSensorList=1`).
- Not covered: the NDK `ASensorManager`, WebView/JavaScript `devicemotion`/`deviceorientation` events, and the deprecated `SensorListener` bitmask API (logged, not filtered).
- No sensor-data simulation is offered.

## Wi-Fi network identity

- Restrict reports what Android shows apps without location permission: SSID `<unknown ssid>`, BSSID and MAC `02:00:00:00:00:00`, IP `0` from `WifiInfo`, and no scan results.
- The IP address of the Wi-Fi network itself is not hidden: `ConnectivityManager.getLinkProperties(...).getLinkAddresses()` still listed the wlan0 IPv4 while `WifiInfo.getIpAddress()` returned `0` (measured 04.12.2026, `same_as_wifiinfo=true` under Allow and the same address under Restrict). Restrict hides what the Wi-Fi APIs answer; it does not remove the network's addresses.
- Simulate reports a stable, made-up router name and BSSID derived from the app's identity seed (rotating the identity changes them). Values Android has already redacted, such as `NetworkCapabilities` copies without location info, stay redacted, so the spoofing is not given away. Scans are empty and the IP address is unchanged.
- Connectivity is never changed. The public IP, DNS, native code (ioctl/netlink) and scan-result callbacks are not covered.
- `NetworkInterface.getHardwareAddress` is hooked, but the verification emulator exposes no interfaces to apps, so that path is unverified.

## VPN visibility

- Network → VPN → Default leaves VPN status unchanged. Restrict masks `NetworkCapabilities.hasTransport(TRANSPORT_VPN)` and filters conventional `tun`-number names from `NetworkInterface.getNetworkInterfaces()` in the selected app process.
- A reinstall keeps the policy but changes the UID: the chain of the old UID is removed and a new one installed the next time AppGuard starts. `PACKAGE_*` broadcasts do not reach a manifest receiver on Android 16, so package changes are not reconciled while AppGuard is closed, and bringing an already running process to the front is not enough.
- Chains are named `AGVPN_<installTag>_<uid>`, where the tag is derived from the installing application id: the preview and the release build can be installed side by side and each owns its own chain for the same target UID, so removing a policy in one does not disarm the other. Only the chains this installation wrote into `files/firewall-owned.json` are ever removed.
- Chains written by an older version, which had no tag (`AGVPN_<uid>`), are reported as not owned and left in place; they are duplicates of the tagged rules once the policy is applied again and can be deleted by hand. A chain found in the kernel but missing from that record — another AppGuard build (preview vs release) or rules made by hand — is reported in the editor as not owned and left alone.
- With nothing to apply and nothing owned, no root command runs at all, so a first start without port rules does not load a shell.
- Selected VPN or proxy clients are listed under the same section. Their confirmed loopback ports are rejected for the selected app through root firewall rules; the client itself and other apps keep working. Ports are only blocked where the user confirmed them, root is required, and the rules cover TCP and UDP. Discovery maps listeners bound to every address onto loopback, so blocking applies to `127.0.0.1` and `::1` only.
- The clients selected for a policy are also hidden from that app's package queries; every other app still sees them.
- A blocked UDP send fails with `EPERM` inside `sendto`, while a port that is genuinely closed answers with ICMP port unreachable (`ECONNREFUSED` on the next call). An app that inspects the socket error can tell a blocked port from a closed one; TCP is indistinguishable, since both cases get a reset.
- It does not change routing or hide other indicators such as the public exit IP. It is not a guarantee against VPN detection.
- DNS resolvers are rewritten only for the VPN's own link (`tun*`/`wg*`), and only when that link hands out a private or CGNAT resolver. Measured 04.12.2026: before that check, VPN Restrict replaced the Wi-Fi router's resolver on wlan0 with `1.1.1.1`/`1.0.0.1` (`private=0 public=2`); after it, the Wi-Fi resolver is untouched (`private=1`) while the policy is still RESTRICT.
- A `NetworkCallback.onCapabilitiesChanged` receives the real `NetworkCapabilities` inside its own call: an after-hook can only replace an argument that has already been delivered, so that path stays visible. Reads through `ConnectivityManager.getNetworkCapabilities` after the callback are sanitized. The earlier hook on the callback changed nothing and was removed.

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

- Restrict answers `ContentResolver.query` and `ContentProviderClient.query` for the selected providers (`com.android.contacts`, `contacts`, `call_log`, `com.android.calendar`) with an empty cursor. Requested columns are kept so column lookups still work. Without a projection, the real query runs, only its column names are kept, and the cursor is closed before any row is read.
- The runtime permission is not revoked. Writes, the system contact picker, and data the app copied earlier are not affected.
- An app without the permission gets an empty result instead of a `SecurityException` while Restrict is on. The same applies to a query with an explicit projection: it is answered without asking the provider, so a provider error is hidden too.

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
