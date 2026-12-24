# Google Play Data safety answers (Android)

**Written:** 11 Dec 2026, wave 8 slice 4 (`docs/reports/WAVE8_PLAN.md`, "Data safety" and O5). **Code read:** Android `main` 47fba36. **Cross-checked with:** iOS `Project Planner/PrivacyInfo.xcprivacy` (iOS e08f711) and web `lib/legal/processors.ts` (web d0cb6ea). Read only; nothing was changed in either repo.

**Owner decision:** Q118 is answered "as recommended" (owner, 11 Dec: "carry on working"). So we declare the iPhone's list, plus files and documents, financial info, device ids, and diagnostics once P8 ships. Nothing is shared and nothing is used for ads or tracking. P146 asks the iPhone to add diagnostics and financial info to its own list.

**How to use this page:** O5 in `docs/release/RELEASE_GUIDE.md` tells you where to click. This page tells you what to answer. Every answer gives its evidence and a tag: [Certain] means the code shows it, [Likely] means the code shows it but how Play counts it is our reading of Play's definitions, and [Guessing] means we can't see it in our code. The [Guessing] answers are collected at the end.

**This page is final only after** P8 (diagnostics), P144 (the public deletion page and what deletion keeps) and P146 (one shared list for both stores) land. Each of those changes one answer below, and the answer says which.

## 1. Data collection and security (the first page of the form)

| # | Play's question | Answer | Evidence | Tag |
|---|---|---|---|---|
| 1.1 | Does your app collect or share any of the required user data types? | **Yes** | Sign-in with email and password (`core/data/.../AuthRepository.kt` :60); writes to Firestore through `FirestoreWriter`; uploads to Firebase Storage (`core/data/.../StorageUpload.kt` :155) | [Certain] |
| 1.2 | Is all of the user data collected by your app encrypted in transit? | **Yes** | Firebase Auth, Firestore, Storage and Messaging talk to Google over HTTPS. The app's own calls are HTTPS too: account deletion (`core/data/.../FirebaseAccountDeletionBackend.kt` :101) and bank holidays (`core/data/.../BankHolidays.kt` :89). Clear-text traffic is never switched on in the app (only in the test manifest, `core/data/src/androidTest/AndroidManifest.xml` :8), and with `targetSdk = 37` (`app/build.gradle.kts` :59) Android blocks it by default | [Certain] |
| 1.3 | Which account creation methods does your app support? | **Username and password**, and **Other** ("an invitation from your company"), as the plan's O5 step 2 says. **But check Play's wording first:** the answer may be "My app does not allow users to create an account" | The Android app only signs in (`AuthRepository.kt` :60) and resets passwords (:72). It has no sign-up and no invite acceptance (no `createUserWithEmailAndPassword` in `app/src/main` or `core/data/src/main`): accounts start from a company's invitation on the web. This answer also decides whether Play asks for a deletion URL (1.4) | [Guessing] which choice Play expects for an app that only signs in |
| 1.4 | Delete account URL | **The P144 page**, once web has built it. [Likely] Play's deletion URL must name the app, show the steps to ask for deletion, and say what data is deleted and what is kept, and for how long. The privacy policy (`https://www.projectplanner.us/privacy`) only says to email, so it probably doesn't meet that. Fill the form in once P144 is live, if Play lets internal testing start without it ([Guessing]: check Play's help first); otherwise use the privacy page and expect a refusal (Q122). `/api/account/delete` is an API the apps call, not a page, so it is never the deletion URL | In the app: Settings › Delete my account (`app/.../ui/settings/DeleteMyAccountScreen.kt`, calling web's `/api/account/delete`, `FirebaseAccountDeletionBackend.kt` :101). On the web: deletion is inside signed-in Settings only, and the privacy policy says to email (web `lib/legal/customerLegalPack.ts` :409). | [Certain] for in-app; [Likely] for what Play wants from the URL |
| 1.5 | Do you provide a way for users to request that some or all of their data is deleted, without deleting their account? | **No** (recommended until P144's statement says otherwise) | People can clear their own phone number and VAT / UTR numbers (`core/data/.../OwnAccountWriter.kt` :91, :129, "Blank values clear"), but there is no request process for other data. Answering Yes promises one. | [Guessing] |
| 1.6 | Does your app use an advertising ID? (App content › Advertising ID, a separate form) | **No** | No ad or analytics library in `gradle/libs.versions.toml`; slice 1's manifest check fails the build if `com.google.android.gms.permission.AD_ID` appears, and it is absent from the merged release manifest | [Certain] |

## 2. Data types, one by one

For every type marked **Collected**, answer the follow-up questions the same way unless the row says otherwise:

- **Collected:** yes. **Shared:** no. Our only recipients are Google Firebase (our processor) and the web app's own server, and Play does not count a service provider that processes data for us as "sharing" [Likely, Play's definition of sharing]. Web lists the same processors (`lib/legal/processors.ts` :19–33).
- **Processed ephemerally:** no. It is stored in Firestore or Storage. [Certain]
- **Required or optional:** as the row says.
- **Purpose:** **App functionality** only. Not Analytics, not Advertising, not Personalisation, not Fraud prevention. (Plan O5 step 3: "App functionality" only, even for diagnostics.)

Each row also says whether it matches the iPhone's privacy manifest. The iPhone declares six types, all linked to the person, none for tracking, all for app functionality: Name, Email address, Phone number, Photos or videos, User ID and Other user content (`PrivacyInfo.xcprivacy` :11–82).

### Location

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Approximate location | **Not collected** | No location permission: the only permissions in our manifests are `POST_NOTIFICATIONS` (`app/src/main/AndroidManifest.xml` :8) and `ACCESS_NETWORK_STATE` (`core/data/src/main/AndroidManifest.xml` :5). No `LocationManager` or fused-location call in `app/src/main` or `core/data/src/main` (grep). | [Certain] | Yes (iOS declares no location) |
| Precise location | **Collected, optional, App functionality** (until P92 or a HEIC refusal lands; then **Not collected**) | A **HEIC / HEIF** photo is uploaded with whatever location tags it carries. `stripPhotoLocation` returns `NotRewritable` for any type other than JPEG, PNG or WebP (`app/.../ui/pay/claims/PhotoLocation.kt` :50) and leaves the file as it is (:11–15); the callers refuse only `Failed` (for example `ui/subcontractors/SubcontractorDocumentsController.kt` :128). A HEIC can be picked through claims "Add file" (`image/*`, `ui/pay/ClaimsScreens.kt` :579), the Insurance & accreditations picker (`image/heic`, `image/heif`, `ui/compliance/InsuranceAccreditationsScreen.kt` :319) and the sub contractor documents picker (`image/*`, `ui/subcontractors/SubcontractorDocumentsSection.kt` :207). JPEG, PNG and WebP have every EXIF `GPS…` tag removed, or are refused (`PhotoLocation.kt` :45–59), in claims (`ui/pay/PayViewModel.kt` :103), site audits (`ui/site/PersonalSiteAuditCreateScreens.kt` :118), Insurance & accreditations (`InsuranceAccreditationsScreen.kt` :149) and sub contractor documents. The app never asks for, reads or uses the phone's location. A job's map pin is a business address, and the site audit's "location" box (`PersonalSiteAuditCreateScreens.kt` :297) is text the person types, counted under user content | [Certain] that a HEIC keeps its tags; [Likely] that Play counts location inside an uploaded photo | **No.** iOS and web redraw every photo, which drops the location, and iOS declares no location. Known issues #71 (3), #75 (8), #76 (1); P92 |

**Why "Collected" for now** [Likely]: Play asks what data leaves the phone, not what the app uses. A HEIC photo with GPS tags sends the place it was taken. Once P92 (photos redrawn as on iOS) or a HEIC refusal on Android lands, change this to **Not collected** in its own PR.

### Personal info

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Name | **Collected, required** | Names are shown and stored on bookings, claims and reports. For example, a claim stores the person's roster name or email (known issue #71 (1)). Accounts carry the name the company entered. | [Certain] | Yes (`PrivacyInfo.xcprivacy` :13) |
| Email address | **Collected, required** | Sign-in (`AuthRepository.kt` :60), password reset (:72) and deletion's password check (`FirebaseAccountDeletionBackend.kt` :28, :95) | [Certain] | Yes (:25) |
| User IDs | **Collected, required** | The Firebase Auth uid is on every write (`writeMetadataFields(uid, 'android')`, AGENTS.md "Rule 0") and in the user's own document path (`OwnAccountWriter.kt`) | [Certain] | Yes (:61) |
| Address | **Not collected** | No home address is written. The addresses in the app belong to jobs and wholesalers, which are business details (`ui/materials/MaterialsViewModels.kt` :469; `ui/job/JobDetailScreen.kt` :361) | [Likely] | Yes (iOS declares none) |
| Phone number | **Collected, optional** | My Profile's mobile number (`ui/profile/MyProfileScreen.kt` :177 → `OwnAccountWriter.saveMobileNumber`, :91, through `userProfileWriteFields`) | [Certain] | Yes (:37) |
| Race and ethnicity, Political or religious beliefs, Sexual orientation | **Not collected** | No such field in the app | [Certain] | Yes |
| Other info | **Not collected** | Qualifications and certificates are uploaded as documents (Files and docs, below). The terms say no dates of birth are collected (web `customerLegalPack.ts` :60) | [Likely] | Yes |

### Financial info

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| User payment info | **Not collected** | No card or bank details. No Google Play Billing (`docs/ANDROID_DECISIONS.md` :12). Web's Stripe billing is web only (`processors.ts` :56–60) | [Certain] | Yes |
| Purchase history | **Not collected** | No purchases in the app | [Certain] | Yes |
| Credit score | **Not collected** | None | [Certain] | Yes |
| Other financial info | **Collected, optional** | VAT and UTR numbers (`MyProfileScreen.kt` :197 → `OwnAccountWriter.saveBillingDetails`, :129, to `users/{uid}/private/taxIds`); PAYE price-work and expense claims with amounts (`core/data/.../PayeClaimEditor.kt` :106); a booking's overtime rate (`core/data/.../BookingEditor.kt` :237). Pay is shown only where `canViewPersonPay` allows | [Certain] that the app sends it; [Likely] that Play files it under "Other financial info" | **No.** The iOS manifest does not declare financial info, although iOS saves the same VAT / UTR fields. **P146** |

### Health and fitness

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Health info, Fitness info | **Not collected** | No health fields. No "sick" or "medical" leave type in `docs/RULEBOOK.md` or the app's code (grep) | [Certain] | Yes |

### Messages

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Emails | **Not collected** | The app never sends email. "Email" on a wholesaler opens the phone's mail app (`ui/materials/WholesalersScreens.kt` :282–288) | [Certain] | Yes |
| SMS or MMS | **Not collected** | None. "Send via WhatsApp" hands text to WhatsApp, which the person sends themselves (`ui/materials/MaterialsScreens.kt` :102) | [Certain] | Yes |
| Other in-app messages | **Not collected** | There is no chat. Notes and comments on audits, bookings and claims count as user content (below) | [Likely] | Yes |

### Photos and videos

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Photos | **Collected, optional** | Camera and photo picker for claim evidence (`ui/pay/ClaimsScreens.kt` :448, :490) and site audits (`ui/site/PersonalSiteAuditCreateScreens.kt` :178, :212); photos picked as documents for Insurance & accreditations (`ui/compliance/InsuranceAccreditationsScreen.kt` :262, :319) and sub contractor documents (`ui/subcontractors/SubcontractorDocumentsSection.kt` :197, :207). Uploaded through `StorageUpload.upload` (:155) after the location is removed from JPEG, PNG and WebP (a HEIC keeps it: see Location). No camera permission is needed: the phone's camera app takes the picture | [Certain] | Yes (:49). The plan also named the profile photo: Android only **shows** it (`MyProfileScreen.kt` :344), it never uploads one |
| Videos | **Not collected** | The pickers ask for images only (`PickVisualMedia.ImageOnly`, `ClaimsScreens.kt` :575, `PersonalSiteAuditCreateScreens.kt` :231). The document pickers take PDFs and images only | [Certain] | iOS declares "Photos or videos" as one type; Play splits them |

### Audio files

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Voice or sound recordings, Music files, Other audio files | **Not collected** | No microphone permission, no audio picker | [Certain] | Yes |

### Files and docs

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Files and docs | **Collected, optional** | PDFs and documents: claim evidence files (`ClaimsScreens.kt` :491, :579), Insurance & accreditations (`InsuranceAccreditationsScreen.kt` :262, types :319), sub contractor Insurance and RAMS (`SubcontractorDocumentsSection.kt` :197, :207) | [Certain] that the app uploads them | **Differs in form, not in substance:** iOS has no separate type and counts these under "Other user content" [Likely]. **P146** |

### Calendar and Contacts

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Calendar events | **Not collected** | No calendar permission or `CalendarContract` use. Calendar export is not built (plan Q125, P147) | [Certain] | iOS writes events to the phone's calendar on the phone only (EventKit, `processors.ts` :77–82), which is not collection |
| Contacts | **Not collected** | No `ContactsContract` and no contacts permission (grep) | [Certain] | Yes |

### App activity

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| App interactions | **Not collected** | Android has no analytics. Web records product usage events in the browser only, with consent (web `lib/analytics/trackEvent.ts`), and Android has no equivalent (grep for `productEvents`, `logEvent`: none). Web's own list says no analytics SDK is used (`processors.ts`, `PROCESSORS_NOT_USED`) | [Certain] | Yes |
| In-app search history | **Not collected** | Search filters lists on the phone and nothing is sent | [Likely] | Yes |
| Installed apps | **Not collected** | None | [Certain] | Yes |
| Other user-generated content | **Collected, required** | Bookings, timesheets, overtime, leave, claims, site audits, the material catalogue, notes and notices to colleagues, all written to Firestore through `FirestoreWriter` (wave 1 onwards). Using the app at all means writing some of it | [Certain] | Yes ("Other user content", :73) |
| Other actions | **Not collected** | None | [Likely] | Yes |

### Web browsing

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Web browsing history | **Not collected** | Links (privacy, terms, Play Store, Google Maps) open in the phone's browser or app (`ui/auth/SignInScreen.kt` :96–97, `ui/job/JobDetailScreen.kt` :414) | [Certain] | Yes |

### App info and performance

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Crash logs | **Collected, not shared, required**, not linked to the user's identity; purpose **App functionality** | Firebase Crashlytics (owner's choice, 23 Dec 2026), release builds only (`app/build.gradle.kts`, `crashlyticsCollection`; `scripts/check-release-manifest.sh` checks it is on). A report holds the error's class names and stack trace (no message: `CrashReportScrub`), the device model, Android version, app version and a random install id. No user id, email or name is set. People can't turn it off in the app | [Certain] | **Differs:** iOS sends its own reports (`Project Planner/Core/ClientErrorReporter.swift` :5) but does not declare them. **P146** |
| Diagnostics | **Collected, not shared, required**, not linked to the user's identity; purpose **App functionality** | Crashlytics records each crash's state with it (free memory and disk, orientation, whether the app was in front) | [Likely] that Play counts this as Diagnostics | Same as above, **P146** |
| Other app performance data | **Not collected** | None | [Certain] | Yes |

**Now (Crashlytics):** tick Crash logs and Diagnostics as **Collected, not shared, required** (people can't turn them off, as on iOS) [Likely], purpose **App functionality** (you may add Analytics, but we suggest not). Data is not linked to the user's identity: no user id is sent.

### Device or other IDs

| Play type | Answer | Evidence | Tag | Same as iOS? |
|---|---|---|---|---|
| Device or other IDs | **Collected, required** (recommended, Q118) | The Firebase Messaging library is in the app (`app/build.gradle.kts` :60). On first launch, Google's libraries create a Firebase installation id and a push token and send them to Google, even though the app doesn't save the token yet (P41, slice 5; no `onNewToken` in our code). App Check sends a Play Integrity check in release builds (`app/src/release/.../AppCheckSetup.kt` :9). No advertising id and no `ANDROID_ID` read (grep). Purpose: App functionality (push delivery, App Check) | [Likely] that the libraries send these ids from the first build; [Guessing] that Play counts them before P41 stores the token | **No.** The iOS manifest declares no device id. **P146** |

## 3. Permissions the form is answered from

The Data safety answers above rely on the app asking for no location, camera, microphone, contacts, calendar or storage permission.

| Permission | From | Why | Tag |
|---|---|---|---|
| `POST_NOTIFICATIONS` | `app/src/main/AndroidManifest.xml` :8 | Showing pushes on Android 13 and later, asked once signed in (`ui/push/PushTaps.kt` :191–195) | [Certain] |
| `RECEIVE_BOOT_COMPLETED` | `app/src/main/AndroidManifest.xml` | The phone's own reminders are set again after a restart (A77); no data type on this form, nothing leaves the phone | [Certain] |
| `ACCESS_NETWORK_STATE` | `core/data/src/main/AndroidManifest.xml` :5 | The offline banner and queue (wave 1 slice 2) | [Certain] |
| `INTERNET` | Firebase libraries | Every network call | [Certain] |
| `WAKE_LOCK`, `com.google.android.c2dm.permission.RECEIVE` | Firebase Messaging | Receiving pushes | [Certain] (merged release manifest, slice 1 CI) |
| `USE_BIOMETRIC`, `USE_FINGERPRINT` | androidx.biometric | App lock (A6) | [Certain] (merged release manifest, slice 1 CI) |
| `us.projectplanner.android.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | androidx.core | The app's own receivers only | [Certain] (merged release manifest, slice 1 CI) |
| `com.google.android.providers.gsf.permission.READ_GSERVICES` | Firebase Auth's reCAPTCHA library (`recaptcha` 18.6.1) | Sign-in bot check; reads Google services settings, no data type on this form (known issue #80) | [Certain] that it is there; [Likely] that it changes no answer |

Slice 1's `scripts/check-release-manifest.sh` keeps this list (in `docs/release/RELEASE_GUIDE.md`) and fails on anything else, and on `com.google.android.gms.permission.AD_ID`, which is absent. [Certain]

Backups are off: `android:allowBackup="false"` (`AndroidManifest.xml` :12), and every domain is excluded from cloud backup and device transfer (`app/src/main/res/xml/data_extraction_rules.xml`). Nothing leaves the phone through Android's backup. [Certain]

## 4. Where Android differs from iOS (all under P146)

| Type | Android (this page) | iOS `PrivacyInfo.xcprivacy` | Why |
|---|---|---|---|
| Location › Precise location | Declared (optional) until P92 or a HEIC refusal | Not declared | Android uploads HEIC photos as picked, with their location tags; iOS redraws them (known issue #71 (3), P92) |
| Financial info › Other financial info | Declared | Not declared | Both apps save VAT / UTR numbers and pay data. iOS should add it (P146, iOS part) |
| Crash logs / Diagnostics | Declared (Firebase Crashlytics, release builds) | Not declared | iOS already sends `clientErrors` (`ClientErrorReporter.swift`). iOS should add it (P146) |
| Device or other IDs | Declared | Not declared | The push token and installation id. Apple's list has "Device ID" too; P146 asks web to settle one shared list |
| Files and docs | Declared separately | Inside "Other user content" | Play has a separate type for it; Apple has none |
| Photos vs videos | Photos only | "Photos or videos" (one type) | Play splits them; neither app takes videos |

P146 asks web to keep one list of what the apps collect, so that this page and the iOS manifest are both checked against it. Until then, this page is Android's copy. When P146 lands, it is redone from web's list in its own PR.

## 5. Cross-check with web's processors list

Web's `lib/legal/processors.ts` is the list our terms page shows. It doesn't name Android yet (P145):

- Firebase Auth, Firestore, Storage: "Web and iOS" (:24). Android uses all three.
- FCM: "iOS only" (:38). Android uses it too.
- App Check: "Web" (:45). Android uses it with Play Integrity, and iOS with App Attest.
- One service Android calls is not on web's list: `date.nager.at` for bank holidays (`BankHolidays.kt` :89). It receives only a country and a year, no personal data, so it is not a data type on this form. [Likely] It is a question for P145's list, not for Play.
- Two more, since the site map (24 Dec): OpenStreetMap's tile server, which receives the map squares looked at, and `api.postcodes.io`, which receives the postcodes of jobs with no pin (`MapTiles.kt`, `PostcodeLookup.kt`). Neither gets a name, an account, a job's details or the phone's position (the app asks for no location permission). They are company site postcodes, not the user's own location, so no data type on this form changes. [Likely] Web's list already has both ("OpenStreetMap tiles, Nominatim, Photon, and postcodes.io", surfaces "Web"); Android belongs on that row (P145).

None of these change a Play answer. They only change who web's page says processes the data. [Certain]

## 6. Answers marked [Guessing]

1. **1.3** Account creation: "Username and password" plus "Other", or "My app does not allow users to create an account" (Android only signs in). Check Play's wording; it decides whether a deletion URL is needed.
2. **1.4** Whether Play lets internal testing start before the Data safety form has a deletion URL. Check Play's help.
3. **1.5** Deleting some data without deleting the account: we recommend "No" until P144 (b) says what can be deleted on request.
4. **Device or other IDs before P41:** whether Play counts the installation id and push token that Google's libraries make before our app saves the token. We recommend declaring it anyway (Q118). Declaring a type we don't strictly need to is safe; leaving out one we do need is not.
