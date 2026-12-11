# Wave 5 — pay: plan (for the owner's go-ahead)

**Written:** 11 Dec 2026. **Rulebook:** 1.122.2 (the mirror on Android `main`).
**Read for this plan:** iOS `project-planner-ios` main e08f711 and web `project-planner-web` main d0cb6ea, including web's `firestore.rules`, `storage.rules`, `functions/` and `docs/EMAIL_FUNCTION.md` (read only; nothing written there). Every rulebook export named below was checked against `canonical-manifest.json` on Android `main`; "✅" means a Kotlin wrapper already calls it on `main`.
**Status:** plan only. No code is in this PR. Nothing below is built until the owner says yes (questions at the end).
**Numbering:** this plan's proposals are **P84–P94** (P95–P99 are kept free) and its owner questions **Q28–Q39**. A wave 6 plan is being written at the same time with its own ranges. Known issues are named by their existing numbers only; this plan adds none (the next free one is #70). Where a slice will need a new known issue, it is written below as "known issue to add when the slice is built", and it gets its number then.

## In plain English (for the owner)

Wave 5 is pay: the weekly report's Excel and PDF, the Payrun snapshot, timesheets (filling in, signing, line manager sign-off, revisions, exporting by email), overtime (sending for approval, approving or declining, changing hours, the overtime report) and PAYE price work and expenses (adding them with receipts, approving them, the claim report).

- **What can start without web** [Certain]:
  1. **Payrun snapshot** (who is where with their timesheet, overtime, expenses and price work). It only reads, and the rulebook already works out every cell.
  2. **PAYE price work and expenses**: add, edit, delete, receipts and photos, approve or decline, and the report PDF. The rulebook already builds every record, and none of these tells anyone (the iPhone sends no notice).
  3. **Overtime**: send for approval, withdraw, a line manager approving or declining and returning it, the "change hours or rate" sheet's preview, and the overtime report PDF. The rulebook already has every rule and the words of the two notices. One part waits: a PAYE admin or manager ticking, crossing or changing **their own** overtime directly, because the iPhone tells the job's managers in its own words ("Hours changed", Q38).
- **Timesheets wait on web** [Certain]. The heart of a timesheet is its lines: each booking turned into hours, rate and money, split into standard and overtime. Both the iPhone (`TimesheetPayrollCollector.swift`) and web (`lib/timesheets/timesheetPayrollCollector.ts`) work these out in their own code, not in the rulebook. If Android did the same in Kotlin it would be a third pay calculator, and a person could sign a different total on Android than on the iPhone (P84). The same is true of how a signed timesheet is written to the database (P85) and of the signed copy that payroll uses (P86). So signing, filling in, line manager review, revisions and exporting stay read only until web moves those three into the rulebook (Q39).
- **The weekly report waits on web** [Certain]. The Pay Summary, Annual Leave and PAYE overtime parts are rulebook answers already, but the Project Breakdown, Sub Contractors, Manager / Admin schedule, Price Work and Expenses tables are built in the iPhone's own code (and in web's app code). A report with some tables missing could mislead payroll, so the whole file waits for P89 (Q31).
- **Emails.** Exporting signed timesheets emails the PDFs to **the person exporting, only** (the email service refuses any other address). Android calls the same service the iPhone calls. Nothing is deployed. [Certain]
- **Everything in wave 5 is online only**, as on the iPhone. With no connection the buttons are greyed and say "Connect to the internet to change this". [Certain]
- **Biggest risks:** money. A wrong total, a missing line or a wrongly signed timesheet goes to payroll. That is why every figure comes from the rulebook and nothing is guessed. Second: receipts and photos are uploaded for the first time from Android (new code: uploads). Third: the export emails real PDFs with pay on them (only to yourself, but still pay data).

## Scope

From the parity checklist, Part B "Wave 5": weekly report **A35**, payrun snapshot **A36**, timesheets **A65–A67**, overtime **A68**, PAYE claims **A69**. Part D sections: D2 "Weekly report launch" and "Weekly report"; D6 "Timesheets landing" to "Signed timesheet change views" (the writes), "Overtime hub" to "ClaimEvidenceEditor", "Payrun snapshot"; D7 §3 Writes, §5 Notifications, §6 Integrations as far as pay goes.

Not in this plan: organisation pay settings (Working hours & overtime, Payment runs & timesheets, PAYE payday: wave 6); a person's pay rate and employment type (Edit User, wave 6); creating a personal site audit (wave 7; here a claim can only attach one that already exists, Q36); the Swift-only parts already proposed in **P22** (Timesheets landing admin check, job-number suggestions, the 24-period look-back, the timesheet PDF's rate-change notes and contents, the export email limits and retry), **P72** (overtime reopen notice), **P55** (notice row ids) and **P41** (push tokens).

## What exists today

- [Certain] Read-only pay pages are on `main` (PR #31; known issue #38): Timesheets landing, My Timesheets, User / Operative Timesheets, one timesheet (status, signatures, price work and expense entries, totals from `timesheetTotals` with the sheet's own figures), Overtime hub, users, a person's PAYE payruns and overtime lines, PAYE price work and expenses lists. Wrappers in `core/rulebook/.../PayRules.kt`; data in `core/data/.../PayData.kt`.
- [Certain] A timesheet that is not yet signed shows **no labour lines** on Android today: the live lines are built in Swift on iOS (`PayData.kt` header comment, "live labour lines of an unsigned sheet"). This is the gap P84 closes.
- [Certain] The Weekly report page is read only: This Week, Last Week, the invoicing period and a custom range (`invoicingPeriod`, `weeklyReportDatesText`); "Generate Report" says it comes later. There is no Payrun card yet.
- [Certain] `FirestoreWriter` (`core/data/.../write/FirestoreWriter.kt`) has `update`, `setMerge`, `setDocument`, `create`, `transaction`, `batch` and `batchInChunks`, with `writeMetadataFields(uid, 'android')` added where metadata is allowed. The create guard (`CreateGuard.UntilP51`) only holds back bookings and leave requests; no pay collection is guarded.
- [Certain] Android has **no Firebase Storage upload** yet (it only downloads, `StoredFileFetcher`). Receipts and photos for claims need a new upload helper (slice 2).
- [Certain] Android has **no client for web's `sendEmail` function** yet (the materials email is wave 4 slice 7, waiting on P69). The timesheet export needs one (slice 7).
- [Certain] `notificationCreateFields` is wrapped (wave 3) for inbox rows.

## Firebase rules that decide whether an Android write is accepted (web `firestore.rules`, read only)

- [Certain] `overtimeRequests` (line 1450): create only by the person themself (`userId` = you), `status == 'pending'`, at least one line, `rangeStart` / `rangeEnd` as text; keys limited to `userId, rangeStart, rangeEnd, status, lines, createdAt` plus metadata. Update: the person may only withdraw (`status, withdrawnAt` + metadata); a decider (admin, or the person's line manager, never yourself) may only set `status, decisions, decidedBy, decidedAt, appliedBookingIds, droppedBookingIds, staleBookingIds, deletedBookingIds` with `decidedBy` = you.
- [Certain] `overtimeReviews` (1476): the id must be `{userId}_{bookingId}`, `reviewedBy` = you, `collection` in `bookings` / `managerSiteBookings`, a decision from a fixed list. Your own review only if you may edit that booking (admin, or a manager allowed to write it, `overtimeOwnBookingEditable` 1444); someone else's only as their line manager or an admin.
- [Certain] `overtimeReports` (1494): create only, by the person themself, `kind == 'overtime'`, fixed keys; no update or delete. A server function checks each new report against its records and stores the result for admins in `reportChecks` (`functions/index.js` 518, rules 2467). It never blocks the report.
- [Certain] A line manager's booking change from Return overtime (1385 `overtimeLineManagerBookingUpdate`, 1427 `overtimeReturnFor`): only the time and overtime keys, and only when the approved request names the booking. A booking deleted by a returned red cross needs its tombstone in the same write (1437).
- [Certain] `priceWorkItems` (1573, checked by 1527) and `expenseItems` (1586, checked by 1552): only the person themself (`payeClaimOwnerWriter` 1569: you, with the organisation's claim flag and billing open). Dates are `YYYY-MM-DD` text; amount above 0 and at most 1,000,000; title 1–200 characters. Price work needs a job number (1–60) and an approver who is an active manager or admin of this organisation and not you. An expense needs at least one piece of evidence. Evidence paths must be in `organizations/{orgId}/payeClaims/{your uid}/` (1514; the rule looks at the first five items, the rulebook checks all 20).
- [Certain] `payeClaimReviews` (1624, checked by 1604): id `{kind}_{itemId}`, decision `approved` / `rejected`, `reviewedBy` = you, never your own items; admins, or the person's line manager.
- [Certain] `payeClaimReports` (1632): create only, by the person themself, kind `priceWork` / `expense`, at most 500 items.
- [Certain] `personalSiteAudits` (1643): the owner's own only (read here only, for claim evidence).
- [Certain] Timesheets are `settings/timesheet_{userId}_{…}` (1685–1795). The person may write their own sheet but never the manager's fields (signature, `approvedAt`, `exportedAt`) nor the review fields (`payrollLineReviews`, `extraEntryReviews`, `weeklyReportOverride`, `reviewerBookingEdits`) (1744); once the line manager has signed, entries are frozen and only late extras may be added until export (1744–1756). A reviewer (admin, or the person's line manager, `tsReviewer` 1726) writes the rest. An exported sheet takes only `exportedAt` unchanged plus metadata (1792). A revision (`…_rev{N}`) is created only through `tsRevCreate` (1766): copied fields unchanged, `revisionCreatedBy` = you and **`revisionCreatedAt == request.time`** (server time).
- [Certain] `storage.rules` 218: timesheet export PDFs at `organizations/{orgId}/timesheetExports/{uid}_{seconds}_{file}`, staff create, PDF only, 10 MB. Line 341: claim evidence at `organizations/{orgId}/payeClaims/{userId}/{file}`, only the person uploads, images or PDF, 10 MB. Deleting a stored file is allowed only to the uploader within the 15-minute undo window, or to an admin of the organisation (`canDeleteStoredFile`, 174–176; used at 345).
- [Certain] `notifications` create (1863): no metadata; `actorUserId` must be you.
- [Certain] `updatedFrom: 'android'` is accepted everywhere metadata is allowed (wave 3 plan).

## Server-side services (Android deploys nothing)

- [Certain] **`sendEmail`** Cloud Function (`functions/index.js` 290; `docs/EMAIL_FUNCTION.md`): template `timesheet_export`, admins and managers, sent **only to the caller's own sign-in email** (line 30), PDFs as attachments (at most 80 files and 10 MB, line 19), optional `requestId` so a retry never sends twice (line 22). iOS calls `https://us-central1-{projectId}.cloudfunctions.net/sendEmail` (`MaterialRequestEmailClient.swift:206`, `AppEmailClient.swift`). Android calls the same URL with the person's ID token and App Check, as iOS. Web uses its own route `/api/timesheets/export-email` (server code); Android does not.
- [Certain] Timesheet notices sent by the server, not by any app: `timesheetBookingsChangedNotice` (a booking changed on a signed sheet), `timesheetPayRateChangedNotice`, `timesheetWorkingHoursChangedNotice`, `timesheetSignOffReminders` (`functions/index.js` 397–560). Android writes the same bookings and sheets, so these keep working with no Android code. [Certain]
- [Certain] `reportIntegrity` checks every new overtime and claim report (above).
- [Certain] The push that follows an inbox row reaches Android phones only after P41 (push tokens).

---

## Area by area

Legend: ✅ Kotlin wrapper on `main` · ➕ to add (iOS twin named) · ❌ no rulebook export (becomes a proposal).

### A36 — Payrun snapshot

**iPhone** (`Views/PayrunSnapshotView.swift`, `Core/Rulebook+PayrunSnapshot.swift`): opened from the Weekly report's PAYRUN card (admins, `canOpenWeeklyReport`). Period rows Current PAYE period / Current payment run period / Custom range; one row per person with a 2×2 grid (Timesheet / Overtime / Expenses / Price work), each cell toned and, where allowed, opening the person's page. Load `PayrunSnapshotView.load` (:220): every overtime request, review and report (`loadAllOvertimeRecords`, `FirebaseBackend+Overtime.swift:489`), every claim and claim report (`loadPayrunSnapshotClaims`, `FirebaseBackend+PayeClaims.swift:480`), every person's sheets (`loadPayrunSnapshotSheetsWithDrafts` :507). Rows `recompute` (:257).
**Offline:** read only (`view.weekly_report` is `readOnlyOffline`).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Gate | `canOpenWeeklyReport` | ✅ | `UserStore.canOpenWeeklyReport` |
| Periods | `payrunSnapshotPeriods`, `payrunSnapshotCustomPeriod`, `PAYRUN_SNAPSHOT_PERIOD_LABELS` | ➕ | same names in `Rulebook+PayrunSnapshot.swift` :109, :115 |
| Sheets | `parsePayrunSnapshotSheet` | ✅ | :121 |
| Rows and cells | `payrunSnapshotRows`, `PAYRUN_SNAPSHOT_COLUMNS`, `PAYRUN_SNAPSHOT_*` words. Inputs as iOS passes them: `bookings` (labour and manager-site bookings, with their jobs), `operatives`, `viewer` and `timesheetSubjectIds`, besides the sheets, overtime and claims. Without `bookings` the rulebook answers "not out of date" for every report (`canonical-business.js` :31218), so Android loads and passes them | ➕ | :130–155; `PayrunSnapshotView.swift` :264–310 |
| Overtime and claims inputs | `parseOvertimeRequestDocument`, `parseOvertimeReviewDocument`, `parseOvertimeReportDocument`, `parsePriceWorkDocument`, `parseExpenseDocument`, `parsePayeClaimReportDocument` | ✅ ✅ ➕ ✅ ✅ ➕ | same |
| Which cells link | `userTimesheetSubjects` (passed in), `overtimeUserSubjects` (inside the script) | ✅ | `UserTimesheetAccessRulebook.subjectUserIds` |
| A sheet's "changed since signed" | `signedTimesheetBookingChanges` (:17942) exists and makes the comparison; what is missing is its `liveLines` input (the live lines, built in Swift) and the one-step answer around it (`SignedTimesheetChangeContext.change`) | ➕ after P84 | `Rulebook+SignedTimesheetChanges.swift:794` → **P84** supplies the lines |
| Pay details not loaded | ❌ words and gate (`PrivatePayOverlayReadiness.reportGate`) | — | `Core/OwnPayOverlay.swift:169` → **P93** |

**Writes:** none.
**Gaps:** until P84, a sheet's `bookingsChange` is not passed, so a signed sheet whose bookings changed shows its signed state, not "Changed" / "Revision due" [Certain: that input is optional in `payrunSnapshotRows`]. Until P93, a missing pay record shows Android's existing "pay details unavailable" notice (#30), worded differently from iOS.

### A69 — PAYE claims: price work, expenses, evidence, claim form, review, report PDF

**iPhone** (`Views/Overtime/PayeClaimsViews.swift`, `ClaimEvidenceEditor.swift`, `PayeClaimReportPDF.swift`, `Core/FirebaseBackend+PayeClaims.swift`):
- **Add / edit** (`AddPayeClaimSheet` :867, `submit` :1126): Details, Dates, Approved by (price work: `priceWorkApproverCandidates`, "They are not notified…"), Amount, Evidence. Uploads first (`ClaimEvidenceUpload`), then `addPriceWork` (:293), `addExpense` (:314) or `updatePayeClaim` (:361); a refused save deletes the files it just uploaded (`discardPayeClaimEvidence` :334).
- **Delete** (`PayeClaimDetailSheet` :707): `payeClaimDeleteConfirmMessage`, "Keep it"; `removePayeClaim` (:347) and the evidence it leaves (`payeClaimEvidenceToDelete`).
- **Evidence** (`ClaimEvidenceEditor` :19): Take photo / Choose photo / Add site audit / Add file, at most 20; each pick checked with `uploadAllowed`; photos made JPEG to fit the limit (`StorageUploadPolicy.jpegDataFittingUploadLimit`, :148). Path `payeClaimEvidencePath` (`FirebaseBackend+PayeClaims.swift:216`).
- **Review** (`PayeClaimsRangeView` :293): ✕ / ✓ per row, "Ticked (not saved)", Approve → `payeClaimReviewWrites` (:634) → `savePayeClaimReviews` (:178, adds `reviewedAt` server time). No notice.
- **Report** (`generate` :671): `payeClaimReportSnapshot` saved once (`savePayeClaimReport` :414, adds `generatedAt` server time), then the PDF from `payeClaimReportRows` and evidence pages (`payeClaimEvidencePages`, `payeClaimEvidenceDrawAs`), shared.
**Offline:** online only. iOS greys the buttons with `isOnline` in Swift, no action id (P91). Android gates with `offlineAvailability("paye_claims.save")` (and the other P91 ids): the rulebook already answers `onlineOnly` for an id it does not list (`canonical-business.js` :20375–20378), so the buttons are greyed with `OFFLINE_ONLINE_ONLY_MESSAGE` (✅) today and nothing changes when P91 lists them. Same pattern as `files.report` (`FileReporter.kt` :188–191, P71).
**Names:** the claim report's `userName` (`payeClaimReportSnapshot`; iOS "first surname, else email", `FirebaseBackend+PayeClaims.swift` ~:424) comes from the wrapped `rosterPersonName` (✅, `HomeOverviewRules.kt:107`), else the email, as `MaterialCatalogueEditor.kt` :267–274 does for `creatorName`, until P79 (a) ships one rulebook name (`personSignatureName`). Known issue to add when the slice is built: a person with no first name or surname is named by `rosterPersonName`'s answer rather than iOS's email in that gap, if the two differ; closed by P79 (a).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Who may see, add, edit, review | `canViewPayeClaims`, `canWritePayeClaim`, `canEditPayeClaim`, `canReviewPayeClaims` | ✅ ➕ ➕ ➕ | `Rulebook+PayeClaims.swift` |
| Lists | `payeClaimsInRange`, `payeClaimListRow`, `payeClaimReviewState`, `payeClaimsTotal`, `payeClaimReviewOutcomeLabel`, `timesheetClaimRows` (self-employed, read only) | ✅ ✅ ✅ ✅ ➕ ➕ | same |
| Form | `priceWorkValidationError`, `expenseValidationError`, `priceWorkApproverCandidates`, `payeClaimEditDraft`, `priceWorkJobNumberText`, `PAYE_CLAIM_*`, `PRICE_WORK_*`, `EXPENSE_*` words | ➕ | `AddPayeClaimSheet` |
| The document | `priceWorkWriteFields`, `expenseWriteFields`, `priceWorkUpdateWriteFields`, `expenseUpdateWriteFields` (dates already `YYYY-MM-DD` text) | ➕ | `addPriceWork`, `addExpense`, `updatePayeClaim` |
| `createdAt` | ❌ (iOS adds server time) | — | → **P90** (server time meanwhile, Q28) |
| Evidence | `uploadAllowed`, `payeClaimEvidencePath`, `payeClaimEvidenceWriteFields`, `claimEvidenceRemoved`, `payeClaimEvidenceToDelete`, `PAYE_CLAIM_EVIDENCE_MAX`, `CLAIM_EVIDENCE_*` words, `claimEvidenceCountText` | ➕ | `ClaimEvidenceEditor`, `uploadPayeClaimEvidence` (:204) |
| Evidence: site audit | `personalSiteAuditsFor`, `personalSiteAuditTitle`, `personalSiteAuditEvidence` | ✅ ✅ ➕ | `PersonalSiteAuditPickerSheet` |
| Evidence: "(at least one)" / "(optional)", the JPEG fitting rule | ❌ | — | `ClaimEvidenceEditor.swift:40`, `:148` → **P92**. Meanwhile (interim, see slice 2): photos are taken at most `UPLOAD_PHOTO_MAX_PIXELS` and picked at most `UPLOAD_PHOTO_PICK_MAX_BYTES` (the rulebook's limits for a photo before shrinking), and since Android does not re-encode, the limit that decides is `uploadAllowed`'s for kind `paye_claim_evidence` (10 MB), refused with `uploadRefusalMessage`; the heading is `CLAIM_EVIDENCE_HEADING` alone |
| Report PDF words ("The report was saved but the PDF could not be made.", "Report ready. Send it to payroll yourself.", the evidence-not-shown message, "The file's page(s) follow.") | ❌ | — | `PayeClaimReportPDF.swift` :339–342, :645 → **P94** |
| Review | `payeClaimReviewWrites` (`reviewedAt` ❌) | ➕ | `savePayeClaimReviews` → **P90** |
| Report | `payeClaimReportReady`, `payeClaimReportSnapshot` (`generatedAt` ❌), `payeClaimReportsOfKind`, `payeClaimReportRows`, `payeClaimEvidencePages`, `payeClaimEvidenceDrawAs`, `reportGeneratedText` | ➕ | `savePayeClaimReport`, `PayeClaimReportPDF` |

**Writes:** `priceWorkItems/{newId}` and `expenseItems/{newId}` create (+ `createdAt` server time) or partial update, with metadata; delete. `payeClaimReviews/{kind}_{itemId}` set (+ `reviewedAt`). `payeClaimReports/{newId}` create (+ `generatedAt`). Storage: `organizations/{orgId}/payeClaims/{uid}/{uid}_{ms}.{ext}` uploads and deletes.
**Gaps:** P90 (server time listed by the rulebook), P91 (offline id), P92 (two evidence bits), P94 (report PDF words), P79 (a) (the person's name). Creating a personal site audit is wave 7 (Q36).
**Risks:** a save that fails after the upload must delete the uploaded files, as iOS does [Certain]. These deletes are **best effort**, as on iOS: Storage allows them only to the uploader within the undo window, or to an admin (`storage.rules` 174–176, 345), so a file left behind after a slow failure stays until an admin removes it [Certain]. The PDF is drawn by Android (Q33).

### A68 — Overtime: send, withdraw, approve / decline and return, direct changes, cog sheet, report PDF

**iPhone** (`Views/Overtime/OvertimeViews.swift` `OvertimeLinesView` :609, `Core/FirebaseBackend+Overtime.swift`):
- **The PAYE person:** ✓ / ✕ / cog per line (choices kept on the phone until sent, `overtimeChoiceAfter`), **Send for approval** (`sendForApproval` :1266 → `sendOvertimeRequest` :192: withdraws superseded requests and creates the new one in one batch, `createdAt` server time) and its notice (`notifyOvertimeRequestSubmitted`, `NotificationService.swift:1627`); **Withdraw** (:228, `withdrawnAt` server time).
- **A decider** (line manager or admin, `canDecideOvertimeRequest`): ✓ / ✕ / cog per line, **Return overtime** (`returnRequest` :1309 → `returnOvertimeRequest` :242: one transaction writes the booking changes, deletes of all-overtime bookings with tombstones, one review per line and the request; `reviewedAt`, `decidedAt`, `deletedAt` server time) and its notice (`notifyOvertimeReturned` :1656).
- **Direct changes** (a PAYE admin, or a PAYE manager who may edit the booking, `canEditOwnBookingOvertime`, until `overtimeEditableUntil`): `applyDirectOvertime` (:394, one batch: booking change or delete with tombstone, and the review), then "Hours changed" to the job's managers and the person's line managers (`notifyBookingHoursChangedByOwner`, `NotificationService.swift:1760`, **words in Swift**: "{name} changed the hours of their booking on {day} ({job}).").
- **Cog sheet** (`OvertimeCogSheet` :1394): start / finish in quarter hours, rate steps `OVERTIME_MULTIPLIER_STEPS`, before / after from `overtimeCogPreview`.
- **Report** (`generateReport` :1339 → `saveOvertimeReport` :431: `overtimeReportSnapshot`, `generatedAt` server time; `userName` is "first surname, else email" in Swift), PDF from `overtimeReportRows` (`OvertimeReportPDFLayout.swift`), "SAVED REPORTS" with "Out of date" (`overtimeReportOutOfDate`).
**Offline:** online only (`isOnline` in Swift, :711, no action id; P91). Android gates with `offlineAvailability("overtime.send")` and the other P91 ids plus `OFFLINE_ONLINE_ONLY_MESSAGE` (✅), as in A69: unknown ids already answer `onlineOnly` (`canonical-business.js` :20375–20378).
**Names:** `overtimeReportSnapshot`'s `userName` and `deciderName` (`canonical-business.js` :16610–16636), `overtimeRequestSubmittedMessage`'s `requesterName` (:16548) and `overtimeReturnedMessage`'s `deciderName` (:16533) are passed from the wrapped `rosterPersonName` (✅, `HomeOverviewRules.kt:107`), else the email (precedent `MaterialCatalogueEditor.kt` :267–274), or `displayNameInOrganization` (➕) where the person is a member row, until P79 (a) (`personSignatureName`) is synced. iOS uses "first surname, else email" in Swift (`FirebaseBackend+Overtime.swift` :439). Known issue to add when the slice is built: a person with an empty name may be named differently from iOS until P79 (a).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Who | `overtimeHubAccess`, `overtimeUserSubjects`, `overtimePersonIds`, `canEditOwnBookingOvertime`, `canDecideOvertimeRequest`, `overtimeEditableUntil`, `hasActiveLineManager`, `isAdminOutsideOperativeMode` | ✅ ✅ ✅ ➕ ➕ ➕ ➕ ✅ | `overtimeHasActiveLineManager`, `overtimeDeciderIsAdmin` (`Rulebook+PayeOvertime.swift` :894, :1032) |
| Lines and choices | `payeOvertimeLines`, `overtimeLinesTotal`, `overtimeLineChoice`, `overtimeChoiceAfter`, `overtimeChoiceView`, `overtimeChoiceDecision`, `overtimeLineIsStale`, `overtimeBookingIsTheirs`, `overtimeLineOutcomeLabel` | ✅ ✅ ➕ | same |
| Send | `overtimeSubmitReady`, `overtimeSubmitLines`, `overtimeRequestWriteFields`, `overtimeRequestsSuperseded` | ➕ | `sendOvertimeRequest` |
| Withdraw | `overtimeRequestWithdrawWriteFields` | ➕ | `withdrawOvertimeRequest` |
| Return | `overtimeReturnReady`, `overtimeReturnWrites` | ➕ | `runOvertimeReturn` (:285) |
| Direct | `overtimeStrikeOutcome`, `OVERTIME_DELETE_WARNING`, `overtimeDirectWrites` | ➕ | `applyDirectOvertime` |
| Cog | `overtimeCogPreview`, `OVERTIME_MULTIPLIER_STEPS`, `overtimeEditValidationError` | ➕ | `OvertimeCogSheet` |
| Report | `overtimeGenerateReady`, `overtimeReportSnapshot`, `overtimeReportRows`, `overtimeReportOutOfDate`, `reportGeneratedText`, `OVERTIME_REPORT_*` | ➕ | `saveOvertimeReport`, `OvertimeReportPDF` |
| Server time (`createdAt`, `withdrawnAt`, `reviewedAt`, `decidedAt`, `generatedAt`, tombstone `deletedAt`) | ❌ | — | added in Swift → **P90** |
| Sent / returned notices | `overtimeRequestRecipients`, `overtimeRequestSubmittedMessage`, `overtimeReturnedRecipients`, `overtimeReturnedMessage`, `overtimeDeciderIsLineManager`, `overtimeNotificationRange`, `notificationCreateFields` (row id: a new random id, as iOS `AppNotification(id: UUID())`) | ➕ (create ✅) | `notifyOvertimeRequestSubmitted`, `notifyOvertimeReturned` |
| "Hours changed" words | ❌ (recipients `bookingHoursChangedRecipients` ✅) | — | `notifyBookingHoursChangedByOwner` → **P87** |
| Report and notice names (`userName`, `deciderName`, `requesterName`) | ❌ one rulebook name; `rosterPersonName` ✅ meanwhile (above) | ✅ | `FirebaseBackend+Overtime.swift:439` → **P79 (a)** (already proposed) |
| Reopen notice after a booking edit elsewhere | ❌ | — | already **P72** (#55) |

**Writes:** `overtimeRequests` create in a batch with superseded withdrawals, update (withdraw; decision); `overtimeReviews/{userId}_{bookingId}` set; bookings / `managerSiteBookings` partial updates, deletes with `deletedBookings` tombstones in the same transaction or batch; `overtimeReports` create; inbox rows. All with metadata except tombstones and inbox rows (as the rules require).
**Gaps:** P87 (direct changes wait for it, Q38), P90, P91, P79 (a) (names). Known issue #55 (2) is closed by P87.
**Risks:** Return is the riskiest overtime write: it changes or deletes other people's bookings. It runs in one transaction with the rulebook's plan, re-reading every booking inside it, exactly as iOS; a booking the decider cannot read is left out first (iOS :250–270). [Certain]

### A35 — Weekly report: generate Excel and PDF, share

**iPhone** (`Views/WeeklyReportView.swift`, `Core/WeeklyReportExportBuilder.swift`, `Core/WeeklyReportTimesheetFeed.swift`, `Core/WeeklyReportPayInputs.swift`): `generateReports` (:882): scan the period's warnings, load pay history, logo and former people, timesheets (`WeeklyReportTimesheetFeed`), pay check, then `buildExportSections` (:973) and `WeeklyReportExportBuilder.makeExports` (:42: `.xlsx` written by hand as XML parts, `writeXLSX` :59; PDF drawn with UIKit, `makePDF` :191); the success sheet shares both files.
**Offline:** read only (`view.weekly_report`).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Gate, range | `canOpenWeeklyReport`, `invoicingPeriod`, `weeklyReportDatesText` | ✅ | `WeeklyReportLaunch.swift` |
| Approved timesheets feed | `weeklyReportTimesheetFeed`, `mergeTimesheetFeedWeeks`, `timesheetFeedCovers`, `timesheetFeedLabourLines`, `timesheetFeedMoneyLines` | ➕ | `WeeklyReportTimesheetFeed` |
| Pay Summary | `weeklyReportPayRows`, `WEEKLY_REPORT_PAY_COLUMNS`, `weeklyReportPaySummaryNote`, `weeklyReportPricedPeople` | ➕ | `paySummarySection` (:1180) |
| Annual Leave, PAYE overtime | `weeklyReportLeaveRows`, `weeklyReportPayeOvertime` | ➕ | :1041, `payeOvertimeRows` (:1419) |
| Warnings rows | `WEEKLY_REPORT_WARNING_OPEN`, `weeklyReportClashDetail` | ➕ | :999 |
| Days text | `weeklyReportDaysText`, `WEEKLY_REPORT_DAYS_ROUNDED_NOTE` | ➕ | same |
| Project Breakdown, Sub Contractors, Manager / Admin schedule, Price Work, Expenses rows; section titles, columns and total rows; the file name; the order of the checks | ❌ | — | `projectBreakdownSection` (:1154), `workRows` (:1321), `subcontractorRows` (:1362), `timesheetMoneyRows` (:1473), :1088 → **P89** |
| "Pay details not loaded" gate | ❌ | — | `PrivatePayOverlayReadiness` → **P93** |
| Drawing the files | (layout, not a rule) | — | `WeeklyReportExportBuilder` (Q32, Q33) |

**Web:** the same sections are built in web app code, `lib/weekly-report/weeklyReportData.ts` (`buildWeeklyReportData` :245) and `weeklyReportSections.ts` (`weeklyReportSections` :66), not in `lib/canonical`. [Certain]
**Writes:** none (the files are made on the phone and shared).
**Gaps:** P89, P93. **The whole Generate waits for P89** (Q31).

### A65 — Own timesheet: lines, money entry, note, sign

**iPhone** (`Views/InvoicingView.swift` `MyTimesheetView` :2756, `TimesheetMoneyEntrySheet` :8878, `SignTimesheetView` :9293, `TimesheetSignaturePad` :10274):
- **Lines:** `TimesheetPayrollCollector.collect` (`Core/TimesheetPayrollCollector.swift` :95, :237): each booking priced in Swift (`payForHoursIfCalculated`, standard and overtime lines, labels, details, overlap flags, fingerprints), using rulebook pieces (`payrollHoursResult`, `payrollMultipliedHours`, `payrollLineClockRanges`, `timesheetLeaveLines`, `overlappingBookingIds`) but assembled in Swift.
- **Money entry:** Add / Edit / Delete price work and expenses **on the sheet** (stored inside the timesheet document), job number "(required)" for price work, "Manager who agreed this" (`agreedManagerSuggestions`), evidence (the same editor as A69).
- **Note to manager**, autosaved.
- **Sign** (`markTimesheetSigned` :4458): `applySignOff(role: "operative")` with the **phone's clock** (:4502), record what was signed (`SignedTimesheetChanges.stampSignedBookings`, `Rulebook+SignedTimesheetChanges.swift:661`), self-approve when there is no line manager (`applySelfApprovalIfNoLineManager` :911, which also builds the signed copy), save (`saveDraft` :4642 → `saveToCloud` :1323), then "Timesheet needs sign-off" to each line manager (`notifyTimesheetSubmitted`, `NotificationService.swift:1422`). The signature is a PNG as base64 text in the document (:4505, :10311).
- **Save** (`saveToCloud` :1323–1560): re-reads the stored sheet, builds the **whole document in Swift** (`asFirestoreMap` :1797, `baseFirestoreMap` :1829: signatures as Timestamps, entries with Timestamp dates, reviews), keeps only the owner's keys (`timesheetOwnerWriteFields`), checks entries (`timesheetOwnerEntriesError`), keeps unread late-extra rows, writes only the changed fields (`timesheetChangedFields`), adds `operativeSignedBookingsAt` as server time.
**Offline:** signing is `approvals.timesheet_signing` (online only, in the table); the rest has no id (P91).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Which sheet | `timesheetDocumentId`, `resolveTimesheetPeriod`, `timesheetVersionsForPeriod`, `timesheetLatestVersion`, `parseTimesheetEntries`, `parseTimesheetStatusFields` | ✅ | `TimesheetDraftStore` |
| The lines (hours, rate, money, standard / overtime split) | ❌ | — | `TimesheetPayrollCollector` → **P84** |
| Line display | `timesheetLineDisplay`, `timesheetLineDisplayOrder`, `timesheetLineClockText`, `dayRateOvertimeCalcText`, `overlappingBookingNote`, `timesheetLeaveLabel` | ➕ | `MyTimesheetView` rows |
| Totals | `timesheetTotals` | ✅ (today with no lines) | `TimesheetTotalsSource` |
| What to do next | `timesheetNextStep`, `timesheetCorrectionOption`, `signedTimesheetActions`, `timesheetRevisionDue`, `signedTimesheetChangeDetails`, `timesheetEarlierVersions`, `timesheetReviewerChangesForPerson` | ➕ | `Rulebook+TimesheetClarity.swift` |
| Money entry | `canEditTimesheetEntry`, `timesheetOwnerCanAddExtras`, `timesheetOwnerCanAddLateExtras`, `timesheetLateExtraLabel`, `priceWorkJobNumberError`, `agreedManagerSuggestions`, `timesheetEntryId`, `timesheetEntryEvidenceWriteFields`, `timesheetEntryEvidenceToDelete`, `TIMESHEET_ENTRY_*` words | ➕ | `TimesheetMoneyEntrySheet` |
| Job-number suggestions | ❌ | — | already **P22** item 20 |
| Sign | `timesheetSignOffWriteFields` (answers `operativeSignedAtMs`, not the stored `operativeSignedAt` Timestamp), `timesheetRequiresManagerCounterSign`, `timesheetSelfSigned` | ➕ ➕ ✅ | `applySignOff` |
| The save (whole document, owner keys, diff, late extras) | `timesheetOwnerWriteFields`, `timesheetChangedFields`, `timesheetOwnerEntriesError`, `timesheetEvidenceOwnerIds`; the document itself ❌ | ➕ | `saveToCloud`, `asFirestoreMap` → **P85** |
| Self-signed copy (no line manager) | ❌ | — | `TimesheetWeeklyReportOverrideBuilder` → **P86** |
| Signature record | `signedTimesheetBookingRecord`, `timesheetSignedEntryKeys` | ➕ | `stampSignedBookings` |
| "Timesheet needs sign-off" | `timesheetSubmittedRecipients`, `timesheetNotificationDedupeKey`; title and message ❌; row id from the key ❌ | ➕ | `notifyTimesheetSubmitted` → **P87**, **P55** |

**Web:** the same document is built in app code, `lib/timesheets/timesheetStorage.ts` (`draftToFirestoreMap` :630, `saveTimesheetDraft` :1331), and the lines in `lib/timesheets/timesheetPayrollCollector.ts` (`collectTimesheetPayroll` :217). [Certain]
**Writes (after P84–P87, P90):** `settings/timesheet_{…}` partial update of the owner's keys with metadata; Storage evidence; inbox rows.
**Gaps:** P84, P85, P86, P87, P90, P91, P22, P55. **A65 writes wait** (Q39).

### A67 — Review timesheet, manager sign-off, revisions

**iPhone** (`OperativeTimesheetReviewView` :6579, `ManagerTimesheetSignOffView` :9413, `Views/TimesheetManagerReviewSupport.swift`): per line ✓ (`payrollLineReviews` approved), ✕ (`requestReviewRemoval` :8080: trim the overtime or delete the booking, with the warning), ⚙ (`TimesheetPayrollLineEditHoursSheet`: change the booking's hours, `timesheetReviewBookingEditWrites`); price work and expenses ✓ / ✕ / ⚙ (amount); late extras; "Sign off & finalise" (`applySignOff(role: "manager")`, save :8339, `notifyTimesheetCounterSigned` `NotificationService.swift:1511`, peer managers told); Make changes / Cancel changes; revisions (`createRevisionForPerson` :7704 → `createTimesheetRevision` `FirebaseBackend.swift:11829`: `timesheetRevisionCreateFields` + `revisionCreatedAt` server time; send the draft: `timesheetRevisionDraftSendWriteFields`, `notifyTimesheetRevisionToSign` :1590).
**Offline:** online only (`approvals.timesheet_signing`).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Who reviews | `timesheetWriterIsReviewer`, `canReviewUserTimesheets`, `timesheetLineReviewActionsAllowed`, `timesheetLabourLineReviewActions` | ➕ | `TimesheetApprovalPolicy` |
| Line ✓ | `payrollLineReviewKey`, `payrollLineReview` | ➕ | `payrollLineReviews` |
| Line ✕ | `timesheetReviewOvertimeStrike`, `timesheetReviewDeleteBookingWarning`, `timesheetReviewBookingDelete`, `TIMESHEET_REVIEW_*` words | ➕ | `requestReviewRemoval` |
| Line ⚙ | `timesheetReviewBookingEditWrites`, `revisedPayrollLineAmounts`, `revisedPayrollLineTimesError` | ➕ (`revisedPayrollLineTimesError` ✅) | `TimesheetPayrollLineEditHoursSheet` |
| Reviewer edit record and undo | `timesheetReviewerBookingEditRecord`, `timesheetReviewerSessionRecords`, `timesheetReviewerUndoPlan`, `timesheetReviewerCancelChangesOffered`, `timesheetReviewerCancelChangesConfirmMessage` | ➕ | `Rulebook+TimesheetReviewerEdits.swift`, `…ReviewerUndo.swift` |
| Entry decisions | `timesheetEntryReviewWriteFields`, `timesheetEntryReviewFor`, `timesheetLateExtraReviewable`, `timesheetLateExtraDecision`, `timesheetReviewerReviewRecord` | ➕ | `saveToCloud` reviewer branch |
| Counter-sign | `timesheetSignOffWriteFields` (manager; `…AtMs` keys), `timesheetSheetChangedByReviewer` | ➕ | `applySignOff` |
| Signed copy | ❌ | — | `TimesheetWeeklyReportOverrideBuilder.make` (:219) → **P86** |
| The reviewer's document and entry rows | ❌ | — | `saveToCloud` (:1510–1530) → **P85** |
| Notices | `timesheetSignedRecipients`, `timesheetSignedNoticeText`, `lineManagerPeerRecipients`, `lineManagerPeerNoticeKey`, `timesheetRevisionToSignRecipients`, `timesheetRevisionNoticeKey`, `TIMESHEET_REVISION_NOTICE_*`; peer summary and name fallback ❌; row ids ❌ | ➕ | `notifyTimesheetCounterSigned`, `TimesheetSignatureNotices.swift:51` → **P87**, **P55** |
| Revisions | `canCreateTimesheetRevision`, `timesheetRevisionDocId`, `timesheetRevisionCreateFields` (`revisionCreatedAt` ❌), `timesheetRevisionDraftState`, `timesheetRevisionDraftSendWriteFields`, `timesheetRevisionCancelOutcome` | ➕ | `createTimesheetRevision` → **P90** |

**Writes (after P84–P87, P90):** the sheet's reviewer keys (partial), bookings changed or deleted with tombstones (as wave 3), `…_rev{N}` creates with `revisionCreatedAt` server time, inbox rows.
**Gaps:** P84, P85, P86, P87, P90, P55. **A67 waits** (Q39).
**Risks:** ✕ on a line deletes a real booking (the wave 3 delete with its tombstone and warnings).

### A66 — User / Operative timesheets: export by email, PDF, exported history

**iPhone** (`OperativeTimesheetsView` :4868, `exportSignedTimesheets` :5712, `TimesheetExportHelper` :10669, `InvoicePDFBuilder` :10354): for each signed sheet: re-read, `signedTimesheetActions.mayExport`, signed copy, `applyExport` (`timesheetExportWriteFields`, the **phone's** time); stamp in a transaction (`stampTimesheetExport`, `FirebaseBackend.swift:12064`: stamped / late extras waiting / already exported / superseded); per pay run `makeSheetPDF` (:10703), upload a backup copy (`uploadTimesheetExportPDF` :3519, `timesheetExportStoragePath`), `sendEmail` template `timesheet_export` to yourself (`deliver` :10782; over 10 MB or 80 files: backup links instead; two retries with the same request id); a summary message. Exported tab: filters, versions, "Download PDF", "Rebuild this PDF?".
**Offline:** online only.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Lists (built) | `userTimesheetQueue`, `userTimesheetSubjects`, `exportedTimesheetHistorySubjects`, `lineManagerSummary` | ✅ | `UserTimesheetQueueRulebook` |
| May export | `signedTimesheetActions`, `timesheetLateExtrasSummary`, `timesheetExportedFieldSet`, `timesheetExportOwnSheetNotice`, `SIGNED_TIMESHEET_EXPORT_SKIPPED_MESSAGE`, `TIMESHEET_LATE_EXTRAS_EXPORT_SKIPPED_MESSAGE` | ➕ | export pipeline |
| Stamp | `timesheetExportWriteFields` (`exportedAtMs`, not the stored Timestamp), `timesheetRevisionDocId` | ➕ | `runTimesheetExportStamp` |
| Stamp outcome, summary message, per-run grouping | ❌ | — | `stampTimesheetExport`, `TimesheetExportMessages.summaryMessage` → **P88** |
| PDF rows and numbers | `timesheetInvoiceRows`, `timesheetInvoiceNumber`, `timesheetInvoiceNumberForRevision`, `timesheetEvidencePages`, `TIMESHEET_DOCUMENT_*` | ➕ | `InvoicePDFBuilder` |
| PDF rate-change notes, meta fields, file name; email limits and retry | ❌ | — | already **P22** items 22–23 |
| "Rebuild this PDF?" | ❌ (web `exportedPdfIsRebuilt`, `exportRebuiltPdfNote`, `lib/timesheets/timesheetExportRun.ts` :156–165, app code) | — | → **P88** |
| Backup path | `timesheetExportStoragePath` | ➕ | `uploadTimesheetExportPDF` |
| The signed copy written at export | ❌ | — | → **P86** |

**Server:** `sendEmail` (above). [Certain]
**Writes:** `settings/timesheet_{…}` `{ weeklyReportOverride, exportedAt }` in a transaction, with metadata; Storage `timesheetExports/{uid}_{seconds}_{file}.pdf`.
**Gaps:** P22, P86, P88, P90. **A66 export waits** (Q39). Downloading an already exported PDF from its backup link is a read and could come earlier, but it needs the same PDF rebuild rule when the link is missing (P88), so it goes with the export.

---

## Swift-only and web-app-only logic found (gaps → proposals P84–P94)

- **P84 — Timesheet lines in the rulebook.** (a) `timesheetPayrollLines({ bookings, managerSiteBookings, person, roster, payProfile, payRateHistory, policyState, period, timeZone, jobs, leave })` → `{ lines: [{ id, bookingId, bookingCollection, dayKey, jobNumber, projectName, details, paidHours, payrollBasis, dayRate, hourlyRate, amount, isOvertimeLine, otMultiplier, isPayeDay, overlaps, bookingFingerprint, … }], calculationFailed }`. Replaces iOS `TimesheetPayrollCollector.collectUncached` (`Core/TimesheetPayrollCollector.swift:237`, with `standardLineDetails` :570, `overtimeLineDetails` :578, `projectLabel` :680, `managerBookingLabels` :706, `overtimeDisplayRates` :741) and web `collectTimesheetPayroll` (`lib/timesheets/timesheetPayrollCollector.ts:217`, with `timesheetRateAnnotation` :167, `timesheetHoursRateLine` :174, `timesheetLabourDetails` :196). The pricing pieces are already rulebook (`payForHours`, `payrollHoursResult`, `bookingPaySlices`, `payRateOnDay`); the assembly is not. (b) The "changed since signed" answer for a sheet in one step (iOS `SignedTimesheetChangeContext.change`, `Rulebook+SignedTimesheetChanges.swift:794`, which also uses web's six-run window `HUB_CHANGE_SCAN_RUNS` / iOS `hubScanRuns`). Blocks A65, A67, A66's PDF, the Payrun snapshot's "Changed" cell and the weekly report's labour rows.
- **P85 — The timesheet document as the rulebook writes it.** `timesheetDocumentWriteFields(sheet)` with Firestore-ready dates (iOS `asFirestoreMap` / `baseFirestoreMap`, `InvoicingView.swift:1797`, :1829; web `draftToFirestoreMap`, `lib/timesheets/timesheetStorage.ts:630`), and the whole save as one plan: `timesheetSavePlan({ stored, loaded, next, writerIsReviewer, subjectHasLineManager, organizationId })` → `{ set, deleteKeys, serverTimestampFields, refusal }`, covering the owner / reviewer key split, the revision freeze, the late-extras rows the reader skipped (iOS `TimesheetLateExtrasSupport.lateExtrasForWrite`; web `lateExtrasForWrite` :259), the reviewer's entry rows (`InvoicingView.swift:1510–1530`) and `operativeSignedBookingsAt` as server time. Today each app does this in its own code around the rulebook's pieces (`timesheetOwnerWriteFields`, `timesheetChangedFields`, `timesheetOwnerEntriesError`, `timesheetEntryReviewWriteFields`). Also the stored key names of a signature: `timesheetSignOffWriteFields` answers `operativeSignedAtMs`, the document stores `operativeSignedAt` as a Timestamp.
- **P86 — The signed copy (`weeklyReportOverride`) in the rulebook.** iOS `TimesheetWeeklyReportOverrideBuilder` (`make` :219, `applyIfFullyApproved` :46, `reapplyReviews` :391, `signedMoneyRows` :575) and `weeklyReportOverrideMap` (`InvoicingView.swift:2045`); web `applyWeeklyReportOverride` (`lib/timesheets/weeklyReportOverride.ts:447`) and `weeklyReportOverrideToFirestore` (`timesheetStorage.ts:462`). Proposal: `timesheetSignedSnapshot({ sheet, lines, reviews, policy, … })` → the stored map with Firestore-ready dates. Used by self-sign, counter-sign and export; payroll reads it (`timesheetInvoiceRows` "signed snapshot first").
- **P87 — Pay notices and names.** "Timesheet needs sign-off" / "{name} submitted a timesheet that needs your signature." (iOS `NotificationService.swift:1450`; web `lib/timesheets/timesheetNotifications.ts:110`); the counter-sign peer summary "{name}'s timesheet ({week})" (`TimesheetSignatureNotices.swift:51`); "Hours changed" / "{name} changed the hours of their booking on {day} ({job})." and its "removed … (overtime not worked)" form (`NotificationService.swift:1773`; the day is a raw `YYYY-MM-DD`; known issue #55 (2)); Proposal: `…Notice(input) → { type, title, message, relatedId, dedupeKey }` for the first and third, the peer summary as text; row ids from P55's `notificationDocumentId`. The `{name}` in these, and `userName` / `deciderName` in the overtime and claim reports, is **not proposed again here**: it is P79 (a)'s one rulebook name (`personSignatureName(user)`: first name and surname, else the email; `WEB_PROMPT_P78_P83.md` :64, :78), and P87 asks web to use it in these notices.
- **P88 — Timesheet export decisions.** The stamp transaction's answer (stamped / late extras waiting / already exported / superseded, `FirebaseBackend.swift:12064–12145`) as `timesheetExportStampDecision({ stored, nextVersionExists, … })`; grouping by pay run and the email `data` (`weekTitle`, `paymentRunStamp`, `timesheetCount`, `downloadLinks`) as `timesheetExportEmailPayload(...)` (iOS `TimesheetExportHelper.deliver` :10782); the summary and skipped lines (`TimesheetExportMessages.summaryMessage`); and "Rebuild this PDF?" (web `exportedPdfIsRebuilt`, `exportRebuiltPdfNote`, `lib/timesheets/timesheetExportRun.ts:156–165`). The PDF contents and the email limits are P22 already.
- **P89 — Weekly report sections.** `weeklyReportSections(input)` → `[{ key, title, columns, rows, totalRows }]` for every section in order (Warnings Summary, Project Breakdown with "Project Total" and "All Project Work Total", Sub Contractors, Annual Leave, Manager / Admin Additional Schedule, PAYE overtime, Price Work, Expenses, Pay Summary), plus the file name, the header period text and the generated label (web `weeklyReportGeneratedLabel`, `weeklyReportSections.ts:58`). Replaces iOS `WeeklyReportView.buildExportSections` (:973) and its row builders (:1154, :1321, :1362, :1419, :1473) and web `buildWeeklyReportData` (`lib/weekly-report/weeklyReportData.ts:245`) / `weeklyReportSections` (:66). Also the order of the generate checks and their messages (`generateReports` :882).
- **P90 — Firestore-ready dates and server time in the pay builders** (the P51 / P62 convention). Today the app adds or converts: `timesheetSignOffWriteFields`, `timesheetStatusWriteFields`, `timesheetExportWriteFields` answer `…AtMs` numbers; `operativeSignedBookingsAt` and `revisionCreatedAt` are server time (the rules demand `request.time` for the second, line 1775); `overtimeRequestWriteFields` has no `createdAt`; withdraw has no `withdrawnAt`; `overtimeReturnWrites` / `overtimeDirectWrites` leave `reviewedAt`, `decidedAt` and the tombstone's `deletedAt` to the app; `overtimeReportSnapshot` and `payeClaimReportSnapshot` leave `generatedAt`; `priceWorkWriteFields` / `expenseWriteFields` leave `createdAt`; `payeClaimReviewWrites` leaves `reviewedAt`. Proposal: each answer lists `serverTimestampFields` and `timestampFields`. Signature and export instants are the phone's clock on iOS and web; keep or change is an owner question (Q30).
- **P91 — Offline ids for wave 5.** List as `onlineOnly` in `OFFLINE_ACTIONS`: `overtime.send`, `overtime.withdraw`, `overtime.decide`, `overtime.report`, `paye_claims.save`, `paye_claims.review`, `paye_claims.report`, `timesheets.save`, `timesheets.export`, `timesheets.revision`, `weekly_report.generate`. iOS gates these with `isOnline` in Swift and no id (`OvertimeViews.swift:711`, :748, :762, …); only `approvals.timesheet_signing` is listed today.
- **P92 — Claim evidence bits.** The heading's "(at least one)" / "(optional)" (`ClaimEvidenceEditor.swift:40`) as rulebook text; the photo-to-JPEG fitting rule (`StorageUploadPolicy.jpegDataFittingUploadLimit`, :148: quality steps and size) as data, shared with P66's task photos so there is one image rule. **Meanwhile on Android** (slice 2): `uploadAllowed`, `UPLOAD_PHOTO_MAX_PIXELS` and `UPLOAD_PHOTO_PICK_MAX_BYTES` (all exported today), refusal words from `uploadRefusalMessage`, the heading `CLAIM_EVIDENCE_HEADING` alone, and no re-encoding: a photo over the limit is refused, not shrunk. Known issue to add when the slice is built: no "(at least one)" / "(optional)" after the heading, and a big photo the iPhone would shrink is refused; closed by P92.
- **P94 — Claim report PDF words.** iOS `PayeClaimReportPDF.notice` (:339–342: "The report was saved but the PDF could not be made.", "Report ready. Send it to payroll yourself.", "Report ready. {n} piece(s) of evidence could not be shown in the PDF and are listed instead.") and the evidence page line (:645: "The file's page follows." / "The file's {n} pages follow.") are Swift text. Proposal: `payeClaimReportNotice({ pdfMade, notDrawn })` and `payeClaimEvidencePagesText(pages)` in the rulebook. **Meanwhile on Android:** the saved report shows in the list with its `reportGeneratedText` line (➕, an existing export) and the PDF opens in the share sheet with no extra "Report ready…" line; evidence pages carry no caption line; a PDF that cannot be drawn after the report is saved shows Android's existing generic error, and the saved report stays listed so it can be drawn again. Known issue to add when the slice is built: those four lines are missing until P94.
- **P93 — "Pay details not loaded" gate and words.** iOS `PrivatePayOverlayReadiness` (`Core/OwnPayOverlay.swift:169–190`: "Loading pay details…", "Your pay details could not be loaded…", "Pay details for {name} could not be loaded…", "pay details could not be loaded, so not exported…", "Could not load pay details for {names}, so this report cannot be built yet…", and `reportGate(people:)`); web `exportedPdfPayRefusal` (`lib/timesheets/exportPayGate.ts:12`) and the report guard (`lib/weekly-report/reportGuard.ts`). Proposal: `payInputsGate({ own, people, failedIds })` → `{ ready, message }` and the texts. Android shows its own notice meanwhile (#30).
- **P97 — Overtime wording still in Swift (added when slice 3 was built).** iOS `OvertimeViews.swift` writes these in Swift: the action messages ("Sent for approval.", "Report saved. Send it to payroll yourself.", "Nothing on this booking is outside the working day."), the line labels ("{label} (not sent)", "(asked {start}–{end})", "day {window}", "Withdraw request ({range})", "Overtime request · {range}", "Waiting for their line manager or an admin."), the decider's request-line sentence (`describe(line)`), the saved report tile ("{hours} overtime") and `OvertimeReportPDFLayout.swift`'s captions ("Project Planner", "COMPANY", "NAME", "GENERATED", "PERIOD", "Page {n} of {m}"). Kotlin also mirrors Swift display logic until then: which line is locked, gone, struck or "not sent" (`OvertimeChoices.kt` `view`, iOS `lineCard`), which lines skip the `canEditOwnBookingOvertime` call (cancelled / deleted) and the booking reference it is given (`locationType` office / project for a manager site booking; `OvertimeWork.kt` `build`, iOS `editMode`), and which requests are pending on the page (Android: the requests named by the lines' `requestId`; iOS: pending requests whose range overlaps, in Swift). Proposal: `overtimeLineView(line, look, pendingSend)`, `overtimeEditModeInput(line)`, `overtimePendingRequests(requests, lines, range)`, `overtimeLineDetail(line)`, `overtimeRequestLineText(line, booking)`, `overtimeActionMessage(kind)` and the captions in `overtimeReportRows`. **Meanwhile on Android:** known issue #72 (the screen words kept as string resources, the line detail, request sentence and PDF captions left out).
- **P126 — Refusing claim evidence whose location could not be removed (added by the slice 2 follow-up).** Android does not redraw photos (P92 interim), so it removes the location tags from its copy with ExifInterface and refuses a JPEG, PNG or WebP whose location it could not remove. That refusal is an upload decision with Android-only words today ("This photo's location could not be removed, so it was not added. Try another photo.", `pay_claims_location_not_removed`). Proposal: a refusal reason in the upload rules (e.g. `location_not_removed`) with its message from `uploadRefusalMessage(kind, reason)`, so iOS and web can share it if they ever keep a photo's bytes (iOS `ClaimEvidenceEditor` and web `lib/security/stripPhotoLocation.ts` redraw today, so they never meet it). **Meanwhile on Android:** the string resource; known issue #71.

## Dependencies on earlier waves

- **Writer** (waves 1, 3, 4, merged): `create`, `transaction`, `batch`, metadata, refusal reading. No new writer type is needed. [Certain]
- **New in wave 5:** a Storage **upload** helper (claims and export backups), a `sendEmail` client (export; the materials email of wave 4 slice 7 can reuse it), a signature pad that records strokes and saves a PNG, and PDF drawing with Android's `PdfDocument`. [Certain]
- **Wave 3:** the booking delete with tombstone (A67 ✕; overtime return and direct deletes use their own rulebook plans with tombstones, not the wave 3 delete).
- **Web proposals already sent or written:** P79 (a) (one person name, for report and notice names), P22 (pay), P55 (notice row ids, for timesheet notices), P41 (push tokens), P72 (overtime reopen notice), P62's pattern (P90 extends it), P66 (P92 shares its image rule).
- **Organisation settings** (wave 6) are read only here: the PAYE payday and payment runs must already be set on the test organisation (Q37).

## Risks

- **Money.** [Certain] Every figure comes from the rulebook; where it has none (lines, signed copy, weekly report tables) the screen stays read only. Each slice compares one person's totals on Android, the iPhone and web before merging.
- **Return overtime changes other people's bookings.** [Certain] One transaction, the rulebook's plan, a re-read inside it; tested with a booking changed on another device in between (the rulebook answers "stale").
- **Uploads.** [Likely] First uploads from Android: big photos on slow connections, a save refused after upload. The uploaded files are deleted again on refusal, as iOS; Storage rules decide access (tests below).
- **Reports are permanent.** [Certain] `overtimeReports` and `payeClaimReports` cannot be changed or deleted by anyone in the app (rules). A wrong report stays; the server check flags it to admins. Tests use the test organisation only.
- **Pay data in emails and PDFs.** [Certain] The export goes only to the exporter's own address (server rule). PDFs are shared through Android's share sheet; nothing is kept after the share except the backup copy iOS also keeps.
- **Rules refusing Android writes.** [Certain] Server time where the rules demand it (`revisionCreatedAt`), the approver rule for price work, the evidence path, `{userId}_{bookingId}` review ids. Each is an emulator test against web's real rules (Q7) before the test organisation.
- **Notices missing.** [Certain] As agreed for wave 4 (Q14), nothing that should tell someone ships without its words (direct overtime changes wait for P87, Q38).

## The slices (one branch and PR each, in this order)

Each slice: independent review, fast tests (`./gradlew testDebugUnitTest`), the emulator tests listed, green CI, then merge. Each PR carries its 4-factor table.

### Slice 1 — Payrun snapshot (A36) — **no web wait**

- The Weekly report's PAYRUN card and the Payrun snapshot page: periods, custom range, rows and cells, links to the existing read-only pages. "Changed" cells after P84; pay gate words after P93.
- Wrappers ➕: `payrunSnapshotPeriods`, `payrunSnapshotCustomPeriod`, `payrunSnapshotRows`, `PAYRUN_SNAPSHOT_*`, `parseOvertimeReportDocument`, `parsePayeClaimReportDocument`.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P84, P93 proposed) | No change | Payrun snapshot page | `payrunSnapshotRows`, `payrunSnapshotPeriods` |

### Slice 2 — PAYE price work and expenses (A69) — **no web wait** (Q28, Q29)

- Storage upload helper; evidence editor (camera, photo picker, file picker, existing personal site audits); add / edit / delete; review and Approve; report save and PDF; detail sheet with the in-app viewer (wave 4).
- Wrappers ➕: the A69 table's ➕ rows, plus `uploadAllowed`, `UPLOAD_PHOTO_MAX_PIXELS`, `UPLOAD_PHOTO_PICK_MAX_BYTES`, `uploadRefusalMessage`, `CLAIM_EVIDENCE_HEADING` (P92 interim) and `displayNameInOrganization` if used. Names: `rosterPersonName` (✅), else the email, until P79 (a). Offline: `offlineAvailability("paye_claims.save" / "paye_claims.review" / "paye_claims.report")` with `OFFLINE_ONLINE_ONLY_MESSAGE` (✅).
- Known issues to add when built: names until P79 (a); evidence heading and photo shrinking until P92; report PDF words until P94.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P90, P91, P92, P94 proposed; P79 (a) already sent) | No change | Add, review and report claims | `priceWorkWriteFields`, `expenseWriteFields`, `payeClaimReviewWrites`, `payeClaimReportSnapshot` |

### Slice 3 — Overtime: send, withdraw, return, cog preview, report (A68) — **no web wait** (Q28, Q29); direct changes **after P87** (Q38)

- Line choices, Send for approval with its notice, Withdraw, the decider's Return with its notice (one transaction), the cog sheet as a choice before sending, report save and PDF, saved reports with "Out of date".
- Then, after P87: the PAYE admin's or manager's own direct ✓ / ✕ / cog and "Hours changed".
- Wrappers ➕: the A68 table's ➕ rows. Names: `rosterPersonName` (✅), else the email, or `displayNameInOrganization`, until P79 (a). Offline: `offlineAvailability("overtime.send" / "overtime.withdraw" / "overtime.decide" / "overtime.report")` with `OFFLINE_ONLINE_ONLY_MESSAGE` (✅).
- Known issue to add when built: names until P79 (a).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change now; P87 for direct changes; P79 (a) already sent | Switch "Hours changed" to P87 when synced | Overtime approvals and reports | `overtimeRequestWriteFields`, `overtimeReturnWrites`, `overtimeReportSnapshot`, `overtimeRequestSubmittedMessage` |

### Slice 4 — Weekly report Generate (A35) — **after P89, P93** (and P84 for the labour rows inside P89)

- The generate pipeline, the `.xlsx` written as XML parts (as iOS, Q32), the PDF with `PdfDocument` (Q33), the success sheet with Share.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P89, P93 (and P84) | Switch to `weeklyReportSections` when synced | Generate the weekly report | `weeklyReportSections`, `weeklyReportPayRows`, `weeklyReportTimesheetFeed` |

### Slice 5 — Own timesheet: lines, money entry, note, sign (A65) — **after P84, P85, P86, P87, P90** (and P55 for notice ids)

- Live lines on Android's timesheet page; money entry sheet; note; Sign with the signature pad; self-sign; "Timesheet needs sign-off".

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P84, P85, P86, P87, P90 | Switch the collector, document map and snapshot when synced | Fill in and sign timesheets | `timesheetPayrollLines`, `timesheetSavePlan`, `timesheetSignOffWriteFields` |

### Slice 6 — Review, manager sign-off, revisions (A67) — **after slice 5** (same proposals)

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| As slice 5 | As slice 5 | Line managers review and sign off | `timesheetReviewBookingEditWrites`, `timesheetSignedSnapshot`, `timesheetRevisionCreateFields` |

### Slice 7 — Export by email, PDFs, exported history (A66) — **after slice 6, P22, P88**

- The `sendEmail` client; PDF drawing; backup upload; stamp transaction; Exported tab downloads and rebuilds.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P22, P88 | Switch to P88 when synced | Export signed timesheets | `timesheetExportStampDecision`, `timesheetInvoiceRows`, `timesheetExportStoragePath` |

## Emulator tests the owner will run on the Mac (per slice)

The cloud session cannot start the emulator. One module per Gradle call:

1. `./gradlew :core:rulebook:connectedDebugAndroidTest` — every new wrapper answers from the real rulebook (all slices). You should see `BUILD SUCCESSFUL`.
2. `./gradlew :core:data:connectedDebugAndroidTest` with the Firebase emulator running web's real rules (read in place, Q7):
   - Slice 1: reads only; an operative's read of another person's overtime request refused; the snapshot builds from fixture documents.
   - Slice 2: an expense with no evidence refused; price work approved by yourself refused; evidence in someone else's folder refused; an upload over 10 MB or of a text file refused by Storage; a review of your own claim refused; a line manager's review of their report accepted; a report update refused; deleting an evidence file: by the uploader within 15 minutes accepted, by the uploader after the undo window refused, by an admin accepted (the best-effort clean-up after a refused save).
   - Slice 3: a request for someone else refused; withdraw by the person accepted, by a manager refused; Return by the line manager accepted, by an unrelated manager refused; a returned red cross deletes the booking and writes its tombstone in the same transaction; a review with the wrong id refused.
   - Slice 4: no writes; JVM test that the `.xlsx` opens (its XML parts parse) and the PDF has the section titles.
   - Slice 5: the owner's save without manager fields accepted, with `managerSignedAt` refused; entries changed after counter-sign refused; a late extra after export refused.
   - Slice 6: a reviewer's save accepted, an unrelated manager's refused; a revision with a phone time for `revisionCreatedAt` refused, with server time accepted.
   - Slice 7: export stamp accepted once, a second stamp answers "already exported"; a backup PDF in someone else's name refused.
3. `./gradlew :app:connectedDebugAndroidTest` — the screens (Compose tests). You should see `BUILD SUCCESSFUL`.
4. Then, on your test organisation only: the same action on Android and on the iPhone, side by side, checked on web; totals compared for one person (slices 1, 4, 5). Slice 7's email goes only to your own account (the server allows nothing else).

## Questions for the owner

**Answered 11 Dec: all as recommended** (see `docs/HANDOVER.md`).

- **Q28 — server time for pay records.** Where the iPhone adds "the time the server saved it" (claims, reviews, reports, overtime requests, withdrawals and decisions), may Android do the same until web lists those fields in the rulebook (P90)? This is what you agreed for wave 4 (Q13). Recommended: yes.
- **Q29 — go-ahead without web.** May I build slices 1 (Payrun snapshot), 2 (price work and expenses) and 3 (overtime, without the direct changes) now? Recommended: yes. The rulebook already has every rule they need.
- **Q30 — the time on a signature and an export.** The iPhone and web stamp a signature and an export with the **phone's** clock, not the server's. A phone with a wrong clock signs at the wrong time. Should Android match them, or should web switch all apps to the server's time (P90)? Recommended: match them for now and ask web to decide in P90. The notice's id is built from the signature time, so it must be known before saving.
- **Q31 — the weekly report.** Most of its tables are built in the iPhone's own code. Should Generate wait until web moves them into the rulebook (P89), rather than ship a report with some tables missing? Recommended: wait. A partial pay report could mislead payroll.
- **Q32 — the Excel file.** The iPhone writes the `.xlsx` itself, with no extra library. Android can do the same (small), or add a large library (Apache POI, several megabytes). Recommended: write it itself, like the iPhone.
- **Q33 — PDFs.** Android draws the PDFs (overtime report, claim report, timesheet, weekly report) with Android's own PDF tools, laid out like the iPhone's. The font differs (the iPhone's font cannot ship on Android, D1), so they will look very close, not identical. Note: the claim report is not only layout; the iPhone also writes some words in its own code (the "Report ready…" lines and "The file's pages follow."). Android leaves those out until web adds them (P94). OK? Recommended: yes.
- **Q34 — test exports.** Exporting signed timesheets emails the PDFs to the person exporting only. May I test this on your test organisation, signed in as your test admin, so the emails go to that account only? Recommended: yes.
- **Q35 — sending P84–P94 to web.** One web prompt, written as its own docs PR (`docs/reports/WEB_PROMPT_P84_P94.md`), in this order: P90, P84, P85, P86, P87, P93, P88, P89, P91, P92, P94; then the iOS prompt. Send it after `WEB_PROMPT_P62_P71.md` and `WEB_PROMPT_P78_P83.md`. Recommended: yes.
- **Q36 — "Add site audit" on a claim.** Making a new personal site audit is wave 7. Until then Android lets a person attach only an audit they already made (on the iPhone). OK? Recommended: yes.
- **Q37 — test people.** Please set up on your test organisation: one PAYE operative with you as line manager, one self-employed operative, one admin, the PAYE payday and the payment runs, and a job they are booked on with some overtime. Recommended: yes (this extends Q10).
- **Q38 — your own overtime changes.** When a PAYE admin or manager ticks, crosses or changes their own overtime directly, the iPhone tells the job's managers "Hours changed" in words written in its own code. Should Android wait for web's words (P87), as agreed for wave 4 notices (Q14)? Recommended: wait. Everything else in overtime can go ahead.
- **Q39 — timesheets read only until P84–P86.** Signing, filling in, review, revisions and export stay read only on Android until web moves the timesheet lines, the saved document and the signed copy into the rulebook. Recommended: yes. Working them out in Kotlin would be a third pay calculator, and a person could sign a different total on Android.

⏳ Waiting on: answers to Q28–Q39 · Next: slices 1–3 once Q28 and Q29 are yes; the web prompt for P84–P94 (Q35) · Your move: answer Q28–Q39 (a plain "all as recommended" is fine), and set up the test people (Q37).
