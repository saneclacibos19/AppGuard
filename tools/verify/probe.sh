#!/bin/sh
# Usage: [USER_ID=<n>] [EXPECT=<none|allow|restrict|simulate>] [MARKER=<value>] probe.sh <package> <probe> [restart|remote]
#
# Runs one probe in the AppGuard probe app. The probe computes its own verdict from EXPECT and
# MARKER and logs verdict.<probe>=PASS|FAIL|N/A, so the caller does not compare values by hand;
# read the result with `adb logcat -d -s AGProbe:I`.
#   restart — force-stop the app first, so start-up hooks are evaluated again
#   remote  — run the same check in the app's own :remote process (broadcast receiver)
# USER_ID defaults to 0 and is passed to am/broadcast, so everything addresses the same device user.
export MSYS_NO_PATHCONV=1
ADB="${ADB:-adb}"
USER_ID="${USER_ID:-0}"
EXPECT="${EXPECT:-none}"
MARKER="${MARKER:-}"
MODE="${3:-}"

[ "$MODE" = "restart" ] && "$ADB" shell am force-stop --user "$USER_ID" "$1"

# An empty `--es marker ""` loses its value on the way through adb shell, and am then fails with
# "Argument expected after marker", so the extra is added only when there is a marker.
EXTRAS="--es probe $2 --es expect $EXPECT"
[ -n "$MARKER" ] && EXTRAS="$EXTRAS --es marker $MARKER"

if [ "$MODE" = "remote" ]; then
    # A broadcast to an explicit component starts the process that declares it; the receiver holds
    # the work with goAsync, so the lines appear within a couple of seconds.
    "$ADB" shell am broadcast --user "$USER_ID" \
        -n "$1/io.github.imkamaran.agprobe.RemoteProbeReceiver" $EXTRAS >/dev/null
else
    "$ADB" shell am start --user "$USER_ID" \
        -n "$1/io.github.imkamaran.agprobe.ProbeActivity" $EXTRAS >/dev/null
fi
