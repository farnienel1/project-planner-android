# Android progress

## Status on 17 Dec 2026, 16:45 UK (parity push to Sat 19 Dec 03:00)

Plain answer: **Android is not at parity with the iPhone, and will not be by Sat 19 Dec 03:00.** Most of what is left is
blocked on the web rulebook, not on Android work. [Certain]

**Merged.** 57 PRs (squash merges on `main`) between Mon 14 Dec 07:00 and Thu 17 Dec 16:30. 23 of them on 17 Dec: #224, #225, #228, #231, #233,
#234, #236, #238–#247, #249–#254. All merged with CI green; those merged in the 17 Dec
session each had an independent review first. [Certain]

**Launch checklist bar.** 21 of 134 rows done (15.7%, parked rows excluded). A row counts as done only when the whole
iPhone screen matches. [Certain]

**Built but switched off, each waiting for one web rulebook export.** Each switch is a small PR once the export ships
and is synced:

| Waiting on web | What it switches on | Where |
|---|---|---|
| P1 `minimumAndroidBuild` | forced update for old Android builds; **needed before any tester build** | gate, release guide O7 |
| P226 | Edit user and the line managers picker (A56, A60) | `PeopleFeatures.editUser` |
| P229 | email invites in Add user (A57; ghosts already on) | `UserAdder.INVITES_ON` |
| P264 | held draft PR #248 | not merged |
| P272 | Request cancellation of your own leave (A61) | `LeaveRow.canRequestCancellation` |
| (job edit, wholesaler editor) | edit job, wholesaler editor | `JobEditFlags.ENABLED`, `WholesalerEditFlags.ENABLED` |

Other gaps waiting on web are listed per row in `docs/ANDROID_PARITY_CHECKLIST.md` and in
`docs/reports/WEB_PROMPT_PRIORITY_17DEC.md`. One example: decision notices to the requester (P274).

**Owner-only steps still open.** These are Play Console, Firebase App Check, API-key restriction, the store listing
and the Data Safety form: launch checklist sections 3–4 and `docs/release/`.

**Not yet verified.**
- Nothing from this week has been tried on a real phone or on the owner's test organisation. CI emulators only. [Certain]
- Android 10 and a budget phone are unchecked (known issues #3, #5).

**Known risk.** `FileViewerContentTest` fails about once in 1,070 tests with a Compose "multithreaded access" crash.
It hit two unrelated PRs on 17 Dec, and a fix is in progress on its own branch. Until it lands, one re-run is
sometimes needed.

**Next.**
1. When web ships a rulebook, sync it (`scripts/sync-rulebook-from-web.sh`, PR "Sync rulebook x.y.z") and switch on what it unblocks.
2. No tester upload until P1 is synced (Q122).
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
| iOS finding | `ManagerScheduleStore` deletes "duplicate" manager bookings when a day reloads (`semanticKey`), a write no other app makes. Owner to decide; Android does not copy it | New in 4c; for an iOS session |
