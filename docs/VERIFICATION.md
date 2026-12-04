# Feature verification checklist

Every result below came from the probe app on the environment in
[COMPATIBILITY.md](COMPATIBILITY.md). In each case the value the app received was compared with
module-off behavior; a hook being registered was never counted as enforcement.

Setup: AppGuard scope = {AppGuard, `io.github.imkamaran.agprobe` (*target*), `io.github.imkamaran.agprobe.control` (*control*)}.
Only *target* has a policy. Config is installed with `tools/verify/setcfg.sh`, and probes run with
`tools/verify/probe.sh`. Read results with `adb logcat -s AGProbe:I`.

## Baseline (module on, no policy)

| Probe | target | control |
|---|---|---|
| `android_id` | `19d11579d10c1bf1` | `19d11579d10c1bf1` |
| `build` | `Google\|google\|sdk_gphone64_x86_64\|emu64xa\|sdk_gphone64_x86_64` | same |
| location (all paths) | `37.4220,-122.084` (emulator GPS) or null before first fix | same |

## Results

| # | Check | Config | Expected | Observed | Result |
|---|---|---|---|---|---|
| 1 | Android ID simulation | `config_simulate.json` | `47ee033178e20fbc` (SHA-256 derivation, computed independently in Python) | `47ee033178e20fbc` | ✅ |
| 2 | Android ID stable across restarts | same, 6+ process restarts | same value every time | identical in every run | ✅ |
| 3 | Device profile | `galaxy_s23` | `samsung\|samsung\|SM-S911B\|dm1q\|dm1qxxx` | identical | ✅ |
| 4 | `getLastKnownLocation` gps/network/fused, Simulate | 48.8584, 2.2945, acc 12, alt 35 | synthetic fix, correct provider | all three providers returned the fix | ✅ |
| 5 | `getCurrentLocation`, Simulate | | synthetic fix via executor | ✅ | ✅ |
| 6 | `requestLocationUpdates` + `LocationListener`, Simulate | | 1 Hz synthetic fixes, stops on `removeUpdates` | 3 fixes, then removed | ✅ |
| 7 | `requestLocationUpdates` + `PendingIntent`, Simulate | | fixes in `KEY_LOCATION_CHANGED` | 2 fixes, then removed | ✅ |
| 8 | Restrict, live switch (no restart, same pid) | `config_restrict.json` | last=null, current=null, no update fixes | as expected; Android ID back to real | ✅ |
| 9 | Kill switch, live | `config_kill.json` | ID and location real; Build fields stay (start-up only) | as expected | ✅ |
| 10 | Kill switch, after restart | | everything real; no hooks installed | as expected; no `applying policy` log line | ✅ |
| 11 | **Negative:** control app in scope without policy | any | real values everywhere, no hooks, no events | as expected in every run | ✅ |
| 12 | Corrupt policy record in shared prefs | edited as root | fail open, diagnostic log | real values; `corrupt policy record` | ✅ |
| 13 | Unsupported schema (99) | edited as root | fail open | real values; `unsupported schema 99` | ✅ |
| 14 | Corrupt companion `config.json` | truncated JSON | AppGuard starts, quarantines the file, publishes no policies | as expected; `config.corrupt.json` kept | ✅ |
| 15 | Audit delivery | | events stored with authenticated pid; hook status recorded | as expected after the visibility fix (below) | ✅ |
| 16 | Audit coalescing / one decision per call | 12 `requestLocationUpdates` overloads hooked | 1 event per app call | 2 app calls → 2 events; 3 `getLastKnownLocation` → count 3 | ✅ |
| 17 | UI → shared config | toggle Android ID mode in the editor | published record changes immediately | `ALLOW` → `SIMULATE` observed in `policies.xml` | ✅ |
| 18 | UI screens render with live data | Home, Apps, Policy editor, Audit, Settings | — | screenshots checked | ✅ |
| 19 | VPN transport query, Restrict | `vpnVisibility: RESTRICT` | `hasTransport(TRANSPORT_VPN)` false in target, real in control | `vpn=false notVpn=true transportInfo=null` in target; `vpn=true notVpn=false transportInfo=VpnTransportInfo` in control | ✅ |
| 20 | Interface enumeration, Restrict | same | `tun0` and aliases (`tun0:1`) absent from `NetworkInterface.getNetworkInterfaces()` | target: `ccmni1,ccmni2,dummy0,lo,wlan0` while the system had `tun0` | ✅ |
| 23 | Objects returned by ConnectivityManager, Restrict | RESTRICT, real tunnel up (`tun0`) | hidden fields clean too, and `tun0` absent from interface enumeration | target `vpn_deep=fieldInfo=null vpnBit=false`; `vpn_visibility=vpn=false notVpn=true transportInfo=null`; `ifaces=ccmni1,ccmni2,dummy0,lo,wlan0` while the system had `tun0` | ✅ |
| 21 | Selected client port blocking | RESTRICT + `su.happ.proxyutility` ports 10808/10085 | target cannot connect; other apps unaffected | target `ECONNREFUSED`; control app (no client) `reachable:10808`; `AGVPN_<uid>` chains present for IPv4 and IPv6 | ✅ |
| 22 | Rules follow configuration | policy removed / mode changed | chains removed, no stale rules | stale `AGVPN_*` chains removed by the reconcile pass | ✅ |
| 24 | UDP loopback blocking | RESTRICT + client `io.github.imkamaran.agprobe` listening on UDP `127.0.0.1:56401` | target cannot send; the same datagram reaches the client with the policy off | on: target `sendto failed: EPERM`, listener logged nothing; off: listener `udp_received from=/127.0.0.1:41803 bytes=4`, target `silent:56401` | ✅ |
| 25 | TCP-only chains gain UDP rules | chains installed by the previous build | same endpoints, rules now cover both protocols | `AGVPN_10339`/`AGVPN_10342` rewritten in place from `-p tcp` only to `-p tcp` + `-p udp`, endpoints unchanged | ✅ |
| 19 | Sensor Restrict (motion + compass) | `config_restrict_clip_sensors.json` | list hides restricted types; default accel null; light still works | list 18 → 7; `default_accel=null`; light `returned=true` | ✅ |
| 20 | Sensor Restrict, cached `Sensor`, live switch | Allow → Restrict, same pid | registration refused | `returned=false`, 0 events (30 events under Allow) | ✅ |
| 21 | Sensor Allow = audit only | `config_sensors_audit.json` | data untouched; registrations logged | 30 events in 2 s; `registered accelerometer`/`light` events | ✅ |
| 22 | **Negative:** control app sensors | any | unchanged | 18 sensors, 30 events in 2 s | ✅ |
| 23 | Clipboard Restrict | `config_restrict_clip_sensors.json` | target reads empty; its write still works | `has=false text=null`; control then read the target's text | ✅ |
| 24 | Clipboard baseline with Allow | `config_all_allow.json` | target reads its own clip | `has=true text=agprobe-…` | ✅ |
| 25 | Crash guard trips | 3 start-up crashes (`probe=crash`) | 4th start unmodified, status reported | counter 100;1→3; real read; `suspended by crash guard` | ✅ |
| 26 | Crash guard re-arms | policy re-saved (revision 101) | policy enforced again | `has=false` | ✅ |
| 27 | Dark mode | Settings → Appearance → Dark | theme + bar icons switch; persisted | screenshots; `"ui":{"theme":"DARK"}` in private config only | ✅ |
| 28 | Network/contacts/phone baseline with Allow (`probe=privacy`) | Allow ×3 | real values | SSID `"AndroidWifi"`, 1 scan result, 1 row per provider, T-Mobile 310260, number present | ✅ |
| 29 | Wi-Fi Restrict | network Restrict | no Wi-Fi details | `<unknown ssid>`, BSSID `02:00:…`, IP 0, 0 scan results | ✅ |
| 30 | Wi-Fi Simulate | network Simulate | synthetic router; Android's own redaction kept | `"FRITZ!Box EEEB"`, `58:57:36:89:58:c6`; `getTransportInfo` still `<unknown ssid>`; 0 scans | ✅ |
| 31 | Contacts/call log/calendar Restrict | all sources | 0 rows, columns kept | 0 rows with projection (2 cols) and without (36/41/79 cols) | ✅ |
| 32 | Contacts sources, live UI change | untick Calendar in editor, same pid | calendar visible, contacts still hidden | calendar 1 row, contacts 0 rows | ✅ |
| 33 | Phone Restrict | telephony Restrict | no SIM info | empty operator/country, carrier id -1, number null, 0 subscriptions | ✅ |
| 34 | Phone Simulate | `vodafone_uk` | Vodafone UK, number hidden | 23415 / Vodafone UK / gb; number null | ✅ |
| 35 | **Negative:** control app with Allow policy | any | real values | identical to baseline in every run | ✅ |
| 36 | Audit sender check | probe app sends forged events for `com.yourvpndead`, a package it does not own | rejected, no row in the store | `dropped uid=10339 events=1 own=[io.github.imkamaran.agprobe]`; 0 forged rows in `audit.db` | ✅ |
| 37 | Audit write off the main thread | the same batches | stored by a worker thread | `stored uid=10339 accepted=11 thread=AppGuard-audit-store` (main thread id 12958, writer 13099) | ✅ |
| 38 | State after a real reboot | device rebooted with the tunnel up, AppGuard not opened | `BootReceiver` republishes the configuration and re-applies the rules; audit keeps working | `BootReceiver` started at boot; `AGVPN_10339`/`AGVPN_10342` had every port as tcp+udp pairs; `stored uid=10339 accepted=11 thread=AppGuard-audit-store`; `vpn_visibility=vpn=false notVpn=true transportInfo=null` with `tun0` up | ✅ |
| 39 | Port blocking against a real running client | `llc.itdev.incy` (uid 10343) listening on `127.0.0.1:10808`; policy of `io.github.imkamaran.agprobe` blocks that port | target refused, other apps still reach the client | target `ECONNREFUSED` after 1500 ms; control app (no client in policy) `reachable:10808` | ✅ |
| 40 | Audit into a force-stopped AppGuard | `am force-stop` the module app, then a scoped app reports | the broadcast starts the app and the batch is stored | `Start proc … appguard.preview … for broadcast {…/audit.AuditReceiver}` then `stored uid=10339 accepted=10 thread=AppGuard-audit-store` | ✅ |
| 41 | Empty profile, package queries | `isolation.emptyProfile` on; probe app holds `QUERY_ALL_PACKAGES` | third-party packages disappear, system packages and the app itself stay | before: `total=352 third=67 other=true self=true appguard=[…preview]`; after: `total=286 third=1 other=false self=true appguard=[]` | ✅ |
| 42 | File picker and share targets under the empty profile | same | SAF still resolves; only third-party share targets are hidden | `openDocuments=com.google.android.documentsui`; `send=` preinstalled apps only (`bluetooth`, `gms`, `messaging`, `keep`, `talkback`, `smartcenter`) instead of 30+ apps | ✅ |
| 43 | Isolation hook status and audit | same | the feature reports itself and the restricted calls are logged | `hook: ISOLATION hooked: PackageManager queries`; events `getInstalledApplications RESTRICTED`, `PackageManager queries RESTRICTED`, `queryIntentActivities RESTRICTED` | ✅ |
| 44 | Presence checks under the empty profile | same; `getPackageUid` and the `VersionedPackage` overload of `getPackageInfo` for a hidden app | both must answer as if it is not installed, while a system package still answers | before the fix: `uid=10342 versioned=true`; after: `uid=-1 versioned=false uidPkgs=[] gmsPkgs=[com.google.android.gms]`; with the profile off everything is normal again (`uid=10342`, `uidPkgs=[com.yourvpndead]`) | ✅ |
| 45 | Simulated device profile, full Build | `deviceInfo: SIMULATE`, `pixel_7`, probe app | all identity fields agree on the profile | simulated: `panther\|panther\|BP2A.250605.031.A3\|google/panther/panther:16/BP2A.250605.031.A3/2610281604:user/release-keys`; control app: `Galaga\|mt6878\|B4.1-261028-1604\|Nothing/Galaga/Galaga:16/…` | ✅ |
| 46 | Developer state looks stock | same | ADB, developer options and mock location read as off | simulated: `adb=0 dev=0 mock=0`; control: `adb=1 dev=1 mock=0` | ✅ |
| 47 | Advertising and DRM identifiers | `androidId: SIMULATE` + valid seed | zero ad id with limit tracking on; 32 stable DRM bytes | probe: `id=00000000-0000-0000-0000-000000000000 limit=true` (control: the library's own id); `drm=len=32 head=8e39dbbb7ed94c97`, equal to the value derived independently from the seed | ✅ |

Found and fixed during verification: on Android 11+ the audit provider was invisible to hooked apps (`Unknown authority`). It was replaced by an explicit broadcast authenticated with `BroadcastReceiver.getSentFromUid()`, so audit delivery no longer requires any permission or URI grant and scoped apps do not see AppGuard in their package list.

## Not verified

- `requestSingleUpdate` (hooked, not called by the probe).
- `NetworkInterface.getHardwareAddress` (hooked; the emulator returns no interfaces to apps).
- `ContentResolver.query` with a `Bundle` query argument and `TelephonyManager.getGroupIdLevel1`/`getSimSpecificCarrierId*` (hooked, not called by the probe).
- `ClipboardManager.getText`/`hasText` and `SensorManager.requestTriggerSensor` (hooked, not called by the probe).
- Android 10–13 and 15+, real arm64 hardware, and LSPosed (non-Vector).
- Behavior after a device reboot. The boot-time grant renewal is implemented but untested.
- Release-build APK on the device (only the debug build was installed; the code is identical, with no minification).
- JSON/CSV export through the system file picker. The formatting is unit-tested; the SAF flow wasn't driven on the device.

## Performance (emulator, median of 7×5000 calls, 3 process runs; µs per call)

| Call | Control (unhooked) | Target, Allow, default audit | Target, Allow, verbose audit | Target, Simulate |
|---|---|---|---|---|
| `Settings.Secure.getString(android_id)` | ~15 | ~26 | ~35 | ~18 (no settings-provider lookup) |
| `getString` (other key) | 36–55 | within noise | within noise | within noise |
| `getLastKnownLocation` | 770–1400 | no measurable increase | no measurable increase | no measurable increase |

The x86_64 emulator is noisy at this scale, so treat these as orders of magnitude. Hooks for methods an app doesn't call cost nothing, and apps without a policy have no hooks at all.
