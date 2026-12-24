# Android parity (feature by feature)

**Updated 24 Dec 2026, evening,** from the known issues and the checklist after the day's changes, on rulebook 1.164.0. The first
audit was on 23 Dec (Android 67090d1b, iOS `2fd7027`, web `8bebbf8`) and checked every row in the Kotlin; rows without news keep its
answer. File names start from `app/src/main/java/us/projectplanner/android/` unless they start with `core/` or `docs/`.

**Status meanings.** Done: works on real data and is close enough to the iPhone to ship. Partial: usable, but something is missing,
read only or different. Missing: not on Android. N/A: web only. "(not device-tested)": checked by the automatic tests, not on a
phone by the owner. Nothing from 24 Dec has been tried on a real phone yet.

## Counts

| Status | Rows |
|---|---|
| Done | 28 (11 of them not device-tested) |
| Partial | 69 |
| Missing | 6 |
| N/A | 6 |
| **Total** | **109** |

The checklist (`docs/ANDROID_PARITY_CHECKLIST.md`) judges a whole screen at a time and is stricter: **10 of its 82 rows are ✅**.

## The seven core flows of 24 Dec

All seven are written, reviewed and covered by automatic tests. The owner has not tried them on a phone yet.

1. **Dismiss on Warnings.** Any kind of card can be dismissed, with the question first and a notice to the admins. Online only.
2. **Signing your own timesheet.** Draw your signature and send it; your line manager is told. Online only. Price work and expenses are
   still entered on the iPhone or web app, before signing.
3. **Issuing toolbox talks.** Pick a talk from the library, pick the people, send it now or at a set time, and add people later.
4. **Weekly report.** Makes the PDF and the Excel file. If something could not be loaded it stops and says what, rather than leave a gap.
5. **Timesheet export.** "Email and export" for signed-off timesheets, and "Download PDF" for exported ones.
6. **Changing deadlines.** Add, edit, move, update progress, complete and reopen, with filters and a timeline.
7. **My Schedule in the phone's calendar.** "Add this week to Calendar" shares a calendar file. Which calendar apps take a whole week at
   once has to be tried on a real phone.

## Hidden or reworded, because Android does not have it yet (known issue #630)

- **Hidden:** Clients and Job types; Add variation; site audits on jobs, for operatives; Home's "Open full map" card; the grey "Sign off &
  finalise" button.
- **Now says "on the iPhone or web app":** timesheet extras, the line manager's signature, leave defaults, the material cut-off's time,
  Health & Safety uploads, sub contractors, variation files, qualifications, new clients.
- **Now says Android does not do it:** reminders for the material cut-off and deadlines, and deleting a job.
- **Taken out of Help:** steps for three repair buttons Android never had.

## Not finished

The full list, in plain words, is `docs/reports/NOT_FINISHED_24DEC.md`. What people will notice first:

1. The line manager's sign-off of a timesheet, and the labour lines on that page.
2. Price work, expenses and late extras on your own timesheet.
3. Clients and Job types.
4. Adding a variation, and photos or files on one.
5. Files, proof photos and notices on tasks.
6. Health & Safety uploads, the Library tab, reminding people, and a signed talk as a PDF.
7. Adding or changing qualifications and sub contractors.
8. A map: the site map is a list, and a job's map pin can't be set.
9. Reminders on the phone.
10. Searching people, tasks and wholesalers.

## Feature table

Columns: iOS / Web = the platform has it (Y), does not (—), or partly (part). In the last column a "#" number is a known issue (`docs/ANDROID_KNOWN_ISSUES.md`) and an "A" number a checklist row; "in #371" is a pull request.

### Auth & onboarding

| Feature | iOS | Web | Android status | Priority | Evidence (Android) | What's missing / blocker |
|---|---|---|---|---|---|---|
| Sign in (email + password) | Y | Y | Partial | P0 | `ui/auth/SignInScreen.kt`, `SignInViewModel.kt` | Works; form messages worded in Kotlin (`AuthFormValidation.kt`), not the rulebook, which has the words since 1.157.0 |
| Password reset | Y | Y | Done | P0 | `ui/auth/PasswordResetScreen.kt`; checklist A3 ✅ | — |
| Gates: deactivated, subscription lapsed, no organisation, org deleted | Y | Y | Partial | P0 | `ui/gates/GateScreens.kt` | Layout as iOS; forced update inert until web P1 `minimumAndroidBuild` |
| Customer terms acceptance | Y | Y | Done | P0 | `ui/legal/` | — (A5 ✅) |
| App lock / privacy cover | Y | — | Partial | P2 | `ui/applock/` | Compared with the iPhone; the owner tries it on his phone (A6) |
| Sign-out confirmation with queued changes | Y | Y | Done | P0 | `ui/gates/SignOutWords.kt`, `ui/offline/SyncQueueSheet.kt` | — |
| Delete my account (Play requirement) | Y | Y | Partial | P0 | `ui/settings/DeleteMyAccountScreen.kt` (registry `Routes.DELETE_MY_ACCOUNT`) | Built; checklist 🟡 pending checks |

### Organisation & permissions

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Role-based pages (`navigationPages`) | Y | Y | Done | P0 | `ui/nav/MenuCatalog.kt:282` `sectionsFor(pages)`; `MenuRules.kt` | — |
| Switch organisation | Y | Y | Done | P0 | `ui/switchorg/SwitchOrganisationScreen.kt` | — (A8 ✅) |
| Main shell: bottom bar, role tabs, edit bar | Y | part | Partial | P0 | `ui/tabs/MainTabs.kt`, `TabBarViewModel.kt` | Compared line by line in #371; the ✅ is for the coordinator to confirm (A9) |
| More sheet (NAVIGATE/TOOLS/TEAM/APP) | Y | Y | Partial | P1 | `ui/nav/MenuCatalog.kt:253-280` | Clients and Job types rows are left out until their pages are built (#560) |
| Organisation settings hub | Y | Y | Partial | P1 | `ui/orgsettings/OrgSettingsHubScreen.kt` | Hub read only; sub-pages edit (below) |
| Company details, currency | Y | Y | Partial | P1 | `ui/orgsettings/` | Saves (A71) |
| Working hours & overtime | Y | Y | Partial | P1 | `ui/orgsettings/` | Saves (A72) |
| Leave defaults / schedule options | Y | Y | Partial | P1 | `ui/orgsettings/` | Leave defaults are read only; the page says to change them on the iPhone or web app (#73) |
| Warnings settings | Y | Y | Partial | P1 | `ui/orgsettings/OrgSettingsWarningsPage.kt` | Read only for a company whose settings are stored the old way (#20, #210) |
| Material cut-off settings | Y | Y | Partial | P1 | `ui/orgsettings/` | The time is changed on the iPhone or web app; Android sends no reminder. The page says both (#73, #156) |
| Payment runs & timesheet settings | Y | Y | Partial | P1 | `ui/orgsettings/` | Saves (A76) |
| Insurance & accreditations | Y | Y | Partial | P1 | `ui/compliance/InsuranceAccreditationsScreen.kt` | No share links (#33, #75) |

### Home

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Navy header, date line, greeting, bell, avatar | Y | part | Done | P0 | `ui/home/HomeOverviewHeader.kt`, `HomeScreen.kt` | — |
| Overview figures and pills | Y | Y | Partial | P0 | `ui/home/HomeOverview*.kt` | Small differences (A11) |
| Warnings chip / Tasks chip | Y | Y | Done (not device-tested) | P0 | `ui/home/HomeScreen.kt`; PR #319 waits for the server before any count | Same figure as the Warnings page (#394) |
| Quick actions + Customise (owner said missing 21 Dec) | Y | — | Done (not device-tested) | P0 | `ui/home/HomeScreen.kt:196-210` (`HomeQuickActionsHeader`, `HomeQuickActionsGrid`), shown for every role via `HomeCardsContent(between=…)` (`HomeCards.kt:93-113`); targets `HomeQuickActions.kt:123-148` | Clients and Job types tiles are left out (#205, #560) |
| Up next | Y | Y | Done | P0 | `HomeScreen.kt:214` `HomeSheetSections` | — |
| Getting started, insurance reminder | Y | Y | Partial | P1 | `ui/home/HomeCards.kt:115+` | Getting started partly built (A13) |
| Site map card, maintenance teaser | Y | part | Partial | P2 | `HomeSheetSections` | The "Open full map" card is hidden: Android has a list of sites and no map (#25, #630) |
| Profile sheet, admin metrics customise | Y | Y | Partial | P2 | `ui/home/HomeMetricsSheet.kt`, `Routes.HOME_PROFILE` | A12 |

### Schedule & bookings

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Daily Overview | Y | Y | Partial | P0 | `ui/overview/DailyOverviewScreen.kt` | Everyday use works; small differences (A26) |
| My Schedule (manager day, operative week) | Y | Y | Partial | P0 | `ui/schedule/MyScheduleScreen.kt` | **Core flow, built:** "Add this week to Calendar", to be tried with real calendar apps (#610). The second-booking question is built. No week figures row (#330) |
| Book yourself in (multi-day) | Y | Y | Partial | P0 | `Routes.BOOK_YOURSELF` → `ui/booklabour/BookLabourScreen.kt` | Works; small differences (#330) |
| Book labour (from Daily Overview) | Y | Y | Partial | P0 | `ui/booklabour/BookLabourScreen.kt`; string `book_labour_unlisted_note` | Lists and books everyone the iPhone does (#144); small differences (#500 to #504) |
| Job scheduling week grid | Y | Y | Partial | P0 | `ui/schedule/JobSchedulingScreen.kt` | A whole group booking can't be edited in one go (#92) |
| Schedule booking, select people | Y | Y | Partial | P0 | `ui/schedulewizard/ScheduleBookingScreen.kt` | No trade picker (#139) |
| Clash / leave gate ("Check these days") | Y | Y | Partial | P0 | `BookingLeaveGateSheet.kt` | Double bookings and leave are both listed; the ✅ is for the coordinator to confirm (A31) |
| Booking hours editor (rate, break, delete) | Y | Y | Partial | P0 | `core/rulebook/.../BookingEditRules.kt`; `ui/booking/` | The overtime reopen and "Booking cancelled" notices are built; small differences (A32) |
| Schedule subcontractor / edit | Y | Y | Partial | P1 | `ui/schedulesub/ScheduleSubcontractorScreen.kt` | A firm's people can be ticked (#146); small differences (#147) |
| Booking toast | Y | — | Done | P2 | `ui/shell/BookingToast.kt` | — |

### Warnings

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Warnings page, hero, filters, sort | Y | Y | Done (not device-tested) | P0 | `ui/warnings/WarningsScreen.kt`, `WarningsViewModel.kt` | Plainer cards than the iPhone's (#395) |
| Clash cards + approve / un-approve | Y | Y | Done | P0 | `WarningsActions.kt` | — |
| Unbooked labour and annual leave rows | Y | Y | Done (not device-tested) | P0 | `ui/warnings/WarningsViewModel.kt` | — (#394) |
| Material cut-off, qualification, unverified rows | Y | Y | Done (not device-tested) | P0 | `WarningsViewModel.kt` | The words are the rulebook's (#571) |
| Dismiss | Y | Y | Done (not device-tested) | P1 | `ui/warnings/`; #394 to #396 | **Core flow, built:** every card, online only. The cards' shortcut buttons ("Book labour for this day" and the like) are left out (#571) |
| Trash a clashing booking | Y | Y | Missing | P1 | — | Delete the booking from the schedule instead (#67) |

### Projects & small works

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Projects / Small works lists | Y | Y | Partial | P0 | `ui/works/` | Compared line by line in #371; the ✅ is for the coordinator to confirm (A37) |
| My works picker | Y | Y | Done | P1 | `ui/works/` (A38) | — |
| Job detail (hero, tiles, details, location) | Y | Y | Partial | P0 | `ui/job/JobDetailScreen.kt`; every `JobTile` routed (`PageRegistry.kt` `Routes.JOB`) | A39 detail |
| Create / edit job, managers, map pin | Y | Y | Partial | P1 | `ui/jobedit/JobFormScreen.kt`, `JobEditFlags.ENABLED = true` | Online only; no map pin (#148) and no "Create client…" shortcuts (#149) |
| Hide job from operatives / active users | Y | Y | Partial | P1 | `ui/jobview/JobVisibilityScreen.kt` | A41 |
| Tasks (job, hub, new/edit/complete) | Y | Y | Partial | P1 | `ui/tasks/` | No search (#87), no files or proof photos, no notices to people (#154) |
| Deadlines (list, detail) | Y | Y | Partial | P1 | `ui/deadlines/DeadlineEditController.kt`; branch `deadline-changes` (#406) | **Core flow, built:** add, edit, move, progress, complete, reopen, filters and timeline; operatives see their own. Missing: attaching a file (#155) or a site audit (#604), History (#603), reminders (#156) |
| Site map | Y | Y | Partial | P1 | `ui/site/SiteMapScreen.kt` | List only, no map |
| Clients (list, detail, new, edit) | Y | Y | Missing | P1 | `PageRegistry.kt` comment above `Routes.SUBCONTRACTORS`; `Routes.CLIENTS` falls to `NotBuiltYet` | Nothing leads to the page. After launch (#560) |
| Job types | Y | Y | Missing | P1 | `Routes.JOB_TYPES` falls to `NotBuiltYet` | Nothing leads to the page. After launch (#560) |
| Variations | Y | Y | Partial | P1 | `ui/site/VariationsScreens.kt`, `VariationTrackerScreen.kt`, `VariationsExportController.kt` | Edit, status, tracker, Excel export. Missing: Add (hidden, #519), photos and files (#510), renumbering (#159) |
| Site audits (job + personal) | Y | Y | Partial | P1 | `ui/site/SiteAuditScreens.kt`, `PersonalSiteAuditCreateScreens.kt` | Own audits: create, list and PDF. Job audits are read only (A53) and hidden for operatives (#630) |
| Subcontractors (list, firm, docs) | Y | Y | Partial | P1 | `ui/subcontractors/` | Firms and their operatives are added and edited on the iPhone or web app (A46) |

### H&S

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Operative toolbox talk signing | Y | Y | Partial | P0 | `ui/site/ToolboxSignScreens.kt`, `HealthSafetyScreen.kt` | Works; a scheduled talk waits for its time. No "Overdue" mark and no preview of a library talk (#260) |
| Manager/admin sign talks issued to them | Y | Y | Partial | P0 | `ui/site/HealthSafetyTracking.kt` | Works; no "Overdue" mark (#370) |
| Manager Hub, sign-off tracking, remove issue | Y | Y | Partial | P0 | `ui/site/HealthSafetyHub.kt`, `HealthSafetyManagerParts.kt` | No Library tab or uploads (#372) |
| Issue a toolbox talk, library | Y | Y | Done (not device-tested) | P0 | branch `issue-toolbox-talk` (#405) | **Core flow, built:** pick a talk and people, send now or at a set time, add people later (#580 to #582) |
| Signed talk PDF, Remind pending, uploads | Y | Y | Missing | P1 | — | On the iPhone or web app (#371, #372, #374) |
| Tracking / RAMS / Other read | Y | Y | Done | P0 | `HealthSafetyScreen.kt` | — |

### Annual leave

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| My leave: balance, calendar, records | Y | Y | Done (not device-tested) | P0 | `ui/leave/AnnualLeaveScreen.kt`, tab `MainTab.AnnualLeave` | "Upcoming leave" and "Your requests" are built (#383) |
| Book time off | Y | Y | Done (not device-tested) | P0 | `ui/leave/AnnualLeaveViewModel.kt` (A61) | — |
| Own leave: change slot, request cancellation, remove | Y | Y | Partial | P0 | `ui/leave/OwnLeaveChanges.kt` | A request made offline can't be removed before it is sent (#382) |
| Team: waiting for you, decisions | Y | Y | Partial | P0 | `ui/leave/LeaveDecisions.kt`, `LeaveDecisionViews.kt` | No search or trade filter, no "Remaining after" (#482); the person's other line managers are not told (#203) |
| Person leave calendar, book/change for others | Y | Y | Done (not device-tested) | P0 | `ui/leave/PersonLeaveScreen.kt`; string `person_leave_remove_note` | Book, change and remove, with the notice to the person (#310) |
| Leave report, entitlement editor | Y | Y | Partial | P1 | `ui/leave/LeaveReportViewModel.kt` | Read only (A64) |

### Timesheets & pay

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Timesheets landing, My timesheets, one sheet | Y | Y | Partial | P0 | `ui/pay/PayScreens.kt` | Hours, pay and totals show. Price work and expenses on your own sheet are entered on the iPhone or web app (#400); fewer cards than the iPhone (#401, #403) |
| Sign and submit own timesheet | Y | Y | Done (not device-tested) | P0 | `ui/pay/OwnSheetSignParts.kt`; branch `own-timesheet-sign` (#405) | **Core flow, built,** online only, with the notice to the line manager (#574). A sheet kept under an older login can't be signed here (#575) |
| Review timesheet ✓/✕ on price work & expenses | Y | Y | Partial | P0 | `ui/pay/SheetReviewParts.kt` | Price work and expenses, amounts included, before sign-off; not the labour lines (#152) |
| Manager "Sign off & finalise" | Y | Y | Missing | P0 | string `pay_review_sign_off_not_ready` | The button is hidden and a line says to use the iPhone or web app (#152, #630) |
| User / operative timesheets queues | Y | Y | Partial | P0 | `ui/pay/TimesheetExportParts.kt`; branch `timesheet-export-send` (#406) | **Core flow, built:** Email and export on Signed off, Download PDF on Exported. No list of earlier versions and no search or filter on Exported (#623) |
| PAYE claims (price work, expenses, evidence) | Y | Y | Partial | P1 | `ui/pay/ClaimsScreens.kt`, `ui/pay/claims/` | Big photos must be made smaller first (#71) |
| Overtime hub, lines approve/decline, report PDF | Y | Y | Partial | P1 | `ui/pay/OvertimeLinesScreen.kt`, `OvertimeReportPdf.kt` | An admin or manager can't change their own overtime directly (#72) |
| Weekly report + payrun snapshot | Y | Y | Partial | P1 | `ui/report/WeeklyReportScreen.kt`; branch `weekly-report-files` (#405) | **Core flow, built:** the Weekly report's PDF and Excel; no company logo in the PDF (#592). The Payrun Snapshot does not mark a signed sheet whose bookings changed (#70) |

### Materials

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Job materials (week strip, lines, add/edit, history) | Y | Y | Partial | P1 | `ui/materials/JobMaterialsScreen.kt` | An operative can't change or delete their own lines (#240) |
| Send list: Quote email, WhatsApp | Y | Y | Partial | P1 | `ui/materials/MaterialSendListScreen.kt` | A typed mobile is not saved to the contact (#65) |
| Send list: Order email | Y | Y | Partial | P1 | `ui/materials/MaterialSendListController.kt` | On since 21 Dec; no automatic retry (#300) |
| Material catalogue + CSV | Y | Y | Partial | P1 | `ui/materials/MaterialCatalogueScreen.kt`, `CatalogueCsvScreens.kt` | A50 |
| Wholesalers (list, detail, editor) | Y | Y | Partial | P1 | `ui/materials/WholesalersScreen.kt`, `WholesalerEditFlags.ENABLED = true` | No search, order figures or send history (#24) |

### People / operatives / managers

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Managers / Operatives tabs, person page | Y | Y | Partial | P1 | `ui/people/RosterScreen.kt`, `PersonScreen.kt` | No search (#251) |
| Manage users (lists, notices, delete) | Y | Y | Partial | P1 | `ui/people/ManageUsersScreen.kt` | No search (#251); the delete question says less than the iPhone's (#460) |
| Edit user (details, role, leave, permissions) | Y | Y | Partial | P1 | `ui/people/EditUserScreen.kt`, `PeopleFeatures.editUser` | A56 |
| Add user wizard, invites, ghosts | Y | Y | Partial | P1 | `ui/people/AddUserScreen.kt`, `AddUserData.kt:554 INVITES_ON = true` | A failed set-up email is sent again from the iPhone or web app; the page says so (#151) |
| Line managers picker, sensitive fields, trade | Y | Y | Partial | P1 | `ui/people/` | A60 |

### Qualifications

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Organisation library, My qualifications | Y | Y | Partial | P1 | `ui/qualifications/QualificationLibraryScreen.kt`, `MyQualificationsScreen.kt` | Read only: adding, editing and certificates are on the iPhone or web app (#252) |

### Notifications

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Inbox, bell dot, badge | Y | Y | Partial | P0 | `ui/notifications/NotificationsInboxScreen.kt`; `ui/push/AppIconNumber.kt` | A tap on a "New client" notice opens nothing (#37) |
| Push token + tap routing | Y | Y(web push) | Partial | P0 | `ui/push/PushTokenService.kt`, `PushTaps.kt`; manifest `POST_NOTIFICATIONS` | Device check needed |
| My notifications toggles | Y | Y | Partial | P1 | `ui/notifications/MyNotificationsScreen.kt` | A19 |
| Local reminders (cut-off, qualification expiry, deadlines) | Y | — | Missing | P1 | — | The rule is in the rulebook since 1.157.0; Android sends none (#156) |

### Settings / help / legal

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Settings hub | Y | Y | Done | P1 | `ui/settings/SettingsScreen.kt` | — (A17 ✅) |
| My profile (photo, mobile, billing details) | Y | Y | Partial | P1 | `ui/profile/MyProfileScreen.kt` | A18 |
| Appearance | Y | Y | Done | P2 | `ui/settings/AppearanceScreen.kt` (A20 ✅) | — |
| Change password | Y | Y | Done | P1 | `ui/settings/ChangePasswordScreen.kt` | — (A21 ✅) |
| Help, Privacy & terms | Y | Y | Done | P2 | `ui/help/` | — (A23 ✅) |
| File report, document / attachment viewer | Y | Y | Partial | P1 | `ui/filereport/`, `ui/viewer/` | A24 |
| Data health | Y | Y | Partial | P2 | `ui/settings/DataHealthScreen.kt` | Owner check pending |
| Sounds & haptics | Y | — | Partial | P2 | `ui/feedback/` | A78 |

### Offline & sync

| Feature | iOS | Web | Android status | Priority | Evidence | What's missing / blocker |
|---|---|---|---|---|---|---|
| Offline banner, sync queue, Not synced page | Y | Y | Done | P0 | `ui/offline/OfflineBanner.kt`, `SyncQueueSheet.kt`, `NotSyncedScreen.kt` | — (A16 ✅) |
| Live listeners, retry, foreground reload, heartbeat | Y | Y | Partial | P0 | `core/data` (`LastSeenHeartbeat`), `ui/offline/ConnectionRefresh.kt` | A79 |
| Write layer (metadata, acks, bounded waits) | Y | Y | Done | P0 | `core/data` `FirestoreWriter` | — (A80 ✅) |
| Offline outbox, replay, tombstones | Y | Y | Partial | P0 | `core/data` outbox | A booking changed offline shows "Pending sync" and its old details until it is sent (#53) |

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
3. **Local reminders** (material cut-off, qualification expiry, deadline reminder/due) are iPhone-only; web has none (RULEBOOK `docs/RULEBOOK.md:614-615, 629-630` marks each "iOS only", on-device schedule); the rulebook has the plan for phones since 1.157.0. Probably intentional (no phone on web). Android sends none yet (#156). [Certain]
4. **Timesheet saving.** From rulebook 1.139.0 web saves, signs, exports and revises through `timesheetSavePlan`; the rulebook says "the iPhone keeps its own save" in Swift. The rulebook states no pay/hours change, so behaviour should match, but they are now two implementations. [Likely same output; not a visible disagreement yet]

Not found as disagreements (checked): scheduled toolbox talks are hidden from "Assigned to me" on both (iOS `visibleIssues`; web `ProjectHealthSafetySection.tsx:246`); "Upcoming leave" / "Your requests" exist on both (iOS `HolidayView.swift:1422,1454`; web `components/annual-leave/PersonalLeave.tsx`); a toolbox talk library exists on both (iOS `Core/ToolboxTalkLibrary.swift`; web `lib/healthSafety/toolboxLibrary.ts`); overtime-reopen notice is sent on both (iOS `BookingStore.swift`; web `lib/overtime/overtimeReopenNotice.ts`).
