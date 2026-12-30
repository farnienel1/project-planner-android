#!/usr/bin/env bash
# Used inside the emulator step of firebase-rules-tests.yml, release-smoke.yml, app-ui-tests.yml and whole-app-walk.yml
# (.github/workflows), before the tests run. It only waits and checks: it never changes a test, and it fails (exit 1, with
# a ::error:: line in the log) instead of letting the tests start on a phone that is not ready, where they would be
# skipped or hang.
#
#   scripts/ci-phone-ready.sh boot
#       Waits until adb sees the phone, sys.boot_completed is 1 and the package manager answers.
#   scripts/ci-phone-ready.sh reach HOST PORT [PORT ...]
#       Waits until the phone itself can open a TCP connection to HOST:PORT for each PORT (the Firebase emulators on
#       the runner, which the phone reaches as 10.0.2.2). Checked from the phone, as the tests connect from there.
#   scripts/ci-phone-ready.sh settled
#       Waits until nothing of the phone's own has moved for SETTLED_QUIET_SECONDS (default 45): the same System UI
#       process, no new "ANR in" line in its log, the same ways out to the network. A phone goes on starting up for a
#       minute after sys.boot_completed. On 30 Dec 2026 it restarted System UI during a test, which sent the test's page
#       to the back ("No compose hierarchies found"), and its Wi-Fi just before the walk's lock went on. A System UI that
#       does not respond is stopped after some 36 seconds, hence 45. This mode alone never fails: when the time is up it
#       says so and the tests start as before.
#
# Each waits at most READY_WAIT_SECONDS (default 180; settled 240). Every adb shell call has its own limit (ADB_CALL_SECONDS,
# default 30), so a phone that stops answering counts as a failed try instead of hanging the wait.
set -euo pipefail

default_wait=180
[ "${1:-}" = settled ] && default_wait=240
wait_seconds="${READY_WAIT_SECONDS:-$default_wait}"
call_seconds="${ADB_CALL_SECONDS:-30}"
deadline=$((SECONDS + wait_seconds))

fail() {
  echo "::error::$1"
  exit 1
}

out_of_time() {
  [ "$SECONDS" -ge "$deadline" ]
}

mode="${1:-}"
[ "$#" -gt 0 ] && shift

case "$mode" in
  boot)
    timeout "$wait_seconds" adb wait-for-device || fail "adb did not see the phone emulator within ${wait_seconds}s"
    until [ "$(timeout "$call_seconds" adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && timeout "$call_seconds" adb shell pm path android >/dev/null 2>&1; do
      out_of_time && fail "The phone emulator did not finish booting within ${wait_seconds}s (sys.boot_completed, package manager)"
      sleep 2
    done
    echo "Phone ready: sys.boot_completed is 1 and the package manager answers."
    ;;
  reach)
    [ "$#" -ge 2 ] || fail "usage: $0 reach HOST PORT [PORT ...]"
    host="$1"
    shift
    timeout "$call_seconds" adb shell 'command -v nc' >/dev/null 2>&1 || fail "The phone has no nc, so it cannot check it reaches the Firebase emulators"
    for port in "$@"; do
      tries=0
      # nc: -w 3 seconds to connect, -q 1 quits a second after sending the empty line. adb shell gives nc's exit code.
      until timeout "$call_seconds" adb shell "echo | nc -w 3 -q 1 $host $port >/dev/null 2>&1"; do
        tries=$((tries + 1))
        out_of_time && fail "The phone could not reach $host:$port within ${wait_seconds}s ($tries tries): the Firebase emulators were not reachable from the phone, so the writer tests would have been skipped"
        sleep 2
      done
      echo "The phone reaches $host:$port (after $tries failed tries)."
    done
    ;;
  settled)
    quiet_seconds="${SETTLED_QUIET_SECONDS:-45}"
    began=$SECONDS
    before=""
    since=$SECONDS
    while true; do
      # Nothing at all while System UI is not running. An IPv6 way out counts down the seconds it still holds.
      now="$(timeout "$call_seconds" adb shell '
        ui=$(pidof com.android.systemui) || exit 1
        echo "System UI $ui, not responding so far: $(logcat -d -b system -s ActivityManager:E | grep -c "ANR in")"
        { ip route show table all; ip -6 route show table all; } 2>/dev/null | grep "^default" | sed "s/ expires [0-9]*sec//"
      ' 2>/dev/null | tr -d '\r')" || now=""
      if [ "$now" != "$before" ]; then
        before="$now"
        since=$SECONDS
      # Only a look that finds everything as it was can end the wait, never the time by itself.
      elif [ -n "$before" ] && [ $((SECONDS - since)) -ge "$quiet_seconds" ]; then
        break
      fi
      if out_of_time; then
        echo "::warning::The phone had not settled within ${wait_seconds}s; the tests start all the same. Last seen: ${before:-no answer}"
        exit 0
      fi
      sleep "${SETTLED_LOOK_SECONDS:-3}"
    done
    echo "The phone has settled: nothing moved for ${quiet_seconds}s (waited $((SECONDS - began))s)."
    echo "$before"
    ;;
  *)
    fail "usage: $0 boot | reach HOST PORT [PORT ...] | settled"
    ;;
esac
