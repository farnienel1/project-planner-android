# Android parity (feature level, checked against the code)

**Audited:** 23 Dec 2026, Android `origin/main` at 67090d1b (rulebook mirror 1.133.0), iOS `project-planner-ios` at 2fd7027 (21 Dec), web `project-planner-web` at 8bebbf8 (23 Dec). Rulebook 1.139.0 is on branch `sync-rulebook-1.139.0` (not merged): it adds 84 exports.

**Method.** The 82-row `docs/ANDROID_PARITY_CHECKLIST.md` and `docs/ANDROID_KNOWN_ISSUES.md` were used as a map. Each claim below was checked against the Kotlin: is the page reachable (`app/.../ui/nav/PageRegistry.kt`, `MenuCatalog.kt`), does it read through `core/data` repositories, does it write, is a flag off, does a string tell the user "not on Android yet". Paths below are relative to `app/src/main/java/us/projectplanner/android/` unless they start with `core/` or `docs/`. It was not run on a device in this audit. Lines tagged [Likely] or [Guessing] were not traced to the end; everything else is [Certain] from the code.

**Status meanings.** Done: works against real data and matches iOS closely enough to ship (small listed differences allowed). Partial: usable, but parts are missing, read only, or differ from iOS. Missing: not on Android (page says "This part of the Android app arrives in a later update" or does not exist). N/A: web-only admin, or not applicable to Android.

## Counts

| Status | Rows |
|---|---|
| Done | 13 (2 of them not device-tested) |
| Partial | 80 (1 built but hidden by a flag) |
| Missing | 10 |
| N/A | 6 |
| **Total** | **109** |

(Checklist count for comparison: 2 of 82 rows ✅ (A3, A20) — the checklist's ✅ needs CI, review and the owner's device check, so it is stricter than "Done" here.)

## Ranked remaining work

### P0 (app unusable without it, or owner's 27 Dec core flows)

1. **Sync rulebook 1.139.0** (branch exists) — it unblocks most P0/P1 items below (P232, P234, P330, P370, P380, P381, P400, P401, P410, P411, P440).
2. **Timesheets: own timesheet sign + submit** (A65) — read only today; 1.139.0 adds `timesheetSavePlan`, `timesheetSignedSnapshot`, `timesheetPayrollLines`, `timesheetSubmittedNotice` (P232, P234).
3. **Timesheets: labour hours lines on a sheet** (A65/A67) — "Hours from bookings are not shown on Android yet"; unblocked by `timesheetPayrollLines` (P232).
4. **Timesheets: manager "Sign off & finalise"** (A67) — button disabled; unblocked by P232/P234; ⚙ amount edit still waits on **P233** (not in 1.139.0).
5. **Warnings: unbooked-labour and annual-leave rows** (A34) — not listed (the likely main cause of "Warnings showed 0 / far fewer" [Likely]); wrappers built, inputs wait on **P166 / P64** (not in 1.139.0).
6. **Warnings: High / Medium / Low counts and legend** (A34) — unblocked by `warningSeverityCounts`, `WARNINGS_PRIORITY_LEGEND_TEXT` (P380, 1.139.0).
7. **H&S: issuing toolbox talks + library** (A54) — managers cannot issue; waits on **P470** (not in 1.139.0).
8. **H&S: Overdue badge, scheduled/sent split, hide future-published talks from "Assigned to me"** (A54) — waits on P360/P361.
9. **H&S: signed talk PDF, Remind pending, uploads** (A54) — waits on P471/P472/P473.
10. **Annual leave: "Upcoming leave" and "Your requests" sections** (A61) — waits on P482.
11. **Annual leave: remove another person's approved leave + "booked for you" notice** (A63) — unblocked by `OTHER_LEAVE_REMOVE_COPY`, `holidayBookedForYouNotice`, `holidayCancelledByManagerNotice` (P411, 1.139.0).
12. **My Schedule: "Another booking this day" prompt** (A27) — unblocked by `secondBookingPrompt` (P370, 1.139.0).
13. **Operative Deadlines** — "Your deadlines aren't on Android yet" for operatives (`res/values/strings_*` `deadlines_operative_not_yet`).
14. **Booking delete: trash on a clash row, booking-cancelled + overtime-reopen notices** (A34, A32) — `bookingCancelledNotices` now in 1.139.0; overtime reopen still waits on **P72**.
15. **Projects/Small works: "Jobs couldn't be matched to you"** for operatives (A37) — unblocked by `worksListUnmatchedOperative` (P330, 1.139.0).
16. **Owner device test of every core flow** (Home, schedule, warnings, H&S signing, leave, timesheets) — nothing in this list is device-verified in this audit.

### P1 (iOS parity)

1. Materials Order emails — built, hidden by `ORDER_EMAILS_SHOWN = false` (`ui/materials/MaterialSendListController.kt:475`); 1.139.0 has P400/P401/P440 (`materialOrderWholesalerCheck`, `partitionMaterialsForResend`).
2. More sheet row details (counts under rows) — `mainMenuRowDetails` (P381, 1.139.0).
3. Timesheet export by email + PDF (A66) — `timesheetExportEmailBatches` (1.134.0 in 1.139.0 mirror); PDF waits on P235.
4. Clients list/detail/new/edit (A45) — page shows "coming later"; waits on P36.
5. Job types (A45) — "coming later"; waits on P36.
6. Weekly report: generate Excel + PDF and share (A35).
7. Book labour: book fully unbooked people from the day (A28) — waits on P214/P166.
8. Site map: a real map with pins and placement (A44).
9. Deadlines: reschedule, edit, timeline (A43).
10. Variations: editor and Excel export (A52) [Likely: read only + export present, editor missing].
11. Site audits: create job audits (A53).
12. Tasks hub filters as iOS (A42, known issue #126).
13. Leave defaults editing (A73) — P111/P113.
14. Material cut-off time editing (A75).
15. Qualifications editor/picker (A59).
16. Subcontractor editors and documents (A46).
17. Local reminders: material cut-off, qualification expiry, deadlines (A77) — iOS only; waits on P243.
18. Login form messages from the rulebook (A2) — waits on P12 / P450.
19. Forced-update gate for Android (A4) — waits on web P1 (`minimumAndroidBuild`).
20. Overtime report PDF, cog sheet (A68).
21. Line-manager peer notice on leave decisions (A62, known issue #203 b).

### P2 (polish)

1. Design-system details (tile sizes, lifted shadows; known issue #140) (A1).
2. Help topics as a sheet with Done, not pages (A23).
3. Home date line, chips, admin metrics fine detail (A11, A12).
4. H&S Hub tiles stack above 1.3× text (A54).
5. Sounds/haptics, welcome chord check (A78).
6. Data health panel owner check (A25).
7. App lock owner check (A6).
8. Mirrored iOS test suites and snapshot tests (A82).

## Feature table

Columns: iOS / Web = the platform has it (Y), does not (—), or partly (part).

### Auth & onboarding

| Feature | iOS | Web | Android status | Priority | Evidence (Android) | What's missing / blocker |
|---|---|---|---|---|---|---|
| Sign in (email + password) | Y | Y | Partial | P0 | `ui/auth/SignInScreen.kt`, `SignInViewModel.kt` | Works; form messages worded in Kotlin (`AuthFormValidation.kt`), not the rulebook — waits on P12 / P450 |
| Password reset | Y | Y | Done | P0 | `ui/auth/PasswordResetScreen.kt`; checklist A3 ✅ | — |
| Gates: deactivated, subscription lapsed, no organisation, org deleted | Y | Y | Partial | P0 | `ui/gates/GateScreens.kt` | Layout as iOS; forced update inert until web P1 `minimumAndroidBuild` |
| Customer terms acceptance | Y | Y | Partial | P0 | `ui/legal/` | One part missing (A5 row) |
| App lock / privacy cover | Y | — | Partial | P2 | `ui/applock/` | Built, owner emulator check pending (A6) |
| Sign-out confirmation with queued changes | Y | Y | Done | P0 | `ui/gates/SignOutWords.kt`, `ui/offline/SyncQueueSheet.kt` | — |
| Delete my account (Play requirement) | Y | Y | Partial | P0 | `ui/settings/DeleteMyAccountScreen.kt` (registry `Routes.DELETE_MY_ACCOUNT`) | Built; checklist 🟡 pending checks |

### Organisation & permissions

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Role-based pages (`navigationPages`) | Y | Y | Done | P0 | `ui/nav/MenuCatalog.kt:282` `sectionsFor(pages)`; `MenuRules.kt` | — |
| Switch organisation | Y | Y | Partial | P0 | `ui/switchorg/SwitchOrganisationScreen.kt` | Minor differences (A8) |
| Main shell: bottom bar, role tabs, edit bar | Y | part | Partial | P0 | `ui/tabs/MainTabs.kt`, `TabBarViewModel.kt` | A9 detail; role-preview banner [Likely] missing |
| More sheet (NAVIGATE/TOOLS/TEAM/APP) | Y | Y | Partial | P1 | `ui/nav/MenuCatalog.kt:253-280` | Row details (counts) missing — `mainMenuRowDetails` in 1.139.0 (P381). Clients and Job types rows open "coming later" |
| Organisation settings hub | Y | Y | Partial | P1 | `ui/orgsettings/OrgSettingsHubScreen.kt` | Hub read only; sub-pages edit (below) |
| Company details, currency | Y | Y | Partial | P1 | `ui/orgsettings/` | Saves (A71) |
| Working hours & overtime | Y | Y | Partial | P1 | `ui/orgsettings/` | Saves (A72) |
| Leave defaults / schedule options | Y | Y | Partial | P1 | `ui/orgsettings/` | Leave defaults read only — P111/P113 |
| Warnings settings | Y | Y | Partial | P1 | `ui/orgsettings/OrgSettingsWarningsPage.kt` | Editable; severity guide wording (P380) |
| Material cut-off settings | Y | Y | Partial | P1 | `ui/orgsettings/` | Time not editable (P-number in A75 row) |
| Payment runs & timesheet settings | Y | Y | Partial | P1 | `ui/orgsettings/` | Saves (A76) |
| Insurance & accreditations | Y | Y | Partial | P1 | `ui/compliance/InsuranceAccreditationsScreen.kt` | Zip / share links missing (A47) |

### Home

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Navy header, date line, greeting, bell, avatar | Y | part | Done | P0 | `ui/home/HomeOverviewHeader.kt`, `HomeScreen.kt` | — |
| Overview figures and pills | Y | Y | Partial | P0 | `ui/home/HomeOverview*.kt` | Built from rulebook; admin choice needs phone storage key (A11) |
| Warnings chip / Tasks chip | Y | Y | Partial | P0 | `ui/home/HomeScreen.kt`; PR #319 waits for the server before any count | Count will stay below iOS until unbooked/leave rows are listed (Warnings row below) [Likely] |
| Quick actions + Customise (owner said missing 21 Dec) | Y | — | Done (not device-tested) | P0 | `ui/home/HomeScreen.kt:196-210` (`HomeQuickActionsHeader`, `HomeQuickActionsGrid`), shown for every role via `HomeCardsContent(between=…)` (`HomeCards.kt:93-113`); targets `HomeQuickActions.kt:123-148` | Now present for all roles; owner to re-check on phone |
| Up next | Y | Y | Done | P0 | `HomeScreen.kt:214` `HomeSheetSections` | — |
| Getting started, insurance reminder | Y | Y | Partial | P1 | `ui/home/HomeCards.kt:115+` | Getting started partly built (A13) |
| Site map card, maintenance teaser | Y | part | Done | P2 | `HomeSheetSections` | — |
| Profile sheet, admin metrics customise | Y | Y | Partial | P2 | `ui/home/HomeMetricsSheet.kt`, `Routes.HOME_PROFILE` | A12 |

### Schedule & bookings

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Daily Overview | Y | Y | Partial | P0 | `ui/overview/DailyOverviewScreen.kt` | Edit sheets partial; Historic (A26) |
| My Schedule (manager day, operative week) | Y | Y | Partial | P0 | `ui/schedule/MyScheduleScreen.kt` | Day total / stats / timeline bar (known issue #23); "Another booking this day" — `secondBookingPrompt` in 1.139.0 (P370); calendar export [Likely] missing |
| Book yourself in (multi-day) | Y | Y | Partial | P0 | `Routes.BOOK_YOURSELF` → `ui/booklabour/BookLabourScreen.kt` | Second-booking prompt (P370) |
| Book labour (from Daily Overview) | Y | Y | Partial | P0 | `ui/booklabour/BookLabourScreen.kt`; string `book_labour_unlisted_note` | Fully unbooked people listed but not bookable — P214 / P166 |
| Job scheduling week grid | Y | Y | Partial | P0 | `ui/schedule/JobSchedulingScreen.kt` | Headcounts, stats, role badges (#23) |
| Schedule booking, select people | Y | Y | Partial | P0 | `ui/schedulewizard/ScheduleBookingScreen.kt` | A30 |
| Clash / leave gate ("Check these days") | Y | Y | Partial | P0 | `BookingLeaveGateSheet.kt` | Leave rows only; clash rows missing (A31) |
| Booking hours editor (rate, break, delete) | Y | Y | Partial | P0 | `core/rulebook/.../BookingEditRules.kt`; `ui/booking/` | No overtime reopen notice (P72); booking-cancelled notice now in 1.139.0 |
| Schedule subcontractor / edit | Y | Y | Partial | P1 | `ui/schedulesub/ScheduleSubcontractorScreen.kt` | Times only (A33) |
| Booking toast | Y | — | Done | P2 | `ui/shell/BookingToast.kt` | — |

### Warnings

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Warnings page, hero, filters, sort | Y | Y | Partial | P0 | `ui/warnings/WarningsScreen.kt`, `WarningsViewModel.kt` | Hero has no High/Medium/Low (P380, now in 1.139.0); no refresh button |
| Clash cards + approve / un-approve | Y | Y | Done | P0 | `WarningsActions.kt` | — |
| Unbooked labour and annual leave rows | Y | Y | Missing | P0 | string `warnings_filter_not_listed` ("not listed on Android yet"); wrappers only in `core/rulebook/.../WarningRowsRules.kt:26,52`, not called from `ui/` | Waits on P166 / P64 (not in 1.139.0). Likely the owner's "0 warnings" gap [Likely] |
| Material cut-off, qualification, unverified rows | Y | Y | Partial | P0 | `WarningsViewModel.kt` | Listed plainly; Swift-only words and Low badge (#109) |
| Dismiss | Y | Y | Missing | P1 | — | P63 |
| Trash a clashing booking | Y | Y | Missing | P1 | — | P72 (overtime reopen notice) |

### Projects & small works

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Projects / Small works lists | Y | Y | Partial | P0 | `ui/works/` | Unmatched-operative empty state — P330 in 1.139.0 |
| My works picker | Y | Y | Done | P1 | `ui/works/` (A38) | — |
| Job detail (hero, tiles, details, location) | Y | Y | Partial | P0 | `ui/job/JobDetailScreen.kt`; every `JobTile` routed (`PageRegistry.kt` `Routes.JOB`) | A39 detail |
| Create / edit job, managers, map pin | Y | Y | Partial | P1 | `ui/jobedit/JobFormScreen.kt`, `JobEditFlags.ENABLED = true` | Known issue #149 |
| Hide job from operatives / active users | Y | Y | Partial | P1 | `ui/jobview/JobVisibilityScreen.kt` | A41 |
| Tasks (job, hub, new/edit/complete) | Y | Y | Partial | P1 | `ui/tasks/` | Filter differences (#126, #154) |
| Deadlines (list, detail) | Y | Y | Partial | P1 | `ui/deadlines/` | Read only; operatives see "not on Android yet" (`deadlines_operative_not_yet`); no reschedule/edit |
| Site map | Y | Y | Partial | P1 | `ui/site/SiteMapScreen.kt` | List only, no map |
| Clients (list, detail, new, edit) | Y | Y | Missing | P1 | `PageRegistry.kt` comment above `Routes.SUBCONTRACTORS`; `Routes.CLIENTS` falls to `NotBuiltYet` | P36 |
| Job types | Y | Y | Missing | P1 | `Routes.JOB_TYPES` falls to `NotBuiltYet` | P36 |
| Variations | Y | Y | Partial | P1 | `ui/site/VariationsScreens.kt`, `VariationTrackerScreen.kt`, `VariationsExportController.kt` | Editor missing [Likely] |
| Site audits (job + personal) | Y | Y | Partial | P1 | `ui/site/SiteAuditScreens.kt`, `PersonalSiteAuditCreateScreens.kt` | Job audits read only; personal create + PDF built |
| Subcontractors (list, firm, docs) | Y | Y | Partial | P1 | `ui/subcontractors/` | Editors missing (A46) |

### H&S

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Operative toolbox talk signing | Y | Y | Partial | P0 | `ui/site/ToolboxSignScreens.kt`, `HealthSafetyScreen.kt` | Works (signature + `arrayUnion`, offline label); no Overdue badge, scheduled talks not hidden (P360/P361) |
| Manager/admin sign talks issued to them | Y | Y | Partial | P0 | `ui/site/HealthSafetyTracking.kt` | Known issue #370 |
| Manager Hub, sign-off tracking, remove issue | Y | Y | Partial | P0 | `ui/site/HealthSafetyHub.kt`, `HealthSafetyManagerParts.kt` | Built 21 Dec (#311, #314, #316) |
| Issue a toolbox talk, library | Y | Y | Missing | P0 | — | P470 (prompt given to owner, not pasted) |
| Signed talk PDF, Remind pending, uploads | Y | Y | Missing | P1 | — | P471, P472, P473 |
| Tracking / RAMS / Other read | Y | Y | Done | P0 | `HealthSafetyScreen.kt` | — |

### Annual leave

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| My leave: balance, calendar, records | Y | Y | Partial | P0 | `ui/leave/AnnualLeaveScreen.kt`, tab `MainTab.AnnualLeave` | "Upcoming leave" / "Your requests" sections missing (P482, #383) |
| Book time off | Y | Y | Done (not device-tested) | P0 | `ui/leave/AnnualLeaveViewModel.kt` (A61) | — |
| Own leave: change slot, request cancellation, remove | Y | Y | Partial | P0 | `ui/leave/OwnLeaveChanges.kt` | Offline outbox request can't be removed (#382) |
| Team: waiting for you, decisions | Y | Y | Partial | P0 | `ui/leave/LeaveDecisions.kt`, `LeaveDecisionViews.kt` | No line-manager peer notice (#203 b) |
| Person leave calendar, book/change for others | Y | Y | Partial | P0 | `ui/leave/PersonLeaveScreen.kt`; string `person_leave_remove_note` | No "Remove" of approved leave and no notice to the person — P411 + `holidayBookedForYouNotice` now in 1.139.0 |
| Leave report, entitlement editor | Y | Y | Partial | P1 | `ui/leave/LeaveReportViewModel.kt` | Read only |

### Timesheets & pay

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Timesheets landing, My timesheets, one sheet | Y | Y | Partial | P0 | `ui/pay/PayScreens.kt` | Read only; labour hours not shown (string `pay_labour_not_shown`) — `timesheetPayrollLines` in 1.139.0 (P232) |
| Sign and submit own timesheet | Y | Y | Missing | P0 | no write path in `ui/pay/` | P232 + P234 now in 1.139.0 (`timesheetSavePlan`, `timesheetSignedSnapshot`, `timesheetSubmittedNotice`) |
| Review timesheet ✓/✕ on price work & expenses | Y | Y | Partial | P0 | `ui/pay/SheetReviewParts.kt` | Labour line review missing |
| Manager "Sign off & finalise" | Y | Y | Missing | P0 | `SheetReviewParts.kt:313` `enabled = false`, string `pay_review_sign_off_not_ready` | P232/P234 in 1.139.0; ⚙ edit amount waits on P233 (`pay_review_edit_not_ready`) |
| User / operative timesheets queues | Y | Y | Partial | P0 | `PayScreens.kt:537` | Export by email (`timesheetExportEmailBatches`, available) and PDF (P235) missing |
| PAYE claims (price work, expenses, evidence) | Y | Y | Partial | P1 | `ui/pay/ClaimsScreens.kt`, `ui/pay/claims/` | Built (A69); claim report PDF [Likely] partial |
| Overtime hub, lines approve/decline, report PDF | Y | Y | Partial | P1 | `ui/pay/OvertimeLinesScreen.kt`, `OvertimeReportPdf.kt` | Cog sheet (A68) |
| Weekly report + payrun snapshot | Y | Y | Partial | P1 | `ui/report/WeeklyReportScreen.kt`, `PayrunSnapshotScreen.kt` | Excel/PDF generation [Likely] missing (A35) |

### Materials

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Job materials (week strip, lines, add/edit, history) | Y | Y | Partial | P1 | `ui/materials/JobMaterialsScreen.kt` | A48 |
| Send list: Quote email, WhatsApp | Y | Y | Partial | P1 | `ui/materials/MaterialSendListScreen.kt` | — |
| Send list: Order email | Y | Y | Partial (hidden) | P1 | `MaterialSendListController.kt:475` `ORDER_EMAILS_SHOWN = false` | P400/P401/P440 in 1.139.0 → can be switched on after sync |
| Material catalogue + CSV | Y | Y | Partial | P1 | `ui/materials/MaterialCatalogueScreen.kt`, `CatalogueCsvScreens.kt` | A50 |
| Wholesalers (list, detail, editor) | Y | Y | Partial | P1 | `ui/materials/WholesalersScreen.kt`, `WholesalerEditFlags.ENABLED = true` | History (A51) |

### People / operatives / managers

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Managers / Operatives tabs, person page | Y | Y | Partial | P1 | `ui/people/RosterScreen.kt`, `PersonScreen.kt` | Read only summary (A58) |
| Manage users (lists, notices, delete) | Y | Y | Partial | P1 | `ui/people/ManageUsersScreen.kt` | A55 |
| Edit user (details, role, leave, permissions) | Y | Y | Partial | P1 | `ui/people/EditUserScreen.kt`, `PeopleFeatures.editUser` | A56 |
| Add user wizard, invites, ghosts | Y | Y | Partial | P1 | `ui/people/AddUserScreen.kt`, `AddUserData.kt:554 INVITES_ON = true` | Email failure says resend from iPhone/web (`add_user_success_email_problem`) |
| Line managers picker, sensitive fields, trade | Y | Y | Partial | P1 | `ui/people/` | A60 |

### Qualifications

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Organisation library, My qualifications | Y | Y | Partial | P1 | `ui/qualifications/QualificationLibraryScreen.kt`, `MyQualificationsScreen.kt` | Read only; editor, picker missing (A59) |

### Notifications

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Inbox, bell dot, badge | Y | Y | Partial | P0 | `ui/notifications/NotificationsInboxScreen.kt`; `ui/push/AppIconNumber.kt` | `clients` target opens a "coming later" page (`NotificationsInboxScreen.kt:150`) |
| Push token + tap routing | Y | Y(web push) | Partial | P0 | `ui/push/PushTokenService.kt`, `PushTaps.kt`; manifest `POST_NOTIFICATIONS` | Device check needed |
| My notifications toggles | Y | Y | Partial | P1 | `ui/notifications/MyNotificationsScreen.kt` | A19 |
| Local reminders (cut-off, qualification expiry, deadlines) | Y | — | Missing | P1 | — | RULEBOOK §13 marks them "iOS only"; P243 |

### Settings / help / legal

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Settings hub | Y | Y | Partial | P1 | `ui/settings/SettingsScreen.kt` | A17 |
| My profile (photo, mobile, billing details) | Y | Y | Partial | P1 | `ui/profile/MyProfileScreen.kt` | A18 |
| Appearance | Y | Y | Done | P2 | `ui/settings/AppearanceScreen.kt` (A20 ✅) | — |
| Change password | Y | Y | Partial | P1 | `ui/settings/ChangePasswordScreen.kt` | A21 |
| Help, Privacy & terms | Y | Y | Partial | P2 | `ui/help/` | Topics open as pages, not a sheet |
| File report, document / attachment viewer | Y | Y | Partial | P1 | `ui/filereport/`, `ui/viewer/` | A24 |
| Data health | Y | Y | Partial | P2 | `ui/settings/DataHealthScreen.kt` | Owner check pending |
| Sounds & haptics | Y | — | Partial | P2 | `ui/feedback/` | A78 |

### Offline & sync

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Offline banner, sync queue, Not synced page | Y | Y | Partial | P0 | `ui/offline/OfflineBanner.kt`, `SyncQueueSheet.kt`, `NotSyncedScreen.kt` | A16 |
| Live listeners, retry, foreground reload, heartbeat | Y | Y | Partial | P0 | `core/data` (`LastSeenHeartbeat`), `ui/offline/ConnectionRefresh.kt` | A79 |
| Write layer (metadata, acks, bounded waits) | Y | Y | Partial | P0 | `core/data` `FirestoreWriter` | A80 |
| Offline outbox, replay, tombstones | Y | Y | Partial | P0 | `core/data` outbox | A81: bookings layer ahead of screens |

### Web-only (N/A on Android)

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Billing / subscription console | — | Y | N/A | — | — | Owner rule: no billing on Android |
| Platform admin (super-admin org console, `platformConfig`) | — | Y | N/A | — | — | — |
| Marketing site, About, Platforms pages | — | Y | N/A | — | — | — |
| Data-check admin panel (`dataCheckPanel` switch) | part | Y | N/A | — | — | RULEBOOK: hidden from users |
| Bulk CSV/Excel admin imports beyond catalogue | — | Y | N/A | — | [Guessing] | — |
| Desktop dashboard layouts | — | Y | N/A | — | — | — |

## iOS vs web disagreements (seen in code)

1. **H&S "Overdue" on issued toolbox talks.** iOS marks an issued talk Overdue once its week has ended and it is not completed (`project-planner-ios/Project Planner/Views/ProjectHealthSafetyView.swift:1380` `isIssueOverdue`, used at :1584 and :1720). Web's H&S screens have no Overdue: no "overdue" in `project-planner-web/components/projects/features/ProjectHealthSafetySection.tsx`, `hsTalkScreens.tsx`, `hsUi.tsx` or `lib/healthSafety/` (the only "overdue" under `components/projects/features/` is Deadlines). [Certain at these commits]
2. **"Booking cancelled" notice.** Web sends a `booking_cancelled` notice when a booking is deleted (15 files under `project-planner-web/lib` and `components`; RULEBOOK 1.138.0 table says "web" and "iOS: write it after a confirmed delete"). iOS at 2fd7027 has no `booking_cancelled` / `bookingCancelled` in any Swift file. [Certain at these commits]
3. **Local reminders** (material cut-off, qualification expiry, deadline reminder/due) are iPhone-only; web has none (RULEBOOK `docs/RULEBOOK.md:614-615, 629-630` marks each "iOS only", on-device schedule with no shared rule). Probably intentional (no phone on web), but it means Android has no rule to follow (P243). [Certain]
4. **Timesheet saving.** From rulebook 1.139.0 web saves, signs, exports and revises through `timesheetSavePlan`; the rulebook says "the iPhone keeps its own save" in Swift. The rulebook states no pay/hours change, so behaviour should match, but they are now two implementations. [Likely same output; not a visible disagreement yet]

Not found as disagreements (checked): scheduled toolbox talks are hidden from "Assigned to me" on both (iOS `visibleIssues`; web `ProjectHealthSafetySection.tsx:246`); "Upcoming leave" / "Your requests" exist on both (iOS `HolidayView.swift:1422,1454`; web `components/annual-leave/PersonalLeave.tsx`); a toolbox talk library exists on both (iOS `Core/ToolboxTalkLibrary.swift`; web `lib/healthSafety/toolboxLibrary.ts`); overtime-reopen notice is sent on both (iOS `BookingStore.swift`; web `lib/overtime/overtimeReopenNotice.ts`).
