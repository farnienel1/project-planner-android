# Google Play Data safety answers (Android)

**Corrected:** 24 Dec 2026, against the code at batch 11 (9763be2c), iOS cd9b924 and web c6b7e82 (both read only). First written 11 Dec (wave 8 slice 4). **Checked again 25 Dec** at batch 22 (0bb33936): no answer changes. Every Android line named below was found again and its number brought up to date, and the app has no new permission or Google library. The iPhone's lines were not opened again. **Checked again 26 Dec:** four answers change, each marked "changed 26 Dec 2026" below. Precise location is no longer collected, because every photo is now drawn again before it is sent. Address is now collected (optional), Other info is now required, and drawn signatures are counted under Other user-generated content. The rows that changed had their lines found again; other line numbers may have moved a little.

**How to use this page:** O5 in `docs/release/RELEASE_GUIDE.md` tells you where to click. This page tells you what to answer, in the order Play Console asks. The app collects the data below to do its job; nothing is sold, shared, or used for ads or tracking.

**Already agreed:** the list for Q118 on 11 Dec (the iPhone's list, plus files, financial info, device ids and diagnostics). The app has grown since, so four more types are answered "Collected": Emails, App interactions, Other info and Address. Section 6 gives the reason for each, and what changed on 26 Dec 2026, **for you to agree when you fill in the form**.

**Tags:** [Certain] means the code shows it. [Likely] means the code shows it, but how Play counts it is our reading of Google's definitions. [Guessing] means we can't see it.

**Where the evidence is.** Paths are shortened: `ui/…` and `crash/…` are in `app/src/main/java/us/projectplanner/android/`, and `data/…` is `core/data/src/main/java/us/projectplanner/android/data/…`. The number after the colon is the line. Where a row says there is none of something, the app's code was searched for it on 24 Dec 2026 and nothing was found.

## 1. Data collection and security (the first page of the form)

| # | Play's question | Answer | Evidence | Tag |
|---|---|---|---|---|
| 1.1 | Does your app collect or share any of the required user data types? | **Yes** | Sign-in with email and password (`data/AuthRepository.kt:72`); saves to our database (`data/write/FirestoreWriter.kt:255`); uploads (`data/FirebaseObjectStore.kt:25`) | [Certain] |
| 1.2 | Is all of the user data collected by your app encrypted in transit? | **Yes** | Firebase uses HTTPS. So do the app's own calls: account deletion (`data/FirebaseAccountDeletionBackend.kt:131`), email (`data/MaterialRequestEmail.kt:191`, `data/TimesheetExportEmail.kt:103`, `data/FirebaseInviteEmailSender.kt:62`), password reset (`data/PasswordResetSender.kt:115`), bank holidays (`data/BankHolidays.kt:100`), the map (`data/MapTiles.kt:85`) and postcodes (`data/PostcodeLookup.kt:85`, at the rulebook's `POSTCODES_IO_BULK_URL`). Android blocks anything else for this app (`targetSdk = 37`, `app/build.gradle.kts:64`), and `scripts/check-release-manifest.sh` fails a release that turns that off | [Certain] |
| 1.3 | Which account creation methods does your app support? | **My app does not allow users to create an account.** If Play then asks whether people can sign in with accounts created outside the app: **Yes** | The app only signs in (`data/AuthRepository.kt:72`) and resets passwords (`data/PasswordResetSender.kt:115`). It has no sign-up and no link to one (sign-in's only links are privacy and terms, `ui/auth/SignInScreen.kt:106`, :107). Accounts start on the website. Google counts account creation as making an account in the app, or being sent from the app to a page that makes one | [Certain] for the app; [Likely] for Play's choice |
| 1.4 | Delete account URL (if Play shows the box) | **`https://projectplanner.us/account/delete`** | The page is live (opened 24 Dec 2026). It names Project Planner, gives the steps, an email address for people who can't sign in, what is deleted, and what is kept and for how long (web `lib/legal/accountDeletionPage.ts:18`). In the app: Settings, Delete my account (`ui/settings/DeleteMyAccountScreen.kt:218`) | [Certain] |
| 1.5 | Do you provide a way for users to request that some or all of their data is deleted, without deleting their account? (optional) | **No** | People can clear their own phone number (`data/OwnAccountWriter.kt:120`) and VAT and UTR numbers (:168), but the public page offers only whole-account deletion. Answering Yes promises a request process we don't have. **If the question on the day doesn't mention keeping the account, answer Yes** and give `https://projectplanner.us/account/delete` | [Likely] |
| 1.6 | Does your app use an advertising ID? (App content, Advertising ID: a separate form) | **No** | No ad or analytics library (`gradle/libs.versions.toml:67` to :70 are the only Google services besides sign-in, database and files). `scripts/check-release-manifest.sh` fails a release that holds the advertising ID permission | [Certain] |

## 2. Data types, one by one

For every type marked **Collected**, Play asks the same follow-up questions. Answer them like this unless the row says otherwise:

- **Collected or shared?** Collected only. Our suppliers (Google Firebase, and the email service behind our own server) handle data for us, which Google does not call sharing. Things a person sends themselves, such as an order email to a wholesaler, are not sharing either [Likely, Google's help page on this form].
- **Processed ephemerally?** No.
- **Required or can users choose?** As the row says.
- **Why?** Tick **App functionality** only, never advertising or personalisation. Four types also have **Analytics**, because Google's meaning of it includes "to diagnose and fix bugs or crashes" [Certain]: **Crash logs** and **Diagnostics**: tick Analytics only. **App interactions** and **Device or other IDs**: tick App functionality and Analytics (Crashlytics counts when the app was opened and how many phones a crash reached) [Likely]. For Name, Email address and User IDs, also tick **Account management** if Play offers it [Likely: Google's help page asks for it where data is used to sign in].

"iPhone" says whether the iPhone's privacy list declares the same type (`PrivacyInfo.xcprivacy`: Name :13, Email :25, Phone :37, Photos or videos :49, User ID :61, Other user content :73).

### Location

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Approximate location | **Not collected** | The app has no location permission (the only ones it asks for: `app/src/main/AndroidManifest.xml:8`, :11, `core/data/src/main/AndroidManifest.xml:5`) and never reads the phone's location. The site map shows where the jobs are, not where the phone is, and opens on the office or London (section 5) | [Certain] | Same |
| Precise location | **Not collected** (changed 26 Dec 2026) | The app never reads the phone's location. A photo can carry the place it was taken, so every photo is drawn again as a new picture before it is sent, HEIC included, and nothing the camera wrote goes with it (`ui/files/PreparedPick.kt:37`, `ui/profile/ProfilePhotoJpeg.kt:126`, `ui/site/SiteAuditPhotoRedraw.kt:20`). A photo the phone can't read is refused, never sent as it is (`ui/files/PreparedPick.kt:65`, :71). The table below lists every way a photo leaves the app | [Certain] | Same |

**Every way a photo leaves the app, checked 26 Dec 2026** [Certain]. All uploads go through one place (`data/StorageUpload.kt:280`, `data/FirebaseObjectStore.kt:25`), and each of these draws the photo again first:

| Photo | Drawn again at |
|---|---|
| Tasks (files and proof of work), deadlines, variations | `ui/files/AttachmentIntake.kt:78` |
| Insurance & accreditations | `ui/compliance/ComplianceController.kt:376` |
| RAMS, Health & Safety documents, toolbox talks | `ui/site/HealthSafetyUploadController.kt:221` |
| Sub contractor documents | `ui/subcontractors/SubcontractorDocumentsController.kt:179` |
| Certificates | `ui/qualifications/CertificatePick.kt:39` |
| Claims, and evidence on your own timesheet | `ui/pay/claims/ClaimEvidencePhotoMaker.kt:83` |
| Site audits | `ui/site/SiteAuditCreateController.kt:648`; a photo kept in a draft by an older test build, when it is sent (`data/SiteAuditSender.kt:423`) |
| Personal site audits | `ui/site/PersonalAuditFormController.kt:340` |
| Profile photo | `ui/profile/ProfilePhotoChange.kt:109` |
| Company logo | `ui/orgsettings/OrgSettingsEditController.kt:431` |

A PDF goes as it was picked. The app adds no place to one, and does not look inside a PDF made by another app.

**Share**, and opening a file in another app, in the file viewer (`ui/viewer/FileViewer.kt:566`, :584), and the zip of Insurance & accreditations (`ui/compliance/InsuranceAccreditationsScreen.kt:306`) pass on the stored file unchanged, to the app the person picks. A photo stored by this version has no place in it. **HEIC photos uploaded by earlier test builds keep theirs until those test files are deleted** [Certain].

### Personal info

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Name | **Collected, required** | People's names, including colleagues you invite (`data/AddUserData.kt:412`) | [Certain] | Same |
| Email address | **Collected, required** | Sign-in (`data/AuthRepository.kt:72`), password reset, sent to the website (`data/PasswordResetSender.kt:115`), which sends the email; Firebase sends it only when the website says it can't (:55), a colleague's email in Add user (`data/AddUserData.kt:409`) and in their invitation (`data/FirebaseInviteEmailSender.kt:57`) | [Certain] | Same |
| User IDs | **Collected, required** | The account's id is saved with every change (`data/write/FirestoreWriter.kt:225`) | [Certain] | Same |
| Address | **Collected, optional** (changed 26 Dec 2026) | A company's office address (`data/OrganisationSettingsEditor.kt:1030`), a job's (`data/JobEditor.kt:514` to :517), a client's (`data/ClientEditor.kt:33`) and a sub contractor firm's (`data/SubcontractorFirmEditor.kt:203`). The app never asks for a person's home address, but a one-person firm's address, or a small work at a customer's home, can be one | [Certain] that they are saved; [Likely] that Play counts them | **Different:** not declared |
| Phone number | **Collected, optional** | My Profile (`data/OwnAccountWriter.kt:120`), a colleague's number in Add user (`data/AddUserData.kt:418`), and the sender's number in a material email (`data/MaterialRequestEmail.kt:112`) | [Certain] | Same |
| Race and ethnicity | **Not collected** | No such field | [Certain] | Same |
| Political or religious beliefs | **Not collected** | No such field | [Certain] | Same |
| Sexual orientation | **Not collected** | No such field | [Certain] | Same |
| Other info | **Collected, required** (changed 26 Dec 2026) | Work details about a person: PAYE or self-employed (`data/AddUserData.kt:438`), line manager (:440), trade (:488), leave allowance and leave year (:491 to :495, `data/LeaveEntitlementEdit.kt:75`). They exist for everybody, and Google allows "optional" only when every user can leave it out. No date of birth, no national insurance number | [Certain] that it is saved; [Likely] that Play files it here | **Different:** not declared |

### Financial info

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| User payment info | **Not collected** | No card or bank details anywhere in the app | [Certain] | Same |
| Purchase history | **Not collected** | Nothing is sold in the app | [Certain] | Same |
| Credit score | **Not collected** | None | [Certain] | Same |
| Other financial info | **Collected, optional** | Google's own example is a person's salary. A colleague's day rate in Add user (`data/AddUserData.kt:423`), VAT and UTR numbers (`data/OwnAccountWriter.kt:168`, `data/UserEditor.kt:348`), price work and expense claims (`data/PayeClaimEditor.kt:447`, :448), an overtime rate (`data/BookingEditor.kt:305`) and amounts on timesheets (`data/TimesheetEntryAmountEditor.kt:117`) | [Certain] | **Different:** not declared |

### Health and fitness

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Health info | **Not collected** | No health field, and no sick leave type. "Health & Safety" in the app is site paperwork, not a person's health | [Certain] | Same |
| Fitness info | **Not collected** | None | [Certain] | Same |

### Messages

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Emails | **Collected, optional** | The app sends three emails through our own server when a person presses the button: a material quote or order, with who it goes to and the items (`data/MaterialRequestEmail.kt:119` to :123), a timesheet export with its PDFs attached (`data/TimesheetExportEmail.kt:65` to :78), and an invitation (`data/FirebaseInviteEmailSender.kt:53` to :58). The app never reads anyone's inbox. "Email" on a wholesaler only opens the phone's mail app (`ui/materials/WholesalersScreens.kt:432`) | [Certain] that they are sent; [Likely] that Play counts them | **Different:** not declared |
| SMS or MMS | **Not collected** | None. "Send via WhatsApp" opens WhatsApp, and the person sends it there (`ui/materials/MaterialSendListScreens.kt:298`) | [Certain] | Same |
| Other in-app messages | **Not collected** | There is no chat. Notes and comments are counted under Other user-generated content | [Likely] | Same |

### Photos and videos

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Photos | **Collected, optional** | A person takes or picks each photo: profile photo (`ui/profile/ProfilePhotoChange.kt:249`, :255; uploaded at `data/ProfilePhotoSaver.kt:122`), claim evidence (`ui/pay/ClaimsScreens.kt:573`, :621; `data/ClaimEvidenceFiles.kt:47`), files on tasks, deadlines and variations (`ui/files/AttachmentIntake.kt:180`, :205; `data/AttachmentUploader.kt:113`), personal site audits (`ui/site/PersonalSiteAuditCreateScreens.kt:183`, :217; `data/PersonalSiteAuditEditor.kt:208`), site audits (`ui/site/SiteAuditCreateScreens.kt:303`, :336; `data/SiteAuditSender.kt:317`) and the company logo (`ui/orgsettings/OrgSettingsScreens.kt:433`; `data/OrganisationSettingsEditor.kt:1077`). The document buttons below take photos too. The app has no camera or photo library permission: the phone's own camera and picker hand over only what the person chose | [Certain] | Same |
| Videos | **Not collected** | The photo picker offers images only (`ui/files/AttachmentIntake.kt:223`, `ui/site/SiteAuditCreateScreens.kt:345`) | [Certain] | Apple has one type for both |

### Audio files

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Voice or sound recordings | **Not collected** | No microphone permission and no recording | [Certain] | Same |
| Music files | **Not collected** | None | [Certain] | Same |
| Other audio files | **Not collected** | None | [Certain] | Same |

### Files and docs

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Files and docs | **Collected, optional** | Files a person picks: claim evidence (`ui/pay/ClaimsScreens.kt:689`), files on tasks, deadlines and variations (`ui/files/AttachmentIntake.kt:206`), Insurance & accreditations (`ui/compliance/InsuranceAccreditationsScreen.kt:333`; `data/ComplianceEditor.kt:176`), certificates (`ui/qualifications/QualificationsEditorScreen.kt:202`; `data/QualificationsEditor.kt:230`), RAMS, Health & Safety documents and toolbox talks (`ui/site/HealthSafetyUploadScreens.kt:156`; `data/HealthSafetyUploads.kt:158`), sub contractor documents (`ui/subcontractors/SubcontractorDocumentsSection.kt:207`; `data/SubcontractorDocumentEditor.kt:161`). The app also stores a copy of each exported timesheet PDF (`data/TimesheetExporter.kt:687`) | [Certain] | Counted there under "Other user content" |

### Calendar

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Calendar events | **Not collected** | "Add this week to Calendar" goes the other way: the app makes a calendar file on the phone (`ui/schedule/WeekCalendarExport.kt:130`) and the person chooses which app gets it (:160). The app has no calendar permission, never reads the phone's calendar, and sends nothing to us | [Certain] | Same |

### Contacts

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Contacts | **Not collected** | No contacts permission. Names and emails of colleagues are typed in, not read from the phone (`data/AddUserData.kt:409`) | [Certain] | Same |

### App activity

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| App interactions | **Collected, required** | "Last active". The app saves the time a person last had it open: when it starts, at sign-in, on return, and about every 15 minutes while it is open (`data/LastSeenHeartbeat.kt:119`, started at `ProjectPlannerApp.kt:88`). Their company sees it on the person's page (`ui/people/EditUserScreen.kt:426`). It can't be switched off. The app records no screens, taps or page views, and has no analytics library | [Certain] that it is saved; [Likely] that Play files it here | **Different:** not declared |
| In-app search history | **Not collected** | Searches are not saved | [Likely] | Same |
| Installed apps | **Not collected** | None | [Certain] | Same |
| Other user-generated content | **Collected, required** | Bookings, timesheets, leave, claims, audits, tasks, variations, material lists, notes and comments (`data/write/FirestoreWriter.kt:255`), a report about a file with its details (`data/FileReporter.kt:154`), and a drawn signature on a timesheet (`data/OwnTimesheetSaver.kt:194`, `data/ManagerTimesheetSaver.kt:48`) or a toolbox talk (`data/ToolboxSigner.kt:165`), counted here since 26 Dec 2026 | [Certain] that they are saved; [Likely] that Play files a signature here | Same |
| Other actions | **Not collected** | None | [Likely] | Same |

### Web browsing

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Web browsing history | **Not collected** | Links open in the phone's browser or another app (`ui/auth/SignInScreen.kt:106`, `ui/gates/GateScreens.kt:140`) | [Certain] | Same |

### App info and performance

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Crash logs | **Collected, required** | Firebase Crashlytics, in release builds only (`app/build.gradle.kts:93`; off everywhere else, :72, :106; read at `app/src/main/AndroidManifest.xml:26`). A report holds the kind of error and where in the code it happened, the phone's model, the Android and app versions, and a random install number. The error's own message is removed first, because it could hold a name or an amount (`crash/CrashReportScrub.kt:17`, installed at `ProjectPlannerApp.kt:61`). The app adds no name, email or account id. People can't switch it off | [Certain] | **Different:** the iPhone sends its own error reports (`Project Planner/Core/ClientErrorReporter.swift:5`) but does not declare them |
| Diagnostics | **Collected, required** | The same library (`app/build.gradle.kts:192`) adds the phone's state at the moment of the crash, such as free memory and whether the app was open | [Likely] | **Different:** not declared |
| Other app performance data | **Not collected** | None | [Certain] | Same |

**You switch Crashlytics on yourself** in the Firebase console (O8 in `docs/release/RELEASE_GUIDE.md`). Answer as above even before you do: the signed app is built to send the reports either way [Likely].

### Device or other IDs

| Play type | Answer | Evidence | Tag | iPhone |
|---|---|---|---|---|
| Device or other IDs | **Collected, required** | The **push token**, the address Google uses to send this phone a notification. The app gets it (`ui/push/PushTokenDevice.kt:43`), saves it to the person's record at sign-in and whenever it changes (`ui/push/PushTokenService.kt:25`, `data/push/PushTokenRegistrar.kt:231`), and takes it off again at sign-out (:253). Google's libraries also make an install id. App Check asks Google whether the app is genuine (`app/src/release/java/us/projectplanner/android/AppCheckSetup.kt:9`). No advertising id, serial number or Android ID is read | [Certain] | **Different:** not declared |

## 3. Permissions the form is answered from

The app asks for no location, camera, microphone, contacts, calendar or storage permission. If Play's form warns about one, stop and tell me.

| Permission | From | Why | Tag |
|---|---|---|---|
| `POST_NOTIFICATIONS` | `app/src/main/AndroidManifest.xml:8` | Showing notifications. The only one the phone asks the person about, once they are signed in (`ui/push/PushTaps.kt:201`) | [Certain] |
| `RECEIVE_BOOT_COMPLETED` | `app/src/main/AndroidManifest.xml:11` | The phone's own reminders are set again after a restart. Nothing leaves the phone | [Certain] |
| `ACCESS_NETWORK_STATE` | `core/data/src/main/AndroidManifest.xml:5` | Knowing when the phone is offline | [Certain] |
| `INTERNET` | Firebase libraries | Every network call | [Certain] |
| `WAKE_LOCK`, `com.google.android.c2dm.permission.RECEIVE` | Firebase Messaging | Receiving notifications | [Certain] |
| `USE_BIOMETRIC`, `USE_FINGERPRINT` | androidx.biometric | App lock. The fingerprint or face never leaves the phone | [Certain] |
| `us.projectplanner.android.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | androidx.core | The app's own messages to itself | [Certain] |
| `com.google.android.providers.gsf.permission.READ_GSERVICES` | Firebase sign-in's robot check | Reads Google's settings on the phone. No data type on this form (known issue #80) | [Likely] that it changes no answer |

`scripts/check-release-manifest.sh` checks every release against this list and fails on anything else.

Backups are off, so nothing leaves the phone through Android's backup (`app/src/main/AndroidManifest.xml:15`, `app/src/main/res/xml/data_extraction_rules.xml:4`). [Certain]

## 4. Where Android differs from the iPhone (all under P146)

P146 asks web for one list of what the apps collect, so both stores are answered from the same page. It is still open. Until it lands, this page is Android's copy, and Android declares more than the iPhone does:

| Type | Why Android declares it | What the iPhone should do (for an iPhone session) |
|---|---|---|
| Address | A one-person firm's address, or a small work at a customer's home, can be a person's home | Check: it saves the same |
| Other info | Employment type, trade, line manager and leave | Check: it saves the same |
| Other financial info | Pay, VAT and UTR, claims | Add it: it saves the same |
| Emails | Order, export and invitation emails | Check: it sends the same |
| App interactions | "Last active" | Check: it saves the same |
| Crash logs, Diagnostics | Crashlytics | Add it: it sends its own error reports |
| Device or other IDs | The push token | Add it: it saves one too |

## 5. Cross-check with the website's list of suppliers

The website's page (`https://projectplanner.us/processors`, web `lib/legal/processors.ts`) now names Android for sign-in, database and files (:24), notifications (:38) and App Check (:45). Checked again 26 Dec 2026: it now names Crashlytics and `date.nager.at` too. One line still needs a web session [Certain]:

- It gives the map to the website only (:86: "OpenStreetMap tiles, Nominatim, Photon, and postcodes.io", "Web"). Android's site map uses two of those four, so that line should name Android too.

**What the maps send** [Certain] (branch `site-map`, 24 Dec; the address search 25 Dec). There are three maps: the site map, the small map on a job's Location page, and the pin picker ("Set pin on map" on Create project, Create small works and Edit job, and "Set pin" on the site map):

- **OpenStreetMap** (`tile.openstreetmap.org`) gets the numbers of the map squares on the screen, from all three (`data/MapTiles.kt:112`). The squares show roughly where the job being looked at is.
- **postcodes.io** (`api.postcodes.io`) gets the job's postcode, only when the job has no pin and no coordinates in its address: every such job shown on the site map, and the one job on its Location page (`data/PostcodeLookup.kt:85`). The pin picker sends no postcode.
- **The phone's own address search** (Android's `Geocoder`, answered by Google on most phones) gets the company's office address and country, only when an admin saves Company details with a new address (`data/AddressSearch.kt`). It is the company's address, which for a one-person firm can be that person's home.
- None of them gets a person's name, an account, a job's name or number, or where the phone is. Like every website, they see the phone's internet address, and the app names itself "ProjectPlannerAndroid/1.0 (site-map)", in the style of the name the website gives with its address lookups (`MAP_USER_AGENT`, known issue #692).

What goes to postcodes.io is a job's postcode, with no name, job or account beside it. A small work can be at a customer's home, so it can be a customer's own postcode, and a one-person firm's office address can be that person's home. That is why Address is answered **Collected, optional** in section 2 (changed 26 Dec 2026) [Likely].

## 6. Added since Q118, and two things to look for on the day

Added, because of what the app does now:

1. **Emails:** a material order, a timesheet export and an invitation go through our own server, with names, addresses and what they contain.
2. **App interactions:** the app saves when a person last used it, and their company sees that as "Last active".
3. **Other info:** employment type, trade, line manager and leave allowance are about a person, and fit no other line.

**Changed 26 Dec 2026, for the owner to agree when he fills in the form.** The first follows from the app; the other three are the more careful answers, agreed with the website and iPhone chat so both stores are answered from one list:

1. **Precise location: Not collected** (was collected, optional). HEIC photos used to go up with the place they were taken inside. Now every photo is drawn again first, and one the phone can't read is refused.
2. **Address: Collected, optional** (was not collected). A one-person firm's address, or a small work at a customer's home, can be a person's home.
3. **Other info: Collected, required** (was optional). Employment type, trade and leave exist for everybody, and Google allows "optional" only when every user can leave it out.
4. **Signatures** are counted under **Other user-generated content**, not Other info. Google's own examples of other info are things like a date of birth. Both types are collected either way.

No other answer changes. Emails stays collected, optional.

On the day:

1. **Account creation (1.3):** Google words its choices its own way. Pick the one that says people can't create an account in the app. If it still asks for a deletion link, give the one in 1.4.
2. **Deleting some data (1.5):** "No" where the question says "without deleting their account": our page offers deletion of the whole account, not parts of it. Where it only asks whether people can ask for their data to be deleted: "Yes", with the link in 1.4.

Google's own pages used, read 24 Dec 2026: `https://support.google.com/googleplay/android-developer/answer/10787469` (this form), `https://support.google.com/googleplay/android-developer/answer/13327111` (deletion), `https://firebase.google.com/docs/android/play-data-disclosure` (what Firebase collects).
