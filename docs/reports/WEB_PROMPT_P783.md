# Web prompt: P783, how far back a person's list of pay runs goes

Paste into a web session. Found on rulebook 1.167.0 while building My Timesheets on Android (known issue 836). Not needed before launch.

`selectableTimesheetPaymentRunPeriods` gives 120 runs back, whatever the company or the person. What each app then leaves out of
**My Timesheets** is its own:

| App | A run with no stored sheet that ended before the company was created | A run where the person was PAYE on every day |
|---|---|---|
| Website | Left out (`payRunListStartDayKey` in `lib/timesheets/paymentRunCopy.ts`) | Left out (`timesheetDayKeysForPeriod` in `TimesheetsHub.tsx`) |
| iPhone | Listed (`MyTimesheetsHubView`) | Listed |
| Android | Listed, as the iPhone | Listed, as the iPhone |

The User timesheets choice of payment run is bounded the same way on the website only (`TimesheetsScreen.tsx`).

**Needed:** the bound inside the rulebook, for example `selectableTimesheetPaymentRunPeriods({ …, notBeforeDayKey, person })`, or an export
that answers the first day to list from the organisation's document. A run with a stored sheet is always kept. The website then drops its
own code; the iPhone and Android pass the new inputs.

**For the owner first:** should all three apps leave these runs out, as the website does? The comment in the website's code names his answer of
17 November for the company's first day. The iPhone was not changed.
