# AppGuard v0.60

## Added
- **Editable device profiles.** Use the current phone or a built-in template as a starting point, then edit model, hardware, and build fields. Android version, API level, and security patch remain unchanged.
- **Per-SIM/eSIM carrier profiles.** Import active lines and edit the carrier name, MCC/MNC, and country code separately. The import does not read phone numbers or include inactive eSIM profiles.
- **Android permission revocation.** Revoke contacts, location, and media permissions on policy checks. Disabling a restriction does not grant those permissions again. Media restrictions do not block Android's file picker or revoke access to files explicitly shared with the app.
- **Root access check.** The home screen explains why root is needed and offers an on-demand check when policy publication is unavailable.

## Improved
- Grouped Android ID and device model settings while keeping their controls independent. Moved Isolation to the top of the protection options, VPN visibility below Network, and protection status to the bottom.
- Revised English and Russian labels, explanations, and diagnostics.
- Removed the shared policy-file fallback, tightened ownership checks for firewall rules, and moved audit payload parsing off the main thread into a bounded queue.

## Verified
- Debug and release builds completed; app and policy unit tests passed.
- On an Android 16 phone, a test app saw a custom manufacturer, brand, model, and device/product names. Contacts, approximate location, photos, videos, and audio permissions were revoked; they were not automatically restored after removing the test policy.
- Both APKs are provided. The release APK is non-debuggable and signed with the fork's release key. Android does not allow in-place updates between builds signed with different keys.

## Still needs testing
- Carrier simulation with multiple active SIM/eSIM lines on real hardware.
- VPN visibility across Android versions and LSPosed forks. Lint flags the VPN hook's use of a restricted Android API; VPN concealment is not guaranteed.
- A full on-device walkthrough of both UI languages.
