# Web prompt: P781 and P782, two answers the data check found missing

Paste into a web session. Found on rulebook 1.167.0 while comparing which records each app lists
(`docs/reports/DATA_CHECK_24DEC.md`). Neither is needed before launch.

## P781: which sheet is listed when one pay run has two

Somebody whose login was replaced can have two stored timesheets for one pay run: one under the old login, one under the new.

| App | Today | Where |
|---|---|---|
| Website | Lists the newer login's only | `newestFirstOwnIdLast` |
| iPhone | Lists the newer login's only | `MyTimesheetsHubView`, `ownPeriods` |
| Android | Lists both; each opens | known issue 819 |

**Needed:** an export, for example `ownTimesheetPerPeriod(sheets, currentUserId)`, that answers the one sheet to list for each
pay run. The website and the iPhone then call it in place of their own code, and Android starts to.

## P782: the day of a material line stored without one

`parseMaterialLineDocument` gives no `dayKey` for a line that has neither `dayKey` nor `date`. [Likely] only very old lines.

| App | Today |
|---|---|
| Website | Files it under 1 January 1970 |
| iPhone | Shows it on the day it was added (`FirebaseBackend.materialItem`: `dayKey`, `dateMs`, then `addedAtMs`) |
| Android | Shows it on no day (known issue 820) |

**Needed:** `parseMaterialLineDocument` answers the day it was added, in the organisation's time zone, when the line stores no day.
The owner is asked nothing: the iPhone's answer is the only one of the three where the line can be found.
