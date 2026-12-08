# Handover

Read this first in every new chat. Update it before a chat gets long.

**Last updated:** 8 Dec 2026.

## Where things stand

- **Phase 4a (project skeleton)** merged (PR #1). Rulebook mirror: **1.117.1**.
- **Phase 4b (Firebase, sign-in, organisation, gates)**: PR #2, branch `firebase-signin`. Sign-in in the iOS design, password reset, the organisation choice, and the gates (forced update, deactivated, deleted, lapsed, no organisation). Settings has Sign Out.
- **Phase 4c-1 (customer terms gate)**: PR #3, branch `legal-and-home` (on top of #2). `legalPackNeedsAcceptance`, the iOS PolicyAcceptanceView, the pack taken from web by `scripts/sync-legal-pack-from-web.mjs`.
- **Phase 4c-2a (organisation data, no screen)**: branch `org-data` (on top of #3). `OrganizationData` reads people, bookings, jobs and leave live, every query from `jobQueryPlan` / `bookingQueryPlan` / `leaveQueryPlan`, every document through a rulebook reader. `OrganizationDataTest` checks an admin's and an operative's reads.
- **Next:** 4c-2b Daily Overview (read only), side by side with the iPhone; then 4c-3 the Home tabs. Then stop for the owner.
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

- Decisions: `docs/ANDROID_DECISIONS.md`
- Architecture: `docs/ANDROID_ARCHITECTURE.md` (§16 lists what changed while building)
- Progress: `docs/ANDROID_PROGRESS.md`
- Known issues: `docs/ANDROID_KNOWN_ISSUES.md`
- Phase reports and web briefs: `docs/reports/`
