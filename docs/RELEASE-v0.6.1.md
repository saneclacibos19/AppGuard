# AppGuard v0.6.1

## Fixed
- **Templates are full copies again.** Saving a template captured only the category modes, so applying it silently dropped the chosen VPN and proxy clients, the Android ID and device-model choices (including an edited profile), the simulated coordinates, the carrier profile, the permission-revocation switches and the media denial. Everything the editor can set is stored now; a built-in preset still only states what it means to change and leaves the rest as the app had it.
- **A new identity on every apply.** The identity seed is never part of a template, so every app the template is applied to — and every re-apply — gets a different synthetic Android ID, and the network name and DRM identity derived from it change with it.
- **The app list stays where you left it.** Opening a policy and coming back used to reset the scroll position, the active filter and the selection; each tab keeps them now.
- **Quick restart.** A round button above the navigation bar appears as soon as some app's process still runs an older revision; one tap stops those apps and a banner reports how many were restarted. The restart marker is cleared, so the notice does not come back until the settings change again.
- **The injection scope follows the policies.** The framework is told to inject the module into exactly the apps whose policy is on, instead of the hand-ticked list or the static manifest array, which could only ever name the probe app. Settings → Injection scope re-syncs it and reports the count.
- **Bulk selection starts with a long press and keeps the list intact.** Holding a row picks that app and switches into selection mode; the rows keep their icon, name, package and category badges, and only a small checkbox is added. An arrow leaves the mode without applying anything. The actions are now two full-width buttons — apply a template, or reset the selected apps — and a template always replaces the previous settings instead of merging into them.

## Verified on a device
- Nothing A001, Android 16 (API 36), Vector.
- A template saved from one policy reproduced that policy field by field on another app (22 fields compared), with a fresh seed; applying the same template again rotated the seed once more while the clients and every other setting stayed.
- Two apps received the profile in one bulk apply, each with its own seed, and the loopback REJECT rules for the template's client ports appeared for both UIDs.
- The app list came back with an identical filter and scroll offset after a policy was opened and closed.
- The restart button stopped a running app (its process id disappeared), cleared the marker, hid itself and showed "restarted 1 app".
- The scope was rewritten through the framework CLI and listed exactly the apps with an enabled policy.
- A template applied to two apps from the selection mode replaced their settings, each with its own seed; resetting the same apps removed their policies and the published files, and the loopback rules went with them.

## Still needs testing
- What a hooked process actually reads: the stored configuration, the editor and the kernel rules were checked, not the value a target app receives.
- Templates saved by 0.60 hold only the modes they were created with. Re-save them from the source app to pick up the new fields; user templates cannot be deleted from the interface yet.
