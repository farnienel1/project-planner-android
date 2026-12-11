# Wave 4 — rest of daily work: plan (for the owner's go-ahead)

**Written:** 9 Dec 2026. **Rulebook:** 1.122.2 (the mirror on Android `main`).
**Read for this plan:** iOS `project-planner-ios` main e08f711 and web `project-planner-web` main d0cb6ea, including web's `firestore.rules`, `storage.rules` and `docs/EMAIL_FUNCTION.md` (read only; nothing written there).
**Status:** plan only. No code is in this PR. Nothing below is built until the owner says yes (questions at the end).
**Numbering:** written while wave 3 slice 2 (#47, proposal P60) and the slice 1 follow-ups (#48, proposal P61) were open; both are merged now. This plan's proposals are **P62–P71** and its owner questions **Q13–Q20**. Since then P72–P77, known issues up to #63 and questions up to Q26 have been used elsewhere, so the next free numbers are proposal **P78**, known issue **#64** and question **Q27** (checked on `main`, 10 Dec). Known issues are named by their existing numbers only.

## In plain English (for the owner)

Wave 4 is the rest of the everyday buttons: dealing with warnings, tasks, deadlines, materials and wholesalers, approving leave, a person's leave calendar, reminders on the phone, and opening or reporting files.

- **What can start without web** [Certain]: opening documents and photos inside the app and the "Report this file" form; approving and un-approving a double booking on Warnings; the material catalogue editor and its spreadsheet upload and download; the WhatsApp message for a materials list. The rulebook already has every rule these need, and none of them sends anyone a notice.
- **Most of the rest waits on small web changes** [Certain]. Three things keep coming up:
  1. **Dates.** The rulebook builds tasks, material lines, send records and a few others with dates as plain numbers, and leaves "the time the server saved it" to each app (P62). This is the same problem as P51 for bookings: a wrong date type makes a record vanish from lists on every phone.
  2. **Notices.** Almost every action tells someone ("Annual Leave Approved", "New Task Assigned", "Warning dismissed by…"). The iPhone writes those words in its own code, some with the phone's own date format (P63). If Android approved leave without the notice, the person would never be told, so those actions wait.
  3. **Deadlines.** A job's deadlines are one shared list. The iPhone merges your change into it with its own code so it never overwrites someone else's edit. Web keeps its version of that code outside the rulebook. Until web moves it into the rulebook (P67), Android leaves deadlines read only. A mistake there would wipe a whole job's programme for everyone. [Certain]
- **Sending a materials list emails real wholesalers** through web's existing email service. Android calls the same service the iPhone calls. Nothing is deployed. We test only with a test wholesaler whose contact address is your own mailbox (Q16). [Certain]
- **Reminders on the phone** (material cut-off, qualification expiry, deadlines) are worked out by the iPhone in its own code: which days, what time and what words (P70). Android shows none until web has them. The timesheet reminder is already in the rulebook. It reaches Android phones only once push tokens are saved (P41, sent already). [Certain]
- **Everything in wave 4 is online only**, as on the iPhone. With no connection the buttons are greyed and say "Connect to the internet to change this". No new offline queue work is needed. [Certain]
- **Biggest risks:** a dismissed warning is gone for good on every phone; deadlines overwrite (above); real supplier emails; "Replace entire catalogue" deletes and rewrites up to 5,000 items; reminders on Android can arrive a few minutes late unless you allow exact alarms (Q17).

## Scope

From the parity checklist, Part B "Wave 4": warnings **A34**, tasks **A42**, deadlines **A43**, materials, send list, catalogue and wholesalers **A48–A51**, leave decisions **A62** and the person calendar **A63**, local reminders **A77**, viewers **A24**. Part D sections: D1 "File report sheet" and "In-app document viewer"; D2 "Warnings" and "Deadlines"; D3 "Tasks page inside a job", "New task sheet", "Edit task", "Complete task", "Task detail", "Deadlines", "Tasks hub", "Task filters", "Attachment viewer"; D4 materials to "Wholesaler editor"; D5 "Annual leave" (Team decisions), "Person leave calendar", "Leave adjustments"; D7 §3 Writes, §5 Notifications, §6 Integrations.

Not in this plan: booking from a warning ("Book labour for this day", "Book the AM / PM": wave 3 slice 6); "Open operative" from a qualification warning (Edit User, wave 6); the Warnings gear (organisation settings writes, wave 6); the Swift-only display parts already proposed (leave P20, deadlines for operatives P21 / morning item 37, wholesaler search and stats P24 / items 34 and 42, materials P27 / items 39–45, task limit item 30).

## What exists today, and what wave 3 adds

- [Certain] Read-only pages for all of wave 4 are on `main`: Warnings (clash cards only, known issue #23), Tasks hub, job tasks and task page (#18), Deadlines list and detail (#17), Materials, history, catalogue, wholesalers (#24), Annual leave Team and a person's calendar (#14, #28, #46).
- [Certain] `FirestoreWriter` (wave 1) does partial updates. Wave 3 slice 1 (merged) adds a set-merge and a whole-document set. Wave 3 slice 2 (#47, open) adds a create on a new id, transactions, and the P51 create guard.
- [Certain] Wave 4 needs one more writer piece: a **batch** (several sets and deletes, all or nothing). It is used by a warning dismissal of a clash cluster (iOS `WarningResolutionStore.dismiss` writes every pair in one batch), un-approve (`clashDocumentsToRemove`: several deletes), and the catalogue spreadsheet (`materialCatalogueWrites`).
- [Certain] Wave 4 also needs **Firebase Storage uploads** (task photos and files, deadline files). Android today only reads Storage links (known issue #33).
- [Likely] The P51 create guard in #47 must be told which wave 4 builders are safe to create with. Most of the wave 4 builders carry no date numbers; the ones that do are listed under P62. Check how #47's guard decides before slice 1.

## Firebase rules that decide whether an Android write is accepted (web `firestore.rules`, read only)

- [Certain] `warningResolutions/{key}` (line 2307): admins and managers only. Only the keys `resolutionKey, status, resolvedByUserId, resolvedAt` plus metadata. `resolvedAt` must be a **timestamp** and `resolvedByUserId` the signed-in user. `warningResolutionWriteFields` gives no `resolvedAt`; iOS adds the **phone's** time (`Timestamp(date: Date())`, `WarningResolutionStore.swift:411`).
- [Certain] `acceptedBookingClashes` (2302) and `dismissedWarnings` (2319): admins and managers; metadata allowed.
- [Certain] `fileReports` (2324): the keys must be **exactly** `organizationId, storagePath, surface, parentId, fileName, reason, details, reportedByUserId, status, createdAt`. So there is **no write metadata**, and `createdAt == request.time` (server time). `fileReportWriteFields` gives the fields except `createdAt`.
- [Certain] `tasks` (1819): create needs `createdByUserId` = the signed-in user. A non-manager may change only status, completion, checklist ticks and tidy text (`taskTidyOnly`). Delete is admin only.
- [Certain] `materials` (1893): create needs `addedByUserId` = the signed-in user unless manager or admin; status-only updates by staff. `materialCatalogue` (1953): **admins only** (`orgAdminEither`). `wholesalers` (1970): managers and admins. `materialSendRecords` (1957): staff create; update and delete admin only.
- [Certain] `holidayBookings` (2017): a decision needs `hbCanDecide` (organisation leave admin `E`, or the requester's line manager; never your own record). An approver's create of someone's leave is allowed through `hbCanDecide`.
- [Certain] `annualLeaveAdjustments` (2098): only the listed keys (metadata allowed), `createdBy` = you, `createdAt == request.time`, `userId` ≠ you, days in half-day steps within ±365, reason 1–200 characters, `yearKey` within a year of now; admins, or the person's line manager.
- [Certain] `settings/{id}` (1685): `deadlines_*` and `deadlineAssignments` may be written by **any member** of the organisation. The rules do not stop an operative or a bad merge; only the app does.
- [Certain] `notifications` create (1863): no metadata; `actorUserId` must be you except for `deadline_reminder`, `deadline_due` and `timesheet_submission_reminder` rows.
- [Certain] `storage.rules` line 293: task files are stored as `tasks/{taskId}/{file}` by web and `tasks/{taskId}/files|images/{file}` by iOS. Both layouts are allowed.
- [Certain] `updatedFrom: 'android'` is accepted everywhere metadata is allowed (wave 3 plan).

---

## Item by item

Legend: ✅ Kotlin wrapper on `main` · ➕ to add (iOS twin named) · ⛔ no rulebook export (becomes a proposal). "(w3)" means wave 3 adds the wrapper.

### A24 — Viewers and Report this file

**iPhone:** the document viewer (`InAppRemoteDocumentViewer`: PDF or image, Share, "Loading {noun}…", "Couldn't open {noun}" with the reason); the attachment viewer (`TaskAttachmentViewer`: https links that pass `safeExternalURL` only, downloads to a temporary file, "This file can't be opened…", Try again); the Report sheet (`FileReportSheet`: reasons, "Details (optional)", "Send report", the sent message, closes after 1.5 s).
**Offline:** viewers show what is cached by the system; Report is online only (no `OFFLINE_ACTIONS` id).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Which links may open | `safeExternalUrl`, `storedFileKind` | ✅ ➕ | `StoredFileLink`, `safeExternalURL` |
| Report link and words | `FILE_REPORT_LINK_LABEL`, `FILE_REPORT_REASONS`, `fileReportReasonCopy`, `FILE_REPORT_DETAILS_MAX`, `FILE_REPORT_SENT_COPY`, `isFileReportSurface` | ➕ | `CanonicalBusinessEngine.fileReport*` |
| Path from the link | `fileReportStoragePath` | ➕ | same |
| The document | `fileReportWriteFields`, `fileReportCollectionPath` | ➕ | `FirebaseBackend+FileReports.swift` |

**Writes:** `organizations/{orgId}/fileReports/{newId}` create with the builder's fields plus `createdAt: server time`, **no metadata** (rules).
**Gaps:** `createdAt` server time is added by the app on iOS (P62). Viewer failure texts are screen words, not rules. [Likely]
**Risks:** PDF rendering uses Android's own `PdfRenderer` (no library); large PDFs on a budget phone are slow (#5).

### A34 — Warnings: dismiss, approve, un-approve, remove a booking, all cards

**iPhone** (`WarningsDetailView.swift`, `WarningResolutionStore.swift`, `WarningsService.dismissWarning`):
- **Approve for weekly report** on a clash (online only, `approvals.clash`) and **Un-approve** in "Approved clashes".
- **Dismiss** on every card, through "Dismiss this warning?" / "Dismiss permanently". This writes `warningResolutions/{key}` with status `dismissed`. A clash cluster writes every overlapping pair in one batch. Admins get "Warning dismissed by {name}" after at least one write is accepted (`WarningDismissNoticeGate`).
- An **unbooked** card is one per day; its Dismiss dismisses **every** unbooked row on that day (`warningsToDismiss`, :1220, grouped with `londonDayKey`, which despite its name uses the **organisation's** zone through `CanonicalBusinessEngine.businessCalendar`).
- A **qualification** card's Dismiss (expired only) writes `dismissedWarnings/{qualificationDismissKey}` with fields built in Swift (`FirebaseBackend.dismissExpiredQualification`, :9353).
- The **trash on a clash row** deletes the booking (wave 3 slice 3), then calls `dismissWarning`, which also writes a permanent `dismissed` record (`removeOperativeBooking` :1255, `dismissWarning` :1261).
- Unbooked, annual leave, materials and qualification cards come from rulebook rows; the card words, grouping and severity are Swift (#23).
**Offline:** `view.warnings` is read only offline. iOS gates Approve and Un-approve on the connection, but **not** Dismiss (it lets the SDK queue the batch). Android greys Dismiss offline too, because the page is read only offline (P71).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Who sees and acts | `canViewStaffWarnings`, `warningScopeFor`, `isWarningRowInScope` | ✅ ✅ ✅ | `UserStore.canViewStaffWarnings` |
| Rows | `operativeClashGroups`, `managerClashGroups`, `unbookedLabourRows`, `leaveCoverageRows`, `materialCutOffWarningRows`, `qualificationExpiryRows`, `withoutDismissedQualificationRows` | ✅ ✅ ➕ ➕ ➕ ✅ ➕ | `WarningsComputation` |
| Active or not | `isWarningActive`, `resolvedWarningKeys`, `approvedWarningKeys`, `warningResolutionRecords`, `parseWarningResolutionDocument`, `sharedWarningResolutionKey` | ✅ ✅ ✅ ✅ ➕ ➕ | `WarningResolutionStore` |
| Approve | `clashApprovalWrites` (→ `acceptedClashWriteFields` + `warningResolutionWriteFields`), `clashResolutionKey`, `clashPairKey` | ➕ | `WarningResolutionStore.approve` |
| Un-approve | `clashDocumentsToRemove` | ➕ | `WarningResolutionStore.unapprove` |
| Dismiss | `warningResolutionWriteFields({ status: 'dismissed' })` | ➕ | `WarningResolutionStore.dismiss` |
| Qualification dismiss key | `qualificationDismissKey` | ➕ | `dismissExpiredQualification` |
| Remove a clash booking | `canDeleteBooking`, `bookingRemoveAction` and the wave 3 delete | ➕ (w3) | `clashEntryRemovable` |
| Admins told | `companyActivityRecipients`; words and id ⛔ | ➕ | `notifyWarningRemoved` → **P63** |
| Sort | `sortWarningsByDate`, `parseWarningsSortDirection` | ✅ ➕ | `WarningsSortPreference` |

**Writes:** `warningResolutions/{key}` set with `resolvedAt` (timestamp) and metadata; `acceptedBookingClashes/{pairKey}` set with metadata; deletes for un-approve (one batch); `dismissedWarnings/{key}` set (fields ⛔ P64); inbox rows to admins (P63).
**Gaps:** P62 (`resolvedAt`), P63 (dismiss notice), P64 (card words, grouping, day dismiss, qualification dismiss document, clash-delete dismissal), P71 (offline id). Known issue #23 shrinks once P64 lands.
**Risks:** a dismissal is permanent for the whole company ("Dismissed warnings do not reappear"), and only an admin can delete the record. Android copies the confirmation sheet word for word. [Certain] iOS groups an unbooked day by the organisation's day (`businessCalendar`); the grouping is Swift, so P64 moves it into the rulebook.

### A42 — Tasks: new, edit, start, complete, reopen, delete, checklist, files

**iPhone** (`ProjectDetailView.swift` AddProjectTaskView / EditProjectTaskView / TaskCompletionPopupView / CompletedTaskDetailView, `TasksDetailView.swift`, `ProjectTaskStore.swift`): New task (title, description, checklist, Myself / Manager / Operatives picker, priority, due date, photos and one file); Edit (status To do / In progress, checklist with notes, people); Start / Complete / Reopen; the complete popup (checklist ticks, proof-of-work photos with a time stamp burned in, notes, Save progress); Delete (admins); filters and sort sheets.
**Offline:** no `OFFLINE_ACTIONS` id. iOS saves through `writeOperationsDocument`, which first reads the task **from the server** (`getDocument(source: .server)`, `FirebaseBackend.swift:10911`), so in practice a save fails offline. [Likely] Android: online only.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Who may do what | `taskAccess`, `taskActions`, `taskActionStatus`, `taskCompleteStep`, `taskEditStatus` | ✅ ➕ ➕ ✅ ➕ | `TaskRulebook.access`, `.actions` |
| Form | `taskFormErrors`, `TASK_FIELD_LIMITS`, `TASK_COPY` / `taskCopyText`, `TASK_PRIORITY_OPTIONS`, `TASK_EDIT_STATUS_OPTIONS` | ➕ | `TaskRulebook.copy` |
| People picker | `taskAssigneeCandidates`, `toggleTaskPerson`, `isTaskPersonSelected`, `taskAssigneeDisplay` | ➕ ➕ ➕ ✅ | `TaskPeopleRulebook` |
| Checklist | `taskToggleChecklistItem`, `taskChecklistAfterEdit`, `taskItemTicked` | ➕ ➕ ✅ | same |
| Files | `taskAttachmentCheck`, `taskAttachmentSources`, `TASK_ATTACHMENT_RULES`, `TASK_ATTACHMENT_HELP`, `taskUploadProgressText`, `uploadAllowed`, `storedFileObjectName` | ➕ | `StorageUploadPolicy`, `putTaskData` |
| The document | `taskFields` (shape), `taskWriteFields(before, next)` (partial; groups written together; `createdBy*` never rewritten) | ➕ | `FirebaseBackend.saveProjectTask` |
| Status change | `taskStatusChangeFields`, `taskCompletionFields` | ➕ | same |
| Filters and sort | `filterTasks`, `parseTaskFilters`, `taskFilterOptions`, `taskActiveFilterCount`, `sortTasks`, `taskSortLabel`, `TASK_DUE_FILTERS` | ✅ ➕ | `TaskViewingRulebook` |
| Completed notice | `taskCompletedRecipients`; words and id ⛔ | ➕ | `notifyTaskCompleted` → **P63** |
| Created notice | ⛔ recipients, words and id | — | `notifyTaskCreated` (matches operatives by email in Swift) → **P63** |
| Upload path | ⛔ | — | `uploadTaskImage` / `uploadTaskFile` → **P66** |

**Writes:** `organizations/{orgId}/tasks/{id}` create (`createdByUserId` = you) or partial update, with metadata; delete (admin). Storage objects under `organizations/{orgId}/tasks/{taskId}/…`.
**Gaps:** P62 (`dueDate`, `completedAt`, `createdAt` are passed through as the app gives them; iOS writes Timestamps), P63, P66 (path, image limits, watermark). The 500-tasks limit is morning item 30. Known issue #18 (one tasks listener per page) is fixed in this slice.
**Risks:** a task with a number in `dueDate` sorts and filters wrongly on every app [Certain, same cause as P51]; a non-manager's update with any key outside the allowed list is refused (tests cover each action as an operative).

### A43 — Deadlines: new, edit, progress, reschedule, complete, reopen, attach file or site audit, timeline

**iPhone** (`DLScreens.swift`, `ProjectDeadlinesView.swift`, `FirebaseBackend.saveDeadlineChanges` :13220): every change rewrites the job's `settings/deadlines_{kind}_{KEY}` **items array** in one transaction. The merge (`mergeDeadlineItemMaps`) refuses an item changed or deleted on another device ("Not saved — changed or deleted on another device: …"). Each item map (`deadlineMap`) and each history entry are built in Swift. New assignees are written to `settings/deadlineAssignments` (`deadlineAssignmentWriteFields`, field-path update, the phone's time as `updatedAt`) and told ("Deadline assigned"). Files upload through the H&S upload (category `deadlines`). The timeline and reminders are Swift.
**Offline:** online only (`deadlines.save` is not in the table; iOS `UnlistedOfflineAction.saveDeadlines`). Manage rights are `!isOperativeMode()` in Swift.
**Web:** the same rules live in web **app code**, `lib/deadlines/codec.ts` (`serializeDeadline`, `serializeDeadlineChange`) and `lib/deadlines/logic.ts` (`rescheduleDeadline`, `dependents`, `timelineItems`, `sortDeadlines`, `groupDeadlines`, `historyLine`…), not in `lib/canonical`. [Certain]

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Read and show | `parseDeadlineDocument`, `parseDeadlineItem`, `deadlineDisplay`, `deadlineTabCounts`, `deadlineDayText` | ✅ ➕ ✅ ✅ ✅ | `DLModels` |
| Reschedule reason | `DEADLINE_RESCHEDULE_REASONS`, `deadlineRescheduleReasonError`, `deadlineRescheduleReasonText`, `deadlineMovedNote` | ➕ | same |
| Where | `deadlineLocationWriteFields`, `deadlineFloorGroup` | ➕ | same |
| Reopen | `deadlineReopenFields`, `DEADLINE_REOPEN_LABEL` | ➕ | same |
| Assignees | `deadlineAssignmentWriteFields`, `deadlineAssignedRecipients` | ➕ | `writeDeadlineAssignments`, `notifyDeadlineAssigned` |
| Item, history, merge, timeline, knock-on, manage gate, file path | ⛔ | — | **P67** (+ P21 for operatives) |
| Assigned notice words and id | ⛔ | — | **P63** |

**Writes (once P67 lands):** `settings/deadlines_{kind}_{KEY}` in a transaction (read, rulebook merge, write `items` + `updatedAt: server time`); `settings/deadlineAssignments` field-path update; inbox rows.
**Gaps:** P67, P21, P62, P63, P70 (reminders). **Android leaves deadlines read only until P67.** [Certain]
**Risks:** the highest in wave 4. The whole programme is one array that any member may write (rules above). A Kotlin merge would be a second calculator, and a wrong one silently deletes other people's deadlines. [Certain]

### A48 — Materials: add, edit, delete a line

**iPhone** (`MaterialsAddWithCatalogueSheet.swift`, `MaterialOfflineService`): search the catalogue and past lines, custom item details, order unit and "What's in one", date needed, notes; a duplicate-of-catalogue alert ("Add anyway"); create as draft; edit stamps `editedBy*`; delete from the context menu; admins and the job's managers told ("Material added").
**Offline:** online only (`materials.save_line`, `materials.delete_line` not in the table).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Search and suggestions | `rankMaterialRecords`, `catalogueRecordFromItem`, `materialBrandText`, `materialSizeText` | ✅ | same |
| Quantity | `MATERIAL_ORDER_UNITS`, `MATERIAL_ORDER_UNIT_DETAILS`, `materialQuantityError`, `materialContentError`, `materialQuantityModel`, `normalizeMaterialContentMeasure` | ➕ (details ✅) | `MaterialQuantityDraft` |
| The line | `materialLineFields` (shape; `date` as ms of the organisation day), `materialLineWriteFields(before, next)`, `materialBrandStored` | ➕ | `MaterialOfflineService.save` |
| Who may edit or delete | ⛔ (`materialCanBeManagedByCurrentUser`: own line by uid, else by name or email, in Swift) | — | **P68** |
| Duplicate of a catalogue item | ⛔ (`MaterialCatalogDuplicateDetection`) | — | **P68** |
| Told | `materialOrderRecipients`; words and id ⛔ | ➕ | `notifyMaterialAdded` → **P63** |

**Writes:** `organizations/{orgId}/materials/{id}` create (`addedByUserId` = you) or partial update, metadata; delete.
**Gaps:** P62 (`date`), P63, P68. **Risk:** a number in `date` hides the line from date-ordered reads [Likely]; Android's own Materials reader uses `dayKey` (known issue #24 page) but iOS and web may order by `date`.

### A49 — Send list (quote or order email) and WhatsApp

**iPhone** (`MaterialsSendListSheet.swift`, `MaterialRequestEmailClient.swift`, `MaterialsWhatsAppSheet.swift`): pick lines and wholesaler contacts plus up to 3 one-off addresses; delivery day and time (orders); plain text toggle; checks in order (`canSendMaterialOrders`, `materialOrderRecipientCheck`, one wholesaler per order, resend review); POST to web's `sendEmail` function (template `material_request`, `requestId` for dedupe, 409 "still sending", time-out "may already have been sent…"); then the lines' status and a `materialSendRecords` document; the confirmation screen. WhatsApp: rows from `materialWhatsAppRows`, Copy message, Open WhatsApp; writes nothing.
**Offline:** online only (`materials.send_request`).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Gate | `canSendMaterialOrders` | ➕ | same |
| Recipients | `materialOrderRecipientCheck`, `MATERIAL_ORDER_TYPED_RECIPIENTS_MAX` / `_MESSAGE`, `materialRequestSafeSenderNotice` | ➕ | same |
| Delivery | `defaultMaterialDeliveryRequiredAt`, `materialDeliveryInstant`, `formatMaterialDeliveryRequired` (needs a JS `Date`, #24 / item 39), `materialOrderIncludesDeliveryRequired` | ➕ ➕ ➕ ✅ | `MaterialRequiredDeliveryEditor` |
| Email envelope | `materialRequestEmailEnvelope`, `materialRequestEmailSubject` | ➕ | `MaterialRequestEmailBuilder` |
| After sending | `materialSendStatusWriteFields`, `materialSendRecordCreateFields`, `materialSendLineText`, `materialContactPath`, `materialContactCreateFields` | ➕ (line text ✅) | `sendMaterialRequest` |
| Request body, request id, reading the answer, one-wholesaler rule, resend review | ⛔ | — | **P69** |
| WhatsApp | `materialWhatsAppRows`, `MATERIAL_WHATSAPP_ITEM_LIMIT` | ➕ | `MaterialWhatsAppRulebook` |

**Server:** `sendEmail` Cloud Function (web `functions/email`, documented in web `docs/EMAIL_FUNCTION.md`): ID token, optional App Check header, membership and level checks, template rendering, 60 messages an hour per person. Already deployed for iOS; Android deploys nothing. [Certain]
**Writes:** `materials/{id}` status updates (staff), `materialSendRecords/{id}` create, `materialContacts/{emailKey}` with `firstSentAt: server time`.
**Gaps:** P62 (`sentAt`), P69. WhatsApp needs nothing. [Certain]
**Risks:** real emails to real suppliers; a double tap or a retry must reuse the same `requestId`; a time-out after the email went must not say "not sent". Tests use a test wholesaler pointing at the owner's own mailbox only (Q16).

### A50 — Material catalogue: editor, detail Remove, spreadsheet upload and download

**iPhone** (`MaterialsCatalogueFlow.swift`, `MaterialCatalogStore`, `MaterialCatalogCSV`): New / Edit item, duplicate check on create, Remove; download the catalogue or a blank template as a CSV (share sheet); upload to update, or "Replace entire catalogue?"; row errors ("Import the other rows"); result counts.
**Offline:** online only (no id). **Who:** `canManageMaterialCatalogue`, never in operative mode; the rules allow admins only.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Gate | `canManageMaterialCatalogue` | ✅ | `UserStore.canManageMaterialCatalogue` |
| Item | `materialCatalogueItemFields`, `materialCatalogueItemWriteFields` | ➕ | `store.save(mode:)` |
| CSV | `materialCatalogueCsvExport`, `materialCatalogueCsvCell`, `parseMaterialCatalogueCsv`, `materialCatalogueCsvFileError`, `materialCatalogueCsvTextError`, `MATERIAL_CATALOGUE_CSV_*` | ➕ | `MaterialCatalogCSV` |
| Bulk writes | `materialCatalogueWrites({ stored, next, mode })` | ➕ | `store.importCSV` |
| Duplicate on create | ⛔ | — | **P68** |

**Writes:** `materialCatalogue/{id}` creates, partial updates and deletes, metadata, in batches of at most 500 operations.
**Risks:** "Replace entire catalogue" deletes up to 5,000 items in several batches; if one batch fails, the catalogue is half replaced. [Likely] Android shows the counts written so far and offers "Try again", which `materialCatalogueWrites` makes safe (it compares with what is stored). Whether the rulebook's `canManageMaterialCatalogue` and the rules' admins-only agree for managers is checked in the emulator test. [Guessing]

### A51 — Wholesalers: editor and delete

**iPhone** (`WholesalersRevampViews.swift` WholesalerEditorSheet, `FirebaseBackend.saveWholesaler` :10930): name, trade, address, account number, contacts with one primary; save needs a name and one contact with name and email; delete with "This cannot be undone." The WhatsApp sheet's "Save mobile to this contact" uses the same save.
**Offline:** no gate on iOS; the save reads from the server first, so it fails offline. [Likely] Android: online only.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Read | `parseWholesalerDocument` | ✅ | same |
| Write | `wholesalerWriteFields(before, next)` (contacts and primary together), `wholesalerContactId` | ➕ | `writeOperationsDocument(writeFields: "wholesalerWriteFields")` |
| The document shape | ⛔ (`wholesalerPayload`: contact rows laid over stored rows, blanks dropped, primary chosen) | — | **P68** |

**Writes:** `wholesalers/{id}` create or partial update, metadata; delete. **Gaps:** P68.

### A62 — Annual leave decisions (Team "Waiting for you", and the Tasks hub card)

**iPhone** (`HolidayView.swift`, `HolidayStore.swift`, `TasksDetailView.swift` HolidayApprovalTaskCard): Approve / Decline (optional reason) a request; Approve Cancellation (deletes the leave, sends a `leave_cancelled` email and a notice) / Keep Booking (clears the request fields). Every decision tells the requester and the person's other line managers.
**Offline:** online only (`approvals.annual_leave`).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| What waits, who decides | `leaveDecisionQueue`, `canDecideLeave`, `leaveDecisionRequester` | ✅ ➕ ➕ | `AnnualLeaveApproval` |
| Approve / Decline | `holidayDecisionWriteFields`, `parseHolidayDecisionNote` | ➕ | `FirebaseBackend.decideHolidayBooking` |
| Approve cancellation | plain delete of `holidayBookings/{id}` | — | `HolidayStore.deleteBooking` |
| Keep booking | ⛔ (Swift `changedFields`: `cancellationRequestedAt` and `…ByUserId` to null) | — | `refuseCancellation` → **P65** |
| Who is told | `holidayDecisionRecipients`, `lineManagerPeerRecipients`, `lineManagerPeerNoticeKey`; words and ids ⛔ | ➕ | `notifyHolidayRequestDecisionToUser`, `notifyAnnualLeaveCancelledByManager`, `notifyAnnualLeaveCancellationRefused`, `notifyAnnualLeavePeerManagers` → **P63** |
| Cancellation email | `sendEmail` template `leave_cancelled`, `data.dateText` ⛔ | — | **P65** |

**Writes:** `holidayBookings/{id}` partial update `{ status, approvedByUserId, decisionNote, approvedAt: server time }` + metadata (iOS adds `approvedAt`, P62); delete; inbox rows.
**Gaps:** P62, P63, P65; P20 for the card's missing lines (#14, #46).
**Risks:** Approve Cancellation deletes leave; the confirmation is copied. A refused decision (another approver acted first) shows the refusal and re-reads. [Likely]

### A63 — A person's leave calendar: adjust, book, change, remove, decide

**iPhone** (`OperativeAnnualLeaveViews.swift`, `AnnualLeaveAdjustmentViews.swift`): the adjustment form (Add / Take off in half days, reason, "Remaining becomes…"); the day panel: book Full / AM / PM for the person (approved; a ghost person's leave saved with no notice, `ghostLeaveBooking`), change an approved day's slot, remove a day, approve / reject a pending day.
**Offline:** online only (no id; the adjustment button is disabled offline on iOS).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Gates | `canDecideLeave`, `canAdjustAnnualLeave`, `canViewAnnualLeaveAdjustments`, `canBookLeaveFor`, `ghostLeaveBooking`, `hasAnnualLeaveAllowance` | ➕ (view ✅) | `OperativeAnnualLeaveCalendarView` |
| Adjustment | `annualLeaveAdjustmentValidationError`, `annualLeaveAdjustmentCreateFields`, `ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION`, `ANNUAL_LEAVE_ADJUSTMENT_NOTE`, `annualLeaveBalance` | ➕ (balance ✅) | `addAnnualLeaveAdjustment` |
| Adjustment notice | `annualLeaveAdjustedRecipients`, `annualLeaveAdjustedNoticeText`, `ANNUAL_LEAVE_ADJUSTED_NOTICE_TYPE`; row id ⛔ | ➕ | `notifyAnnualLeaveAdjusted` → id **P55** |
| Book for the person | `holidayRequestWriteFields` (approved) | ➕ (w3) | `createRequests` — **waits on P51** |
| Change a slot | ⛔ | — | `saveBooking` / `changedFields` → **P57** (own) and **P65** (approver) |
| Remove a day | plain delete | — | `deleteBooking` |
| Booked / changed / removed notices | ⛔ words (iOS: dates in the phone's format; web: the company's zone — owner question, company zone or phone format) and ids | — | `notifyAnnualLeaveBookingConfirmation` → **P63** |

**Writes:** `annualLeaveAdjustments/{newId}` create `{ userId, days, reason, yearKey, createdBy, createdAt: server time }` + metadata; `holidayBookings` create / update / delete; inbox rows.
**Gaps:** P51, P55, P57, P62, P63, P65; P20 / P29 / P50 for display (#28, #46).

### A77 — Local reminders on the phone

**iPhone:**
- **Material cut-off** (`LocalNotificationService.scheduleDailyMaterialCutOffReminder`, `NotificationService.performDailyMaterialCutOffReminderRefresh` :188): repeating weekday alerts at the organisation's cut-off clock; for admins and managers not in operative mode (role test in Swift); title and body "Material order cut off". The trigger has **no time zone**, so it fires at the clock in the **phone's** zone. [Certain]
- **Qualification expiry** (`NotificationService.scheduleQualificationExpiryReminders` :400): 3 months, 1 month, 1 week and 1 day before, 09:00 in the organisation's zone; the operative for their own, each line manager for their reports; words and ids in Swift.
- **Deadlines** (`DeadlineLocalNotifications`, `WorkAccess.swift` :340): reminder N days before and on the due morning at 08:00 in the organisation's zone, for open deadlines assigned to you; also written as future inbox rows (`syncDeadlineInboxNotifications`); words in Swift.
- **Timesheet submission:** an inbox row only (`dueTimesheetSubmissionNotices`, `timesheetSubmissionNoticeCopy`, `timesheetSubmissionNoticeDedupKey`), written once the switches and the person's pay record have answered; the push comes from the server.
**Offline:** local alerts fire offline; nothing is written offline.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Cut-off clock | `parseMaterialCutOff`, `resolveMaterialCutOffClock`, `formatMaterialCutOffClock` | ➕ ✅ ✅ | `OrgMaterialCutOff.resolve` |
| Qualification inputs | `operativeRowsForPerson`, `personQualifications`, `lineManagerIds` | ✅ ✅ ➕ | same |
| Toggle allows it | `notificationPreferenceAllowsDelivery`, `notificationPreferenceKeyForType` | ➕ | `deliveryAllowed` |
| Timesheet row | `dueTimesheetSubmissionNotices`, `timesheetSubmissionNoticeCopy`, `timesheetSubmissionNoticeDedupKey`, `notificationCreateFields`, `isScheduledNotificationType` | ➕ (create w3) | `performTimesheetSubmissionReminderRefresh` |
| Which reminders, when (instants), words, ids, who | ⛔ | — | **P70** |
| Deadline rows' fire times and words | ⛔ | — | **P70** |

**Android platform:** `AlarmManager` (or WorkManager) one-shots at the instants the rulebook gives, rebuilt after reboot, app update and time-zone change; Android 13+ notification permission is already asked (wave 1). Exact timing needs the "Alarms & reminders" permission on Android 14+ (Q17). Android never computes a fire time from the phone's zone (`check-no-device-zone.sh`).
**Gaps:** P70 for the three local kinds; P55 (`notificationDocumentId`) and P41 (push token) for the timesheet reminder to reach Android phones.

---

## Swift-only and web-app-only logic found (gaps → proposals P62–P71)

- **P62 — Firestore-ready dates and server time in the wave 4 builders** (the P51 convention, extended). Today the app adds or converts: `taskFields` passes `dueDate`, `completedAt`, `createdAt` through as given (iOS writes Timestamps); `taskCompletionFields` uses `input.now`; `materialLineFields.date` is milliseconds; `materialSendRecordCreateFields` passes `sentAt`, `materialsDate` and `deliveryRequiredAt` through (iOS `materialSendRecordPayload` turns all three into Timestamps); `warningResolutionWriteFields` has no `resolvedAt` (rules: must be a timestamp; iOS writes the phone's time); `holidayDecisionWriteFields` has no `approvedAt` (iOS adds server time); `annualLeaveAdjustmentCreateFields` and `fileReportWriteFields` have no `createdAt` (rules: `== request.time`); `deadlineAssignmentWriteFields` has no `updatedAt` (iOS writes the phone's time). Proposal: each answer lists `serverTimestampFields` (the key `materialContactCreateFields` already returns) and `timestampFields` (a new key). Server time or the phone's time where iOS uses the phone's is an owner question (web prompt, owner question 1). Blocks tasks, material lines and send records; the server-time-only ones can go ahead if the owner agrees (Q13).
- **P63 — Inbox notice words and row ids for wave 4.** Swift in `Core/NotificationService.swift`: "Warning dismissed by {name}" with the type label (:956); "New Task Assigned" (:1019; its recipients are matched by email in Swift, operatives to operative-mode accounts and managers to non-operative-mode accounts; no rulebook recipients function); "Task Completed" (:982, recipients are rulebook); "Deadline assigned" (:1083); "Annual Leave Approved / Declined" (:1262); "Annual Leave Cancelled" (:1300); "Annual Leave Kept" (:1347); "Annual Leave Booking Confirmation" (:1382, dates with the **phone's** locale and zone); "Material added" (:855); the line-manager peer notices (`notifyLineManagerPeerAction` :1467, and `notifyAnnualLeavePeerManagers` in `Views/AnnualLeaveDashboardUI.swift` :517). Web has its own copies in app code: `lib/notifications/taskNotices.ts`, `lib/annualLeave/notifyHolidayRequestDecision.ts`, `lib/warnings/warningDismissRequest.ts`, `lib/materials/materialOrderRecipientsInput.ts`, `lib/deadlines/notify.ts`. Proposal: one `…Notice(input) → { type, title, message, relatedId, dedupeKey }` per type in the organisation's zone, plus `taskCreatedRecipients`, and the row id from P55's `notificationDocumentId(dedupeKey)`. Owner questions (web and iOS differ): who gets "New Task Assigned"; the Booking Confirmation's date format and zone; the `relatedId` of "Warning dismissed by…" (iOS none, web the card's first key).
- **P64 — Warnings actions and cards.** (a) Card words and severity per type (the parity list's D2 texts; #23). (b) One unbooked card per organisation day and "Dismiss clears every unbooked row on that day" (`warningsToDismiss`, which groups by the organisation's day in Swift). (c) `qualificationDismissWriteFields({ operativeId, qualificationId, expiryDayKey, dismissedByUserId })` for `dismissedWarnings/{key}` (`kind`, `dismissKey`, …, `dismissedAt: server time`); Swift on iOS (`dismissExpiredQualification` :9353) and app code on web (`lib/warnings/dismissedWarningStorage.ts`). (d) Whether removing a booking from a clash card should also write a permanent dismissal (iOS does, `removeOperativeBooking` :1255; Q15). (e) The dismissal batch for a clash cluster as one rulebook answer (`dismissResolutionKeys`, Swift). Overlaps morning item 33 (`formatMissingHours`) only for the leave card's hours text.
- **P65 — Approver leave changes.** `holidayCancellationRefusalWriteFields(record)` (Keep Booking: both request fields to null); the approver's slot change on someone's approved day (iOS `saveBooking` / `changedFields`, the approver path of P57's builder) and its allowance check; the `leave_cancelled` email's `dateText`: iOS `AnnualLeaveNoticeText.decisionDateText` and web `annualLeaveDecisionDateText` already give the same en_GB text in the organisation's zone, so it moves into the rulebook unchanged.
- **P66 — Task files.** `taskAttachmentStoragePath(orgId, taskId, kind, objectName)`: web writes `tasks/{taskId}/{file}`, iOS `tasks/{taskId}/files|images/{file}` (`storage.rules` :293), which layout new uploads use is an owner question; the too-big photo message (iOS "Image is too large. It must be 10 MB or smaller.", JPEG quality 0.8, versus the rulebook's `taskAttachmentCheck` "{name} is {size}. The limit is 10 MB.") is an owner question; and the proof-of-work watermark text ("dd MMM yyyy HH:mm:ss", the phone's clock and zone) as a rulebook text, company zone or phone time being an owner question (Q18). The HEIC-to-JPEG rule is not asked for: it is already in the rulebook (1.91.0 §34, `TASK_ATTACHMENT_RULES.accepted[].storeAs`).
- **P67 — Deadlines into the rulebook.** Move web `lib/deadlines/codec.ts` and `logic.ts` into `lib/canonical`: `deadlineItemFields` (`serializeDeadline`), `deadlineChangeFields` (`serializeDeadlineChange`), `rescheduleDeadline`, `deadlineListMerge({ stored, base, next, ownIds })` → `{ items, notApplied, changed }`, knock-on `dependents`, the timeline (`timelineItems`, `timelineWindowStart`, `offsetDays`), sort / group / filter options, `historyLine`, `canManageDeadlines(viewer, job)` (iOS: not operative mode), and the deadline file's storage path. The merge rules differ: web `mergeDeadlinesFirstWriterWins` lets the other device win except for this save's own deadlines and brings back a deadline deleted elsewhere; iOS `mergeDeadlineItemMaps` refuses an item changed elsewhere and keeps deletions both ways. That is the owner's decision. Sent as its own web prompt (PART A2 of `WEB_PROMPT_P62_P71.md`). P21 (morning item 37) stays for the operative filter and the created date.
- **P68 — Materials and wholesaler documents.** `wholesalerFields(input, storedContacts)` (iOS `wholesalerPayload`: blank contacts dropped, primary chosen, stored contact rows kept); `materialCatalogueDuplicate(name, code, catalogue)` (iOS `MaterialCatalogDuplicateDetection`, used on line create and catalogue create); `canManageMaterialLine(viewer, line)` (iOS `materialCanBeManagedByCurrentUser`: own line by uid, else name or email, in Swift; the rules use `addedByNamesUser`).
- **P69 — Material request send.** `materialRequestEmailPayload(...)` → `{ template, to, data, requestId }` per `docs/EMAIL_FUNCTION.md` (the `materials[]` rows with `lengthDisplay`, `deliveryRequiredAt` ISO, `senderPhone`, `fromCaller`, `ccCaller`, `jobId`). Web sends `web_rendered_batch` through `/api/materials/send-request-email`, so the payload export is for iOS and Android. The request-id rule (iOS `MaterialRequestRetryIds`, `contentSignature`); `materialRequestSendOutcome({ status, body, timedOut })` (sent / deduped / still sending / unconfirmed / refused, with iOS's words); "Orders can only go to one wholesaler at a time."; the resend review sections (already quoted / already ordered / new).
- **P70 — Local reminder plans.** `materialCutOffReminderPlan({ cutOff, viewer, preferences, now, timeZone })`, `qualificationExpiryReminderPlan({ viewer, people, rows, now, timeZone })`, `deadlineReminderPlan({ deadlines, viewer, now, timeZone })` → `[{ id, fireAtIso, title, body, deepLink }]` for the next N days, with who gets them (iOS role test for the cut-off, own versus line-manager audience) and the timesheet reminder's "ready to write" test (iOS waits for the switches and the pay record). Whether the cut-off reminder uses the organisation's zone or the phone's (iOS today: the phone's, its trigger has no time zone) is an owner question, not decided here.
- **P71 — Offline ids for wave 4.** List the wave 4 actions in `OFFLINE_ACTIONS` as `onlineOnly` so every app uses the same ids: iOS already names `materials.save_line`, `materials.delete_line`, `materials.send_request`, `deadlines.save` in Swift (`UnlistedOfflineAction`, which also has `variations.renumber` and `health_safety.sign_toolbox_talk`, not part of wave 4); add `warnings.dismiss` (iOS does not gate it today, while `view.warnings` is read only offline; online only or queued is an owner question), `tasks.save`, `catalogue.save`, `wholesalers.save`, `annual_leave.adjust`, `files.report`.

## Dependencies

- **On wave 3:** the create, transaction and batch writer (slice 2, #47, plus the batch added in wave 4 slice 1); `notificationCreateFields` (slice 2); booking delete and `canDeleteBooking` (slice 3) for the clash-row trash; `holidayRequestWriteFields` and P51 (slice 4) for booking leave for someone; Book labour (slice 6) for the warning cards' booking buttons. The outbox is **not** needed: nothing in wave 4 is queued. [Certain]
- **On web proposals already sent:** P51 (creates with dates), P55 (`notificationDocumentId`), P57 (slot change), P41 (push tokens), P20, P21, P24, P27.
- **On server-side services (Android deploys nothing):** `sendEmail` Cloud Function (templates `material_request`, `leave_cancelled`), already live for iOS; the push function that sends inbox rows (Android receives them only after P41); Firebase Storage rules for task and deadline files (already allow both layouts). App Check: `sendEmail` checks the header when sent and allows its absence today; Android sends the same debug token it uses for Firestore. [Certain]

## Risks

- **Permanent dismissals.** [Certain] A dismissed warning never comes back for anyone. The sheet is copied word for word; tests assert one write per key and none for "Keep warning".
- **Deadlines overwrite.** [Certain] Covered by waiting for P67 and writing only in a transaction with the rulebook's merge.
- **Real emails.** [Certain] Covered by Q16 (test wholesaler only), the request id reused on retry, and the "may already have been sent" outcome instead of "failed".
- **Catalogue replace.** [Likely] Batches of 500; progress and a safe "Try again".
- **Wrong date types.** [Certain] Any builder in P62's list waits; the create guard from #47 refuses them until then.
- **Rules refusing Android writes.** [Certain] `fileReports` refuses metadata; `warningResolutions` refuses a missing or non-timestamp `resolvedAt`; `annualLeaveAdjustments` and `fileReports` refuse a client time for `createdAt`; `materialCatalogue` is admins only. Each is an emulator test against web's real rules (owner answer Q7) before the test organisation.
- **Reminders late or missing.** [Likely] Doze and battery savers delay inexact alarms; alarms are lost at reboot unless rebuilt. Rebuilt on boot, update and zone change; Q17 decides exact alarms.
- **Uploads.** [Likely] Large photos on a slow connection; the stall-and-retry rule (`TASK_ATTACHMENT_RULES.upload`) is copied from the rulebook; Storage rules and App Check decide access.
- **Notices missing.** [Certain] An action that tells someone does not ship before its P63 words (Q14), so nobody misses a notice because they were dealt with on Android.

## The slices (one branch and PR each, in this order)

Each slice: independent review, fast tests (`./gradlew testDebugUnitTest`), the emulator tests listed, green CI, then merge. Each PR carries the 4-factor table below it.

### Slice 1 — viewers, Report this file, batch writer (A24) — **no web wait** (Q13)

- Document viewer (PDF with `PdfRenderer`, images, Share, the loading and failure words); attachment viewer (https only via `safeExternalUrl`, temporary file deleted on close); Report sheet on every stored file row that has a Storage path.
- Writer: `batch { set / update / delete }` with the same wait, Pending sync and refusal reading; Storage upload helper (used from slice 5).
- Wrappers ➕: `storedFileKind`, `fileReportStoragePath`, `fileReportWriteFields`, `fileReportCollectionPath`, `fileReportReasonCopy`, `isFileReportSurface`, the `FILE_REPORT_*` constants.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P62 proposed) | No change | Open files in the app, report a file | `safeExternalUrl`, `fileReportWriteFields`, `fileReportStoragePath` |

### Slice 2 — Warnings: approve, un-approve, remove a clash booking (A34 part) — **after wave 3 slice 3**

- Approve for weekly report and Un-approve (online only, staff only, the iOS messages); the trash on a clash row (delete through wave 3, plus the dismissal only if Q15 says so); sort Oldest / Newest.
- Unbooked, leave, materials and qualification rows listed plainly from the rulebook (no Dismiss yet), as far as P64 (a) allows.
- Wrappers ➕: `clashApprovalWrites`, `acceptedClashWriteFields`, `warningResolutionWriteFields`, `clashResolutionKey`, `clashPairKey`, `clashDocumentsToRemove`, `parseWarningResolutionDocument`, `sharedWarningResolutionKey`, `unbookedLabourRows`, `leaveCoverageRows`, `materialCutOffWarningRows`, `withoutDismissedQualificationRows`, `parseWarningsSortDirection`.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P64 proposed) | No change | Approve and un-approve clashes | `clashApprovalWrites`, `clashDocumentsToRemove`, `isWarningActive` |

### Slice 3 — Material catalogue and wholesalers (A50, A51) — catalogue **no web wait**; wholesaler editor **after P68**

- Catalogue editor, detail Remove, CSV download (share sheet) and upload (update or replace), row errors, progress, result counts; admins only. Duplicate check on create after P68 (until then the alert is not shown; Q13 asks).
- Wholesaler editor and delete after P68.
- Wrappers ➕: `materialCatalogueItemFields`, `materialCatalogueItemWriteFields`, `materialCatalogueWrites`, `materialCatalogueCsvExport`, `materialCatalogueCsvCell`, `parseMaterialCatalogueCsv`, `materialCatalogueCsvFileError`, `materialCatalogueCsvTextError`, `materialQuantityError`, `materialContentError`, `wholesalerWriteFields`, `wholesalerContactId`, plus P68.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P68 | Switch to P68 when synced | Edit the catalogue and wholesalers | `materialCatalogueWrites`, `parseMaterialCatalogueCsv`, `wholesalerWriteFields` |

### Slice 4 — Leave decisions (A62, Tasks hub card) — **after P62, P63, P65**

- Approve, Decline with reason, Approve Cancellation (delete + `leave_cancelled` email + notice), Keep Booking; peer line managers told; the Tasks hub's approvals card.
- Wrappers ➕: `canDecideLeave`, `leaveDecisionRequester`, `holidayDecisionWriteFields`, `parseHolidayDecisionNote`, `holidayDecisionRecipients`, `lineManagerPeerRecipients`, `lineManagerPeerNoticeKey`, plus P63 / P65.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P62, P63, P65 | Switch to the new exports when synced | Decide leave requests | `holidayDecisionWriteFields`, `canDecideLeave`, `leaveDecisionQueue` |

### Slice 5 — Tasks (A42) — **after P62, P63, P66**

- New task, Edit, Start / Complete / Reopen, complete popup with checklist, proof-of-work photos and notes, Delete (admins), filters and sort sheets, uploads with progress and stall retry; one tasks listener per session (#18).
- Wrappers ➕: the task rows of the A42 table, plus P62 / P63 / P66.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P62, P63, P66 | Switch to the new exports when synced | Create and work tasks | `taskFields`, `taskWriteFields`, `taskStatusChangeFields`, `taskAccess` |

### Slice 6 — Person leave calendar (A63) — adjustments **after P55, P62**; booking **after P51, P57, P63, P65**

- Adjustment form and its notice first; then the day panel (book for the person, change slot, remove, approve / reject).
- Wrappers ➕: `canAdjustAnnualLeave`, `canBookLeaveFor`, `ghostLeaveBooking`, `hasAnnualLeaveAllowance`, `annualLeaveAdjustmentValidationError`, `annualLeaveAdjustmentCreateFields`, `annualLeaveAdjustedRecipients`, `annualLeaveAdjustedNoticeText`.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P51, P55, P57, P62, P63, P65 | Switch when synced | Adjust and book someone's leave | `annualLeaveAdjustmentCreateFields`, `canAdjustAnnualLeave`, `holidayRequestWriteFields` |

### Slice 7 — Material lines and Send list (A48, A49) — WhatsApp **no web wait**; lines **after P62, P63, P68**; email **after P69** (and Q16)

- WhatsApp sheet first (reads only). Then Add / Edit / Delete a line with catalogue search; then the Send list, resend review, the `sendEmail` call, status and send record writes, the confirmation screen.
- Wrappers ➕: `materialWhatsAppRows`, `materialLineFields`, `materialLineWriteFields`, `materialBrandStored`, `materialOrderRecipients`, `canSendMaterialOrders`, `materialOrderRecipientCheck`, `materialRequestSafeSenderNotice`, `defaultMaterialDeliveryRequiredAt`, `materialDeliveryInstant`, `materialRequestEmailEnvelope`, `materialSendStatusWriteFields`, `materialSendRecordCreateFields`, `materialContactPath`, `materialContactCreateFields`, plus P68 / P69.
- Big enough to split into 7a (WhatsApp and lines) and 7b (email) if review asks. [Likely]

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P62, P63, P68, P69 | Switch when synced | Add materials, send quotes and orders | `materialLineWriteFields`, `materialOrderRecipientCheck`, `materialSendRecordCreateFields`, `materialWhatsAppRows` |

### Slice 8 — Warnings: dismiss and the other cards (A34 rest) — **after P62, P63, P64, P71**

- Dismiss on every card with the sheet, the clash-cluster batch, the unbooked day rule, the qualification dismissal, the admins' notice once a write is accepted; the cards' words and severity.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P62, P63, P64, P71 | Switch when synced (day key in the organisation's zone) | Dismiss warnings | `warningResolutionWriteFields`, P64 |

### Slice 9 — Deadlines (A43) — **after P67, P21, P62, P63**

- New / Edit / Progress / Reschedule / Complete / Reopen, attach a file or a site audit, knock-on list, timeline; transaction with the rulebook merge; assignees and their notice.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P67 (move `lib/deadlines` into `lib/canonical`), P21 | Switch `saveDeadlineChanges` to the rulebook merge | Manage deadlines | P67, `deadlineAssignmentWriteFields`, `deadlineRescheduleReasonError` |

### Slice 10 — Local reminders (A77) — **after P70** (timesheet rows after P55; delivery after P41)

- Reminder scheduler (one-shots at the rulebook's instants; rebuilt on start-up, boot, update, zone change, settings or toggle change, sign-out clears all); the three local kinds; the timesheet submission inbox row; Sounds & haptics stay device-only.
- (Added by wave 8 slice 6.) Each reminder is posted through `withAppIconNumber` (`ui/push/AppIconNumber.kt`), so it carries the app-icon number (`unreadNotificationBadgeCount`) like every notification the app posts itself; sign-out already clears posted notifications (known issue #81).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P70 | Switch to the plans (and the cut-off zone fix) | Phone reminders | P70, `dueTimesheetSubmissionNotices`, `notificationPreferenceAllowsDelivery` |

## Emulator tests the owner will run on the Mac (per slice)

The cloud session cannot start the emulator. One module per Gradle call:

1. `./gradlew :core:rulebook:connectedDebugAndroidTest` — every new wrapper answers from the real rulebook (all slices). You should see `BUILD SUCCESSFUL`.
2. `./gradlew :core:data:connectedDebugAndroidTest` with the Firebase emulator running web's real rules (read in place, Q7):
   - Slice 1: a file report accepted with server `createdAt` and **refused with metadata** or with a phone time; a report for another organisation's path refused; a batch that fails half-way writes nothing.
   - Slice 2: approve writes both documents and is refused for an operative; un-approve deletes every matching document; a resolution without `resolvedAt` refused.
   - Slice 3: catalogue create / update / delete accepted for an admin, **refused for a manager**; a 1,200-row replace in three batches; wholesaler save refused for an operative.
   - Slice 4: approve by the line manager accepted, by the requester refused, by an unrelated manager refused; Keep Booking clears both fields; Approve Cancellation deletes.
   - Slice 5: create as an operative accepted only with your own `createdByUserId`; an operative's title change refused, a status change accepted; delete refused for a manager; `dueDate` stored as a timestamp.
   - Slice 6: an adjustment for yourself refused; half-day steps only; a line manager's adjustment for a report accepted.
   - Slice 7: a line created by an operative with someone else's `addedByUserId` refused; status-only update by a manager accepted; send record update refused for a manager.
   - Slice 8: one dismissal per key; a qualification dismissal document accepted.
   - Slice 9: two devices edit different deadlines of one job: both kept; two edit the same one: the second gets "Not saved — changed or deleted on another device".
   - Slice 10: JVM tests only (scheduler against fake plans and a fake clock in another zone).
3. `./gradlew :app:connectedDebugAndroidTest` — the screens (Compose tests). You should see `BUILD SUCCESSFUL`.
4. Then, on your test organisation only: the same action on Android and on the iPhone, side by side, and the result checked on web. Slice 7's email only to your own test wholesaler (Q16). Slice 10 with the phone set to another time zone, to prove reminders follow the organisation's clock.

## Questions for the owner

**Owner answers (11 Dec): Q13–Q20 all as recommended** (Q13 yes, Q14 wait, Q15 match the iPhone, Q16 yes, Q17 accept the delay, Q18 yes, Q19 yes, Q20 yes). Q16's test wholesaler name is still to come.

- **Q13 — go-ahead without web.** May I build slices 1, 2 and the catalogue half of 3 now? Where web's rules demand "the time the server saved it" (`fileReports`, `warningResolutions`, adjustments), Android writes the server's time as wave 3 does for tombstones and billing details, until P62 lists those fields in the rulebook. The catalogue's duplicate warning is left out until P68. Recommended: yes.
- **Q14 — notices.** Should every action that tells someone (leave decisions, tasks, materials, dismissals, deadlines) wait for its words from web (P63), rather than ship without a notice? Recommended: wait. Otherwise a person whose leave is approved on Android is never told.
- **Q15 — removing a booking from a clash card.** On the iPhone this also marks the warning "dismissed" for good. Should Android do the same (matching the iPhone) or only remove the booking? Recommended: match the iPhone now and ask web to decide in P64 (d).
- **Q16 — test emails.** Sending a list emails real people. Please create a "Test wholesaler" on your test organisation with your own mailbox as its only contact, and tell me its name (not the address). Android sends to nothing else until you say. Recommended: yes.
- **Q17 — reminder timing.** Android 14 and later only allows on-the-minute alarms if the person switches on "Alarms & reminders" for the app. Without it a reminder can come a few minutes late. Ask for that permission, or accept a few minutes' delay? Recommended: accept the delay (no extra permission screen).
- **Q18 — photo time stamp.** The iPhone burns the phone's date and time into proof-of-work photos. Until P66 gives the words in the organisation's time, Android's photos have no stamp. OK? Recommended: yes.
- **Q19 — sending P62–P71 to web.** One web prompt for P62, P63, P65, P66, P68, P69, P64, P71, P70 (in that order), then P67 deadlines as its own web prompt, then the iOS prompt — all in `docs/reports/WEB_PROMPT_P62_P71.md`. Send after `WEB_PROMPT_P36_P59.md` PART A, `WEB_PROMPT_P60_P74.md` and `WEB_PROMPT_P76_P77.md`. Recommended: yes.
- **Q20 — deadlines read only until P67.** Recommended: yes. A merge written in Kotlin would break hard rule 3, and a wrong one deletes a job's programme for everyone.
- **Q10 (from wave 3) is still open:** the test job and operatives are also needed for slices 2, 4, 5 and 6.

⏳ Q13–Q20 answered 11 Dec (Q10 and Q16's wholesaler name still open) · Next: slice 1 Report this file, slice 2, the catalogue half of slice 3 · Your move: paste `docs/reports/WEB_PROMPT_P62_P71.md` after the three earlier prompts (Q19).
