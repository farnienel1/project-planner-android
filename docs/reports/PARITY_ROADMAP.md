# Parity roadmap: bringing Android level with the iPhone through the shared rulebook

Written 14 Dec 2026 from the Android chat. Docs only.

Checked against: web `main` `5ff59d8f` (11 Dec, rulebook 1.122.3), iOS `main` `9ca3b11` (12 Dec, its mirror is 1.122.3), Android `main` `0a22aef` (mirror 1.122.2). [Certain: `git log` of each read-only clone after `git fetch`.]

**The rule this plan follows** (your ruling, 14 Dec 2026). Android matches the iPhone exactly. Where Android shows something differently from the iPhone, that is a question for you, not a plan. Where the iPhone works a rule out in Swift, the rule moves into web's rulebook first (`lib/canonical`), and then both phones call it. Android never writes its own copy (AGENTS.md hard rules 1–3).

**How "shipped" was decided.** A proposal counts as shipped only if the function (or code) it asks for is on web `main` (`lib/canonical`, `lib/canonical/dist/canonical-manifest.json`) or, for an iPhone-only proposal, on iOS `main`. Nothing else counts. You do not need to remember what you pasted.

## The short version

1. **Almost nothing sent from Android has shipped yet.** Of the 13 prompt files, only P17 has fully shipped, and P14, P16, P18, P19, P22 and P24 have partly shipped. Everything else (P12, P13, P20–P182) is still waiting. P170 was never used. [Certain: web's packed rulebook 1.122.3 has exactly the same 2,533 function names as Android's 1.122.2 (compared name by name), and every function name the prompts ask for was searched for and is missing (list below). Since 5 Dec, web's commits name only P16, P17 and P19.]
2. **So every prompt file below still needs to be pasted**, except `P17_PROMPTS.md`.
3. **Paste in the order of the numbered steps** in "The sending order". One paste per step. Wait for each web pull request to merge before the next paste.
4. **Then Android catches up** after each web release (section B), finishes its own checks (section C), and you do the phone, Mac and release-build checks (section D).

## A. Every prompt file: what it asks for, what it unblocks, and whether it shipped

"Look for" is the function name to search for in web `lib/canonical/dist/canonical-manifest.json` (or the Android chat does it for you when you type `rulebook <VERSION> merged`). If it is there, that part has shipped.

| File | What it asks web (and then iOS) for | Android checklist rows and known issues it unblocks | Look for | Status at web `5ff59d8f` / iOS `9ca3b11` |
|---|---|---|---|---|
| `P17_PROMPTS.md` | P17: which tabs and pages a person gets | A9, A51, A58 | `navigationPages`, `canOpenNavigationPage`, `NAVIGATION_PAGE_KEYS` | **Shipped** [Certain: in web 1.119.1 (#550); iOS calls them (`Core/Rulebook+NavigationPages.swift`, `Core/UserStore.swift`); Android calls them (`MenuRulesTest`, `TabBarOrderTest`)]. Nothing to paste. |
| `MORNING_PROMPT_P20_P35.md` | The iPhone's remaining Swift-only rules: sign-in form messages (P12), second-trial block (P13), roster fold (P18 rest), annual leave display (P20), people lists (P21), pay (P22), organisation settings (P23), Home, warnings, wholesalers (P24), remembered organisation (P25), jobs and deadlines (P26), materials and qualifications (P27), site audits and H&S (P28), menu and leave report (P29), clients and job types (P31–P35) | A2, A4, A8, A11, A12, A13, A26, A39, A41, A44, A52, A53, A54, A61, A62, A63, A64, A65, A66, A70, A71, A72, A74, A75; known issues #10, #11, #14, #17, #20, #22–#28, #31, #32, #35, #42, #43, #46, #73, #77, #78, #79 | `loginFormMessages`, `trialLoginBlockMessage`, `rosterFoldFromUserDocuments`, `dailyOverviewMayPublish`, `leaveDisplaySpans`, `rosterListFilter`, `timesheetsLandingIsAdmin`, `organisationRoleCounts`, `defaultHomeMetrics`, `siteAuditsForViewer`, `leaveReportFirstDayKey`, `canViewClients` | **Not shipped** (P12, P13, P18 rest, P20–P35) [Certain: none of those names is in 1.122.3]. **Partly shipped before it was written:** P14, P16 (`dailyOverviewDay`), P18 most (`englishDayKeyText`, `bankHolidaysForRegion`), P19 (`worksCardProgress`), P22 part (`agreedManagerSuggestions`), P24 part (`homeOverviewMetrics`) [Certain: all in 1.122.3]. |
| `WEB_PROMPT_P36_P59.md` | Writes and their foundations: Firestore-ready dates in the create builders (P51), the booking save plan (P53), **booking and leave notices and their row id `notificationDocumentId` (P55)**, the leave request check (P56); then push tokens (P41), write timings (P37), sign-out words (P38), organisation switching (P46, P47), Settings header (P43), job location (P49), leave adjustments (P50), profile photo (P58), offline ids (P39, P59), Home additions (P24 (a)–(g)) | A8, A11, A12, A14–A19, A28, A30, A31, A33, A38, A39, A61, A80, A81 (new bookings and leave requests: wave 3 slices 4–5); known issues #23, #39, #40, #43, #44, #46, #48, #49, #50, #53, #91 | `notificationDocumentId`, `bookingCreatedNotice`, `holidayRequestNotice`, `bookingSavePlan`, `leaveRequestCheck`, `pushTokenWriteFields`, `sessionPersonForOrganization`, `organizationSwitcherRows`, `settingsProfileHeader`, `jobSiteLocation`, `annualLeaveAdjustmentsForYear`, `profilePhotoWriteFields` | **Not shipped** [Certain: none in 1.122.3]. |
| `WEB_PROMPT_P60_P74.md` | Editing bookings: offline Replace refusal words (P60), the `userEmails` claim (P61), overtime reopen notice (P72), PAYE note (P73), slot choices (P74), a firm booking's people (P75) | A18, A26, A32, A33, A34, A81; #53, #55, #58, #59, #67 | `overtimeReopenedNotifications`, `parseUserEmailClaim`, `bookingPersonIsPayeOnDay`, `editSlotChoices`, `subcontractorBookingPeopleWriteFields` | **Not shipped** [Certain]. |
| `WEB_PROMPT_P62_P71.md` | Wave 4: dates in builders (P62), notice words (P63), warnings dismiss (P64), approver leave changes (P65), task files (P66), deadlines (P67, PART A2), materials and wholesalers (P68, P69), reminders (P70), offline ids (P71) | A34, A42, A43, A48, A50, A77; #65–#68, #73, #108, #109 | `taskCreatedRecipients`, `qualificationDismissWriteFields`, `taskAttachmentStoragePath`, `wholesalerFields`, `materialRequestEmailPayload`, `deadlineListMerge`, `deadlineReminderPlan` | **Not shipped** [Certain]. |
| `WEB_PROMPT_P76_P77.md` | Edit booking's leave clash rows (P76); Delete my account's phone side (P77) | A4, A22, A31, A32; #60, #62 | `leaveConflictDetail`, `leaveCheckPerson`, `accountDeleteResponse`, `accountDeleteRequestError` | **Not shipped** [Certain]. |
| `WEB_PROMPT_P78_P83.md` | Catalogue CSV upload matching (P83, urgent), opening stored files (P78), WhatsApp message input (P79), who may report a file (P80), qualification rows (P81), catalogue pieces (P82) | A24, A49, A50, A69; #64–#68, #71, #72, #78 | `materialCatalogueImportPlan`, `storedFileTarget`, `personSignatureName`, `fileReportAllowed`, `qualificationExpiryRowsForOperatives`, `materialCategorySuggestions` | **Not shipped** [Certain]. |
| `WEB_PROMPT_P84_P94.md` | Pay: timesheet lines (P84), the timesheet document (P85), the signed copy (P86), pay notices (P87), export (P88), weekly report sections (P89), dates in pay builders (P90), offline ids (P91), claim evidence (P92), "Pay details not loaded" (P93), claim report words (P94) | A36, A65, A66, A67, A68, A69; #70, #71, #72, #76, #78 | `timesheetPayrollLines`, `timesheetSavePlan`, `timesheetSignedSnapshot`, `timesheetSubmittedNotice`, `timesheetExportRunGroups`, `weeklyReportSections`, `payInputsGate`, `photoJpegFitPlan` | **Not shipped** [Certain]. |
| `WEB_PROMPT_P100_P115.md` | Wave 6, people and admin: Add user (P100), company notices (P101), Edit user (P102), Delete user (P103), server routes (P104), operatives row (P105), trades (P106), firms (P107), clients (P108), jobs (P109), share links (P110), settings writes (P111), leave report (P112), offline ids (P113), server time (P114), qualifications save (P115) | A40, A46, A47, A55, A56, A57, A59, A60, A71, A73, A76; #33, #73, #75, #76 | `inviteUserWrites`, `companyActivityNotice`, `userEditSavePlan`, `userDeleteReadPlan`, `operativeRowForAccount`, `tradeSuggestions`, `subcontractorFields`, `clientFields`, `jobFields`, `serverTimestampFields`, `operativeQualificationSavePlan` | **Not shipped** [Certain]. |
| `WEB_PROMPT_P130_P142.md` | Wave 7, site: audits (P130, P131), variations (P132, P140), site notices (P133), H&S (P134–P138), site map (P139), offline ids and server time (P141, P142); and older items P116, P117, P97, P118, P122, P126, P127 | A25, A44, A52, A53, A54, A76; #71–#79 | `siteAuditFields`, `SITE_AUDIT_TYPES`, `variationFields`, `siteActivityNotice`, `healthSafetyStoragePath`, `VARIATION_WORKBOOK_TEXT`, `paymentRunModeChange`, `orgComplianceZipSelection`, `SUBCONTRACTOR_DOCUMENT_TEXT`, `uploadExtensionForContentType` | **Not shipped** [Certain]. P117's `dataParitySummary` exists but the change asked (an answer when nothing was compared) is not in web's changelog [Likely]. |
| `WEB_PROMPT_P143_P149.md` | Release: the Play link (P143), a public account-deletion page (P144), processors list names Android (P145), one data-collection list (P146), calendar export (P147), forced-update words (P148), App Check on routes (P149), audit PDF file name (P130 (e)); plus a status check of **P1, P8, P41, P37, P38, P5** (forced update, error reports, push) | A4, A27, A78; release form answers (`docs/release/PLAY_DATA_SAFETY.md`); #77, #78 | `appStoreLink`, `APP_UPDATE_REQUIRED_TEXT`, `APP_CHECK_HEADER`, `scheduleCalendarEvents`, `personalSiteAuditPdfFileName`; for P143 the Play link in web `lib/marketing/content.ts` :5 | **Not shipped** [Certain: `PLAY_STORE_URL` still ends `id=us.projectplanner` at :5; none of the names in 1.122.3; P1's `minimumAndroidBuild` and P8's Android error platform are not in `lib/canonical`]. |
| `WEB_PROMPT_P150_P166.md` | Packing five existing functions for Warnings (P166, A1), same-email ids (P165), leave note line (P159), days text (P160), task search and pruning (P153, P154), menu names (P155), auth-claims marker (P158), job day list and group bookings (P157), queued-change overlay (P152), retry timer (P150), rules metadata (P156, only if Q144 is yes); iPhone-only P161 | A9, A10, A18, A29, A34, A42, A61, A72, A81; #53, #87–#89, #91–#93, #96, #97, #99, #107–#109 | `labourPersonFromUser`, `leaveCoverageRowsForDays`, `holidayDecisionNoteLine`, `formatLeaveDays`, `taskSearch`, `pruneTaskFilters`, `navigationLabel`, `authClaimsMarkerVersion`, `jobScheduleDayList`, `offlinePendingBookingOverlay`, `offlineRetryPlan` | **Not shipped** [Certain]. P161 (iPhone): not shipped [Certain: `OrganisationSettingsHubView.swift` :166 still passes `isRosterAdmin`]. |
| `WEB_PROMPT_P169.md` | On-site hours from the two clock times (P169) | #114 | `onSiteHoursBetween`, `onSiteHoursLabel` | **Not shipped** [Certain]. |
| `WEB_PROMPT_P172_P176.md` (new, this PR) | The save wait folded into P37's `WRITE_TIMING.writeAckMs`, with the "not confirmed" time and words (P173), overtime ⚙ rate choices (P174), Date Overview's year (P175), inbox order (P176, optional), Storage rules operative flag (P172, PART A2), the feedback guide names Android (P171, PART A3) | A26, A68, A78, A79, A80; #86, #120, #127, #128, #132, #137; PR #158's Storage finding | `WRITE_TIMING`, `SAVE_CONFIRMATION_TEXT`, `overtimeCogRateChoices`, `dateOverviewPickerRange`, `sortInboxNotifications` (names may differ: the web chat reports them); P172 in `storage.rules` `isOperativeHere`; P171 an Android column in `docs/design/feedback/feedback-sounds-haptics-guide.md` | **Not shipped** [Certain]. P171 was numbered earlier (`WAVE8_PLAN.md` :188) but never in a prompt. |
| `IOS_PROMPT_P177_P182.md` (new, this PR) | iPhone only: bounded saves (P177), named controls (P178), the organisation's zone on every date picker (P179), leave defaults through the rulebook (P180), Tasks with no rule answer (P181), the week with no rule answer (P182, optional), the pay profile through the rulebook (P167), weekend shading from the rulebook (P168) | #111, #116, #119, #122, #126, #128, #135, #137; launch checklist 6.6 | Checked in iOS `main` (see the file) | **Not shipped** [Certain: each Swift line is still there at `9ca3b11`]. P167 and P168 were numbered earlier but never in a prompt. |

**Which prompt unblocks the most, and is P55 first?** [Certain: counted from the parity checklist's "Waits on" column and the open known issues, `docs/ANDROID_PARITY_CHECKLIST.md` and `docs/ANDROID_KNOWN_ISSUES.md` on `0a22aef`.]

- By count, the morning prompt unblocks the most (24 checklist rows, 22 open known issues). `WEB_PROMPT_P36_P59.md` comes second (16 rows in the "Waits on" column, A31 among them, and 11 known issues; it also unblocks the booking flows A28 and A30, whose rows name no proposal).
- But **P55 (`notificationDocumentId`) and P51 (dates in the create builders) are foundations**: later proposals reuse them. P55's row id is named by P63, P72, P87, P101 and P133 and by the wave 4, 6 and 7 plans; P51's date convention by P62, P90, P114 and P142. Without them, those later releases have to guess or wait.
- So the belief is **right, with one correction**: P55 goes in the first release, **together with P51, P53 and P56**, which is how `WEB_PROMPT_P36_P59.md` already asks for it ("first: P51, P53, P55, P56"). The morning prompt goes straight after.
- P166 (`WEB_PROMPT_P150_P166.md` PART A1) is small, needs nothing earlier, and unblocks the Warnings page's unbooked and leave rows, so it goes second.

## The sending order (one paste per step)

How each step works: open a **new chat** in the repository named, paste the part named from the file named (from Android `main`, `docs/reports/`), let it finish, get its independent review, and **merge its pull request when the checks are green**. Then type `rulebook <VERSION> merged` in the Android chat (for example `rulebook 1.123.0 merged`) and go to the next step. iOS steps come after the web step they depend on.

1. Open a **web** chat. Paste **PART A** of `WEB_PROMPT_P36_P59.md`. It does P51, P53, P55 and P56 first, then the rest. Wait for its PR to merge, then tell me the version.
2. Open a **web** chat. Paste **PART A1** of `WEB_PROMPT_P150_P166.md` (P166). Wait for its PR to merge, then tell me the version.
3. Open a **web** chat. Paste **PART A** of `MORNING_PROMPT_P20_P35.md`. Wait for its PR to merge, then tell me the version.
4. Open a **web** chat. Paste the **"Reminder: already asked"** block of `WEB_PROMPT_P143_P149.md` (P1, P8, P41, P37, P38, P5). It only reports. For each item it says is missing, paste the original brief it names (`WEB_BRIEFS_P1_P8_P10.md` for P1 and P8, `WEB_BRIEFS_P2_P11.md` for P5) into a new web chat, one at a time, and wait for each PR to merge.
5. Open a **web** chat. Paste **PART A** of `WEB_PROMPT_P78_P83.md` (P83 urgent first). Wait for its PR to merge, then tell me the version.
6. Open a **web** chat. Paste **PART A** of `WEB_PROMPT_P60_P74.md`. Wait for its PR to merge, then tell me the version.
7. Open a **web** chat. Paste **PART A** of `WEB_PROMPT_P76_P77.md`. Wait for its PR to merge, then tell me the version.
8. Open a **web** chat. Paste **PART A** of `WEB_PROMPT_P62_P71.md`. Wait for its PR to merge, then tell me the version.
9. Open a **web** chat. Paste **PART A2** of `WEB_PROMPT_P62_P71.md` (deadlines, P67). Wait for its PR to merge, then tell me the version.
10. Open a **web** chat. Paste **PART A** of `WEB_PROMPT_P84_P94.md` (P90 first). Wait for its PR to merge, then tell me the version.
11. Open a **web** chat. Paste **PART A1** of `WEB_PROMPT_P100_P115.md`. Wait for its PR to merge, then tell me the version.
12. Open a **web** chat. Paste **PART A2** of `WEB_PROMPT_P100_P115.md`. Wait for its PR to merge, then tell me the version.
13. Open a **web** chat. Paste **PART A1** of `WEB_PROMPT_P130_P142.md`. Wait for its PR to merge, then tell me the version.
14. Open a **web** chat. Paste **PART A2** of `WEB_PROMPT_P130_P142.md`. Wait for its PR to merge, then tell me the version.
15. Open a **web** chat. Paste **PART A3** of `WEB_PROMPT_P130_P142.md`. Wait for its PR to merge, then tell me the version.
16. Open a **web** chat. Paste **PART A1** of `WEB_PROMPT_P143_P149.md`. Wait for its PR to merge, then tell me.
17. Open a **web** chat. Paste **PART A2** of `WEB_PROMPT_P143_P149.md`. Wait for its PR to merge, then tell me the version.
18. Open a **web** chat. Paste **PART A2** of `WEB_PROMPT_P150_P166.md`. Wait for its PR to merge, then tell me the version.
19. Open a **web** chat. Paste **PART A3** of `WEB_PROMPT_P150_P166.md`. Wait for its PR to merge, then tell me the version.
20. Only if you answer Q144 "yes": open a **web** chat and paste **PART A4** of `WEB_PROMPT_P150_P166.md` (a Firestore rules change you deploy yourself from its steps). Wait for its PR to merge, then tell me.
21. Open a **web** chat. Paste the web part of `WEB_PROMPT_P169.md`. Wait for its PR to merge, then tell me the version.
22. Open a **web** chat. Paste **PART A** of `WEB_PROMPT_P172_P176.md`. Wait for its PR to merge, then tell me the version.
23. Open a **web** chat. Paste **PART A2** of `WEB_PROMPT_P172_P176.md` (P172, Storage rules). Wait for its PR to merge; deploy the Storage rules yourself from its steps; then tell me.
24. Open a **web** chat. Paste **PART A3** of `WEB_PROMPT_P172_P176.md` (P171, the feedback guide; docs only). Wait for its PR to merge, then tell me.

**iPhone steps.** Each one goes after the web step it names has merged. They can run while the next web step runs. Put that web release's version where the prompt says `<VERSION>`.

25. After step 1: open an **iOS** chat, paste **PART B** of `WEB_PROMPT_P36_P59.md`. Wait for its PR to merge, then tell me.
26. After step 3: open an **iOS** chat, paste **PART B** of `MORNING_PROMPT_P20_P35.md`. Wait for its PR to merge, then tell me.
27. After step 5: open an **iOS** chat, paste **PART B** of `WEB_PROMPT_P78_P83.md`. Wait for its PR to merge, then tell me.
28. After step 6: open an **iOS** chat, paste **PART B** of `WEB_PROMPT_P60_P74.md`. Wait for its PR to merge, then tell me.
29. After step 7: open an **iOS** chat, paste **PART B** of `WEB_PROMPT_P76_P77.md`. Wait for its PR to merge, then tell me.
30. After steps 8 and 9: open an **iOS** chat, paste **PART B** of `WEB_PROMPT_P62_P71.md`. Wait for its PR to merge, then tell me.
31. After step 10: open an **iOS** chat, paste **PART B** of `WEB_PROMPT_P84_P94.md`. Wait for its PR to merge, then tell me.
32. After steps 11 and 12: open an **iOS** chat, paste **PART B** of `WEB_PROMPT_P100_P115.md`. Wait for its PR to merge, then tell me.
33. After steps 13 to 15: open an **iOS** chat, paste **PART B** of `WEB_PROMPT_P130_P142.md`. Wait for its PR to merge, then tell me.
34. After steps 16 and 17: open an **iOS** chat, paste **PART B** of `WEB_PROMPT_P143_P149.md`. Wait for its PR to merge, then tell me.
35. Any time: open an **iOS** chat, paste the section "For an iOS session" of `WEB_PROMPT_P150_P166.md` (P161). Wait for its PR to merge, then tell me.
36. Any time: open an **iOS** chat, paste **PART A** of `IOS_PROMPT_P177_P182.md`. Wait for its PR to merge, then tell me.
37. After step 21: open an **iOS** chat, paste the section "For an iOS session" of `WEB_PROMPT_P169.md`. Wait for its PR to merge, then tell me.
38. After step 22: open an **iOS** chat, paste **PART B** of `IOS_PROMPT_P177_P182.md` (P177, bounded saves). Wait for its PR to merge, then tell me.

If you want a first tester build sooner, move steps 16 and 17 (release) up to just after step 4. Nothing else changes.

## B. After each web release: Android catches up

1. You type `rulebook <VERSION> merged` in the Android chat.
2. The Android chat runs `scripts/sync-rulebook-from-web.sh --github` in its own branch and pull request titled **"Sync rulebook <VERSION>"**. That PR changes only the mirror (`docs/RULEBOOK.md`, the packed script, its `.sha256`, `canonical-manifest.json`, the fixtures). `mirror-intact` and `rulebook-parity` must pass.
3. Then, in separate PRs, it builds the screens that release unblocked (the rows in the table above), each calling the new function by name with its iOS twin named in the PR, and closes the known issues the release answers.
4. Each PR gets an independent review. You run the emulator tests it lists on your Mac.

## C. Android-only work still to do (no web or iOS needed)

1. **Large-text, dark-mode and small-phone tests (launch checklist 6.7, known issue #136).**
   - The screens #136 item (8) lists with no test yet: Site audits / Health & Safety, the Organisation settings hub, Sub contractors, Clients, Variations (5 screens; written on PR #191's branch, open).
   - The #191 review's list: at normal text on a 360 and a 412 dp phone, Un-approve, the timesheet status pill, the materials quantity badge and the day title's History and Send must stay on their words' line, as on the iPhone (review finding M1; tests pushed on #191 as `d6be56e`, fix to follow). [Certain: commit message of `d6be56e`.] The review's other notes were not posted on GitHub, so they are not listed here [Certain: PR #191 has no review or comments on GitHub].
   - #136 item (7) lists places where Android wraps or grows and the iPhone truncates or keeps a fixed size. Under the rule "Android matches the iPhone exactly", each of those is **a question for you** (keep the iPhone's look, or accept the difference), not a plan.
2. **Save wait (known issue #137):** a question for you, asked through web P173: Android waits 20 s on some saves where the iPhone waits 15 s or has no limit. No Android change until you answer.
3. **Release checks** (Android launch checklist section 5, all "doing"):
   - **e01 (5.1)** build number up by one for every build sent out, and the version in Settings matches: set up in PR #93; no build sent out yet.
   - **e03 (5.3)** the shrunk release build run on a real phone with the rules engine intact: CI builds it; your emulator run, then a real phone, still to do.
   - **e04 (5.4)** no debug logs, test accounts or debug App Check in the release build: CI checks the release manifest; final check before the first upload.
4. **Owner checks for launch checklist 6.6 and 6.7:**
   - **6.6** (phone in another time zone, PR #188): your phone check in a far time zone; and your choice for known issue #135 (date pickers ring the phone's "today": (a) leave it, (b) hide the ring, (c) our own calendar). The iPhone's own gap there is P179.
   - **6.7** (PRs #189, #190, #191): your phone checks at the largest text, dark mode, the smallest phone, Bold text, landscape, Wholesalers / Sub Contractors in the bar, and the edit-mode jiggle.

## D. The finish line

1. Every row in `docs/ANDROID_PARITY_CHECKLIST.md` Part A is ✅, and every open known issue is closed or answered by you.
2. Your checks on a real Android phone (the lists in each PR, launch checklist 6.6 and 6.7) and your emulator runs on your Mac (`./gradlew testDebugUnitTest`, `./gradlew :core:rulebook:connectedDebugAndroidTest`, `./gradlew :app:connectedDebugAndroidTest`).
3. A release build (`docs/release/RELEASE_GUIDE.md`, O1–O5 and "Before the first internal build").
4. **No Google Play submission until you say so** (AGENTS.md hard rule 5).

⏳ Waiting on you to paste step 1 · Next: the web chat's first release (P51, P53, P55, P56), then "Sync rulebook <VERSION>" here · Your move: paste PART A of `WEB_PROMPT_P36_P59.md` into a web chat.
