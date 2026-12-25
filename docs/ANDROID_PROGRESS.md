# Android progress

## Status, 24 Dec 2026, night

**63 of the 82 screens in `docs/ANDROID_PARITY_CHECKLIST.md` match the iPhone (✅, 77%); 19 are partly done (🟡).** [Certain, counted from the
table] That was 14 this morning. Each of the 19 rows names the part that is left. Most wait for a rule the rulebook does not have yet.
Nothing here has been tried on a real phone yet, so no screen has the owner's own tick.

- What a user would miss: `docs/reports/NOT_FINISHED_25DEC.md`.
- What went in today, what waits and what the owner must do: the top of `docs/HANDOVER.md`.
- What the next rulebooks bring, screen by screen: `docs/coordinator/WEB_NEXT.md`.

Everything below is history.

## Final status for the parity push, 19 Dec 2026, 00:45 UK (deadline 03:00)

Plain answer: **Android did not reach parity with the iPhone by Sat 19 Dec 03:00.** [Certain] On `main`, 7 of the 82
screen rows in `docs/ANDROID_PARITY_CHECKLIST.md` match the iPhone (✅) and 73 are partly done (🟡), the same as on
18 Dec at 12:45, because tonight's work is built and green but not yet merged.

**Merged on 18–19 Dec** (squash merges on `main`):

| PR | What |
|---|---|
| #216 | Quick add on an empty grid tile (S6) |
| #265, #266 | Progress notes; the owner's P284 answer recorded |
| #267 | Sync rulebook 1.131.0 (web 1.129.0–1.131.0: 20 exports added, none removed). Existing behaviour changed: a leave row with only `cancellationRequestedByUserId` now counts as a cancellation request; `annual_leave.adjust` is online only; `appUpdateRequired` now answers for Android |

**Built, independently reviewed and green, waiting only for the owner's OK to merge** (the latest run of every check
passed on the current head unless the row says otherwise):

| PR | What it switches on | Checklist rows |
|---|---|---|
| #272 | Quick add test fix: the test feeds the typed notes back as the app does. It was failing on #267, #268 and #270 (`Bring ladder, `) | none (test only) |
| #268 | Forced update for Android (P1): an older build is blocked when the owner sets `minimumAndroidBuild` | A4 |
| #248 | Opening another company (A8, P46, P264, P265): the rulebook's open decision, with a Switch button on the refusal screen | A8 |
| #269 | Booking hours (P210–P212) in the booking wizard; "Couldn't load the rules" in place of a missing answer | A30 |
| #271 | Home quick actions (P207–P213): customise, add, remove, move, task-limit banner. Two header fixes tonight (no line limit, buttons wrap at the largest text) were not part of its review | A11, A12 |
| #270 | Leave decisions (P272–P281): request cancellation, keep booking, the notices. **Red**: only the Quick add test above; it reruns once #272 is on `main` | A61–A63 |

Until those merge, the checklist rows above stay as they are on `main`. After merging, each row still needs the whole
iPhone screen checked before it is marked ✅.

**Still waiting on web.**

| Waiting on web | What it unlocks |
|---|---|
| P284 (owner answered: copy the iPhone) | an admin adding an operative from Operatives "+" starts as their line manager |
| P232–P236 | timesheets |
| P299–P303 (new) | leave and Home gaps found tonight (see known issues #203, #205, #206) |
| P28, P36, P79, P110, P111, P116, P132, P133 and the rest in `docs/reports/` | smaller gaps already listed |

**Not yet verified.**
- Nothing from this week has been tried on a real phone or on the owner's test organisation, only on CI emulators.
- Android 10 and a budget phone are unchecked (known issues #3, #5).
- [Guessing] Quick add notes may lose or reorder a character when someone types very fast, because the text goes
  through the screen's state flow before it shows again. No test covers it.

**Next.**
1. Owner: say whether to merge #272, #248, #268, #269 and #271, then #270 once it is green.
2. Then: re-mark checklist rows A4, A8, A11, A12, A30 and A61–A63 against the iPhone, one by one.
3. Owner: paste the P284 line into the web chat; sync each new rulebook in its own PR.
4. Owner: try the app on a real phone on the test organisation before any tester upload (Q122).

## Status on 18 Dec 2026, 12:45 UK (parity push to Sat 19 Dec 03:00)

Plain answer: **Android will not be at parity with the iPhone by Sat 19 Dec 03:00.** [Likely: a forecast] Today web shipped
rulebooks 1.126.0–1.128.0 and Android switched on everything they unlocked, but the forced-update gate (P1), opening
another company (P264/P265) and the leave rules (P272–P281) still wait on web. 73 of the 82 screen rows in
`docs/ANDROID_PARITY_CHECKLIST.md` are 🟡 (75 yesterday); 7 are ✅ (5 yesterday).

**Merged on 18 Dec** (squash merges on `main`; the latest run of every check was green at merge (#260's PR-body check failed once, then passed after the body was fixed); #260–#264 each had an independent review in the working session before merge, with its findings fixed, but the reviews are not recorded on GitHub and some PR bodies still say "no review yet"):

| PR | What |
|---|---|
| #260 | Sync rulebook 1.128.0 (web 1.126.0–1.128.0: 67 exports added, none removed) |
| #261 | Wholesaler editor on (P68a, P256): only managers and admins, online only |
| #262 | Create project, Create small works and Edit job on (P222–P224): online only, no map pin yet |
| #263 | Edit user and Add user by email on (P226–P231); trade picker in Add user |
| #264 | Save a catalogue CSV upload, Update and Replace (replaces #70); every batch confirmed before the next, no delete before the writes are confirmed |
| #258, #259 | The flaky `FileViewerContentTest` crash: every screen test moved to the v2 compose test rule (from the separate flake chat; [Likely] the cause, not yet proven over many runs) |

**Waiting to merge.** Draft #216, Quick add on an empty grid tile (S6): reviewed, fixes in (double-tap Save guard;
the person is the one the rulebook picked), screen tests running.

**Still waiting on web.**

| Waiting on web | What it unlocks | Where |
|---|---|---|
| P1 `minimumAndroidBuild` | the forced-update screen; **needed before any tester build** | gate built; live since rulebook 1.129.0 (PR #268) |
| P264, P265 | Opening another company (A8, P46) | held draft PR #248 |
| P272 (then P274, P275, P280, P281) | Request cancellation of your own leave (A61) and the leave notices | `LeaveRow.canRequestCancellation` |
| P282–P287, P290, P295, P296 | small gaps left by today's PRs (see known issues #148–#151, #165, #201) | `docs/reports/WEB_PROMPT_P282_P285.md` and the known-issue rows |

**Owner answer, 18 Dec 2026.** P284: copy the iPhone. An admin who adds an operative from Operatives "+" starts as
that operative's line manager. The rule changes in web first (`addUserDefaultLineManagers`); until that rulebook is
synced, Android keeps the 1.128.0 rule (only a manager starts as line manager).

**Not yet verified.**
- Nothing from this week has been tried on a real phone or on the owner's test organisation, only on CI emulators.
- Adding someone by email now sends a real set-up email (server-built, as on the iPhone). Try it first on the test organisation.
- Android 10 and a budget phone are unchecked (known issues #3, #5).

**Next.**
1. When web ships a rulebook, sync it and switch on what it unlocks (P1 first).
2. Recommendation (Q122, not yet answered by the owner): no tester upload until P1 is synced.
3. The owner checks the app on a real phone.

## Status on 17 Dec 2026, 16:45 UK (parity push to Sat 19 Dec 03:00)

Plain answer: **Android will not be at parity with the iPhone by Sat 19 Dec 03:00.** [Likely: a forecast] Much of what
is left is blocked on the web rulebook. The rest is Android work on screens that are only partly done: 75 of the 82
screen rows in `docs/ANDROID_PARITY_CHECKLIST.md` are 🟡.

**Merged.** 57 PRs (squash merges on `main`) between Mon 14 Dec 07:00 and Thu 17 Dec 16:30. 23 of them were on
17 Dec: #224, #225, #228, #231, #233, #234, #236, #238–#247, #249–#254. CI was green at merge, and the 17 Dec merges
were reviewed first (per the session record).

**Launch checklist bar** (the owner's checklist page, not in this repo). 21 of 134 rows are done, which is 15.7%. The
134 leaves out "parked" rows: the staged release steps that come after testers. A row counts as done only when the
whole iPhone screen matches.

**Built but switched off, waiting on web.** Each switch is a small PR once the export ships and is synced:

| Waiting on web | What it unlocks | Where |
|---|---|---|
| P1 `minimumAndroidBuild` | the forced-update screen for old Android builds; the owner then sets the number in Firebase (release guide O7). **Needed before any tester build** | gate built; live since rulebook 1.129.0 (PR #268) |
| P226 | Edit user and the line managers picker (A56, A60) | `PeopleFeatures.editUser` |
| P229 | email invites in Add user (A57; ghosts already work) | `UserAdder.INVITES_ON` |
| P264 | Opening another company (A8, P46): held draft PR #248, which also waits on P265 | not merged |
| P272 | Request cancellation of your own leave (A61) | `LeaveRow.canRequestCancellation` |
| P68, P71, P255, P256 | the wholesaler editor | `WholesalerEditFlags.ENABLED` |

P1, P264 and P265 went to web separately (brief `docs/reports/WEB_BRIEFS_P1_P8_P10.md`). P272, P274, P275, P280 and P281 are in
`docs/reports/WEB_PROMPT_LEAVE_P272_P281.md`, ready to paste into a web session. Other gaps waiting on web are listed per row in
`docs/ANDROID_PARITY_CHECKLIST.md` and in `docs/reports/WEB_PROMPT_PRIORITY_17DEC.md`, for example the decision
notices to the person who asked for leave (P274).

**Owner-only steps still open.** These are the Play Console, Firebase App Check (Google's check that requests come
from the real app), the API-key restriction, the store listing and the Data Safety form: launch checklist sections 3–4
and `docs/release/`.

**Not yet verified.**
- Nothing from this week has been tried on a real phone or on the owner's test organisation, only on CI emulators.
- Android 10 and a budget phone are unchecked (known issues #3, #5).

**Known risk.** One screen test, `FileViewerContentTest`, sometimes crashes: about once in 1,070 tests, a timing
problem inside the test run, not in the app's behaviour. It hit two unrelated PRs on 17 Dec, and each time one re-run
passed. A root-cause fix is being worked on and is not merged yet.

**Next.**
1. When web ships a rulebook, sync it (`scripts/sync-rulebook-from-web.sh`, PR "Sync rulebook x.y.z") and switch on
   what it unlocks.
2. Recommendation (Q122, not yet answered by the owner): no tester upload until P1 is synced.
3. The owner checks the app on a real phone.

## History

| Phase | What | Status |
|---|---|---|
| 0–1 | Read web and iOS; audit report; feature inventory draft | Done 8 Dec 2026 (`docs/reports/PHASE1_AUDIT.md`, `docs/ANDROID_FEATURE_INVENTORY.md`) |
| 2 | Rule-engine spike: JavaScriptSandbox runs the real pack | Passed 8 Dec 2026: 482/482 parity, 67/67 contract, 421/421 time-zone probes (`docs/reports/PHASE2_ENGINE_SPIKE_REPORT.md`) |
| 3 | Architecture proposal | Approved 8 Dec 2026 (`docs/ANDROID_ARCHITECTURE.md`) |
| 4a | Project skeleton: Gradle, `app` + `core/rulebook`, `RulebookEngine`, parity tests, sync script at rulebook 1.117.1, CI, docs | Merged 8 Dec 2026 (PR #1) |
| 4b | Firebase connection, sign-in, password reset, organisation choice, gates (forced update, deactivated, deleted, lapsed, no organisation), Home shows the organisation, Settings Sign Out | Merged 8 Dec 2026 (PR #2) |
| 4c | Customer terms gate (PR #3), organisation data (PR #4), the tab bar (PR #8), Daily Overview: contract (PR #10), live data (PR #11), screen and Home today card | Merged 8 Dec 2026 except the screen (this PR) |
| 5a | Read-only Projects and Small works lists (rulebook list rules, My list read) | Merged 8 Dec 2026 (PR #13) |
| 5b | Read-only Annual leave (My leave calendar and records, Team list and waiting requests, all from the rulebook's leave rules) | Merged 8 Dec 2026 (PR #15) |
| 5c | Every remaining read-only page (see `docs/HANDOVER.md`) | Merged 8–9 Dec 2026 (PRs #16–#28); People and Pay on hold for the owner |
| 5+ | Feature slices, one PR each, owner OK before the next | Not started |

## Built and tested in 4a

- `RulebookEngine` / `SandboxRulebookEngine`: pack checked before loading, one long-lived isolate, batched calls, a 64-entry memo for pure answers, per-call timeout, rebuild-reload-retry-once after a death (in its own scope, so a cancelled screen never leaves it half-built), "no answer" instead of a guess. The engine's time limits never surface as cancellations.
- Screens: rules loading, "Couldn't load the rules — try again", "This phone needs an update" (WebView), Home placeholder, Settings with "Rules 1.117.1" from `rulebookVersionLabel`.
- Theme colours from iOS `PPTheme.swift`, light and dark.
- Tests: 15 JVM tests and 12 emulator tests, all passing on the Pixel 8 emulator (API 37, WebView 145).

## Web proposals

| # | What | Status |
|---|---|---|
| P1 | `minimumAndroidBuild` | Web draft PR (rulebook 1.118.0), not merged |
| P8 | `clientErrors` platform `android` | Web draft PR (1.119.0), not merged; needs a rules deploy after merge |
| P10 | Site audits in the offline table | Web draft PR (1.120.0), not merged |
| P2, P3, P4, P5, P7, P9 | Briefs ready in `docs/reports/WEB_BRIEFS_P2_P11.md` | Not started |
| P6 | Firebase console steps | Done by the owner 8 Dec 2026 |
| P11 | Signature file for generated wrappers | Owner yes/no; recommended later |
| P13 | iOS's second-trial block (`rejectTrialBlockedOrganizationIfNeeded`) is Swift only; needs a rulebook export before Android can have it | New in 4b |
| iOS gap | iOS checks the platform owner with the users-document email (`isPlatformOwnerEmail`); the rulebook says `isVerifiedPlatformOwner` with the Auth token email. Android uses the rulebook's | New in 4b; for an iOS session |
| P12 | Sign-in form checks (`loginMessages`: "Please enter your email address." …) as a rulebook export, so web, iOS and Android share one | New in 4b; Android copies iOS `AuthFormValidation` word for word until then |
| P14 | Daily Overview text and counts that are Swift- or web-only today: row subtitle ("Full standard day…" / "Custom HH:MM–HH:MM"), hours format, head counts and person keys, placeholder-name test, sort orders, "Unknown person". Also who may book labour from Daily Overview (iOS `canScheduleOperatives` vs web `hasAdminAccess \|\| permissions.manager` disagree) | New in 4c; brief in the 4c-2 plan. Android's Daily Overview shows only what the rulebook answers until then |
| P15 | The read-plan viewer (`JobAccessViewer`: role, toggles, ids, email). Web (`lib/access/bookingAccess.ts jobAccessViewer`, ids = own + former) and iOS (`UserStore.staffAccountRole`, ids = `personIdSet`) each build it in their own code and differ. Android uses the rulebook's `taskViewerRole`, `effectivePermissions` and `personIdSet`. Proposal: one `jobAccessViewer(userDoc, roster)` export | New in 4c-2a |
| P16 | Move web's Daily Overview builder (`lib/daily-overview/buildDailyOverview.ts`) into the rulebook as one export, plain JSON in and out. Supersedes the Daily Overview half of P14. Owner chose this on 8 Dec 2026 ("rulebook first") | Brief in `docs/reports/WEB_BRIEFS_P16_P17.md`; for a web session |
| P17 | Which tabs and pages a person gets: web `lib/permissions.ts` and iOS `UserStore.swift` decide it in app code and disagree (Operatives, Wholesalers, Sub Contractors). Android shows only the tabs everyone gets until the rulebook answers | Brief in `docs/reports/WEB_BRIEFS_P16_P17.md`; for a web session |
| iOS finding | `ManagerScheduleStore` deleted "duplicate" manager bookings when a day reloaded (`semanticKey`), a write no other app makes; Android never copied it. The owner answered on 24 Dec 2026: both stay until a person deletes one | New in 4c. **Done** on the iPhone's main since 25 Dec 2026 (its #386, `sortedOnce`) |
