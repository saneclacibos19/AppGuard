# AppGuard — Experimental Test Fork

AppGuard is an experimental LSPosed/Xposed module designed to test per-app control of privacy-sensitive Android APIs without modifying target APKs.

## ⚠️ Important Warning

**This is an experimental test fork, not a stable release.**

The project is intended for research, development, and testing purposes only. It is not recommended for daily use or installation on primary devices.

Known issues and potential risks:

- Applications may crash unexpectedly or enter crash loops.
- Banking, payment, and other security-sensitive applications may stop working or fail to launch.
- Applications with integrity checks, root detection, or anti-tampering mechanisms may behave unexpectedly.
- Some privacy controls may not work correctly across different Android versions, devices, and Xposed frameworks.
- System stability and compatibility are not guaranteed.

Even features verified in a specific test environment may behave differently on other devices.

**Use at your own risk.**

## Project Status

Current version: **v0.5.1 — Experimental**

This fork is maintained primarily for testing API interception, privacy controls, and compatibility with Android applications.

## Features

| Feature | Status |
|---|---|
| Android ID simulation | Experimental |
| Device model and manufacturer simulation | Experimental |
| Location restriction and simulation | Experimental |
| Wi-Fi network identity controls | Experimental |
| Contacts, call log and calendar restrictions | Experimental |
| Phone and SIM information controls | Experimental |
| Clipboard read restrictions | Experimental |
| Sensor restrictions and auditing | Experimental |
| Local audit log with JSON/CSV export | Available |
| Crash-loop protection | Experimental |

The companion application also includes policy templates, bulk actions, backup and restore, privacy reports, access notifications, a Quick Settings kill switch, and customizable themes.

## Requirements

- Rooted Android 14 or newer.
- Magisk or KernelSU.
- LSPosed or a compatible fork, such as Vector.
- Xposed API 93 or newer.

## Installation

1. Download the experimental APK from [Releases](https://github.com/imkamaran/AppGuard/releases).
2. Install the APK.
3. Enable AppGuard in your LSPosed/Vector manager.
4. Select the applications you want to test.
5. Configure the required policies in AppGuard.
6. Restart the target applications.

Avoid adding banking, payment, authentication, or other critical applications to the module scope.

## Known Compatibility Issues

AppGuard operates inside target application processes. This may conflict with application security mechanisms, integrity verification, and internal API implementations.

If an application stops working:

- Disable its AppGuard policy.
- Remove the application from the module scope.
- Force-stop and restart the application.
- Disable AppGuard completely and reboot the device if necessary.

Crash-loop protection is experimental and does not guarantee recovery in every situation.

## Privacy

AppGuard does not request network access and does not include accounts or telemetry. Audit records are stored locally on the device.

## Documentation

- [Limitations](docs/LIMITATIONS.md)
- [Compatibility](docs/COMPATIBILITY.md)
- [Verification](docs/VERIFICATION.md)

## Disclaimer

This software is provided for experimental and educational purposes only, without any warranty.

The developer is not responsible for application failures, data loss, device instability, or other consequences resulting from the use of this module.

AppGuard is not intended to bypass banking security mechanisms, application integrity checks, or authentication systems.

## Author

[@imkamaran](https://github.com/imkamaran)

## License

[GPL-3.0](LICENSE).
