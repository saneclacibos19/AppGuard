#!/bin/sh
# Usage: PKG=<applicationId> [USER_ID=<n>] tools/verify/contacts-check.sh <probe-package> [control-package]
#
# One-command check of the contacts/call log/calendar restriction with the probe app:
# Allow -> read, Restrict -> read, print both, restore the config that was on the device.
# Every form the probe uses is covered (resolver with and without projection, provider client
# legacy/Bundle/no projection). Needs adb + root, the module installed and the probe app installed
# with READ_CONTACTS/READ_CALL_LOG/READ_CALENDAR granted.
export MSYS_NO_PATHCONV=1
set -eu
ADB="${ADB:-adb}"
PKG="${PKG:?set PKG to the installed module applicationId, e.g. io.github.imkamaran.appguard.preview}"
USER_ID="${USER_ID:-0}"
TARGET="${1:?usage: PKG=<applicationId> contacts-check.sh <probe-package> [control-package]}"
CONTROL="${2:-}"
DIR="$(cd "$(dirname "$0")" && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT INT TERM

mode_config() { # $1 = mode, writes $TMP/<mode>.json
    printf '{"policies":{"%s":{"packageName":"%s","enabled":true,"contacts":{"mode":"%s"},"auditEnabled":true,"updatedAt":1}}}' \
        "$TARGET" "$TARGET" "$1" > "$TMP/$1.json"
}

read_probe() { # $1 = package; prints the probe lines
    "$ADB" shell am force-stop --user "$USER_ID" "$1"
    sleep 2
    "$ADB" logcat -c
    # -S stops the app before starting it, so a task left in the background is not just brought
    # to the front without re-running the probe.
    "$ADB" shell am start -S --user "$USER_ID" -n "$1/io.github.imkamaran.agprobe.ProbeActivity" --es probe contacts >/dev/null 2>&1
    sleep 6
    "$ADB" logcat -d -s AGProbe:I | sed -n 's/.*AGProbe *: //p' | grep -E '^contacts\.' || true
}

# An empty provider or a missing permission proves nothing, so both are checked before the device
# config is touched at all.
require_reads() { # $1 = package, $2 = role
    for permission in READ_CONTACTS READ_CALL_LOG READ_CALENDAR; do
        "$ADB" shell "dumpsys package $1 | grep -q 'android.permission.$permission: granted=true'" \
            || { echo "contacts-check: $2 $1 has no android.permission.$permission." >&2
                 echo "  fix: adb shell pm grant $1 android.permission.$permission" >&2; exit 1; }
    done
}
require_installed() { # $1 = package, $2 = role
    "$ADB" shell "pm list packages --user $USER_ID $1" | grep -qx "package:$1" \
        || { echo "contacts-check: $2 $1 is not installed for user $USER_ID" >&2; exit 1; }
}

require_installed "$TARGET" target
require_reads "$TARGET" target
if [ -n "$CONTROL" ]; then
    require_installed "$CONTROL" control
    require_reads "$CONTROL" control
fi

failed=0
phase_lines() { # $1 = mode, $2 = package, $3 = role
    echo "== $1 ($3 $2)"
    lines=$(read_probe "$2" "$1")
    count=$(printf '%s' "$lines" | grep -c '^contacts\.' || true)
    if [ "$count" -eq 0 ]; then
        echo "error: the probe printed nothing, so this phase proves nothing (a dialog may be on top)"
        failed=1
        return 0
    fi
    printf '%s\n' "$lines"
}

run_phase() { # $1 = mode
    mode_config "$1"
    PKG="$PKG" USER_ID="$USER_ID" sh "$DIR/setcfg.sh" "$TMP/$1.json" >/dev/null || {
        echo "contacts-check: could not install the $1 policy; the device config was not changed" >&2
        exit 1
    }
    phase_lines "$1" "$TARGET" "target"
    if [ -n "$CONTROL" ]; then
        phase_lines "$1" "$CONTROL" "control"
    fi
}

# Restore point: the first setcfg run saves the config as it was before any test policy.
run_phase ALLOW
BACKUP=$(ls -1t "$DIR"/.backup/config-*.json 2>/dev/null | head -1 || true)
[ -n "$BACKUP" ] || { echo "contacts-check: no backup was written; stop here" >&2; exit 1; }

run_phase RESTRICT

PKG="$PKG" USER_ID="$USER_ID" sh "$DIR/restorecfg.sh" "$BACKUP" >/dev/null
echo "contacts-check: device config restored from $(basename "$BACKUP")"

if [ "$failed" -ne 0 ]; then
    echo "contacts-check: at least one phase printed no probe output; the run does not count" >&2
    exit 1
fi

cat <<EOF

How to read it: under ALLOW every line must show rows>0 (an empty provider proves nothing).
Under RESTRICT the five target lines must show rows=0 with the same column counts as ALLOW,
and the control lines must be unchanged. A line ending in error:... is a real exception.
EOF
