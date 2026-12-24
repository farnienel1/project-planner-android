# Ready-made plans for the next pieces (from the builders who know them, 23 Dec 2026)

Check every rulebook name in `canonical-manifest.json` before using it. Paths are short for `app/src/main/java/us/projectplanner/android/`
and `core/*/src/main/java/us/projectplanner/android/`.

## Dismiss on the Warnings page (after #384)

1. `core/data` `WarningsData.kt`: keep each family's rule row on `NoticeRow` (a new `rule` field). A last step beside `withCounts` builds each
   card's words (`warningCards`), its Dismiss (`warningDismissRequests`) and the unbooked day cards (`unbookedWarningDays`). Counts and
   chips stay per person (#465).
2. New `core/data` `WarningDismissals.kt`, the twin of `ClashApprovals.kt`: staff only (`canViewStaffWarnings`), online only
   (`offlineAvailability`). Then `warningDismissWrites` with every stored `warningResolutions` key as `resolvedKeys`, in one batch, then on
   Saved or PendingSync `warningRemovedNotice`. The actor is `annualLeaveAdjustmentAuthorName`, the recipients `companyActivityRecipients`,
   each row id `notificationDocumentId("{dedupeKey}|{recipient}")`. **With a null `dedupeKey` write no fixed id**: Kotlin turns it into the
   text "null" and every such notice to one person would share an id. Expired qualifications use `qualificationDismissWriteFields`: no
   question, no notice.
3. `ui/warnings`: the card words, the Dismiss button and its question (`WARNING_DISMISS_COPY`) on the unbooked, leave, materials and
   unverified cards, and the expired qualification's Dismiss, with screen and phone-condition tests.
4. Clash cards: done in branch `clash-cards` (`ClashWarningRows.kt`, rulebook 1.159.0). All of this section is built.

## Signing your own timesheet (web 1.151.0, once it is synced)

1. New `core/rulebook` `TimesheetSignRules.kt` wrapping `timesheetOwnerSignNext`, `timesheetSelfApproved`, `timesheetClearedSignatures`,
   `timesheetEntryChangeWarning`, `timesheetOwnerEntriesNext`, `timesheetSnapshotStep`, `timesheetEntryDraft`, `timesheetEntryAmount`,
   `timesheetLineAmountShown`, `timesheetTotalsShown`, `timesheetEntryListTitles`, `personPayProfileIds`, `personPayProfile`,
   `PAY_RATE_HISTORY_COLLECTION`. Test them the way `TimesheetExportRulesTest` does.
2. New `core/data` `OwnTimesheetSaver.kt`: `timesheetOwnerSignNext` (and `timesheetSelfApproved` when there is no line manager), then
   `timesheetSnapshotStep`. If it asks for lines, take them from `OwnTimesheetLabour` into `timesheetSignedSnapshot`. Then `timesheetSavePlan`
   (`TimesheetAmountEditRules.kt`) and `SavePlanWrite.kt`. Notices: `timesheetSubmittedNotice`, `timesheetSubmittedRecipients`.
3. Entries: `timesheetEntryChangeWarning` as a question before a change; form errors from `timesheetEntryDraft`; the result from
   `timesheetOwnerEntriesNext`; "Manager who agreed this" from `agreedManagerSuggestions`; evidence goes to `payeClaimEvidencePath`.
4. Pay under a former login id: `PayData.kt` (#404, P495) and `AccountData.kt` (My Account pay) use `personPayProfileIds` / `personPayProfile`.
5. Own sheet in `ui/pay/PayScreens.kt`: the Sign button, the entry sheets, totals and line amounts from the rulebook (#403). iPhone
   reference: `MyTimesheetView`.
6. JVM tests of the saver, and screen tests.

## Timesheet export, part 2 (after #377; closes #411)

1. Wrappers in `TimesheetExportRules.kt`, each with a contract test: `signedTimesheetActions` (mayExport), `timesheetSignedSnapshot`,
   `timesheetExportWriteFields`. `timesheetPayrollLines` and `signedTimesheetChangeForPeriod` are already in `TimesheetLabourRules.kt`.
2. Another person's labour: `PayData.kt` and `OwnTimesheetLabour.kt` work only for the own sheet. Take any person: ids from `overtimePersonIds`, their
   bookings and manager site bookings, pay from `RosterPayOverlay`, `rateHistoryQueryPlan(viewer, [person])`.
3. New `core/data` `TimesheetExporter.kt`, following the iPhone's `exportSignedTimesheets` (`InvoicingView.swift`): `timesheetExportPayWait`, then
   `timesheetExportRecipientCheck`. For each sheet: a fresh read, the change check and mayExport, `timesheetExportSkipReason` for any skipped,
   the snapshot (stop if it can't be made), then a transaction that re-reads the sheet, `timesheetExportStampDecision`,
   `timesheetExportWriteFields` and `writeMetadataFields`.
4. A PDF for each person: `timesheetDocumentLines`, `timesheetDocumentTotal`, `timesheetSignatureNotes`, `timesheetRateChangeNotes`,
   `timesheetDocument`, `TimesheetPdf.bytes`; the name from `timesheetExportFileName`.
5. The backup copy: `StorageUpload.kt` at `timesheetExportStoragePath`.
6. The email, modelled on `MaterialRequestSender.kt`: template `timesheet_export`, data from `timesheetExportRunGroups` and
   `timesheetExportEmailData`, one `requestId` for the single retry, no retry on a 4xx. Test it only against the emulator or the owner's test
   organisation.
7. The result: `timesheetExportSummaryMessage`, `timesheetExportSkipLines`.
8. Screens in `PayScreens.kt` (User timesheets): "Email and export N timesheets" on Signed off, online only, with the admins' tax-id toggle
   (`canViewSensitiveProfile`, `exportIncludesSensitiveFields`); Download PDF on Exported with the rebuild question (`timesheetExportIsRebuilt`,
   `timesheetExportRebuiltNote`), shared as `OvertimeReportPdf` does. Then the tile's words go back to the iPhone's (#410).
9. JVM test of the exporter, a screen test and `showUnderEachCondition`.

## Changes made offline: the follow-up to #370

Ask the server again after an unanswered rule call when the app comes back to the front, and after any other pass, plus a known-issue line
for `MAX_ATTEMPTS`. Files: `OutboxRetryTimer.kt`, `OutboxSync.kt`, `OutboxRetryTimerTest.kt`, `docs/rows/offline-retry-147.md`.

## Small ones

- #378's two Lows: `strings_variations.xml` says "Add your name first", but My Profile shows the name read only, so say who can add it (wording: P596 (b)); and
  `VariationEditor.kt`: changing the status of a variation held only in the old settings copies shows the server's own error. Use the "could not be opened"
  words, and add that case to `VariationRulesEmulatorTest`.
- #374: base the bank-holiday warning on the shown years only (`AnnualLeaveData.kt`). #371: read the My list ticks inside the save, and test
  what is written (`WorksListViewModel.kt`).
- A JVM test that `EditUserData` uses `targetIsSuperAdmin` (a Low from #369's review).
- The person's leave page: TalkBack reads "2026-12-22" where the iPhone says the date in words. No known-issue row yet.
- Team leave: finish A61 and A63 when P482 and P500 reach the mirror (`AnnualLeaveData.kt`, `PersonLeaveData.kt`). The A64 entitlement
  editor isn't started.
- Book labour: P580 (AM / PM buttons), P581 (timeline), P583 (30-minute steps), and opening it from a warning with `focusedUserIds` (#108).
- Material send (the 1.147.0 material functions): not started.

## Easy to get wrong

- In the rulebook contract some entries hold `args` (a list) and others `input` (one object). The helper in `TimesheetExportRulesTest` handles both.
- `check-pr-body.mjs --files` takes a comma-separated list. A newline-separated one quietly checks the PR as documents only.
- A read of a document that doesn't exist is refused where the server's rule uses `resource.data` (found on `variations`, #378). Test every new
  "read first, then create" against the rules emulator.
- `MainTabs` saves each tab's state: anything a tab should forget on a new visit must be keyed on `tabVisits`.
- A row may appear in only one `docs/rows` file.
- Gradle runs out of memory in the chat's own container. Build on GitHub with `ci-build.sh`.
