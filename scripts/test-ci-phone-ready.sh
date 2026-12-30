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

# sample <name> <what it must say> <seconds at most> <system ui> <log> <ways out>. What the phone looks like at the end is in
# what it says, so a wait that ended before the change was seen says the wrong thing, on a slow computer too.
sample() {
  local ended=0
  echo 0 >"$WORK/asked"
  WORK="$WORK" UI="$4" LOG="$5" WAYS="$6" PATH="$WORK/bin:$PATH" READY_WAIT_SECONDS="$3" SETTLED_QUIET_SECONDS=2 SETTLED_LOOK_SECONDS=1 \
    bash "$READY" settled >"$WORK/out" 2>&1 || ended=$?
  if [ "$ended" = 0 ] && tr '\n' ' ' <"$WORK/out" | grep -qE "$2"; then pass=$((pass + 1))
  else fail=$((fail + 1)); echo "FAIL: $1 (ended $ended, expected \"$2\")"; sed 's/^/    | /' "$WORK/out"; fi
}

SETTLED="The phone has settled: .* System UI"
NOT="had not settled within 4s"
QUIET='echo "E ActivityManager: ANR in com.android.phone"'
WAY='echo "default via fe80::2 dev wlan0 expires $((1800 - ASKED))sec"'
sample "a quiet phone" "$SETTLED 41, not responding so far: 1 default via fe80::2 dev wlan0 " 30 'echo 41' "$QUIET" "$WAY"
sample "System UI starts again" "$SETTLED 52," 30 '[ "$ASKED" -lt 2 ] && echo 41 || echo 52' "$QUIET" "$WAY"
sample "another program stops responding" "$SETTLED 41, not responding so far: 2" 30 'echo 41' "$QUIET"'; [ "$ASKED" -lt 2 ] || '"$QUIET" "$WAY"
sample "the Wi-Fi comes back by another way" "$SETTLED 41, not responding so far: 1 default via fe80::3" 30 'echo 41' "$QUIET" 'case $ASKED in 1) '"$WAY"' ;; 2) ;; *) echo "default via fe80::3 dev wlan0" ;; esac'
sample "it never settles" "$NOT.*Last seen: System UI" 4 'echo "$ASKED"' "$QUIET" "$WAY"
sample "System UI is not running" "$NOT.*Last seen: no answer" 4 'exit 1' "$QUIET" "$WAY"
sample "no program ever stopped responding, no network" "$SETTLED 41, not responding so far: 0" 30 'echo 41' 'exit 0' 'exit 1'

echo "ci-phone-ready.sh settled: $pass passed, $fail failed"
[ "$fail" -eq 0 ]
