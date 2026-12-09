# Wave 3 writes — plan (for the owner's go-ahead)

**Written:** 9 Dec 2026. **Rulebook:** 1.122.2 (web `main` d0cb6ea is also 1.122.2, so there is nothing to sync).
**Read for this plan:** iOS `project-planner-ios` main e08f711 and web `project-planner-web` main d0cb6ea (both public; read only, nothing written there).
**Status:** plan only. No code is in this PR. Nothing below is built until the owner says yes (questions at the end).

## In plain English (for the owner)

Wave 3 is the first time Android changes real work data: bookings, annual leave requests, your own profile, your own notification switches, your password, your "My list" of jobs, and deleting your account.

- **What you get first (no waiting on web):** My Profile (mobile number and VAT / UTR), My notifications switches, the ⚙ My list picker, and Change password. These only touch your own account, so they are the safest place to prove the write layer on real screens. [Certain]
- **Then editing and deleting bookings** (the hours editor, Daily Overview's edit sheets, subcontractor edits), offline too, exactly as the iPhone. The rulebook has every rule this needs. [Certain]
- **Making new bookings and leave requests waits on a small web change (P51).** The rulebook's "new booking" and "new leave request" builders hand back dates as plain numbers, and each app turns them into Firestore dates in its own code. If Android got that wrong, a new booking would be saved with the wrong kind of date and **disappear from every schedule on every phone** (Android and iPhone both ask Firestore for "bookings from this Monday", which only finds real dates). So web should make the builders give Firestore-ready dates first. [Certain] (Android's own listener: `PlannedListener.kt` line 179.)
- **Some iPhone booking and leave logic is written only in Swift** (for example the "You've been booked" message, the leave "you have N days left" warning, the "Book Saturday and Sunday separately" rule, a manager booking themselves in). Under our rules Android never copies it: each becomes a web proposal (P52–P59 below), and that part of Android waits for it.
- **Delete my account** still waits on P48 (how a second app may call web's account-deletion service) and your go-ahead.
- Double bookings, clash ticks, offline replays and Firebase rules are the main risks; each has a named rulebook answer below, and the tests run against web's real Firebase rules on the emulator before your test organisation (question Q7).

## Scope

From the parity checklist (Part A and Part B "Wave 3"): bookings **A26–A33**, leave request **A61**, own profile **A18**, notification toggles **A19**, change password **A21**, delete my account **A22**, My list picker **A38**.

Not in this plan: Warnings' clash approve (A34, wave 4: online only, `clashApprovalWrites`), leave decisions and booking leave for someone else (A62/A63, wave 4), local reminders after a toggle change (A77, wave 4), My Schedule's calendar export (A27: device calendars, not a Firestore write; later slice), the "Link organisation manually" sheet on My Profile.

## What exists today (wave 1, merged: PRs for slices 1–6)

- [Certain] `FirestoreWriter` (`core/data/.../write/FirestoreWriter.kt`) writes **partial updates of existing documents only** (`update`), checks `syncWriteAllowed`, adds `writeMetadataFields(uid, "android")` plus the server `updatedAt` when the call site says so, waits up to 15 s then reports Pending sync, and reads a gone document through `editOfMissingDocumentIsRefused`. Mark-as-read (`NotificationReadWriter`) is its first real user: `notificationReadWriteFields` → `{ set: { isRead: true } }`, `withMetadata = false` (RULEBOOK §13).
- [Certain] The outbox (`OutboxStore`, `OutboxReplayer`, `OutboxEntry`) has **one operation, `partialUpdate`**, built for `profile.own_fields` and `notifications.own_toggles`; it replays only for the account that queued it, stops after 5 tries, and asks `replayRefusedIsFinal`. Comments already say bookings "join in wave 3 with their own operations".
- [Certain] Wave 3 needs four things the layer does not have yet: (1) a **create** of a new document (plain `set`, never a merge); (2) a **set-merge** and a **whole-document set** for the two documents whose security rules allow only their own keys (`worksListPicks/{uid}`, `users/{uid}/private/taxIds`); (3) **transactions** (a delete with its tombstone; a Replace); (4) outbox operations for booking save / delete / Replace and leave create, plus the **Not synced page** (`offlineSyncResultRows`), which wave 1 did not build because only bookings produce its rows.
- [Certain] No Android test uses the Firestore emulator yet (no `useEmulator` in `core` or `app`).

## Firebase rules that decide whether an Android write is accepted (web `firestore.rules`, read only)

- [Certain] `updatedFrom` and a tombstone's `deletedFrom` accept `'android'` (lines 474, 1352). No rules change is needed for the platform name.
- [Certain] **Three documents refuse write metadata** because their rules list the only keys allowed: `worksListPicks/{uid}` (`projects`, `smallWorks`, `updatedAt` only, and `updatedAt == request.time`, line 2352), `users/{uid}/private/taxIds` (`utrNumber`, `vatNumber`, `updatedByUserId`, `updatedAt`, line 907), and inbox rows `notifications/{id}` on create (no `updatedBy` / `updatedFrom`, `isRead` false, `actorUserId` must be the signed-in user, line 1880). iOS writes all three without metadata. Each Android call site passes `withMetadata = false` naming the rule, until P40 (wave 1) puts it in the builders' answers.
- [Certain] Bookings: a manager may write only on a job they manage, found through `jobCollection` (`bookingWriteAllowed`, line 1282), so every booking create carries `bookingJobCollectionFields`; a tombstoned booking id can never be written again (`bookingTombstoned`); a manager's Office / WFH / Site survey booking must have `userId` = the signed-in user.
- [Certain] Leave (`holidayBookings`, line 2017): the owner may create a request only in the request shape (`status: 'pending'`, `approvedByUserId`, `approvedAt`, `decisionNote` all null) or, with Annual Leave Management (`'B'`), approved by themselves. `holidayRequestWriteFields` gives exactly these fields.
- [Certain] `users/{uid}` self-update allows `mobileNumber`, `profilePhotoURL`, `profilePhotoUpdatedAt`, `notificationPreferences` and the metadata keys (line 491).

---

## Item by item

Legend: ✅ Kotlin wrapper exists in `core/rulebook` · ➕ to add (the iOS wrapper named is its twin) · ⛔ no rulebook export (becomes a proposal).

### A18 — My Profile (mobile number, VAT / UTR, photo)

**iPhone** (`SettingsHubSupportViews.swift:149`, `UserStore.swift`): sticky Save; mobile number saved to the person's own `users/{uid}` and copied to their own Operatives row ("Mobile number saved."); VAT and UTR saved to `users/{uid}/private/taxIds` ("Billing details saved.", Pending sync offline); photo: camera or library, square crop, uploaded to Storage, then `profilePhotoURL` and `profilePhotoUpdatedAt` written ("Profile photo updated.").
**Offline:** `profile.own_fields` is allowed offline (RULEBOOK §2). iOS queues the billing details in its outbox (`enqueueOwnProfileFields`, whole document, no metadata) and hands the mobile number to Firestore's own queue. The photo upload is online only (no outbox).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Mobile number patch of `users/{uid}` | `userProfileWriteFields(before, next)` → `{ set, remove }` | ➕ | `FirebaseBackend.patchUserIdentity` → `CanonicalBusinessEngine.userProfileWrite` |
| Copy to own Operatives row | `linkedRosterRowFor`, `linkedRosterRowProfileFields`, `operativeRowWriteFields` | ➕ ➕ ➕ | `UserStore.linkedRowCopy` |
| Who may see / edit VAT, UTR | `canViewSensitiveProfile`, `resolveSensitiveProfile`, `sensitiveProfileDocPath` | ✅ ✅ ✅ | `UserStore.canViewSensitiveProfile` |
| VAT / UTR document | `sensitiveProfileWriteFields({ utrNumber, vatNumber, updatedByUserId })` (`SENSITIVE_VALUE_MAX`) | ➕ | `CanonicalBusinessEngine.sensitiveProfileWriteFields` |
| Photo checks | `photoPrepareRefusal`, `uploadAllowed`, `detectUploadContentType`, `UPLOAD_PHOTO_*` | ➕ | `StorageUploadPolicy` |
| Photo Storage path and the `users/{uid}` write | ⛔ | — | Swift only → **P58** |

**Writes:** `users/{uid}` partial update (`mobileNumber`) + metadata; `organizations/{orgId}/operatives/{id}` partial update of the linked row + metadata; `users/{uid}/private/taxIds` whole document `{ utrNumber, vatNumber, updatedByUserId, updatedAt: server time }`, **no metadata** (rules).
**Gaps:** P58 (photo). Known issue #22 (My Profile reads the user document once per session) is fixed in the same slice: the page listens to `users/{uid}`.
**Risks:** a write with metadata to `taxIds` is refused by the rules [Certain]; the linked-row copy must only ever touch the person's own row (the rulebook picks it; Android passes the roster as iOS does).

### A19 — My notifications toggles (plus the notifications check card and Sounds & haptics)

**iPhone** (`SettingsHubSupportViews.swift:616`, `AppSettingsStore.updateNotifications`): toggles from `visibleNotificationPreferenceKeys(audience)` with `notificationPreferenceCopy`; Save writes only the changed keys as dotted fields; failure "Not saved". The check card and Sounds & haptics are device-only (no Firestore).
**Offline:** `notifications.own_toggles` allowed offline; iOS queues the dotted patch in its outbox.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Which toggles, their words, stored values | `visibleNotificationPreferenceKeys`, `notificationPreferenceCopy`, `parseUserNotificationPreferences` | ✅ ✅ ✅ | same names |
| The write | `userNotificationPreferenceFieldPatch(changed)` → `{ "notificationPreferences.<key>": bool }` | ➕ | `CanonicalBusinessEngine.userNotificationPreferenceFieldPatch` |

**Writes:** `users/{uid}` partial update of `notificationPreferences.<key>` + metadata. Offline: outbox `partialUpdate` (already built).
**Gaps:** none. [Certain] Sounds & haptics are a per-device preference (RULEBOOK §15), stored on the phone only.

### A21 — Change password

**iPhone** (`ChangePasswordView.swift`, `FirebaseBackend.changePassword`): current, new, confirm; `passwordPolicyError(new, { email })`; "The new passwords do not match."; reauthenticate with the current password, then Firebase Auth `updatePassword`; "Password changed successfully", closes after 2 s. An expired session signs out.
**Offline:** `account.password` is online only (Save greyed with `OFFLINE_ONLINE_ONLY_MESSAGE`).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Password rule | `passwordPolicyError`, `passwordMinLength` (`PASSWORD_MIN_LENGTH`) | ➕ | `CanonicalBusinessEngine.passwordPolicyError` |
| Online only | `offlineAvailability('account.password')` | ✅ | `OfflinePolicy` |

**Writes:** none in Firestore (Firebase Auth only). **Gaps:** none.

### A22 — Delete my account

**iPhone** (`DeleteMyAccountView.swift`, `AccountDeletionClient.swift`): consequences card; `accountDeletionPath` decides handover required (no button) or delete with company (type each company name); type DELETE and the current password; reauthenticate; `POST /api/account/delete` with the ID token (20 s limit, no redirects); maps each answer to a message; clears local data and signs out.
**Offline:** online only.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Which path | `accountDeletionPath`, `ACCOUNT_HANDOVER_REQUIRED_MESSAGE`, `ACCOUNT_DELETE_WITH_COMPANY_MESSAGE` | ➕ | `CanonicalBusinessEngine.accountDeletionPath` |
| The server call and what each answer means | ⛔ (web `app/api/account/delete/route.ts`; the client contract is Swift) | — | **P48** (existing) |

**Writes:** none from the app (the server deletes). **Gaps:** P48. **Risk:** Google Play requires account deletion before release (wave 8); internal test builds can ship without it.

### A38 — ⚙ My list picker

**iPhone** (`MyWorksPickerSheet.swift`, `FirebaseBackend+WorksListPicks.swift`): rows from `myWorksPickerRows`, ticks with `myWorksPicksAfterToggle`, chips from `worksTabCounts`; Save writes one kind's whole list with a set-merge and closes at once; ticks made before the server answers are replayed on the answer.
**Offline:** iOS hands it to Firestore's own queue (Pending sync); **the rulebook has no offline action id for it**, so Android would grey it out (same situation as mark-as-read, P39) → **P59**.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Path, reader, gate | `myWorksPicksPath`, `parseMyWorksPicks`, `hasMyWorksList`, `myWorksTabLabel` | ✅ ✅ ✅ ✅ | same |
| Rows and ticks | `myWorksPickerRows`, `myWorksPicksAfterToggle`, `worksInTab`, `worksTabCounts`, `worksListSearch` | ➕ ➕ ✅ ✅ ✅ | same |
| The write | `myWorksPicksWriteFields(kind, ids, updatedAt)` → `{ projects \| smallWorks, updatedAt }` | ➕ | `FirebaseBackend.myWorksPicksWrite` |

**Writes:** `organizations/{orgId}/worksListPicks/{uid}` set-merge `{ projects or smallWorks, updatedAt: server time }`, **no metadata** (rules).
**Gaps:** P59 (offline id). The "Save enabled once the server answered, or after the wait" gate (`MyWorksPickerGate`) is screen state, not a business rule. [Likely]

### A26–A33 — Bookings

**iPhone** (parity checklist D2): Daily Overview's Book labour and edit sheets (A26), My Schedule's manager custom hours and Book yourself in (A27), the Book labour flow (A28), job scheduling's grid with Quick add (A29), Schedule booking with dates / hours / operatives and Select people (A30), Check these days, multi-person blocks and the confirmation (A31), the hours editor with overtime rate, unpaid break and delete (A32), Schedule subcontractor and its edit sheet (A33).
**Offline (RULEBOOK §2):** create, edit, delete (labour and manager schedule) and Replace are allowed offline and queued; deleting a subcontractor booking is online only (`bookingDeleteOfflineAction`); double bookings made offline are not blocked (warnings pick them up after sync); Daily Overview, Warnings and My Schedule are read only offline with "Last updated …".

**Who may do what** (all rulebook):

| Decision | Export | Kotlin | iOS twin |
|---|---|---|---|
| May open scheduling at all | `canScheduleOperatives` | ✅ | `UserStore.canOpenJobScheduling` |
| May create / edit / delete this booking | `canWriteBooking`, `canDeleteBooking`, `bookingRemoveAction` | ➕ ➕ ➕ | `UserStore.canWriteBooking(on:)`, `BookingStore.canDeleteBooking`, `JobAccessContext.bookingRemoveAction` |
| Which jobs and other places may be offered | `bookableJobs`, `canBookOtherLocationsFor` | ➕ ➕ | same names |
| Unbooked people for Book labour | `warningScopeFor` ✅, `unbookedLabourRowsOnDay`, `leaveCoverageRows` (with bank holidays) | ➕ ➕ | `BookLabourFlowView` candidates, `WarningsComputation.leaveCoverRowsOnDay` |

**Building the booking** (all rulebook):

| Step | Export | Kotlin | iOS twin |
|---|---|---|---|
| Slots offered on a day | `timeSlotAllowedOnDay`, `allowedTimeSlotsOnDay` | ➕ | `slotOffered`, `allowedTimeSlots` |
| Weekend notes, custom-hours prefill | `weekendBookingNote`, `weekendCustomHoursDefault`, `customHoursPrefillForDays` | ➕ | `customHoursPrefill` |
| No weekday + weekend in one request | `bookingDaysMixWeekdayAndWeekend`, `WEEKEND_WEEKDAY_MIX_MESSAGE` | ➕ | `singlePairPrefillDay`, `ScheduleDateSelectionPolicy.toggle` |
| Hours shown | `bookingHoursBreakdownDays`, `bookingShortfall`, `bookingHoursCountText`, `bookingHoursTiles`, `saveHoursLabel`, `bookingBreakText`, `bookingBreakDeductionText`, `unpaidBreakAppliesOnDay`, `payrollBreakOnDay` | ➕ (all) | `hoursBreakdown`, `bookingShortfall`, … |
| Unpaid-break warning | `customHoursBreakWarning` | ➕ | same |
| Overtime rate | `overtimeRateControl`, `overtimeRateCreateControl`, `overtimeMultiplierCreateFields`, `overtimeMultiplierMoveFields`, `overtimeMultiplierValidationError`, `revisedPayrollLineTimesError` | ➕ (all) | `createOtMultiplierOverride`, … |
| Which id is written as the person | `bookingPersonIdForWrite`, `bookingPersonIdForEdit` | ➕ | `Booking.writableOperativeId` |

**Checks before a save** (all rulebook):

| Check | Export | Kotlin | iOS twin |
|---|---|---|---|
| Same booking already exists → skip | `bookingRequestIdentity`, `isSameBookingRequest` | ➕ | same |
| Overlaps the person's other bookings (orange rows) | `bookingRequestClashIds` | ➕ | `bookingReplaceCandidates` |
| On annual leave (purple rows) | `bookingLeaveConflicts` | ➕ | `BookingConflictGate` rows |
| People already booked in a multi-person save | `multiPersonBookingBlocks` | ➕ | `MultiPersonBookingBlocksView` |
| Replace offered, its writes | `bookingReplaceOffer`, `bookingReplaceWrites`, `BOOKING_REPLACE_LABEL` / `_HELP` / `_CHOSEN_TEXT`, `BOOKING_CONFLICTS_HEADING`, `BOOKING_CONFLICT_DECISIONS` | ➕ | `FirebaseBackend.createBookingReplacing` |
| Delete on a signed timesheet warns | `bookingDeleteSignedTimesheetWarning` | ➕ | `BookingStore` delete |

**The writes** (Firestore paths as the builders define them):

| Write | Path | Builder | Kotlin |
|---|---|---|---|
| New labour booking | `organizations/{orgId}/bookings/{newId}` | `bookingWriteFields(input)` → `{ ok, fields }` (+ `bookingJobCollectionFields`), metadata | ➕ — **waits on P51** |
| Edit labour booking | same, existing id | `bookingUpdateWriteFields(before, next)` → `{ set, remove }` (slot group and job group together; `bookedBy`, `id`, `createdAt` never rewritten), metadata | ➕ |
| New manager schedule booking | `organizations/{orgId}/managerSiteBookings/{newId}` | ⛔ no create builder | **P52** |
| Edit manager schedule booking | same, existing id | `managerSiteBookingUpdateWriteFields(before, next)`, metadata | ➕ (the `next` shape waits on P52) |
| New / edit subcontractor booking | `organizations/{orgId}/subcontractorBookings/{id}` | `subcontractorBookingCreateFields` (document id = its `id`), `subcontractorBookingWriteFields`, metadata | ➕ (create waits on P51) |
| Delete (labour, manager) | the booking + `organizations/{orgId}/deletedBookings/{bookingId}` in one transaction | `bookingTombstonePath`, `bookingTombstoneWriteFields` (+ server `deletedAt`; **no metadata**, §1) | ➕ |
| Replace | new booking + each replaced booking's delete and tombstone, one transaction | `bookingReplaceWrites` | ➕ |
| "You've been booked" inbox rows | `organizations/{orgId}/notifications/{id}` | `notificationCreateFields(input, stored)` (no metadata), recipients `bookingCreatedRecipients`; text and id ⛔ | ➕ — text and id **P55** |
| Hours-changed and overtime reopen notices on edit / delete | same | `bookingHoursChangedRecipients`, `overtimeLineReopened`, `overtimeReopenedRecipients`, `overtimeReopenedMessage` | ➕ |

**Offline replay** (all rulebook): `bookingDeleteFingerprint`, `offlineDeleteReplayDecision`, `offlineDeleteRefusalDecision`, `offlineReplaceReplayDecision`, `offlineReplaceRefusalDecision`, `offlineReplaceOrganizationReadDecision`, `bookingReplayRefusedIsFinal` (`BOOKING_REPLAY_REFUSED_MESSAGE`), `offlineSyncResultRows`, `offlineSyncBookingText`, `offlineSyncResultNotificationText`, `OFFLINE_SYNC_RESULT_*`. All ➕. iOS twins: `OfflineSyncCoordinator`, `OfflineSyncResultStore`, `NotSyncedView`.

**Swift-only in the booking screens (gaps):**
- [Certain] The create shape: iOS builds the new booking in Swift (`BookingWritePatch.labourValues`: `date` as a Timestamp of the day, `createdAt`, the person id) and writes it with `setData(merge: true)`; `bookingWriteFields` exists but returns `date` / `createdAt` / `updatedAt` as millisecond numbers "each app writes as its Timestamp type" → **P51**.
- [Certain] Manager schedule bookings have no create builder and no "next" shape (`BookingWritePatch.managerValues`) → **P52** (blocks Book yourself in, Book labour for managers, Replace with a manager booking).
- [Certain] Turning the Check these days choices (✓ / ✕ / Replace) into the list of writes, the "every row resolved before Book" gate, `bookedBy` (iOS: first name and surname, else email) and the multi-day `bookingGroupId` are Swift (`BookingConflictGate`, `ScheduleOperativeView.proceedWithBooking`) → **P53**.
- [Certain] Schedule booking's date rules: "Book Saturday and Sunday separately…" (`PayrollTimePolicyCatalog.saturdayAndSundayMatch`) and the "Next 3 / 5 working days" chips (skip Saturday and Sunday only, not bank holidays) are Swift (`ScheduleDateSelectionPolicy`) → **P54**.
- [Certain] The "You've Been Booked" title, the message (dates formatted with the **phone's** locale and zone: `$0.formatted(date: .abbreviated…)`), its dedupe key and the row id derived from it (`syntheticNotificationId`) are Swift (`NotificationService.notifyBookedUsers`) → **P55**.
- [Likely] `warningScopeListsUnbookedLabour` reads one field of `warningScopeFor`'s answer; that is reading a rulebook answer, not a rule.

### A61 — Annual leave: book time off

**iPhone** (`HolidayView.swift` `submitHoliday`, `HolidayStore.createRequests`): pick days on the calendar (Full / AM / PM each); "Remaining after"; an allowance warning; refuse days that already have leave; one document per range (`holidayRequestRanges`); pending for operatives and request-flow managers, approved by themselves for self-bookers (`canSelfBookAnnualLeave`); approvers told (`notifyHolidayRequestSubmittedWhenSynced`: at once, or when an offline request reaches the server); "Annual leave request submitted for N days." / "Annual leave booked for N days."; Upcoming rows offer Remove (self-bookers) or Request cancellation.
**Offline:** `annual_leave.request` allowed offline for the person's own request (queued; approver notices wait for the server). Remove and Request cancellation have no offline id (online only).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Request or self-book, button label | `canSelfBookAnnualLeave`, `leaveSubmitLabel` (`LEAVE_SUBMIT_LABEL` / `_REQUEST_LABEL`) | ➕ ➕ | `AnnualLeaveSelfBookPolicy.canSelfBookAnnualLeave`, `usesAnnualLeaveRequestFlow` (its negation) |
| No-line-manager notice | `lineManagerRequiredError` | ➕ | `AnnualLeaveApproval.showsNoLineManagerNotice` |
| Ranges from the picked days | `holidayRequestRanges(picks)` | ➕ | `CanonicalBusinessEngine.holidayRequestRanges` |
| The document | `holidayRequestWriteFields(input)` (organisation zone) | ➕ — **waits on P51** | `FirebaseBackend.saveHolidayBooking` |
| Balance and "Remaining after" | `annualLeaveBalance`, `leaveDaysInRange`, `leaveRecordDayKeys`, `leaveRecordsForAccount` | ✅ ➕ ➕ ✅ | same |
| Approvers told | `holidayRequestRecipients`, `leaveApproverIds`, `HOLIDAY_REQUEST_SUBMITTED_TYPE`, `notificationCreateFields`; text and id ⛔ | ➕ | **P55** |
| Already has leave on a picked day; allowance warning | ⛔ | — | `HolidayView.hasExistingHoliday`, `AnnualLeavePolicy.validateProposedDaySlots` → **P56** |
| Request cancellation; change a half day | ⛔ (no builder; Swift `HolidayStore.changedFields`, `validateTimeSlotIncreaseAgainstAllowance`) | — | **P57** |
| Remove (self-booker) | plain delete of `holidayBookings/{id}`; who sees it from `canSelfBookAnnualLeave` | ➕ | `HolidayStore.deleteBooking` |

**Writes:** `organizations/{orgId}/holidayBookings/{newId}` create: `id`, `organizationId`, `userId`, `operativeId`, `startDate` / `endDate` (Timestamps of organisation-zone midnight), `startDayKey`, `endDayKey`, `status`, `timeSlot`, `approvedByUserId`, `cancellationRequestedByUserId: null`, `decisionNote: null`, plus (app-added today, P51) `cancellationRequestedAt: null`, `createdAt`, `updatedAt`, `approvedAt` when approved, and metadata. Inbox rows to approvers (no metadata).
**Gaps:** P51, P55, P56, P57.

---

## Risks

- **Double bookings.** [Certain] Online, every save runs `isSameBookingRequest` (skip exact repeats), `bookingRequestClashIds` and `bookingLeaveConflicts` (Check these days), and `multiPersonBookingBlocks`; nothing is saved until each row is ✓, ✕ or Replace. Two phones booking the same person at the same moment both save, and Warnings shows the clash: that is the rulebook's answer (§2 "Last write wins"; §5 clashes). Offline, double bookings are not blocked (§2).
- **Clash acknowledgement is not approval.** [Certain] A ✓ on Check these days books both and leaves a clash warning; it never writes `acceptedBookingClashes` or `warningResolutions` (approval is the online-only Warnings action, `approvals.clash`, wave 4). The plan's tests assert no such write.
- **A create with the wrong date type** (P51). [Certain] A number in `date` sorts below every Timestamp in Firestore, so the booking falls out of every `date >=` listener, on Android and iPhone. Android writes no create until P51.
- **Offline replay conflicts.** [Certain] Handled by the rulebook's decisions, in one transaction: deleted elsewhere (tombstone) → `BOOKING_REPLAY_REFUSED_MESSAGE`; changed elsewhere since an offline delete or Replace → `refuseChanged`; permission lost → `refusePermission`; a queued Replace for another company resolves through `offlineReplaceOrganizationReadDecision`. Each refusal becomes a Not synced row (`offlineSyncResultRows`) and a local notification, never a Firestore row. Outbox order matters: a later edit of a queued create joins the create; a delete of a queued create drops both (`dropLocal`); a queued delete replaces a queued edit (§2). [Likely] the hardest part to review; it gets its own slice and fake-Firestore JVM tests for every decision.
- **Leave requested twice from two phones.** [Likely] Nothing in the rulebook stops two pending requests for the same day made offline on two devices; iOS has the same gap (its overlap check is Swift and local). P56 asks for the check as a rule that also runs on replay.
- **Rules refusing an 'android' write.** [Certain] The three no-metadata documents above; `holidayBookings` owner shapes; a manager booking a job they do not manage; any write to a tombstoned booking id. Each is tested against web's real `firestore.rules` on the emulator (Q7) before the test organisation.
- **Write waits.** [Certain] Booking saves wait 2 s, then 4 s budget, then 1 s per later write on iOS (`BookingWriteSession`); Android copies the numbers as named constants under P37 (wave 1), as wave 1 did for 15 s.
- **App Check.** [Likely] Writes need the same App Check debug token reads already use on the test emulator; nothing new to register.

## The slices (one branch and PR each, in this order)

Each slice: independent review, fast tests here (`./gradlew testDebugUnitTest`), the emulator tests listed, green CI, then merge. Each PR carries the 4-factor table; the one for each slice is below.

### Slice 1 — own account: profile, toggles, My list, password (A18 minus photo, A19, A21, A38)

- Writer: add `setMerge(path, fields)` and `setDocument(path, fields)` (whole document) beside `update`, both through `syncWriteAllowed` and the bounded wait; call sites name the rule that forbids metadata.
- Outbox: `partialUpdate` gains a whole-document variant for `taxIds` (iOS `replacesDocument`), replayed with the server time.
- My Profile listens to `users/{uid}` (known issue #22); mobile number save with the linked Operatives row copy; VAT / UTR save; photo row shown, Change hidden until P58.
- My notifications Save; device-only Sounds & haptics; the notifications check card (system permission state only).
- Change password (online only).
- My list picker (online only until P59).
- Wrappers ➕: `userProfileWriteFields`, `linkedRosterRowFor`, `linkedRosterRowProfileFields`, `operativeRowWriteFields`, `sensitiveProfileWriteFields`, `userNotificationPreferenceFieldPatch`, `passwordPolicyError`, `passwordMinLength`, `myWorksPickerRows`, `myWorksPicksAfterToggle`, `myWorksPicksWriteFields`.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P58, P59 proposed) | No change | Writes own profile, toggles, My list, password | `userProfileWriteFields`, `sensitiveProfileWriteFields`, `userNotificationPreferenceFieldPatch`, `myWorksPicksWriteFields`, `passwordPolicyError` |

### Slice 2 — booking write layer, no new screen (A80/A81 for bookings)

- Writer: `create(path, fields)` (plain `set` of a new document id, never a merge), `transaction { }` for delete + tombstone and Replace, with the same wait, Pending sync and refusal reading.
- Outbox operations: `bookingSave` (create or edit, with the baseline `bookingDeleteFingerprint` and the copy before the edit), `bookingDelete` (with tombstone and fingerprint), `bookingReplace` (one item), `leaveCreate`; join rules as §2; replay through the rulebook decisions listed above.
- Not synced page, banner row and local notification (`offlineSyncResultRows`, `OFFLINE_SYNC_RESULT_*`, `offlineSyncResultNotificationText`), "Undo delete" / "Undo replace" in the sync list.
- Wrappers ➕: every "Offline replay" export above, `bookingTombstonePath`, `bookingTombstoneWriteFields`, `bookingReplaceWrites`, `bookingDeleteOfflineAction`, `notificationCreateFields`, `notificationRelatedId`.
- Exercised with fake entries and a fake Firestore; nothing user-visible writes a booking yet.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change | No change | Create / transaction writes, booking outbox operations, Not synced | `offlineDeleteReplayDecision`, `offlineReplaceReplayDecision`, `bookingReplayRefusedIsFinal`, `offlineSyncResultRows` |

### Slice 3 — edit and delete existing bookings (A26 edit sheets, A29 cell edit, A32, A33 edit)

- Hours editor (slot chips, quarter-hour times, unpaid break, overtime rate and More rates, PAYE note, revised amount, Save · X hours, delete confirmation) for labour bookings from Daily Overview, My Schedule and the job grid.
- Manager schedule booking edit **of times and break only** (the fields `managerSiteBookingUpdateWriteFields` compares; anything needing the full `next` shape waits on P52).
- Subcontractor edit sheet; subcontractor delete online only.
- Deletes with tombstone, offline too; signed-timesheet warning; overtime reopen and hours-changed notices (rulebook recipients and message).
- Wrappers ➕: `canWriteBooking`, `canDeleteBooking`, `bookingRemoveAction`, `bookingUpdateWriteFields`, `managerSiteBookingUpdateWriteFields`, `subcontractorBookingWriteFields`, the "Hours shown" and "Overtime rate" exports, `bookingDeleteSignedTimesheetWarning`, `bookingHoursChangedRecipients`, `overtimeLineReopened`, `overtimeReopenedRecipients`, `overtimeReopenedMessage`.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change | No change | Edit and delete bookings, offline too | `bookingUpdateWriteFields`, `bookingTombstoneWriteFields`, `offlineDeleteReplayDecision`, `overtimeRateControl` |

### Slice 4 — leave request (A61 book time off) — **after P51, P55, P56 are synced**

- Day picking with Full / AM / PM, totals and "Remaining after", the allowance warning and overlap refusal (P56), Submit / Submit request, one document per range, approver notices (P55), offline queue (`leaveCreate`), Remove for self-bookers (online only). Request cancellation and the half-day editor after P57.
- Wrappers ➕: `canSelfBookAnnualLeave`, `leaveSubmitLabel`, `lineManagerRequiredError`, `holidayRequestRanges`, `holidayRequestWriteFields`, `holidayRequestRecipients`, `leaveApproverIds`, `leaveDaysInRange`, `leaveRecordDayKeys`, plus the P51 / P55 / P56 exports.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P51, P55, P56 (and P57 for cancellation) | Switch to the same new exports when synced | Leave requests, offline too | `holidayRequestWriteFields`, `holidayRequestRanges`, `canSelfBookAnnualLeave` |

### Slice 5 — new labour bookings from job scheduling (A29 Quick add, A30, A31) — **after P51, P53, P54, P55**

- Schedule booking (dates, hours, operatives, at-a-glance, bottom bar), Select people, Check these days (✓ / ✕; Replace comes in slice 7), multi-person blocks, Booking confirmation, Quick add.
- Creates through `bookingWriteFields` (P51 shape) with `bookingJobCollectionFields`; "You've been booked" notices (P55).
- Wrappers ➕: `bookableJobs`, `timeSlotAllowedOnDay`, `allowedTimeSlotsOnDay`, `bookingDaysMixWeekdayAndWeekend`, `weekendBookingNote`, `customHoursPrefillForDays`, `customHoursBreakWarning`, `bookingRequestIdentity`, `isSameBookingRequest`, `bookingRequestClashIds`, `bookingLeaveConflicts`, `multiPersonBookingBlocks`, `bookingPersonIdForWrite`, `bookingWriteFields`, `bookingJobCollectionFields`, `bookingCreatedRecipients`, `overtimeMultiplierCreateFields`, plus the P53 / P54 exports.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P51, P53, P54, P55 | Switch to the same new exports when synced | Book people on jobs, offline too | `bookingWriteFields`, `bookingRequestClashIds`, `bookingLeaveConflicts`, `multiPersonBookingBlocks` |

### Slice 6 — Book labour, My Schedule bookings, subcontractors (A26 Book labour, A27, A28, A33 create) — **after P52 (and slice 5's proposals)**

- Book labour from Daily Overview (people, destination, Other locations, project list, slot steps, custom hours, save), Book yourself in and manager custom hours on My Schedule, Schedule subcontractor.
- Wrappers ➕: `unbookedLabourRowsOnDay`, `leaveCoverageRows`, `canBookOtherLocationsFor`, `subcontractorBookingCreateFields`, the P52 exports.
- The operative half of Book labour (labour bookings only) can move into slice 5 if P52 is late. [Likely]

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P52 | Switch to `managerSiteBookingCreateFields` when synced | Book labour, Book yourself in, subcontractor bookings | `unbookedLabourRowsOnDay`, `canBookOtherLocationsFor`, P52 |

### Slice 7 — Replace, online and offline (A31 Replace)

- Replace on Check these days (`bookingReplaceOffer`, `BOOKING_REPLACE_*`), written as one transaction (`bookingReplaceWrites`), refused with the iOS messages when a replaced booking changed or went; offline as one queued item with undo; replay through `offlineReplaceReplayDecision` / `offlineReplaceRefusalDecision`.
- Separate because it deletes other people's work in the same step; it deserves its own review.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change | No change | Replace, offline too | `bookingReplaceOffer`, `bookingReplaceWrites`, `offlineReplaceReplayDecision` |

### Slice 8 — Delete my account (A22) — **after P48 and the owner's go-ahead**

- The page, `accountDeletionPath`, reauthentication, the server call per P48's contract, local data cleared, signed out; the gates' Delete my account button (known issue #41).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P48 (contract for a second client) | No change | Delete my account | `accountDeletionPath` |

## Web proposals this plan raises (P51–P59; for a web session; Android never works around them)

- **P51** — create builders give a Firestore-ready document. Today `bookingWriteFields`, `subcontractorBookingCreateFields` and `holidayRequestWriteFields` return instants as millisecond numbers (`date`, `createdAt`, `updatedAt`; `startDateMs`, `endDateMs`) and leave fields to the app (`cancellationRequestedAt: null`, `createdAt`, `updatedAt`, `approvedAt` for leave). Proposal: each returns `{ set }` with time tokens (as the legal pack does) or a list of the fields that are Timestamps, and says the new-id form (iOS: an upper-case UUID; the rulebook only says "a new document id"). Blocks every create on Android.
- **P52** — manager schedule bookings: `managerSiteBookingCreateFields(input)` (and the normalised `next` shape for `managerSiteBookingUpdateWriteFields`), with `organizationId`, `locationType` / `locationId` / `customLocationName`, slot and clock times, break, `bookingGroupId`, `otMultiplierOverride`, `jobCollection` for job places. iOS: `BookingWritePatch.managerValues` (Swift). Blocks Book yourself in, Book labour for managers and Replace with a manager booking.
- **P53** — the booking save plan: `bookingSavePlan({ requests, decisions, existing })` → which bookings to create, which to skip as the same booking, which days were dropped, which to replace, and whether Book is allowed yet (every row resolved); plus `bookedBy` (iOS: "First Surname", else the email) and the multi-day `bookingGroupId`. iOS: `BookingConflictGate`, `ScheduleOperativeView.proceedWithBooking`, `BookLabourFlowView` save.
- **P54** — Schedule booking date rules: the Saturday-and-Sunday-together rule and its message ("Book Saturday and Sunday separately, or align them in Organisation settings → Working hours."; `PayrollTimePolicyCatalog.saturdayAndSundayMatch`), and the quick chips "Next 3 / 5 working days" (iOS skips Saturday and Sunday only; should bank holidays be skipped too?). iOS: `ScheduleDateSelectionPolicy`.
- **P55** — inbox notices for bookings and leave: title, message and row id. "You've Been Booked" / "{booker} booked you for {job} on {dates}." (iOS formats the dates with the phone's locale and zone, which breaks §1 "one business time zone"); "Annual Leave Request" / "Annual Leave Cancellation" / "{name} requested {what} {dates}. Tap to review."; the dedupe keys and `syntheticNotificationId` (a UUID derived from the key in Swift), so a notice sent twice from two apps is one row. Proposal: `bookingCreatedNotice(...)`, `holidayRequestNotice(...)` → `{ id, title, message, dayKey }` in the organisation zone, and `notificationDocumentId(dedupeKey)`.
- **P56** — leave request checks: "already has leave on a picked day" (iOS `hasExistingHoliday`: the person's records that are not rejected, through `leaveRecordDayKeys`, checked in Swift) and the allowance warning ("In {year} you have N days of annual leave left (after booked and pending), but this selection needs M days. You can still send it, and your line manager can allow it."; `AnnualLeavePolicy.validateProposedDaySlots`). Proposal: `leaveRequestCheck({ picks, records, balanceInputs })` → `{ refusal, warning }`, also usable on replay of an offline request.
- **P57** — own leave changes: Request cancellation (`cancellationRequestedAt`, `cancellationRequestedByUserId`) and the half-day editor (slot change, `validateTimeSlotIncreaseAgainstAllowance`) are Swift (`HolidayStore.changedFields`). Proposal: `holidayCancellationRequestWriteFields`, `holidaySlotChangeWriteFields` and its allowance check; and say whether either is allowed offline (an `OFFLINE_ACTIONS` id or online only).
- **P58** — profile photo: the Storage path (`organizations/{orgId}/userProfiles/{uid}/{profileObjectName}`), the image limits (iOS: JPEG quality 0.82, 2 MB, "Profile photo is too large. It must be 2 MB or smaller.") and the `{ profilePhotoURL, profilePhotoUpdatedAt: server time }` write are Swift (`uploadUserProfilePhoto`, `updateUserProfilePhotoURL`). Proposal: `profilePhotoStoragePath(orgId, uid)`, `profilePhotoWriteFields(url)` and the limits as constants, beside the existing `photoPrepareRefusal` / `uploadAllowed`.
- **P59** — My list picks have no `OFFLINE_ACTIONS` id, so Android greys the Save out offline while iOS lets Firestore queue it. Proposal: the owner decides; web adds `works.my_list` either way so it is explicit (the same question as P39 for mark-as-read).
- **P60** (added in slice 2) — the refusal text for an offline Replace that would remove the unsent new booking of another queued Replace, and for one whose replaced booking is being sent right now. iOS words both in Swift (`OfflineOutboxStore.replaceOfUnsentReplaceMessage`, `replaceWhileSendingMessage`). Proposal: both as rulebook text constants beside `OFFLINE_REPLACE_CHANGED_MESSAGE`. Until then Android's queue refuses the Replace (`Conflict`) with no text of its own (known issue #53).

## Emulator tests the owner will run on the Mac (per slice)

The cloud session cannot start the emulator. Each slice lists exact commands, one module at a time:

1. `./gradlew :core:rulebook:connectedDebugAndroidTest` — every new wrapper answers from the real rulebook (all slices). You should see `BUILD SUCCESSFUL`.
2. `./gradlew :core:data:connectedDebugAndroidTest` with the Firebase emulator running web's rules (Q7) — the writes are accepted, and the refused ones are refused:
   - Slice 1: own `users/{uid}` patch with metadata accepted; `taxIds` and `worksListPicks` accepted without metadata and **refused with it**; another person's `taxIds` refused for an operative.
   - Slice 2: create on a new id; delete + tombstone in one transaction; a write to a tombstoned id refused; each replay decision (`apply`, `alreadyGone`, `refuseChanged`, `refusePermission`, `dropLocal`) on seeded documents.
   - Slice 3: a manager's edit of a job they manage accepted, of another job refused; offline delete replayed after the booking changed elsewhere → Not synced row.
   - Slice 4: a pending request accepted; an approved own request refused without Annual Leave Management and accepted with it; the inbox row to the approver accepted (no metadata).
   - Slices 5–7: bookings appear in the `date >=` listener after create (the P51 check); a Replace leaves no half-applied state when one replaced booking changed.
3. `./gradlew :app:connectedDebugAndroidTest` — the screens (Compose tests). You should see `BUILD SUCCESSFUL`.
4. Then, on your test organisation only: the same action on Android and on the iPhone, side by side, and the result checked on web.

## Questions for the owner

- **Q6 — go-ahead for slice 1.** May I build slice 1 (your own profile, notification switches, My list and password, on your test organisation) and slices 2 and 3 (booking edits and deletes, offline too) without waiting for web? Recommended: yes; none of them needs a web change.
- **Q7 — Firebase rules on the emulator.** May the data tests start the Firestore emulator with web's real rules file read from your web checkout (`../project-planner-web/firestore.rules`, read only, never copied into Android)? It is the only way to catch a rule that refuses an Android write before your test organisation. Recommended: yes. (Q3 asked whether the Firebase CLI is installed.)
- **Q8 — wait for P51 before any new booking or leave request.** Recommended: yes. The alternative (Android reading the builders' comments to decide which fields are dates) is the guessing our rules forbid, and the cost of a mistake is bookings that vanish from every phone.
- **Q9 — send P51–P59 to web as one prompt?** Recommended: yes, P51, P53, P55 and P56 first (they unblock leave and job bookings), then P52, P54, P57, P58, P59.
- **Q10 — test bookings and notices.** Slices 3–7 create, change and delete bookings on your test organisation and send "You've been booked" and leave notices to its test accounts. Which jobs and people may I use? Recommended: one test job and two test operatives set aside for this.
- **Q11 — My list offline (P59).** Should the My list Save work offline (as the iPhone does today) or be online only? Recommended: allowed offline; it only touches your own list.
- **Q12 — profile photo.** Until P58, Android shows your photo but has no Change button. OK? Recommended: yes.

### Owner's answers (9 Dec 2026: "action all items")

The owner accepted every recommendation:
- **Q6:** yes. Slices 1, 2 and 3 go ahead without waiting for web.
- **Q7:** yes. The Firestore emulator runs web's rules, read in place and never copied.
- **Q8:** yes. Wait for P51.
- **Q9:** yes. One web prompt, P51, P53, P55 and P56 first.
- **Q11:** yes. My list may be saved offline.
- **Q12:** yes. No photo Change button until P58.

**Q10 is still open.** It needs names that only the owner has, and slices 3–7 need it before any on-device check. Slices 1–2 don't: they touch only the signed-in person's own documents and the Firestore emulator.

⏳ Waiting on Q10 (test jobs and people) · Next: slice 1 (own account writes) · Your move: name the test job and operatives for Q10, and send P51–P59 to a web session.
