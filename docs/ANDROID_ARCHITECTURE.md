# Project Planner Android: architecture

**Date:** 8 Dec 2026. Based on the Phase 1 audit, the Phase 2 engine test (100% parity) and the owner's decisions of 8 Dec.

**Status:** approved by the owner on 8 Dec 2026 (Phase 3). Phase 4 built the skeleton from it; the changes Phase 4 made are in §16. Keep this file current: it describes the app as it is.

**Confidence tags:** [Certain] = checked; [Recommended] = my engineering judgement; [Owner] = the owner decided.

---

## 1. Decisions this design rests on

| # | Decision | Source |
|---|---|---|
| 1 | Native **Kotlin + Jetpack Compose (Material 3)**. Not Flutter or React Native, and **not Kotlin Multiplatform**: the rules are already shared as one JavaScript file | [Recommended], master prompt §3 |
| 2 | App id **`us.projectplanner.android`** | [Owner] |
| 3 | **minSdk 29 (Android 10)**, targetSdk 37 (Android 17, raised 12 Dec 2026; known issue #2), compileSdk 37.2 (see §16). Android 8 failed the engine test, and Android 8 and 9 no longer get WebView updates | [Owner] (delegated), Phase 2 addendum |
| 4 | Rule engine = **JavaScriptSandbox** (`androidx.javascriptengine`) running the packed `canonical-business.js` | [Certain] Phase 2 |
| 5 | Maps = **OpenStreetMap tiles**, no Google key, no location permission | [Owner] |
| 6 | Crash reports go to **Firebase Crashlytics**, from released builds only (owner, 23 Dec 2026, #379; it replaces "No Crashlytics" of 8 Dec) | [Owner] |
| 7 | Phones now, tablets later | [Owner] |
| 8 | Lapsed subscription: message only, no billing link (same as iOS) | [Owner] |
| 9 | Web-only screens stay web-only | [Owner] |
| 10 | Offline: the §2 table only. Site audits are added (P10); materials and deadlines stay online only | [Owner] (delegated) |
| 11 | `google-services.json` is committed, with its key restricted to the app and its fingerprint | [Owner] |
| 12 | **Parity target is iOS**: same screens, same order, same wording from the rulebook | master prompt §5 |

## 2. Pinned versions (all current stable releases, checked on 8 Dec 2026) [Certain]

| Area | Library | Version |
|---|---|---|
| Build | Gradle (wrapper) / Android Gradle Plugin (built-in Kotlin) | 9.9.3 / 9.5.3 |
| Language | Kotlin / KSP | 2.5.0 / 2.3.15 |
| JDK | Android Studio's bundled JBR | 21 |
| UI | Compose BOM / Activity Compose / Lifecycle | 2026.12.00 / 1.13.0 / 2.11.1 |
| Navigation | Navigation Compose (type-safe routes) | 2.10.2 |
| DI | Hilt / Hilt Navigation Compose | 2.61 / 1.4.0 |
| Firebase | Firebase BoM (Auth, Firestore, Storage, Messaging, App Check: Play Integrity + debug) | 35.2.0 |
| Google services plugin | `com.google.gms.google-services` | 4.6.0 |
| Rule engine | `androidx.javascriptengine` | 1.1.1 |
| JSON | kotlinx.serialization JSON / coroutines | 1.13.0 / 1.11.0 |
| Local data | Room / DataStore Preferences | 2.8.5 / 1.3.0 |
| Background | WorkManager | 2.12.0 |
| Images | Coil 3 | 3.7.0 |
| Camera | CameraX (or the system camera intent; see §8) | 1.7.0 |
| Maps | None: OpenStreetMap raster tiles drawn in Compose (`ui/map/OsmMap.kt`, `MapTiles.kt`), so no new library or permission | — |
| App lock | AndroidX Biometric | 1.4.0 |
| Tests | JUnit 4 / AndroidX Test runner / ext-junit / Espresso | 4.13.2 / 1.7.0 / 1.3.0 / 3.7.0 |
| Static checks | Android Lint + detekt | 1.23.8 |

All versions live in one `gradle/libs.versions.toml`. Dependabot proposes updates weekly; each is its own PR.

## 3. Modules [Recommended]

Few modules to start with, so the owner's Android Studio stays simple. Split later only if build times demand it.

```
project-planner-android/
├─ app/                  Compose UI, navigation, screens, ViewModels, DI wiring, the theme
├─ core/rulebook/        RulebookEngine (JavaScriptSandbox gateway), pack verification, typed wrappers
│    └─ src/main/assets/canonical/   ← mirror only (synced, never edited)
├─ core/data/            Firebase repositories per collection, listeners, write paths, the offline outbox (Room)
├─ core/platform/        Push, notifications, uploads/image pipeline, PDF/XLSX writers, maps, app lock, error reporter
├─ scripts/sync-rulebook-from-web.sh
├─ docs/RULEBOOK.md      ← mirror only
└─ .github/              CI, PR template, dependabot
```

**Dependency rule:** `app` → `core/*`; `core/data` → `core/rulebook`; `core/platform` → `core/rulebook`. Nothing in `core/rulebook` knows about Firebase or screens.

## 4. The rule engine gateway (`RulebookEngine`), the heart of the app

**What it does:**
1. **Starts once, in the background, at app launch.** Warm-up takes about 0.6–0.7 s on the emulator [Certain]. Screens wait on a `ready` state and show a short loading state; there is never a fallback number.
2. **Checks the pack before loading**, while the phone connects to WebView (side by side since 27 Dec; nothing is loaded unless the check passed). The script's sha256 must equal the `.sha256` file and the manifest's `bundleSha256`. Then, inside the engine, `rulebookStamp()` must equal the mirrored `RULEBOOK.md` version and sha. On any mismatch the engine refuses to start and the app shows "Couldn't load the rules". [Recommended: stricter than iOS, which only checks in tests]
3. **One sandbox, one long-lived isolate**, created with a heap limit.
4. **Calls work like iOS `callJSON`:** a JSON array goes in, JSON text comes out, built as `ProjectPlannerCanonical[fn].apply(null, args)`. [Certain: same as iOS]
5. **`suspend` functions.** Every call is asynchronous, with a per-call timeout. Trips to the isolate go one at a time, in the order asked (`RuleTurns`), and a trip's time starts when its turn comes, so a slow page never costs another page its answer.
6. **Batching is built in.** `engine.batch { … }` sends many calls in one evaluation (0.2 ms per call against about 1.2 ms one at a time) [Certain]. A screen asks for everything it needs in one batch.
7. **Recovery.** If the sandbox or isolate dies (an out-of-memory error kills the whole sandbox [Certain]): reconnect (up to three tries, 1 and 3 seconds apart, since 27 Dec), reload, retry the call **once**. If it still fails, the call returns "no answer" and the screen shows "Couldn't load the rules — try again", and tries again once on each return to the app. **Never a guessed value.**
8. **A small result cache** for pure functions, keyed by function name + sha256 of the arguments, like iOS's 64-entry memo, and limited in size (2,000 answers or 500,000 characters since 26 Dec: My Schedule alone asks more than 64).
9. **Dates are passed exactly as each iOS wrapper passes them:**
   - ISO-8601 UTC text for moments;
   - `YYYY-MM-DD` for days;
   - epoch milliseconds where iOS uses them;
   - the organisation's IANA time zone as an explicit argument, from `organizationTimeZone(countryCode)`;
   - **never** `ZoneId.systemDefault()` for a business date. A CI check flags it, like web's `check-second-calculators`.

**Typed wrappers:**
- **Now:** hand-written wrappers per feature slice, for only the functions that slice uses. Kotlin `@Serializable` data classes for inputs and outputs, modelled on the matching iOS wrapper (`Core/Rulebook+*.swift`).
- **Later (P11, new proposal):** web emits a small machine-readable signature file next to the manifest (`canonical-signatures.json`: each export's parameter and return types, generated from the TypeScript). Android then generates its wrappers from it at build time. This would remove hand-written wrappers across 2,510 exports. A web change, so a proposal only.

**Tests:**
- **Instrumented, on an emulator:** RulebookParity (pack checks), the 482-case parity fixture, the cross-platform contract, the time-zone suite (the 421 probes from Phase 2, with Node answers regenerated on every sync), and engine-death recovery.
- **Fast JVM tests** use a fake engine for plumbing only, never as proof of a rule.

## 5. Data layer (Firebase)

- **Firestore:** persistent offline cache on (the default). App Check: **Play Integrity** on devices, the **debug provider** on the emulator. Enforcement is currently "Monitoring", so nothing is blocked [Certain].
- **Live screens hold listeners.**
  - Every screen in `LIVE_COLLECTIONS` (read from the engine, not hard-coded) holds a snapshot listener while open.
  - Listeners are scoped to the open organisation and removed on organisation switch or sign-out.
  - Repositories expose `Flow`s.
- **Readers:** every document goes through its rulebook reader (`parseBookingDocument`, `parseUserDocument`, …). There is no Kotlin parser of business fields. Firestore `Timestamp`s become `{seconds, nanoseconds}` before going to the engine (the shape the contract uses).
- **Writers:**
  - Partial updates only, built by the rulebook writers (`documentWriteFields`, `bookingUpdateWriteFields`, `jobWriteFields`, …).
  - Plus `writeMetadataFields(uid, 'android')` and a server timestamp.
  - Gated by `syncWriteAllowed(trigger)`.
  - Never a whole-document set.
- **Organisation context:**
  - `chooseSessionOrganization` and `sessionMembershipIds` decide the open company.
  - The device remembers the last one under the key `cached_organizationId`, the same name as iOS.
  - Every cache, Room row and DataStore key includes the organisation id.
- **Pay data:**
  - Read plans come from `payProfileReadPlan` and `rateHistoryQueryPlan`, and visibility from `canViewPersonPay`.
  - The `privatePay`, `enforcedReads` and other switches are read from `platformConfig/app` on launch and on return to the foreground.
- **Web routes and functions used, the same way iOS uses them:**
  - `POST https://projectplanner.us/api/account/delete` (bare host, no redirects);
  - `/api/compliance/share-links` (+ `/revoke`);
  - the `sendEmail` Cloud Function with a Bearer token and the `X-Firebase-AppCheck` header;
  - `api.postcodes.io`, `date.nager.at` (bank holidays, cached for offline) and OSM tiles.

## 6. Offline design (rulebook §2)

- **One outbox in Room**, one row per queued action:
  - id, organisation id, user id, action id from `OFFLINE_ACTIONS`, payload JSON, baseline fingerprint, created time, attempts, last error.
- **What can be queued:**
  - only actions where `offlineAvailability(id) == 'allowedOffline'`: create/edit/delete booking, Replace, leave request, own profile fields, own notification toggles, toolbox-talk signing, and site audit (once P10 lands);
  - everything else is disabled offline with `OFFLINE_ONLINE_ONLY_MESSAGE`;
  - Daily Overview, warnings, weekly report and My Schedule show cached data with `offlineLastUpdatedLabel`.
- **Replay:**
  - **When:** WorkManager runs it when the network returns, and the app also runs it on foreground.
  - **Order:** in sequence. A row from another account or organisation is dropped.
  - **Deletes and Replace:** one Firestore transaction that reads the live booking and its tombstone, then asks `offlineDeleteReplayDecision` or `offlineReplaceReplayDecision`.
  - **Refusals:** mapped with the `…RefusalDecision` functions.
  - **Giving up:** after 5 attempts, Retry or Discard, as iOS does.
- **"Not synced":**
  - a local notification plus a screen, built from `offlineSyncResultRows` / `offlineSyncResultNotificationText`;
  - never written to Firestore.
- **Site audits:**
  - the audit and its photos are kept on disk until saved (§29);
  - photos upload 3 at a time, with a 60 s stall timeout;
  - Retry and Discard.
- **Sign-out:** a chosen sign-out warns about unsent items and offers to sync first. Then it clears the outbox, caches and drafts; a forced sign-out keeps them, as iOS does.

## 7. Push and notifications

- **FCM token:**
  - written only to the signed-in user's own `users/{uid}.pushTokens`, plus `pushTokenUpdatedAt`, in a transaction;
  - removed on sign-out within a 5 s bounded wait (`signOutRemovingPushToken` pattern).
- **Android 13+:** ask for the notification permission at a sensible moment, not at first launch.
- **Channels:** one per family (Bookings, Leave, Timesheets, Materials, Health & safety, General, Not synced). Channel ids are agreed with web for **P5** (the `android` block in the push send).
- **Tapping a notification:** `notificationDestination(type, relatedId, dayKey, catalogue, role, deepLinkUserId)` returns the destination, which maps to a type-safe navigation route. It's the same table iOS uses.
- **Local notifications:** "Not synced", material cut-off, qualification expiry (3 months, 1 month, 1 week and 1 day before, at 09:00), "You've been booked", and deadline reminders (the iOS-only scheduled kinds, which apply to mobile).

## 8. Platform features

| Feature | Android approach |
|---|---|
| Camera / photos / files | System Photo Picker; the camera through `TakePicture`, or CameraX where iOS has its own camera screen; Storage Access Framework for files. **No storage permission.** |
| Upload pipeline | `uploadAllowed` (type, size, magic bytes) → redraw photos (strip EXIF/GPS, at most 2560 px; 1280 px JPEG for audits and claims; JPEG on white) → upload with the returned content type |
| PDFs | Generated with `android.graphics.pdf.PdfDocument`, drawing the rulebook's layouts (`siteAuditReportLayout`, `timesheetInvoiceRows`, …). Viewed with `PdfRenderer`. Signatures drawn on a Compose Canvas, **printed only, never stored** [Owner] |
| Excel export | Port the small iOS XLSX writer (a file format, not a rule) |
| Maps | Tiles of `tile.openstreetmap.org` drawn in Compose. Follows the OSM tile policy: a User-Agent, only the tiles in view, two at a time, kept as the server says, attribution shown. Address → point is the rulebook's (`siteMapPlacement`): the pin, coordinates, else postcodes.io |
| Calendar | Calendar insert intent (no calendar permission) |
| Share / zip | Android share sheet; zip in the app cache, cleaned up after |
| App lock | BiometricPrompt with the device-credential fallback; a 30-minute grace period; a privacy cover when the app is backgrounded (`FLAG_SECURE` on the cover); stored per device only |
| Error reports | `clientErrorCreateFields`, at most 20 a day, message hash only; uncaught exceptions saved and sent on the next launch. **Needs P8** |
| Forced update | `appUpdateRequired({platform:'android', runningBuild: versionCode}, platformConfig/app)` on launch and on return to the foreground → blocking screen with a Play Store button. **Needs P1** |
| Unsupported phone | If `JavaScriptSandbox.isSupported()` is false: a blocking screen, "This phone needs Android System WebView updated", with a Play Store button |

## 9. Theme

- **iOS is the visual parity target** [Recommended]:
  - colours from iOS `PPDesign/PPTheme.swift` (navy `#0E1A2E`, glow `#4B87FF`, warning amber `#FFB547`, hi-vis `#FFD43B`, danger `#D93A3F` (dark `#FF6369`), leave `#9A5B27`, …);
  - checked against web `docs/DESIGN_TOKENS.md` for shared meanings (danger, amber, blue);
  - built as a Material 3 colour scheme in light and dark.
- **Contrast** at least 4.5:1 in both modes.
- **Touch targets** of 48 dp.
- **Text** follows the system font size.
- **TalkBack labels** on every control.
- **Navigation:** a custom bottom bar plus a "More" sheet, the same structure as iOS `ContentView` and `MainMenuCatalog`. Menu visibility comes from the rulebook's permission functions.

## 10. Security

- **Network:** HTTPS only. The network security config allows cleartext only to the emulator's Firebase emulator host, in debug builds.
- **Logs:** release builds strip debug logging; no personal data in logs.
- **Release shrinking:** R8. No keep rules needed (wave 8 slice 1): the engine bridge passes text, kotlinx.serialization and the libraries ship their own rules; `app/proguard-rules.pro` says why. CI builds release and `releaseCheck` on every PR.
- **Secrets:** nothing secret in the repo. The keystore and passwords stay out of git; Play App Signing holds the release key.
- **Sign-out:** clears every organisation-scoped cache, listener, Room table and DataStore key.

## 11. Repository, CI and the sync

- **`scripts/sync-rulebook-from-web.sh`:** adapted from iOS. It copies the same 7 files byte for byte (from `../project-planner-web` if present, else GitHub `main`) into `core/rulebook/src/main/assets/canonical/`, `docs/RULEBOOK.md` and the test fixtures folder.
  - It checks every sha against the manifest **and** adds the parity fixture check iOS lacks.
  - It writes only inside the Android repo.
  - Each sync is its own PR, "Sync rulebook x.y.z".
- **CI jobs**, named to match the other repos:
  - `build-and-test`: assemble, Lint, detekt, JVM tests;
  - `rulebook-parity`: emulator instrumented tests on API 36 (see §16 for why not API 29);
  - `mirror-intact`: sha checks, and a byte-for-byte comparison with the web commit that published the pack;
  - `legal-pack-intact`: the legal pack asset equals web main's terms, rebuilt with the sync script's transform (on main, daily, by hand, and on PRs that touch the pack or its scripts);
  - `web-drift`: "am I behind web?" — red on main, daily and by hand; on every PR a warning that stays green;
  - `gitleaks`;
  - `pr-body`: the checker copied from iOS, with an **Android** row in the factor table.
- **Also in the repo:** a PR template (4-factor) and `dependabot.yml` (Gradle + Actions, weekly).
- **Docs:** `CLAUDE.md`, `ANDROID_ARCHITECTURE.md`, `ANDROID_FEATURE_INVENTORY.md`, `ANDROID_PROGRESS.md`, `ANDROID_DECISIONS.md`, `ANDROID_FIREBASE_INTEGRATION.md`, `ANDROID_TESTING_PLAN.md`, `ANDROID_RELEASE_GUIDE.md` (a pointer to `docs/release/RELEASE_GUIDE.md` and `docs/release/PLAY_DATA_SAFETY.md`), `ANDROID_KNOWN_ISSUES.md`, `docs/HANDOVER.md`.

## 12. Test plan

1. **Rulebook parity on an emulator** (every PR and every sync): the pack checks, 482 cases, the contract, the time-zone suite, recovery.
2. **Unit tests** for ViewModels and repositories, with a fake engine for plumbing only.
3. **Firebase Emulator Suite:**
   - listeners;
   - writes equal the rulebook write fields;
   - the security rules refuse what they should for each level (super admin, admin, manager, operative, ghost);
   - outbox replay (create, edit, delete, Replace, refusals);
   - the **data-parity fixture** through Android's own merge code.
4. **Cross-app checks** with the test organisation: same day, same person → same figures on Android, iPhone and web. Daily Overview, timesheet totals, warnings and leave balances first, with screenshots as evidence.
5. **Compose UI and screenshot tests:** phone size, light and dark, largest font, TalkBack labels.
6. **Devices:** emulators at API 29 and the latest API, plus at least one real phone before any tester build.

## 13. Phase 4 plan (needs the owner's OK)

**One PR, "Android project skeleton", which adds:**
- the Gradle project and modules;
- the theme shell;
- `RulebookEngine` with its parity tests;
- the sync script with rulebook 1.113.3 (or the version P1, P8 and P10 bring);
- CI;
- the docs, with the Phase 1–3 reports copied in for good;
- `.gitignore` updated to commit `google-services.json`.

**First runnable milestone:**
1. sign-in;
2. choose an organisation;
3. the forced-update, lapsed and unsupported gates;
4. Home placeholder;
5. Settings showing "Rules x.y.z" from the engine;
6. Daily Overview for today, matching web and iPhone for the test organisation.

**Owner set-up steps in the Firebase console**, done by the owner (P6):
- add the Android app `us.projectplanner.android`;
- add the debug and release SHA-256 fingerprints (I'll give the exact commands);
- download `google-services.json`;
- enable Play Integrity in App Check;
- register the emulator's debug token.

## 14. Proposals outside this repo (see `WEB_BRIEFS_P2_P11.md`)

| # | Status |
|---|---|
| P1, P8, P10 | Being done now by a web session (PRs to come) |
| P2 Android hand-off + `android-mirror` CI | Brief ready |
| P3 "As Android writes it" contract samples | Brief ready; runs once Android writes |
| P4 SCREEN_MAP Android column | Brief ready |
| P5 FCM `android` block | Brief ready |
| P6 Firebase console steps | Owner steps in Phase 4 |
| P7 Rulebook wording ("both apps" → every app) | Brief ready |
| P9 Android row in the PR checkers (web + iOS) | Brief ready |
| **P11 (new)** Machine-readable signatures for generated wrappers | Brief ready; optional, later |

## 15. Risks still open

| Risk | Plan |
|---|---|
| Slow budget phones (Phase 2 was on an M4) | Measure on a real phone in Phase 4; batching and warm-up are already in the design |
| WebView 138 on frozen Android 8/9 phones | Avoided by minSdk 29 |
| OSM tile usage policy | Low volume (sites map only); attribution and User-Agent; switch to a hosted tile provider if usage grows |
| Hand-written wrappers drifting from iOS | Each wrapper names its iOS twin; the contract and parity tests run on every PR; P11 later |
| Rulebook releases outpacing Android | `web-drift` daily check; P1 `minimumAndroidBuild` before any pay or write change |

## 16. Changes made while building Phase 4 (8 Dec 2026)

| What | Planned | Built | Why |
|---|---|---|---|
| compileSdk | 36 | **37.2** (`release(37) { minorApiLevel = 2 }`) | Compose 1.13, Navigation 2.10 and Hilt Navigation 1.4 refuse to build against less. This is only the SDK the code compiles against; the phones it runs on are still minSdk 29. targetSdk was 36 until 12 Dec 2026 and is now 37 (branch `chore-target-sdk-37`; known issue #2 lists each Android 17 change checked). [Certain] |
| Hilt | 2.61 | 2.61 **plus** `kotlin-metadata-jvm` 2.5.0 on its processor path | Hilt 2.61 can't read Kotlin 2.5 class metadata on its own. Remove once a Hilt release reads it (docs/ANDROID_KNOWN_ISSUES.md). [Certain] |
| Modules | app, core/rulebook, core/data, core/platform | **app and core/rulebook only** | core/data and core/platform arrive with the first slice that needs them (Firebase sign-in), so no empty modules. |
| Engine threading | not specified | The engine does all its work on its own dispatcher (`Dispatchers.Default`) | Its timeouts must use real time whoever calls it. Found by the tests: under the test clock a 60-second wait passed instantly and left a half-made connection. [Certain] |
| Stamp check | `rulebookStamp()` vs the mirrored `RULEBOOK.md` | `rulebookStamp()` vs the manifest's `rulebookVersion` and `rulebookSha256`; the manifest vs `RULEBOOK.md` is checked by the sync script, `mirror-intact` and `MirrorIntactTest` | Same guarantee without putting the 1.2 MB rulebook text into the app. |
| Heap limit | 512 MB in the spike | 256 MB | Every parity, contract and time-zone test passes with it; the out-of-memory test still kills and recovers. Not yet measured on a budget phone. |
| CI emulator | API 29 and the latest | **API 36 only** (Google APIs image) | The API 29 emulator image ships a WebView too old for the engine, and CI can't update it without the Play Store. Real Android 10 phones update WebView from Play. API 29 is tested by hand on a real phone or a Play image instead. [Likely] |
| Firebase | in the skeleton | **next PR** | Needs `google-services.json`, which only the owner can download (P6 steps). |
