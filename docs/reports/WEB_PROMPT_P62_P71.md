# Web and iOS prompt: Android wave 4 proposals P62–P71

Written 10 Dec 2026 from the Android chat, from the wave 4 plan (PR #50, not merged: "Swift-only and web-app-only logic found"). Checked against Android `main` (ce1448b), the packed rulebook 1.122.2, web `d0cb6ea` (also 1.122.2) and iOS `e08f711`. Neither web nor iOS has moved since the plan was written (`origin/main` is still d0cb6ea and e08f711 on 10 Dec). None of the new exports named below is in web `lib/canonical` or in Android's `canonical-manifest.json` yet; the existing ones each item builds on are named in it.

## For you (6 lines)

1. **Don't paste this yet.** Paste it only after the earlier prompts have gone in, in this order: `WEB_PROMPT_P36_P59.md` PART A, then `WEB_PROMPT_P60_P74.md`, then `WEB_PROMPT_P76_P77.md`. Also answer **Q19** first (wave 4 plan: "send P62–P71 to web in one prompt, in this order?"). Q13–Q20 are all still open. **Q14** (do actions that send a notice wait for P63's words?) decides how much of wave 4 waits on PART A.
2. Open a **web** chat in `project-planner-web` and paste **PART A**. It will stop and ask you up to nine plain questions (listed at the end of PART A). Let it finish, get its independent review, and merge it when green.
3. Then paste **PART A2** (deadlines, P67) into a web chat on its own. It is the largest piece, and splitting it lets web ship the rest first. It asks you one question.
4. Open an **iOS** chat in `project-planner-ios` and paste **PART B**. Section 1 asks you four questions first. Section 2 waits for PART A's release (and A2's for deadlines).
5. When web reports a new rulebook version, type `rulebook <VERSION> merged` in the Android chat. Android syncs it in its own "Sync rulebook <VERSION>" PR.
6. Until these ship, wave 4 slices 4–10 wait (wave 4 plan, "The slices"). Slices 1, 2 and the catalogue half of slice 3 do not wait on web (Q13).

## What was checked and left out

- **Already in the rulebook, so not asked for:** turning HEIC into JPEG for task files (`TASK_ATTACHMENT_RULES.accepted[].storeAs`, `taskAttachmentCheck().storedMime`, rulebook 1.91.0 §34), the 10 MB limit and the photo pipeline. The plan listed the HEIC rule under P66; it is dropped. `qualificationDismissKey`, `warningResolutionWriteFields`, `deadlineAssignmentWriteFields`, `holidayDecisionWriteFields`, `materialContactCreateFields` (already returns `serverTimestampFields`) exist and are extended, not replaced.
- **Plan claims corrected after reading iOS and web:**
  - P64 (b): iOS `londonDayKey` (`Views/WarningsDetailView.swift` about L675) uses `CanonicalBusinessEngine.businessCalendar`, which is set to the **organisation's** zone (`OrganizationRulebookContext.timeZone`), despite its name. The plan's "fixed London zone, wrong day for a non-UK company" risk is wrong. The grouping is still Swift, so it stays in P64.
  - P65 (c): the `leave_cancelled` email's `dateText` is **not** in the phone's format. iOS `AnnualLeaveNoticeText.decisionDateText` (`Core/Rulebook+NotificationRecipients.swift` about L364) uses en_GB "d MMM yyyy" in the organisation's zone, the same as web `annualLeaveDecisionDateText` (`lib/annualLeave/notifyHolidayRequestDecision.ts` about L73). It is app code on both, so it moves into the rulebook unchanged. The text that *is* in the phone's format is the "Annual Leave Booking Confirmation" notice (P63).
  - P63 and P64: web already writes most of these notices and the qualification dismissal **in app code** (files named in each item), and in some places differently from iOS. Those differences are owner questions, not choices for web.
  - P67: web's deadline merge (`mergeDeadlinesFirstWriterWins`) is a **different rule** from iOS's (`mergeDeadlineItemMaps`). That is PART A2's owner question.
  - P69: web does not send `material_request`. Its route `/api/materials/send-request-email` renders the email itself and sends `web_rendered_batch`. The request body export is for iOS and Android. The answer reader and the one-wholesaler rule are for all three.
- **Proposals sent earlier that wave 4 also needs:** P51 (creates with dates), P55 (`notificationDocumentId`), P57 (own slot change), P41 (push tokens), P20, P21, P24, P27. They are not repeated here.
- **The parity checklist rows for P62–P71** arrive with PR #50. They are not on Android `main` yet.

---

## PART A — paste into the web chat

```text
Task: one rulebook release with nine proposals from the Android chat's wave 4 plan (P62, P63, P65, P66, P68, P69, P64, P71, P70, in that order: P62 and P63 unblock most of it). P67 (deadlines) is a separate job (PART A2). Each item is a rule iOS decides today in Swift, or web in app code (lib/annualLeave, lib/notifications, lib/warnings, lib/materials), so Android cannot build it without a third copy.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Until these ship, Android leaves the action out (greyed, "Couldn't load the rules — try again" or not offered).
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md. If it gets too big for one review, ship it as two minor releases in the order above. Say where you split.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today. Where web already does the same thing differently, STOP and ask the owner (plain English, one question per difference). The differences already found are listed under OWNER QUESTIONS below. Do not pick an answer yourself.
- Before adding a function, search lib/canonical for one that already does it. Reuse it if so and say so. Known ones to reuse or extend: materialContactCreateFields (its serverTimestampFields shape), ghostOperatives' GhostWrite.serverTimestampFields, notificationCreateFields, notificationRelatedIdFor, companyActivityRecipients, taskCompletedRecipients, holidayDecisionRecipients, lineManagerPeerRecipients, lineManagerPeerNoticeKey, annualLeaveAdjustedNoticeText, materialOrderRecipients, deadlineAssignedRecipients, qualificationDismissKey, warningResolutionWriteFields, clashResolutionKey, TASK_ATTACHMENT_RULES / taskAttachmentCheck (HEIC → JPEG is already there: do not add it again), storedFileObjectName, uploadKindForStoragePath, wholesalerWriteFields, wholesalerContactId, materialRequestEmailEnvelope, materialSendRecordCreateFields, materialCutOff parsing (parseMaterialCutOff, resolveMaterialCutOffClock), dueTimesheetSubmissionNotices, OFFLINE_ACTIONS / offlineAvailability. P55's notificationDocumentId (WEB_PROMPT_P36_P59) gives every notice its row id. If it has not shipped yet, build P63 on it in the same release.
- Plain JSON in and out. Days YYYY-MM-DD, moments ISO-8601 UTC or epoch ms, the organisation's IANA zone (never the device's). No Intl / toLocale text: use englishText.ts.
- Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Do not merge without the owner.

ITEMS

P62 — Firestore-ready dates and server time in the wave 4 builders (the P51 convention, extended)
Today each app adds or converts the date fields itself:
- taskFields (operationsDocuments.ts about L1166) passes dueDate, completedAt and createdAt through as given; taskCompletionFields (about L1213) uses input.now. iOS writes Timestamps.
- materialLineFields (about L353) stores date as epoch ms of the organisation day and passes addedAt / editedAt through.
- materialSendRecordCreateFields (about L698) passes sentAt, materialsDate and deliveryRequiredAt through. iOS FirebaseBackend.materialSendRecordPayload (about L11562) turns all three into Timestamps in Swift.
- warningResolutionWriteFields (scheduleSources.ts about L523) has no resolvedAt. firestore.rules warningResolutions (about L2307) requires resolvedAt to be a timestamp, and iOS WarningResolutionStore adds the phone's time (Timestamp(date: Date()), about L411, L567, L602; acceptedAt about L558).
- holidayDecisionWriteFields (leaveRequests.ts about L230) has no approvedAt. iOS decideHolidayBooking adds server time.
- annualLeaveAdjustmentCreateFields (annualLeaveAdjustments.ts about L124) and fileReportWriteFields (fileReports.ts about L142) have no createdAt. The rules require createdAt == request.time (annualLeaveAdjustments about L2098; fileReports about L2324, which also allows no write metadata).
- deadlineAssignmentWriteFields (workDocumentReaders.ts about L1045) has no updatedAt. iOS writeDeadlineAssignments (FirebaseBackend.swift about L13352) writes the phone's time.
Ask: each answer says which fields are Firestore timestamps (timestampFields) and which are the server's time (serverTimestampFields), as materialContactCreateFields already does, so no app chooses a date type or a clock. OWNER QUESTION 1 decides server time or the phone's time where iOS uses the phone's.

P63 — Inbox notice words and row ids for wave 4
iOS writes these in Swift (Core/NotificationService.swift): "Warning dismissed by {name}" with the type label (notifyWarningRemoved about L956); "New Task Assigned" (notifyTaskCreated about L1019); "Task Completed" (notifyTaskCompleted about L982); "Deadline assigned" (notifyDeadlineAssigned about L1083); "Annual Leave Approved" / "Annual Leave Declined" (notifyHolidayRequestDecisionToUser about L1262); "Annual Leave Cancelled" (about L1300); "Annual Leave Kept" (about L1347); "Annual Leave Booking Confirmation" (about L1382); "Material added" (notifyMaterialAdded about L855); the line-manager peer notices (notifyLineManagerPeerAction about L1467, and notifyAnnualLeavePeerManagers in Views/AnnualLeaveDashboardUI.swift about L517).
Web has its own copies in app code: lib/notifications/taskNotices.ts (task created and completed), lib/annualLeave/notifyHolidayRequestDecision.ts (decisions, cancelled, booked for you), lib/warnings/warningDismissRequest.ts warningRemovedNotice (about L208), lib/materials/materialOrderRecipientsInput.ts materialOrderPlacedCopy, lib/deadlines/notify.ts.
Ask: one builder per notice type, e.g. warningRemovedNotice, taskCreatedNotice, taskCompletedNotice, deadlineAssignedNotice, holidayDecisionNotice, holidayCancelledNotice, holidayCancellationKeptNotice, holidayBookedForYouNotice, materialAddedNotice, lineManagerPeerNotice → { type, title, message, relatedId, dedupeKey }. Dates in the organisation's zone. Add taskCreatedRecipients (no rulebook function today). The row id comes from P55's notificationDocumentId(dedupeKey). Differences found (OWNER QUESTIONS 2–4):
- Who gets "New Task Assigned". iOS matches each assigned operative to an account by email AND that account is in operative mode; each assigned manager by email AND not in operative mode (about L1031–L1065). Web taskAssigneeAccountIds matches any active account by id or email, with no operative-mode test.
- "Annual Leave Booking Confirmation" dates. iOS uses startDate.formatted(date: .abbreviated, time: .omitted), which is the phone's language and zone, plus "({slot})" (about L1393–L1407). Web buildLeaveChangedForPersonNotification uses annualLeaveDecisionDateText in the organisation's zone.
- "Warning dismissed by …" relatedId. iOS sends none (relatedId: nil, a fresh dedupe UUID each time). Web sends the card's first key (notificationRelatedIdFor('warning_removed', key)).

P65 — Approver leave changes
(a) Keep Booking: holidayCancellationRefusalWriteFields(record) → { cancellationRequestedAt: null, cancellationRequestedByUserId: null } (iOS HolidayStore.refuseCancellation about L804, through saveBooking / changedFields about L686).
(b) An approver changing the slot of someone's approved day: the approver path of P57's builder (iOS HolidayStore.saveBooking about L591, changedFields), with its allowance check.
(c) The leave_cancelled email's dateText: move web annualLeaveDecisionDateText (lib/annualLeave/notifyHolidayRequestDecision.ts about L73) into lib/canonical unchanged. iOS AnnualLeaveNoticeText.decisionDateText already gives the same words in the organisation's zone.

P66 — Task files
(a) taskAttachmentStoragePath({ orgId, taskId, kind: 'image' | 'file', objectName }). Web writes organizations/{orgId}/tasks/{taskId}/{object} (lib/firebase/storageUtils.ts about L364). iOS writes .../tasks/{taskId}/images/{object} and .../files/{object} (FirebaseBackend.swift uploadTaskImage about L3267, uploadTaskFile about L3091). storage.rules (about L293) allows both. OWNER QUESTION 5: which layout should new uploads use?
(b) iOS's photo words and starting JPEG quality: uploadTaskImage passes initialQuality 0.8 and "Image is too large. It must be 10 MB or smaller." (about L3263–L3265). The rulebook's taskAttachmentCheck says "{name} is {size}. The limit is 10 MB." Export the message (and the quality, if it is a shared rule) so every app uses the same.
(c) The proof-of-work time stamp burned into a completion photo: iOS ProjectDetailView.swift watermarkText (about L6160) uses DateFormatter "dd MMM yyyy HH:mm:ss" with no zone or language set, so it shows the phone's clock and zone. Add taskProofPhotoStampText(instant, timeZone). OWNER QUESTION 6.

P68 — Materials and wholesaler documents
(a) wholesalerFields(input, storedContacts): iOS FirebaseBackend.wholesalerPayload (about L10939; saveWholesaler about L10930) drops blank contacts, chooses the primary and keeps the stored contact rows. Web lib/stores/wholesalerStore.ts builds its own. Feed the result to wholesalerWriteFields.
(b) materialCatalogueDuplicate({ name, productCode, catalogue }): iOS Core/MaterialCatalogDuplicateDetection.swift (normalizeName, normalizeCode), used on a new line and a new catalogue item; web duplicateKey in lib/materials/materialCatalogSearch.ts (about L17). Stop and ask if the two normalise differently.
(c) canManageMaterialLine(viewer, line): iOS materialCanBeManagedByCurrentUser (Models/MaterialsModels.swift about L652): anyone not in operative mode; else own line by addedByUserId; else addedBy matched to the person's name or email, case-blind. firestore.rules materials (about L1893) use addedByUserId and addedByNamesUser.

P69 — Sending a materials list
(a) materialRequestEmailPayload(...) → { template: 'material_request', to, data, requestId } exactly as docs/EMAIL_FUNCTION.md lists it (materials[] with lengthDisplay, deliveryRequiredAt ISO, senderPhone, fromCaller, ccCaller, jobId). iOS Core/MaterialRequestEmailClient.swift builds it in Swift. Web's route sends web_rendered_batch instead, so this export is for the apps.
(b) The request id rule: iOS MaterialRequestRetryIds (about L284) and contentSignature (about L177). Same id on a retry or replay of the same content.
(c) materialRequestSendOutcome({ status, body, timedOut }) → sent / deduped / stillSending / unconfirmed / refused, with iOS's sentences (MaterialRequestEmailClient.swift about L55–L76, e.g. "This email is already being sent. It will be checked again shortly.", "The wholesaler may not have received this yet — check your sent items before sending again."). Never "not sent" for a timeout or a 502 with unconfirmed: true.
(d) "Orders can only go to one wholesaler at a time." (iOS Views/MaterialsSendListSheet.swift about L150) as a rule plus its text, and the resend review sections (already quoted / already ordered / new).

P64 — Warnings: card words and the dismiss writes
(a) Card words and severity per warning type (Android known issue #23).
(b) One unbooked card per organisation day, and its Dismiss clears every unbooked row on that day: iOS warningsToDismiss (Views/WarningsDetailView.swift about L1220, grouped by londonDayKey about L675, which is the organisation's zone despite its name).
(c) qualificationDismissWriteFields({ operativeId, qualificationId, expiryDayKey, dismissedByUserId }) for dismissedWarnings/{qualificationDismissKey}: kind 'qualification_expired', dismissKey, operativeId, qualificationId, expiryDayKey, dismissedByUserId, dismissedAt as server time. iOS FirebaseBackend.dismissExpiredQualification (about L9353). Web lib/warnings/dismissedWarningStorage.ts (about L62) writes the same in app code.
(d) Whether deleting a booking from a clash card also writes a permanent dismissal. iOS removeOperativeBooking / removeManagerBooking (WarningsDetailView.swift about L1255) call dismissWarning after the delete. OWNER QUESTION 7.
(e) The keys a dismissal writes for a clash cluster, as one rulebook answer: iOS WarningResolutionStore.dismissResolutionKeys (about L435), written in one batch (dismiss about L390).

P71 — Offline ids for wave 4
List in OFFLINE_ACTIONS as onlineOnly, so every app uses the same ids: the four iOS already names in Swift (Core/Offline/OfflinePolicy.swift UnlistedOfflineAction about L79: materials.save_line, materials.delete_line, materials.send_request, deadlines.save), plus warnings.dismiss, tasks.save, catalogue.save, wholesalers.save, annual_leave.adjust, files.report. iOS does not gate a warning dismissal offline today (the batch is left to the SDK's queue), while view.warnings is readOnlyOffline. OWNER QUESTION 8.

P70 — Reminder plans for the phone
materialCutOffReminderPlan({ cutOff, viewer, preferences, now, timeZone }), qualificationExpiryReminderPlan({ viewer, people, rows, now, timeZone }), deadlineReminderPlan({ deadlines, viewer, now, timeZone }) → [{ id, fireAtIso, title, body, deepLink }] for the next N days, plus who gets them. iOS today:
- Cut-off: "Material order cut off" (title and body) on weekdays, Saturday and Sunday if switched on, for admins and managers not in operative mode (Core/LocalNotificationService.swift scheduleDailyMaterialCutOffReminder about L263; MaterialCutOffReminderPlan about L383, whose DateComponents carry no time zone, so it fires at that clock in the phone's zone). OWNER QUESTION 9.
- Qualification expiry: 3 months, 1 month, 1 week and 1 day before, at 09:00 in the organisation's zone, to the person and their line managers (NotificationService.scheduleQualificationExpiryReminders about L400).
- Deadlines: N days before (reminderDaysBefore) and on the due day, at 08:00 in the organisation's zone, for open deadlines assigned to you (Core/WorkAccess.swift DeadlineLocalNotifications about L340); also written as future inbox rows (NotificationService.syncDeadlineInboxNotifications about L1120).
- Timesheet reminder: already rulebook (dueTimesheetSubmissionNotices). Add the "ready to write" test iOS applies (it waits until the switches and the person's pay record have loaded).

OWNER QUESTIONS (ask each in plain English, one at a time; build only what he answers)
1. P62: where the iPhone stamps "when" with the phone's own clock (a dismissed or approved warning, a deadline's assignees), should every app use the server's time instead (it can't be wrong on a phone with the wrong clock), or keep the phone's time as the iPhone does?
2. P63: who should get "New Task Assigned": only logins in operative mode for the operatives picked and logins not in operative mode for the managers picked (iPhone), or any active login with that person's id or email (website)?
3. P63: should "Annual Leave Booking Confirmation" show the dates in the company's time zone with the website's wording, or in the phone's own date style as the iPhone does today?
4. P63: should tapping "Warning dismissed by …" open the warning (website sends a link to it), or open nothing (iPhone)?
5. P66: where should new task photos and files be stored: one folder per task (website) or separate "images" and "files" folders (iPhone)? Both stay readable.
6. P66: should the time stamped on proof-of-work photos be the company's time zone, or the phone's own time as the iPhone does today?
7. P64: when someone deletes a booking from a double-booking warning, should the warning also be dismissed for good (iPhone today), or just disappear because the clash is gone?
8. P71: should dismissing a warning need an internet connection on every app (Android's plan), or be allowed to queue offline as the iPhone does today?
9. P70: should the material cut-off reminder go off at the cut-off time in the company's time zone, or the phone's (iPhone today)? They differ only for someone whose phone is in another time zone.

REPORT BACK: PR link(s), new version(s), the exports added, the existing exports reused, the owner's answers, any web/iOS difference you stopped on.
```

---

## PART A2 — paste into a web chat after PART A (deadlines, P67)

```text
Task: one rulebook release moving the deadline rules from web app code into lib/canonical, so iOS and Android stop keeping their own copies (Android proposal P67). Android leaves deadlines read only until this ships: a job's deadlines are one shared list in settings/deadlines_{kind}_{KEY}, any member may write it (firestore.rules settings about L1685), and a wrong merge deletes other people's deadlines.

CONTEXT and RULES: as in PART A (Android and iOS read only; npm run rulebook:handoff; minor version bump with changelog; search lib/canonical first and reuse — parseDeadlineDocument, parseDeadlineItem, deadlineDisplay, deadlineTabCounts, deadlineDayText, deadlinesDocumentId, deadlineReopenFields, deadlineMovedNote, deadlineRescheduleReasonError, deadlineLocationWriteFields, deadlineAssignmentWriteFields, deadlineAssignedRecipients, deadlineProjectKey; keep the iPhone's behaviour; stop and ask on a difference; plain JSON, organisation zone, englishText.ts; own branch, independent review, fixtures, no merge without the owner).

ITEMS (from lib/deadlines/codec.ts and lib/deadlines/logic.ts)
(a) deadlineItemFields(item) and deadlineChangeFields(change): codec.ts serializeDeadline (about L124) and serializeDeadlineChange (about L32). iOS builds the same maps in Swift (FirebaseBackend.swift deadlineMap about L12974).
(b) The edits as pure functions: rescheduleDeadline (logic.ts about L425), setDeadlineProgress, completeDeadline, reopenDeadline, withFileAttached, applyCreatedHistory, applyEditHistory, historyLine (about L162), dependents / predecessors (about L404–L409).
(c) The timeline, sort, group and filter: timelineItems, timelineWindowStart, offsetDays (about L399–L417), sortDeadlines, DEADLINE_SORTS, groupDeadlines, filterDeadlines, deadline toolbar filters and options, emptyDeadlineCopy.
(d) deadlineListMerge({ stored, base, next, ownIds }) → { items, notApplied, changed }. The two apps do this differently today (OWNER QUESTION):
    - Web mergeDeadlinesFirstWriterWins (logic.ts about L526, used by lib/stores/deadlineStore.ts about L164): the other device's version wins, except for the deadlines this save is for, which are always written (owner 25 Nov).
    - iOS FirebaseBackend.mergeDeadlineItemMaps (about L13139, in saveDeadlineChanges about L13220): an item changed or deleted on another device since this screen loaded it is not saved, and the screen says "Not saved — changed or deleted on another device: {titles}. Check it and try again." (Views/ProjectDeadlinesView.swift about L260).
(e) canManageDeadlines(viewer, job): iOS uses "not in operative mode" in Swift.
(f) The storage path of a deadline's file (iOS uploads it through the health and safety upload, category deadlines).
P21 (sent earlier) still covers the operative filter and the created date. Do not redo it here.

OWNER QUESTION (ask in plain English; build the merge only after he answers)
When two people change the same job's deadlines at the same time, should the second person's change to a deadline the first person also changed be refused with "Not saved — changed on another device" (iPhone), or be saved over it (website)?

REPORT BACK: PR link, new version, the exports added, the existing exports reused, the owner's answer.
```

---

## PART B — paste into the iOS chat

```text
Task: (section 1) four questions for the owner and, where he says yes, small iOS fixes that need nothing from web; (section 2) once web ships the releases for Android proposals P62–P66, P68–P71 (PART A) and P67 (PART A2), switch the Swift copies to them. Own branch and PR per section, this repo's normal process, independent review, no merge without the owner.

Rules: nothing the user sees changes unless named below or answered by the owner in web's release. If the engine has no answer, show "Couldn't load the rules — try again" or hide the item; never fall back to the old Swift.

SECTION 1 — ask the owner first (one plain-English question each), then fix what he approves

1. Material cut-off reminder follows the phone's time zone. Core/LocalNotificationService.swift MaterialCutOffReminderPlan.replacement (about L409–L420) builds DateComponents with weekday, hour and minute and no time zone, and scheduleDailyMaterialCutOffReminder (about L295) repeats them, so the alert fires at the cut-off clock in the phone's zone. Qualification and deadline reminders already use the organisation's zone. Question: should the cut-off reminder use the company's time zone too? Fix (if approved): set the organisation's zone on the components (RULEBOOK §1).
2. "Annual Leave Booking Confirmation" dates. Core/NotificationService.swift notifyAnnualLeaveBookingConfirmation (about L1393–L1397) formats the dates with .formatted(date: .abbreviated, time: .omitted), which is the phone's language and zone. Every other leave notice uses AnnualLeaveNoticeText (organisation zone). Question: should this one use the company's time zone like the others? Fix (if approved): use AnnualLeaveNoticeText.decisionDateText.
3. Proof-of-work photo time stamp. Views/ProjectDetailView.swift watermarkText (about L6160) uses a DateFormatter with no zone or language, so the stamp is the phone's clock and zone. Question: should it be the company's time zone? Fix (if approved): set the organisation's zone and en_GB, same pattern.
4. Dismissing a warning offline. Core/WarningResolutionStore.swift dismiss (about L390) commits the batch with no connection check, so offline it waits in the SDK's queue, while Approve / Un-approve are online only and view.warnings is read only offline. Question: should Dismiss also need a connection? Fix (if approved): gate it like Approve, with the online-only message.

SECTION 2 — after web's releases (read web docs/ios-handoff/LATEST.md for each <VERSION>)

1. Sync each in its own "Sync rulebook <VERSION>" PR (scripts/sync-rulebook-from-web.sh); rulebook-guard must pass.
2. Add a CanonicalBusinessEngine wrapper for each new export. Run old and new side by side on every new contract fixture and list each difference; stop on any the hand-off does not name.
3. Switch and delete the Swift copy:
   - P62: WarningResolutionStore (resolvedAt, acceptedAt), materialSendRecordPayload, the task, holiday decision, adjustment, file report and writeDeadlineAssignments writes take their timestamp and server-time fields from the builders.
   - P63: NotificationService notifyWarningRemoved, notifyTaskCreated, notifyTaskCompleted, notifyDeadlineAssigned, notifyHolidayRequestDecisionToUser, notifyAnnualLeaveCancelledByManager, notifyAnnualLeaveCancellationRefused, notifyAnnualLeaveBookingConfirmation, notifyMaterialAdded, notifyLineManagerPeerAction and notifyAnnualLeavePeerManagers use the notice builders, taskCreatedRecipients and notificationDocumentId.
   - P64: warningsToDismiss / londonDayKey, dismissExpiredQualification, dismissResolutionKeys and the card words use the exports; removeOperativeBooking / removeManagerBooking follow the owner's answer.
   - P65: HolidayStore.refuseCancellation and the approver's saveBooking use the builders; AnnualLeaveNoticeText.decisionDateText uses the exported text.
   - P66: uploadTaskImage / uploadTaskFile use taskAttachmentStoragePath and the exported message; watermarkText uses taskProofPhotoStampText.
   - P67: deadlineMap, mergeDeadlineItemMaps, saveDeadlineChanges, the history and timeline code and the manage gate use the A2 exports.
   - P68: wholesalerPayload, MaterialCatalogDuplicateDetection and materialCanBeManagedByCurrentUser use the exports.
   - P69: MaterialRequestEmailClient (body, MaterialRequestRetryIds, contentSignature, the outcome reader) and the one-wholesaler line use the exports.
   - P70: MaterialCutOffReminderPlan, scheduleQualificationExpiryReminders, DeadlineLocalNotifications and syncDeadlineInboxNotifications use the plans.
   - P71: UnlistedOfflineAction's cases read offlineAvailability for the new OFFLINE_ACTIONS ids, and the enum goes.
4. Prove it: build and tests green; contract fixtures pass; screenshots before/after of a dismissed warning's inbox row, a new task's notice, a leave decision notice, a deadline saved from two phones, a materials send result, and a cut-off reminder with the phone set to another time zone.

REPORT BACK: PR links, the owner's four answers, the side-by-side differences, screenshots.
```

---

## Summary

| Proposal | One line | Part | Android until then |
|---|---|---|---|
| P62 | Builders say which fields are timestamps and which are server time | A, B2 | Tasks, material lines and send records not written; server-time-only writes wait for Q13 |
| P63 | Notice words, `taskCreatedRecipients` and row ids for wave 4 | A, B2 | Actions that send a notice wait (Q14) |
| P65 | Keep Booking, the approver's slot change, the cancellation email's date text | A, B2 | Leave decisions (slice 4) wait |
| P66 | Task file path, photo message, proof-photo time stamp | A, B2 | No task uploads; no stamp on photos (Q18) |
| P68 | Wholesaler document, catalogue duplicate check, who may edit a material line | A, B2 | Wholesaler editor and the duplicate warning wait |
| P69 | Material request body, request id, answer reader, one wholesaler per order | A, B2 | Email send waits (WhatsApp does not) |
| P64 | Warning card words, day dismiss, qualification dismissal document, clash-delete dismissal, cluster keys | A, B2 | Clash cards only (#23); other cards' Dismiss waits |
| P71 | Wave 4 actions listed as online only | A, B2 | Android greys them offline anyway |
| P70 | Reminder plans: cut-off, qualification expiry, deadlines | A, B2 | No local reminders |
| P67 | Deadlines into the rulebook, including the merge | A2, B2 | Deadlines read only (Q20) |
| — | iOS: cut-off reminder zone, booking confirmation dates, photo stamp zone, offline dismiss | B1 | Android plans the suggested behaviour |
