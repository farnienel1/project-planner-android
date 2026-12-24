# Web prompt P697: one answer for the site map's job card

Paste into a web session. The rule moves into the rulebook; no figure changes on the website.

Tap a pin on the site map and a card shows that job for the day: people on site, hours, overtime, who is on leave, the
manager, and who is booked. Each app puts it together itself:

- **Web:** `siteMapJobSummary` in `lib/maps/siteMapView.ts`, outside `lib/canonical`, from the Daily Overview's job card.
  Overtime reads "2h × 1.5".
- **iPhone:** `OrgSitesMapView.swift`, in Swift, from the day's bookings. Overtime reads "2h OT × 1.5 = 3h"
  (`overtimeTotalText`, with unpaid breaks), and the booking lines are worded in Swift.
- **Android:** as the website, from `dailyOverviewDay`'s job card (known issue #690).

Please:

1. Add `siteMapJobCard(input)` to `lib/canonical`, taking `dailyOverviewDay`'s answer, the job's id, `siteMapPins`'
   people count and the day's leave people. It returns the text of the four tiles (on site, hours, overtime, on leave),
   the "On annual leave: ..." line with "Unknown person" where a name is missing, and one line per booking (name and
   times).
2. Use `overtimeTotalText` for overtime, so the card and the Daily Overview read the same. It needs the job card's
   unpaid break hours, which `dailyOverviewDay` does not give per job today: add `breakHours` to its job cards.
3. Say in RULEBOOK (the site map section) which form is right, add contract samples (no bookings, two overtime rates on
   one job, an unpaid break, somebody on leave with no name), and make the website's page and Home card use it.
4. Bump the rulebook version. iOS then replaces its Swift, and Android its `siteMapJobDay`.
