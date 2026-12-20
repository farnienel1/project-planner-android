#!/bin/bash
# usage: autoland.sh PR [extra-check ...] — waits for build-and-test, release-build (+extras) on head; if main moved and the clash is
# clean (mergemain.sh exit 0), merges main in and waits again (max 5 rounds); then squash-merges.
n=$1; shift; need="build-and-test release-build $*"; R=repos/farnienel1/project-planner-android; S="$(cd "$(dirname "$0")" && pwd)"; T="${COORD_TMP:-/tmp/coord}"; mkdir -p "$T"
for round in 1 2 3 4 5; do
  s=$(gh api $R/pulls/$n --jq .head.sha); ok=
  for i in $(seq 1 240); do
    [ "$(gh api $R/pulls/$n --jq .head.sha)" = "$s" ] || { ok=moved; break; }
    j=$(gh api "$R/commits/$s/check-runs?per_page=100")
    fail=$(echo "$j" | jq -r '[.check_runs|group_by(.name)[]|max_by(.started_at)|select(.conclusion=="failure")|.name]|join(" ")')
    [ -n "$fail" ] && { echo "#$n FAILED on ${s:0:7}: $fail"; exit 1; }
    ok=1; for c in $need; do
      r=$(echo "$j" | jq -r --arg c "$c" '[.check_runs[]|select(.name==$c)|.conclusion//"pending"]|last//"none"')
      [ "$r" = success ] || ok=; done
    [ -n "$ok" ] && break; sleep 30
  done
  [ "$ok" = moved ] && { echo "#$n head moved while waiting; next round"; continue; }
  [ -z "$ok" ] && { echo "#$n timed out"; exit 1; }
  [ "$(gh api $R/pulls/$n --jq .head.sha)" = "$s" ] || { echo "#$n head moved; next round"; continue; }
  gh api -X POST $R/pulls/$n/ccr/ready_for_review >/dev/null 2>&1; sleep 5
  st=$(gh api $R/pulls/$n --jq .mergeable_state)
  if [ "$st" = dirty ]; then echo "#$n dirty on round $round; merging main"; (cd /home/user/project-planner-android && git fetch -q origin main && $S/mergemain.sh $n) || { echo "#$n mergemain needs a person"; exit 2; }; sleep 20; continue; fi
  t=$(gh api $R/pulls/$n --jq .title)
  gh api -X PUT $R/pulls/$n/merge -f merge_method=squash -f "commit_title=$t (#$n)" -f sha=$s --jq '"#'$n' merged "+.sha[0:8]' && exit 0
  echo "#$n merge call refused; next round"; sleep 20
done; echo "#$n gave up after 5 rounds"; exit 1
