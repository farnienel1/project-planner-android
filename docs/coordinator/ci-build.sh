#!/bin/bash
# usage: cd <your worktree, everything committed> && <repo>/docs/coordinator/ci-build.sh [PR title] [PR body file]
# Compiles and runs every unit test on GitHub (about 10 minutes, many branches at once) instead of the local Gradle queue.
# Pushes the branch, opens a draft PR if there is none (title and body file needed then), stops that commit's full
# emulator runs (the coordinator tests those in one combined run) and waits for Build. The Rulebook run is kept when the
# branch changes a core androidTest file, because only that run compiles those files.
# Prints PASSED, or the compile errors and failing tests. Run it with run_in_background.
R=repos/farnienel1/project-planner-android
b=$(git branch --show-current); [ -n "$b" ] && [ "$b" != main ] || { echo "be on your own branch"; exit 64; }
[ -z "$(git status --porcelain)" ] || { echo "commit first: $(git status --porcelain | wc -l) changed files"; exit 64; }
git fetch -q origin main || exit 1
for i in 1 2 3 4; do git push -q -u origin "$b" && break; [ $i = 4 ] && { echo "push failed"; exit 1; }; sleep $((2**i)); done
h=$(git rev-parse HEAD)
pr=$(gh api "$R/pulls?state=open&head=farnienel1:$b" --jq '.[0].number // empty')
if [ -z "$pr" ]; then
  [ -n "$1" ] && [ -f "$2" ] || { echo "no open PR: give a title and a body file (the template's every heading)"; exit 64; }
  PR_BODY="$(cat "$2")" node scripts/check-pr-body.mjs || exit 1
  pr=$(gh api -X POST $R/pulls -f title="$1" -f head="$b" -f base=main -F draft=true -F body=@"$2" --jq .number) || exit 1
fi
echo "PR #$pr at $h"
keep=; git diff --name-only origin/main...HEAD | grep -qE '^core/[a-z]+/src/androidTest/' && keep=1
build=; stopped=" "
for i in $(seq 1 100); do
  while IFS=$'\t' read -r id name st; do
    case "$name" in
      Build) build=$id;;
      "App UI tests"|"Firebase rules tests"|Rulebook)
        [ "$name" = Rulebook ] && [ -n "$keep" ] && { rb=$id; continue; }
        [ "$st" != completed ] && case "$stopped" in *" $id "*) ;; *) gh api -X POST "$R/actions/runs/$id/cancel" >/dev/null 2>&1 && { stopped="$stopped$id "; echo "stopped $name (tested in the combined run)"; };; esac;;
    esac
  done < <(gh api "$R/actions/runs?head_sha=$h&event=pull_request&per_page=50" --jq '.workflow_runs[]|"\(.id)\t\(.name)\t\(.status)"' 2>/dev/null)
  if [ -n "$build" ]; then
    j=$(gh api "$R/actions/runs/$build/jobs" --jq '.jobs[]|select(.name=="build-and-test")|"\(.id) \(.status) \(.conclusion)"' 2>/dev/null)
    set -- $j
    if [ "$2" = completed ]; then
      if [ "$3" = success ]; then
        echo "PASSED: compiled, every unit test and lint green. PR #$pr at $h"
        [ -n "$keep" ] && echo "The Rulebook run ${rb} is still going: https://github.com/farnienel1/project-planner-android/actions/runs/${rb}"
        exit 0
      fi
      echo "Build ended: $3. https://github.com/farnienel1/project-planner-android/actions/runs/$build"
      gh api "$R/actions/jobs/$1/logs" 2>/dev/null | sed 's/^[0-9TZ:.-]* //' | grep -E '^e: |FAILED|error:|What went wrong|##\[error\]|AssertionError|\.kt:[0-9]+\)|Lint found' | head -60
      exit 1
    fi
  fi
  [ $i -lt 6 ] && sleep 10 || sleep 45
done
echo "still running after the wait: PR #$pr at $h"; exit 2
