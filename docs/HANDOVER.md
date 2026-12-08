# Handover

Read this first in every new chat. Update it before a chat gets long.

**Last updated:** 8 Dec 2026.

## Where things stand

- **Phase 4a (project skeleton)** is in a PR: Gradle project, `app` and `core/rulebook`, `RulebookEngine`, parity tests, sync script, CI, docs. Rulebook mirror: **1.117.1** (web `main`, 8 Dec).
- **Next, Phase 4b:** Firebase connection and the first runnable milestone (sign-in → organisation → gates → Home → Settings "Rules x.y.z" → Daily Overview matching web and iPhone). It needs:
  1. the owner's Firebase console steps (P6), which give `google-services.json`;
  2. web P1 (`minimumAndroidBuild`) merged, then a "Sync rulebook" PR here.
- **Stop point:** after 4b, the owner runs the app from Android Studio and approves before any Phase 5 slice.

## Things to know

- The engine must reconnect the whole sandbox after an out-of-memory death, not just recreate the isolate (Phase 2 finding, covered by `EngineRecoveryTest`).
- The engine runs its work on its own dispatcher, so its timeouts are real time whoever calls it.
- Only one JavaScriptSandbox connection per process: tests share one engine (`TestEngine`).
- `scripts/sync-rulebook-from-web.sh --github` is the safe way to sync; without `--github` it reads `../project-planner-web` and warns if that checkout isn't on `main`.
- Never write into `../project-planner-web` or `../project-planner-ios`.

## Files

- Decisions: `docs/ANDROID_DECISIONS.md`
- Architecture: `docs/ANDROID_ARCHITECTURE.md` (§16 lists what changed while building)
- Progress: `docs/ANDROID_PROGRESS.md`
- Known issues: `docs/ANDROID_KNOWN_ISSUES.md`
- Phase reports and web briefs: `docs/reports/`
