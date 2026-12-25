# Web prompt: P791, the words of "Qualification reminders" on the Tasks page

**Answered in rulebook 1.179.0** (`ownQualificationReminders`, `OWN_QUALIFICATION_REMINDERS_HEADING`) and built in branch `tasks-1179`:
nothing left to paste. Found on rulebook 1.167.0 (first noted as N7 in `docs/reports/IOS_PARITY_AUDIT.md`).

## What happens today

The iPhone's Tasks page shows an operative their own qualifications that have expired or expire within a month, above their tasks.
Which ones is the rulebook's answer (`qualificationExpiryRows`). The sentences are written in Swift
(`TasksDetailView.swift` :59-78):

| Days left | Title | Line under it |
|---|---|---|
| Expired | "Qualification expired: CSCS card" | "Expired 3 days ago. Tell your manager when you have renewed it." |
| Today | "Qualification expiry: CSCS card" | "Renew today — tell your manager when complete." |
| Later | "Qualification expiry: CSCS card" | "12 days remaining. Tell your manager when you have renewed it." |

The row's own `message` ("Sam Example's CSCS card expires in 12 days") is worded for a manager reading Warnings, not for the person
themselves. The website's Tasks page has no such section. Android has none either: it may not write the words itself.

## What is needed

1. Each row of `qualificationExpiryRows` also answers the words for the person themselves, for example
   `own: { title, text }`, with the singular ("1 day") right. Or one function, `ownQualificationReminders({ operatives, todayIso,
   timeZone })`, that answers `[{ id, title, text }]` ready to draw.
2. The order: the iPhone sorts by expiry day, soonest first (expired ones on top), in Swift. The answer should come in that order,
   and by name when two expire on one day.
3. The section's title ("Qualification reminders") beside them, as an exported word.
4. Contract cases: expired 1 day and 3 days ago, today, 1 day and 12 days left, and two on one day.
5. For the owner: keep the iPhone's words, and whether the website's Tasks page should show the section too.

`qualificationExpiryReminders` is another thing (the phone's alerts at 09:00) and does not change.

## Android after the sync

The section above the tasks, for operatives only (`isOperativeMode`), over every operatives row of their account
(`bookingIdsForAccount`), as the iPhone. Checklist row A42.
