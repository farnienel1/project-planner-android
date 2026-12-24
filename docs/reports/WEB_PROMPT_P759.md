# Web prompt: the "Line manager adjustments" list (P759)

Written 24 Dec 2026 from the Android chat, against rulebook 1.167.0. Android's own timesheet works without it: each
changed line shows its old amount struck through and the new one beside it (known issue #401). The list on top of the page
is left out until the rulebook has it.

## For you

1. Open a **web** chat in `project-planner-web` and paste the box below.
2. When it is reviewed and merged, type `rulebook <VERSION> merged` in the Android chat.

```text
Task: one small, additive rulebook release for Android proposal P759. No existing answer changes.

What happens today. After the line manager signs, the person's own timesheet has a "Line manager adjustments" card. Web
(lib/timesheets/timesheetAdjustments.ts managerAdjustmentCount / managerAdjustmentRows, components/timesheets/
TimesheetPeriodPage.tsx AdjustmentSummaryCard) and the iPhone (Views/TimesheetManagerReviewSupport.swift
TimesheetManagerAdjustmentSummaryCard) each work out in their own code which entries and days it lists and what it says.
They differ:
- a day whose booking changed after the review: the iPhone leaves it out (payrollLineReview against the live line); web
  lists every stored payrollLineReviews entry, also as "a booking no longer on this timesheet";
- the amount of an edited day: the iPhone "£255.00 → £200.00", web "New amount £200.00".

Please export one function, for example
timesheetManagerAdjustmentsForPerson({ sheet, liveLines, managerName, timeZone, currency }) ->
{ heading, summary, rows: [{ id, title, decision, decisionLabel, detail }] }, with no rows when the line manager has not
signed or changed nothing. Take the decisions from payrollLineReview and timesheetEntryDecision, the amounts from
timesheetEntryEffectiveAmount, and the day and job from timesheetLineDisplay. Say in RULEBOOK §8 which of the two answers
above is right for a day that changed since. An entry declined and then changed by its owner (1.167.0) is waiting again:
say whether it is listed. Add contract cases, call it from web, and name the iOS lines that can call it.
```
