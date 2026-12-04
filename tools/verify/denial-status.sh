#!/bin/sh
# Usage: PKG=<applicationId> [USER_ID=<n>] tools/verify/denial-status.sh <target-package>
#
# Read-only report for one app: what Android reports about its location permissions, what the
# module stored for it, and what the denial journal says. Nothing is changed. Needs adb + root.
export MSYS_NO_PATHCONV=1
set -eu
ADB="${ADB:-adb}"
PKG="${PKG:?set PKG to the installed module applicationId, e.g. io.github.imkamaran.appguard.preview}"
USER_ID="${USER_ID:-0}"
TARGET="${1:?usage: PKG=<applicationId> denial-status.sh <target-package>}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT INT TERM

say() { printf '%s\n' "$*"; }

say "== $TARGET (user $USER_ID)"
say "-- Android reports:"
"$ADB" shell "dumpsys package $TARGET | grep -E 'android\\.permission\\.ACCESS_(FINE|COARSE)_LOCATION: granted='" \
    | sed 's/^ *//' || say "   (no location permission lines)"

say "-- UID shared with:"
APP_UID=$("$ADB" shell "pm list packages -U --user $USER_ID" | sed -n "s/^package:$TARGET uid:\([0-9]*\)$/\1/p" | head -1)
if [ -n "$APP_UID" ]; then
    SHARED=$("$ADB" shell "pm list packages -U --user $USER_ID" | grep " uid:$APP_UID\$" | sed 's/^package://; s/ uid:.*//')
    COUNT=$(printf '%s\n' "$SHARED" | grep -c . || true)
    say "   uid $APP_UID, $COUNT package(s): $(printf '%s' "$SHARED" | tr '\n' ' ')"
    [ "$COUNT" -gt 1 ] && say "   -> AppGuard refuses a denial for a shared UID"
else
    say "   (not installed for this user)"
fi

say "-- stored policy:"
"$ADB" shell "su -c 'cat /data/data/$PKG/files/config.json 2>/dev/null'" > "$TMP/config.json" || true
if [ -s "$TMP/config.json" ]; then
    python -I - "$TMP/config.json" "$TARGET" <<'EOF'
import json, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))
p = d.get("policies", {}).get(sys.argv[2])
print("   " + ("(no policy)" if p is None else json.dumps(
    {"enabled": p.get("enabled"), "location": p.get("location"), "updatedAt": p.get("updatedAt")}, ensure_ascii=False)))
EOF
else
    say "   (cannot read the module config)"
fi

say "-- denial journal:"
"$ADB" shell "su -c 'cat /data/data/$PKG/files/system-denial.json 2>/dev/null'" > "$TMP/journal.json" || true
if [ -s "$TMP/journal.json" ]; then
    python -I - "$TMP/journal.json" "$TARGET" "$USER_ID" <<'EOF'
import json, sys
records = json.load(open(sys.argv[1], encoding="utf-8")).get("records", [])
target, user = sys.argv[2], int(sys.argv[3])
found = [r for r in records if r.get("packageName") == target and r.get("userId") == user]
if not found:
    print("   (no record)")
for r in found:
    print("   state=" + str(r.get("state")))
    print("   versionCode=" + str(r.get("versionCode")) + " lastUpdateTime=" + str(r.get("lastUpdateTime")))
    print("   original=" + str([(p["permission"].split(".")[-1], p["granted"]) for p in r.get("original", [])]))
    print("   observed=" + str([(p["permission"].split(".")[-1], p["granted"]) for p in r.get("observed", [])]))
    if r.get("note"):
        print("   note=" + r["note"])
    if r.get("appOp"):
        print("   appOp=" + r["appOp"].replace("\n", " | "))
EOF
else
    say "   (no journal file)"
fi
