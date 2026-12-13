#!/usr/bin/env bash
# Used by .github/workflows/firebase-rules-tests.yml inside its emulator step, before the writer tests run. It only
# waits and checks: it never changes a test, and it fails (exit 1, with a ::error:: line in the log) instead of letting
# the tests start on a phone that is not ready, where they would be skipped or hang.
#
#   scripts/ci-phone-ready.sh boot
#       Waits until adb sees the phone, sys.boot_completed is 1 and the package manager answers.
#   scripts/ci-phone-ready.sh reach HOST PORT [PORT ...]
#       Waits until the phone itself can open a TCP connection to HOST:PORT for each PORT (the Firebase emulators on
#       the runner, which the phone reaches as 10.0.2.2). Checked from the phone, as the tests connect from there.
#
# Each waits at most READY_WAIT_SECONDS (default 180). Every adb shell call has its own limit (ADB_CALL_SECONDS,
# default 30), so a phone that stops answering counts as a failed try instead of hanging the wait.
set -euo pipefail

wait_seconds="${READY_WAIT_SECONDS:-180}"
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
  *)
    fail "usage: $0 boot | reach HOST PORT [PORT ...]"
    ;;
esac
