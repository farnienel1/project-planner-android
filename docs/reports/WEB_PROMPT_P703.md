# Web prompt: P703, two parts of the Exported timesheets list with no rulebook function

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

Found while building the Exported tab of User timesheets on Android (branch `timesheet-lists`, known issue #697).

## 1. The words "Total not available (older export)"

**What happens today.** A timesheet exported before signed copies were kept has no total to show. The rulebook has
`TIMESHEET_REVISION_DIFFERENCE_UNKNOWN` ("Difference not available (older export)") but nothing for the total, so web
(`lib/timesheets/timesheetRevisionCopy.ts`, `exportedVersionRows`, which already notes it as a follow-up) and the iPhone
(`Rulebook+TimesheetRevisions.swift`) each swap the word "Difference" for "Total". Android holds the finished sentence.

**Please add to `lib/canonical`, with a rulebook version bump:** `TIMESHEET_REVISION_TOTAL_UNKNOWN` =
"Total not available (older export)", and use it in the two places above. All three apps then read the same constant.

## 2. Searching and sorting the list

**What happens today.** On every platform the search (first name, surname, email or payment run) and the four sorts
(First name, Last name, Date newest, Date oldest) are app code over rows the rulebook already gave. They decide nothing
about who may see a row or what it says.

**Decision needed, no code unless you want it:** is that fine as app code, or should the rulebook give
`exportedTimesheetRowsShown({ rows, search, sort, period })`? Android follows either answer.
