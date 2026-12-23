# Web prompt: P542 (23 Dec 2026)

Written from the Android chat against Android `main` (rulebook mirror 1.143.0). Rulebook 1.143.0 (P236) moved the Weekly report's figures, sections and words into `lib/canonical`. One part is still outside it, the timesheet inputs, so Android's Weekly report cannot produce a report yet (owner rule, 23 Dec: every shared decision lives in the rulebook; Android builds no temporary version).

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it once it is green and reviewed, then tell the Android chat the version.

```text
Task: one rulebook minor release with one Android proposal for the Weekly report (RULEBOOK §7, after 1.143.0 / P236). Move web's behaviour unchanged (the p236Golden record must still match); plain JSON in and out (day keys YYYY-MM-DD, instants ISO-8601 or epoch ms, the organisation's zone); contract ruleCalls, changelog and iOS hand-off as usual.

P542 — the report's timesheet inputs (timesheetWeeks and timesheetSheets for weeklyReportFigures)
Today web lib/weekly-report/loadTimesheetFeed.ts (not canonical) decides all of this, and iOS does its own copy in Swift (WeeklyReportTimesheetFeed.swift, TimesheetWeeklyReportOverrideBuilder.swift):
 1. Which pay runs the range touches: payPeriodsOverlapping (computeInvoicingPeriod run by run: from the range's first day, then the day after each run's end, keeping one run per start day, at most 80 runs).
 2. Who takes part in a run: participatesInPeriod (timesheetParticipant over the whole run, with name and operativeMode built from the users document).
 3. Which stored sheet belongs to a run: listTimesheetStates(org, user.id, 80) (the newest 80 sheets under that one id), matched by the organisation day of weekStart against the run's first day. listTimesheetStates keeps only each run's latest revision (versions 'latest', collapseVersionRows in lib/timesheets/timesheetStorage.ts:1365, timesheetVersionsForPeriod + timesheetLatestVersion), so the new rule must collapse the stored sheets itself; add a test with an original and its REV 1 for the same run (the p236Golden record has revisions, but never an original and its revision together, so it does not cover this). A failed read returns [] (timesheetStorage.ts:1474, logged only), so today the report silently leaves out that person's signed figures and shows the live lines instead; please raise with the owner whether a failed read should stop the report or be named on it, and give the rule a way to say which sheets could not be read.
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

```
