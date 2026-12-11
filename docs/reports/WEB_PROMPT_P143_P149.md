# Web and iOS prompt: Android proposals P143–P149 (wave 8, release preparation), P130 (e)'s file name, and a reminder of the release-critical items

Written 11 Dec 2026 from the Android chat, from the wave 8 plan (`docs/reports/WAVE8_PLAN.md`, merged in PR #92; "Gaps → proposals P143–P149"), in the order the plan's Q124 recommends: P143 first (a one-line fix), then P144, P145, P146 (with its iOS part), P149, P147, P148. It also carries one older item no earlier prompt asks for: **P130 (e)'s `personalSiteAuditPdfFileName`** (found by wave 7 slice 1, known issue #78 (6); `WEB_PROMPT_P130_P142.md` P130 (e) asks only for the progress and refusal words). Sent per the recommended answer to Q124, pending the owner. Checked against Android `main` (767f6cb, mirror 1.122.2), web `5ff59d8` (rulebook 1.122.3) and iOS `6362bd1` (1.122.3). Every web file:line below was re-read at `5ff59d8`; where the plan's line moved or was incomplete, the corrected one is used and listed under "What was checked". None of the exports proposed below is in Android's `canonical-manifest.json`, in web `lib/canonical`, or in an earlier `WEB_PROMPT_*.md` / `WEB_BRIEFS_*.md` / `MORNING_PROMPT_P20_P35.md`.

## For you (8 lines)

1. **Order.** Paste this one **last**, after every earlier prompt, ending with `WEB_PROMPT_P130_P142.md` (A1, A2, A3, then its PART B). The one exception is the short **reminder block** below: it only asks the web chat what has shipped, so you can paste it into any web chat at any time.
2. **The reminder matters most.** P1 (forced update), P8 (error reports, plus a Firestore rules deploy that you do yourself), P41 (push token), P37, P38 and P5 were asked on 8–9 Dec and are still not in web's rulebook at `5ff59d8` [Certain: grep of `lib/canonical` and `functions/index.js`]. Without P1, no tester build should go to Play (wave 8 Q122). If the web chat says one has not started, paste that item's original brief, named in the block; do not let it work from the reminder alone.
3. This prompt has two web halves. **A1** (P143, P144, P145, P146) is the website and legal text the Play listing needs. **A2** (P149, P147, P148, P130 (e)) is one rulebook release. Paste each on its own into a **web** chat in `project-planner-web`, A1 first, A2 once A1 is merged. They can share one web chat.
4. Both halves stop and ask you plain questions. A1 asks you to approve legal wording (the deletion page, what deletion keeps, the processors list): web does not publish legal text without you. A2 asks **Q130** (booking notes in calendar events), **Q132** (a stable event id) and **Q133** (never leave out a booking whose job hasn't loaded), each with a recommendation. Let each half finish, get its independent review, and merge it when the checks are green.
5. Nothing here asks the web chat to read or change live data. The deletion page in A1 goes live only when you deploy web, as always.
6. Open an **iOS** chat in `project-planner-ios` and paste **PART B**. Its step 1 (P146's privacy list) can go at once; step 2 waits until web reports A2's rulebook version.
7. Each time web reports a new rulebook version, type `rulebook <VERSION> merged` in the Android chat (for example `rulebook 1.124.0 merged`). If A1 merges with no rulebook change, type `web A1 merged`. Android takes each in its own PR.
8. Nothing here asks for a Firebase settings change, a rules change, a Cloud Function deploy or a billing change. If the web chat finds one is needed, it stops and gives you the steps: that part is yours to do.

## Reminder: already asked, still needed for release (paste first, any time)

```text
Status check only, from the Android chat. Do not build anything from this message. For each item below, tell me (the owner) whether it is merged in project-planner-web, and if so in which rulebook version or PR. Read the code to answer (lib/canonical, functions/, firestore.rules); do not read or query production data.

- P1 — minimumAndroidBuild in platformConfig / appUpdateRequired (forced update for Android). Original brief: Android docs/reports/WEB_BRIEFS_P1_P8_P10.md, "P1". Needed before any Android tester build.
- P8 — 'android' in CLIENT_ERROR_PLATFORMS and in firestore.rules clientErrorValid. Original brief: WEB_BRIEFS_P1_P8_P10.md, "P8". Needs a Firestore rules deploy, which the owner does himself from your steps.
- P41 — pushTokenWriteFields / pushTokenSignOutRemovals / PUSH_TOKEN_STORED_LIMIT. Original: WEB_PROMPT_P36_P59.md PART A item 10. No push reaches an Android phone until it ships.
- P37 — WRITE_TIMING (including the 5 s push-token removal on sign-out). Original: WEB_PROMPT_P36_P59.md PART A item 12.
- P38 — signOutQueuedChangesText(count) and LATE_REFUSAL_MESSAGE. Original: WEB_PROMPT_P36_P59.md PART A item 13.
- P5 — an android block in the push send (functions/index.js) with androidNotificationChannel(type) and the unread count. Original: WEB_BRIEFS_P2_P11.md, "P5". Needs a Cloud Functions deploy by the owner.

For any item not merged: say whether a branch or PR exists. If none does, stop: the owner will paste the original brief named above.
```

## What was checked and left out

- **Already proposed, not repeated:** P1, P8, P41, P37, P38, P5 (the reminder block above); P2 / P9 (Android hand-off and PR checkers, `WEB_BRIEFS_P2_P11.md`) and P3 (Android write samples) are also still open but not release-critical, so they are left to their briefs. P92 (one photo resize rule) and P131 (c) (HEIC) decide Android's precise-location answer; they are asked in `WEB_PROMPT_P84_P94.md` and `WEB_PROMPT_P130_P142.md`.
- **Lines corrected or added since the plan** [Certain, read at web `5ff59d8` and iOS `6362bd1`]:
  - P143: the Android badge is `components/marketing/Platforms.tsx` :36 (`<StoreBadge store="android" />`; :34 is the caption). `MarketingShell.tsx` :6 imports `PLAY_STORE_URL` and `APP_STORE_URL` but uses neither further in that file. New: `APP_STORE_URL` (`lib/marketing/content.ts` :4) is `https://apps.apple.com/app/project-planner`, with no App Store id, so the iPhone badge is not a real listing either.
  - P144: the signed-in row is `DeleteAccountRow` (`components/settings/DeleteAccountDialog.tsx`, used at `SettingsScreen.tsx` :712). The organisation deletion is `scheduleOrganizationDeletion` (`app/api/account/delete/route.ts` import :24, call :90). `DELETION_RESTORE_DAYS = 30` is in `lib/canonical/organizationDeletion.ts` :32. No signed-out deletion page exists (`app/` has no `account/` route; `app/support` and `app/download` do not mention deletion).
  - P145: the processors list already has an "OpenStreetMap tiles, Nominatim, Photon, and postcodes.io" row (`lib/legal/processors.ts` :86–88, surfaces "Web"), and a "WhatsApp (wa.me)" row (:93–95, "Web and iOS") that Android also uses (wave 4, PR #65). New: the company name is spelled two ways, "Projectplanner Systems Ltd" (`lib/marketing/content.ts` :8, :250) and "ProjectPlanner Systems Ltd" (`lib/legal/customerLegalPack.ts` :345); this is wave 8 Q126, still open with the owner.
  - P147: web has its own calendar export in app code, which the plan did not mention: `lib/scheduling/bookingCalendarExport.ts` (`bookingCalendarBlock` :72, `scheduleLabel` :94, `bookingsToCalendarEvents` :106, `.ics` :133, Google / Outlook links :171, :182) and `components/schedule/AddWeekToCalendarButton.tsx`. It works from the browser's own zone (`startOfDay` :76, floating local times :128). iOS lines moved slightly: `MyScheduleView.swift` :2163–2186 and :3228–3250; `ScheduleCalendarExport.swift` `packedEvent` :288–309; the block and label are `Models/OperativeBookingInterval.swift` :58, :144, :214 and `ManagerScheduleInterval.swift` :65, :126.
  - P148: iOS `ForcedUpdateView.swift` :19 (title), :23 (body), :29 ("Open the App Store"); Android `strings.xml` :38–40.
  - P149: three web routes call `enforceAppCheckOnAuthGate`: `app/api/account/delete`, `app/api/auth/public-gate`, `app/api/org-setup/live-org-lookup`. Only the first is called by the phones [Certain: grep of iOS `6362bd1` and Android `767f6cb`]. iOS sends the header from `MaterialRequestEmailClient.swift` :86, :217 and `AppEmailClient.swift` :127, not from `AccountDeletionClient.swift`.
- **P130 (e) left open by the wave 7 prompt** [Certain]: `WEB_PROMPT_P130_P142.md` P130 (e) asks for the progress and refusal words only. `WAVE7_PLAN.md` :292 and known issue #78 (6) add `personalSiteAuditPdfFileName` "to the next web prompt". Web (`components/site-audit/PersonalSiteAudits.tsx` :97) and iOS (`Views/SiteAudit/PersonalSiteAuditViews.swift` :200) already agree: `personal-site-audit-{date or "audit"}.pdf`. Android uses `site-audit-{id}-….pdf` meanwhile.
- **New difference between web and the iPhone found while writing this prompt** (each an owner question in P147, with a recommendation; this prompt's new questions are **Q130**, **Q132** and **Q133**, one per difference): what a calendar event carries. Web adds the booking's notes as the event's details (Q130) and a stable id (`pp-booking-{id}@projectplanner`, `bookingCalendarExport.ts` :115–117; Q132); the iPhone adds title and times only, and leaves out an operative booking whose job has not loaded (`MyScheduleView.swift` :2175–2176, :3231–3232; Q133). Two further calendar differences are named in P147 for the web chat to ask about: the event title (web `displayTitle` or the job label, :113; iOS "{job number} {site name}") and how several bookings go to Google / Outlook (web: an `.ics` file; iOS: one packed event).
- **Android known issues these close:** #78 (6) (P130 (e)). Slice 8 (calendar export) and the Data safety answers (`docs/release/PLAY_DATA_SAFETY.md` 1.4, 1.5 and section 4) wait on P147, P144 and P146. No new known issue is opened by this prompt.

---

## PART A1 — paste into the web chat (P143, P144, P145, P146)

```text
Task: four proposals from the Android chat's wave 8 (release preparation) plan, in this order: P143, P144, P145, P146. They are the website and legal text that the Google Play listing and its Data safety form depend on. One PR for all four, or one per item if that reads better; your choice. PART A2 (P149, P147, P148, P130 e) follows after this merges.

CONTEXT
- The Android app (project-planner-android, application id us.projectplanner.android) is being prepared for an internal test on Google Play. Nothing is released. The Play listing needs a working store link from the website, a public page where a person can ask for account deletion without the app, a processors list that names Android, and one list of what the apps collect, so the iPhone's privacy manifest and Android's Data safety answers agree.
- Android and iOS are read only from here. Do not change either repo. If you add or change anything in lib/canonical, write the iOS hand-off with npm run rulebook:handoff as usual.
- Rulebook version bump (minor, with a changelog entry in docs/RULEBOOK.md) only if this PR changes lib/canonical (P143 b, and P144 b / P146 if you put them there). Website and legal pages alone need no bump.
- Do not read, query or change production data, and do not deploy. The new page goes live when the owner deploys web, as usual. No Firebase rules, indexes, Cloud Functions or Firebase project settings change. Billing is not touched.

RULES FOR THIS JOB
- Legal and privacy text (P144, P145, and P146 if it lands in lib/legal) needs the owner's approval before merge: show him the exact words, in plain English, and wait. Do not invent retention periods: take each from code (file:line) or ask him.
- Where web and the iPhone do the same thing differently, STOP and ask the owner (plain English, one question per difference, with your recommendation). Do not pick an answer yourself.
- Own branch, independent review, tests where code changes. Copy the 4-factor table below into the PR body. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | Play link fixed; public deletion page; processors list names Android; one data-collection list | lib/marketing, app/, lib/legal, (lib/canonical if used) |
| iOS | Nothing in this PR (P146's iOS part is the iOS chat's job) | — |
| Android | Nothing in this PR | — |
| Shared rule | P143 (b) store ids, P144 (b) and P146 if put in lib/canonical; otherwise none | lib/canonical, docs/RULEBOOK.md |

ITEMS

P143 — The Google Play link names the wrong app (first: a one-line fix)
lib/marketing/content.ts :5 has PLAY_STORE_URL = 'https://play.google.com/store/apps/details?id=us.projectplanner'. Android's id is us.projectplanner.android (Android app/build.gradle.kts :21; owner decision 8 Dec). The website's Google Play badge (components/marketing/StoreBadge.tsx :9, shown by components/marketing/Platforms.tsx :36) would open a listing that does not exist. MarketingShell.tsx :6 imports PLAY_STORE_URL and APP_STORE_URL but does not use them further. APP_STORE_URL (content.ts :4) is 'https://apps.apple.com/app/project-planner', with no App Store id; iOS keeps its id as nil until it has one (AppBranding.swift :15–17).
Ask: (a) fix the Play id to us.projectplanner.android. (b) Optional, recommended: rulebook constants for each app's store id and link (APP_STORE_IDS = { android: 'us.projectplanner.android', ios: null until it exists } and appStoreLink(platform)), used by web's badges and by the forced-update screens on both phones; how a badge with no id shows is the owner's choice: hiding it would remove the iPhone badge from the website today, because there is no App Store id yet. [Likely] The Play link also opens nothing until the Android app is publicly listed (internal testing is not public), so the Play badge may need "hide until listed" too. Ask the owner which badges to show, with no recommendation from Android. If the owner prefers (a) only, do (a) only.
Fixtures (if b): appStoreLink('android'); appStoreLink('ios') with no id → null.

P144 — A public account-deletion page, and a statement of what deletion keeps
Google Play's Data safety form needs a web link where a person can ask for account deletion without installing the app. Web's deletion is only inside signed-in Settings (DeleteAccountRow, components/settings/DeleteAccountDialog.tsx, at SettingsScreen.tsx :712; it calls POST /api/account/delete). The privacy policy says to email (lib/legal/customerLegalPack.ts :409, info@projectplanner.us). No signed-out page exists.
Ask:
(a) A signed-out page, for example /account/delete, that: names the app (Project Planner, on iPhone, Android and the web); gives the in-app steps on each (Settings, then the delete-account row, worded by ACCOUNT_DELETE_COPY.rowLabel, lib/account/accountDelete.ts :20); offers sign-in that lands on the existing Settings row; and gives the email route for someone who cannot sign in. It deletes nothing itself and asks for no password.
(b) A short statement of what deletion removes and what is kept, and for how long, taken from the code, not from live data: the user's account and private documents; roster rows anonymised, not deleted (rosterAnonymisePatch, lib/account/accountDelete.ts :203); an organisation scheduled for deletion when the user is its last admin (scheduleOrganizationDeletion, route.ts :24, :90) with its restore window (DELETION_RESTORE_DAYS = 30, lib/canonical/organizationDeletion.ts :32); records an organisation must keep (timesheets, pay, invoices) and backups, if the legal pack's retention clauses (customerLegalPack.ts :178, :257, :402) apply. Put it in the legal pack or the rulebook (your choice), show it on the page from (a), and have the privacy policy link to the page. The owner approves the words.
Fixtures / tests: the page renders signed out; it has no form that deletes.
Unblocks: both phones give this page as their store listing's deletion link; Android's Data safety answers 1.4 and 1.5 are written from (b).

P145 — The processors list and privacy policy do not name Android
lib/legal/processors.ts: Firebase Auth, Firestore, Storage "Web and iOS" (:24); Google FCM and Apple APNs "iOS only" (:38); Google App Check and reCAPTCHA Enterprise "Web" (:45; iOS uses App Attest and Android uses Play Integrity); Google Maps / Geocoding "Web" (:52); OpenStreetMap tiles, Nominatim, Photon, and postcodes.io "Web" (:88); WhatsApp (wa.me) "Web and iOS" (:95). Android uses Firebase, FCM, App Check with Play Integrity, and wa.me links. Android's terms page links this list (Android scripts/sync-legal-pack-from-web.mjs :6 and :32–35 read its URL from this file).
Ask: add Android to each row it uses; name Play Integrity under App Check; add any map or postcode service only for the apps that use it today (the Android chat's wave 7 Q94 / Q95, still open with the owner, decide whether Android uses OpenStreetMap tiles and postcodes.io: leave Android off those rows until he answers). Wording only, but it is legal text: the owner approves it.
Also: the company name is "Projectplanner Systems Ltd" on the marketing site (lib/marketing/content.ts :8, :250) and "ProjectPlanner Systems Ltd" in the legal pack (customerLegalPack.ts :345). The Android chat asked the owner which is the registered spelling (wave 8 Q126). If he has answered, make both the same in this PR; if not, leave both and say so.

P146 — One data-collection list for both store forms
The iPhone's privacy manifest (iOS Project Planner/PrivacyInfo.xcprivacy) declares name, email, phone number, photos, user id and other user content. It leaves out two things the apps do: diagnostics (the clientErrors reports, lib/canonical/clientErrors.ts; iOS ClientErrorReporter) and financial info (pay rates; VAT and UTR numbers in users/{uid}/private/taxIds). Android's Data safety answers (Android docs/release/PLAY_DATA_SAFETY.md) declare those two, plus device ids (the push token), files and documents, and precise location (a HEIC photo keeps its GPS tags until P92 / P131 c).
Ask: web keeps one list of what the apps collect, for example lib/legal/appDataCollection.ts (or a lib/canonical constant if you prefer it packed): for each type its store names (Apple's NSPrivacyCollectedDataType…, Google's Data safety category), linked to the user or not, optional or required, the purpose, and which apps collect it. The iPhone's manifest and Android's answers are checked against it (each in its own repo). The owner approves the list.

REPORT BACK: PR link(s); whether lib/canonical changed and, if so, the new version; the page's path; the owner's approvals (deletion page, the statement, processors, the list) and his answer on the company name if given; any web/iOS difference you stopped on. End with one line the owner can copy: "web A1 merged" (no rulebook change) or "rulebook X.Y.Z merged".
```

---

## PART A2 — paste into the web chat (P149, P147, P148, P130 (e))

```text
Task: one rulebook release with four proposals from the Android chat, in this order: P149, P147, P148, and P130 (e)'s file name. P149 is a list and a rule; P147, P148 and P130 (e) are rules or words that web and iOS work out in app code today. Android cannot build the calendar export (its wave 8 slice 8) or name a shared personal site audit PDF without making its own copy. It follows PART A1, which must be merged first.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Until these ship, Android has no "Add to calendar", its forced-update words are its own strings, and its personal audit PDF has its own name.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md (§18 forced update, the scheduling section for P147, §29 site audits, and the security section for P149).
- No Firebase rules, indexes, Cloud Functions or Firebase project settings change is asked. P149 does NOT turn App Check enforcement on anywhere: shouldRequireAppCheckOnAuthGate stays false. If a change turns out to be needed, STOP and write the owner the steps; he deploys himself. Do not read or query production data. Billing is not touched.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today unless the owner answers otherwise. Where web already does the same thing differently, STOP and ask the owner (plain English, one question per difference, with your recommendation). The differences already found are written in P147 as "OWNER QUESTION Q130", "Q132" and "Q133", plus two unnumbered ones (the title and the packed week); do not pick an answer yourself. Ask any new one the same way. Deliberate changes that are NOT differences to stop on: event times worked out in the organisation's zone (organizationTimeZone), not the phone's or the browser's (the rulebook's date rule). Build that as written.
- Before adding a function, search lib/canonical for one that already does it; reuse it if so and say so. Known ones to reuse: appUpdateRequired, PLATFORM_CONFIG_APP_PATH, halfDayWindows, bookingJobLabel, organizationTimeZone, organizationDayStartMs, addCalendarDayKeys, personalSiteAuditTitle, personalSiteAuditPdfRows, siteAuditReportLayout (and P130 f's 255-byte fileName cap if it has shipped). Also the proposals already sent (use the same names if they have shipped): P1 minimumAndroidBuild, P130 (e) personalSiteAuditProgressText, P143 (b) appStoreLink. Do not propose those a second time.
- Plain JSON in and out. Days YYYY-MM-DD, moments ISO-8601 UTC or epoch ms, the organisation's IANA zone (never the device's or the browser's). No Intl / toLocale text: use englishText.ts.
- Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Copy the 4-factor table below into the PR body. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | New exports below; web's calendar export, forced-update screen and personal audit download switched to them | lib/canonical, lib/scheduling, components/schedule, components/site-audit, lib/security |
| iOS | Nothing in this PR (hand-off file for the iOS chat) | — |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>") | — |
| Shared rule | P149, P147, P148, P130 (e) | lib/canonical, docs/RULEBOOK.md |

ITEMS

P149 — App Check on web routes the phones call
Three web routes call enforceAppCheckOnAuthGate (lib/security/verifyAppCheckToken.ts :114): app/api/account/delete/route.ts (:32), app/api/auth/public-gate, app/api/org-setup/live-org-lookup. Enforcement is off in code (shouldRequireAppCheckOnAuthGate returns false, verifyAppCheckToken.ts :25–26). Of these, the phones call only /api/account/delete (iOS Core/AccountDeletionClient.swift :185; Android core/data FirebaseAccountDeletionBackend.kt :101). iOS sends X-Firebase-AppCheck only to its email calls (MaterialRequestEmailClient.swift :86, :217; AppEmailClient.swift :127), not to the deletion route; Android sends it nowhere yet. If enforcement were switched on today, Delete my account would break on both phones.
Web already has APP_CHECK_HEADER = 'x-firebase-appcheck' (lower case) in functions/email/handler.js :47 (read at :259, exported at :737). Reuse it or align the two (HTTP header names are case-insensitive; one spelling, one place), and say which you chose.
Ask: APP_CHECK_HEADER (as the rulebook's one copy) and APP_CHECK_PHONE_ROUTES (each route a phone calls that checks App Check, with the method and which apps call it; today ['POST /api/account/delete'] plus the sendEmail function if you count it), with a RULEBOOK line: web turns enforcement on for a route in that list only after both phones send the header there, and the owner decides when. No owner question; nothing changes for a user.
Fixtures: the list; the header name.
Unblocks: both phones add the header to the deletion call before the owner considers enforcement (Android wave 8 Q123).

P147 — Calendar export events in the rulebook
Today each app builds its own. iOS: MyScheduleView.swift weekExportEvents (:2163–2186 manager view, :3228–3250 operative view): title "{job number} {site name} – {schedule label}" or "{manager booking title} – {schedule label}", start and end from calendarBlock and scheduleLabel (Models/OperativeBookingInterval.swift :58, :144, :214; ManagerScheduleInterval.swift :65, :126), worked out in the phone's calendar; for a Google or Outlook compose link with several bookings, ScheduleCalendarExport.swift packedEvent (:288–309) packs the week into one event: "Project Planner — {d MMM}–{d MMM}", details "This week's Project Planner bookings:" then one line per booking "{EEE d MMM}  {HH:mm}–{HH:mm}  {title}"; empty week "No bookings this week to add." (MyScheduleView.swift :2191). Web: lib/scheduling/bookingCalendarExport.ts bookingCalendarBlock (:72, from the browser's local midnight, :76), scheduleLabel (:94), bookingsToCalendarEvents (:106: title "{location} – {label}" :116, notes as description :117, uid pp-booking-{id}@projectplanner :115), an .ics with floating local times (:128, :133), single-event Google / Outlook links (:171, :182), weekCalendarFilename my-schedule-{yyyy-MM-dd}.ics (:203); the button's messages in components/schedule/AddWeekToCalendarButton.tsx.
OWNER QUESTION Q130 (P147): should each calendar event carry the booking's notes? Web puts them in the event details; the iPhone does not. Trade-off: the notes are then copied into the person's own calendar, which may be a personal one or synced to Google or Outlook, outside the company's control. Recommended: include them, as web does ([Likely] — the owner's call).
OWNER QUESTION Q132 (P147): should each event carry a stable id (web: pp-booking-{id}@projectplanner), so adding the same week twice does not double it in a calendar that honours the id? The iPhone sends none. Recommended: yes.
OWNER QUESTION Q133 (P147): should an operative booking whose job has not loaded still be added? The iPhone leaves it out (MyScheduleView.swift :2175–2176, :3231–3232); web keeps it with bookingJobLabel's fallback. Recommended: yes, never leave a booking out.
Two more differences for you to ask the owner about the same way (one question each, with your recommendation):
- The title: web uses booking.displayTitle, else the job label (bookingCalendarExport.ts :113); the iPhone uses "{job number} {site name}" for site bookings and managerSelfBookingTitle for a manager's own day.
- Several bookings to Google or Outlook: web opens a link only for a single booking and downloads an .ics for several (AddWeekToCalendarButton.tsx); the iPhone packs the week into one compose event (packedEvent). Note the packed event's start and end are the FIRST booking's (ScheduleCalendarExport.swift :289–293, :308), so it covers only that booking's slot in the calendar.
Ask: scheduleCalendarEvents({ bookings, managerBookings, jobs, policy, timeZone, weekStart }) → [{ id, title, startIso, endIso, details }] (moments ISO-8601 UTC, worked out in the organisation's zone; the block and label as both apps do today; details by Q130, id by Q132, missing jobs by Q133), scheduleCalendarPackedEvent(events, timeZone) → { title, startIso, endIso, details } (the iPhone's packed week), scheduleCalendarFileName(weekStart) and SCHEDULE_CALENDAR_TEXT (the empty-week line and the button's result messages). Compare web's and the iPhone's block and label on the fixtures; any difference is an owner question.
Fixtures: a full-day, an AM, a PM, a custom-hours and an overtime booking in Europe/London; a booking across the clocks-change weekend (last Sunday of March) in Europe/London and one in Pacific/Auckland; a manager office day; a week of three bookings packed; a week of one booking packed (the event itself, as the iPhone) and of zero (the empty-week line); an operative booking whose job is missing (by Q133).
Unblocks: Android wave 8 slice 8 (My Schedule "Add to calendar": the events written with CalendarContract, or an .ics share).

P148 — Forced-update and unsupported-phone words
"Update required", "This version of Project Planner is no longer supported. Update the app to keep using it." and the store button are Swift text (iOS ForcedUpdateView.swift :19, :23, :29 "Open the App Store") and Android strings (strings.xml :38–40, "Open the Play Store"). Web's own forced-update screen, if it has one, has its own words.
Ask: APP_UPDATE_REQUIRED_TEXT = { title, body, storeButton: { ios, android } } next to appUpdateRequired (lib/canonical/platformConfig.ts). Compare web's words; any difference is an owner question. Low priority: if it delays the release, leave it for the next one and say so.
Fixtures: the text.

P130 (e), the file name — a shared personal site audit PDF's name (Android known issue #78 (6))
WEB_PROMPT_P130_P142.md P130 (e) asked for personalSiteAuditProgressText and PERSONAL_SITE_AUDIT_SAVE_REFUSED_MESSAGE; it left out the file name. Web (components/site-audit/PersonalSiteAudits.tsx :97) and iOS (Views/SiteAudit/PersonalSiteAuditViews.swift :200) already agree: personal-site-audit-{audit.date, or "audit" when blank}.pdf. Android names it site-audit-{id}-….pdf meanwhile.
Ask: personalSiteAuditPdfFileName(audit) → that name, with any character a file name cannot hold replaced, capped at 255 UTF-8 bytes like P130 (f)'s fileName. No owner question.
Fixtures: a dated audit; a blank date; a date with a slash.
Unblocks: Android names the shared PDF as the other apps do (closes known issue #78 (6)).

REPORT BACK: PR link, new version, the exports added (P149 first), the existing exports reused, the owner's answers to Q130, Q132, Q133 and the two unnumbered calendar questions (and any new one), any web/iOS difference you stopped on, and the iOS hand-off file name. End with one line the owner can copy: "rulebook X.Y.Z merged".
```

---

## PART B — paste into the iOS chat

```text
Task: two parts. Step 1 is iOS-only, needs no earlier prompt and nothing from web, so it can go at once. Step 2 waits until web ships the release for Android proposals P149, P147, P148 and P130 (e) (Android's WEB_PROMPT_P143_P149.md PART A2). Own branch and PR per step, this repo's normal process, independent review, no merge without the owner.

Rules: nothing the user sees changes unless named below or answered by the owner in web's release (read web docs/ios-handoff/LATEST.md for <VERSION> and the owner's answers to Q130, Q132 and Q133). If the engine has no answer, show "Couldn't load the rules — try again" or hide the item; never fall back to the old Swift. No Firebase setting, rules or Cloud Function change. App Check enforcement is not switched on by anything here.

STEPS

1. P146, iOS part (now): Project Planner/PrivacyInfo.xcprivacy declares six collected types (Name, Email, Phone number, Photos or videos, User ID, Other user content). The app also sends diagnostics (ClientErrorReporter → clientErrors: kind, code, route, build, a hash of the message) and stores financial info (pay rates; VAT and UTR numbers). Ask the owner, then add NSPrivacyCollectedDataTypeOtherDiagnosticData (or CrashData, whichever matches what is sent) and NSPrivacyCollectedDataTypeOtherFinancialInfo, linked, not tracking, purpose App functionality, and extend ProjectPlannerTests/ReleaseReadinessTests.swift testThePrivacyManifestDeclaresTheRequiredReasonAPIs (:31–44) to expect them. If web has shipped P146's shared list (PART A1), check the manifest against it and list any difference.
2. After A2 (in its own "Sync rulebook <VERSION>" PR first: scripts/sync-rulebook-from-web.sh; rulebook-guard must pass). Add a CanonicalBusinessEngine wrapper for each new export, run old and new side by side on every new contract fixture and list each difference; stop on any the hand-off does not name. Then switch and delete the Swift copy:
   - P147: MyScheduleView.swift weekExportEvents (:2163–2186, :3228–3250) → scheduleCalendarEvents (organisation's zone; details by Q130, id by Q132, missing jobs by Q133); ScheduleCalendarExport.packedEvent (:288–309) → scheduleCalendarPackedEvent; "No bookings this week to add." (:2191) → SCHEDULE_CALENDAR_TEXT.
   - P148: ForcedUpdateView.swift :19, :23, :29 → APP_UPDATE_REQUIRED_TEXT.
   - P130 (e): PersonalSiteAuditViews.swift :200 → personalSiteAuditPdfFileName.
   - P149: send APP_CHECK_HEADER on POST /api/account/delete (AccountDeletionClient.swift :185), as MaterialRequestEmailClient does (:217); the route still answers without it while enforcement is off.
3. Prove it: build and tests green; contract fixtures pass; screenshots before / after of "Add to calendar" for a week of three bookings in Apple Calendar and the Google packed event, the forced-update screen, and a shared personal audit PDF's name.

REPORT BACK: PR links, the side-by-side differences, screenshots.
```

---

## Summary

| Proposal | One line | Part | What Android does after it lands, and what it unblocks |
|---|---|---|---|
| P1, P8, P41, P37, P38, P5 | Already asked (reminder block; `WEB_BRIEFS_P1_P8_P10.md`, `WEB_PROMPT_P36_P59.md` PART A items 10, 12, 13, `WEB_BRIEFS_P2_P11.md`) | reminder | P1: slice 2's blocking cases, then the first tester build (Q122). P8 + the owner's rules deploy: slice 7 (error reports). P41 + P37: slice 5 (push token). P38: the sign-out words. P5: slice 6's number on pushes |
| P143 | Play link names `us.projectplanner.android`; optional store-id constants (`appStoreLink`) | A1 | (a) nothing to sync: the website's badge opens the real listing. (b) Android's forced-update button (`GateScreens.kt` :126–129) takes its link from the rulebook in a sync PR |
| P144 | Public deletion page; what deletion removes and keeps | A1 | Slice 4's `PLAY_DATA_SAFETY.md` answers 1.4 and 1.5 redone in a docs PR; owner step O5 uses the page's link. If (b) is in the legal pack, Android re-syncs it (`sync-legal-pack-from-web.mjs`) in its own PR |
| P145 | Processors list names Android and Play Integrity; company name spelled once (Q126) | A1 | Nothing to sync (Android's terms page links web's list); a legal-pack change is re-synced in its own PR |
| P146 | One data-collection list; iOS adds diagnostics and financial info | A1, B | Slice 4's Data safety answers checked against the list and made final (with P8 and P144) |
| P149 | `APP_CHECK_HEADER`, the phone routes list, "enforce only after both phones send it" | A2, B | Android sends the header on Delete my account (a small PR after the sync), before the owner decides on enforcement (Q123) |
| P147 | `scheduleCalendarEvents`, `scheduleCalendarPackedEvent`, file name and words (Q130, Q132, Q133) | A2, B | Slice 8: My Schedule "Add to calendar" (Q125: not in the first release) |
| P148 | `APP_UPDATE_REQUIRED_TEXT` | A2, B | Android's forced-update words (`strings.xml` :38–40) come from the rulebook; slice 2's word-for-word test uses them |
| P130 (e) | `personalSiteAuditPdfFileName` | A2, B | The shared personal audit PDF is named as on the other apps; closes known issue #78 (6) |

⏳ Waiting on the owner's go-ahead for Q124 (this prompt is written per its recommended answer) · Next: the owner pastes the reminder block, then A1, A2 and PART B in order · Your move: paste the reminder block into a web chat now; when web reports a version, type `rulebook <VERSION> merged` here.
