#!/bin/bash
# usage: wait-merge.sh PR...   exits when any of them merges, closes, or its merge watcher stops
R=repos/farnienel1/project-planner-android; S="${COORD_TMP:-/tmp/coord}"
for i in $(seq 1 220); do for n in "$@"; do s=$(gh api $R/pulls/$n --jq '"\(.state) \(.merged) \(.merge_commit_sha)"' 2>/dev/null)
case "$s" in "closed true"*) echo "#$n MERGED $s"; exit 0;; "closed false"*) echo "#$n CLOSED $s"; exit 1;; esac
pgrep -f "autoland.sh $n " >/dev/null || { sleep 8; s=$(gh api $R/pulls/$n --jq .merged); echo "#$n watcher stopped, merged=$s"; tail -n 3 $S/land-$n.log; exit 1; }; done; sleep 30; done; echo "still open: $*"
