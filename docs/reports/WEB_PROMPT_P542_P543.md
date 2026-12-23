# Web prompt: P542, P543 (23 Dec 2026)

Written from the Android chat against Android `main` (rulebook mirror 1.143.0). Rulebook 1.143.0 (P236) moved the Weekly report's figures, sections and words into `lib/canonical`. Two parts are still outside it, so Android's Weekly report cannot produce a report yet (owner rule, 23 Dec: every shared decision lives in the rulebook; Android builds no temporary version).

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it once it is green and reviewed, then tell the Android chat the version.

```text
Task: one rulebook minor release with two Android proposals for the Weekly report (RULEBOOK §7, after 1.143.0 / P236). Move web's behaviour unchanged (the p236Golden record must still match); plain JSON in and out (day keys YYYY-MM-DD, instants ISO-8601 or epoch ms, the organisation's zone); contract ruleCalls, changelog and iOS hand-off as usual.

P542 — the report's timesheet inputs (timesheetWeeks and timesheetSheets for weeklyReportFigures)
Today web lib/weekly-report/loadTimesheetFeed.ts (not canonical) decides all of this, and iOS does its own copy in Swift (WeeklyReportTimesheetFeed.swift, TimesheetWeeklyReportOverrideBuilder.swift):
 1. Which pay runs the range touches: payPeriodsOverlapping (computeInvoicingPeriod for each day of the range, one run per start day, at most 80).
 2. Who takes part in a run: participatesInPeriod (timesheetParticipant over the whole run, with name and operativeMode built from the users document).
 3. Which stored sheet belongs to a run: listTimesheetStates(org, user.id, 80) (the newest 80 sheets under that one id), matched by the organisation day of weekStart against the run's first day.
 4. The person's other accounts: aliasUserIds = users with the same email (trimmed, any case).
 5. The person's own operatives row: findUserAndOperative.
 6. The change state: periodBookingChanges (liveLoaded true; a run counts as covered only when bookingsCoverFrom(its first day)).
 7. The live lines: collectTimesheetPayroll for the run.
 8. Each pay sheet's fields: sheet = timesheetSheetFields(draftWithCurrentLateRows(draft)), status = timesheetStatusFieldsFromDraft, change = reportChangeFields, payrollLines, entryFingerprints = draftEntryFingerprints, revision (0 when missing).
 9. Whether the sheet is fully approved: isTimesheetFullyApproved(draft, user, users) (isTimesheetFullySigned with requiresLineManagerCounterSign).
10. Whether its signed figures stay: weeklyReportFeedKeepsSignedWeek (already canonical).
11. The signed copy when none is stored: applyWeeklyReportOverride, in memory, never written (could be timesheetSignedSnapshot).
12. Which late-extra rows still count: draftWithCurrentLateRows → timesheetSnapshotMoneyRowsCurrent.
13. Evidence counts per price work / expense entry (normalizeDocumentId), shared by every week.
14. The week's name, role and trade: resolveDisplayName / resolvePersonRole / resolvePersonTrade (canonical weeklyReportPersonName / Role / Trade).
15. The order and merge: weeklyReportFeedWeeks (already canonical).
Ask: (a) weeklyReportTimesheetReads({ users, range, invoicing, timeZone }) → which people's sheets to read, under which ids and how many; (b) weeklyReportTimesheetInputs({ users, operatives, storedSheets: [{ documentId, data }], bookings, managerSiteBookings, jobs, payRateHistory, policyState, invoicing, scheduleOptions, range: { startDayKey, endDayKey }, timeZone, bookingsCoverFromDayKey }) → { weeks, sheets }, exactly what weeklyReportFigures takes. Web's loader becomes a thin wrapper. Android known issue #463.

P543 — the report's PDF and Excel files, and the words around them
Today web lib/weekly-report/weeklyReportPdf.ts, weeklyReportWorkbook.ts and the print page lay out the files, and iOS has its own WeeklyReportExportBuilder.swift. The rulebook gives only the sections (weeklyReportSections) and the Excel rows (weeklyReportSheetRows). Ask: the PDF page layout as plain drawing steps (page size, header band, each section's table with column weights, bold totals, tones, page breaks and page numbers), like other report layouts the apps draw, and the workbook's cells with their styles and column widths, so each app only turns them into bytes. Also the words in the Generate flow that are still literals on iOS: "Generates Excel (.xlsx) and PDF files ready to share.", "Generating Report…", "Report Generated Successfully", "Your weekly report is ready to share.", "File not ready", and the launch page's explanatory paragraph ("Period warnings and pay breakdown are calculated when you tap Generate …"). Android known issue #464.
```
