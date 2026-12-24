# Coordinator kit: how the 20 Dec launch push was run

The chat that took over on 20 Dec 2026 works as a coordinator. It sends builders out, has every PR reviewed independently, fixes what reviews and CI flag, and merges PRs once they are green and reviewed (owner, 20 Dec: "Merge everything that's ready and green"). This folder holds its tools, so a new chat can carry on where the last one stopped.

| File | What it is |
|---|---|
| `BUILDER_BRIEF.md` | The brief every builder agent is given first (common rules, worktrees, guards, PR body, trailers). Add the builder's own area, numbers and branch prefix after it. |
| `REVIEW_BRIEF.md` | The brief every independent reviewer is given (read only; High / Medium / Low; ✅ justified?). |
| `TIDY_FOLLOWUPS.md` | Low findings from reviews still open (docs items are done in the batch docs PR, code items in tidy PRs). |
| `../rows/` and `scripts/apply-doc-rows.py` | Since 22 Dec, builders put checklist and known-issue rows in `docs/rows/<branch>.md` instead of editing the two tables. The coordinator applies them in one batch docs PR with `python3 scripts/apply-doc-rows.py --apply` and reads every OLD / NEW pair it prints (`docs/rows/README.md`). |
| `WEB_PROMPTS_STATUS.md` | Which web prompts were sent, pasted and shipped. |
| `autoland.sh N REVIEWED_SHA [extra checks]` | Merges only while PR N's head is the reviewed commit (or a main merge it pushed on it); a new commit stops it for a re-review. Waits until every check on the head has completed, then merges with a **merge commit**, so every PR a combined PR contains is marked merged too. Start it about 20 seconds after a push: before that GitHub still names the old head and the script stops. |
| `land-after.sh FIRST N SHA [checks]` | Starts `autoland.sh` for N once PR FIRST has merged. |
| `ci-build.sh ["title" body-file]` | Run in a committed worktree, in the background. Pushes the branch, opens a draft PR if there is none, waits for GitHub's Build and prints PASSED or the errors. It stops that PR's own App UI and Firebase runs: they run once, in the combined PR. |
| `local-build/setup.sh`, `local-build/build.sh` | Compile the app and run every unit test in the container (see "Building here" below). |
| `local-build/screen-tests.sh` | Run the screen tests in the container, with no phone (see "Screen tests here" below). |
| `local-build/play-screenshots.sh` | Draws the Google Play phone pictures (`docs/release/play/screenshots/`) from the app's own pages with a made-up company. Not a test, not in the app; run it again when one of those pages changes. |
| `refresh-pr.sh N SHA` | Merges main into a reviewed PR with a normal push. |
| `wait-merge.sh N...` | Ends when one of them merges, closes, or loses its merge script. |
| `refresh-asks.py` | Moves the web requests shipped in 1.144.0-1.147.0 out of `docs/reports/WEB_ASKS_FOR_LAUNCH.md`. Not run yet: run it with the batch docs PR, and add what 1.148.0 and 1.149.0 shipped. |
| `WEB_NEXT.md` | What the web chat is building and where Android uses it. |
| `mergemain.sh N [BASE_SHA]` | Merges main into PR N's branch (onto BASE_SHA when given, and pushes only if the branch is still at it; the push is a fast-forward). It resolves duplicate checklist / known-issue rows with `dedup.py`. On any conflict it stops and says so. |
| `dedup.py` | Keeps one copy of each checklist or known-issue row after a merge (still needed for PRs opened before `docs/rows/`). |

## Setup in a new chat

```bash
export COORD_TMP=<your scratchpad folder>
export COMMIT_TRAILERS="Co-Authored-By: Claude <noreply@anthropic.com>
Claude-Session: <the web address of this chat>"   # never a model name
mkdir -p "$COORD_TMP" && cp docs/coordinator/*.sh docs/coordinator/*.py "$COORD_TMP"/
```

Then queue each reviewed PR with `nohup "$COORD_TMP"/autoland.sh N <reviewed sha> rulebook-parity app-ui-tests > "$COORD_TMP"/land-N.log 2>&1 &`. Docs-only PRs need no extra checks. Watch the logs with a Monitor that greps `merged|FAILED|timed out|needs a person|gave up|refused`.

## Building here

A cloud container can compile the app and run all the unit tests itself. Do that before every push: a compile error or a failed unit test then costs
minutes, not a wait for GitHub.

```bash
docs/coordinator/local-build/setup.sh
```

Once per container: installs the Android tools (about 30 seconds). Then, from the worktree you want to build:

```bash
docs/coordinator/local-build/build.sh
```

- With nothing after it: compiles the app, the unit tests and the emulator tests, and runs every unit test. Or name the tasks:
  `build.sh :app:testDebugUnitTest --tests '*BookLabourModelTest'`.
- Times on 23 Dec (4 cores, 15 GB): first build in a new container 7 minutes, downloads included; a full run when only a comment changed 43 seconds; two modules
  recompiled for a real change, with their tests, 2 min 22 s; one test class 4 seconds. That run was 2,751 unit tests.
- One build runs at a time; a second one waits its turn. Two together ran out of memory.
- `cloud.init.gradle.kts` takes the libraries from Google's own copy of Maven Central. Maven Central itself limits the containers' shared address and
  answers "not found" for files that exist, which is why building here kept failing before.
- Not possible here: the Firebase rules tests and the Rulebook tests against the real engine. They run on GitHub.
  `build.sh` compiles them, so an error in one still shows here.

## Screen tests here

The screen tests in `app/src/androidTest` also run in the container, with Robolectric in place of a phone. Run the classes your change touches before every
push, and all of them before a combined run. Run `setup.sh` first, then from the worktree:

```bash
docs/coordinator/local-build/screen-tests.sh
```

- That runs every one: about 1,500 tests in 8 minutes on 23 Dec, where GitHub needs up to an hour with its queue. Name classes to run only those:
  `screen-tests.sh VariationEditorContentTest JobDayCardTest` (about a minute).
- It prints how many passed and lists each failure with its reason. If the build or the run was cut short it says so and fails, whatever the list shows.
- **GitHub's emulator still decides.** This is a rehearsal: text is measured slightly differently, and the rulebook, PDF pages and rotation don't work in it.
  The tests that fail only for those reasons are in `screen-tests/only-here.txt` and are listed apart, each with its reason: check that it is still the same one. Add one only when GitHub's run of
  the same commit shows it green; never to get past a real failure.
- Nothing can reach the live Firebase: the tests get a project that does not exist and a dead network address.
- It changes no build file of the app; the pieces are in `local-build/screen-tests/`.

## Combined runs (since 23 Dec)

One PR's full run is 17 jobs and GitHub runs about 20 at once, so finished branches are tested together:

1. Each builder's branch passes `ci-build.sh` and an independent review.
2. Make one branch from `origin/main`, merge the reviewed branches into it one by one, and run `python3 scripts/apply-doc-rows.py --check`.
   Where two branches changed the same thing, say in the PR how it was joined, and have the joins reviewed.
3. Open "Ready changes tested together: #a, #b, ..." and queue it with `autoland.sh N SHA rulebook-parity app-ui-tests mirror-intact firebase-rules-tests`.
4. A failure is fixed in the branch it belongs to and merged across, or in the combined branch when it is small.

## Lessons from 20 Dec

1. **A bare apostrophe** in `res/values` XML breaks the release build. `scripts/check-string-resources.sh` (PR #285) catches it.
2. **Sheet content in tests** has no background of its own. Wrap it in `Surface(color = BottomSheetDefaults.ContainerColor)` for `assertStandsOutInDark` (PR #279).
3. **Never cancel a send halfway.** A send or replay already under way runs in `withContext(NonCancellable)`, so a timer restart or leaving the page cannot send it twice or lose its records (PRs #294 and #297).
4. **CI is the bottleneck.** GitHub runs about 20 jobs at once for the whole account. The screen tests run in 8 parts (`screen-tests`), then `app-ui-tests` checks that every part and every test class ran; on main only the newest commit waits. Every merge into main can put other PRs into conflict. Keep PRs small, and merge main in only when GitHub reports a conflict.
5. **Builders sometimes ran `git checkout` in the main checkout** by mistake. Check `git status` there after a builder finishes.
6. **Lazy lists only draw what is on screen.** Under `LargeTextSmallScreen`, a row lower down does not exist yet, so a test must scroll the list to it first (`onNodeWithTag("<list tag>").performScrollToNode(hasTestTag(...))`). After scrolling down, scroll back up before checking anything near the top. This failed three PRs (#279, #286, #288).
7. **Test files are not compiled by any SDK-free check** (`local-build/build.sh` does compile them). A missing import (`swipe`, #292) or an import that does not exist (`assertDoesNotExist` is a member function, #297) only fails in CI. Read every `import` line you add.
8. **Two PRs can each be fine and clash together.** After merging main in, a class name added on both sides (`BookActions`, #298) fails to compile. When a main merge touches the same package, read the compile step first. `python3 docs/coordinator/dupdecl.py <checkout>` lists class names declared twice in one package.
9. **Time merges around running CI.** Every merge into main puts most open PRs into conflict, and merging main into a PR cancels its running checks. When a merge is docs-only (it changes no code), let the other PRs' running checks finish first, then merge main into them: their results still test their code.
10. **Table rows were the main source of conflicts** (21 Dec). Almost every merge put every other open PR into conflict only because each edited rows of `docs/ANDROID_PARITY_CHECKLIST.md` and `docs/ANDROID_KNOWN_ISSUES.md`, and each conflict cost a full CI run. On 21 Dec a scratchpad script (`resolve_rows.py`, used by `restack.sh`) settled them: it took the union of the rows in each conflict block, and where both sides had the same row, the side that changed it from the merge base won; a row changed on both sides stopped for a person. It worked, but every resolve still re-ran CI. From 22 Dec builders write `docs/rows/<branch>.md` instead (new files never conflict) and the coordinator applies them in a batch. Still: merge main into a PR only when GitHub reports a conflict, never just to bring it up to date.
