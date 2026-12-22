# Web prompt: what Android still needs from the rulebook for the 1 Jan 2027 launch (21 Dec 2026)

For the owner (not part of the paste):
1. Paste the block below into the **same web chat** that has the 21 Dec prompt (P330, P370–P379, P380, P381, P410, P411), or a new web chat in `project-planner-web` if that one has finished.
2. It tells web to finish the 21 Dec prompt first, then do these in small releases, Order emails first.
3. Each time web reports a version, type `rulebook <VERSION> merged` in the Android chat.

```text
Task: rulebook exports the Android app still needs for the 1 Jan 2027 launch, in priority order.
Rulebook today: 1.133.0 on main; 1.134.0 (alignment group 3) on branch w1134-group3, not merged yet. Merge it first.

FIRST: the 21 Dec prompt (P330, P370–P379, P380, P381, P410, P411). Rulebook 1.133.0 and 1.134.0 cite none of those
numbers. If you shipped them under other names, list the exports for each P number. If you have not done them, say so
in one line and stop: the owner will paste that prompt again (do not redo it from memory). Otherwise start Release 1.

CONTEXT (you cannot see the Android repo; everything you need is here)
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical -> dist/canonical-business.js)
  through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. Android writes NO business rule in Kotlin,
  not even as a stopgap. Where the rulebook has no answer, Android leaves the feature off or shows
  "Couldn't load the rules — try again". So every item below is a feature that is off or wrong on Android today.
- The iPhone (project-planner-ios, read only from here) and often web app code decide each item outside lib/canonical.
  File and function names are given so you can read the iPhone's behaviour. Behaviour = the iPhone's today, unless
  an item says the iPhone is wrong. Where web app code does the same thing differently, ask the owner (plain English,
  one question per difference, what each choice means for real people) before you pick.
- Do not change project-planner-ios or project-planner-android. Write the iOS hand-off with npm run rulebook:handoff.
- Do not read or change production data, Firebase rules, indexes, Cloud Functions, billing or Firebase settings.
  If an item needs one, stop and give the owner numbered steps.

YOUR PROCESS, every release
- Before adding a function, search lib/canonical and the manifest for one that already does it; reuse it and say so.
- Plain JSON in and out. Days YYYY-MM-DD, moments ISO-8601 UTC (or epoch ms), the organisation's IANA zone
  (organizationTimeZone(country)), never the device's. English text via englishText.ts, no Intl / toLocale.
- Builders return Firestore-ready fields the way the existing create builders do; the caller adds writeMetadataFields.
- Minor version bump, changelog entry in docs/RULEBOOK.md (cite the P number), tests in canonical.test.ts, contract
  fixtures in cross-platform-contract.json, npm run build:canonical (manifest updated), own branch, independent review,
  the 4-factor table (Web / iOS / Android / Shared rule) in the PR body. Merge when green and reviewed.
- SMALL RELEASES, most urgent first. Release 1 = items 1–3 (material Order emails, launch-critical). Release 1b =
  items A–C (website, for the Play listing; can run beside Release 1). Release 2 = items 4–8. Then one release per group in the order below. If time runs short, stop after a finished release and report
  what is left; never half-ship an item.

==================== RELEASE 1: material ORDER emails (launch-critical, owner decision 21 Dec) ====================
The owner decided both Quote and Order material emails ship on 1 Jan. Android has Order hidden until 1 and 2 exist.

1. P400 — one wholesaler per order.
   Today: web lib/materials/sendListLogic.ts orderBlockedForMultipleWholesalers (app code, not lib/canonical);
   iOS Views/MaterialsSendListSheet.swift beginSend (the `wholesalerIds.count > 1` check, alert "Multiple
   wholesalers" / "Orders can only go to one wholesaler at a time.").
   Ask: materialOrderWholesalerCheck({ requestType: 'quote' | 'order', wholesalerIds: string[] }) -> { ok: boolean,
   message: string | null }; refuses an 'order' whose ticked contacts belong to more than one wholesaler; a quote is
   never refused. Constants MATERIAL_ORDER_ONE_WHOLESALER_TITLE ("Multiple wholesalers") and
   MATERIAL_ORDER_ONE_WHOLESALER_MESSAGE ("Orders can only go to one wholesaler at a time."). (A refusal reason
   inside materialOrderRecipientCheck for requestType 'order' would also do: your choice, say which.)
   Tests: order to 2 wholesalers refused; order to 1 ok; quote to 2 ok; no wholesaler (one-off only) ok.
   Unblocks Android: Materials Send list, Order button.

2. P401 — the resend review.
   Today: web sendListLogic.ts partitionMaterialsForResend, resendHeadline, resendSubheadline, isQuotedStatus /
   isOrderedStatus (app code); iOS MaterialsSendListSheet.swift beginSend + ResendDialogState and
   MaterialsResendIncludeExcludeSheet ("Review materials").
   Ask: partitionMaterialsForResend(lines: [{ id, status }], requestType) -> { alreadyQuoted: id[],
   alreadyOrdered: id[], fresh: id[], needsDialog: boolean }. needsDialog: for a quote when any line is already
   quoted; for an order when any line is already quoted or ordered. Read status with the existing
   normalizeMaterialWorkflowStatus / MATERIAL_STATUS_SYNONYMS (no second status list).
   Words as exports: resendHeadline(quotedCount, orderedCount), resendSubheadline(requestType), and constants for
   the sheet: title "Review materials", section titles "Already sent for quote", "Already ordered", "New items",
   the hint "Tap the red × to exclude an item from this send.", buttons "Cancel" and "Continue". Take the exact
   words from iOS; where web's differ, ask the owner.
   Tests: quote with a quoted line -> dialog; quote with only ordered lines -> no dialog; order with an ordered line
   -> dialog; all draft -> no dialog; status synonyms.
   Unblocks Android: Materials Send list, Order (and Quote resend).

3. P440 — rule bug: materialDeliveryInstant is an hour out on clock-change days.
   lib/canonical/materialDelivery.ts materialDeliveryInstant adds clockMinutes to the organisation's midnight, so on
   a clock-change day the wall-clock time is wrong (Europe/London, 29 Mar 2026, 09:00 -> 10:00 BST). iOS has the same
   bug (CanonicalBusinessEngine.materialDeliveryInstant calls the script). defaultMaterialDeliveryRequiredAt inherits it.
   Ask: build the instant from the wall-clock time HH:mm on dayKey in the organisation's zone (as the booking clock
   rules already do). Same signature. Tests: 29 Mar 2026 and 25 Oct 2026 in Europe/London at 09:00 and 16:00; an
   ordinary day unchanged. Patch or minor bump, your call.
   Unblocks Android: the Order email's "delivery required" time.

==================== RELEASE 1b: the website, for the Google Play listing (no rulebook change; own small PR) ====================
Google Play needs these before the Android app is listed. They are web pages and text, not lib/canonical, so no
rulebook bump unless you add the optional constants. Legal wording: the owner approves it before merge.

A. P143 — the Google Play link names the wrong app. lib/marketing/content.ts PLAY_STORE_URL ends in
   id=us.projectplanner; the Android app id is us.projectplanner.android. Fix it (used by
   components/marketing/StoreBadge.tsx). Optional: APP_STORE_IDS / appStoreLink(platform) in lib/canonical.
B. P144 — a public (signed-out) account-deletion page, e.g. /account/delete, for the Play listing's deletion link:
   names the app on iPhone, Android and web; the in-app steps (Settings, then the delete-account row,
   ACCOUNT_DELETE_COPY.rowLabel); sign-in that lands on that row; the email route for someone who cannot sign in.
   It deletes nothing itself. Plus a short statement, from the code, of what deletion removes and keeps and for how
   long (rosterAnonymisePatch, scheduleOrganizationDeletion, DELETION_RESTORE_DAYS = 30).
C. P145 — lib/legal/processors.ts and the privacy policy do not name Android: add Android to every row it uses
   (Firebase Auth / Firestore / Storage, FCM, App Check with Play Integrity, wa.me links). Leave map / postcode
   services off Android unless the owner says Android uses them.

==================== RELEASE 2: Home, menus, My Schedule ====================

4. P35 — Getting started card: the "Invite your team" count.
   Today: onboardingChecklist(org, counts) takes counts.people from the app. Web components/home/HomeScreen.tsx
   counts users without creatorUserId (exact id); iOS Views/GettingStartedHomeCard.swift counts the folded roster
   without the creator under ANY id the row goes by (id, formerUserIds, sameEmailUserIds). Both pass pendingInvites 0.
   They differ: owner question (recommend the iPhone's, every id).
   Ask: onboardingTeamCount({ roster (rosterPeople rows), organization }) -> number | null (null while the roster is
   not loaded), or let onboardingChecklist take the roster itself. Tests: creator under a former id is not counted;
   roster not loaded -> null.
   Unblocks Android: Home "Getting started" card (never shows on Android today).

5. P111 (b) — company logo storage path.
   Today: iOS FirebaseBackend.swift uploadOrganizationLogoFile; web lib/firebase/storageUtils.ts companyLogoPath:
   organizations/{orgId}/branding/company_logo/{object}. Limits already exist (UPLOAD_ALLOWED_TYPES.company_logo).
   Ask: companyLogoStoragePath({ organizationId, fileName, nowMs }) built with storedFileObjectName (as
   profilePhotoStoragePath), plus the write field(s) for the stored URL (e.g. companyLogoWriteFields(url)).
   Unblocks Android: Company details logo upload, so Getting started's first step can be completed on Android.

6. P36 — who may open Clients and Job types.
   Today: iOS Navigation/MainMenuCatalog.swift: Clients for !isOperativeMode(), Job types for hasAdminAccess(), in
   Swift. The rulebook gates only the Home tiles (homeQuickActionEligible 'staff-clients' = not operative,
   'staff-job-types' = admin) and NAVIGATION_PAGE_KEYS has no clients / jobTypes.
   Ask: canOpenClients(user) and canOpenJobTypes(user) (or add both page keys to navigationPages / canOpenNavigationPage),
   and make homeQuickActionEligible use them, so tile, menu row and page agree. Say whether managers may edit clients
   (clientWriteFields exists) and job types (jobTypesChangeWriteFields exists), matching firestore.rules.
   Unblocks Android: Clients and Job types pages (built, closed today), their Home tiles, menu rows and the job form's
   shortcuts.

7. P301 — Home quick actions: device storage keys.
   Today: iOS Core/LocalLayoutPreferences.swift "homeQuickActionOrder.{uid}" and Views/HomeView.swift
   "homeQuickActionCustomizeHint.{uid}"; Android copies these strings. The rulebook already has
   homeOverviewMetricsStorageKey for the metrics.
   Ask: homeQuickActionOrderStorageKey(uid) and homeQuickActionHintStorageKey(uid), same strings as iOS.
   Unblocks Android: removes the last Swift-copied value on Home's quick actions (small).
   (P302, tile titles: we believe 1.133.0's MENU_ITEM_LABELS / "stored labels are never read" settles it, since
   HOME_QUICK_ACTION_TILES titles match the menu words. Just confirm in your report; no work unless you disagree.)

8. P430 — My Schedule "Add this week to Calendar" (after items 1–7).
   Today, three ways, none in the rulebook: iOS Views/MyScheduleView.swift weekExportEvents (manager view ~L2170,
   operative week ~L3235), Models/OperativeBookingInterval.swift and ManagerScheduleInterval.swift calendarBlock /
   scheduleLabel (start / end = the booking's slotInterval minutes as wall-clock times on the booking's day in the
   organisation zone; a finish past 24:00 on the next day; no interval -> midnight–08:00, manager AM/PM
   midnight–04:00, a Swift fallback; title "<place> – <scheduleLabel>", place "<jobNumber> <siteName>", location
   display name, custom name, else "Site"; a labour booking whose job is not loaded is left out). iOS
   ScheduleCalendarExport.swift also packs a week into one Google / Outlook event with the PHONE's zone
   (TimeZone.current). Web lib/scheduling/bookingCalendarExport.ts + components/schedule/AddWeekToCalendarButton.tsx
   use their own slot table and the BROWSER's zone, and an .ics with floating times.
   Ask:
   - scheduleCalendarEvents({ labour, managerSchedule, places, policyState, timeZone }) -> [{ id, collection, dayKey,
     title, startIso, endIso, startLocal "YYYY-MM-DDTHH:mm", endLocal, timeZone }] over the reader rows My Schedule
     shows, each priced on its own day (slotInterval under that day's working hours), wall-clock times right on
     clock-change days, overnight finishes on the next day. Decide the title words once, and what a booking with no
     interval does (owner question; recommend leaving it out rather than inventing midnight–08:00).
   - scheduleCalendarIcs(events, calendarName) -> .ics text with TZID (or UTC) times, UID "pp-booking-<id>@projectplanner"
     as web, CRLF lines, escaping. (The owner is expected to choose "share an .ics" on Android.)
   - Optional: scheduleCalendarPackedEvent(events) for iOS's one-event Google / Outlook pack, in the organisation zone.
   - Words: "Add this week to Calendar", "No bookings this week to add.", "Add this week", "Choose which calendar to
     add this week's bookings to.", and the result messages (iOS and web differ: owner question).
   Unblocks Android: My Schedule calendar export.

==================== RELEASE 3+: Timesheets and pay (in this order; P232 first) ====================
Android today: Timesheets landing, My Timesheets, User timesheets and Review Timesheet are read only, plus a line
manager's approve / decline of price work and expenses. Signing, labour lines, export and the weekly report need the
iPhone or web. The rulebook already has: signedTimesheetBookingChanges, timesheetChangesWithLateExtras,
signedTimesheetChangesWithPayMarker, timesheetOwnerWriteFields, timesheetOwnerEntriesError, timesheetSignOffWriteFields,
timesheetEntryReviewWriteFields, timesheetExportWriteFields, timesheetExportStoragePath, timesheetInvoiceRows,
payrollLineReview*, weeklyReportPayRows, weeklyReportLeaveRows, weeklyReportPayeOvertime, weeklyReportTimesheetFeed,
weeklyReportPricedPeople. Build on these.

9. P232 — a timesheet's labour lines and its signed snapshot.
   Today: iOS Core/TimesheetPayrollCollector.swift collect (~L95) and Core/TimesheetWeeklyReportOverrideBuilder.swift
   (make ~L219, applyIfFullyApproved ~L46, reapplyReviews, signedMoneyRows); web lib/timesheets/
   timesheetPayrollCollector.ts collectTimesheetPayroll (app code).
   Ask (a): timesheetPayrollLines({ person, personIds, bookings, managerSiteBookings, operatives, roster, jobs,
   payProfile, payRateHistory, policyState, scheduleOptions, period: { startDayKey, endDayKey }, timeZone, leave })
   -> { lines: [the fields iOS TimesheetPayrollLineItem and web's TimesheetPayrollLineItem carry: id, bookingId,
   bookingCollection, dayKey, jobNumber, projectName, details, paidHours, payrollBasis, dayRate, hourlyRate, amount,
   isPayeDay, isOvertimeLine, isOverlapping, otMultiplier, ...], shiftCount, totalHours, overtimeHours, baseAmount,
   overtimeAmount, calculationFailed }.
   (b): signedTimesheetChangeForPeriod({ sheet, ...the inputs of (a), liveLoaded, payLoaded }) -> the folded change
   (the three existing exports folded as both apps fold them) or null; TIMESHEET_CHANGE_SCAN_RUNS (6).
   (c): timesheetSignedSnapshot({ sheet, lines, reviews, approver: { userId, name }, approvedAtMs, selfSigned,
   policy, timeZone }) -> { override (the stored weeklyReportOverride map), timestampFields } or null when not fully
   approved.
   Unblocks Android: "Sign off & finalise" and labour lines on Review Timesheet; Payrun snapshot's "bookings changed"
   state; the weekly report feed.

10. P233 — a reviewer's edited amount.
    Today: web lib/timesheets/managerReviewSave.ts extraReviewAfterSave / amountsUnchanged (app code); iOS
    Views/InvoicingView.swift (applyExtraReviewSave), Views/TimesheetManagerReviewSupport.swift.
    Ask: timesheetEntryAmountEdit({ priorDecision, originalAmount, revisedAmount }) -> { managerDecision,
    managerRevisedAmount } (unchanged within a penny or prior declined -> approved; else edited, rounded to pennies).
    Unblocks Android: the ⚙ edit-amount button on Review Timesheet.

11. P234 — the person's own timesheet: sign and money entry.
    Today: iOS Views/InvoicingView.swift applySignOff (~L1211) and the save around ~L1500 (changed fields,
    operativeSignedBookings and operativeSignedBookingsAt as server time, the freeze after the line manager signs, the
    refusal "Couldn't save your timesheet: the timesheet rules did not load. Try again." in Swift).
    Ask: timesheetSavePlan({ stored, loaded, next, writerUserId, writerIsReviewer, subjectHasLineManager,
    organizationId, timeZone }) -> { update, deleteKeys, serverTimestampFields, timestampFields, refusal }, using
    P232 for the signed bookings rows. Say what is already covered by timesheetOwnerWriteFields / timesheetSignOffWriteFields.
    Unblocks Android: signing your own timesheet and adding money on it (My Timesheets).

12. P235 — timesheet export by email and the PDF.
    Today: iOS Views/InvoicingView.swift exportSignedTimesheets (~L5712) and its PDF; web lib/timesheets/
    exportDelivery.ts, exportEmailRecipients.ts, exportSkipReasons.ts, invoicePdf.ts (app code).
    Ask: timesheetExportStampDecision({ stored, nextVersionExists, weeklyReportOverride }) -> 'missing' |
    'already-exported' | 'superseded' | 'late-extras-waiting' | 'stamped'; timesheetExportRunGroups(sheets) -> groups
    in send order; timesheetExportEmailData({ runs, timeZone, files }) -> { weekTitle, paymentRunStamp,
    timesheetCount, downloadLinks } with the attachment-or-link limits; and the PDF as a layout (rows and words), so
    each app only draws it. Reuse exportSkipReasons / TIMESHEET_* constants that exist.
    Unblocks Android: User timesheets "Export" and the timesheet PDF.

13. P236 — weekly report "Generate Report" (after P232).
    Today: iOS Views/WeeklyReportView.swift generateReports (~L882) and its Excel / PDF exporters; web reportGuard.ts
    and its section builders (app code).
    Ask: weeklyReportSections(input) -> [{ key, title, columns, rows, totalRows, empty }] in order, from the existing
    weeklyReport* exports and P232's lines; weeklyReportFileName({ periodStartDayKey, extension });
    weeklyReportPeriodText({ startDayKey, endDayKey, timeZone }); weeklyReportGeneratedLabel({ atMs, timeZone });
    the generate checks in order with their messages.
    Unblocks Android: Weekly report "Generate Report" (Excel + PDF).

==================== THEN: screens that work on Android but miss a piece ====================

14. P20 — Annual leave display rules.
    Today: iOS Views/HolidayView.swift: "Upcoming leave" and "Your requests" filters (~L1422, ~L1454), each row's date
    span and title, the team hero's "N soon" (14-day window, ~L1236), "Also off: …" clashes (~L834), the team calendar
    colours, team search / sort / trade filter. All Swift.
    Ask: leaveRowsForPerson({ records, todayDayKey, timeZone }) -> { upcoming: [...], requests: [...] } with each
    row's { title, spanText, statusText }; teamLeaveSoon({ records, people, todayDayKey }) (14 days);
    leaveAlsoOff({ record, teamRecords }) -> names; the calendar colour key per record. Reuse ANNUAL_LEAVE_* labels,
    leaveYearBounds, leaveDaysInRange.
    Unblocks Android: My leave and Team leave pages (plainer than the iPhone today).

15. P32 — a job's Active users.
    Today: iOS Views/ProjectActiveOperativesView.swift and ProjectDetailView.swift (Swift: people booked on the job,
    grouped by person, days, hours by each day's policy, date range, day-by-day rows; shown to an admin or a manager
    assigned to the job).
    Ask: jobActiveUsers({ job, bookings, managerSiteBookings, roster, policyState, timeZone }) -> [{ personId, name,
    days, hours, firstDayKey, lastDayKey, dayRows: [{ dayKey, hours, timeText }] }] and canViewJobActiveUsers(viewer, job).
    Unblocks Android: the job page's Active users tile and page (missing).

16. P74 — Edit booking's slot chips.
    Today: iOS BookingHoursEditSheet / OperativeCustomHoursSheet: slotOffered (allowedTimeSlotsOnDay plus the stored
    slot; no chips for a stored Evening / Overtime / unknown slot), validateAndSave (a newly picked AM / PM writes
    isBreakRemoved = false, Full day keeps it), openedTimesForChiplessSlot.
    Ask: editSlotChoices({ storedTimeSlot, dayKey, timeZone, policyState }) -> { chips, selected, openedTimes } and
    editSlotSave({ chip, times, stored }) -> { timeSlot, startTime, endTime, isBreakRemoved }.
    Unblocks Android: AM / PM chips in Edit booking (today a stored AM / PM opens as Custom).

17. P75 + P218 — a sub-contractor booking's people.
    Today: iOS SubcontractorBookingEditSheet + SubcontractorStore.saveBooking -> bookedOperativeNames(subcontractor:)
    (ids matched exactly; firm not loaded -> keep stored names). subcontractorBookingWriteFields writes both only from
    what it is given.
    Ask: subcontractorBookingPeopleWriteFields(contactIds, subcontractor | null) -> { bookedContactIds,
    bookedOperativeNames }, used by create and edit; export resolveSubcontractorBookingPeople for display.
    Unblocks Android: "Operatives on site" in sub-contractor booking create / edit (Android never names people today).

18. P214 / P215 / P216 — Book labour.
    Today: iOS Views/BookLabourFlowView.swift and WarningsComputation.unbookedLabourRowsOnDay (with
    labourPersonFromUser / labourRosterOperative, Swift); the rulebook gives Android only dailyOverviewDay.unbookedNames.
    Ask: P214 dailyOverviewDay (or a packed bookLabourCandidates(input)) returns each unbooked person's row with userId /
    personKey / operativeId and the half-day row's line ("{leave} annual leave · book the {half} hh:mm–hh:mm"), plus
    warningScopeListsUnbookedLabour(scope); P215 bookLabourOperativeDraft (the one-person clock page: quick slots,
    "Existing booked / New booking / Total booked", default draft from existing intervals); P216 personRoleChips(user).
    Unblocks Android: Book labour (only half-day-unbooked people can be booked today).

19. P72 — the overtime reopen notice.
    Today: iOS NotificationService.notifyOvertimeLineReopened decides in Swift the type per recipient, deep link,
    actor, related id, and that it is sent only for a PAYE person.
    Ask: overtimeReopenedNotifications({ before, after, organization, timeZone, roster, operatives, users, actorUserId,
    organizationId, jobNumber, personName, reviews, requests }) -> notificationCreateFields inputs per recipient.
    Unblocks Android: the notice after a booking edit / delete reopens a PAYE overtime line (not sent today).

20. P132 (a)(b)(e) + P133 + P247 + P248 — variations: save, status, renumber.
    Today: iOS Models/VariationModels.swift VariationCodec.firestoreMap, Core/FirebaseBackend+Variations.swift
    saveVariation / changeVariationNumber / applyVariationOrder, NotificationService.notifyVariationAdded /
    notifyVariationRenumbered (~L812–851); web lib/variations/variationCodec.ts, variationStorage.ts,
    variationNumbering.ts newVariationNumberChoice (app code).
    Ask: variationFields, variationStatusChangeFields (status, statusHistory entry, voNumberLocked, submittedAt /
    closedAt), newVariationNumberChoice moved into lib/canonical with VARIATION_NUMBER_REQUIRED_MESSAGE, the renumber
    copy writes (settings/variationItem_{id} and settings/variations_{parentId}), and variationRenumberedNotices /
    variationAddedNotices ("Variation numbers updated on {job} by {name}"; recipients via receivesJobNotification,
    not the actor). Evidence folder is an owner question (recommend organizations/{org}/variations/{id}/).
    Unblocks Android: Variations create / edit / reorder / Change number (read only today).

21. P303 — Edit user: changing a person's trade.
    Ask: a `trade` section in editUserAccess (shown / editable; iOS EditUserView canEditPermissionsMatrix &&
    dayRateEligible), the refusal "Please choose a trade type. If you select Other, enter the trade name." as a constant
    beside INVITE_TRADE_REQUIRED_MESSAGE, and confirm the save is userProfileWriteFields with tradeTypePreset /
    tradeTypeCustom plus the roster copy (linkedRosterRowFor + linkedRosterRowProfileFields), as iOS
    UserStore.updateUserStaffTrade / syncStaffTradeFromUserToRoster.
    Unblocks Android: the trade picker on Edit user.

22. P116 — payment-run mode change.
    Ask: pack paymentRunModeChange(settings, nextRunMode) -> the whole next settings (paired pay-date mode, two
    ranges, rebuilt timesheetSubmission rows), as iOS OrganisationInvoicingSettingsView does in Swift. Do not read
    production to count unpaired pairs; give the owner the steps.
    Unblocks Android: changing payment-run modes in Organisation settings (admins).

==================== LOWER PRIORITY (only after everything above) ====================
23. P79 (a)(c) — material email / WhatsApp input: personSignatureName(user) (first + surname, else email: the sender's
    name, iOS MaterialsSendListSheet proceedSend builds senderSignature in Swift) and the quantity's lengthDisplay
    shaping (iOS / web sendListLogic). Today Android signs with displayName and sends the raw quantity.
24. P402 — materialOneOffRecipient(name, email) -> { name, email } | null (iOS pendingOneOff, web
    parseOneOffRecipient: name required, email must contain "@", trimmed).
25. P403 — an email key for screens (iOS hides a typed one-off row already added, case-insensitive).
26. P404 — materialSendStatusWriteFields / materialSendRecordCreateFields also return lastSentAt and name their
    instant keys (sentAt, materialsDate, deliveryRequiredAt) as timestampFields (iOS FirebaseBackend
    updateMaterialWorkflowStatuses / materialSendRecordPayload add them in Swift).
27. P405 — the send retry policy as data (iOS Core/MaterialOfflineService.swift MaterialRequestSendRetry:
    maxQuickRetries 2, maxTimeoutRetries 1, delays 0.5 s / 1.5 s, transient vs refusal) and the words
    (sendFailureMessage's permission sentence, MaterialSendUnconfirmedError.message).
28. P150 — offline retry timings: OFFLINE_RETRY_DELAYS_SECONDS (iOS waits 1, 2, 5, then every 10 minutes).
29. P165 — accountTypeSyncState also looks members up under the person's sameEmailUserIds, and say what a missing
    members map means (web lists nothing; iOS and Android compare with an empty map).
30. P282 — editUserAccess answers targetIsSuperAdmin (isSuperAdminAccount(target) or target is creatorUserId).
31. P285 — inviteNeedsTrade(level) -> boolean, used by inviteDetailsError. P283 — decide whether "Other" trade
    suggestions are a shared rule (STAFF_TRADE_SUGGESTIONS, staffTradeSuggestions(query, extra)); if not, say so.

REPORT BACK (per release)
- PR link and rulebook version; each export's name and input -> output; anything reused instead of added.
- Every owner question asked and his answer.
- Items left over, with the reason.
- The iOS hand-off file name.
```
