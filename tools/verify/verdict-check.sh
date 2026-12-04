#!/bin/sh
# Usage: PKG=<applicationId> [USER_ID=<n>] [WAIT_SECONDS=<n>] \
#        tools/verify/verdict-check.sh <config.json> <target> <control> <probe>:<target-expect>:<control-expect> [...]
#
# Installs <config.json> once, runs each probe in the target and in the control app, and prints the
# verdict line each process wrote itself (`verdict.<probe>=PASS|FAIL|N/A …`). The probe compares
# what it saw with the expectation it was given, so a passing run is not a matter of reading
# numbers by eye. A probe name ending in `@remote` runs in the app's own :remote process.
# The config that was on the device is restored at the end, and the exit code is non-zero when any
# expected verdict is missing or says FAIL.
#
# Example — contacts restricted for the target, untouched for the control:
#   PKG=io.github.imkamaran.appguard.preview tools/verify/verdict-check.sh \
#       tools/verify/config_contacts_restrict.json io.github.imkamaran.agprobe io.github.imkamaran.agprobe.control \
#       contacts:restrict:allow calllog:restrict:allow calendar:restrict:allow
export MSYS_NO_PATHCONV=1
set -eu
ADB="${ADB:-adb}"
PKG="${PKG:?set PKG to the installed module applicationId, e.g. io.github.imkamaran.appguard.preview}"
USER_ID="${USER_ID:-0}"
WAIT_SECONDS="${WAIT_SECONDS:-8}"
CONFIG="${1:?usage: verdict-check.sh <config.json> <target> <control> <probe>:<target-expect>:<control-expect> [...]}"
TARGET="${2:?missing target package}"
CONTROL="${3:?missing control package}"
shift 3
[ "$#" -gt 0 ] || { echo "verdict-check: no probe specs given" >&2; exit 2; }
DIR="$(cd "$(dirname "$0")" && pwd)"

failed=0
say() { printf '%s\n' "$*"; }

lines_for() { # $1 = package, $2 = probe name, $3 = "remote" for the :remote process
    prefix=""
    [ "$3" = "remote" ] && prefix="remote\."
    "$ADB" logcat -d -s AGProbe:I | sed -n 's/.*AGProbe *: //p' \
        | grep -E "^$prefix($2|verdict\.$2)[.=]" || true
}

run_one() { # $1 = package, $2 = probe spec, $3 = expectation
    probe="${2%@remote}"
    mode=""
    case "$2" in *@remote) mode="remote" ;; esac
    "$ADB" logcat -c
    # A fresh process every time: one that loaded the previous policy would answer for that policy,
    # not for the configuration installed a moment ago.
    "$ADB" shell am force-stop --user "$USER_ID" "$1"
    sleep 1
    EXPECT="$3" MARKER="${MARKER:-}" sh "$DIR/probe.sh" "$1" "$probe" $mode >/dev/null 2>&1 || {
        say "   cannot start the probe in $1"; failed=1; return 0; }
    sleep "$WAIT_SECONDS"
    output=$(lines_for "$1" "$probe" "$mode")
    if [ -z "$output" ]; then
        say "   $1/$2: no output — the probe did not run (a dialog on top, or the app is not installed)"
        failed=1
        return 0
    fi
    printf '%s\n' "$output" | sed 's/^/   /'
    verdict=$(printf '%s\n' "$output" | sed -n "s/^remote\\.//; s/^verdict\\.$probe=//p" | head -1)
    # N/A is the probe saying "this expectation cannot be checked here" (e.g. "allow" without a
    # marker). It is honest, not a pass, so it is only tolerated when the caller gave no marker.
    case "$3" in
        allow) [ -z "${MARKER:-}" ] && case "$verdict" in N/A*) verdict="PASS (no marker: nothing to compare)" ;; esac ;;
    esac
    case "$verdict" in
        PASS*) ;;
        "") say "   $1/$2: no verdict line"; failed=1 ;;
        *) failed=1 ;;
    esac
}

# The first setcfg run saves the config as it was before any test policy.
PKG="$PKG" USER_ID="$USER_ID" sh "$DIR/setcfg.sh" "$CONFIG" >/dev/null || {
    echo "verdict-check: could not install $CONFIG; the device config was not changed" >&2; exit 1; }
BACKUP=$(ls -1t "$DIR"/.backup/config-*.json 2>/dev/null | head -1 || true)
[ -n "$BACKUP" ] || { echo "verdict-check: no backup was written; stop here" >&2; exit 1; }

trap 'PKG="$PKG" USER_ID="$USER_ID" sh "$DIR/restorecfg.sh" "$BACKUP" >/dev/null 2>&1 || true' EXIT INT TERM

for spec in "$@"; do
    probe="${spec%%:*}"
    rest="${spec#*:}"
    target_expect="${rest%%:*}"
    control_expect="${rest#*:}"
    say "== $probe (target expect=$target_expect, control expect=$control_expect)"
    run_one "$TARGET" "$probe" "$target_expect"
    run_one "$CONTROL" "$probe" "$control_expect"
done

PKG="$PKG" USER_ID="$USER_ID" sh "$DIR/restorecfg.sh" "$BACKUP" >/dev/null
trap - EXIT INT TERM
say "verdict-check: device config restored from $(basename "$BACKUP")"
[ "$failed" -eq 0 ] || { echo "verdict-check: at least one probe failed or said nothing" >&2; exit 1; }
