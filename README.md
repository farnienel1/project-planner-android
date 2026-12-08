# Project Planner for Android

The native Android app for Project Planner, in Kotlin and Jetpack Compose.

Business rules are not written here. The app runs the same packed rulebook as the web and iOS apps
(`docs/RULEBOOK.md`, mirrored from `project-planner-web`) through `RulebookEngine`. See `AGENTS.md`.

## Open it in Android Studio

1. In Terminal: `cd ~/Developer/project-planner-android`, then `git pull`.
2. Android Studio → **File → Open** → choose the `project-planner-android` folder → **Open**.
   The first Gradle sync downloads a lot and can take several minutes.
3. Choose an emulator in the device menu and press **Run ▶**.

## Useful commands

| What | Command |
|---|---|
| Build | `./gradlew assembleDebug` |
| Fast tests | `./gradlew testDebugUnitTest` |
| Rulebook tests (emulator running) | `./gradlew :core:rulebook:connectedDebugAndroidTest` |
| Take a new rulebook from web | `scripts/sync-rulebook-from-web.sh --github` |

## Where things are

- `app/`: screens, navigation, theme.
- `core/rulebook/`: the rule engine gateway and its parity tests.
- `docs/`: architecture, decisions, progress, handover and the phase reports.
