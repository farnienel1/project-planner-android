# Handover

Read this first in every new chat. Update it before a chat gets long.

**Last updated:** 8 Dec 2026.

## Where things stand

- **Phase 4a (project skeleton)** merged (PR #1). Rulebook mirror: **1.117.1**.
- **Phase 4b (Firebase, sign-in, organisation, gates)** is in a PR on branch `firebase-signin`: `core/data`, sign-in and password reset, the organisation choice, and the gates (forced update, deactivated, deleted, lapsed, no organisation). Home shows the organisation name; Settings has Sign Out.
- **Before any slice that shows organisation data (so before or inside 4c):** the legal-pack gate (`legalPackNeedsAcceptance`, iOS `PolicyAcceptanceView`). 4b opens Home without it; Home shows only the organisation name.
- **Next, Phase 4c:** Daily Overview matching web and iPhone. The forced-update gate only starts working for Android once web P1 (`minimumAndroidBuild`) is merged and synced.
- **Stop point: after 4b, the owner runs the app from Android Studio and approves before any Phase 5 slice.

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
