#!/bin/sh
# Host-only test for setcfg.sh and restorecfg.sh, run against a fake device.
#
# Usage: tools/verify/test_scripts.sh
#
# Covers the failure modes that can lose policies on a real device: a missing, truncated or
# non-object device config, an invalid test file, a failed write and a config that sets "global"
# without consent. A run that fails must leave the device config byte-identical. Also checks that
# an unrelated policy survives the merge, that backups are owner-only and that the write is
# verified by reading it back.
set -eu
SRC="$(cd "$(dirname "$0")" && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT INT TERM
export FAKE_DEV="$TMP/dev" FAKE_PKG="io.example.test" USER_ID=1
mkdir -p "$FAKE_DEV" "$TMP/bin" "$TMP/tools"
cp "$SRC/setcfg.sh" "$SRC/restorecfg.sh" "$TMP/tools/"
chmod +x "$TMP/tools/"*.sh

# Fake device: keeps one config file, records pushes and replays the adb surface the scripts use.
cat > "$TMP/bin/adb" <<'EOF'
#!/bin/sh
DEV="$FAKE_DEV"
case "$1" in
  push) cp "$2" "$DEV/staged.json" ;;
  shell)
    shift
    cmd="$*"
    case "$cmd" in
      *"pm list packages"*) [ "${FAKE_NO_PKG:-0}" = 1 ] || echo "package:$FAKE_PKG" ;;
      *"resolve-activity"*)
        [ "${FAKE_NO_ACTIVITY:-0}" = 1 ] || echo "$FAKE_PKG/com.example.ui.MainActivity" ;;
      *force-stop*) ;;
      *"am start"*) printf 'start %s\n' "$cmd" >> "$DEV/commands" ;;
      *"cat /data"*) [ -f "$DEV/config.json" ] || exit 1; cat "$DEV/config.json" ;;
      *"cp "*)
        [ "${FAKE_FAIL_WRITE:-0}" = 1 ] && exit 1
        if [ "${FAKE_HALF_WRITE:-0}" = 1 ]; then head -c 20 "$DEV/staged.json" > "$DEV/config.json"
        else cp "$DEV/staged.json" "$DEV/config.json"; fi ;;
      *"rm -f /data"*) ;;
      *) echo "fake-adb: unsupported command: $cmd" >&2; exit 1 ;;
    esac ;;
  *) echo "fake-adb: unsupported command: $*" >&2; exit 1 ;;
esac
EOF
chmod +x "$TMP/bin/adb"
export ADB="$TMP/bin/adb" PKG="$FAKE_PKG"
setcfg() { "$TMP/tools/setcfg.sh" "$@"; }
restorecfg() { "$TMP/tools/restorecfg.sh" "$@"; }

fails=0
ok() { printf 'PASS %s\n' "$1"; }
bad() { printf 'FAIL %s\n' "$1"; fails=$((fails + 1)); }
check_ok() { label="$1"; shift; if "$@" >/dev/null 2>&1; then ok "$label"; else bad "$label"; fi; }
check_fail() { label="$1"; shift; if "$@" >/dev/null 2>&1; then bad "$label"; else ok "$label"; fi; }
same_json() {
  python -I -c 'import json,sys; a,b=(json.load(open(p, encoding="utf-8")) for p in sys.argv[1:3]); sys.exit(0 if a==b else 1)' "$1" "$2"
}
snapshot() { cp "$FAKE_DEV/config.json" "$TMP/before.json"; }
# Byte-identical to the config that was on the device before the run.
unchanged() { if cmp -s "$FAKE_DEV/config.json" "$TMP/before.json"; then ok "$1"; else bad "$1 (device config changed)"; fi; }

# Device holds two unrelated policies and a non-default schema.
cat > "$FAKE_DEV/config.json" <<'EOF'
{"schema":4,"global":{"enabled":true},"policies":{"keep_a":{"contacts":{"mode":2}},"keep_b":{"clipboard":{"mode":1}}}}
EOF
cat > "$TMP/test.json" <<'EOF'
{"policies":{"target":{"contacts":{"mode":2},"location":{"mode":1}}}}
EOF
cat > "$TMP/want.json" <<'EOF'
{"schema":4,"global":{"enabled":true},"policies":{"keep_a":{"contacts":{"mode":2}},"keep_b":{"clipboard":{"mode":1}},"target":{"contacts":{"mode":2},"location":{"mode":1}}}}
EOF

check_ok "merge keeps unrelated policies and the device schema" setcfg "$TMP/test.json"
if same_json "$FAKE_DEV/config.json" "$TMP/want.json"; then ok "merged config is exact"; else bad "merged config is exact"; fi

if [ "$(stat -c %a "$TMP/tools/.backup")" = 700 ] && [ "$(stat -c %a "$(ls -1t "$TMP/tools/.backup"/config-*.json | head -1)")" = 600 ]; then
  ok "backup is owner-only"
else
  bad "backup is owner-only"
fi

printf '{"schema":4,"policies":{"keep_a":' > "$FAKE_DEV/config.json"
snapshot
before_count="$(ls -1 "$TMP/tools/.backup"/config-*.json | wc -l)"
check_fail "truncated device config aborts" setcfg "$TMP/test.json"
unchanged "truncated device config left untouched"
[ "$(ls -1 "$TMP/tools/.backup"/config-*.json | wc -l)" = "$before_count" ] \
  && ok "no backup is kept from an unreadable config" || bad "no backup is kept from an unreadable config"

rm -f "$FAKE_DEV/config.json"
check_fail "missing device config aborts" setcfg "$TMP/test.json"
[ -f "$FAKE_DEV/config.json" ] && bad "missing device config wrote one anyway" || ok "missing device config left untouched"

cp "$TMP/want.json" "$FAKE_DEV/config.json"
snapshot
printf '{"policies":{' > "$TMP/bad.json"
check_fail "invalid test config aborts" setcfg "$TMP/bad.json"
unchanged "invalid test config left the device untouched"

cat > "$TMP/global.json" <<'EOF'
{"global":{"enabled":false},"policies":{"target":{"contacts":{"mode":2}}}}
EOF
snapshot
check_fail "global without consent aborts" setcfg "$TMP/global.json"
unchanged "unconsented global left the device untouched"

if ALLOW_GLOBAL=1 setcfg "$TMP/global.json" >/dev/null 2>&1 &&
   python -I -c 'import json,sys; d=json.load(open(sys.argv[1], encoding="utf-8")); sys.exit(0 if d["global"]=={"enabled":False} and d["policies"]["keep_a"] else 1)' "$FAKE_DEV/config.json"; then
  ok "global with ALLOW_GLOBAL=1 is applied, keep_a kept"
else
  bad "global with ALLOW_GLOBAL=1 is applied, keep_a kept"
fi

snapshot
if FAKE_FAIL_WRITE=1 setcfg "$TMP/test.json" >/dev/null 2>&1; then
  bad "failed device write aborts"
else
  ok "failed device write aborts"
  unchanged "failed device write left the device untouched"
fi

snapshot
if FAKE_HALF_WRITE=1 setcfg "$TMP/test.json" >/dev/null 2>&1; then
  bad "a half-written config is caught by the read-back"
else
  ok "a half-written config is caught by the read-back"
fi

if (unset PKG; "$TMP/tools/setcfg.sh" "$TMP/test.json" >/dev/null 2>&1); then bad "missing PKG is refused"; else ok "missing PKG is refused"; fi

snapshot
if FAKE_NO_PKG=1 setcfg "$TMP/test.json" >/dev/null 2>&1; then
  bad "package missing for the user is refused"
else
  ok "package missing for the user is refused"
  unchanged "refused install left the device untouched"
fi
check_fail "restorecfg requires an explicit backup" restorecfg

printf '{"foo":1}' > "$TMP/notconfig.json"
snapshot
check_fail "restorecfg refuses a non-config file" restorecfg "$TMP/notconfig.json"
unchanged "refused restore left the device untouched"

# A known-good backup, so the check tests restore itself and not the order of earlier runs.
backup="$TMP/tools/.backup/config-known.json"
cp "$TMP/want.json" "$backup"
cp "$TMP/test.json" "$FAKE_DEV/config.json"
if restorecfg "$backup" >/dev/null 2>&1 && same_json "$FAKE_DEV/config.json" "$backup"; then
  ok "restorecfg restores a validated backup"
else
  bad "restorecfg restores a validated backup"
fi

# Copies age out: old backups must not accumulate next to the current one.
for i in 1 2 3 4 5 6; do
  cp "$TMP/want.json" "$TMP/tools/.backup/config-old$i.json"
  touch -d "-$i hour" "$TMP/tools/.backup/config-old$i.json"
done
setcfg "$TMP/test.json" >/dev/null 2>&1
if [ "$(ls -1 "$TMP/tools/.backup"/config-*.json | wc -l)" -le 5 ]; then ok "old backups are pruned"; else bad "old backups are pruned"; fi

# The app is started by the component the platform resolves, not by an assumed class name.
if grep -q "start .*-n $FAKE_PKG/com.example.ui.MainActivity" "$FAKE_DEV/commands" 2>/dev/null; then
  ok "the launcher activity is resolved"
else
  bad "the launcher activity is resolved"
fi

snapshot
if FAKE_NO_ACTIVITY=1 "$TMP/tools/setcfg.sh" "$TMP/test.json" >/dev/null 2>&1; then
  bad "an unpublishable component aborts"
else
  ok "an unpublishable component aborts"
fi

[ "$fails" -eq 0 ] && echo "all checks passed" || { echo "$fails check(s) failed"; exit 1; }
