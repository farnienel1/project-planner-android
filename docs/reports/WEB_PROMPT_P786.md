# Web prompt: P786, one odd stored value must not fail a whole reader

Paste into a web session. Two faults in the shared readers, found on rulebook 1.167.0 by giving every reader records with
missing, empty, wrongly typed and oversized fields. Everything else was read as it should be. No rule changes.

## 1. A date no calendar has fails the whole record

A stored date whose number is out of range (a time in nanoseconds, say `1796601600000000000`) makes the reader throw
"Invalid time value" instead of reading "no date". `documentInstantMs` passes any finite number on, and the day is then made
from an invalid `Date`.

| Reader | What is lost today |
|---|---|
| `parseUserDocument`, `parseOperativeDocument`, `parseJobDocument`, `parseBookingDocument` (start and end time), `parseManagerSiteBookingDocument`, `parseSubcontractorBookingDocument`, `parseTaskDocument`, `parseMaterialLineDocument`, `parseMaterialSendRecordDocument`, `parseSiteAuditDocument`, `parsePersonalSiteAuditDocument` | That one record. For the signed-in person's own `parseUserDocument`, the whole app |
| `parseHolidayDocuments`, `parsePayRateHistoryDocuments` | The whole list (iPhone and Android then read it one record at a time) |
| `parseDeadlineDocument`, `parseHealthSafetyDocument` | Every deadline, or all Health & Safety, of that job |

A smaller number (microseconds) does not throw but gives a day key that is not `YYYY-MM-DD`: `"58902-01-15"`, `"12024-05-01"`.
Day keys are compared as text, so `"12024-05-01"` sorts before 2026.

Where the reader hands the number on unread (`createdAtMs`, `addedAtMs`, `updatedAtMs`), the next rule throws instead:
`dayKeyInOrganizationZone`, `taskDueLabel`, `variationDateText`, `annualLeaveAdjustmentsCard`, `jobActiveUsers`. On Android that
hides the whole list (materials, tasks, variations, site audits), because the rows are worded together.

**Needed:** `documentInstantMs` gives null for an instant outside the years 0001 to 9999, so every reader treats it as "no date",
as it treats text that is no date. A test per reader above with one such value beside a good record.

## 2. `formerUserIds` that is not a list fails the whole roster

`rosterPeople` (`scheduleSources.ts`) spreads `doc.sameEmailUserIds || []` and `doc.formerUserIds || []`. One `users` document that
stores a number, `true` or a map there throws, and so does `rosterMembersForOrganization`, which is given stored documents.
Then nobody's name can be shown.

**Needed:** use each only when it is a list (`Array.isArray`), as `parseUserDocument` does.

**Android then:** takes the new rulebook; no change of its own.
