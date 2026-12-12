# Wave 8 — release preparation: plan (for the owner's go-ahead)

**Written:** 11 Dec 2026. **Rulebook:** 1.122.2 (the mirror on Android `main`, `0e22b6b`).
**Read for this plan:** iOS `project-planner-ios` main e08f711 (`ReleaseReadinessTests.swift`, `PrivacyInfo.xcprivacy`, the two `.entitlements` files, `ForcedUpdateGate.swift`, `ForcedUpdateView.swift`, `CustomerLegalPack.swift` / `LegalPackGateTests.swift`, `AppLockPolicyTests.swift`, `AccountDeletionClient.swift`, `SignOutConfirmation.swift`, `ScheduleCalendarExport.swift`) and web `project-planner-web` main d0cb6ea (`lib/canonical/platformConfig.ts`, `firestore.rules`, `app/api/account/delete/route.ts`, `lib/security/verifyAppCheckToken.ts`, `lib/legal/processors.ts`, `lib/legal/customerLegalPack.ts`, `lib/marketing/content.ts`, `functions/index.js`). Read only; nothing was written in either repo. The packed rulebook (`canonical-business.js`, `canonical-manifest.json`) was searched for every export named below.
**Status:** plan only. No code is in this PR. **Nothing in this plan releases anything, uploads to Google Play, or changes Firebase settings** (AGENTS.md hard rules 4 and 5). The Play Console, keystore, Firebase and App Check steps are the owner's, written below as steps for when he chooses to do them.
**Numbering:** new proposals are **P143–P149** (P150–P159 kept free). Owner questions are **Q113–Q126**. Known issues are named by their existing numbers only; each slice opens its own row at the **next free number** when it is built (today that is **#80**).

## In plain English (for the owner)

Wave 8 gets the Android app ready to be handed to testers through Google Play, and later to the public. It does not release anything. It has three kinds of work:

1. **Work I can do now, with no change on web** [Certain]. Four slices:
   1. **A release build that really works.** Today CI builds only the debug version (`.github/workflows/build.yml` :29). The release version is shrunk by R8 (`app/build.gradle.kts` :33–35), and nobody has ever built or run it. Slice 1 builds it in CI, adds a signing setup that reads your upload key from **outside** the repo, and adds a check of the app's permissions.
   2. **Release-readiness tests**, the Android twin of the iPhone's `ReleaseReadinessTests`: the forced-update cases, the sign-out warning, the lapsed-subscription words and the permission list that the Data safety form must match.
   3. **Two guards in CI**: no Firestore write outside the shared writer, and the customer terms on Android still match web's word for word.
   4. **The Data safety answers, written down** in `docs/ANDROID_RELEASE_GUIDE.md`, from the iPhone's privacy list plus what only Android collects, so you can copy them into Play Console. (Note, slice 4: these files live in `docs/release/`, `RELEASE_GUIDE.md` and `PLAY_DATA_SAFETY.md`.)
2. **Work that waits on web** [Certain]. Three things you already approved on 8 Dec are still not in the rulebook, and the first two block a useful tester build:
   1. **P1, forced update for Android.** The rulebook's `appUpdateRequired` only knows iPhone and web (`canonical-business.js` :23749–23762), so today you cannot force an old Android build off. Android's screen is already built and waiting.
   2. **P41, saving the phone's push token.** Until it ships, **no push reaches an Android phone** (`docs/reports/WAVE1_WRITES_PLAN.md` :78).
   3. **P8, crash and error reports from Android.** You chose no Crashlytics (`docs/ANDROID_DECISIONS.md` :10). Android's error reports need web to accept `platform: 'android'` (`firestore.rules` :2498, `canonical-business.js` :35884).
   Plus new web items found while planning (P143–P149). The most important ones: web's Google Play link names the wrong app id (P143), and Play needs a public "delete my account" web page (P144).
3. **Steps only you can do** (they need your Google account, your money or your secrets). Numbered steps are under "Owner steps": the Play Console app, the upload key, the Firebase fingerprints, App Check, the Data safety form and the internal testing track. You do them when you decide to, and not before slices 1–2 are merged.

**My recommendation** [Likely]: build slices 1–4 now (Q114). Send P143–P149 to web together with a reminder of P1, P8 and P41 (Q124). Create the Play Console app and the upload key when you are ready (Q117, Q126), but **upload a first internal test build only after P1 is synced** (Q122). Without P1, a broken test build could never be forced off testers' phones.

## Scope

- [Certain] The parity checklist says only "Wave 8, release: the launch checklist's sections 3–6" (`docs/ANDROID_PARITY_CHECKLIST.md` :122). The launch checklist page itself can't be read from here.
- [Guessing] I read "sections 3–6" as the four cross-cutting sections with those numbers in the parity checklist's own D7 list: **3 Writes** (:4460), **4 Offline** (:4496), **5 Notifications** (:4544) and **6 Integrations** (:4590). I also include the release-readiness items you asked for, which sit in D7 §1 (gate order, forced update, app lock, :4348–4377), §6 (account deletion, :4598–4604), §8 (Platform: privacy manifest, entitlements, :4638–4653) and §10 (tests: `ReleaseReadinessTests`, A82, :4672–4687). **Q113** asks you to confirm this reading.
- Most of D7 §3–§4 was built feature by feature in waves 1–7, and D7 §5–§6 items that belong to a feature stay with that feature's wave. Wave 8 does only the release-wide part: checks that hold for the whole app, the release build, the store forms, and the cross-cutting items no wave owns (push token, client errors, calendar export, badge).

Not in this plan: Google Play Billing (owner decision: none, `docs/ANDROID_DECISIONS.md` :12); web-only screens (:14); tablet layouts; the production track (hard rule 5).

## What exists today

| Item | Android today | Evidence |
|---|---|---|
| Application id, versions | `us.projectplanner.android`, `versionCode = 1`, `versionName = "0.1.0"`, minSdk 29, targetSdk 36 | [Certain] `app/build.gradle.kts` :20–27 |
| Signing config | **None.** No `signingConfigs` block; release builds come out unsigned | [Certain] grep of `app/build.gradle.kts` |
| Keystores kept out of git | `*.jks`, `*.keystore` ignored | [Certain] `.gitignore` :28–29 |
| R8 / shrinking | On for release (`isMinifyEnabled`, `isShrinkResources`); `proguard-rules.pro` holds only two comment lines | [Certain] `app/build.gradle.kts` :32–36, `app/proguard-rules.pro` :1–2 |
| Release build tested | **Never.** CI runs `assembleDebug lintDebug testDebugUnitTest` and `assembleDebugAndroidTest` only | [Certain] `.github/workflows/build.yml` :29, :33 |
| Crash reporting | None. No Crashlytics (owner decision), and no `clientErrors` writer yet (`A78` ⬜) | [Certain] `docs/ANDROID_DECISIONS.md` :10; parity A78 (:105); grep of `app/src/main`, `core/data/src/main` for `clientError` finds nothing |
| Debug logging in release | No `android.util.Log` call in main sources | [Certain] grep count 0 |
| App Check | Debug provider in debug builds, Play Integrity in release builds, installed in `Application.onCreate` before any read; monitoring only | [Certain] `app/src/debug/.../AppCheckSetup.kt` :22–24, `app/src/release/.../AppCheckSetup.kt` :8–10, `ProjectPlannerApp.kt` :27; `docs/ANDROID_ARCHITECTURE.md` :99 |
| Firebase Android app | Registered: `google-services.json` names project `project-planner-f986c` and package `us.projectplanner.android`; committed by owner decision | [Certain] `app/google-services.json`; `docs/ANDROID_DECISIONS.md` :11. [Guessing] SHA fingerprints: the file has no `oauth_client` entries, which is consistent with no fingerprint registered, but fingerprints don't always show there. P6 was "done by the owner 8 Dec" (`docs/ANDROID_PROGRESS.md`), before any upload key existed |
| FCM | `firebase-messaging` on; default channel and icon in the manifest; push taps routed (`PushTaps.kt`, `PushTapResolver.kt`); Android 13+ permission asked once signed in | [Certain] `app/build.gradle.kts` :60; `AndroidManifest.xml` :8, :21–27 |
| Push token saved | **No.** No `FirebaseMessagingService` / `onNewToken`; the write waits for P41 | [Certain] grep; `WAVE1_WRITES_PLAN.md` :78, :87. The rulebook's `pushTokenList`, `pushTokenOwnerWrites`, `pushTokenDedupePlan` (`canonical-business.js` :25189–25270) do not build the stored list (newest first, at most 8) that iOS `nextStoredPushTokens` builds |
| Deep links | None registered: the only intent filter is MAIN / LAUNCHER, the same as iOS ("No URL schemes or universal links", parity :4586). Push data routes inside the app | [Certain] `AndroidManifest.xml` :33–36 |
| Backups | Off: `allowBackup="false"`, every domain excluded from cloud backup and device transfer | [Certain] `AndroidManifest.xml` :12–14; `res/xml/data_extraction_rules.xml` |
| Permissions | Only `POST_NOTIFICATIONS` of its own; `ACCESS_NETWORK_STATE` from core/data; `INTERNET` from Firebase. No camera, location or storage permission | [Certain] `AndroidManifest.xml` :4–8. [Likely] the merged manifest adds more from libraries (biometric adds `USE_BIOMETRIC`); slice 1 lists them |
| Data safety equivalent | None written. iOS has `PrivacyInfo.xcprivacy` checked by a test | [Certain] grep; iOS `ReleaseReadinessTests.swift` :31–46 |
| Forced update | Built: `platformConfig/app` live, `appUpdateRequired({platform:'android', runningBuild: versionCode})`, a full cover with "Open the Play Store" (market link, then web link). **Answers false until P1** | [Certain] `ui/session/ForcedUpdateViewModel.kt` :32–44; `core/rulebook/.../SessionRules.kt` :186–193; `ui/gates/GateScreens.kt` :109–131; `canonical-business.js` :23749–23762 |
| Subscription lapsed | Built: `subscriptionAccess` gate, message only, no billing link (owner decision) | [Certain] `core/data/.../SessionRepository.kt` :265–266; `docs/ANDROID_DECISIONS.md` :12 |
| Sign-out queue warning | Built with iOS's words ("You have %d change(s) waiting to sync. Signing out will discard it / them."), Sync now / Sign out anyway. Site-audit drafts are not counted (wave 7 slice 4) | [Certain] `res/values/strings.xml` :137–140; `ui/offline/OfflineSyncViewModel.kt` :193–215; iOS `SignOutConfirmation.swift` :15, :52–53 |
| Account deletion (in app) | Built (A22, PR #60): Settings and gates, web's `/api/account/delete`, rulebook `accountDeletionPath` and messages. Differences: known issue #62 | [Certain] `ui/settings/DeleteMyAccountScreen.kt`, `core/data/.../AccountDeleter.kt`, `FirebaseAccountDeletionBackend.kt`, `core/rulebook/.../AccountDeletionRules.kt`; tests `AccountDeleterTest`, `AccountDeletionRunnerTest`, `AccountDeletionRulesTest`. Known issue #41 still reads "no in-app deletion": it is out of date (slice 3 corrects it) |
| Account deletion (web link for Play) | **None public.** Web's delete is inside the signed-in Settings only | [Certain] web `components/settings/SettingsScreen.tsx` → `DeleteAccountDialog.tsx`; privacy policy says "contact info@…" (`lib/legal/customerLegalPack.ts` :409) |
| Legal pack gate | Built: `legalPackNeedsAcceptance` gate and the terms page; the pack is copied from web by `scripts/sync-legal-pack-from-web.mjs` (version 1.1, same as web) | [Certain] `SessionRepository.kt` :278–283; `app/src/main/assets/legal/customer-legal-pack.json` :2 (source commit), :5 (`"version": "1.1"`); web `customerLegalPack.ts` :16. **No CI check** that the copy still matches web: [Certain] `.github/workflows/rulebook.yml` :36, :40 check the rulebook mirror only |
| App lock | Built (A6, PR #62): device-only mirror of iOS `AppLockPolicy` / `AppLockService` (owner decision 9 Dec). Differences: known issue #63 | [Certain] `ui/applock/*`, `AppLockPolicyTest.kt`; `docs/ANDROID_DECISIONS.md` (9 Dec row) |
| `ReleaseReadinessTests` twin | **None.** Pieces are covered elsewhere (`GateScreensTest`, `SessionRepositoryTest`, `OfflineSyncScreensTest`), but no forced-update case table and no privacy / permission check | [Certain] grep of test folders |
| A82 tests mirrored from iOS | Rulebook parity, contract, data parity, time zones, and one rulebook test file per feature wave | [Certain] `core/rulebook/src/androidTest/.../` (38 files). See "Tests" below for the gaps |
| Launcher icon | Placeholder (known issue #6) | [Certain] |
| Real-phone checks | Not done: Android 10 (known issue #3) and a budget phone (known issue #5), both "before the first tester build" | [Certain] |

### D7 §3–§6 at a glance (what is release-wide and still open)

| D7 section | Done in earlier waves | Still open, and who owns it |
|---|---|---|
| §3 Writes | Write layer, metadata, partial writes, `syncWriteAllowed`, bounded waits (wave 1, PR #34); each feature's builders in its wave | (Note, slice 3: the whole-app guard is built: `scripts/check-write-path.sh` runs in `build-and-test`, with a self-test, over every shipped source set, and its allowlist is empty. It catches the common write shapes, not every one; its header lists the gaps [Likely]. [Certain] it finds no write outside the write layer today: of the 9 app files that use the Firestore SDK, only `core/data/.../write/FirestoreWriteSink.kt` writes.) |
| §4 Offline | Table from `OFFLINE_ACTIONS`, outbox, replay, Not synced, sign-out warning (waves 1 and 3) | Site-audit queue and drafts (wave 7 slice 4, P10); toolbox signature queue (wave 7 slice 7) |
| §5 Notifications | Push taps, channel, permission prompt, inbox, mark as read, preferences | **Push token write (P41)**; FCM Android block (P5); badge (slice 6, pushes after P5); local reminders (A77, wave 4 slice 10, after P70) |
| §6 Integrations | Account deletion, bank holidays, WhatsApp, PDFs, `.xlsx`, uploads, file reports | **Client errors (P8)**; calendar export (P147); geocoding (wave 7 slice 9); `sendEmail` with the App Check header (material request, wave 4); share links (P110) |

## Item by item

### Release build, signing and shrinking

- [Certain] No signing config exists, and R8 has never run in CI. A crash that only shows in the shrunk build (reflection in Firebase, Hilt or kotlinx.serialization) would first appear on a tester's phone.
- [Likely] The R8 keep rules needed are few. Firebase, Hilt and kotlinx.serialization ship their own consumer rules, and the engine bridge uses no reflection (`proguard-rules.pro` :1). The first `assembleRelease` will show it.
- Signing: Gradle reads the upload key's path and passwords from **outside the repo** (the owner's own `~/.gradle/gradle.properties`, or environment variables), never from the project's `gradle.properties` (which the brief forbids committing). With nothing set, the release build is unsigned, which is what CI builds.
- **Play App Signing** holds the real app signing key; the owner keeps only the upload key (`docs/release/RELEASE_GUIDE.md`, "What is settled").
- No rulebook function is involved (build plumbing). iOS twin: the Xcode Release configuration with its entitlements (`Project Planner.Release.entitlements`: `aps-environment` production, App Attest production).

### Forced update (D7 §1, A4)

- [Certain] Built and correct, but inert until **P1**: `appUpdateRequired` returns false for any platform except `ios` and `web` (`canonical-business.js` :23749–23762). Web's P1 draft (rulebook 1.118.0, `docs/ANDROID_PROGRESS.md` :27) was never merged; the mirror is past it at 1.122.2.
- Rulebook function: `appUpdateRequired`, `PLATFORM_CONFIG_APP_PATH`. iOS wrapper: `CanonicalBusinessEngine.appUpdateRequired`, used by `ForcedUpdateGate`. Android wrapper: `RulebookEngine.appUpdateRequired` (`SessionRules.kt` :190).
- [Certain] Differences from iOS: iOS re-checks on every foreground and uid change; Android keeps one live listener while the app is visible (`SharingStarted.WhileSubscribed(5_000)`, `ForcedUpdateViewModel.kt` :44), which re-reads on return. iOS shows no store button at all, because `appStoreId` is nil (`AppBranding.swift` :15–17). Android shows "Open the Play Store" built from its own application id.
- The words ("Update required", the body, the button) are app strings on both phones (`ForcedUpdateView.swift` :19; Android `strings.xml` :38–40). Asked in P148.

### Release-readiness tests (A82, iOS `ReleaseReadinessTests`)

The iOS suite has five tests (`ReleaseReadinessTests.swift` :15–78). Android's twin, one by one:

| iOS test | Android twin | Waits on |
|---|---|---|
| `testAnOlderBuildIsBlockedAndAnythingUnknownNeverBlocks` (:15–27) | `ReleaseReadinessRulesTest` (core:rulebook, emulator): today every Android case answers false, including a config with only `minimumIosBuild`. After P1, the iOS case table with `minimumAndroidBuild` | P1 for the blocking cases |
| `testThePrivacyManifestDeclaresTheRequiredReasonAPIs` (:31–46) | No privacy manifest on Android. Its twin is a CI check that the **merged release manifest's** permissions equal an approved list kept in the release guide (the list the Data safety form is answered from), plus `allowBackup="false"` and no cleartext traffic | none |
| `testPayIsNotWorkedOutUntilTheHistoryAndOrganisationLoaded` (:50–59) | Already covered per page by the pay slices (wave 5: known issue #30's notice and the payrun tests). Not repeated | none |
| `testSignOutWarningCountsTheQueuedChanges` (:63–66) | A Compose test that the dialog shows iOS's two sentences for 1 and 3 changes (extends `OfflineSyncScreensTest`) | none (words: P38) |
| `testNoPriceRenewalOrWebLinkIsShown` (:70–78) | A rulebook test that the `SUBSCRIPTION_LAPSED_MESSAGE` constant (Android wrapper `RulebookEngine.subscriptionLapsedMessage`, `SessionRules.kt` :212–213) has no "http", "web" or "£", and a Compose test that the lapsed gate shows no link | none |

### Account deletion (D7 §6, Play requirement)

- [Certain] In-app deletion is built (A22). Google Play also asks for a **web link** where a person can ask for deletion without the app. Web has none that works signed out (see the table above). Proposal **P144**.
- [Certain] The Data safety form asks whether data is deleted on request and what is kept. Web's route anonymises roster rows (`rosterAnonymisePatch`, `lib/account/accountDelete.ts` :203) and may schedule an organisation deletion (`route.ts` :24). P144 asks web to write down what is deleted and what is kept, so the form and the page say the same thing.
- [Certain] `/api/account/delete` calls `enforceAppCheckOnAuthGate` (`route.ts` :32), which is off today (`shouldRequireAppCheckOnAuthGate` returns false, `lib/security/verifyAppCheckToken.ts` :25–26). Neither iOS (`AccountDeletionClient.swift`) nor Android sends the `X-Firebase-AppCheck` header on this route. If web turns it on, deletion breaks on both phones. Proposal **P149**.

### Legal pack gate (D7 §1, A5)

- [Certain] Built. The rule is `legalPackNeedsAcceptance`, the write is `legalPackAcceptanceWriteFields`. iOS wrappers: `CustomerLegalPack` / `LegalGate` (`CustomerLegalPack.swift`). The pack text is copied by a script, with the web commit stamped in the file.
- Gap: no CI alarm when web changes the terms. If web publishes 1.2 and Android keeps 1.1, Android shows the old terms. People are also asked to accept again on the next sign-in, because the version is compared. Slice 3 adds the alarm (the same idea as `check-mirror-matches-web.mjs`). (Note, slice 3: built as `scripts/check-legal-pack-matches-web.mjs`, CI job `legal-pack-intact`, run on push to main, daily, by hand and on PRs that change the pack or its scripts (Q128, built on the recommended answer; owner to confirm); it passed against web `5ff59d8`.)
- [Likely] iOS waits `cacheGraceSeconds = 5` for the server copy before trusting a cached "not accepted" (parity :4355; `CustomerLegalPack.swift` :316). Android reads the user document server-then-cache with an 8 s limit (`docs/ANDROID_FIREBASE_INTEGRATION.md`, the reads table). Both fail closed. Not changed here.

### App lock (D7 §1, A6)

- [Certain] Built and merged (PR #62), device-only by owner decision (9 Dec), `AppLockPolicyTest` mirrors iOS `AppLockPolicyTests`. Known issue #63 lists the differences. Nothing new in wave 8. The release check is only that the privacy cover hides content in the app switcher in the **release** build, which slice 1's on-screen check covers.

### Push token (D7 §5)

- [Certain] Blocked on **P41** (already approved and asked). Without it, testers get no pushes: an inbox row appears, but nothing arrives on the phone. Slice 5 builds `onNewToken`, the token write in a transaction and the sign-out removal (5 s bounded wait, P37) once P41 is synced.
- [Certain] **P5** (an `android` block in the push function, `functions/index.js` :187 has only `apns`) is optional for showing pushes: Android shows them on the default channel set in the manifest. It is needed for the icon number on background pushes (slice 6).

### Client errors (D7 §6, A78)

- [Certain] Blocked on **P8** and its Firestore rules deploy (owner step; `firestore.rules` :2498 accepts only `web` and `ios`). Slice 7 builds the uncaught-exception store and the send after the next launch or sign-in through `clientErrorCreateFields`, `clientErrorThrottle`, `clientErrorNextSlot`, `clientErrorDocId`, `clientErrorMessageKey` and `clientErrorRoute` (all in the manifest). iOS twin: `ClientErrorReporter.swift`.
- [Certain] Until then, Google Play's **Android vitals** shows crashes from Play installs with no SDK in the app. The owner reads them in Play Console. That is not a second error system; it is the store's own report.

### Calendar export (D7 §6)

- [Certain] Not on Android (no `CalendarContract` use). iOS builds the events in Swift (`MyScheduleView.swift` :2168–2190, :3235–3250) and packs a week's title in Swift (`ScheduleCalendarExport.swift` :288–307). The manifest has no calendar export. Proposal **P147**. Q125 asks whether the first release can go without it.

### Badge (D7 §5)

- [Certain] The rulebook exports `unreadNotificationBadgeCount` and `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND` (manifest). [Likely] Android launchers show a dot or a number only from the app's **posted notifications** (`NotificationCompat.setNumber` is honoured by some launchers only), so the iOS badge can't be copied exactly. Slice 6 sets the number on the notifications the app posts itself from `unreadNotificationBadgeCount` and clears the app's notifications on sign-out. Background pushes are posted by the FCM SDK, so their number needs P5 (`android.notification.notification_count`; `functions/index.js` :187 sends only `apns`). The difference from iOS goes in that slice's known-issue row.

### Data safety (D7 §8, iOS privacy manifest)

The iOS privacy manifest declares, all linked to the person, none for tracking, for app functionality only: Name, Email address, Phone number, Photos or videos, User ID, Other user content. Required-reason APIs: UserDefaults (CA92.1), file timestamps (C617.1). [Certain] `PrivacyInfo.xcprivacy`; `ReleaseReadinessTests.swift` :34–45.

Draft Play Data safety answers (slice 4 writes them into `docs/ANDROID_RELEASE_GUIDE.md`; you answer the form): (Note, slice 4: these files live in `docs/release/`, `RELEASE_GUIDE.md` and `PLAY_DATA_SAFETY.md`.)

| Play data type | Collected | Why | Evidence |
|---|---|---|---|
| Personal info › Name | Yes, required | Account, rosters | iOS manifest; profile screens [Certain] |
| Personal info › Email address | Yes, required | Sign-in | Firebase Auth [Certain] |
| Personal info › Phone number | Yes, optional | Profile, WhatsApp message | `userProfileWriteFields` (wave 3 slice 1) [Certain] |
| Personal info › User IDs | Yes, required | Account | iOS manifest [Certain] |
| Financial info › Other financial info | **Yes, optional** (pay rates, VAT and UTR numbers, PAYE claims) | Pay and timesheets | `MyProfileScreen.kt` :149–207 (UTR / VAT), wave 5 pay pages [Likely: Play's category]. **Not declared in the iOS manifest** (P146) |
| Photos and videos › Photos | Yes, optional | Site audits, evidence, profile photo; location removed before upload | wave 5 / 7 uploads, `stripPhotoLocation` [Certain] |
| Files and docs | Yes, optional | Certificates, RAMS, PDFs | uploads (waves 5–7) [Likely: iOS counts them as "Other user content"] |
| App activity › Other user-generated content | Yes | Bookings, timesheets, notes, audits | iOS "Other user content" [Certain] |
| Device or other IDs | **Yes, probably from the first build** [Guessing]: the Firebase SDKs create a Firebase installation id and an FCM token on first launch, before P41 stores the token | Push delivery, App Check | [Likely] Play counts these ids; [Guessing] that it applies before P41 |
| App info and performance › Crash logs / Diagnostics | Yes, once P8 ships (`clientErrors`: kind, code, route, build, a hash of the message, never the text) | Fixing errors | parity :4613–4616 [Certain]. **Not declared in the iOS manifest either**, although iOS sends the same reports (P146) |
| Location | **No** | Photo location is stripped before upload, and the photo is refused if it can't be; a job's map pin is a business address, not the person's location | [Certain] no location permission (`AndroidManifest.xml` :4–8) |

Also: shared with third parties: **No** (processors only, [Likely] per Play's definition); encrypted in transit: **Yes** (Firebase over HTTPS) [Certain]; people can ask for deletion: **Yes** (in app, and the P144 page) [Certain for in app]; no ads, no tracking [Certain: no ad or analytics SDK in `gradle/libs.versions.toml`].

## Gaps → proposals P143–P149 (for web and iOS sessions; Android never patches them)

- **P143 — The Google Play link names the wrong app.** Web `lib/marketing/content.ts` :5 has `PLAY_STORE_URL = 'https://play.google.com/store/apps/details?id=us.projectplanner'`; Android's id is `us.projectplanner.android` (`app/build.gradle.kts` :21; owner decision 8 Dec). The website's Google Play badge (`components/marketing/StoreBadge.tsx` :9; `Platforms.tsx` :34–36) and the marketing shell (`components/marketing/MarketingShell.tsx` :6 imports `PLAY_STORE_URL`) would open a page that doesn't exist. Proposal: (a) fix the id; (b) optionally a rulebook constant for each platform's store id and link (Android `us.projectplanner.android`, iOS's App Store id once it exists, `AppBranding.swift` :15–17), used by web's badges and by the forced-update screens. [Certain]
- **P144 — A public account-deletion page for Google Play, and a statement of what deletion keeps.** Play's Data safety form needs a web link where a person can request deletion without installing the app. Web's deletion is inside signed-in Settings only (`components/settings/SettingsScreen.tsx`, `DeleteAccountDialog.tsx`); the privacy policy says to email (`customerLegalPack.ts` :409). Proposal: (a) a signed-out page, for example `/account/delete`, that explains the in-app path (iPhone and Android), offers sign-in to the existing Settings row, and gives the email route; (b) a short statement, in the legal pack or the rulebook, of what is deleted and what is kept and for how long (roster rows are anonymised, `accountDelete.ts` :203; organisation records a company needs; `DELETION_RESTORE_DAYS` where an organisation is deleted). Both phones link to (a) from their store listings; Android's form answers from (b). [Certain about the gap; the page's shape is web's choice]
- **P145 — The processors list and privacy policy don't name Android.** `lib/legal/processors.ts`: Firebase surfaces "Web and iOS" (:24), FCM "iOS only" (:38), App Check "Web" (:45, although iOS uses App Attest and Android uses Play Integrity), Google Maps / Geocoding "Web" (:52). Android's terms page shows this list (`scripts/sync-legal-pack-from-web.mjs` :6, the processors URL). Proposal: add Android to each row it uses, add Play Integrity under App Check, and, if wave 7 Q94 / Q95 are yes, OpenStreetMap tiles and postcodes.io (which iOS already uses). Wording only, but it is legal text: owner approval in the web session. [Certain]
- **P146 — One data-collection list for both store forms.** The iOS privacy manifest leaves out two things the apps do: **diagnostics** (`ClientErrorReporter` sends `clientErrors`) and **financial info** (pay rates, VAT / UTR numbers). Proposal: web keeps one list of what the apps collect (a doc or a `lib/legal` constant), and the iOS manifest and Android's Data safety answers are both checked against it. iOS part: add the two types to `PrivacyInfo.xcprivacy` and its test. [Certain for what the manifest lists; Likely that Apple and Google count these types this way]
- **P147 — Calendar export events in the rulebook.** iOS builds each event's title, start and end, and the packed week title, in Swift (`MyScheduleView.swift` :2168–2190, :3235–3250; `ScheduleCalendarExport.swift` :288–307). Proposal: `scheduleCalendarEvents(input)` → `[{ title, startIso, endIso, details }]` (moments as ISO-8601 UTC, days in the organisation's zone) and `scheduleCalendarPackedEvent(events)`. Android then writes them with `CalendarContract` or an `.ics` share. [Certain]
- **P148 — Forced-update and unsupported-phone words.** "Update required", "This version of Project Planner is no longer supported…" and the store button are Swift text (`ForcedUpdateView.swift` :19) and Android strings (`strings.xml` :38–40). Proposal: rulebook constants next to `appUpdateRequired`, so a forced update reads the same on every app. Low priority. [Certain]
- **P149 — App Check on web routes the phones call.** `/api/account/delete` already calls `enforceAppCheckOnAuthGate` (`route.ts` :32), switched off in code (`verifyAppCheckToken.ts` :25–26). iOS sends App Check only to `sendEmail` (`AppEmailClient.swift` :127), not to the deletion route, and Android sends it nowhere yet. Proposal: before web turns enforcement on for any route the phones call, it lists those routes and the header (`X-Firebase-AppCheck`), so both phones add it first. [Certain]

**Already asked and still needed for release (not repeated):** **P1** (forced update), **P8** (client errors, plus a rules deploy), **P41** (push token write), **P37** (the 5 s token removal wait and other timings), **P38** (sign-out words), **P5** (FCM Android block: optional for delivery, needed for slice 6's number on pushes), **P2** / **P9** (Android hand-off and PR checkers on web and iOS), **P3** (Android write samples in the contract). [Certain: P1's `minimumAndroidBuild` is not in `canonical-business.js`; P8: `CLIENT_ERROR_PLATFORMS = ["web", "ios"]` at :35884; P41: no stored-list builder among the push exports.]

## Proposals found while building (P150–P159)

- **P150 — Offline retry backoff in the rulebook.** (Found by `fix-offline-gaps`, parity A81, known issue #53.) iOS retries the offline queue on a timer while retryable changes wait: 60, 120, 300, then every 600 s; something newly queued restarts it at 60 s; timer passes do not count as tries; only online and only when no pass is running (`Core/SmartCacheService.swift` :26–46 `OutboxRetryPolicy`, at iOS `6362bd1`). Those numbers and rules are Swift only: Android's mirror (1.122.2) `canonical-manifest.json` and web `lib/canonical` at `5ff59d8` have no retry or backoff export [Certain: search of the manifest's 2,533 exports and of `lib/canonical/*.ts`; the only "backoff" is a client-error message text]. Android therefore has no timer: it replays on reconnect, launch, sign-in, a new or retried change, the app coming back to the foreground, Retry now and Sync now. Proposal: `OFFLINE_RETRY_DELAYS_SECONDS = [60, 120, 300, 600]` and `offlineRetryPlan({ pass, previousRetryable, retryable, online, syncing })` → `{ delaySeconds, restart, retryNow, keepRetrying }`, so iOS's `OutboxRetryPolicy` and Android's timer read the same rule; iOS's part is to call it instead of its Swift constants. Web has no offline queue, so web only owns the rule. [Certain about the gap; the shape is web's choice]
- **P152 — The schedules' overlay of queued booking changes in the rulebook.** (Found by `fix-offline-gaps` review, parity A81, known issue #53.) iOS shows this phone's queued booking saves and hides its queued deletes on the schedules until replay, in Swift: `OfflineOutboxStore.pendingLabourBookings` (`Core/OfflineOutboxStore.swift` :258–287: newest queued whole copy per id; a queued Replace's new labour booking shown, its replaced labour bookings hidden), `pendingDeletedBookingIds` (:290–307: deletes and Replace-removed ids for `bookings` or `managerSiteBookings`), `BookingStore.overlayingPendingOutbox` (`Core/BookingStore.swift` :1472–1482: queued copies replace or add to the server rows, queued deletes left out; called from `applyRemoteBookings` :1434–1440 and :250), and `ManagerScheduleStore.withoutQueuedDeletes` (`Core/ManagerScheduleStore.swift` :146–150: manager schedule bookings get deletes hidden only; queued manager saves come back through its own local store, `applyLocalSave` :630, not the outbox overlay). At iOS `6362bd1`. No rulebook export exists (Android mirror 1.122.2, web `5ff59d8`), so Android does not build it: a Kotlin merge was written and parked on branch `parked-queued-booking-overlay` (no PR). It also touches RULEBOOK §2 :93 (Daily Overview and My Schedule "are never recalculated from unsynced local changes"), which owner question **Q138** asks about. Proposal: `offlinePendingBookingOverlay({ stored, queue, collection, organizationId })` → the documents to show, saying (a) which fields win for a queued edit (the whole queued copy, as iOS, or the queued changed fields over the stored copy, as Android queues them: `bookingUpdateWriteFields` `set` / `remove` with its `previous` copy), (b) whether `managerSiteBookings` saves are overlaid or only their deletes hidden, (c) how a queued Replace counts, (d) whether the result may feed `dailyOverviewDay` and `myScheduleClashMarkers` or only the rows shown. iOS's part is to call it instead of its Swift merge. [Certain about the gap; the shape is web's choice]
- **P153 — Task search in the rulebook.** (Found by `feature-task-filters-sort`, parity A42, known issue #87.) iOS filters the Tasks list by the search text in Swift: title, details, and the task's job number and site name on the main screen (`TasksDetailView.swift` :172–186), title and details on a job's tab (`ProjectDetailView.swift` :2769–2775); web `TaskList` searches its own fields (title, job, assignee names: `components/tasks/upgrade/TaskList.tsx` `searched`). The three apps do not match the same words. Proposal: `taskSearch(tasks, query, { locations, names })` in `lib/canonical/taskViewing.ts` (case- and space-insensitive, the fields named once), with fixtures, called by all three apps; Android adds its search box once it is packed. The "Assigned to" filter's choices (each app builds them in its own code: web `foldTaskFilterPeople`, iOS `TaskAssigneeFilterChoices.build`) could be packed in the same change as `taskAssigneeFilterOptions` with counts. [Certain]
- **P154 — Pruning remembered task filters in the rulebook.** (Found by `feature-task-filters-sort`, parity A42, known issue #88.) Once every list has loaded, iOS drops remembered filter values that are no longer offered (`TaskViewingRulebook.pruned`, `Rulebook+TaskViewing.swift` :310–328: a project or small works id not among the jobs, a creator not among `taskFilterOptions` creators, an assignee key not among the person keys unless it starts `id:`), and web does the same for project, small works and creator only (`TaskList.tsx` `prunedFilters`). The two already differ (assignee), and it is Swift / TSX logic, so Android does not copy it: it passes the stored values to `parseTaskFilters` / `filterTasks`, where a stale id keeps no task. Proposal: `pruneTaskFilters(filters, { locations, options, personKeys })` in `lib/canonical`, called only when the screen's inputs have loaded, so the three apps keep or drop the same values. [Certain]
- **P155 — Organisation navigation labels in the rulebook.** (Found by `feature-tab-bar-edit`, parity A9 / A10, known issue #89.) An organisation can rename menu entries in `organizations/{id}.settings.uiLabels.navigationLabels`. Web reads them in `lib/navigation/sharedUiLabels.ts` (`DEFAULT_NAVIGATION_LABELS`, `FORCED_NAVIGATION_LABELS`, `getNavigationLabel`: forced names for `dashboard_schedule` / `dashboard_daily_overview` / `dashboard_ideas`, a stored "Sub contractor" read as "Sub Contractors") at web `5ff59d8`; iOS reads them in Swift (`UserStore.navigationLabel` / `normalizedScheduleNavigationLabel`, `Core/UserStore.swift` :1741–1764; `OrganizationUILabels.defaultNavigationLabels`, `Models/AppModels.swift` :1404–1425, whose defaults differ from web's: "Small works" and "Operatives" against "Small Works" and "Manage Operatives"), for the More rows (`MainMenuCatalog.displayTitle` :437–455) and Home quick actions (`HomeQuickActionRegistry.swift` :91), at iOS `6362bd1`. The Android mirror (1.122.2) has no label export [Certain: no `navigationLabel` / `uiLabels` name in `canonical-manifest.json`], so Android keeps the default names and does not read the setting. Proposal: `NAVIGATION_LABEL_DEFAULTS` and `navigationLabel(orgSettings, key, fallback)` → the name to show (one default list, the forced names and the "Sub contractor" fix in one place), with the keys each app passes for each row; iOS's part is to call it instead of its Swift copy (and its defaults then follow web's). [Certain about the gap; the shape is web's choice]
- **P157 — The job page's day list figures and group bookings in the rulebook.** (Found by `feature-job-grid-group-bookings`, parity A29, known issue #92, Q139.) iOS's day list on the job's Scheduling page (`ProjectDetailView.swift` at iOS `6362bd1`: `schedulingDayCard` :2224–2288, `schedulingGroupedOperativeRows` :2290–2350, `detachBookingFromGroupAndEdit` :2352–2362) works out in Swift: (a) which of a day's labour bookings form a group (`bookingGroupId` not blank and more than one booking that day) and the header "Group booking · N people"; (b) the day's "N booked" (labour, manager schedule and subcontractor bookings that occupy the day, `schedulingDayBookedCount` :1907) and "+Xh OT (x1.5)" (each booking's overtime beyond the paid standard day, summed, rounded to the half hour, with the day's outside multiplier: `schedulingDayOvertimeTotal` :1913, `formatSchedulingOTHours` :1938, `otMultiplierBadgeLabel` :1946); (c) the order within each section (start time, `minutesSortKey`; firms by slot); (d) a tap on a group member first writes the booking without its `bookingGroupId`; (e) a firm's booking's paid hours and their colour (`payrollMirrorBooking().payrollHoursResult(...).paidHoursLabel`, amber above 0.05h of overtime, :2470–2474). Groups are made by iOS's Schedule booking when more than one person is booked (`ScheduleEditPrefill.savedGroupId`, `Core/ScheduleBookingConflictSupport.swift` :140–143). The mirror (1.122.2) reads `bookingGroupId` but has no export for any of (a)–(d), and web shows no group anywhere [Certain: search of `canonical-manifest.json` and of web `lib/` and `components/` for bookingGroupId]. Proposal: `jobScheduleDayList({ dayKeys, bookings, managerSiteBookings, subcontractorBookings, settings, timeZone })` in `lib/canonical` (per day: ordered rows with the group each belongs to, the group header text, `bookedText`, `overtimeText`, and a firm booking's paid hours text), and `bookingLeaveGroupWriteFields(booking)` (a partial update removing `bookingGroupId`, with `writeMetadataFields`) if leaving a group on tap stays a rule; with fixtures. Android shows the header, counts and order once synced; until then it lists each booking as its own row (A29).
- **P158 — Reading the auth-claims marker in the rulebook.** (Found by `feature-auth-claims-refresh`, RULEBOOK 1.32.4 §16, parity D7 §4, known issue #93.) The marker `users/{uid}/private/authClaims` `{ v }` is read in app code on web (`lib/auth/authClaimsRefresh.ts` `markerVersion`: a finite number) and iOS (`FirebaseBackend+AuthClaims.swift` :58–63 `markerVersion(from:)`: a finite number, not a Bool); the rulebook exports the path and the staleness check (`authClaimsMarkerPath`, `authClaimsTokenIsStale`) but no reader (`canonical-manifest.json` 1.122.2, web `lib/canonical/authClaims.ts` at `5ff59d8`). Android passes `v` as stored to `authClaimsTokenIsStale`, which already refuses anything but a finite number, so it reads nothing itself. Proposal: `authClaimsMarkerVersion(markerData)` → number or null in `lib/canonical/authClaims.ts`, used by all three apps for the "same `v` again" check, so a marker no app can use is ignored the same way everywhere. Low priority. [Certain]
- **P159 — The leave decision-note line in the rulebook.** (Found by `fix-leave-bank-holidays-and-notes`, parity A61, known issue #96.) Android shows the rulebook's note ("Note: …", `parseHolidayDecisionNote`) for any status; iOS `HolidayRowView` hides it on a pending request (a Swift condition); web `PersonalLeave.tsx` labels it "Manager note: …". Proposal: one web `lib/canonical` function, e.g. `holidayDecisionNoteLine(record)` → the line to show or null, with its label and status rule, synced to Android and adopted by iOS.
- **P160 — Days text and the figures card's words in the rulebook.** (Found by `feature-my-profile-figures`, parity A18, known issue #97.) iOS writes the card's days as "1 day" / "2.5 days" in Swift (`MyProfileFiguresCard.daysText`, one decimal) and its row values and captions ("23 days left", "after 1 day awaiting approval", "Days taken this leave year: 2.5", "1 expired · 1 expiring soon") in the view; web has its own (`lib/annualLeave` `formatLeaveDays`). Android writes them in Kotlin for display only. Proposal: web adds a `myProfileFigureLabels(summary)` (or a `formatLeaveDays(days)`) export to `lib/canonical`, with a rulebook version bump, that iOS and Android call. Also Swift logic the card leans on: `RulebookPeople.ownerIds` (iOS listens to the account id only here) and the pay record / adjustments wait times.
- **P161 — iOS: who sees the Working hours history, from the rulebook (proposal for iOS).** (Found by `feature-working-hours-history`, parity A72, known issue #99 (2).) iOS shows the card when Swift `isRosterAdmin` is true (`isSuperAdmin || adminAccess || role == .admin`, `AppModels.swift` :857; passed as `showsHistory` from `OrganisationSettingsHubView.swift` :166). Android asks the rulebook, `permissionLevelOf(user) == "admin"`, which also counts a stored role `super_admin` / `superadmin`. Proposal: iOS asks `permissionLevelOf` too. No web change.
- **P165 — Same-email ids in `accountTypeSyncState`.** (Found by `feature-account-type-sync-notice`, parity A55, known issue #107.) The rule reads `members.{person.id}` only. The roster keeps one users document per email (`rosterPeople`), and a type change writes every same-email document, so the kept id may not be the `members` key. iOS then looks the entry up under a same-email id that is a key, in Swift (`AppUser.accountTypeSyncState(in:)`, `Rulebook+PermissionLevels.swift` :587–606, "Reported to web"); web `ManageUsersScreen` and Android pass the kept id. Proposal: `accountTypeSyncState` also reads `person.sameEmailUserIds` (first one that is a `members` key) with a rulebook version bump, so the three apps agree; then iOS drops its swap and Android passes the fold's `sameEmailUserIds`. Also to settle: an organisation document with no `members` map. Web shows nothing (`ManageUsersScreen.tsx` :326–335, `liveMembers` null); iOS and Android compare with an empty map, so an admin with no entry is listed. The rule (or RULEBOOK §11) should say which is right so the three apps agree.
- **P167 — iOS: the leave employment input reads the pay profile through the rulebook (proposal for iOS).** (Found by `fix-duplicate-wrappers-110-111`, known issue #111.) iOS `AnnualLeaveEmploymentModel.load` (`AnnualLeaveEmploymentModel.swift`, iOS `6362bd1`) takes the raw document from `readPayProfileForLeave` (`firestoreJSON(data)`) and passes it as `payProfileFields` to `CanonicalBusinessEngine.annualLeaveEmploymentInput` (`Rulebook+AnnualLeaveTeam.swift` :186), which sends `{ fields: raw }`. Android reads it with `parsePayProfileDocument` first (AGENTS.md Rule 0) and passes the reader's answer. Same figures today: `annualLeaveEmploymentInput` reads only `employmentType`, `employmentTypeTransitionFrom` and `employmentTypeEffectiveAt`, which `PAY_PROFILE_FIELDS` keeps. Proposal: iOS reads through `parsePayProfileDocument` too. No web change.
- **P169 — On-site hours from the two clock times, in the rulebook (proposal for web, then iOS).** (Found by `ci-guard-no-rulebook-bypass`, known issue #114; prompt `docs/reports/WEB_PROMPT_P169.md`.) The booking editor's "15h on site" is worked out by each phone: Android `BookingEditorController.kt` :401 (`(i.end - i.start) / 60.0`, on main after PR #131), iOS `BookingHoursEditSheet.onSiteHours` (`BookingHoursEditSheet.swift` :889–893, iOS `6362bd1`; +24 h only when `allowsOvernight`, the timesheet Edit hours, else `max(0, span)`). The rulebook's `onSiteHoursText` takes the number as an input; `slotInterval` gives minutes and turns equal times into the day; `wallHours` / `clockSpanHours` are private (web `5ff59d8`). Proposal: web packs `onSiteHoursBetween(startTime, endTime)` → hours or null (and ideally `onSiteHoursLabel`), the owner decides whether a finish before the start is past midnight (recommended, as `slotInterval` and 1.46.0) or no figure, then both apps call it. Same figures on screen today (both show the glance only when finish > start).

## Dependencies on earlier waves

- **Wave 1:** the write layer and outbox that slice 3's guard protects; the push channel and tap routing that slice 5 completes. [Certain]
- **Wave 3:** Delete my account (A22) and the app lock (A6): already built; wave 8 only checks them in the release build. [Certain]
- **Wave 4:** local reminders (A77, slice 10 after P70) post notifications, and slice 6's badge number should come after them, or be redone when they land. [Likely]
- **Wave 7:** the site-audit drafts line in the sign-out warning (slice 4); the map decisions (Q94 / Q95) change P145's list. [Certain]
- **Server-side:** P8 needs a Firestore rules deploy, done by the owner through web's workflow. Nothing else in wave 8 needs a deploy. [Certain]

## Risks

- **A broken build that can't be recalled.** [Certain] Without P1, an Android build in testers' hands can't be forced to update. Mitigation: no tester upload before P1 is synced (Q122).
- **R8 crashes only in release.** [Likely] Mitigation: slice 1 builds release in CI and the owner runs the shrunk build on the emulator (Q116) before any upload.
- **Losing the upload key.** [Certain] Play App Signing protects the app signing key, and Google can reset a lost upload key, but the reset takes days. Mitigation: password manager plus one offline backup (Q117).
- **A wrong Data safety form.** [Likely] Play can remove an app whose form doesn't match what it collects. Mitigation: the slice 1 permission check, the slice 4 written answers, and P146 so iOS and Android say the same.
- **Reviewers can't get past sign-in.** [Likely] Play's review needs a working login. Mitigation: a reviewer account in the test organisation (Q119), never the live one.
- **App Check turned on too early.** [Certain] Enforcement before Play Integrity is registered with the Play signing key would refuse every Play-installed Android phone. Mitigation: owner steps keep "Monitoring" (Q123); P149 for web routes.
- **Old phones.** [Certain] Android 10 and budget phones are still untested (known issues #3, #5). They are owner checks before the first tester build.
- **Personal developer accounts must run a closed test first.** [Likely] Google requires new personal developer accounts to run a closed test (12 or more testers for 14 days) before production access. An organisation account does not. Q126.

## The slices (one branch and PR each, in this order)

Each slice: independent review, fast tests, the emulator tests listed, green CI, then merge. Each PR carries the 4-factor table and opens one known-issue row at the next free number where it differs from iOS.

### Slice 1 — Release build, signing and permission check — **no web wait** (Q114, Q116, Q117)

- `signingConfigs.upload` reading `PP_UPLOAD_STORE_FILE`, `PP_UPLOAD_STORE_PASSWORD`, `PP_UPLOAD_KEY_ALIAS`, `PP_UPLOAD_KEY_PASSWORD` from Gradle properties or the environment. It is attached to `release` **only when all four are present**. With none set, the release build stays unsigned, so CI's release build needs no secrets. With only some set, the build **fails with a message naming the missing ones** (never a silently unsigned or half-configured build). Nothing secret is in the repo.
- A `releaseCheck` build type so the owner can install the shrunk app on the emulator. It is never uploaded (Q116). `initWith(release)` copies only the build type's settings, so the slice also wires:
  - the source set: `sourceSets["releaseCheck"]` uses `src/release/java` too, so it gets the release `AppCheckSetup.kt` (Play Integrity), not none;
  - the dependency: `"releaseCheckImplementation"(libs.firebase.appcheck.playintegrity)`, as `releaseImplementation` does today (`app/build.gradle.kts` :58);
  - `matchingFallbacks += "release"`, so core:rulebook and core:data resolve their release variants;
  - `signingConfig = signingConfigs.getByName("debug")`.
  [Likely] Play Integrity fails on a sideloaded emulator build; App Check is monitoring only, so nothing is refused.
- CI: add `assembleRelease lintRelease` to `build.yml`, then `scripts/check-release-manifest.sh`, which reads the merged release manifest and fails on any permission not in the approved list (in particular `com.google.android.gms.permission.AD_ID` must be absent, which backs O1's Advertising ID answer), on `allowBackup` not false, or on `usesCleartextTraffic`.
- R8 keep rules only where the release build needs them, each with its reason.
- `versionCode` / `versionName` rule written in the release guide (Q115).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change | No change | Release build and checks | none (build plumbing) |

### Slice 2 — Release-readiness tests (A82, iOS `ReleaseReadinessTests`) — **no web wait**; the blocking cases **after P1**

- `ReleaseReadinessRulesTest` (core:rulebook): `appUpdateRequired` for Android answers false for every config today (including `minimumIosBuild` set and a non-number); `PLATFORM_CONFIG_APP_PATH` is `platformConfig/app` (wrapper `RulebookEngine.platformConfigAppPath`, `SessionRules.kt` :251–252); `SUBSCRIPTION_LAPSED_MESSAGE` (wrapper `RulebookEngine.subscriptionLapsedMessage`) has no "http", "web" or "£".
- Compose: the sign-out warning for 1 and 3 changes, word for word; the lapsed gate has no link; the forced-update cover blocks taps.
- After P1 is synced (a follow-up PR): the iOS case table with `minimumAndroidBuild` (older blocked, equal and newer not, string number, bool, missing, unknown running build, the iOS minimum never blocks Android).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P1 asked) | No change | Release-readiness tests | `appUpdateRequired`, `PLATFORM_CONFIG_APP_PATH`, `subscriptionAccess`, `SUBSCRIPTION_LAPSED_MESSAGE` |

### Slice 3 — Guards: writes and the legal pack — **no web wait**

- `scripts/check-write-path.sh` in CI: keyed on **Firestore imports and types**, not method names. A file that imports `com.google.firebase.firestore.*` and uses `DocumentReference`, `CollectionReference`, `WriteBatch`, `Transaction` or `FirebaseFirestore` write calls must be under `core/data/.../write/` (or on a short allowlist, each entry with its reason). Calls such as `File.delete()`, a store's `set(…)` or `writer.update(…)` are not Firestore and stay allowed. iOS twin: `RulebookBypassGuardTests`.
- `scripts/check-legal-pack-matches-web.mjs` in CI (read only, as `check-mirror-matches-web.mjs`): it fetches web `lib/legal/customerLegalPack.ts` and `processors.ts` at web `main`, reruns the same transform as `sync-legal-pack-from-web.mjs` into a temp file, and diffs it with `app/src/main/assets/legal/customer-legal-pack.json`, ignoring only the stamped source commit. Red means "run `sync-legal-pack-from-web.mjs` in its own PR".
- Known issues: mark #41 fixed (A22 merged, #62 holds the differences).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change | No change | CI guards | `legalPackNeedsAcceptance` (unchanged) |

### Slice 4 — Data safety answers and the release guide — **no web wait** (docs only; final after P8, P144, P146) (Q118)

- `docs/ANDROID_RELEASE_GUIDE.md`: the Data safety table above, the approved permission list (checked by slice 1), the owner steps below, the version rule, and "before raising `minimumAndroidBuild`" (from web's P1 brief step 4). (Note, slice 4: these files live in `docs/release/`, `RELEASE_GUIDE.md` and `PLAY_DATA_SAFETY.md`.)
- Updated when P8 (diagnostics), P144 (deletion URL) and P146 (the shared list) land.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P144, P146 asked) | No change (P146 asked) | Release guide | none |

### Slice 5 — Push token write and removal — **after P41** (and P37 for the wait)

- `FirebaseMessagingService.onNewToken`, then the write on sign-in, user load and organisation load in a transaction through P41's builder plus `writeMetadataFields(uid, 'android')`; skip a write that changes nothing; the bounded removal on sign-out before `auth.signOut()`. iOS twins: `LaunchStartupPolicy.nextStoredPushTokens`, `PushTokenDeviceMemory`, `FirebaseBackend.signOutRemovingPushToken`.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P41 | Switch the Swift copy when synced | Save the push token | P41, `pushTokenOwnerWrites`, `pushTokenList` |

### Slice 6 — Notification number on the app icon — **partly no web wait**; pushes **after P5** (best after wave 4 slice 10)

- **No web wait:** notifications the app posts itself (local banners, Not synced, later local reminders) carry `unreadNotificationBadgeCount` through `NotificationCompat.setNumber`; the app's notifications are cleared on sign-out.
- **After P5:** a push that arrives while the app is in the background is shown by the FCM SDK, not by the app, so the app can't set its number. The push function sends only an `apns` block (web `functions/index.js` :187). It needs P5's `android.notification.notification_count` (or data-only messages that the app shows itself, a bigger change on web).
- Known-issue row for the launcher difference and for pushes until P5.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change now; P5 for pushes | No change | Icon number | `unreadNotificationBadgeCount`, `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND` |

### Slice 7 — Client error reports (A78) — **after P8 and its rules deploy (owner step)**

- An uncaught-exception store sent on the next launch or sign-in; caught errors where iOS reports them; at most `CLIENT_ERRORS_PER_DAY` per person per day; the same error once per session; never the message text. iOS twin: `ClientErrorReporter.swift`.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P8 (and rules deploy) | No change | Error reports | `clientErrorCreateFields`, `clientErrorThrottle`, `clientErrorNextSlot`, `clientErrorDocId`, `clientErrorMessageKey`, `clientErrorRoute`, `CLIENT_ERROR_PLATFORMS` |

### Slice 8 — Calendar export — **after P147** (Q125)

- My Schedule's "Add to calendar": the events from P147 written with `CalendarContract` (`WRITE_CALENDAR`, added to slice 1's list), or an `.ics` share with no permission.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P147 | Switch `ScheduleCalendarEvent` building when synced | Calendar export | P147 |

### Owner steps (each one is **owner step**: done by you, in your accounts, when you choose)

**O1 — Play Console app** (once; no upload yet)
1. Open `https://play.google.com/console` and sign in with the Google account that will own the app. You should see the Play Console home, or "Create a developer account" if you have none (Q126 decides personal or organisation).
2. Click **Create app**. Name: Project Planner; default language: English (United Kingdom); App; Free. Tick the two declarations; click **Create app**. You should see the app's dashboard.
3. **Policy and programs › App content** [Likely: menu names change], one form at a time:
   1. Privacy policy: `https://www.projectplanner.us/privacy`.
   2. Ads: No.
   3. App access: "All or some functionality is restricted"; add the reviewer account from Q119. The password goes into this form only, never in chat.
   4. Content rating: complete the questionnaire (a business app, no user-to-user public content).
   5. Target audience: the age groups from Q120.
   6. Advertising ID: "No", the app does not use an advertising ID. Slice 1's manifest check confirms `com.google.android.gms.permission.AD_ID` is absent.
   7. News app: No. Government app: No. Financial features: "My app doesn't provide any financial features". Health: none.
   8. Data safety: see O5.
4. Do not create any production or closed release.

**O2 — Upload key** (on your Mac; never in the repo, chat, docs or commits)
1. `mkdir -p ~/Keys/project-planner` creates a folder outside every repo. You see no output.
2. `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -genkeypair -v -keystore ~/Keys/project-planner/upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000` creates the key, using the keytool inside Android Studio [Likely: this is its path on a Mac]. It asks for a password twice and your name and company. You should see "Storing …/upload.jks". The file is PKCS12, which has **one** password: the key password is the same as the store password.
3. Save the password in your password manager, under a name such as "Project Planner Android upload key".
4. Copy `upload.jks` to your offline backup (an encrypted USB stick, or an attachment in the password manager).
5. `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -list -v -keystore ~/Keys/project-planner/upload.jks -alias upload` shows the fingerprints. Note the `SHA1:` and `SHA256:` lines. They are not secret.
6. `mkdir -p ~/.gradle && touch ~/.gradle/gradle.properties` makes sure **your user** Gradle file exists (not the project's). You see no output.
7. `open -e ~/.gradle/gradle.properties` opens it. Add four lines: `PP_UPLOAD_STORE_FILE=/Users/<you>/Keys/project-planner/upload.jks`, `PP_UPLOAD_KEY_ALIAS=upload`, `PP_UPLOAD_STORE_PASSWORD=…`, `PP_UPLOAD_KEY_PASSWORD=…` (the same password as the store, see step 2). Save. Slice 1 reads them.
8. `chmod 600 ~/.gradle/gradle.properties` lets only your Mac user read the file. You see no output.
9. `./gradlew :app:signingReport` (in your Android checkout) shows the debug key's `SHA1` and `SHA-256` under "Variant: debug". Note both.

**O3 — Firebase Android app fingerprints** (Firebase console; you change it, Claude never does)
1. Open `https://console.firebase.google.com`, project **project-planner-f986c**, the gear › **Project settings** › **Your apps** › the Android app `us.projectplanner.android`.
2. Click **Add fingerprint** and paste the debug SHA-1 from O2 step 9, then the debug SHA-256, unless they are already listed. Repeat for the upload key's SHA-1 and SHA-256 (O2 step 5). Keep a list of every SHA-1 you add: step 5 needs all of them.
3. After the first internal upload (O6): in Play Console, **Test and release › App integrity › App signing** [Likely], copy the **App signing key certificate** SHA-1 and SHA-256, and add both here too. Installs from Play are signed with this key, not your upload key.
4. If the page offers a new `google-services.json`, tell me. I compare it and change it in its own PR. You don't need to download it otherwise.
5. **Only after O6 step 5**, when you have all three SHA-1s (debug, upload, Play app signing). **Warning:** if one SHA-1 is missing from this restriction, every build signed with that key can no longer sign in or read data, including testers' Play installs. Google Cloud console › **APIs & Services › Credentials** › the key named "Android key (auto created by Firebase)". Check that its first and last four characters match `current_key` in `app/google-services.json`. Under **Application restrictions** choose Android apps and add `us.projectplanner.android` with each of the three SHA-1s. Do not change the web or iOS keys. Save, then wait 5 minutes (a key restriction can take a few minutes to apply) [Likely]. Then, on the emulator with a debug build, sign out and sign in again: you should see Home. Ask one tester to sign out of the Play build and sign in again: they should see Home too. If either can't sign in, remove the restriction again and tell me. This is the restriction the 8 Dec decision promised (`docs/ANDROID_DECISIONS.md` :11).

**O4 — App Check** (stays "Monitoring")
1. Play Console › **Test and release › App integrity › Play Integrity API** [Likely] › **Link a Cloud project** › choose `project-planner-f986c`. You should see "Linked".
2. Firebase console › **App Check › Apps** › the Android app › **Play Integrity** › Register. You should see Play Integrity listed as the provider (it uses the SHA-256 fingerprints from O3).
3. **Do not** click Enforce on Firestore, Storage or Authentication. Each should still say "Monitoring".
4. Debug tokens: **App Check › Apps** › ⋮ on the Android app › **Manage debug tokens** › add the token Logcat prints on the emulator's first debug launch. The token is a secret: copy it from Logcat yourself.
5. After testers have used the app for a week: **App Check › APIs › Cloud Firestore** shows verified and unverified requests. Send me the percentages (not tokens) before any enforcement decision (Q123).

**O5 — Data safety form**
1. Play Console › **Policy and programs › App content › Data safety** [Likely] › **Start**.
2. Answer "Yes, collects data", "Yes, encrypted in transit", account creation "Username and password" (and "Other" for invitations), and the deletion URL from P144 (until then the privacy policy link, which Play may refuse; Q122).
3. Tick the data types in the table under "Data safety" (slice 4 keeps the final copy). Each one: collected, not shared, not processed ephemerally, required or optional as listed, purpose "App functionality" (plus "Analytics" for diagnostics only if you want it; I suggest "App functionality" only).
4. **Save**, check the preview matches the table, then **Submit**.

**O6 — Internal testing track** (only when you say so: hard rule 5)
1. Play Console › **Test and release › Testing › Internal testing** [Likely] › **Testers** › **Create email list** with the testers' Google account emails (at most 100). Save.
2. In your Android checkout on `main`, with slices 1–2 merged and P1 synced: first `./gradlew :app:signingReport`. Under "Variant: release" you should see your upload store (`…/upload.jks`, alias `upload`). If it says no signing config, stop: O2 step 7 is incomplete (slice 1 makes a half-filled setup fail the build). Then `./gradlew :app:bundleRelease` builds the signed bundle. You should see `BUILD SUCCESSFUL` and `app/build/outputs/bundle/release/app-release.aab`.
3. **Test and release › Testing › Internal testing › Create new release** [Likely]. Accept Play App Signing with a Google-generated key if asked (first time only). Upload `app-release.aab`, add short release notes, then **Next › Save and publish** [Likely: older consoles say "Start rollout to Internal testing"].
4. **Testers** tab › copy the **opt-in link** and send it to the testers. They open it on their Android phone, accept, and install from Play.
5. Do O3 step 3 now (the Play signing fingerprints), then O3 step 5 (the API key restriction, with all three SHA-1s), then check that a tester's phone signs in, then check O4 step 5 after a week.
6. Each later build: I raise `versionCode` by one in a PR; you repeat steps 2–4.

**O7 — Firebase-side steps that follow web PRs** (owner steps, after each web merge)
1. After P8 merges on web: run web's "Firebase rules deploy" workflow, after its rules bar (`WEB_BRIEFS_P1_P8_P10.md`, P8 step 5).
2. After P1 is synced and a fix must reach testers: Firebase console › Firestore › `platformConfig` › `app` › add or edit `minimumAndroidBuild` (a number = the lowest `versionCode` allowed). Testers below it see "Update required".

### Before the first internal build (checklist)

1. Slices 1 and 2 merged; the shrunk `releaseCheck` build run on the emulator (sign in, Home, a write, sign out, app lock, a push tap).
2. P1 synced (Q122).
3. Known issue #3: Android 10 on a real phone or a Play image. Known issue #5: one budget phone.
4. Known issue #6: the real launcher icon from you (and a 512 px store icon).
5. O1–O5 done, except O3 steps 3 and 5 (done in O6 step 5); Q119's reviewer account exists in the test organisation.

## Tests

The cloud session cannot start the emulator. Run one module per Gradle call:

1. `./gradlew testDebugUnitTest` — fast tests (all slices). You should see `BUILD SUCCESSFUL`.
2. `./gradlew :core:rulebook:connectedDebugAndroidTest` — slice 2's `ReleaseReadinessRulesTest` against the real rulebook; slice 7's client-error wrappers.
3. `./gradlew :core:data:connectedDebugAndroidTest` with the Firebase emulator running web's real rules (Q7):
   - Slice 5: the owner's own token write is accepted; a write to another person's `users/{uid}` is refused; sign-out removes the token.
   - Slice 7: an Android `clientErrors` create is accepted (after P8's rules); a report with the message text is refused; a 21st report in a day is not sent.
4. `./gradlew :app:connectedDebugAndroidTest` — slice 2's Compose checks (sign-out warning, lapsed gate, forced-update cover).
5. Slice 1, on the emulator: `./gradlew :app:installReleaseCheck`, then sign in to the test organisation, open Home, edit your own profile, lock and unlock, sign out. You should see the same screens as the debug build, with no crash.
6. CI on every PR after slice 1: `assembleRelease`, `lintRelease`, `check-release-manifest.sh`, and after slice 3, `check-write-path.sh` and the legal-pack check.

A82 gaps that remain after wave 8 [Certain, from parity :4672–4687]: snapshot tests (`FixedSampleScreenSnapshotTests`), the UI test tour (`ProjectPlannerUITests`), `OnePipelineWiringTests` and `RulebookSweepTests`, and the data-parity fixture run (known issue #4). They are listed for after the first internal build, not in this wave.

## Questions for the owner

- **Q113 — What "wave 8" covers.** The parity checklist says "the launch checklist's sections 3–6", and I can't read the launch checklist page from here. I planned D7 §3–§6 (Writes, Offline, Notifications, Integrations: only their release-wide leftovers) plus the release-readiness items (forced update, privacy / Data safety, sign-out warning, account deletion, legal pack, app lock, the iOS release tests). If your launch checklist's sections 3–6 are something else, tell me their titles. Recommended: confirm this reading.
- **Q114 — Go-ahead without web.** May I build slices 1 (release build and checks), 2 (release-readiness tests), 3 (CI guards) and 4 (release guide) now? None changes a screen's behaviour, writes data or touches Firebase. Recommended: yes.
- **Q115 — Version numbers.** `versionCode` goes up by one for every build uploaded to Play (P1 compares it). `versionName` stays "0.x" while Android is behind the iPhone, then takes the iPhone's marketing version at public launch (today 1.0: `MARKETING_VERSION = 1.0` in the iOS `project.pbxproj` :506; the parity checklist's "1.1, build 26" at :4653 differs [Likely]: the project file says 1.0 and build 1, so CI may set the numbers at build time; 1.1 is also the legal pack's version). Recommended: yes.
- **Q116 — A shrunk test build on the emulator.** A `releaseCheck` build type, shrunk like release but signed with the debug key, only for your emulator check, never uploaded. Recommended: yes. It is the only way to see an R8 problem before a tester does.
- **Q117 — Where the upload key lives.** In `~/Keys/project-planner/` on your Mac, its passwords in your password manager and in your **user** Gradle file (`~/.gradle/gradle.properties`, outside every repo), one offline backup. Play App Signing with a Google-generated app signing key. Recommended: yes. Never in the repo, chat or a commit.
- **Q118 — Data safety answers.** Declare the iPhone's list (name, email, phone, user ids, photos, other user content), plus files and documents, **financial info** (pay rates, VAT and UTR numbers), **device ids** (push token), and **diagnostics** once P8 ships. None shared, none for ads or tracking. And ask the iPhone to add diagnostics and financial info to its privacy list (P146). Recommended: yes to both.
- **Q119 — An account for Google's reviewers.** Play reviews need to sign in. Create one reviewer account in your **test organisation** with a manager role and made-up data, and type its password only into Play Console. Recommended: yes. Never an account on the live organisation.
- **Q120 — Target age.** The terms say users must be 16 or over (web `customerLegalPack.ts` :60). Select "16–17" and "18 and over" in Play's target audience, nothing younger. Recommended: yes. It matches the terms, and the under-13 Families rules don't apply.
- **Q121 — Who tests first.** Internal testing only (at most 100 people, by email list), starting with you and two or three people from the test organisation, each on their own Android phone. Recommended: yes. Closed and production tracks only when you say.
- **Q122 — What must be in before the first internal build.** P1 synced (so a bad build can be forced off), slices 1–2 merged, known issues #3, #5 and #6 checked. P41 (push), P8 (errors) and P143–P149 are **not** required for internal testers, but are for any wider track. Testers will see no pushes until P41. Recommended: yes. If Play refuses the Data safety form without a deletion URL, we wait for P144.
- **Q123 — App Check enforcement.** Keep "Monitoring" through internal testing. Decide on enforcement only after a week of Android traffic shows nearly all requests verified, and after P149 for web routes. Recommended: yes.
- **Q124 — Sending P143–P149 to web and iOS.** One prompt, `docs/reports/WEB_PROMPT_P143_P149.md`: P143 first (a one-line fix), then P144, P145, P146 (with its iOS part), P149, P147, P148, and a reminder that P1, P8 and P41 are still waiting. Send it after the earlier prompts. Recommended: yes.
- **Q125 — Calendar export in the first release?** The iPhone's "Add to calendar" builds its events in Swift. Android can only have it after web adds them (P147). Recommended: the first Android release goes without it, logged as a known issue; slice 8 follows P147.
- **Q126 — Developer account type.** [Likely, Google's current rule] A **personal** Google Play developer account opened recently must run a closed test with at least 12 testers for 14 days before it can publish to production. An **organisation** account (it needs a D-U-N-S number for the company) does not, and shows the company as the developer. Recommended: an organisation account in the company's name, if the D-U-N-S number is easy to get. Either way, internal testing works at once. Note: the company name must match the D-U-N-S record exactly, and our own texts disagree: web's marketing writes "Projectplanner Systems Ltd" (`lib/marketing/content.ts` :8), the legal pack "ProjectPlanner Systems Ltd" (`customer-legal-pack.json` :3). Which is the registered spelling?
- **Q137 — Where the cache-snapshot merge lives** (RULEBOOK §27, known issue #85; asked in `fix-tasks-source-and-fixture`). (a) Web adds a snapshot-merge function to `lib/canonical` and Android calls it on every snapshot of every list; (b) Android writes §27's merge in Kotlin, mirroring iOS `LiveSnapshotMerge` exactly, because §27 assigns this merge to each app's own store code and the rulebook exports none. Recommended: (b). **Built on the recommended answer (12 Dec, branch `feature-live-snapshot-merge`); owner to confirm.**
- **Q138 — Should queued booking changes feed Daily Overview and My Schedule?** (From `fix-offline-gaps`, P152.) RULEBOOK §2 :93 says Daily Overview and My Schedule "are never recalculated from unsynced local changes". iOS appears to show queued saves and hide queued deletes on its schedules anyway (`BookingStore.overlayingPendingOutbox`; its day totals and clash markers are worked out from that list) [Likely, from reading the code, not run]. Android shows the server copy plus a "Pending sync" mark, and nothing changes until the replay. (a) Show queued changes on the schedules and in their totals and warnings, as iOS seems to; (b) show them only as rows marked "Pending sync", never in totals or warnings; (c) keep today's Android behaviour until web decides in P152. Recommended: (c), and let web settle (a) or (b) in P152 so all three apps match.
- **Q128 — When the legal pack check runs** (asked during slice 3). Recommended: run `legal-pack-intact` on push to main, daily and by hand (like `web-drift`), and on a pull request only when it changes `app/src/main/assets/legal/`, a `scripts/*legal-pack*` file or `rulebook.yml`. Otherwise a terms edit on web turns every unrelated PR red, and a "Sync rulebook" PR that changes the pack's two rulebook sentences can't land on its own. **Built on the recommended answer (11 Dec); owner to confirm.**
- **Q134 — A push tap over an unsaved draft** (asked in PR #99, known issue #48). Recommended: open the push's page on top of the draft, as iOS presents a push destination over the current screen, so the draft survives and Back returns to it; a push to a main tab still asks first, and that question now survives a rotation. **Built on the recommended answer (12 Dec, branch `fix-push-over-draft`); owner to confirm.**
- **Q139 — Group bookings in the job grid?** (Raised in chat by the lead session, not in the repo docs before `feature-job-grid-group-bookings`; put on file here.) Should Android show the iPhone's group bookings display on a job's Scheduling page (the day list's "Group booking · N people" header with Edit group)? Recommended: yes. Built on that answer as far as the rulebook allows: the day list is built (A29); the group header, the day's count and overtime wait for web (P157, known issue #92).
- **Q147 — Keep Android's day list on the job's Scheduling page?** (From `feature-job-grid-group-bookings`, A29, known issue #92.) iOS has the day list's code (`schedulingListWeekOverview`, `ProjectDetailView.swift` :1871), but nothing in the iOS source at `6362bd1` shows it [Certain: grep of the iOS tree], so the iPhone appears to show the grid only [Likely, not run on a phone]. Android now shows the list under the grid (Q139's recommended yes). (a) Keep it: it repeats the grid's own rulebook figures, adds no rule, and is where iOS puts the rows' "Pending sync" mark; ask the iOS session whether the list was left out on purpose; (b) remove it from Android until iOS shows it again. Recommended: (a). Group headers, the day's count and overtime wait for P157 either way.
- **Q148 — Reopen the Android session after an auth-claims refresh?** (From `feature-auth-claims-refresh`, RULEBOOK 1.32.4 §16, parity D7 §4, known issue #93.) After the token is refreshed for newer claims, iOS reloads the signed-in person (`loadCurrentUser`) and force-reloads the roster (`ContentView.reloadOpenOrganizationData(claimsRefreshed: true)`). Android re-attaches its failing listeners at once but keeps the session it opened (permission level, gates) until the next sign-in, "Try again" or switch, as it already does for any role change mid-session. Recommended: (a) not now; a separate slice that follows `users/{uid}` for level changes covers role changes with and without a claims refresh. (b) Reopen the session on every refresh (the screen shows "Checking" briefly).
- **Q149 — Bank holidays still loading or not loaded on the leave report and a person's leave calendar** (branch `fix-leave-bank-holidays-and-notes`, known issue #95). iOS counts with whatever bank holidays it has, silently. Recommended: keep Android's way: the report waits for the year's bank holidays (usually a moment, then saved on the phone), the calendar shows at once and redraws, and both say so when they could not be loaded, so a total is never quietly wrong. The alternative is to count silently as iOS.
- **Q150 — The figures card when the pay switch can't be read** (asked in `feature-my-profile-figures`, known issue #97). When `platformConfig/app` can't be read within 5 s (offline, first start), iOS treats `privatePay` as off and shows the figures from the stored employment fields. Android's rule is that a cache miss is never "off", so it hides the card until the switch is known. Recommended: keep it hidden (a wrong allowance is worse than a late card). Answer "hide" (as built) or "as iOS".
- **Q153 — Sync the rulebook mirror to web 1.122.3?** Web is at 1.122.3 and Android's mirror at 1.122.2; the change between them is wording only. Recommended: yes, in its own "Sync rulebook 1.122.3" PR via `scripts/sync-rulebook-from-web.sh`. Answer "yes" or "later".
- **Q151 and Q152** were never used (no file names them); they are skipped and nothing is lost.
- **Q154 — Variation labour text when the crew doesn't add up** (found in `test-rulebook-wrapper-coverage-2`, PR #126, `VariationRulesTest.labourTextsAndLineTotals`). The rulebook's `variationLabourText` prints a row stored as 3 operatives and 10 hours with no hours each as "3 × 10h = 10h" (it uses the total as hours each) [Certain: node on 1.122.2; web `lib/canonical/variations.ts` :109–115]. Nobody sees it today [Likely: Android's `VariationsData` passes the rows read by `parseVariationDocuments`; iOS `VariationDetailView` :65 passes its parsed rows], because the reader's `variationLabourCrew` (:84–93) turns such a row into 1 × 10h, so it prints "10h" [Certain: node]. It would only show if an app passed a raw stored row. Recommended: ask web (a later proposal, low priority) to make `variationLabourText` print "10h" whenever the crew does not multiply to the hours, as the reader does, so the text can never be wrong. Answer "ask web" or "leave it".

⏳ Waiting on your answers to Q113–Q126, and to the open Q153 (rulebook 1.122.3 sync) and Q154 (variation labour text) · Next: slices 1–4 if Q114 is yes, and the web prompt for P143–P149 if Q124 is yes · Your move: answer Q113 and Q114 first (one word each is enough), then Q126 before you open the Play Console account.
