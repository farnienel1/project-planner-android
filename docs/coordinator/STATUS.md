# Coordinator status (latest note first)

**Goal (owner, 20 Dec):**
- Android fully usable at iPhone parity, built by **24 Dec** (moved from 27 Dec by the owner on 23 Dec).
- Launch on **1 Jan** on Google Play, the App Store and web.
- No iOS or web code changes; gaps go to the rulebook as proposals.
- Question everything built: no errors coded in.

**Owner rules for this push:**
- Merge every PR that is green and independently reviewed (memory note `feedback_merge_when_green.md`).
- Work autonomously with few questions.
- Send a push notification only for an owner action, a milestone or a date risk.

## 23 Dec, evening: the current state is at the top of `docs/HANDOVER.md`

It lists every open PR, what each waits on, the next steps, the owner's decisions and open questions. What web is building
is in `WEB_NEXT.md`, and the list for the next docs PR in `DOCS_TODO.md`. The notes below are history.

## 22 Dec, morning — coordinator

- **21 Dec: 23 PRs merged**, the whole of Part B: #274, #290, #301, #302, #305, #307, #308, #306, #309, #321, #318, #313,
  #317, #320, #304, #315, #312, #303, #319, #310, #311, #314, #316. Main at 5b50ad06, no PR left open.
  #311, #314 and #316 were merged by hand with main; each code diff was checked identical to its reviewed diff.
- **Owner, 21 Dec: Tier 1 "Core flows for 27 Dec"** (memory note `project_27dec_core_flows.md`): Home, schedule,
  warnings, H&S signing, leave and timesheets must work for staff and operatives; whatever waits on web is hidden cleanly.
  Launch stays 1 Jan. The launch checklist page has a "Launch core flows (27 Dec)" bar (section 7): a flow is Done only
  after the owner tests it on his phone.
- **Web:** the owner pasted the launch prompt and the core addendum (`docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`,
  `WEB_ADDENDUM_21DEC_CORE.md`): timesheets P232 / P234 / P233 right after Release 1; web says by 24 Dec if it cannot.
  If not, hide timesheet signing cleanly for launch. The H&S prompt P470–P473 goes to web after the timesheet items.
- **Open now:** #324 (this docs catch-up, which also adds `docs/rows/` so PRs stop clashing in the shared tables) and the
  tidy PRs from review Lows (#322, #323, #325; branch prefix `tidy-`). Each needs an independent review, then autoland.
- **Checklist count (Part A):** 2 of 82 ✅ (A3, A20) after the 22 Dec honest re-mark; A2, A5, A23, A56, A57 went 🟡,
  each with the reason in its row.
- **From now on** a PR puts its checklist / known-issue rows in `docs/rows/<branch>.md`; the coordinator applies them in
  a batch docs PR with `scripts/apply-doc-rows.py --apply`.
- **Next:** clean hiding of everything in the core flows that waits on web (menu labels included); turn
  `ORDER_EMAILS_SHOWN` on once P400 / P401 sync; sync each rulebook release when the owner types
  `rulebook <version> merged`; iOS proposal: Sat + Sun shown with Monday offers FULL DAY.

## 21 Dec, morning — new coordinator chat (latest; read this first)

- **#274** (this PR): docs review done. Its two Medium findings are fixed in `autoland.sh`: it now takes the reviewed
  commit and stops if the head changes without a re-review, and it waits for every check and stops on any conclusion
  but success / skipped / neutral (cancelled and timed out included). The Lows are fixed too (CLAUDE.md wording, one
  HANDOVER rule across MASTER_PROMPT / BUILDER_BRIEF / pending-doc-rows, mergemain comment, BUILDER_BRIEF link).
- **#290** (A48): root cause of the red build-and-test found. The controller runs on `backgroundScope`, and
  `advanceUntilIdle()` does not run background-only work, so the sheet stayed in its loading state and 8 of 9 tests
  failed. The tests now use `UnconfinedTestDispatcher`, as every other `backgroundScope` controller test does; no
  assertion changed. Main merged in (known-issue rows from both sides kept; both DI providers kept in `DataModule`).
  Head d367151. Merge when green.

## 21 Dec, 00:45 — the note the previous chat left

- **Main is green** at 2877e08c (Sync rulebook 1.132.0): all 9 checks passed.
- **Open PRs:** #274 (this handover: review it as docs, then merge) and **#290** (Material lines editor, A48): CI red,
  see its row below. #290 was missed in the 20 Dec 23:06 note; it is not merged.
- **Web:** the owner pasted one combined prompt for P330, P370, P380, P381, P410, P411 into the web chat on 21 Dec.
  Status of every web prompt: `docs/coordinator/WEB_PROMPTS_STATUS.md`. When the owner types
  `rulebook <version> merged`, sync it first.
- **Owner's own tasks** (Play Console 2–10 by 23 Dec, real phone ~26 Dec, upload 27 Dec): release guide
  `docs/release/RELEASE_GUIDE.md`. Ask the owner which are done before relying on any.
- Then the "First jobs for the new chat" below, then "Next work".

## Merged on 20 Dec

#248, #268, #269, #270, #271, #272, #273, #277, #278, #280, #281, #284, #285, #288, #289, #291, #294, #295, #296, #299, #293, #297, #282, #292, #279, #275, #286, #283, #298, #287, #276, #300.

## Open PRs: all reviewed, each waits on CI then merges

When the chat paused, its auto-merge jobs stopped with it. Queue them again with `docs/coordinator/autoland.sh` (see `README.md`). "Fixed" means the coordinator pushed the review's fixes and the PR was queued again.

**20 Dec, 18:35:** after #291 merged, main was merged into every open PR (heads: #275 a3ff7c39, #279 44350c2b, #281 050bd9ee, #282 e6589996, #283 634935a3, #286 f57bdc2d, #287 25f7e8eb, #292 55fc653b, #293 bf427935, #297 dc34da18, #298 76554228; #276 was not in conflict). `dupdecl.py` found no class declared twice in one package on any of them. All are re-running CI; the head ids in the rows below may be older than these.

**20 Dec, 20:25 update:** #299 **merged** (23a7c4c9): screen tests now get 90 minutes. Main merged in again after it, each with `dupdecl.py` clean: #275 e1fadf98, #276 b129fcdf, #282 375bac7c, #283 4ff8f126, #287 68d2989e, #292 eec07c84, #297 261c6ca5, #298 4759ddb6 (#298's screen tests had been cut off at 60 min). Re-reviews done, all PASS: #276 (876a5356..73d76455), #282 (25084e71..9fc8b5f0), #297 (c3c26b9a, e0ca66f1, 8c650904, 15839a5e — includes the Quote-only change). Test-only fixes since: #292 da69d2cf (scroll to `healthSafety.toSign` / `mine.I1`), #297 15839a5e (plain-text note looked up in the unmerged tree; it sits in a toggleable row). Still to do: #279 re-review; #279 and #286 need main merged in once their current runs end. Every PR above: merge when green.

**20 Dec, 23:06 update:** #287, #276 and #300 (Sync rulebook 1.132.0) **merged**; every PR from 20 Dec is in. `web-drift` on `main` is green again, so the owner stops getting a failure email after each merge. Open now: only #274 (this handover PR, needs its review). The first jobs for the new chat below still stand.

**20 Dec, 22:00 — where things stand (read this first).** Merged this evening: #275, #279, #282, #283, #286, #288, #292, #293, #294, #296, #297, #298, #299 (and #280, #281, #284, #291, #295 earlier). **Still open:**
- **#300 Sync rulebook 1.132.0** (web published 1.132.0 on 20 Dec, so `web-drift` failed on every push to `main` and emailed the owner after each merge). The mirror is clean (independent review). Two real-engine tests now expect 1.132.0's answers, both checked: `PeopleFormRulesTest` (an admin adding an operative now starts as its line manager, confirmed with node against the packed script) and `LeaveDecisionRulesTest` (known issue #203 fixed by web P299, a time-only cancellation now gets the decider's buttons). Merge when green; then `web-drift` on `main` goes green.
- **#276** (hide a job from an operative): re-review PASS; test fix ac72428e (scroll `projectVisibilitySettings.page` to `row.ann` on the small phone). Merge when green.
- **#287** (booking toast): `rulebook-parity` failed when the emulator would not start (corrupt system image download, port 5554 refused); its one re-run was requested at 21:58. Merge when green; if the re-run fails the same way, read the log before anything else.
- **#274** (this handover PR): needs its independent review in the new chat, then merge.

**First jobs for the new chat:** (1) one docs PR that applies `docs/coordinator/pending-doc-rows/` for every merged PR (see its README) and marks known issue #203 fixed; then re-mark the checklist and update the launch checklist page (artifact "Android Launch Checklist"; its items live in the page's database). (2) 1.132.0 follow-ups: re-record `app/src/test/resources/add-user-ui-canned.json` and fix `AddUserControllerTest:142` and the comment at `AddUserController.kt:257` (an admin now starts as the line manager); pass a missing `members` map as absent and add `sameEmailUserIds` in `AccountTypeSyncInput` (known issue #107 / P165); call `jobHiddenFromPerson` / `hiddenOperativeIdsAfterToggle` on the hide-job page (P31); `organizationIsTrial` / `organizationAccessBlocked` in the switcher; `MATERIAL_CATALOGUE_CSV_LIMIT_TEXT` on the catalogue CSV page. (3) The tidy PR (Lows below).

**20 Dec, 20:40: shared docs taken out of the open PRs.** #293 **merged** (4686add3). Its merge re-conflicted nine PRs, every time only in the checklist / known-issues / handover tables. So main was merged into all ten open PRs and their own edits to those three files were taken out and kept word for word in `docs/coordinator/pending-doc-rows/` (see its README for how to apply them in one docs PR). A trial merge of all ten onto main had no conflict and `dupdecl.py` found no class declared twice. New heads: #275 6288ebde, #276 1f58116b, #279 680fb8f1, #282 52baf237, #283 caa7db5a, #286 00a0a638, #287 56a2b28d, #292 309ac61e, #297 5f425cfd, #298 7f4223a6. All are reviewed; merge each when green — they no longer block each other.

**Lows for the tidy PR (from these reviews):** `JobEditor.setOperativeSees` (JobEditor.kt:398-425) is not in `withContext(NonCancellable)`; `MaterialSendListController.beginSend` (line ~200) should refuse Order when `orderShown` is false (today only the button gate hides it); the Order-hidden test should use the `SendEmailUi()` default, not the constant; confirm the email transport has its own timeout (the send runs NonCancellable).

**Before merging a PR marked "fixed" that does not also say "re-review passed",** run one independent re-review of only the commits after the first review (`git diff <reviewed commit> <head>`), as was done for #288. A fix pushed after review has had no second pair of eyes yet: #279 (the others are done, see the 20:25 update). Test-only scroll or import fixes (#286, #292) and #298's rename (`PersonLeaveBookActions`) need only green CI.

| PR | Branch | What | State |
|---|---|---|---|
| #271 | home-quick-actions-p207 | Home quick actions, task limit, Up next (P207–P209, P213) | **merged** (20 Dec) |
| #274 | master-prompt | Master prompt, plus this kit and status | reviewed; the kit and status (added later) need a quick docs review |
| #275 | account-inbox-iphone | Inbox, the iPhone's look (A14) | reviewed; green at bfecc910; main merged in again after #271 (dfb74c01), checks re-running — merge when green; main merged in after #280 (d21f6800), no same-name clash — merge when green |
| #276 | jobs-hide-job-ticking | Tick to hide a job from an operative (A41) | fixed: all rows wait while a save runs, plus a test fix ; main merged in after #271 (deafcd9c), all checks re-running (this also re-runs the cancelled app-ui-tests) — merge when green |
| #279 | jobs-my-list-picker-search | My list picker search (A38) | fixed: dark-mode test now draws the sheet surface; then app-ui-tests failed on a small screen (row j2 not drawn yet), test now scrolls the list to it — needs CI then merge |
| #280 | people-profile-photo | Profile photo (A58) | **merged** (20 Dec) |
| #281 | people-qualifications-proposals | Docs: why Qualifications has no editor (A59) | **merged** (20 Dec) |
| #282 | orgsettings-warnings-edit | Warnings settings editable (A74) | fixed: missing `OrgSettingsSave.Warnings` and apostrophes; all checks green at 9fc8b5f0, then main merged in (71f7dc49), checks re-running — merge when green. Low: name the Kotlin idKey logic in KI #210; main merged in after #280 (4ffc6a5f), no same-name clash — merge when green |
| #283 | jobs-works-empty-states | Projects / Small works empty states (A37) | reviewed; main merged in after #280 (cf82cdb2), no same-name clash — merge when green |
| #284 | orgsettings-company-postcode | Office postcode (A71) | **merged** 71ec013d (20 Dec) |
| #286 | sched-book-yourself-in | Book yourself in (A27) | reviewed; app-ui-tests failed (dark-mode check could not capture the day line after the test scrolled down); test now scrolls back first (913d3da0) — needs CI then merge |
| #287 | shell-booking-toast | Operative booking toast (A9) | reviewed; main merged in after #280 (f55c96f3), no same-name clash — merge when green |
| #288 | sched-grid-leave-day | Leave day opens Schedule booking (A29) | **merged** (20 Dec) after re-review PASS. Lows for the tidy PR: `JobSchedulingViewModel.kt:726` KDoc should say "and no figures"; no test for `tapTile` on a leave tile with figures |
| #290 | materials-line-editor | Material lines add / edit / delete (A48) | reviewed. **CI red (build-and-test, head c84b483a):** most `MaterialLineEditorControllerTest` cases fail (AssertionError at lines 120, 132, 141, 204, 215…). Many controller tests failing together point to a shared cause in the test set-up (for example, coroutines not run before the assertions) rather than in each case [Guessing]. Find the root cause, fix it, re-queue. Also fix the Lows in `TIDY_FOLLOWUPS.md` |
| #291 | shell-warnings-page | Warnings page look (A34, P380) | **merged** (20 Dec) |
| #292 | records-hs-toolbox-sign | Toolbox talk signing (A54) | fixed: a late offline refusal is shown; re-review passed ; screen tests did not compile (missing `swipe` import), fixed at d6101211 — needs CI then merge |
| #293 | shell-more-quick-create | Quick create User / Task tiles (A10, P381) | reviewed; screen tests were cancelled; main merged in (e244146c, after #271), all checks re-running — merge when green; main merged in after #280 (584a1ab8), no same-name clash — merge when green |
| #294 | data-outbox-retry-timer | Retry queued offline changes on a timer (A81) | **merged** (20 Dec) after re-review PASS |
| #295 | data-last-seen-heartbeat | Last active heartbeat (A79, P390) | **merged** 9c25c831 (20 Dec) |
| #296 | data-foreground-listener-reattach | Re-attach failed listeners on return (A79) | **merged** (20 Dec) |
| #297 | materials-email-send | Quote emails (A49) | fixed: the send always finishes. **Owner 20 Dec: Quote only.** Order is hidden (`ORDER_EMAILS_SHOWN = false`) until web P400 / P401 ; screen tests did not compile (bad `assertDoesNotExist` import), fixed at 8c650904 — needs CI, review of the Quote-only change, then merge |
| #298 | leave-book-for-person | Book or change a Team person's leave (A63, P410–P411) | reviewed; after the main merge its `BookActions` clashed with Book time off's, renamed to `PersonLeaveBookActions` — checks re-running, merge when green; main merged in after #280 (1129ed26), no same-name clash — merge when green |

As each PR merges, others may conflict, usually in docs rows only. `mergemain.sh` resolves those.

## Next work, in order

1. Merge the PRs above as they go green, and fix every failure at its root (never weaken a test).
2. **Home builder (A11–A13)** once #271 is merged. P numbers: P420–P429; known issues #320–#329.
3. **Schedule leftovers:** multi-day "Book yourself in" and calendar export (A27), after #286. P430–P439; known issues #330–#339.
4. **Materials:** the delivery editor for Order emails (A49), branch `materials-email-delivery-editor`, after #297. Every export it needs exists. Then turn Order on when web P400 / P401 land.
5. **Leave (A61, A62, A64):** what is left waits on web P20, P29, P300, P410 and P411.
6. **Timesheets and pay (A65–A69, A35, A36):** blocked on web P232–P236.
7. **Tidy PR:** `docs/coordinator/TIDY_FOLLOWUPS.md`.
8. **Re-mark checklist rows honestly** against the iPhone. ✅ only when the whole screen matches. On main, 7 of 82 were ✅ before today's merges.

## Owner decisions still open (none blocks the work)

- **Retry timings:** #294 copies the iPhone's waits (1, 2, 5, then every 10 minutes) until web P150 adds them to the rulebook. The default is to keep them.
- **Zero quantity:** a material quantity of 0 shows the rulebook's "above 0" message on Save, where the iPhone greys Save out. The default is to keep this.
- **Warnings settings:** the page stays read only for organisations with the nested `settings.warningDetection` map.

## Waiting on the owner

- Paste the web prompts. Group 1 was due 22 Dec, and the new `docs/reports/WEB_PROMPT_P*.md` files come from these PRs.
- Play Console tasks 2–10 by 23 Dec.
- A real-phone check around 26 Dec.
- The upload on 27 Dec. Releases and Play submissions only when the owner says so.

## iOS rule mismatch to raise in an iOS session (do not change iOS here)

- iOS lets anyone change a team member's approved leave slot. The rulebook (§9, `canBookLeaveFor`) limits that to people who may book leave for that person, and Android follows the rulebook (#298).
