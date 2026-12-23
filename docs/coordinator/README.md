# Coordinator kit: how the 20 Dec launch push was run

The chat that took over on 20 Dec 2026 works as a coordinator. It sends builders out, has every PR reviewed independently, fixes what reviews and CI flag, and merges PRs once they are green and reviewed (owner, 20 Dec: "Merge everything that's ready and green"). This folder holds its tools, so a new chat can carry on where the last one stopped.

| File | What it is |
|---|---|
| `BUILDER_BRIEF.md` | The brief every builder agent is given first (common rules, worktrees, guards, PR body, trailers). Add the builder's own area, numbers and branch prefix after it. |
| `REVIEW_BRIEF.md` | The brief every independent reviewer is given (read only; High / Medium / Low; ✅ justified?). |
| `TIDY_FOLLOWUPS.md` | Low findings from reviews still open (docs items are done in the batch docs PR, code items in tidy PRs). |
| `../rows/` and `scripts/apply-doc-rows.py` | Since 22 Dec, builders put checklist and known-issue rows in `docs/rows/<branch>.md` instead of editing the two tables. The coordinator applies them in one batch docs PR with `python3 scripts/apply-doc-rows.py --apply` and reads every OLD / NEW pair it prints (`docs/rows/README.md`). |
| `WEB_PROMPTS_STATUS.md` | Which web prompts were sent, pasted and shipped. |
| `autoland.sh N REVIEWED_SHA [extra checks]` | Merges only while PR N's head is the reviewed commit (or a main merge it pushed on it); a new commit stops it for a re-review. Waits until every check on the head has completed; build-and-test, release-build and the extra checks must pass, and any conclusion but success / skipped / neutral stops it. If main has moved and a conflict appears, it runs `mergemain.sh` and waits again. Then it marks the PR ready and squash-merges it. It stops on any failed check. Run it only for a PR that has been reviewed. |
| `mergemain.sh N [BASE_SHA]` | Merges main into PR N's branch (onto BASE_SHA when given, and pushes only if the branch is still at it; the push is a fast-forward). It resolves duplicate checklist / known-issue rows with `dedup.py`. On any conflict it stops and says so. |
| `dedup.py` | Keeps one copy of each checklist or known-issue row after a merge (still needed for PRs opened before `docs/rows/`). |

## Setup in a new chat

```bash
export COORD_TMP=<your scratchpad folder>
export COMMIT_TRAILERS="Co-Authored-By: ... (this chat's trailer lines)"
cp docs/coordinator/*.sh docs/coordinator/dedup.py "$COORD_TMP"/
```

Then queue each reviewed PR with `nohup "$COORD_TMP"/autoland.sh N <reviewed sha> rulebook-parity app-ui-tests > "$COORD_TMP"/land-N.log 2>&1 &`. Docs-only PRs need no extra checks. Watch the logs with a Monitor that greps `merged|FAILED|timed out|needs a person|gave up|refused`.

## Lessons from 20 Dec

1. **A bare apostrophe** in `res/values` XML breaks the release build. `scripts/check-string-resources.sh` (PR #285) catches it.
2. **Sheet content in tests** has no background of its own. Wrap it in `Surface(color = BottomSheetDefaults.ContainerColor)` for `assertStandsOutInDark` (PR #279).
3. **Never cancel a send halfway.** A send or replay already under way runs in `withContext(NonCancellable)`, so a timer restart or leaving the page cannot send it twice or lose its records (PRs #294 and #297).
4. **CI is the bottleneck.** GitHub runs about 20 jobs at once for the whole account. The screen tests run in 8 parts (`screen-tests`), then `app-ui-tests` checks that every part and every test class ran; on main only the newest commit waits. Every merge into main can put other PRs into conflict. Keep PRs small, and merge main in only when GitHub reports a conflict.
5. **Builders sometimes ran `git checkout` in the main checkout** by mistake. Check `git status` there after a builder finishes.
6. **Lazy lists only draw what is on screen.** Under `LargeTextSmallScreen`, a row lower down does not exist yet, so a test must scroll the list to it first (`onNodeWithTag("<list tag>").performScrollToNode(hasTestTag(...))`). After scrolling down, scroll back up before checking anything near the top. This failed three PRs (#279, #286, #288).
7. **Test files are not compiled by any SDK-free check.** A missing import (`swipe`, #292) or an import that does not exist (`assertDoesNotExist` is a member function, #297) only fails in CI. Read every `import` line you add.
8. **Two PRs can each be fine and clash together.** After merging main in, a class name added on both sides (`BookActions`, #298) fails to compile. When a main merge touches the same package, read the compile step first. `python3 docs/coordinator/dupdecl.py <checkout>` lists class names declared twice in one package.
9. **Time merges around running CI.** Every merge into main puts most open PRs into conflict, and merging main into a PR cancels its running checks. When a merge is docs-only (it changes no code), let the other PRs' running checks finish first, then merge main into them: their results still test their code.
10. **Table rows were the main source of conflicts** (21 Dec). Almost every merge put every other open PR into conflict only because each edited rows of `docs/ANDROID_PARITY_CHECKLIST.md` and `docs/ANDROID_KNOWN_ISSUES.md`, and each conflict cost a full CI run. On 21 Dec a scratchpad script (`resolve_rows.py`, used by `restack.sh`) settled them: it took the union of the rows in each conflict block, and where both sides had the same row, the side that changed it from the merge base won; a row changed on both sides stopped for a person. It worked, but every resolve still re-ran CI. From 22 Dec builders write `docs/rows/<branch>.md` instead (new files never conflict) and the coordinator applies them in a batch. Still: merge main into a PR only when GitHub reports a conflict, never just to bring it up to date.
