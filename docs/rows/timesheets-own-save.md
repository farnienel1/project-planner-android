# Rows from branch timesheets-own-save

## docs/ANDROID_PARITY_CHECKLIST.md

| P490 (new, A65 sign, known issue #402) | What a person's signature puts on the sheet before `timesheetSavePlan` (signature fields, signed-bookings record with its pending flag and instant, a self-signed person's stale line manager signature cleared) is decided in web `handleOperativeSign` / `applySelfApprovalIfNoLineManager` and iOS `applySelfApprovalIfNoLineManager`, not in the rulebook (`docs/reports/WEB_PROMPT_P490_P493.md`) | Timesheets |
| P491 (new, A65 save, known issue #402) | The signed copy step of every save (when labour lines are collected for `timesheetSignedSnapshot`, the `rebuildSnapshot` / `refreshSignedMoney` flags per action, clearing the copy) is web `applyWeeklyReportOverride` / iOS `saveToCloud` code | Timesheets |
| P492 (new, A65 money entry, known issue #402) | The price work and expense entry forms' defaults and checks ("Untitled price work" / "Untitled expense", a new entry's id, line manager suggestions, the date and end date checks) are web and iOS screen code | Timesheets |
| P493 (new, A65, known issue #402) | Clearing signatures differs: web keeps `approvedAt`, iOS clears it. Owner to confirm (recommendation: clear it: the rulebook reads `approvedAt` as the line manager's signature), then one rule | Timesheets |

## docs/ANDROID_KNOWN_ISSUES.md

| 402 | The own timesheet's sign, save and money entry (A65) wait on P490–P493 | The person signs and enters price work and expenses on the iPhone or web | Rulebook 1.139.0 / 1.140.0 hold the save plan, refusals, write fields, sign-off fields and the "needs sign-off" notice, but what the sheet passed to the plan looks like at a signature, the signed copy step of each save, the entry forms' defaults and checks, and clearing signatures are still each app's own code. Under the owner's rule of 23 Dec (no rulebook function: stop and report) Android builds none of them. Paste-ready web prompt: `docs/reports/WEB_PROMPT_P490_P493.md`. Once synced, sign and save are built on `timesheetSavePlan` with `writeMetadataFields(uid, 'android')`. |
