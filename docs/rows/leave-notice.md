# Rows from branch plans-1181: where a "Line manager update" about leave opens

Read in the code of all three apps on 25 Dec 2026, not tried on a phone.

## docs/ANDROID_PARITY_CHECKLIST.md

| P830 (new, A14, known issue #1320) | **Where a "Line manager update" opens.** One type is used for a leave decision and for a signed timesheet, and `notificationDestination` tells them apart by whether a person is named, not by the leave record the row carries (`relatedId`). Wanted: with a `relatedId` it opens Annual leave, without one the signed timesheets; and one line in RULEBOOK §13 that an app never passes the row's `userId` as the person it is about. Prompt: `docs/reports/WEB_PROMPT_P830.md` | Notifications |

## docs/ANDROID_KNOWN_ISSUES.md

| 1320 | **A "Line manager update" about a leave decision opens User Timesheets, Signed, instead of Annual leave** (A14). [Certain, from the code; not tried] The iPhone does the same and shows the reader's own sheet on top; the website opens Annual leave. The row names nobody, and both phones then pass the person it was sent to (`AccountRules.kt` `notificationDestination`, iPhone `NotificationDeepLink.swift:31`), which the shared rule takes for "a timesheet" | Another line manager taps "Ann Smith approved Sam Lee's annual leave request" and lands on the list of signed timesheets. Nothing is changed or lost, and Annual leave is one tap away. There is no push for this notice | Web proposal **P830**, a small change of the shared function; Android opens the right page with the sync. Not changed on Android alone: a timesheet signed on an iPhone names nobody either and opens the right list today only because of that same fallback; without it, it would open Annual leave, as on the website |
