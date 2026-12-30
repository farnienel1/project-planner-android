#!/usr/bin/env bash
# Self-test for scripts/ci-phone-ready.sh settled: a pretended phone whose System UI, log and network move, or don't.
#
#   bash scripts/test-ci-phone-ready.sh
set -euo pipefail
READY="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/ci-phone-ready.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
pass=0
fail=0

mkdir -p "$WORK/bin"
tool() { printf '#!/usr/bin/env bash\n%s\n' "$2" >"$WORK/bin/$1"; chmod +x "$WORK/bin/$1"; }
# How many times the phone was asked, so a sample can change after a while.
tool adb 'n=$(($(cat "$WORK/asked") + 1)); echo "$n" >"$WORK/asked"; [ "$1" = shell ] && ASKED=$n sh -c "$2"'
tool pidof 'eval "$UI"'
tool logcat 'eval "$LOG"'
tool ip 'eval "$WAYS"'

# sample <name> <what it must say> <fewest seconds> <system ui> <log> <ways out>
sample() {
  local began=$SECONDS ended=0
  echo 0 >"$WORK/asked"
  WORK="$WORK" UI="$4" LOG="$5" WAYS="$6" PATH="$WORK/bin:$PATH" READY_WAIT_SECONDS=7 SETTLED_QUIET_SECONDS=2 SETTLED_LOOK_SECONDS=1 \
    bash "$READY" settled >"$WORK/out" 2>&1 || ended=$?
  if [ "$ended" = 0 ] && grep -qF "$2" "$WORK/out" && [ $((SECONDS - began)) -ge "$3" ]; then pass=$((pass + 1))
  else fail=$((fail + 1)); echo "FAIL: $1 (ended $ended after $((SECONDS - began))s, expected \"$2\" after ${3}s or more)"; sed 's/^/    | /' "$WORK/out"; fi
}

SETTLED="The phone has settled"
NOT="had not settled within 7s"
QUIET='echo "E ActivityManager: ANR in com.android.phone"'
WAY='echo "default via fe80::2 dev wlan0 expires $((1800 - ASKED))sec"'
sample "a quiet phone" "$SETTLED" 2 'echo 41' "$QUIET" "$WAY"
sample "System UI starts again" "$SETTLED" 3 '[ "$ASKED" -lt 2 ] && echo 41 || echo 52' "$QUIET" "$WAY"
sample "another program stops responding" "$SETTLED" 3 'echo 41' "$QUIET"'; [ "$ASKED" -lt 2 ] || '"$QUIET" "$WAY"
sample "the Wi-Fi goes away and comes back" "$SETTLED" 4 'echo 41' "$QUIET" '[ "$ASKED" -eq 2 ] || '"$WAY"
sample "it never settles" "$NOT" 7 'echo "$ASKED"' "$QUIET" "$WAY"
sample "System UI is not running" "Last seen: no answer" 7 'exit 1' "$QUIET" "$WAY"
sample "no program ever stopped responding, no network" "not responding so far: 0" 2 'echo 41' 'exit 0' 'exit 1'

echo "ci-phone-ready.sh settled: $pass passed, $fail failed"
[ "$fail" -eq 0 ]
