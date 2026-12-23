# What the web chat is building, and where Android uses it (23 Dec 2026, 18:15 UTC)

For planning only. Never call or build on a function until its version is in Android's mirror (`docs/RULEBOOK.md`'s
`Version:` line). The web chat is the owner's "Project Planner handover tasks"; how to reach it is in `docs/HANDOVER.md`.

**Merged on web `main`:** up to **1.149.0** (6053a827).

| Release | What | Android work it unblocks |
|---|---|---|
| **1.149.0**, merged (Android: #380) | P63 dismissing warnings, P64 card words, P157 job day list, P73 PAYE note | P157 and P73 are in #383. P63 / P64 are being built on `warnings-dismiss-149`. Clash cards wait for P544 |
| **B**, next | P490-P496 signing your own timesheet, and `personPayProfileIds` / `personPayProfile` | Own timesheet: sign, add, edit and delete (A65). Two pay reads that use only the current id: `core/data/.../PayData.kt` (own timesheet labour, known issue #404) and `core/data/.../AccountData.kt` (My Account pay) |
| **D**, after B | P542 weekly report figures | Weekly report: totals and files |
| **E**, built; needs the owner's yes in the web chat | P430 calendar export | My Schedule's "Add to calendar": share the .ics file (owner: .ics, P431) |
| Then | P241, P242, P238-P240 | See each proposal's prompt in `docs/reports/` |
| Built or in review there, batches after D (need the owner's yes in the web chat) | P84, P276, P277, P91, P92, P94; P482, P20, P500, P360, P472; P28, P10, P510, P140, P243, P12, P117 | See each number in `docs/ANDROID_KNOWN_ISSUES.md` and `docs/rows/` |
| Asked 23 Dec | **P544** `clashCardEntry`: the entry inside a clash card (times, hours text, place) | Dismiss and the rulebook's words on double-booking cards |
| Asked 23 Dec; the owner agreed | **P598**: no double-booking warning for an erased person (`operativeClashRows`, `managerClashRows`) | Nothing to build: it comes with the sync |
| Waits for the owner to paste it | **P561-P568** Clients and Job types (`docs/reports/WEB_PROMPT_P561_P568.md`) | Clients and Job types pages (A45) |

## Release B, as the web chat described it (may change)

1. `timesheetOwnerSignNext({sheet, signedAtMs, signedByName, signatureImageBase64, liveLines, liveBookings, selfSigned})`
2. `timesheetSelfApproved(sheet, {selfSigned})`; `timesheetClearedSignatures(sheet)`
3. `timesheetEntryChangeWarning(sheet, {selfSigned})` before an add, edit or delete; `timesheetOwnerEntriesNext({before, sheet, selfSigned})`
4. `timesheetSnapshotStep({sheet, action, bookingsReopened, selfSigned, fullyApproved?})`; a null answer clears the stored copy
5. `timesheetEntryDraft({...})` and `timesheetEntryAmount`
6. `timesheetLineAmountShown`, `timesheetTotalsShown`, `timesheetEntryListTitles`
7. `personPayProfileIds`, `personPayProfile`, `PAY_RATE_HISTORY_COLLECTION`; saving stays `timesheetSavePlan`

Rules it follows: changing price work or an expense after the person signed (the line manager not yet) removes the signature after
the warning. A self-signed person on a sheet an earlier line manager signed can save; the old sign-off goes and they sign
again. "Includes line manager adjustments" shows only when the total differs. An amount the line manager retypes pays the
new amount (owner, 23 Dec).

## Release D, as described (may change)

`weeklyReportTimesheetReads`, `weeklyReportTimesheetInputs` (send every stored sheet), `payRunsOverlapping`,
`timesheetLoadedSheet`, `timesheetLoadedSignedCopy`, `timesheetStoredInstantMs`, `reportReadsCheck` (not ready = its message
and Retry, never a report with gaps).

## Release E, as described (may change)

`scheduleCalendarEvents`, `scheduleCalendarIcs`, `scheduleCalendarName`, `scheduleCalendarFileName`,
`SCHEDULE_CALENDAR_COPY`, `scheduleCalendarResultMessage`.
