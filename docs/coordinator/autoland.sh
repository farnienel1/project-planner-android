#!/bin/bash
# usage: autoland.sh PR REVIEWED_SHA [extra-check ...]
# Merges PR only while its head is the reviewed commit (or a main merge this script pushed on top of it).
# Waits until EVERY check run on the head has completed; build-and-test, release-build and the extras must be present
# and succeed; any other conclusion than success / skipped / neutral stops it. If main moved and the clash is clean
# (mergemain.sh exit 0), merges main in and waits again (max 5 rounds); then merges (a merge commit, so every PR a
# combined PR contains is marked merged too) with the head pinned. Start it about 20 seconds after a push: before
# that GitHub still names the old head and the script stops.
n=$1; reviewed=$2; shift 2 || { echo "usage: autoland.sh PR REVIEWED_SHA [extra-check ...]"; exit 64; }
need="build-and-test release-build $*"; R=repos/farnienel1/project-planner-android; S="$(cd "$(dirname "$0")" && pwd)"; T="${COORD_TMP:-/tmp/coord}"; mkdir -p "$T"
[[ "$reviewed" =~ ^[0-9a-f]{40}$ ]] || { echo "REVIEWED_SHA must be the full 40-character commit id, not a branch or short id"; exit 64; }
allowed=$reviewed
for round in 1 2 3 4 5; do
  s=$(gh api $R/pulls/$n --jq .head.sha)
  [ "$s" = "$allowed" ] || { echo "#$n head ${s:0:7} is not the reviewed ${allowed:0:7}: needs a person (re-review the new commits)"; exit 2; }
  ok=
  for i in $(seq 1 240); do
    [ "$(gh api $R/pulls/$n --jq .head.sha)" = "$s" ] || { echo "#$n head moved while waiting: needs a person (re-review the new commits)"; exit 2; }
    j=$(gh api "$R/commits/$s/check-runs?per_page=100")
    bad=$(echo "$j" | jq -r '[.check_runs|group_by(.name)[]|max_by(.started_at // "9999")|select(.status=="completed" and (.conclusion|IN("success","skipped","neutral")|not))|"\(.name)=\(.conclusion)"]|join(" ")')
    [ -n "$bad" ] && { echo "#$n FAILED on ${s:0:7}: $bad"; exit 1; }
    running=$(echo "$j" | jq -r '[.check_runs[]|select(.status!="completed")]|length')
    ok=1; [ "$running" = 0 ] || ok=
    for c in $need; do
      r=$(echo "$j" | jq -r --arg c "$c" '[.check_runs[]|select(.name==$c)]|max_by(.started_at // "9999")|.conclusion//"pending"')
      case "$r" in success) ;; pending|null) ok= ;; *) echo "#$n required check $c ended $r on ${s:0:7}"; exit 1 ;; esac; done
    [ -n "$ok" ] && break; sleep 30
  done
  [ -z "$ok" ] && { echo "#$n timed out"; exit 1; }
  gh api -X POST $R/pulls/$n/ccr/ready_for_review >/dev/null 2>&1 || echo "#$n ready_for_review call failed (merge will be refused while draft)"; sleep 5
  st=$(gh api $R/pulls/$n --jq .mergeable_state)
  if [ "$st" = dirty ]; then
    echo "#$n dirty on round $round; merging main"
    (cd "${REPO:-/home/user/project-planner-android}" && git fetch -q origin main && $S/mergemain.sh $n $s) || { echo "#$n mergemain needs a person"; exit 2; }
    # only the exact commit mergemain.sh pushed (a main merge onto $s) may be merged without a new review
    allowed=$(cat "$T/pushed-$n" 2>/dev/null); rm -f "$T/pushed-$n"
    [[ "$allowed" =~ ^[0-9a-f]{40}$ ]] || { echo "#$n mergemain pushed nothing: needs a person"; exit 2; }
    sleep 20; continue
  fi
  t=$(gh api $R/pulls/$n --jq .title)
  gh api -X PUT $R/pulls/$n/merge -f merge_method=merge -f "commit_title=Merge #$n: $t" -f sha=$s --jq '"#'$n' merged "+.sha[0:8]' && exit 0
  echo "#$n merge call refused; next round"; sleep 20
done; echo "#$n gave up after 5 rounds"; exit 1
