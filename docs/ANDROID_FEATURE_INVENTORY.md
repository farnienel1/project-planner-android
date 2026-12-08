# Android feature inventory: DRAFT (Phase 1)

**Built from:** iOS `Project Planner/Views` (162 files), web `docs/SCREEN_MAP.md` (105 rows), and rulebook 1.113.3.

**Parity target:** iOS. The rulebook functions listed are the main ones found in each iOS screen group by searching the code. They are indicative, not complete. Each feature slice makes its own rows exact.

**Offline column** comes from `OFFLINE_ACTIONS` (`lib/canonical/offlinePolicy.ts`):
- **Q**: allowed offline (queued).
- **RO**: read-only offline, showing "Last updated…".
- **On**: online only.
- An action that isn't listed counts as online only.

**Priority** follows the slice order in the master prompt (§12). "Dec" means an owner decision is needed.

## 1. Gates and account (slice 1)

| Screen (iOS file) | Main rulebook functions | Firestore / API | Offline | Who | Priority |
|---|---|---|---|---|---|
| Sign in, Forgot password (`AuthenticationView`) | `passwordPolicyError`, `passwordMinLength` | Firebase Auth | On | all | 1 |
| Forced update (`ForcedUpdateView`) | `appUpdateRequired` (**needs P1**) | `platformConfig/app` | — | all | 1 |
| App lock (`AppLockView`) | none (device-only) | — | — | all | 1 |
| Account deactivated, No organisation, Organisation deleted | `subscriptionAccess` and others | `users`, `organizations` | — | all | 1 |
| Subscription lapsed (`SubscriptionLapsedView`) | `hasAccess`, `subscriptionAccess` | `organizations/{id}.billing` | — | all | 1 (Dec: admin wording) |
| Legal / policy acceptance (`PolicyAcceptanceView`) | legal-pack writers (take a `platform`) | `users` | On | all | 1 |
| Switch organisation | `chooseSessionOrganization`, `sessionMembershipIds` | `users/{uid}/orgMemberships` | On | all | 1 |
| Settings hub + "Rules x.y.z" | `rulebookVersionLabel`, `rulebookStamp` | — | — | all | 1 |
| Change password, change email | `passwordPolicyError`, `selfEmailChangeAction` | Auth | On | all | 10 |
| Delete my account | `accountDeletionPath` | `POST /api/account/delete` | On | all | 10 |

## 2. Home and navigation (slice 2)

| Screen | Functions | Data | Offline | Who | Priority |
|---|---|---|---|---|---|
| Home (`HomeView`), customise home, quick menu, More | `homeUpNextRows`, `homeOverviewMetrics`, `onboardingText`, `qualificationExpiryCount` | many stores | cached | all | 2 |
| Getting started checklist | §33 functions | `organizations`, `users` | On | admins | 2 |
| Compliance reminder card | `orgComplianceCounts`, `orgComplianceReminder` | `orgCompliance` | — | admins | 11 |

## 3. Daily work (slices 3–6)

| Screen | Functions | Data | Offline | Who | Priority |
|---|---|---|---|---|---|
| Daily Overview (+ history) | `businessCalendar`, `scheduleCellKind`, `scheduleCellHours`, `dailyOverviewStandardHoursText` | `bookings`, `managerSiteBookings`, `holidayBookings` | **RO** | managers+ | 3 |
| My Schedule (manager and operative versions) | `bookingIdsForAccount`, `leaveRecordsForAccount`, `myScheduleClashMarkers` | bookings, leave, `acceptedBookingClashes` | **RO** | all | 4 |
| Export booking to calendar | — | phone calendar | — | all | 4 |
| Job scheduling / Book labour / Schedule operative | `bookingDayKey`, `allowedTimeSlots`, `hoursBreakdown`, `bookingUpdateWriteFields`, `writeMetadataFields` | `bookings`, `managerSiteBookings` | **Q** create/edit/delete | managers+ | 5 |
| Schedule subcontractors | `subcontractorBookingWriteFields` | `subcontractorBookings` | **On** (delete) | managers+ | 5 |
| Booking clash / Replace | `bookingReplaceOffer`, `bookingReplaceWrites`, `offlineReplaceReplayDecision` | `bookings`, `deletedBookings` | **Q** | managers+ | 5 |
| Warnings + dismiss/approve | `warningBounds`, `sortWarningsByDate`, `warningResolutionWriteFields` | `warningResolutions`, `dismissedWarnings` | **RO** (approve **On**) | managers+ | 6 |
| Weekly report (+ Excel export) | `weeklyReportPayRows`, `weeklyReportLeaveRows` | bookings, timesheets, leave | **RO** | admins/managers | 6 |

## 4. Leave and pay (slices 7–9)

| Screen | Functions | Data | Offline | Who | Priority |
|---|---|---|---|---|---|
| My annual leave, request form | `holidayRequestWriteFields`, `leaveSubmitLabel`, `annualLeaveBalance` | `holidayBookings`, bank holidays API | **Q** request | all | 7 |
| Team leave, decisions, calendar | `leaveDecisionQueue`, `holidayDecisionWriteFields`, `canDecideLeave` | `holidayBookings` | **On** (approve) | line managers+ | 7 |
| Annual leave report, entitlement editor, adjustments | `leaveReportRows`, `annualLeaveReportYearMonths` | `annualLeaveAdjustments` | On | admins | 7 |
| Timesheets hub, My timesheets, sign (signature pad) | `timesheetTotals`, `signedTimesheetActions`, `timesheetInvoiceRows` | `settings/timesheet_…` | On (signing is an approval) | self-employed | 8 |
| User timesheets (Awaiting / Signed off / Exported), review | `timesheetListBucket`, `userTimesheetQueue`, `canViewPersonPay` | `settings/timesheet_…`, `payProfiles` | On | managers+ | 8 |
| Timesheet PDF / invoice, export email | `timesheetInvoiceNumber`, `timesheetEvidencePages` | `sendEmail` (`timesheet_export`) | On | per rule | 8 |
| Overtime hub / users / person / ranges | `overtimeText`, `overtimeLineChoice` | `overtimeRequests`, `overtimeReviews`, `overtimeReports` | On | PAYE + managers | 9 |
| Price work, expenses, claim evidence, PAYE claim PDF | `payeClaimText`, `uploadAllowed` | `priceWorkItems`, `expenseItems`, `payeClaim*` | On | PAYE + managers | 9 |

## 5. People (slice 10)

| Screen | Functions | Data | Offline | Who | Priority |
|---|---|---|---|---|---|
| Manage Users lists (Active / Inactive / Pending) | `rosterPeople`, `userRosterSegment`, `listedRosterUsers` | `users`, `operatives`, `managers` | On | admins | 10 |
| Add user / invite, resend | `invitationCreateFields`, `resolveInviteEmailClaim` | `invitations`, `userEmails`, `sendEmail` (`invite_setup`) | On | admins | 10 |
| Edit user, permissions, line managers, change type, ghost | `permissionToggleRows`, `accountTypeChangeWrites`, `ghostCreateWrites` (`platform`) | `users`, `memberLineManagers`, `payProfiles` | On | admins | 10 |
| Operatives, managers, qualifications editor/library | `qualificationExpiryRows` | `operatives`, `skills`, `qualifications` | On | admins/managers | 10 |
| My Profile + "Your figures", photo | `myProfileSummary`, `annualLeaveBalance` | `users`, `users/{uid}/private/taxIds`, Storage | **Q** own fields | all | 10 |
| Data health (when switched on) | `dataParitySummary` | counts | On | admins | 10 |

## 6. Jobs and site (slice 11)

| Screen | Functions | Data | Offline | Who | Priority |
|---|---|---|---|---|---|
| Projects / Small works lists, job hub, create/edit | `worksTab`, `jobWorkStatus`, `jobWriteFields` | `projects`, `smallWorks`, `clients`, `settings/jobTypes` | On | per role | 11 |
| Sites map, pin picker | `siteMapPins` | OSM tiles, postcodes.io | On | managers+ | 11 (Dec: maps) |
| Tasks (job and all jobs), attachments | `isTaskOverdue`, `taskAttachmentSources('android')`, `uploadAllowed` | `tasks`, Storage | On (P10) | per role | 11 |
| Materials, catalogue, CSV import, send order, WhatsApp, history, wholesalers | `rankMaterialRecords`, `materialDeliveryInstant`, `materialLineWriteFields` | `materials`, `materialCatalogue`, `materialSendRecords`, `wholesalers`, `sendEmail` | On (P10: iOS queues these) | per role | 11 |
| Variations list/detail/editor, tracker, Excel | `variationTotals`, `variationWriteFields` | `variations`, `variationTrackers` | On | per role | 11 |
| H&S: toolbox talks, RAMS, signing pad, PDF | `toolboxTalkRecipients`, `healthSafetySignatureWriteFields` | `settings/healthSafety_…` | **Q** signing | all | 11 |
| Site audits (hub, new, detail, personal), PDF | `siteAuditReportLayout`, `siteAuditWriteFields` | `siteAudits`, `personalSiteAudits` | On (P10: iOS has a queue) | per role | 11 |
| Deadlines | `deadlineDisplay`, `deadlineUrgency` | `settings/deadlines_…` | On (P10) | per role | 11 |
| Clients, subcontractors, subcontractor documents | `subcontractorDocumentExpiryState` | `clients`, `subcontractors` | On | admins/managers | 11 |
| Insurance & accreditations, share links | `orgComplianceLabel` | `orgCompliance`, `/api/compliance/share-links` | On | admins | 11 |

## 7. Settings and notifications (slices 12–14)

| Screen | Functions | Data | Offline | Who | Priority |
|---|---|---|---|---|---|
| Notification centre | `notificationDestination`, `unreadNotificationBadgeCount`, `inboxNotificationVisibleToUser` | `notifications` (`userId` == me) | cached | all | 12 |
| My notifications toggles | `visibleNotificationPreferenceKeys`, `notificationPreferenceCopy` | `users.notificationPreferences` | **Q** | all | 12 |
| Push + tap routing | `pushPayloadFields`, `notificationDestination` | `users.pushTokens` | — | all | 12 |
| Offline banner, queue sheet, Not synced | `offlineAvailability`, `offlineSyncResultRows` | Room outbox | — | all | 13 |
| Report a file | `fileReportStoragePath` | `fileReports` | On | all | 14 |
| Organisation settings: company details, currency, working hours, annual leave defaults, schedule options, warnings, material cut-off, payment runs, job types | `companyDetailsWriteFields`, `payrollTimePolicy*WriteFields`, `validateInvoicingSettings` | `organizations/{id}`, `settings/*` | **On** | admins | 10/11 |
| Appearance, help, privacy, feedback | — | — | — | all | 2 |

## 8. Web only today: owner decision needed for each

| Web screen | iOS? | Recommendation |
|---|---|---|
| Billing (Stripe) | no | Keep web only (Dec: what admins see) |
| Two-step sign-in (emailed code, passkeys) | no | Keep web only |
| Company data export (ZIP) | no | Keep web only |
| Delete organisation | no | Keep web only |
| Owner console, error reports viewer | no | Keep web only |
| Organisation setup wizard, confirm account, set up password from invite | no (website) | Keep web only; the app links to the website |
