#!/bin/bash
# usage: land-after.sh FIRST_PR PR SHA checks…   Starts autoland.sh for PR once FIRST_PR has merged; stops if it closes unmerged.
f=$1; shift; R=repos/farnienel1/project-planner-android; K="$(cd "$(dirname "$0")" && pwd)"
for i in $(seq 1 360); do s=$(gh api $R/pulls/$f --jq '"\(.merged) \(.state)"' 2>/dev/null)
  case "$s" in "true "*) exec "$K"/autoland.sh "$@";; "false closed") echo "#$f closed without merging: #$1 not started"; exit 1;; esac; sleep 30; done
echo "#$f not merged in 3 hours"; exit 1
