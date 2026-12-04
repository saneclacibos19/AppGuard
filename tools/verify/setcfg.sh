#!/bin/sh
# Installs a test policy set into one explicit AppGuard build on one explicit device user.
#
# Usage: PKG=<applicationId> [USER_ID=<n>] tools/verify/setcfg.sh <test-config.json>
#        [ALLOW_GLOBAL=1] when the test file carries a "global" object.
#
# Only the policies named in the test file are replaced; every other app's policy, the UI settings
# and the schema of the installed build are kept. The device config is copied to
# tools/verify/.backup/ (mode 600, 0700 dir, 5 most recent copies) before anything is written, and
# the write is verified by reading the file back. restorecfg.sh takes an explicit backup path.
#
# Every failure - unreadable or invalid current config, invalid test file, failed push, failed
# write, failed read-back - stops the run before or instead of leaving the device with a partial
# config. "global" is applied only with ALLOW_GLOBAL=1, because it changes every app's policy.
export MSYS_NO_PATHCONV=1
set -eu
ADB="${ADB:-adb}"
PKG="${PKG:?set PKG to the installed applicationId, e.g. io.github.imkamaran.appguard}"
USER_ID="${USER_ID:-0}"
KEEP_BACKUPS=5
DIR="$(cd "$(dirname "$0")" && pwd)"
BACKUP_DIR="$DIR/.backup"
STAMP="$(date +%Y%m%d-%H%M%S)-$$"
CURRENT="$BACKUP_DIR/config-$STAMP.json"
MERGED="$BACKUP_DIR/merged-$STAMP.json"
D="/data/data/$PKG"
F="$D/files/config.json"
TMP="/data/local/tmp/ag_config-$USER_ID-$$.json"

# The saved backup is kept on every failure: it is the only copy of the device config.
die() { echo "setcfg: $*" >&2; rm -f "$MERGED"; exit 1; }

[ $# -ge 1 ] || die "usage: PKG=<applicationId> [USER_ID=<n>] setcfg.sh <test-config.json>"
[ -f "$1" ] || die "no test config: $1"
# The test file is parsed before the device is touched, so a typo never reaches it.
python -I -c 'import json,sys; json.load(open(sys.argv[1], encoding="utf-8"))' "$1" \
    || die "test config is not valid JSON: $1"

mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"

# The package must really be installed for this user: mkdir -p would otherwise create a data
# directory for a name that is never started with the new config.
"$ADB" shell "pm list packages --user $USER_ID $PKG" | grep -qx "package:$PKG" \
    || die "$PKG is not installed for user $USER_ID; nothing written"

# A *missing* config is a normal state right after the build was installed and has not saved yet;
# an unreadable or invalid one is an error, because writing over it would drop every policy.
if [ "$("$ADB" shell "su -c '[ -f $F ] && echo present || echo absent'" | tr -d '\r')" = "absent" ]; then
    printf '{}' > "$CURRENT"
    echo "setcfg: $PKG has no saved configuration yet; starting from an empty one"
else
    "$ADB" shell "su -c 'cat $F 2>/dev/null'" > "$CURRENT" || die "cannot read $F (package $PKG, user $USER_ID); nothing written"
fi
chmod 600 "$CURRENT"
# An unreadable config is not kept as a backup: it is not a restore point.
python -I -c 'import json,sys; d=json.load(open(sys.argv[1], encoding="utf-8")); assert isinstance(d, dict)' "$CURRENT" \
    || { rm -f "$CURRENT"; die "the config on the device is not a JSON object; nothing written"; }

has_global="$(python -I -c 'import json,sys; print(1 if "global" in json.load(open(sys.argv[1], encoding="utf-8")) else "")' "$1")" \
    || die "cannot inspect the test config: $1"
if [ -n "$has_global" ] && [ "${ALLOW_GLOBAL:-0}" != "1" ]; then
    die "test config sets \"global\", which changes every app's policy; rerun with ALLOW_GLOBAL=1 (backup: $CURRENT)"
fi

python -I - "$CURRENT" "$1" "$MERGED" <<'EOF' || die "merge failed; nothing written: $CURRENT"
import json, sys
current_path, test_path, out_path = sys.argv[1:4]
with open(current_path, encoding="utf-8") as f:
    current = json.load(f)
with open(test_path, encoding="utf-8") as f:
    test = json.load(f)
merged = dict(current)
if "schema" in test:
    merged["schema"] = test["schema"]
if "global" in test:
    merged["global"] = test["global"]
policies = dict(current.get("policies", {}))
policies.update(test.get("policies", {}))
merged["policies"] = policies
kept = sorted(set(policies) - set(test.get("policies", {})))
with open(out_path, "w", encoding="utf-8") as f:
    json.dump(merged, f)
print("setcfg: backup " + current_path + "; kept policies: " + (", ".join(kept) or "(none)"))
EOF
chmod 600 "$MERGED"

"$ADB" shell am force-stop --user "$USER_ID" "$PKG" >/dev/null
"$ADB" push "$MERGED" "$TMP" >/dev/null || die "push failed; device config untouched: $CURRENT"
# set -e makes a failed copy, chown or chmod return non-zero instead of a successful rm.
"$ADB" shell "su -c 'set -e; mkdir -p $D/files; cp $TMP $F; chown \$(stat -c %u:%g $D) $F $D/files; chmod 600 $F; restorecon -R $D/files 2>/dev/null || true'" \
    || { "$ADB" shell "rm -f $TMP" >/dev/null 2>&1 || true; die "device refused the write; restore with: restorecfg.sh $CURRENT"; }
"$ADB" shell "rm -f $TMP" >/dev/null 2>&1 || true
# Read back before the app starts: a half-written config would otherwise look like an applied one.
if [ "$("$ADB" shell "su -c 'cat $F 2>/dev/null'")" != "$(cat "$MERGED")" ]; then
    die "read-back differs from the written file; restore with: restorecfg.sh $CURRENT"
fi
# The launcher activity is resolved, not assumed: a renamed build (preview) keeps its namespace,
# so "<pkg>/.ui.MainActivity" would name a class that does not exist.
COMPONENT="$("$ADB" shell cmd package resolve-activity --brief "$PKG" 2>/dev/null | tail -1 | tr -d '\r')"
[ -n "$COMPONENT" ] || die "no launcher activity for $PKG on user $USER_ID"
"$ADB" shell am start --user "$USER_ID" -n "$COMPONENT" >/dev/null
sleep 3
# Hooked processes read the module's prefs file, not config.json: the app republishes it on start,
# and a probe started before that moment would answer for the *previous* policy while the test
# looked like a plain failure. Wait for the keys, with a bound, instead of trusting a fixed sleep.
PREFS_DIR=$("$ADB" shell "su -c 'ls -d /data/misc/*/prefs/$PKG 2>/dev/null | head -1'" | tr -d '\r')
if [ -n "$PREFS_DIR" ]; then
    KEYS=$(python3 -c 'import json,sys;print(" ".join("p:"+k for k in json.load(open(sys.argv[1]))["policies"]))' "$MERGED")
    PREFS_DUMP="$(mktemp)"
    published=0
    i=0
    while [ "$i" -lt 15 ]; do
        "$ADB" shell "su -c 'cat $PREFS_DIR/policies.xml'" > "$PREFS_DUMP" 2>/dev/null || true
        published=1
        for k in $KEYS; do grep -q "name=\"$k\"" "$PREFS_DUMP" || published=0; done
        [ "$published" = 1 ] && break
        sleep 1
        i=$((i + 1))
    done
    rm -f "$PREFS_DUMP"
    [ "$published" = 1 ] || echo "setcfg: warning: the module has not published every policy yet; hooks may still apply the previous configuration" >&2
fi
# Copies hold every policy on the device, seeds and profiles included, so they age out.
ls -1t "$BACKUP_DIR"/config-*.json 2>/dev/null | tail -n +$((KEEP_BACKUPS + 1)) | while read -r old; do rm -f "$old"; done || true
ls -1t "$BACKUP_DIR"/merged-*.json 2>/dev/null | tail -n +$((KEEP_BACKUPS + 1)) | while read -r old; do rm -f "$old"; done || true
