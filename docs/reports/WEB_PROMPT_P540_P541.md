# Web prompt: P540, P541 (23 Dec 2026)

Written from the Android chat against Android `main` (rulebook mirror 1.139.0). Both are rules the iPhone works out in Swift today. Android leaves them out rather than copy Swift (owner rule, 23 Dec: every shared decision lives in the rulebook).

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it once it is green and reviewed, then tell the Android chat the version.

```text
Task: one rulebook minor release with two Android proposals. Keep the iPhone's behaviour today; plain JSON in and out; contract fixtures, changelog, iOS hand-off as usual.

P540 — the "Delete User" alert's sentence (Manage users row Delete and Edit user's Delete)
Today iOS ManageUsersView.swift :200–232 picks one of five sentences in Swift: by the person's permissions (manager or admin / operative / other) and a booking count it works out on the phone (a manager: bookings whose bookedBy is their full name; an operative: bookings under every id they go by, bookingIdsForAccount plus their Operatives row). Ask: userDeleteAlertText({ target, operatives, bookings }) → { text, bookingCount }, using the same ids as the delete plan (after P480's personRosterRows if that lands first). Do not keep two things the iPhone says today, because the delete doesn't do them (RULEBOOK §11, userDeleteWrites): a manager's "All bookings will be reassigned to the super admin." (no code moves a booking; bookings they made for others keep their bookedBy name), and an operative's count of all bookings (only the ones from today on are deleted, past ones stay). bookingCount is the number of bookings userDeleteWrites deletes, for a manager too, and Edit user's alert (P483) uses the same text. Android known issues #384, #460.

P541 — the deadlines Timeline layout (Deadlines › Timeline)
Today iOS DLComponents.swift DLTimelineRow / DLTimelineScale and DLScreens.swift :266–280 work out in Swift the six-week window's first day, each deadline's start and end offsets in days in the organisation calendar (clamped to the window, minimum 0.6 day), the week ruler's day labels and the today line. Ask: deadlineTimelineLayout({ deadlines, todayKey, timeZone }) → { windowStartKey, windowDays, weeks: [{ dayKey, label }], todayOffset, rows: [{ id, startOffset, span, dueText, tone, progress }] }. Android known issue #461.
```
