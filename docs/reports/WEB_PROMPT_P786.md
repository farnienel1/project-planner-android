# Web prompt: P786, one odd stored value must not fail a whole reader

Paste into a web session. Two faults in the shared readers, found on rulebook 1.167.0 by giving every reader records with
missing, empty, wrongly typed and oversized fields, and one question they raise (section 3). Everything else was read as it
should be.

## 1. A date no calendar has fails the whole record

A stored date whose number is out of range (a time in nanoseconds, say `1796601600000000000`) makes the reader throw
"Invalid time value" instead of reading "no date". Four helpers pass any finite number on (a plain one or a Firestore time's
`seconds`), and the day is then made from an invalid `Date`:

| Helper | Where | Used by |
|---|---|---|
| `documentInstantMs` | `peopleDocuments.ts:94` | People, jobs, pay-rate history, claims, materials, site audits, tasks |
| `bookingDateMs` | `bookings.ts:196` | Labour and manager bookings: the date, the start and end time, created and changed |
| `holidayDocumentDayKey` | `holidayDocument.ts:109` | Leave, due dates, Home, job badges |
| `timesheetTimestampMs` | `timesheetPeriod.ts:118` | Timesheet weeks and signatures, the Pay Run Snapshot's sheets |

| Reader | What is lost today |
|---|---|
| `parseUserDocument`, `parseOperativeDocument`, `parseJobDocument`, `parseBookingDocument` (start and end time), `parseManagerSiteBookingDocument`, `parseSubcontractorBookingDocument`, `parseTaskDocument`, `parseMaterialLineDocument`, `parseMaterialSendRecordDocument`, `parseSiteAuditDocument`, `parsePersonalSiteAuditDocument` | That one record. For the signed-in person's own `parseUserDocument`, the whole app |
| `parsePriceWorkDocument`, `parseExpenseDocument`, `parsePayrunSnapshotSheet` | That one claim or sheet |
| `parseHolidayDocuments`, `parsePayRateHistoryDocuments` | The whole list (the iPhone then reads it one record at a time) |
| `parseDeadlineDocument`, `parseHealthSafetyDocument` | Every deadline, or all Health & Safety, of that job |
| `deadlineListSavePlan` (reads every stored row with `parseDeadlineItem`; one with such a `start` or `due`) | Every add, edit and delete of a deadline on that job, on whichever deadline |

A smaller number (microseconds) does not throw but gives a day key that is not `YYYY-MM-DD`: `"58902-01-15"`, `"12024-05-01"`.
Day keys are compared as text, so `"12024-05-01"` sorts before 2026. `parseHolidayDocuments` and `parsePayrunSnapshotSheet`
check the key and drop such a record without a word; `parseBookingDocument` answers `ok` with a `dateMs` on no calendar.

Where the reader hands the number on unread (`createdAtMs`, `addedAtMs`, `updatedAtMs`), the next rule throws instead:
`dayKeyInOrganizationZone`, `taskDueLabel`, `variationDateText`, `annualLeaveAdjustmentsCard`, `jobActiveUsers`. On Android that
hides the whole list (materials, tasks, variations, site audits), because the rows are worded together.

**Needed:** all four helpers treat an instant outside the years 0001 to 9999 as they treat text that is no date (null, or `''`
from `holidayDocumentDayKey`), one shared check, so every reader treats it as "no date". A test per reader above with one such
value beside a good record. `parseBookingDocument` then refuses a booking whose own date is one of these, and leave, pay-rate
and pay run rows are dropped, which is section 3.

## 2. `formerUserIds` that is not a list fails the whole roster

`rosterPeople` (`scheduleSources.ts`) spreads `doc.sameEmailUserIds || []` and `doc.formerUserIds || []`. One `users` document that
stores a number, `true` or a map there throws, and so does `rosterMembersForOrganization`, which is given stored documents.
Then nobody's name can be shown.

**Needed:** use each only when it is a list (`Array.isArray`), as `parseUserDocument` does.

## 3. The question: how is somebody told that a pay, leave or booking record was dropped?

Once section 1 is in, a record with no usable date is dropped by its reader, and pay, overtime, clashes and leave balances are
then worked out without it. Nothing tells the page, so a timesheet could be signed short. Today:

| | One booking the reader fails on | One leave or pay-rate record it fails on |
|---|---|---|
| iPhone | Reads the list again with its own reader, which keeps the booking without its times (`FirebaseBackend.swift:8706`); Warnings and the Weekly Report say "Bookings could not be read on this device, so warnings were not checked. Pull to refresh." (`WarningsDataCompleteness.swift:18`) | Reads the records one at a time and leaves that one out, with nothing on the page |
| Android | The whole list is not read: "Couldn't load the rules" | The same |

A booking the reader refuses (`ok: false`) is dropped on both phones with nothing on the page; the iPhone only logs the count.

**Needed:** a rule for these lists (bookings of all three kinds, leave, pay-rate history, price work, expenses, timesheet sheets):
whether the page may show figures without the dropped record, whether a sheet may be signed, and the sentence with the count.
Perhaps the readers give back how many they dropped, and one function answers `{ blocked, message }` for every app.

**Android then:** takes the new rulebook for sections 1 and 2 with no change of its own, and shows section 3's sentence. Until
then a list that feeds a figure or a check, jobs included, stays "not read" when one of its records can't be.
