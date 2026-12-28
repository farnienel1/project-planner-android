#!/usr/bin/env bash
# Shuts the walk's phone off from everything but the Firebase emulators on the runner, below the app: the phone's own
# firewall, so nothing on the phone gets round it, whatever client it uses. scripts/whole-app-walk.sh runs it before the
# app is installed. Fails (exit 1, with a ::error:: line) when the lock is not on, when the proof does not hold and when the
# proof could not be made: then nothing is installed or started.
#
#   scripts/whole-app-walk-lock.sh shut    puts the lock on and proves it from the phone
#   scripts/whole-app-walk-lock.sh still   the lock is still there, first in line (before each later start)
#
# WalkRunner.kt and WalkStart.kt refuse other addresses inside the app too: the second lock.
set -uo pipefail
host=10.0.2.2
ports="8080 9099 9199" # Firestore, Auth, Storage (.github/workflows/whole-app-walk.yml)

fail() {
  echo "::error::$1 Nothing more is run."
  exit 1
}
phone() { timeout 60 adb shell "$@" 2>&1 | tr -d '\r'; }

# The first rule every packet out of the phone meets must be the jump to our chain, whose last one refuses the rest.
in_place() {
  local tables first last
  for tables in iptables ip6tables; do
    first=$(phone "$tables -w -S OUTPUT" | grep '^-A' | head -1)
    last=$(phone "$tables -w -S walk_lock" | grep '^-A' | tail -1)
    [ "$first" = "-A OUTPUT -j walk_lock" ] || fail "$tables: the lock is not the first rule (it is \"$first\")."
    case "$last" in "-A walk_lock -j REJECT"*) ;; *) fail "$tables: the lock does not end by refusing (\"$last\")." ;; esac
  done
}

# A bare connection from the phone; nothing is sent. "open", "refused", or whatever else happened. nc's own words and how it
# ended come back over two lines of adb, in either order: how it ended decides, and it must be there exactly once.
knock() {
  local said ended words
  said=$(phone "nc $3 -w 5 -q 1 $1 $2 </dev/null 2>&1 >/dev/null; echo \"ended \$?\"")
  ended=$(grep -oE '^ended [0-9]+$' <<<"$said")
  words=$(grep -vE '^ended [0-9]+$' <<<"$said" | tr '\n' ' ' | sed 's/ *$//')
  case "$ended" in
    "ended 0") echo open ;;
    # It ends with 1 for a wrong option too: only words that say there was no connection count.
    "ended 1") if grep -qiE 'refused|no address|unreachable|timed out|timeout' <<<"$words"; then echo "refused ($words)"; else echo "unclear ($words)"; fi ;;
    *) echo "unclear (${said//$'\n'/ })" ;;
  esac
}
must_refuse() {
  local got try
  for try in 1 2 3 4 5; do
    got=$(knock "$1" 443 "${3:-}")
    echo "  $2 ($1:443): $got"
    # A network that has just come back finds its way out a moment later.
    [[ "${4:-}" != name && "$got" == refused*unreachable* ]] || break
    sleep 3
  done
  # By its number the lock itself answers "Connection refused"; a phone without a network says "unreachable", which proves nothing.
  case "$got" in
    refused*[Cc]onnection\ refused*) ;;
    refused*) [ "${4:-}" = name ] || fail "Whether the lock keeps the phone from $2 could not be checked: it did not say \"Connection refused\"." ;;
    open) fail "The phone reached $2: the lock does not hold." ;;
    *) fail "Whether the phone reaches $2 could not be checked." ;;
  esac
}

# The phone reaches every emulator, so its network is up and a refusal elsewhere is the lock's. A phone that has only just
# started can lose its network for a moment ("Network is unreachable", the walk of 28 Dec 2026): asked again for half a minute.
must_reach_emulators() {
  local port got try
  for port in $ports; do
    for try in 1 2 3 4 5 6 7 8 9 10; do
      got=$(knock "$host" "$port" "")
      echo "  the emulator $host:$port: $got"
      [ "$got" = open ] && continue 2
      sleep 3
    done
    fail "The phone does not reach the emulator on $port, so \"refused\" elsewhere would prove nothing."
  done
}

case "${1:-}" in
  shut)
    timeout 60 adb root || true
    sleep 3
    timeout 60 adb wait-for-device || fail "The phone did not come back after adb root."
    [ "$(phone id -u)" = 0 ] || fail "This phone gives no root, so its firewall cannot be set."
    # A network made later (aeroplane mode on and off) counts as one without asking Google first.
    phone "settings put global captive_portal_mode 0"
    # Where adb itself comes in over the phone's network, its answers to this computer must go out.
    adb_rule=""
    if phone "netstat -tn" | grep -q ":5555 .*ESTABLISHED"; then
      adb_rule="iptables -w -A walk_lock -d $host -p tcp --sport 5555 -j ACCEPT"
      echo "adb comes in over the phone's network: its answers to $host are let out."
    fi
    # The chain is complete before the first packet is sent through it.
    said=$(phone "set -e
      iptables -w -N walk_lock
      iptables -w -A walk_lock -o lo -j ACCEPT
      for port in $ports; do iptables -w -A walk_lock -d $host -p tcp --dport \$port -j ACCEPT; done
      $adb_rule
      iptables -w -A walk_lock -j REJECT
      ip6tables -w -N walk_lock
      ip6tables -w -A walk_lock -o lo -j ACCEPT
      ip6tables -w -A walk_lock -j REJECT
      iptables -w -I OUTPUT 1 -j walk_lock
      ip6tables -w -I OUTPUT 1 -j walk_lock
      echo locked")
    [ "${said##*$'\n'}" = locked ] || fail "The phone's firewall did not take the lock: $said"
    in_place
    echo "The phone's lock:"
    phone "iptables -w -S walk_lock; ip6tables -w -S walk_lock" | sed 's/^/  /'

    echo "What the phone reaches (a bare connection, nothing sent):"
    must_reach_emulators
    for name in projectplanner.us firestore.googleapis.com; do
      must_refuse "$name" "$name by its name" "" name
      # By its number too: without a name service every name fails, lock or no lock.
      number=$(getent ahostsv4 "$name" | awk 'NR == 1 { print $1 }')
      [ -n "$number" ] || fail "This computer could not look up $name, so the check could not be made."
      must_refuse "$number" "$name by its number"
    done
    must_refuse 2001:4860:4860::8888 "Google over IPv6" -6
    # Still up after the refusals.
    must_reach_emulators
    echo "The lock holds: the emulators answer, nothing else does."
    ;;
  still)
    in_place
    echo "The phone's lock is still in place."
    ;;
  *) fail "usage: $0 shut | still." ;;
esac
