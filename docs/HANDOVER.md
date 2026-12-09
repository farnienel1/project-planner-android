# Handover

Read this first in every new chat. Update it before a chat gets long.

**Last updated:** 9 Dec 2026, afternoon (wave 1 writes merged; wave 2 starting).

## Where things stand

- **Phase 4a (project skeleton)** merged (PR #1). Rulebook mirror: **1.122.2** (synced 8 Dec; was 1.118.1). Web is ahead of the old proposals: P17 `navigationPages`, P18 day label and bank holidays, P19 job cards and `canScheduleOperatives` are now in the rulebook.
- **Phase 4b (Firebase, sign-in, organisation, gates)** merged (PR #2). **4c-1 (customer terms gate)** merged (PR #3). **4c-2a (organisation data, no screen)** merged (PR #4). Tab bar and per-session view models merged (PR #8).
- **4c-2b Daily Overview:** contract test (PR #10), live data (PR #11), and the screen with Home's today card (branch `do-screen`). Home now has the navy greeting header; people with the `dailyOverview` permission (not in operative mode) see today at a glance and tap it for the full Daily Overview with a day picker. Read only: no Book labour yet.
- **Waiting on web:** P17 (which tabs a person gets) is with the iOS chat. P18 (dayLabel without `Intl`, bank holiday region filter, `dateMs`, roster folding, `dailyOverviewMayPublish`, `formatOverviewHours`) is with the owner. Known issues #8, #9, #10 wait for P18.
- **4c-2b Daily Overview** merged (PRs #10, #11, #12).
- **Phase 5a (read-only Projects and Small works lists)**: branch `works-lists`. The tabs show the iPhone's navy header, Active / Upcoming / Completed tiles, the My / All / status chips and job cards, all from the rulebook's list rules. One shared `SessionDataViewModel` now holds the session's `OrganizationData` (Home and both lists share its listeners). Not yet: opening a job, the ⚙ My list picker (a write), search, progress and days-left (known issues #11, #12; proposal P19).
- **Parity checklist (8 Dec):** `docs/ANDROID_PARITY_CHECKLIST.md` lists every iPhone screen and behaviour (about 1,840 items, from a line-by-line read of iOS), Android's status for each, the build order in eight waves, and the Swift-only logic that becomes web proposals P20–P25. It is the to-do list from now on; the launch checklist page shows its screen index.
- **Read-only Annual leave** (branch `leave-read`): the More menu's Annual leave now shows My leave (month calendar, your records with days and status, the leave year) and, for managers and admins, Team (requests waiting for you, your team). All answers from the rulebook's leave rules. No balance (known issue #15, P18), no booking or decisions (wave 3/4), no Swift-only filters (known issue #14, P20).
- **Overnight 8–9 Dec: every read-only page built** (PRs #16–#28): shared page navigation and More menu (#16); Annual leave Team hero and who-is-off (#17); rulebook 1.122.2 (#18); job page, Tasks, Deadlines (#19); Settings, My Profile, notifications, Help, Organisation settings (#20); My Schedule, job scheduling, Warnings, Weekly report (#21); Materials, catalogue, wholesalers, qualifications (#22); Variations, Site audits, H&S, Site map list (#23); More menu from `navigationPages`, job cards and search (#24); a Team person's leave calendar and leave report (#25); bank holidays and the leave balance (#26); Home cards, Home profile, Data health (#27); Insurance & accreditations and job View (#28). Each was independently reviewed, tested on the emulator and green in CI.
- **People and Pay, read only (9 Dec morning):** People (#30): Managers and Operatives, Manage users, a person's page (pay only behind `canViewPersonPay`), Sub contractors. Clients and Job types are built but closed until web proposal P36 says who may open them (known issue #37, morning prompt item 63). Pay (#31): Timesheets, User timesheets, a timesheet, Overtime, PAYE price work and expenses (known issue #38). Both independently reviewed, review findings fixed, emulator tests and CI green. **Every read-only page on the parity checklist is now built**, except the ones waiting on web proposals (see known issues).
- **Web proposals for the morning:** one combined prompt, `docs/reports/MORNING_PROMPT_P20_P35.md` (PART A web, PART B iOS). Items 57, 58 and 62 are questions for the owner.
- **Next: wave 1 for writes** (the write layer through the rulebook's write builders plus `writeMetadataFields(uid, 'android')`, the offline outbox, notifications). **The first write needs the owner's go-ahead**: ask before starting. Meanwhile, sync the rulebook when web ships the morning prompt's items (`scripts/sync-rulebook-from-web.sh --github`, its own "Sync rulebook x.y.z" PR), then switch each waiting screen to the new exports (each known issue names its proposal).
- **Wave 1 writes plan (9 Dec):** `docs/reports/WAVE1_WRITES_PLAN.md` — six slices (write layer, offline awareness, outbox, sync list / Not synced / sign-out, mark as read, push), proposals P37–P40 and owner questions Q1–Q4. Nothing is built until the owner answers Q1.
- **Wave 1 writes merged (9 Dec afternoon, PRs #34–#39):** write layer (`FirestoreWriter`), offline awareness and banner, the outbox and replay, the sync list and sign-out warning, mark as read with the Home bell, push tap routing with the channel and Android 13+ prompt. Owner ran both emulator suites and the on-screen checks: all passed. **Not built:** the push token write and its sign-out removal (P41), offline mark as read (Q2 / P39). Open proposals P37–P42 are in `docs/reports/WAVE1_WRITES_PLAN.md`; owner questions Q2–Q4 unanswered.
- **Owner's way of testing (9 Dec):** install from Terminal (`./gradlew :app:installDebug`), not Android Studio's ▶ (it reused an old build after a branch switch). `JAVA_HOME` is now in his `~/.zshrc`. If the emulator says "connect to the internet", stop it in Device Manager and Cold Boot. One emulator session per wave, not per PR.
- **Next: wave 2** (finish what's started, read only), in bigger PRs of related pages: A8 Switch organisation, A11/A12 Home, A2–A5 sign-in and gates, A17/A20/A23 Settings pages, A37/A39 works and job, A61/A62 leave (most leave gaps wait on P20).
- **Wave 3 slice 2 (booking write layer, no screen; branch `wave3-slice2-booking-layer`):** the writer's `create` and `transaction`, booking and leave queue items (`bookingSave`, `bookingDelete`, `bookingReplace`, `leaveCreate`) with §2's join rules, replay through the rulebook's offline decisions, the Not synced page, banner row, local notification, and Undo delete / Undo replace. **No new booking or leave request is written until web P51** (`CreateGuard`, known issue #49). Known issues #49–#54, proposal P60.
- **Wave 3 slice 3A (booking edit rules, no screen; branch `wave3-slice3a-booking-edit-rules`):** Kotlin wrappers for the booking edit and delete exports in `core/rulebook/.../BookingEditRules.kt`, each naming its iOS twin, with emulator tests (`BookingEditRulesTest`). A times-only edit's builders answer only `timeSlot`, `workStartTime`, `workEndTime`, `isBreakRemoved` (no `date` / `createdAt`), so it does not trip `CreateGuard.editWaitsOnP51`. Screens (A26 edit sheets, A29 cell edit, A32, A33) are slice 3B.
- **Wave 3 slice 3B (booking edit data layer, no screen; branch `wave3-slice3b-booking-edit-data`):** `BookingEditor` in `core/data` (wired in `DataModule`): `mayEdit`, `removeAction`, `deleteWarning`, `saveEdit`, `delete`, results `BookingEditResult`. Permission first (`canWriteBooking` / `canDeleteBooking`), builders with only the changed fields, metadata online, the queue offline (as `offlineAvailability` says), tombstone deletes that wait (bounded) for a replay of the same booking and fingerprint the copy it leaves. Manager schedule bookings take times and break only (P52); subcontractor deletes are online only (`bookingDeleteOfflineAction`). No overtime reopen notice until web exports a builder for it (proposal P72). Known issue #55. Screens are slice 3C.
- The forced-update gate only starts working for Android once web P1 (`minimumAndroidBuild`) is merged and synced.

## How the work is done (lessons from the 8–9 Dec chat)

- **Never branch or edit in the owner's checkout** (`~/Developer/project-planner-android`, on main, with local changes to `gradle.properties` and `gradle/gradle-daemon-jvm.properties` to keep). Work in git worktrees in the session scratchpad, always created with **absolute paths**.
- One branch and PR per feature. Independent review by a separate agent (give it the code and the rules, not your conclusion), fix its findings, then emulator tests, then CI. Claude merges green, reviewed Android PRs itself.
- PR body must pass `PR_BODY="$(cat body.md)" node scripts/check-pr-body.mjs --files "<comma list>"` (sections: Summary, Independent review, 4-factor, Owner decisions, Call sites, Deploy needed, Not done / follow-ups, What I did NOT check).
- Gradle env: `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`, `ANDROID_HOME="$HOME/Library/Android/sdk"`, `ANDROID_SERIAL=emulator-5560`. Start the test emulator headless: `emulator -avd PP_Test -port 5560 -no-window -no-audio -no-snapshot-save`. Run one module per Gradle call; in zsh write `":${m}:connectedDebugAndroidTest"` (braces: `$m:c` is a zsh modifier). Two Gradle runs on one emulator at once cause "Process crashed" or timeouts: rerun the class alone (`-Pandroid.testInstrumentationRunnerArguments.class=...`).
- Merging main into a feature branch: `MenuCatalog.kt` and `PageRegistry.kt` conflicts are unions (keep both sides). Rulebook wrappers added on both sides give "Conflicting overloads": keep main's and move call sites to its signature (`Answered<T>?` means null = no answer, `.value` null = the rule said none). Renumber known issues and proposals that collide.
- "A cache miss is not off": read switches with `PlatformConfigRepository.configSnapshots`; a cache-only empty answer waits 5 s (`ComplianceData.OFFLINE_WAIT_MS`), then shows what is saved with the offline banner — never an endless spinner, never a guess.
- Compose tests: a tag inside a clickable row needs `useUnmergedTree = true`.
- If a subagent's `git commit` is refused by a permission check, do not commit it for it; tell the owner.

## Things to know

- The engine must reconnect the whole sandbox after an out-of-memory death, not just recreate the isolate (Phase 2 finding, covered by `EngineRecoveryTest`).
- The engine runs its work on its own dispatcher, so its timeouts are real time whoever calls it.
- Only one JavaScriptSandbox connection per process: tests share one engine (`TestEngine`).
- `scripts/sync-rulebook-from-web.sh --github` is the safe way to sync; without `--github` it reads `../project-planner-web` and warns if that checkout isn't on `main`.
- Never write into `../project-planner-web` or `../project-planner-ios`.
- Each gate needs a rulebook answer; with none, the screen is "Couldn't load the rules — try again", never a guess. `SessionRepositoryTest` (emulator) runs every gate against the real rulebook with made-up documents.
- The App Check debug token is printed in Logcat on the first debug launch. It is a secret: the owner copies it into the Firebase console himself; it never goes in chat, code or docs.

## Files

- Parity checklist (the to-do list): `docs/ANDROID_PARITY_CHECKLIST.md`
- Decisions: `docs/ANDROID_DECISIONS.md`
- Architecture: `docs/ANDROID_ARCHITECTURE.md` (§16 lists what changed while building)
- Progress: `docs/ANDROID_PROGRESS.md`
- Known issues: `docs/ANDROID_KNOWN_ISSUES.md`
- Phase reports and web briefs: `docs/reports/` (the latest combined prompt: `MORNING_PROMPT_P20_P35.md`)
