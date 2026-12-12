# Android testing plan

The full plan is `docs/ANDROID_ARCHITECTURE.md` §12. This file says what exists today and how to run it.

## What exists (Phase 4)

| Test | Where | Runs on | CI job |
|---|---|---|---|
| Pack checks: script = `.sha256` = manifest, `RULEBOOK.md` = manifest, contract and data fixture shas | `MirrorIntactTest` (JVM) and `scripts/check-rulebook-mirror.sh` | Mac / Linux | `build-and-test`, `mirror-intact` |
| Pack verifier refuses an edited script, a wrong `.sha256`, a wrong manifest, a wrong stamp | `PackVerifierTest` (JVM) | Mac / Linux | `build-and-test` |
| Call building and answer reading (iOS `callJSON` shape, quoting, no-answer cases, memo) | `JsCallsTest` (JVM) | Mac / Linux | `build-and-test` |
| Engine starts, stamp = manifest, all exports present, "Rules x.y.z", missing function has no answer | `RulebookParityTest` (iOS: `RulebookParityTests`) | Emulator | `rulebook-parity` |
| Every parity fixture case (482 at 1.117.1), in batches of 50 | `CanonicalParityFixtureTest` (iOS: `CanonicalParityFixtureTests`) | Emulator | `rulebook-parity` |
| Every contract sample reads as expected; every builder sample equals its writer | `CrossPlatformContractTest` (iOS: `CrossPlatformContractTests`) | Emulator | `rulebook-parity` |
| 421 time-zone and ICU probes equal Node's answers from the same script; 13 equal hand-checked answers | `TimeZoneTest` | Emulator | `rulebook-parity` |
| An out-of-memory death and a dead sandbox are both recovered and the call still answers; a hanging call has no answer and the engine is rebuilt; a missing or inherited name (`toString`) has no answer and doesn't restart the engine | `EngineRecoveryTest` | Emulator | `rulebook-parity` |
| The mirror is byte for byte what web published (finds the web commit with the same `bundleSha256`); the time-zone probes and hand-checked answers equal `make-tz-probes.mjs` | `scripts/check-mirror-matches-web.mjs` | Node + network | `mirror-intact` |
| Every session gate with the real rulebook and made-up documents: document organisation opens in its zone and isn't remembered, deactivated first, no organisation, deleted (rulebook message), lapsed blocks admins, past-due grace stays open, remembered organisation kept while unknown, denied falls back, another person's memory is forgotten, unreadable account isn't guessed | `SessionRepositoryTest` | Emulator | `rulebook-parity` |
| Sign-in form messages (iOS `AuthFormValidation`) | `AuthFormValidationTest` (JVM) | Mac / Linux | `build-and-test` |
| An exported constant is read, never called | `JsCallsTest` | Mac / Linux | `build-and-test` |
| App code never reads the phone's time zone | `scripts/check-no-device-zone.sh` | Mac / Linux | `build-and-test` |
| Firestore writes only in `core/data/.../write/`: in every shipped source set, the common write shapes (write-only types, batch or transaction, set / update / delete / add on a reference, also through `let` / `apply` / `with`) fail unless the file is on the script's allowlist; `--self-test` proves each shape is caught and `File.delete()`, `store.set(…)` aren't. Not every shape is seen (gaps in the script's header) (iOS nearest twin: `RulebookBypassGuardTests`) | `scripts/check-write-path.sh` | Mac / Linux | `build-and-test` |
| The legal pack asset is web main's `customerLegalPack.ts` and `processors.ts`, rebuilt with the sync script's transform (`scripts/legal-pack-transform.mjs`); only the stamped commit is ignored | `scripts/check-legal-pack-matches-web.mjs` | Node + network | `legal-pack-intact` (main, daily, by hand, PRs that touch the pack or its scripts) |
| PR body has the 4-factor table and the other sections | `scripts/check-pr-body.test.mjs` | Node | `pr-body` |
| The app's screen, gate and dark-mode tests (64 classes in `app/src/androidTest`, made-up states, no Firebase or network): each page shows what it is given and calls back on each tap. The job lists each class as "N run, M skipped, K failed" in its summary and keeps the emulator's log | `:app:connectedDebugAndroidTest` | Emulator (API 36, Pixel 6 size) | `app-ui-tests` (`.github/workflows/app-ui-tests.yml`: main, by hand, and PRs that change `app/`, `core/` or the Gradle files) |

## How to run

1. Fast tests: `./gradlew testDebugUnitTest`
2. Rulebook and session tests: start an emulator in Android Studio (Device Manager → ▶), then `./gradlew :core:rulebook:connectedDebugAndroidTest :core:data:connectedDebugAndroidTest`
3. The app's screen tests: `./gradlew :app:connectedDebugAndroidTest`. CI runs them on every PR that changes app or core code (`app-ui-tests`), so there is no need to run them by hand for each PR; run them on the Mac only to check a screen on a different emulator size or API level.

## Still to come

- Firebase Emulator Suite tests (listeners, write fields, security rules per level, outbox replay, the data-parity fixture) with the data layer.
- Screenshot tests (light, dark, largest font, TalkBack). The Compose UI tests run in CI (`app-ui-tests`).
- Cross-app checks against web and iPhone for the test organisation, starting with Daily Overview.
- A real Android 10 phone and a budget phone before any tester build.
