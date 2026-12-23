# Web prompt, 23 Dec: the two rules Android's core flows wait on most

Paste the text block below into a **web** chat in `project-planner-web`. It is one rulebook release with two parts. When web reports back, type `rulebook X.Y.Z merged` in the Android chat.

- **Part 1 (P166):** Warnings' unbooked-labour and annual-leave rows. Without it, Android's Warnings can't list the rows that make up most of the iPhone's list, so Home shows "–".
- **Part 2 (P26 item 37, Android known issue #17):** which deadlines an operative sees, and a deadline's created date for its pace line. Without it, operatives see "Your deadlines aren't on Android yet".

Both were first written on 12 Dec (`docs/reports/WEB_PROMPT_P150_P166.md` Part A1) and in the P20–P35 morning prompt (item 37). On web main today (rulebook 1.139.0) neither is packed: `bundleEntry.ts` exports none of `labourPersonFromUser`, `leavePeopleFrom` or a deadline filter.

```text
Task: one rulebook release with two proposals from the Android chat: P166 (packing people-input rules web already has) and the deadline parts of P26 (item 37). Android's launch core flows wait on both.


CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Android already calls the packed unbookedLabourRows, unbookedScanDays, labourHolidayInput, leaveCoverageRows, bookingOccupiesDay and isWarningRowInScope (iOS twins: CanonicalBusinessEngine.unbookedLabourRows, .unbookedScanDays, .leaveCoverageRows; iOS Warnings calls objectRows(function: "unbookedLabourRows") in WarningsComputation.unbookedRows). What it cannot build without copying a rule is the people, roster and leave inputs: iOS works them out in Swift (WarningsComputation.unbookedRows and leaveRows), web in lib/canonical/dailyOverviewPeople.ts, which is not packed.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Follow this repo's AGENTS.md / CLAUDE.md: Rule 0, a rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md (§5 Warnings, §9 Annual leave), tests in lib/canonical/canonical.test.ts, contract fixtures in cross-platform-contract.json, npm run build:canonical, the manifest updated, docs/CANONICAL_ARCHITECTURE.md updated (CLAUDE.md rule 3), npm test green.
- Do not read, query or change production data, and do not deploy. No Firebase rules, indexes, Cloud Functions or Firebase project settings change. Billing is not touched.

RULES FOR THIS JOB
- Nothing a web user sees changes. Web's Warnings, Book labour, Daily Overview and weekly report keep the same rows; switch them to the new export only where that removes app-code logic.
- Plain JSON in and out for every packed export: no Map, no Date. Days YYYY-MM-DD in the organisation's IANA zone (organizationTimeZone), moments ISO-8601 UTC or epoch ms. Never the browser's or a phone's zone.
- Where web and the iPhone build an input differently (for example iOS's isPlaceholder / profileWeight for roster rows, or its name fallback), STOP and ask the owner, plain English, one question per difference, with your recommendation. Do not pick an answer yourself.
- Own branch, independent review. Use this repo's own PR template (its 3-factor table: Web / iOS / Shared rule) and fill it from the table below; put the Android line in the PR's notes. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | dailyOverviewPeople exports packed; Warnings and Book labour call the packed input builder | lib/canonical, lib/warnings, lib/book-labour |
| iOS | Nothing in this PR (hand-off file for the iOS chat) | — |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>") | — |
| Shared rule | P166 | lib/canonical/bundleEntry.ts, lib/canonical/dailyOverviewPeople.ts, docs/RULEBOOK.md |

ITEMS

P166 (a) — Pack five existing exports (Android known issue #108)
Add to lib/canonical/bundleEntry.ts, next to dailyOverviewDay (:2283) and labourHolidayInput (:488):
- labourPersonFromUser (lib/canonical/dailyOverviewPeople.ts :152): a users document → LabourPerson (name, isAdmin, formerIds with the roster fold's same-email aliases, ghost).
- labourRosterOperative (:176): an operatives row → RosterOperative.
- leavePeopleFrom (:358): one person per account, operative profiles joined by email, with userIdAliases.
- leaveCoverageRowsForDays (:472): the leave rows for a range of organisation days; keeps only bookings bookingOccupiesDay allows (:491) and labels manager site bookings with managerSiteBookingDisplayTitle (:515). The bookingOccupiesDay filter applies to labour bookings only; manager site bookings are filtered by person and date window, not status (:505–506): say if that is intended. Web's Warnings leave rows already go through it (lib/warnings/leaveCoverageWarnings.ts :53).
- managerSiteBookingDisplayTitle (:285). Its second argument is a Map (projectsById). For the packed export take plain JSON instead (for example the projects array { id, jobNumber, siteName }, or an id → title object), keeping web's own Map form if you prefer; say which you chose.
Do not pack holidayRecordLabourInput for Android: parseHolidayDocument plus the packed labourHolidayInput already cover it. Pack it too only if iOS needs it; say so.
Fixtures: each function on a small organisation (an admin, a manager, an operative, a ghost operative, a same-email pair folded by userIdAliases, a placeholder roster row); leaveCoverageRowsForDays with a confirmed and a cancelled booking on a leave day, a half-day leave, a bank holiday, and a manager office day.

P166 (b) — Ideally: a rulebook version of unbookedLabourInputFromStores
Today lib/warnings/unbookedLabourWarnings.ts :33–117 (app code) builds the unbookedLabourRows input: settings fields, weekdayPaidHours, the payroll policy state, people via labourPersonFromUser, operatives via labourRosterOperative, bookings filtered by bookingOccupiesDay(status), a set operativeId and the window (:88–92), each with its organisation-zone day key, manager site bookings filtered by userId and window only (:105–107), and holidays via holidayBookingLabourInput. The rule's LabourBooking has no status, so every app must repeat that filter, or a cancelled booking hides the person.
Ask: a packed builder (name your choice, for example unbookedLabourInput) taking plain JSON: { bookings (with status and a day key or an ISO moment), managerSiteBookings, operatives, users, holidays (labourHolidayInput rows), warningDetection, payrollPolicy, payrollPolicyState, startDayKey, endDayKey, timeZone, scope, userIdAliases, bankHolidayDayKeys } → the unbookedLabourRows input, with the same filters as today. Then web's Warnings, weekly report and Book labour call it. Say whether manager site bookings are meant to skip the status filter (they do today) and keep it as it is.
Fixtures: a cancelled booking does not hide the person; a booking outside the window is dropped; a same-email booking counts for the kept person; a manager office day counts.

Unblocks: Android's "Sync rulebook <VERSION>" PR, then Warnings lists the unbooked-labour and annual-leave rows (rows kept in the viewer's scope with isWarningRowInScope, as iOS). iOS can drop its Swift input builders in WarningsComputation.


PART 2 — P26 item 37: deadlines for operatives
Today iOS filters an operative's deadlines in Swift (an assignee filter on the deadlines screen) and takes a deadline's created moment from its "created" history entry in Swift, for deadlineDisplay's pace line. The rulebook has neither, so Android cannot show operatives their deadlines, and a deadline with no start date gets no pace line ("Behind pace") on Android.
Ask: deadlinesForOperative(deadlines, viewer) → the deadlines an operative sees (match iOS: assigned to them, with the same id/alias handling as other viewer rules), and deadlineCreatedAt(history) → ISO-8601 UTC or null. Pack both, document them in RULEBOOK.md, and use them on web's deadlines page where web does the same. If web and iOS differ on who sees a deadline, stop and ask the owner with a recommendation.
Fixtures: an operative sees only deadlines assigned to them; a manager's call is unchanged; a deadline with no start date gets its pace from the created date; no "created" entry gives null.

REPORT BACK for both parts in one message, ending with the one line the owner copies: "rulebook X.Y.Z merged".
```
