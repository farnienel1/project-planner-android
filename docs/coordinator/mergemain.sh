#!/bin/bash
# usage: mergemain.sh PR [BASE_SHA]  (BASE_SHA: merge onto that commit and push only if the branch is still there)
#  -> merges origin/main into the PR branch; stops on any conflict (resolve it by hand); dedups rows main and the PR both added; pushes the merge
set -e
n=$1; at=${2:-}; R=repos/farnienel1/project-planner-android; S="$(cd "$(dirname "$0")" && pwd)"; T="${COORD_TMP:-/tmp/coord}"; mkdir -p "$T"
cd /home/user/project-planner-android; git fetch -q origin
b=$(gh api $R/pulls/$n --jq .head.ref); w=$T/wtu-$n; rm -rf $w; git worktree prune; at=${at:-$(git rev-parse origin/$b)}; git worktree add -q --detach $w $at; cd $w
if ! git merge -q --no-edit origin/main >/dev/null 2>&1; then echo "#$n CODE CONFLICT: $(git diff --name-only --diff-filter=U | tr '\n' ' ')"; git merge --abort; exit 2; fi
d1=$(grep -oE '^\| A[0-9]+ ' docs/ANDROID_PARITY_CHECKLIST.md | sort | uniq -d | tr '\n' ' '); d2=$(grep -oE '^\| [0-9]+ ' docs/ANDROID_KNOWN_ISSUES.md | sort | uniq -d | tr '\n' ' ')
if [ -n "$d1$d2" ]; then
  r1=$(python3 $S/dedup.py docs/ANDROID_PARITY_CHECKLIST.md '^\| A[0-9]+ '); r2=$(python3 $S/dedup.py docs/ANDROID_KNOWN_ISSUES.md '^\| [0-9]+ ')
  d1=$(grep -oE '^\| A[0-9]+ ' docs/ANDROID_PARITY_CHECKLIST.md | sort | uniq -d | tr '\n' ' '); d2=$(grep -oE '^\| [0-9]+ ' docs/ANDROID_KNOWN_ISSUES.md | sort | uniq -d | tr '\n' ' ')
  if [ -n "$d1$d2" ]; then echo "#$n DUPLICATE ROWS changed on both sides: [$d1] [$d2] $r1 $r2 (not pushed)"; exit 3; fi
  git commit -qam "Docs: one copy of each row after the main merge (kept from the side that changed it)

${COMMIT_TRAILERS:?set COMMIT_TRAILERS to the commit trailer lines first}"; echo "#$n duplicate rows resolved"
fi
code=$(git diff --name-only HEAD^1 HEAD | grep -v '^docs/' | tr '\n' ' ')
bash scripts/check-write-path.sh >/dev/null; bash scripts/check-rulebook-mirror.sh >/dev/null; bash scripts/check-no-rulebook-bypass.sh >/dev/null
rm -f "$T/pushed-$n"; git push -q --force-with-lease=refs/heads/$b:$at origin HEAD:refs/heads/$b; git rev-parse HEAD > "$T/pushed-$n"; echo "#$n pushed $(git rev-parse --short HEAD); code files changed by main merge: ${code:-none}"
