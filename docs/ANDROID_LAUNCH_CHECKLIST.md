# Android launch checklist

Everything that must be true before the Android app reaches customers. Tick a box only with evidence: a merged PR, a test report, or the owner's word in chat. **Nothing here is uploaded to Google Play until the owner says so** (AGENTS.md, hard rule 5).

Who does each step: **C** = Claude in an Android session, **O** = the owner (consoles, passwords, signing, money), **W** = a web session (rulebook changes).

Started 8 Dec 2026. Kept up to date in every phase; `docs/ANDROID_RELEASE_GUIDE.md` has the how-to for the release steps.

## 1. The app does everything iOS and web do

- [ ] **C** Every row of `docs/ANDROID_FEATURE_INVENTORY.md` is built, or the owner has said in chat that it waits.
- [ ] **C** Each screen has been compared side by side with the iPhone on the owner's test organisation, and the differences are fixed or listed in `docs/ANDROID_KNOWN_ISSUES.md`.
- [ ] **W** Every proposal that a screen depends on is merged in web and synced to Android (P14 Daily Overview, P15 viewer, and any later ones in `docs/ANDROID_PROGRESS.md`). No screen shows "not available yet" for lack of a rule.
- [ ] **C** The rulebook mirror is the version web is on (a "Sync rulebook x.y.z" PR), and `rulebook-parity` passes.
- [ ] **C** Offline: what can be done offline matches iOS (owner decision "option A"), and anything else shows the rulebook's online-only message.
- [ ] **C** Push notifications arrive and open the right screen.
- [ ] **C** Account deletion works in the app ("Delete my account"), as Play requires.

## 2. Tested

- [ ] **C** All checks green on `main`: build-and-test, rulebook-parity, mirror-intact, gitleaks, pr-body.
- [ ] **C** Data check (rulebook §27): Android lists the same records as iOS and web for the test organisation.
- [ ] **O** At least two real phones, one older or cheaper (Android 10 to 12) and one recent, signed in as an admin, a manager and an operative.
- [ ] **C** Each role's walkthrough is written down in `docs/ANDROID_TESTING_PLAN.md` with its result.
- [ ] **C** Dark mode, large text and a small screen checked on the main screens.
- [ ] **C** A phone set to another time zone shows the organisation's days, not the phone's.
- [ ] **C** A phone without an up-to-date Android System WebView shows the "needs updating" screen with the Play Store button.

## 3. Firebase and the server (owner does these from steps Claude gives)

- [ ] **W** `minimumAndroidBuild` (P1) merged in web and synced, so an old Android build can be forced to update.
- [ ] **O** The release key's SHA-256 fingerprint from Play App Signing is added to the Android app in the Firebase console.
- [ ] **O** The Android API key in Google Cloud is restricted to package `us.projectplanner.android` and the debug and release SHA-1 fingerprints (owner decision, 8 Dec).
- [ ] **O** App Check: Play Integrity is registered for the Android app. It stays on "monitoring" (owner decision) until the owner chooses to enforce it.
- [ ] **O** The debug App Check token is removed from the Firebase console after testing.
- [ ] **C** Firestore rules, indexes and Cloud Functions: no Android-only change is needed, or the owner has deployed the ones listed.

## 4. Google Play Console (owner)

- [ ] **O** A Play developer account in the company's name (an organisation account; a new personal account must first run a closed test with at least 12 testers for 14 days).
- [ ] **O** The app is created with package id `us.projectplanner.android`.
- [ ] **O** Play App Signing is on; the upload key is made and kept safe, never in chat, git or docs.
- [ ] **O** Store listing: name, short and full description, icon (512 px), feature graphic (1024×500), at least 2 phone screenshots.
- [ ] **O** Privacy policy link: https://projectplanner.us/privacy.
- [ ] **O** Account deletion link: the web page that deletes an account (`/api/account/delete` behind it).
- [ ] **O** Data Safety form, answered from the list Claude prepares (what is collected, why, and that it is encrypted in transit).
- [ ] **O** Content rating questionnaire, target audience (adults; not for children), ads (none).
- [ ] **O** App access: a test login for Google's reviewers (an account in the test organisation, given to Google in the Console only).

## 5. The build

- [ ] **C** `versionCode` goes up by one for every build sent out; `versionName` matches what the owner sees in Settings.
- [ ] **C** `targetSdk` meets Google Play's yearly requirement at the time of upload.
- [ ] **C** The release build is shrunk (R8) and has been run on a phone, so nothing the rules engine needs was removed.
- [ ] **C** No debug logs, test accounts or debug App Check provider in the release build.

## 6. Rollout (owner approves each step)

- [ ] **O** Internal testing track: the owner and a few staff for at least a week.
- [ ] **O** Closed testing with a few customer staff, if the owner wants it.
- [ ] **O** Production, staged (for example 10%, then 50%, then 100%), watching client error reports (rulebook §32) between steps.
- [ ] **C** After launch: every web rulebook release gets a "Sync rulebook" PR in Android the same week, and `minimumAndroidBuild` is raised when a rule change needs it.
