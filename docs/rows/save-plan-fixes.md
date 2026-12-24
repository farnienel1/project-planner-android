# Rows from branch save-plan-fixes

## docs/ANDROID_PARITY_CHECKLIST.md

| P794 (new, A67, known issue #859) | **Cancel changes finds an entry by the id stored on it only**: `timesheetReviewerUndoPlan` takes no `sheetDocId`, which `timesheetReviewerReviewRecord` has taken since 1.173.0. Wanted: the same optional value there, so an entry stored without an id is found by its derived one. Paste-ready in `docs/reports/WEB_PROMPT_P794.md` | Review Timesheet |

## docs/ANDROID_KNOWN_ISSUES.md

| 859 | **Cancel changes leaves the decision on a price work or expense entry that has no id stored on it** (A67, found in the review of branch `timesheets-save-plan`). `timesheetReviewerUndoPlan` (rulebook 1.173.0) looks for the entry by its stored id and is not told which sheet it is, so it cannot work out the id every app gives an entry without one: the review goes back and the entry keeps the later decision, so a decline still pays £0. The same on the website | [Certain, read in the code; not tried] Unlikely to be met: every app writes the id onto the entry with the decision itself, and the website's own test of that case passes. It needs something to write the list again without ids between the decision and Cancel changes | Web: P794, `docs/reports/WEB_PROMPT_P794.md`. Android then passes the sheet's id |
