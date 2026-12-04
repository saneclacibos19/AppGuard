#!/bin/sh
# Restores one explicit AppGuard config backup saved by setcfg.sh.
#
# Usage: PKG=<applicationId> [USER_ID=<n>] tools/verify/restorecfg.sh <backup.json>
#
# The backup path is required, and the file is validated before the device is touched: there is no
# "most recent backup" default, because that is how a stale or unrelated copy gets written over the
# working profile. Every command failure stops the run, and the write is read back and compared.
export MSYS_NO_PATHCONV=1
set -eu
ADB="${ADB:-adb}"
PKG="${PKG:?set PKG to the installed applicationId, e.g. io.github.imkamaran.appguard}"
USER_ID="${USER_ID:-0}"
D="/data/data/$PKG"
F="$D/files/config.json"
TMP="/data/local/tmp/ag_config-$USER_ID-$$.json"

die() { echo "restorecfg: $*" >&2; exit 1; }

[ $# -ge 1 ] || die "usage: PKG=<applicationId> [USER_ID=<n>] restorecfg.sh <backup.json>"
SRC="$1"
[ -f "$SRC" ] || die "no such backup: $SRC"
python -I -c 'import json,sys; d=json.load(open(sys.argv[1], encoding="utf-8")); assert isinstance(d, dict); assert isinstance(d.get("schema"), int); assert isinstance(d.get("policies"), dict)' "$SRC" \
    || die "not an AppGuard config: $SRC"
echo "restorecfg: $SRC -> $PKG (user $USER_ID)"

"$ADB" shell "pm list packages --user $USER_ID $PKG" | grep -qx "package:$PKG" \
    || die "$PKG is not installed for user $USER_ID; nothing written"

"$ADB" shell am force-stop --user "$USER_ID" "$PKG" >/dev/null
"$ADB" push "$SRC" "$TMP" >/dev/null || die "push failed; device config untouched"
"$ADB" shell "su -c 'set -e; mkdir -p $D/files; cp $TMP $F; chown \$(stat -c %u:%g $D) $F $D/files; chmod 600 $F; restorecon -R $D/files 2>/dev/null || true'" \
    || { "$ADB" shell "rm -f $TMP" >/dev/null 2>&1 || true; die "device refused the write"; }
"$ADB" shell "rm -f $TMP" >/dev/null 2>&1 || true
if [ "$("$ADB" shell "su -c 'cat $F 2>/dev/null'")" != "$(cat "$SRC")" ]; then
    die "read-back differs from $SRC; the device config needs a manual check"
fi
# The launcher activity is resolved, not assumed: a renamed build (preview) keeps its namespace,
# so "<pkg>/.ui.MainActivity" would name a class that does not exist.
COMPONENT="$("$ADB" shell cmd package resolve-activity --brief "$PKG" 2>/dev/null | tail -1 | tr -d '\r')"
[ -n "$COMPONENT" ] || die "no launcher activity for $PKG on user $USER_ID"
"$ADB" shell am start --user "$USER_ID" -n "$COMPONENT" >/dev/null
