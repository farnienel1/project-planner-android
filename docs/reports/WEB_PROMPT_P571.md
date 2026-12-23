# iPhone and web prompt: a job's Active users (P571)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.145.0. Android branch `booking-rules-144`
(parity A39 / A41, known issue #491) shows a job's Active users from `jobActiveUsers` and `canViewJobActiveUsers`
(1.144.0, P32). The iPhone still works both out in Swift, and one word means two things.

## Your decision first

Someone booked twice on one day (a day and an evening). The iPhone and web say "2 days" (they count bookings). The
rulebook also answers different days, "1 day", which is what Android shows. Which should all three say?

One person's single day of 6.75 paid hours: the iPhone shows 6.75, the rulebook (web and Android) rounds it to "7h".
Should a single day be rounded to the half hour, or exact? The total for the job is rounded on all three.

## For you

1. Answer both questions and put them in place of `<DAYS or BOOKINGS>` and `<ROUNDED or EXACT>` in the blocks.
2. Open a **web** chat and paste block 1; open an **iPhone** chat and paste block 2.

```text
Block 1 (web). Task: Android proposal P571. RULEBOOK §21 "A job's Active users": write down that the number beside
"day(s)" on the list and on a person's page is <DAYS or BOOKINGS>, and use that field of jobActiveUsers on web
(components/projects/features/ProjectActiveUsersSection.tsx shows bookingCount today). A single day's hours
(dayRows hoursText) are <ROUNDED or EXACT>: write that down too. Bump the version and changelog.
```

```text
Block 2 (iPhone). Task: Android proposal P571. ProjectActiveOperativesView and ProjectDetailView.canViewActiveOperatives
decide in Swift who is booked on a job, their hours and who may look. Call jobActiveUsers and canViewJobActiveUsers from
the packed rulebook instead, and show <DAYS or BOOKINGS>. Also ask for the whole booking history while the page is open
(RULEBOOK §1: bookingLoadStart with fullHistory true), as web and Android do: today it lists only the bookings the
iPhone has already downloaded, so people who worked only before that are missing.
```
