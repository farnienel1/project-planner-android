# Android release guide

**No release and no Google Play upload happens until the owner says so** (AGENTS.md, hard rule 5). This guide is filled in during Phase 10. What must be true before launch, and who does each step, is `docs/ANDROID_LAUNCH_CHECKLIST.md`.

## What is settled

- **Version code** (`versionCode` in `app/build.gradle.kts`) is the build number. Web's `minimumAndroidBuild` (P1, rulebook §18) is compared with it to force an update. It goes up by one for every build sent to testers or Play.
- **Play App Signing** holds the release key. The upload keystore and its passwords never go into git, chat or docs (`*.jks` and `*.keystore` are in `.gitignore`).
- **Release builds** are shrunk with R8 (`isMinifyEnabled = true`); keep rules live in `app/proguard-rules.pro`, each with a reason.
- **Tracks:** internal testing only, until the owner approves more.

## Still to write

- The owner's steps to create the upload key and register its SHA-256 fingerprint with Firebase.
- The Play Console Data Safety answers, privacy policy link and account-deletion link (`/api/account/delete` and the web page).
- The checklist before raising `minimumAndroidBuild`.
