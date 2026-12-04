# Feature verification checklist

Every result below came from the probe app on the environment in
[COMPATIBILITY.md](COMPATIBILITY.md). In each case the value the app received was compared with
module-off behavior; a hook being registered was never counted as enforcement.

Setup: AppGuard scope = {AppGuard, `io.github.imkamaran.agprobe` (*target*), `io.github.imkamaran.agprobe.control` (*control*)}.
Only *target* has a policy. Config is installed with `PKG=<applicationId> tools/verify/setcfg.sh`
(it backs up the device config, refuses an unreadable or invalid one, and verifies the write by
reading it back), and probes run with `tools/verify/probe.sh`. Read results with
`adb logcat -s AGProbe:I`. Both scripts take `USER_ID` (default 0).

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
Rows 48-53 were measured on the owner's Nothing A001 (Android 16, BP2A.250605.031.A3), KernelSU, Vector 2.2 (Xposed API 102), user 0, with the debug build of commit `337c42f` plus the provider-client adapter. `agprobe` (*target*) and `agprobe.control` (*control*) both held `READ_CONTACTS`, `READ_CALL_LOG`, `READ_CALENDAR`; only *target* had a policy. Only row counts and column counts were recorded, never rows.

| # | Check | Config | Expected | Observed | Result |
|---|---|---|---|---|---|
| 48 | Contacts baseline, all five query forms | `config_contacts_allow.json` | target reads the real rows | target and control: `contacts` 66 rows; five forms: resolver with projection (2 cols), resolver without (41 cols), provider client legacy (2), client `Bundle` (2), client without projection (41) | ✅ |
| 49 | Call log + calendar baseline | same | real rows on both | `calllog` 9 rows (2/43 cols), `calendar` 37 rows (2/79 cols), identical in target and control | ✅ |
| 50 | Contacts/call log/calendar Restrict, target only | `config_contacts_restrict.json` | 0 rows, columns kept, control unchanged | target: all three providers 0 rows through all five forms with the same column counts (2/41, 2/43, 2/79); control unchanged (66/9/37) | ✅ |
| 51 | Provider-client adapter is really installed | same | one guard on both classes, one event per call | audit `hook:CONTACTS` = `ContentResolver.query overloads: 3; ContentProviderClient.query overloads: 3`; 2 resolver calls → one event with count 2, 3 client calls → one event with count 3, no duplicates | ✅ |
| 52 | Mode change without restart | Restrict → Allow, same pid 18174 | newly created cursors follow the new mode | 0 rows before, 66 rows after, same process | ✅ |
| 53 | Restrict with `READ_CONTACTS` revoked | `config_contacts_restrict.json`, permission revoked with `pm revoke` | documented short-circuit: the projection form hides the error, the no-projection form keeps it | `contacts.projection=rows=0 cols=2`; `contacts.all_columns=error:SecurityException:Permission Denial …`; the provider client cannot be acquired without the permission (`contacts.client=error:SecurityException`) | ✅ (limit documented) |
Rows 54-67 were measured on the same Nothing A001 / Android 16 / Vector 2.2 device, user 0, with the `io.github.imkamaran.appguard.preview` build of this change. `agprobe` (*target*) held `ACCESS_FINE_LOCATION` and `ACCESS_COARSE_LOCATION`; `agprobe.control` (*control*) had no policy. The permissions were revoked and granted back through the editor's switch, not by shell.

| # | Check | Config | Expected | Observed | Result |
|---|---|---|---|---|---|
| 54 | System denial applied from the editor | `location: RESTRICT`, `systemDenial: true`, confirmation dialog | both permissions withdrawn, journal written before the action | dialog listed package, user 0 and both permissions; `dumpsys` then reported `ACCESS_FINE_LOCATION: granted=false` and `ACCESS_COARSE_LOCATION: granted=false`; `system-denial.json` holds `state=APPLIED`, `original` both granted, `observed` both denied, `app-op` observation and the install identity | ✅ |
| 55 | What the app gets under the denial | same | `SecurityException`, no silent null | target: `last.gps=error:SecurityException:uid 10339 does not have android.permission.ACCESS_COARSE_LOCATION or ACCESS_FINE_LOCATION` and the same for `network` and `fused`; control with the permission but no policy: `last.*=null`, no error | ✅ |
| 56 | Restore from the editor | switch off → confirmation | both permissions granted back | `ACCESS_FINE_LOCATION: granted=true`, `ACCESS_COARSE_LOCATION: granted=true`; journal `state=RESTORED`, note `granted back` | ✅ |
| 57 | Reinstall after the denial, then restore | apply, `adb install -r` the probe app, then restore | nothing is granted, the record turns into a conflict | `ACCESS_*_LOCATION: granted=false` stayed; journal `state=CONFLICT`, note `the app was updated or reinstalled after AppGuard changed the permissions`; the editor shows the conflict and clears the switch | ✅ |
| 58 | A user-fixed permission is left alone | `pm set-permission-flags … ACCESS_FINE_LOCATION user-fixed`, then the denial | FINE stays granted, COARSE is withdrawn, the record is partial with the reason | FINE `granted=true` with `USER_FIXED`, COARSE `granted=false`; journal `state=PARTIAL`, note `FINE_LOCATION: USER_FIXED by the user or the device policy`; editor: "Применено частично…" plus the reason (before the fix it claimed a full denial) | ✅ |
| 59 | Restoring while the other permission is user-fixed | same, then restore | only the withdrawn COARSE comes back | COARSE `granted=true`, FINE untouched with `USER_FIXED`; journal `state=RESTORED`. The first version refused with a conflict over FINE; the check was written for exactly that and the rule now only looks at permissions it would grant | ✅ |
| 60 | An app that never had the permission | policy on `agprobe.control` (FINE and COARSE denied), denial applied and restored | nothing is revoked, nothing is granted, the record says so | apply: no `pm` action, journal `original` both false, `state=APPLIED`, editor "Системный отказ применён: разрешений на местоположение нет."; restore: `state=RESTORED`, note `no location permission was granted before`, both still `granted=false` | ✅ |
| 61 | Deleting the policy | denial applied, then "Delete policy" | the permissions come back before the policy disappears | after the delete: both `granted=true`, journal `state=RESTORED` (note `granted back`), the probe policy is gone from `config.json` | ✅ |
| 62 | After a reboot | denial applied, `adb reboot` | the revocation and the journal survive; restore still works | after boot: `ACCESS_*_LOCATION: granted=false`, journal `state=APPLIED` with the same install identity; the editor shows the applied state and restore granted both back (`state=RESTORED`) | ✅ |
Rows 63-67 were measured with the module **not injected**. The cause was found afterwards and is not
Vector: OriginSU (KernelSU Next) injects Zygisk modules with its own engine, and its boot guard counts
a boot as failed when the readiness check does not see the state file it expects. The engine writes
`"state": 0`, the check greps for `"state": "0"`, so three boots in a row were declared failed and the
engine latched itself off (`OriginZygisk: latched off after 3 failed boots`) — after that no process
was injected at all, while `vectord`, `cli status` and the module list kept looking healthy.
`originzygiskctl bootguard reset` plus a one-character-class fix in
`/data/adb/ksu/originzygisk/launch.sh` (`grep -Eq '"state": *"?0"?'`) brings injection back; the
step-by-step is in [OWNER_CHECKS](OWNER_CHECKS.md#0-подготовка). The denial is companion-side, so it
worked in that state too — and still does; every hook-dependent check was blocked.

| # | Check | Config | Expected | Observed | Result |
|---|---|---|---|---|---|
| 63 | Denial without the hook runtime | module inactive, policy `location: RESTRICT` for the probe | the denial is independent of hooks | editor: apply → both `ACCESS_*_LOCATION: granted=false`, journal `state=APPLIED`, no hook needed | ✅ |
| 64 | One permission granted back by hand | same, `pm grant … ACCESS_FINE_LOCATION` | the other one is restored, the manual grant is not touched | restore → COARSE `granted=true`, FINE untouched, journal `state=RESTORED`, no conflict | ✅ |
| 65 | A fixed permission | `pm set-permission-flags … ACCESS_COARSE_LOCATION user-fixed`, then restore | nothing is granted, the record is a conflict | both stayed `granted=false`; journal `state=CONFLICT`, note `COARSE_LOCATION was fixed by the user or the device policy`; editor shows the conflict | ✅ |
| 66 | The app is uninstalled | apply, `adb uninstall` with the editor open, then restore | a conflict that names the cause, nothing granted | journal `state=CONFLICT`, note `the app is no longer installed; reinstall it first`. Before the fix this path returned a generic "could not read the permissions" failure and kept the record `APPLIED` | ✅ (fixed) |
| 67 | Drift after a change outside AppGuard | apply, then `pm grant` both while the editor is open, then return to the screen | the screen stops claiming "no permission is granted" | "Дрейф: FINE_LOCATION, COARSE_LOCATION снова выдано, изменено вне AppGuard. Запись ниже больше не совпадает с Android." The record stays `APPLIED`; before the fix the screen kept the stale "applied" line | ✅ (fixed) |
| 68 | Injection after the boot-guard reset | `originzygiskctl bootguard reset`, `adb reboot`, then the contacts check | hooks install again in every scoped process | `state.json` has `"zygote": {"64": 1}` and both `hma_oss_zygisk`/`zygisk_vector` in `rezygiskd.modules`; target under Restrict returned 0 rows in all five query forms with the same column counts (2/41), control 66 rows | ✅ |
| 69 | Call log and calendar under Restrict, re-run | `contacts: RESTRICT` (all three sources) on the target | 0 rows, control unchanged | target `calllog` 0 rows (2/43), `calendar` 0 rows (2/79) through resolver and provider client; control 9 and 37 rows with the same columns | ✅ |
| 70 | Hooks inside a real third-party app | `com.whatsapp` in scope, `contacts: RESTRICT`, audit on, cold start | hooks install, no crash, the install status is recorded | `VectorLegacyBridge: AppGuard: applying policy to com.whatsapp`; 11 `HOOK_INSTALLED` rows for uid 10306, all `ok=1`, contacts `ContentResolver.query overloads: 3; ContentProviderClient.query overloads: 3`; the app stopped at its own registration screen, so it queried no contacts | ✅ (installation only) |

| 71 | Recovery screen after the policy is gone | denial applied from the editor, then the policy removed from `config.json` with the test scripts (not through the editor, which restores on delete) | the record is still listed and can be restored without the policy | the app showed the record under "Отозванные права Android" with "Системный отказ применён: разрешений на местоположение нет."; `dumpsys` still reported both grants false, and the probe app had no policy left | ✅ |
| 72 | Restore from that screen | tap "Вернуть разрешения" → confirm | both permissions granted back, the list empties | snackbar "Разрешения возвращены.", `ACCESS_FINE_LOCATION: granted=true` and `ACCESS_COARSE_LOCATION: granted=true`, the section then reads "Ничего не отозвано." | ✅ |

| 73 | One-command verdict for target and control | `config_contacts_restrict.json`, `tools/verify/verdict-check.sh` | every probe states PASS/FAIL itself, the config comes back | target `verdict.contacts=PASS expect=restrict` (0 rows in all five forms), control `PASS expect=allow` (66); the same for `calllog` (0 vs 9) and `calendar` (0 vs 37); exit 0; the config was restored from the backup the run wrote | ✅ |
| 74 | A wrong expectation must fail | same config, `contacts:allow:allow` | the runner cannot pass by accident | target `verdict.contacts=FAIL expect=allow projection=0 …`, control `PASS`, exit 1 | ✅ |
| 75 | The same policy in the app's second process | `contacts@remote:restrict:allow` | hooks install in `:remote` and the policy applies there too | `remote.process=13962`, `VectorLegacyBridge: applying policy to … (process …:remote)`, target `remote.contacts.projection=rows=0` `PASS expect=restrict`, control 66 rows `PASS expect=allow` | ✅ |
| 76 | Simulate compared against the marker | `config_simulate.json`, `MARKER=47ee033178e20fbc` then `MARKER=48.8584,2.2945` | target matches the marker, control does not | `android_id`: target `PASS expect=simulate`, control `PASS expect=allow` (differs); `last`: target all three providers `PASS expect=simulate`, control `PASS expect=allow` (no provider returned the synthetic value) | ✅ |
| 77 | Clipboard, all five read methods plus the write | `config_restrict_clip_sensors.json`, `clip_all` | target reads nothing through any method, control reads its own marker | target: write `agprobe-85601`, then `getPrimaryClip=null hasPrimaryClip=false getPrimaryClipDescription=null getText=null hasText=false`, `PASS expect=restrict`; control read back `agprobe-96060` through all five, `PASS expect=allow` | ✅ |
| 78 | Sensor list, same run | same config, `sensors` | restricted groups gone, other sensors kept | target `total=13 accel=0 orientation=0 light=1`, `PASS expect=restrict`; control `total=26 accel=1 orientation=1`, `PASS expect=allow` | ✅ |

| 79 | Phone and SIM: every subscription list and the number getter | `READ_PHONE_STATE` and `READ_PHONE_NUMBERS` granted, telephony ALLOW → RESTRICT | under Allow the real record is visible, under Restrict nothing | Allow: `phone.number=+79…`, `phone.number_v33=+79…`, `subs=count=2 first=t2`, `subs_complete=2`, `subs_all=2`, `subs_count=2`. Restrict: all lists `0`, `subs_count=0`, `number=null`, `number_v33=null`, operator/country empty, `carrier=id=-1 name=null` | ✅ |
| 80 | Phone and SIM, Simulate | `telephony: SIMULATE`, `vodafone_uk` | simulated carrier, number hidden | `sim=23415 simName=Vodafone UK simIso=gb`, `net=23415 …`, `carrier name=Vodafone UK`, `number=null`, `number_v33=null`, lists `0` | ✅ |
| 81 | A SubscriptionInfo kept across a live policy change | Allow run keeps the object in a static, then the policy is switched to Restrict in the same process (pid 19099) | the old value object stops answering | before: `count=2 first=t2`, `kept=true`; after the switch in the same pid: `number=null carrier=null display=null country=null` | ✅ |
| 82 | Ad id error is not turned into a success | `identifiers: SIMULATE`, probe stub answers normally and then throws | the synthetic opt-out on success, the app's own error on failure | normal: `id=00000000-0000-0000-0000-000000000000 limit=true`; with `adsError`: `error:InvocationTargetException`, not the zero id (before the fix the hook replaced the result unconditionally) | ✅ |
| 83 | Dynamic sensor list | `sensors: RESTRICT` | the hook is installed, filtering is observable if a dynamic sensor exists | audit `overloads hooked: getSensorList=1, getDynamicSensorList=1, …`; `sensors.dynamic=count=0` — this device has no dynamic sensor, so the filter itself stays unverified | ✅ installed / ⚠ unverified |
| 84 | Wi-Fi local IP: WifiInfo vs LinkProperties | network ALLOW vs RESTRICT, `wifi` probe | what the promise covers | Allow `net.linkprops=iface=wlan0 ipv4=1 same_as_wifiinfo=true`; Restrict `wifi.info ip=0` but `ipv4=1 same_as_wifiinfo=false` — the network's address is still readable through `LinkProperties`, so the promise was narrowed in the UI and LIMITATIONS instead of the contract being broken | ✅ (gap documented) |
| 85 | DNS rewrite scoped to the VPN link | `vpnVisibility: RESTRICT`, `wifi` probe on wlan0 | a network that is not the VPN keeps its own resolver | before the check: `net.dns=count=2 private=0 public=2` (the router's resolver replaced with public ones); after: `count=1 private=1` with the same RESTRICT policy | ✅ |

| 86 | Same ANDROID_ID through every provider form, before the change | `identifiers: SIMULATE`, probe `android_id_forms` | all forms should agree | only the getter was simulated: `address_uri`, `table_name_value`, `table_all_columns`, `bundle_args`, `call_secure`, `call_authority`, `provider_client` all reported `different` from the getter's value | ❌ gap measured |
| 87 | Same ANDROID_ID through every provider form, after the change | same config | every documented form returns the synthetic value | `address_uri`, `table_name_value`, `table_all_columns`, `bundle_args`, `call_secure`, `call_authority`, `provider_client` all `equal`; the neighbouring key still differs from the baseline | ✅ |
| 88 | Stable across a restart, new value after rotation | seed A twice, then seed B | same seed → same identity, new seed → a different one | seed A: `idforms.fingerprint=97caa298` in both runs (force-stop between); seed B: `04c13202`, all forms still `equal` | ✅ |
| 89 | Control app with no policy | same config, control package | untouched | `idforms.fingerprint=a8580839`, every form `equal` to the real getter, no policy interference | ✅ |
| 90 | Projection without the name column | `identifiers: SIMULATE`, `MARKER` = the real id captured under Allow | no claim unless the row can be identified | `idforms.whole_table_value_only=rows=143 matches=0 real_matches=1`: an unfiltered `[value]` projection over the whole secure table still returns the real id, so this one path is left unwritten and documented instead of rewriting every value | ⚠ limit |

| 91 | Full build table under Allow | `identifiers: ALLOW`, probe `build_all` | the real device record | `Nothing\|Nothing\|A001\|Galaga\|Galaga\|Galaga\|mt6878\|ID=BP2A.250605.031.A3\|DISPLAY=B4.1-261028-1604\|INCREMENTAL=2610281604\|TAGS=release-keys\|TYPE=user\|HOST=NTSV-J8001WVM\|USER=nothing\|SOC_MODEL=MT6878`, `SDK_INT=36`, `RELEASE=16` | ✅ |
| 92 | Simulated profile, main process | `deviceInfo: SIMULATE`, `galaxy_s23` | one consistent table, nothing from the real build | `samsung\|samsung\|SM-S911B\|dm1q\|dm1qxxx\|dm1q\|dm1q\|ID=BP2A.250705.001\|DISPLAY=BP2A.250705.001\|INCREMENTAL=S911BXXS6DXF1\|TAGS=release-keys\|TYPE=user\|HOST=BuildHost2\|USER=dpi\|SOC_MODEL=SM8550\|FINGERPRINT=samsung/dm1qxxx/dm1q:16/BP2A.250705.001/S911BXXS6DXF1:user/release-keys`; `SDK_INT=36` and `RELEASE=16` still real | ✅ |
| 93 | The same table in the second process | `contacts@remote`-style broadcast `probe=build`, same policy | `:remote` builds the same record | `remote.process=25208`, `remote.build=` identical to row 92 including `DISPLAY`, `INCREMENTAL`, `HOST`, `USER`, `SOC_MODEL` and `SDK_INT=36` | ✅ |
| 94 | Control with no policy | same config, control package | real record, untouched | same real values as row 91 (`Nothing/…/MT6878`, real `ID` and `DISPLAY`) | ✅ |

| 95 | First start with no port rules | owner config, no VPN client ports, fresh install | nothing to do means no root command and no rule touched | `files/firewall-owned.json` created as `{"chains":[]}`; the pre-existing `AGVPN_10342` chain was still there afterwards | ✅ |
| 96 | Applying a client port records ownership | `vpnVisibility: RESTRICT` for the probe, client `io.github.imkamaran.agprobe.control` port `127.0.0.1:56401` | our chain exists, the record names it, the target cannot send | target `AGVPN_10347` created with tcp+udp reject rules, `firewall-owned.json` = `["AGVPN_10342","AGVPN_10347"]` (`10342` belongs to the owner's own `com.yourvpndead` policy, rebuilt and now claimed); probe `udp_probe` → `error:IOException:sendto failed: EPERM` | ✅ |
| 97 | A chain nobody claims stays | `iptables -N AGVPN_99901` created by hand, then a config change reconciles | not removed, not recorded, shown | `AGVPN_99901` still in both tables after the pass, absent from `firewall-owned.json`, and the editor shows "Цепочки фаервола, не принадлежащие этой установке, не тронуты: AGVPN_99901" next to "Закрытых локальных портов в наборе политик: 6." | ✅ |
| 98 | Removing the policy removes only our chain | owner config restored | our chain gone, the owner's policy chain kept, the foreign one kept | `AGVPN_10347` gone; `AGVPN_10342` still present and still recorded; the hand-made `AGVPN_99901` untouched (removed afterwards by hand as a test artefact) | ✅ |

| 99 | Restoring a backup actually replaces the configuration | backup with the probe policy `contacts: RESTRICT`, `clipboard: RESTRICT`, `updatedAt=99`, imported through Settings → Импорт → SAF picker | the file's revision becomes the current one | before the fix `importConfig(config)` ignored its argument; after the fix `files/config.json` contains exactly the probe policy from the backup (`contacts RESTRICT`, `clipboard RESTRICT`, `updatedAt 99`) and the published prefs file contains `p:io.github.imkamaran.agprobe` | ✅ (fixed) |
| 100 | The restored revision survives a restart | force-stop and open the app again | the same revision is still there, not a memory-only change | config still holds the probe policy with `updatedAt 99` and `clipboard RESTRICT` | ✅ |
| 101 | A revision from a newer schema is refused instead of reinterpreted | `config.schema = 99` in a backup | not adopted, no partial application | `PolicySchema.adopt` throws and `readCanonical` quarantines such a file; the unit tests cover the rejection path (`ConfigAdoptionTest`). The UI walk that would show the snackbar was not completed: taps at the Import button stopped opening the picker, so the visible message is unverified | ⚠ (unit only) |
| 102 | A failed save is not published | code path: `writeCanonicalOrThrow` fails → state reverts to the file, publish is skipped | no green status for an unsaved edit | implemented as a rollback to `readCanonical()` plus a publish-status error; not exercised on the device (no way to make the atomic write fail on demand) | ⚠ (code only) |

| 103 | What a scoped app could read before | probe app in the module scope, `run-as io.github.imkamaran.agprobe cat <prefs>/policies.xml` | own record only | the whole file was readable: `p:com.yourvpndead` and every other policy, seeds and client ports included (file mode 0664, MLS categories shared by the scope) | ❌ leak measured |
| 104 | One file per package after the change | app republished on start | each package has its own file, readable by that app's UID only | four files `p_<hash>.xml`, mode `0400`, owners `u0_a295`, `u0_a338`, `u0_a341`, `u0_a342` (one per configured app); the shared `policies.xml` is deleted | ✅ |
| 105 | A neighbour's file is not readable | `run-as` the probe app | permission denied | `cat <prefs>/p_23b5b66d…xml` → `Permission denied`; the probe's **own** file (while it had a policy) read fine and showed `schema` + `global` | ✅ |
| 106 | Policy delivery still works | `contacts: RESTRICT` for the probe | hooks receive the policy and act | the probe's own file appeared (`p_2efc9044…`, owner `u0_a347`), `contacts@remote` verdict `PASS expect=restrict rows=0`; after restoring the owner config the stale file was removed through the registry (5 → 4 files) | ✅ |

| 107 | Redaction on: the value never reaches storage | `androidId: SIMULATE`, `auditLevel: VERBOSE`, `redactSensitive: true`, probe `android_id` | detail holds no identifier | stored `Settings.Secure.getString(android_id)` → `[redacted]`; the synthetic marker `47ee033178e20fbc` appeared 0 times in the stored details | ✅ |
| 108 | Redaction off: the value is stored, checked with a marker | same with `redactSensitive: false` | the marker is present, so the flag is not decorative | stored detail `47ee033178e20fbc`, marker occurrences 1 | ✅ |
| 109 | A package the sender does not own | probe `audit_spoof` sends an event for `com.yourvpndead` | dropped, no row | `AppGuardAudit: dropped batch uid=10347 events=1`; `select count(*) … pkg='com.yourvpndead' and api='forged'` = 0 | ✅ |
| 110 | The receiver log names no packages | same run | no app list in the system log | the line is `dropped batch uid=10347 events=1` — the previous version logged `own=[io.github.imkamaran.agprobe]` | ✅ (fixed) |
| 111 | Export needs an explicit decision | Audit screen → Export JSON/CSV | confirmation before the file is written | first attempt: the strings existed but the dialog was **not** in the source, so the picker opened directly — the row had been marked "code only" for a change that was never applied. Fixed and re-checked: the dialog appears (screenshot), then the picker opens | ✅ (fixed) |
| 112 | Bounded audit intake | code: shared per-process budget, 8-slot queue, drop counter | a flood cannot queue without limit and drops are counted | implemented (`ThreadPoolExecutor` with `ArrayBlockingQueue(8)`, `AbortPolicy`, `dropped` counter); not stress-tested on the device | ⚠ (code only) |

| 113 | Which policy revision a process actually applied | policy saved as revision 60, probe started | the report names revision 60 | `hook_status` rows for the probe carried `revision=60` (pid 989) | ✅ |
| 114 | A newer saved policy is not presented as applied | policy changed to revision 61, the probe process left running | the screen must not claim the new policy is in force | editor: "Процесс применяет ревизию 60, а сохранена 61: перезапустите приложение, чтобы применить текущую политику." | ✅ |
| 115 | After a restart the revision agrees | "Остановить приложение (root)" (the explicit `--user` path) then start the probe again | new rows carry revision 61, the warning is gone | probe process count 0 after the button, then `hook_status` rows `revision=61` (pid 2456/2756) and the editor shows "Применённая ревизия: 61." | ✅ |
| 116 | An old process cannot overwrite a newer report | code: hook status update only when `revision <= reported` | a stale process report is ignored | implemented (`UPDATE … WHERE revision <= ?`, insert only when no row exists); not exercised with two live processes of different revisions | ⚠ (code only) |

| 117 | Fail-open downgrade is visible in the editor | policy `telephony: SIMULATE`, `carrierProfile: "nope"` | the screen says the mode is not in force | "⚠ Не применено: Phone & SIM simulation disabled: unknown carrier 'nope'." above the active categories, which list Contacts & calendar only | ✅ |
| 118 | Reports are per process | probe started once in main, once through `:remote` | two rows, two processes | `hook_status` rows for `io.github.imkamaran.agprobe` (pid 5115) and `io.github.imkamaran.agprobe:remote` (pid 5351), each with `revision=70`; the editor shows "Последний запуск в процессе agprobe …" and "… в процессе remote …" | ✅ |
| 119 | One process's report does not stand in for another | same run | a `:remote` report must not replace or confirm the main process report | the table keeps one row per (package, feature, process) — the remote broadcast added rows instead of overwriting the main ones; the editor renders both blocks separately | ✅ |
| 120 | Reports made before the process name existed | rows left from the previous schema | not attributed, not compared with the saved revision | shown as "Отчётов до появления имени процесса: 11 (не учитываются)."; they no longer produce a false "applies revision 61, saved 70" warning | ✅ (fixed) |

| 121 | The boot guard stops declaring false failures | `/data/adb/boot-completed.d/zz-originzygisk-confirm.sh` installed, `bootguard reset`, reboot | the boot is confirmed and the failure counter returns to zero | `originzygiskctl bootguard status` → `state=confirmed`, `failures=0`, `latched=no`, `attempted` = `confirmed`; history: "confirmed boot a53e2255… from boot-completed.d". Before this script every boot was counted as failed (the engine checks `sys.boot_completed` from post-fs-data, where it is not set yet), so the engine latched itself off after three reboots | ✅ |
| 122 | Firewall rules come back after a reboot | owner config with `com.yourvpndead` client ports, then `adb reboot` | the owned chain is re-applied, ownership kept | after boot `iptables -S` and `ip6tables -S` both list `-N AGVPN_10342`, `firewall-owned.json` still `{"chains":["AGVPN_10342"]}` | ✅ |
| 123 | Hooks still install after that reboot | policy for the probe set after boot, probe started | hooks install in the new process | `VectorLegacyBridge: AppGuard: applying policy to io.github.imkamaran.agprobe`, a `CRASH_GUARD` report from the fresh pid 7505 | ✅ |
| 124 | Root failures are decided by one tested rule | `RootCommand` + 7 unit tests: timeout, flood, stuck reader, non-zero exit with and without output, trimmed error | a silent timeout is never an empty success | `:policy` tests green; both root call sites (`RootShell.run`, `VpnLoopbackFirewall.root`) now go through `RootCommand.decide`, so an error/timeout cannot be read as output | ✅ (unit) |

| 125 | Component queries under the empty profile: broadcast receivers | probe `receivers`, `isolation.emptyProfile` off then on | a hidden app must not appear in this query either | before the change: `receivers=own=1 total=167` and 31 third-party packages (WhatsApp, Firefox, v2rayNG, …) in both runs — the query was not covered | ❌ gap measured |
| 126 | Same query after the hook | same probe | third-party receivers disappear, system and the app itself stay | `total=124 third_party=[] own=1`; the same 167 with the profile off | ✅ |
| 127 | A reinstall keeps the policy but changes the UID | policy for the probe with a blocked client port, `adb uninstall` + install, cold start of AppGuard | the old UID's chain goes, the new one appears, other chains stay | before: `AGVPN_10342`, `AGVPN_10347`, ownership both; after: `AGVPN_10350` (new UID) and `AGVPN_10342`, `AGVPN_10347` removed, ownership `["AGVPN_10342","AGVPN_10350"]` | ✅ |
| 128 | What a reinstall does *not* trigger | same run, before the app was started | — | the `PACKAGE_*` manifest receiver did not fire on Android 16: the chain of the old UID survived until AppGuard started, and the reconcile at app start removed it. Running the app is the reliable trigger; a resume of an already running process is not enough | ✅ (limitation recorded) |

| 129 | One-shot location request under Simulate | probe `single`, `MARKER=48.8584,2.2945` | a synthetic fix arrives | first run: `verdict.single=FAIL fixes=[]` — the session cancelled itself right after posting the delivery, so the fix was dropped. After the fix: `single.fix=48.8584,2.2945 acc=12.0 alt=35.0`, `PASS`; under Restrict `PASS fixes=[]` | ✅ (fixed) |
| 130 | Resolver `query` with Bundle arguments | same contacts matrix, new `resolver_bundle` form | RESTRICT → 0 rows, ALLOW → real rows | target `rows=0 cols=2`, control `rows=66 cols=2`; the matrix now covers six forms | ✅ |
| 131 | JSON export through the system picker | audit filter "redacted", Export JSON, confirm, save | the file carries what is stored, values redacted | `appguard-audit-20261204-2104.json`: 14 events, every `detail` is `[redacted]`, the marker `47ee…` appears 0 times | ✅ |
| 132 | CSV export through the system picker | same, Export CSV | same rule, header kept | `appguard-audit-20261204-2114.csv`: header + 14 rows, 14 `[redacted]`, marker 0 times | ✅ |

| 133 | Two installations, two sets of chains | preview and release builds installed side by side, release granted temporary root (`ksud grant-temp`), each with a policy for `com.yourvpndead` and port 10808 | each install owns its own chain for the same target | `AGVPN_927642_10342` (preview) and `AGVPN_437478_10342` (release) both present, one journal each: preview `["AGVPN_927642_10342"]`, release `["AGVPN_437478_10342"]` | ✅ |
| 134 | Chain names carry the installation | same run | the name is derived from the application id, not only from the target UID | tags `927642` (preview) and `437478` (release) differ for the same UID 10342; the legacy chain `AGVPN_10342` is not owned by either and was left in place | ✅ |
| 135 | Removing a policy in one install does not disarm the other | preview config without `com.yourvpndead`, cold start | only the preview's chain goes | preview's chain and ownership disappeared; `AGVPN_437478_10342` and the release journal were untouched; the legacy `AGVPN_10342` also stayed | ✅ |
| 136 | A fresh installation has no saved config yet | `setcfg` against the just-installed release build | the script must start from an empty config instead of refusing | `setcfg` wrote "has no saved configuration yet; starting from an empty one" and installed the policy; the previous version refused, because it treated a missing file as unreadable | ✅ (fixed) |

The release build and its temporary root grant were removed after the test (`adb uninstall`, `ksud grant-temp-revoke --uid 10351`), and the two extra chains (`AGVPN_437478_10342`, legacy `AGVPN_10342`) were deleted by hand; only the preview's `AGVPN_927642_10342` remains, matching its journal.

| 137 | A start-up-only change asks for a restart | probe running with `deviceInfo: ALLOW`, then "Подменить" chosen in the editor (saved through the app, so `startupChangedAt` is set) | an explicit restart card, not a live "protected" claim | "Нужен перезапуск — Политика изменилась после последнего запуска. Остановите приложение, чтобы применилось всё.", plus per-process "Процесс применяет ревизию 100, а сохранена 1796401935603…" | ✅ |

Found and fixed while building the verdict runner: the first runs reported the target as unrestricted (66 rows) although the policy said `RESTRICT`. The hooks read the module's published preferences, not `config.json`; a probe started before the app republished them answers for the previous policy, and the run looks like a plain failure. `setcfg.sh` now waits (bounded, 15 s) until every policy key of the written config is present in that file, and `verdict-check.sh` starts each probe from a fresh process. Without both, a result can silently describe a policy that was no longer installed.

Found and fixed during verification (row 53): the probe crashed when the provider client could not be acquired without the permission; the acquire is now guarded, so the probe reports `error:SecurityException` instead of dying.

Found and fixed during verification: on Android 11+ the audit provider was invisible to hooked apps (`Unknown authority`). It was replaced by an explicit broadcast authenticated with `BroadcastReceiver.getSentFromUid()`, so audit delivery no longer requires any permission or URI grant and scoped apps do not see AppGuard in their package list.

## Not verified

What is left, and how to check it by hand, is in [OWNER_CHECKS](OWNER_CHECKS.md).

- The system denial was not checked with a shared UID (no suitable app on the test device), with the global master switch turned off instead of the policy being deleted, or with the permission re-granted by hand before a restore (the drift line was seen, the restore path was not) and the app being uninstalled while the record says applied.
- The recovery screen was checked after the policy was deleted, not after the global master switch was turned off (same code path, different reason to hide the editor block).
- `NetworkInterface.getHardwareAddress` (hooked; the emulator returns no interfaces to apps).
- `TelephonyManager.getGroupIdLevel1`/`getSimSpecificCarrierId*` (hooked, not called by the probe).
- Provider-client queries in a real third-party app, and a `CancellationSignal` that actually cancels: the only third-party app with `READ_CONTACTS` on the test device (`com.whatsapp`) stays at its registration screen, so it queried no contacts; row 70 covers the installation, not the query.
- `ClipboardManager.getText`/`hasText` and `SensorManager.requestTriggerSensor` (hooked, not called by the probe).
- Android 10–13 and 15+, real arm64 hardware, and LSPosed (non-Vector).
- Behavior after a device reboot. The boot-time grant renewal is implemented but untested.
- Release-build APK on the device (only the debug build was installed; the code is identical, with no minification).

## Performance (emulator, median of 7×5000 calls, 3 process runs; µs per call)

| Call | Control (unhooked) | Target, Allow, default audit | Target, Allow, verbose audit | Target, Simulate |
|---|---|---|---|---|
| `Settings.Secure.getString(android_id)` | ~15 | ~26 | ~35 | ~18 (no settings-provider lookup) |
| `getString` (other key) | 36–55 | within noise | within noise | within noise |
| `getLastKnownLocation` | 770–1400 | no measurable increase | no measurable increase | no measurable increase |

The x86_64 emulator is noisy at this scale, so treat these as orders of magnitude. Hooks for methods an app doesn't call cost nothing, and apps without a policy have no hooks at all.
