# Android progress

| Phase | What | Status |
|---|---|---|
| 0–1 | Read web and iOS; audit report; feature inventory draft | Done 8 Dec 2026 (`docs/reports/PHASE1_AUDIT.md`, `docs/ANDROID_FEATURE_INVENTORY.md`) |
| 2 | Rule-engine spike: JavaScriptSandbox runs the real pack | Passed 8 Dec 2026: 482/482 parity, 67/67 contract, 421/421 time-zone probes (`docs/reports/PHASE2_ENGINE_SPIKE_REPORT.md`) |
| 3 | Architecture proposal | Approved 8 Dec 2026 (`docs/ANDROID_ARCHITECTURE.md`) |
| 4a | Project skeleton: Gradle, `app` + `core/rulebook`, `RulebookEngine`, parity tests, sync script at rulebook 1.117.1, CI, docs | This PR |
| 4b | Firebase connection, sign-in, organisation, gates (forced update, lapsed, unsupported), Home, Settings "Rules x.y.z", Daily Overview matching web and iPhone | Waits for the owner's Firebase console steps (P6) and web P1 (`minimumAndroidBuild`) |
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
| P6 | Firebase console steps | Owner, before 4b |
| P11 | Signature file for generated wrappers | Owner yes/no; recommended later |
