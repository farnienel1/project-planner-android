# Web prompt: the rest of Annual leave's Team and person pages (P560, P561, P562)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.145.0. Android branch `leave-team-144` (parity
A62, A63, A64) uses everything 1.144.0 (P20) gives. Three pieces the iPhone has are still worked out in each app, so
Android leaves them out.

## For you

1. P562 needs your answer first: which leave lists should a person's page have on every app? The iPhone has "Booked
   annual leave", "Pending requests" and "Upcoming booked annual leave". Android now has "Pending requests", "Upcoming
   leave" (with pending requests in it, marked as waiting) and "All annual leave". Write your choice in the block below.
2. Open a **web** chat in `project-planner-web` and paste the block.
3. Let it finish, get its independent review, and merge it when the checks are green.
4. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR, then
   builds the missing pieces.

```text
Task: Android proposals P560, P561 and P562 (RULEBOOK §9, "Leave as the apps show it"). Keep every other answer as it is.

P560, the Team list's rows. annualLeaveTeamFilter, annualLeaveTeamSorted and annualLeaveTeamTrades (1.144.0) take rows
with a name, sort names and a trade, but no export builds such a row. Web builds it in lib/annualLeave/annualLeavePerson.ts,
iOS in AnnualLeavePersonBuilder (Swift). They also differ: iOS leaves "General" out of the trade choices, web keeps it.
Proposal: export one builder that, for annualLeaveTeamPeople's people and the organisation's operatives rows, gives each
row's id, display name, subtitle (role hint), trade label, first-name and surname sort names, and make
annualLeaveTeamTrades decide "General" for every app.

P561, two team figures. iOS adds up in Swift: "Remaining after: X of Y" on a waiting request (HolidayView
remainingAfterNote) and "Days booked" on the team hero (teamDaysBooked: every listed person's booked days this leave
year). Proposal: one export for each, from the inputs annualLeaveBalance already takes for a person, giving nothing where
the person has no allowance or the viewer may not see it, with the words.

P562, the person page's lists. iOS (OperativeAnnualLeaveCalendarView) shows "Booked annual leave" (approved, newest
first), "Pending requests" (pending, newest first) and "Upcoming booked annual leave" (approved, no cancellation asked,
not over, earliest first). leaveRowsForPerson gives upcoming with pending and cancelling leave in it, and requests with
cancellations in it, in the order given. The owner's choice for every app: <WRITE IT HERE>. Proposal: leaveRowsForPerson
(or an option of it) gives exactly those lists.

Add contract ruleCalls for each. Bump the rulebook version and note it in the changelog.
```
