# Project Planner Android: Phase 1 audit report

**Date:** 8 Dec 2026.

**Sources read:** web `main` at `d58b80d` (rulebook **1.113.3**) and iOS `main` at `cd2d5aa` (rulebook mirror **1.111.2**). Both were fresh shallow clones in a scratch folder. Nothing in any repo was created, changed or committed.

**Confidence tags:** [Certain] means I saw it in the repo, with a file path. [Likely] means a strong inference. [Guessing] means I'm filling a gap.

---

## A. The facts in the master prompt that are wrong or incomplete

| # | Master prompt says | What the repos show | Tag |
|---|---|---|---|
| 1 | `AppUpdatePlatform` includes `'android'`, but there is no field for it | Partly true. The type is `'ios' \| 'web' \| 'android'` (`lib/canonical/platformConfig.ts:14`). But `appUpdateRequired` **always returns false for Android** (`platformConfig.ts:54-70`). Today an Android build can never be forced to update. Every "raise minimumIosBuild" step in the rulebook (about 10 rollouts, `docs/SECURITY_SWITCHES.md`) has no Android equivalent. P1 matters more than the prompt suggests. | [Certain] |
| 2 | Firestore rules accept `updatedFrom` / `deletedFrom` `'android'` | True: `firestore.rules:474`, `:1352`, `:1914`. **But** client error reports (`clientErrors`) only accept `platform` `web` or `ios` (`firestore.rules:2498`; rulebook §32 L914). An Android error report would be **refused**. This is a new proposal, **P8**. | [Certain] |
| 3 | iOS checks the script on load (implied by §2.3 point 4) | **iOS does not check the sha at runtime.** The checks run only in the sync script, `scripts/rulebook-guard.sh` and `RulebookParityTests` (`CanonicalBusinessEngine.swift:361-386`). An on-load check on Android would be an Android **addition**. I still recommend it: it is cheap, and it protects against a corrupted file in the app. | [Certain] |
| 4 | iOS calls `/api/account/delete` and `/api/compliance/...` | True (`Core/AccountDeletionClient.swift`, `Core/OrgComplianceShareClient.swift`). **Missing from the prompt:** iOS also calls the **`sendEmail` Cloud Function** over plain HTTPS (`https://us-central1-{project}.cloudfunctions.net/sendEmail`). It sends a Bearer ID token and an `X-Firebase-AppCheck` header, with templates `material_request`, `invite_setup`, `password_reset_link`, `timesheet_export` and `leave_cancelled`. iOS also loads map tiles from **OpenStreetMap**. Account delete deliberately calls the bare host `projectplanner.us`, because the `www.` redirect drops the token. | [Certain] |
| 5 | CoreLocation + MapKit: use Fused Location Provider; maps need an owner decision | iOS **never asks for the phone's location** (there is no `CLLocationManager`). CoreLocation is used only to turn addresses into map points. Maps are MapKit drawing **free OpenStreetMap tiles** (`Views/OrgSitesMapView.swift:728`). So Android needs **no location permission and no Google Maps key** to match iOS. A key-free map library on OSM tiles is the like-for-like choice. | [Certain] |
| 6 | PDFKit: viewing vs generating? | **Both.** iOS *generates* five PDFs itself: timesheet/invoice, toolbox talk / H&S, site audit report (the layout comes from the rulebook's `siteAuditReportLayout`), overtime report, and PAYE claim report (which merges evidence PDFs). It *views* PDFs with PDFKit. Android will need on-device PDF generation (`android.graphics.pdf.PdfDocument`). | [Certain] |
| 7 | Not in the prompt | iOS also writes **Excel files** (weekly report export, variations workbook) and adds bookings to the **phone calendar** (EventKit, plus Google/Outlook links). Android needs equivalents. | [Certain] |
| 8 | Check whether the web's second sign-in step applies to apps | **It does not.** The emailed code and passkeys are a web page gate (OWNER_DECISIONS:27; SCREEN_MAP marks them web only). The API routes and Firestore don't check it. iOS signs in with email + password only, through `FirebaseBackend.signIn`. `SimpleAuthManager.swift` is an old fake used only in SwiftUI previews. Android copies the iOS path: email/password, reset, change password, change email with verification. There is **no sign-up in the app**; invitees set their password on the website. | [Certain] |
| 9 | Biometric app lock "if iOS has one (check)" | It has one. `Core/AppLockService.swift`: optional Face ID / Touch ID with passcode fallback, a 30-minute grace period, a privacy cover when the app goes to the background, and an offer after sign-in. It is stored per device and never in Firestore. Android uses BiometricPrompt. | [Certain] |
| 10 | iOS offline files `DataPersistenceManager.swift` | That file is **not** the offline queue; it is a save-and-retry helper. The real queue is `Core/OfflineOutboxStore.swift`, stored in UserDefaults and replayed by `OfflineSyncCoordinator`. It gives up after 5 attempts, then offers Retry or Discard. | [Certain] |
| 11 | Offline = the §2 rule set | **CORRECTED 8 Dec — see WEB_BRIEFS P10: iOS disables materials/deadlines offline and only keeps a read-only task list; only site audits are kept and sent later (§29).** Original text: **Discrepancy found.** The iOS queue also stores material items, material order sends and deadlines, and has offline stores for site audits and tasks. None of these are in the rulebook's `OFFLINE_ACTIONS` (`lib/canonical/offlinePolicy.ts:28-75`), and an action not on that list counts as **online only**. Either iOS goes beyond the rulebook, or the rulebook is missing rows. Android must not copy this until the owner decides (question 14). | [Likely] — I saw the queue's operation names but didn't trace every call |
| 12 | Push: only `apns` is set in the send | True (`functions/index.js:179-195`). FCM still delivers to Android, but with no channel or priority, and no unread count on the app icon. P5 stands. | [Certain] |
| 13 | Rulebook mostly says "iOS and Android" | It says so only in **§2 offline**. About 60 other places say "both apps" or "web and iOS", or name iOS-only things (minimum build, the contract samples, the clientErrors platform, local notifications). P7 is a bigger wording job than the prompt suggests. | [Certain] |
| 14 | iOS mirror at 1.111.2 | Confirmed. iOS is **two versions behind** web 1.113.3. Android should start from web `main` (1.113.3). | [Certain] |
| 15 | Seven files synced | Confirmed: `ios/scripts/sync-rulebook-from-web.sh:18-26`. The script checks every file against the manifest before copying, **except** `parity-fixture.json`, which is not checked. | [Certain] |
| 16 | CI job names | Confirmed. Web: `build-and-test`, `rulebook-check`, `gitleaks` (plus `ios-mirror`, `rules-*`, `pr-body`). iOS: `parity-tests`, `mirror-intact`, `gitleaks` (plus `web-drift`, `pr-body`). Android should also copy **`web-drift`**, the daily "am I behind web?" check. | [Certain] |
| 17 | 3-factor table in PRs | The PR checker in both repos *requires* rows named Web, iOS and Shared rule (`scripts/check-pr-body.mjs:17-31`). An Android row is fine in the Android repo. Requiring it in web/iOS PRs needs a change there: proposal **P9**. | [Certain] |
| 18 | Android repo ruleset, public/private | The repo is **public**. "Protect Main" is active: no deletion, no force push, PR required with 0 approvals, admin bypass, no status checks yet. Secret scanning and push protection are **on**. So question 11 is answered. | [Certain] |
| 19 | `google-services.json` decision | The Android repo's `.gitignore` currently **excludes** it. iOS commits its `GoogleService-Info.plist`. | [Certain] |
| 20 | Not in the prompt | `~/Developer/android-app` exists on your Mac. It is an **Expo / React Native starter**, not a git repo. It isn't part of this plan. I left it alone. | [Certain] |

---

## B. How iOS runs the rulebook (the pattern Android copies)

1. **Loading.** One shared JavaScriptCore context reads `canonical-business.js` once and evaluates it. No helpers are injected. [Certain]
2. **Calling.** Every call is built as a **string of JavaScript** and evaluated. Arguments go in as a JSON array; the result comes back as a JSON **string**:
   `(function(){var f=ProjectPlannerCanonical[NAME];…return JSON.stringify(f.apply(null, ARGS_JSON))})()`.
   This suits Android well, because JavaScriptSandbox only returns strings. [Certain]
3. **Dates.** There is no single convention. Android must copy each wrapper's choice:
   - moments in time as ISO text in UTC (`2026-12-08T09:00:00Z`);
   - days as `YYYY-MM-DD`;
   - sometimes epoch milliseconds (e.g. `hasAccess(billing, nowMs)`);
   - the **organisation's time zone passed explicitly** as text (e.g. `Europe/London`), obtained from the rulebook's own `organizationTimeZone(country)`;
   - never the phone's time zone.
   [Certain]
4. **Refuse rather than guess.** Every wrapper returns "no answer" when anything fails, and the screen does not invent a value. [Certain]
5. **Size.** About 212 wrappers in the engine file, plus 95 extension files (`Core/Rulebook+*.swift`). The manifest lists **2,510 exported functions**. [Certain]
6. **Speed.** Calls are synchronous behind one lock, with two small caches (512 entries and 64 entries). The 64-entry one exists because timesheets were slow. On Android every call is asynchronous and crosses into another process, so **batching calls per screen is essential**. [Certain] / [Likely]
7. **What the script needs from the engine.**
   - `Intl.DateTimeFormat` with time zones (9 places).
   - `localeCompare` with locale options (76 places).
   - Compiled for ES2020.
   - **No** Promises, async, timers, `crypto` or console.
   - Size: **1.87 MB**.

   This confirms: no QuickJS (it has no time-zone support). It also means JavaScriptSandbox will need its "large input" feature (or `provideNamedData`) to load a script this size. The Phase 2 spike must measure this. [Certain] / [Likely]
8. **Parity tests.** iOS uses four test files:
   - `RulebookParityTests`: checks the sha values and the version stamp.
   - `CanonicalParityFixtureTests`: **482 cases**, compared as JSON with sorted keys.
   - `CrossPlatformContractTests`: readers and writers.
   - `DataParityFixtureTests`: this one feeds raw Firestore documents through iOS's **own store and merge code**. Android's version can only pass once Android's data layer exists (Phase 5), not in the Phase 2 spike.

   [Certain]

---

## C. Firestore collections iOS uses

**Top level:**
- `users/{uid}`, `users/{uid}/orgMemberships/{orgId}`, `users/{uid}/private/taxIds`
- `organizations/{orgId}`
- `invitations`
- `platformConfig/app` and the toolbox-talk libraries
- `clientErrors`

**Under `organizations/{orgId}/`:**

| Area | Collections |
|---|---|
| People | `userEmails`, `operatives`, `managers`, `memberNames`, `memberLineManagers`, `deletedPeople`, `operativeDayRateHistory`, `operativeProfiles`, `payProfiles` |
| Contacts | `clients`, `subcontractors`, `materialContacts` |
| Bookings | `bookings`, `managerSiteBookings`, `subcontractorBookings`, `deletedBookings` (tombstones), `acceptedBookingClashes`, `warningResolutions`, `dismissedWarnings` |
| Jobs | `projects`, `smallWorks`, `tasks`, `notifications` (read only where `userId` == me) |
| Leave | `holidayBookings`, `annualLeaveAdjustments` |
| Materials | `materials`, `materialSendRecords`, `materialCatalogue`, `wholesalers` |
| Audits and variations | `siteAudits`, `personalSiteAudits`, `variations`, `variationTrackers` |
| Qualifications | `skills`, `qualifications` |
| Overtime and PAYE | `overtimeRequests`, `overtimeReviews`, `overtimeReports`, `priceWorkItems`, `expenseItems`, `payeClaimReports`, `payeClaimReviews` |
| Compliance and reports | `orgCompliance/documents`, `reportChecks`, `fileReports` |
| Settings documents | `settings/timesheet_{uid}_{periodStart}`, `settings/healthSafety_…`, `settings/deadlines_…`, `settings/deadlineAssignments`, `settings/jobTypes`, `settings/variationTrades`, `settings/tradeTypeInventory`, `settings/variationItem_…` |

The master list of live collections is the rulebook's own `LIVE_COLLECTIONS`, so Android reads it from the script. [Certain]

## D. Web and network calls iOS makes

| Call | Purpose | Auth |
|---|---|---|
| `POST https://projectplanner.us/api/account/delete` | Delete my account | Bearer ID token + password in body |
| `POST/GET https://projectplanner.us/api/compliance/share-links`, `…/revoke` | Insurance share links (admin) | Bearer ID token |
| `https://us-central1-project-planner-f986c.cloudfunctions.net/sendEmail` | Emails (5 templates) | Bearer + App Check header |
| `https://api.postcodes.io/postcodes` | Postcode → map point | none |
| `https://date.nager.at/api/v3/PublicHolidays/{year}/{country}` | Bank holidays (cached for offline) | none |
| `https://tile.openstreetmap.org/{z}/{x}/{y}.png` | Map tiles | none |
| Storage download URLs | Photos, PDFs, attachments | Firebase |
| `projectplanner.us/privacy`, `/terms`, `/processors` | Legal links | — |

The web has 69 API routes in total. The ones that accept a Bearer ID token (so an app could call them) are listed in the agent notes. iOS uses only the three above. [Certain]

## E. iOS device features in use

| Feature | Used for | Android equivalent [Recommended] |
|---|---|---|
| Camera + photo picker | Site audits, task photos, variations, profile photo, claim evidence | CameraX or the system camera + Photo Picker |
| Files | Uploads (PDF, images), CSV catalogue import | Storage Access Framework |
| PDF generation (5 reports) + PDF viewing | See section A, row 6 | `PdfDocument` + `PdfRenderer` |
| PencilKit signature pads | Timesheet signing, toolbox talk signing | Compose Canvas |
| QuickLook | Task attachments | Intent viewer / in-app |
| Maps (MapKit + OSM tiles), address lookup | Sites map, pin picker | Key-free OSM map library + Android Geocoder / postcodes.io |
| EventKit | Add booking to phone calendar | Calendar insert intent |
| Excel (XLSX) writer | Weekly report, variations workbook | Port the writer (not a rule) |
| Face ID / Touch ID app lock | Optional lock | BiometricPrompt |
| Push (FCM via APNs) + local notifications | Inbox push, "Not synced", material cut-off, qualification expiry, "You've been booked", deadline reminders | FCM + NotificationManager channels + Android 13 permission |
| App Check: App Attest | Every Firebase call | Play Integrity (debug provider on the emulator) |
| Network monitor | Offline banner, replay trigger | ConnectivityManager |
| SHA-256 (CryptoKit) | Error message hash, dedupe keys, cache keys | `MessageDigest` |
| Share sheet, zip of files | Export, share | Android share sheet |
| **Not used** | StoreKit / in-app purchase, phone location | — |

---

## F. Proposals for the owner (changes outside the Android repo)

None of these will be done by me. Each would be done in a web session.

| # | Where | What | Why | Urgency |
|---|---|---|---|---|
| P1 | web `platformConfig.ts`, rulebook §18 | Add `minimumAndroidBuild` (the Android version code) and an `'android'` branch in `appUpdateRequired` | Today Android is never blocked (section A, row 1) | **Before the first tester build** |
| P2 | web `scripts/rulebook-sync.mjs`, `build-canonical-bundle.mjs`, `rulebook.yml` | An Android hand-off (`docs/android-handoff/LATEST.md`) and an `android-mirror` CI job. **The scripts must not write into the Android folder**: `build-canonical-bundle.mjs:21-35` already writes into `../project-planner-ios`. | Keeps three platforms in step without repeating the iOS-overwrite accident | Before Phase 4 |
| P3 | web `cross-platform-contract.json` | "As Android writes it" samples | Proves Android's writes match | Once Android writes |
| P4 | web `SCREEN_MAP.md` (105 rows), `OWNER_DECISIONS.md` | Android column; Android decisions | One register | Phase 3 |
| P5 | web `functions/index.js` | `android:` block (channel id, priority, unread count) | Tidy Android notifications | Before push slice |
| P6 | Firebase console | Android app, SHA fingerprints, Play Integrity, debug tokens | Owner's account | Phase 4 |
| P7 | Rulebook wording | About 60 "both apps" / "web and iOS" lines; the minimum-build steps; the contract samples | Rules must name Android | Gradual |
| **P8 (new)** | web `firestore.rules:2498`, `lib/canonical/clientErrors.ts`, rulebook §32 | Allow `platform: 'android'` in `clientErrors` | Android error reports are refused today | Before the first tester build |
| **P9 (new)** | web + iOS `check-pr-body.mjs` and PR templates | Optional: an Android row in the factor table | Your 4-factor rule, enforced | Optional |
| **P10 (new)** | Rulebook §2 / iOS | Decide whether material, deadline, task and site-audit offline queueing (iOS has it) belongs in `OFFLINE_ACTIONS` | Section A, row 11 | Before the offline slice |

---

## G. What I did NOT check

- I did not run anything: no tests, no build, no emulator, no Firebase. Every finding comes from reading files.
- The rulebook is 1.16 MB. I read sections §1–§34 and the deploy notes in full through parallel readers, and searched the changelog by keyword rather than reading all of it.
- `OWNER_DECISIONS.md` (440 KB) and `CANONICAL_ARCHITECTURE.md` (199 KB) were searched for Android and mobile topics, not read line by line.
- I did not see the Firebase console, so whether App Check enforcement is on is unknown. In code, the web's App Check check on the auth gate is **off** (`lib/security/verifyAppCheckToken.ts:25-27`).
- I did not open the iOS app or the website to compare behaviour.
- In the iOS screen inventory, the rulebook functions per screen come from searching the code. Treat them as indicative, not complete.
- Whether a drawn signature is stored, or only printed on the PDF, is not settled (the rulebook says timesheet signatures are timestamps). I'll check it in Phase 3.
