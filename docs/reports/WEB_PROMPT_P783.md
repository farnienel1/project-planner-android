# Web prompt: P783, how far back a person's list of pay runs goes

Paste into a web session. Found on rulebook 1.167.0 while building My Timesheets on Android (known issue 836). Not needed before launch.

`selectableTimesheetPaymentRunPeriods` gives 120 runs back, whenever the company was created. The website leaves a run with no stored sheet
that ended before the company was created out of **My Timesheets** with its own code (`payRunListStartDayKey` in
`lib/timesheets/paymentRunCopy.ts`); the iPhone (`MyTimesheetsHubView`) and Android list it. The User timesheets choice of payment run is
bounded the same way on the website only (`TimesheetsScreen.tsx`).

**Needed:** the bound inside the rulebook, for example `selectableTimesheetPaymentRunPeriods({ …, notBeforeDayKey })`, or an export that
answers the first day to list from the organisation's document. A run with a stored sheet is always kept. The website then drops its own
code; the iPhone and Android pass the new input.

**For the owner first:** should all three apps leave these runs out, as the website does? The comment in the website's code names his answer
of 17 November. The iPhone was not changed.
