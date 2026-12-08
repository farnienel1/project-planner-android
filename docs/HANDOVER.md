# Handover

Read this first in every new chat. Update it before a chat gets long.

**Last updated:** 8 Dec 2026.

## Where things stand

- **Phase 4a (project skeleton)** merged (PR #1). Rulebook mirror: **1.122.2** (synced 8 Dec; was 1.118.1). Web is ahead of the old proposals: P17 `navigationPages`, P18 day label and bank holidays, P19 job cards and `canScheduleOperatives` are now in the rulebook.
- **Phase 4b (Firebase, sign-in, organisation, gates)** merged (PR #2). **4c-1 (customer terms gate)** merged (PR #3). **4c-2a (organisation data, no screen)** merged (PR #4). Tab bar and per-session view models merged (PR #8).
- **4c-2b Daily Overview:** contract test (PR #10), live data (PR #11), and the screen with Home's today card (branch `do-screen`). Home now has the navy greeting header; people with the `dailyOverview` permission (not in operative mode) see today at a glance and tap it for the full Daily Overview with a day picker. Read only: no Book labour yet.
- **Waiting on web:** P17 (which tabs a person gets) is with the iOS chat. P18 (dayLabel without `Intl`, bank holiday region filter, `dateMs`, roster folding, `dailyOverviewMayPublish`, `formatOverviewHours`) is with the owner. Known issues #8, #9, #10 wait for P18.
- **4c-2b Daily Overview** merged (PRs #10, #11, #12).
- **Phase 5a (read-only Projects and Small works lists)**: branch `works-lists`. The tabs show the iPhone's navy header, Active / Upcoming / Completed tiles, the My / All / status chips and job cards, all from the rulebook's list rules. One shared `SessionDataViewModel` now holds the session's `OrganizationData` (Home and both lists share its listeners). Not yet: opening a job, the ⚙ My list picker (a write), search, progress and days-left (known issues #11, #12; proposal P19).
- **Parity checklist (8 Dec):** `docs/ANDROID_PARITY_CHECKLIST.md` lists every iPhone screen and behaviour (about 1,840 items, from a line-by-line read of iOS), Android's status for each, the build order in eight waves, and the Swift-only logic that becomes web proposals P20–P25. It is the to-do list from now on; the launch checklist page shows its screen index.
- **Read-only Annual leave** (branch `leave-read`): the More menu's Annual leave now shows My leave (month calendar, your records with days and status, the leave year) and, for managers and admins, Team (requests waiting for you, your team). All answers from the rulebook's leave rules. No balance (known issue #15, P18), no booking or decisions (wave 3/4), no Swift-only filters (known issue #14, P20).
- **Next:** wave 1 (design system, shell, write layer, offline, notifications).
- The forced-update gate only starts working for Android once web P1 (`minimumAndroidBuild`) is merged and synced.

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
- Phase reports and web briefs: `docs/reports/`
