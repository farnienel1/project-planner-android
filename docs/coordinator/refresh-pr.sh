#!/bin/bash
# refresh-pr.sh PR REVIEWED_FULL_SHA : merges main into a reviewed PR with a normal push. Prints the new head.
# Stops, pushing nothing, if the PR moved past the reviewed commit or the merge conflicts.
set -euo pipefail
PR=$1; SHA=$2; R=repos/farnienel1/project-planner-android; K="${COORD_TMP:-/tmp/coord}"; mkdir -p "$K"; REPO="${REPO:-/home/user/project-planner-android}"
: "${COMMIT_TRAILERS:?export COMMIT_TRAILERS first}"
read -r head branch state < <(gh api "$R/pulls/$PR" --jq '"\(.head.sha) \(.head.ref) \(.state)"')
[ "$state" = open ] || { echo "#$PR is $state"; exit 1; }
[ "$head" = "$SHA" ] || { echo "#$PR head is $head, not the reviewed $SHA"; exit 1; }
cd "$REPO"; git fetch -q origin main "$branch"
W=$K/refresh-$PR; git worktree add -q --detach "$W" "$SHA"
trap 'cd "$REPO"; git worktree remove --force "$W"' EXIT
cd "$W"
if git merge-base --is-ancestor origin/main HEAD; then echo "#$PR already has main"; exit 0; fi
if ! git merge -q --no-commit --no-ff origin/main; then echo "#$PR CONFLICTS:"; git diff --name-only --diff-filter=U; git merge --abort; exit 1; fi
if [ -n "${EXTRA_EDIT:-}" ]; then bash -c "$EXTRA_EDIT"; git add -A; fi
python3 scripts/apply-doc-rows.py --check | tail -1; bash scripts/check-rulebook-mirror.sh | tail -1
git commit -q -m "Merge main into $branch

$COMMIT_TRAILERS"
git push -q origin "HEAD:refs/heads/$branch"
echo "#$PR new head $(git rev-parse HEAD)"
