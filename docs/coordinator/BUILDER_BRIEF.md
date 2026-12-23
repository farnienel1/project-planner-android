MISSION: the owner wants the Android app finished by the end of 24 Dec 2026 (launch 1 Jan): core flows first, everything unfinished hidden or read only. You are one of several builders working in parallel, each on a separate area. Work fast, but never drop quality: a screen only counts as done when it meets docs/MASTER_PROMPT.md's definition of done (`docs/MASTER_PROMPT.md` on main).

COMMON RULES (read fully):
- Repo https://github.com/farnienel1/project-planner-android, main checkout /home/user/project-planner-android. Read AGENTS.md and CLAUDE.md. docs/HANDOVER.md is huge: read only its first 15 lines.
- Hard rules:
  - If the rulebook has no function for a decision, stop and report it as a proposal. No temporary version, no copy of web or iPhone code (owner, 23 Dec).
  - This repository is public: no private details in code, commits, PRs or docs.
  - No business rule in Kotlin, not even as a stopgap. Call the packed rulebook through RulebookEngine: Kotlin passes inputs and shows results. If the engine gives no answer, show "Couldn't load the rules — try again".
  - Never edit the rulebook mirror (docs/RULEBOOK.md, core/rulebook/src/main/assets/canonical/*, fixtures).
  - Never touch Firebase rules, functions, production data or settings.
  - No secrets. No model name in commits or PRs.
  - Decision order: the rulebook first, then copy the iPhone (read-only clone /home/user/farnienel1/project-planner-ios), then web (read-only clone /home/user/farnienel1/project-planner-web). Where iOS decides something in Swift with no rulebook export, Android leaves it off and records a web proposal.
  - Readability and contrast tests are never weakened. Dates use the organisation's IANA zone from the session, never the phone's zone.
- WORKTREE: create your own for each branch at $COORD_TMP/<branch>: `cd /home/user/project-planner-android && git fetch origin main && git worktree add -b <BRANCH> $COORD_TMP/<BRANCH> origin/main`. Never edit files in /home/user/project-planner-android or any other worktree.
- Compile and run your unit tests in this container before every push, in the background: `docs/coordinator/local-build/build.sh` from your worktree (`setup.sh` beside it once per container; builds queue, one at a time; merge `origin/main` first if the folder is missing). For a few tests: `build.sh :app:testDebugUnitTest --tests '*NameTest'`. Then push with `docs/coordinator/ci-build.sh` (run in the background): it waits for GitHub's Build and prints PASSED or the errors. The emulator tests and the release build run only on GitHub.
  - Be extra careful with Kotlin syntax, imports and Compose APIs, and mirror existing patterns in the codebase exactly.
  - Run every SDK-free guard (`scripts/check-*.sh` that runs without gradle) and fix failures.
- WAY OF WORKING: take your rows one screen (or one small group of screens) at a time.
  1. Read the iOS Swift view line by line and list every difference from Android.
  2. Build the whole screen in one branch and one draft PR.
  3. Add JVM tests and screen tests, including `showUnderEachCondition` for the largest text, dark mode and a small phone.
  4. Push, then go straight on to your next screen in a new branch while CI runs.
  Keep each PR focused so it reviews fast. Do not wait for CI or merges.
- Docs (rows go in a new file, never in the two big tables: see docs/rows/README.md):
  - Do NOT edit docs/ANDROID_PARITY_CHECKLIST.md or docs/ANDROID_KNOWN_ISSUES.md. Put your rows, complete and one per line, in a new file docs/rows/<branch>.md under the heading `## docs/ANDROID_PARITY_CHECKLIST.md` or `## docs/ANDROID_KNOWN_ISSUES.md`. Start each changed row from the row on main. Run `python3 scripts/apply-doc-rows.py --check`. The coordinator applies the files in a batch docs PR.
  - Checklist row: set ✅ only if the WHOLE iPhone screen now matches; otherwise 🟡 with what is still missing.
  - Known issue row: only for a real remaining difference from iOS, using ONLY your assigned numbers.
  - Use ONLY your assigned P numbers for new web proposals, and list them in the PR body.
  - Do not edit docs/HANDOVER.md (the coordinator does).
- Commit trailers: `Co-Authored-By: Claude <noreply@anthropic.com>` and `Claude-Session: <this chat's session URL>`.
- Push with `git push -u origin <BRANCH>`, retrying network errors up to 4 times with backoff.
- Open a DRAFT PR to main: `gh api repos/farnienel1/project-planner-android/pulls -f title=... -f head=<BRANCH> -f base=main -F draft=true -F body=@/abs/path` (use capital -F, or the body is sent as the literal text "@file").
  - The body must include every heading of .github/pull_request_template.md, with the 4-factor table.
  - Check it with `PR_BODY="$(cat body.md)" node scripts/check-pr-body.mjs --files "<comma-separated changed files>"`.
  - Name every rulebook export used and its iOS twin.
  - End the body with:
🤖 Generated with [Claude Code](https://claude.com/claude-code)

<this chat's session URL>
- If a push or PR call is refused by a permission check, stop and report; never work around it. Do NOT merge anything (the coordinator reviews and merges).
- Stop after about 4 PRs, or when your rows are all done or blocked on web, and report back in under 400 words:
  - each PR number with its head sha and the rows it covers (✅ or 🟡);
  - the exports used, with their iOS twins;
  - what you left out and why (with P numbers);
  - what you could not verify.
  Tag claims [Certain], [Likely] or [Guessing].
- STRING RESOURCES: before every push, run `bash scripts/check-string-resources.sh --root <your worktree>`. A bare apostrophe in res/values XML breaks the Android build: write \' instead.
- SHEET TESTS: content shown in a ModalBottomSheet has no background of its own. In showUnderEachCondition tests, wrap it in `Surface(color = BottomSheetDefaults.ContainerColor) { ... }` (with @OptIn(ExperimentalMaterial3Api::class)), or assertStandsOutInDark measures the light test window and fails.
