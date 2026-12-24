# Web prompt: P788, the month strip and two lines of the PAYE payday card (Payment runs settings)

Paste into a web session. Found on rulebook 1.167.0 by reading the website's, the iPhone's and Android's Payment runs page side by
side. Nothing here changes what anybody is paid. **Android's page stays 🟡 until the first part exists.**

## 1. The month strip: "✓ Every day covered once"

### What happens today

An admin sets two payment runs by the days of the month. Under them the website and the iPhone draw the days 1 to 31, coloured by run,
and say whether every day is in exactly one run. The rulebook says **when** to show it (`paymentRunShowsMonthCoverage`), not **what** it
shows: each app works that out in its own code. Android has no strip, because it may not write a third version.

| App | Where |
|---|---|
| Website | `components/settings/panels/PaymentRunsPanel.tsx`, `MonthCoverage` |
| iPhone | `Views/OrganisationInvoicingSettingsView.swift`, `PaymentRunMonthCoverage` |
| Android | Not shown |

The two agree today, with one difference to settle: the iPhone passes each run through `normalizePaymentRunRange` first, the website
compares the days as they are.

### What is needed

One packed function over the settings being edited, for example:

`paymentRunMonthCoverage(settings) → { days: [{ day, state: 'one' | 'two' | 'both' | 'none' }], text, complete } | null`

- `days`: always 1 to 31, in order. A run with a day not set covers nothing.
- `text`: the words under the strip, as both apps have them now: "✓ Every day covered once", or "3 days not covered", "1 day in both
  runs", or both joined with " · ".
- `complete`: true only when every day is in exactly one run (the green or the red text).
- `null` when `paymentRunShowsMonthCoverage` is false.
- It stays a picture of the choices. `validateInvoicingSettings` still decides whether they can be saved.

Contract cases: 1–15 and 16–31; 1–14 and 16–31 (one day not covered); 1–16 and 16–31 (one day in both); 1–10 and 9–20 (both kinds); one
run with no days set; an end day before its start day; weekly runs (`null`).

## 2. The PAYE payday card: two lines each app decides itself

| Line | Website (`PayePaydayCard.tsx`) | iPhone (`payePaydaySection`) |
|---|---|---|
| A change that has not started yet | "Changes to the 25th from 26 Nov." | "Changes to day 25 from 26 Nov." |
| Payday on the 29th, 30th or 31st | "In shorter months the payday is the last day of the month." when the day is 29 or more | the same words and the same test |

Both apps find the first one themselves: the last row of `payePaydayHistory` whose `effectiveFrom` is after today. The words differ, so
Android shows neither line. `PAYE_PAYDAY_HELP`, on the same card, already says the second one for every day.

### What is needed

- `payePaydayPendingText(organization, todayKey) → string | null`: the whole sentence, one wording for all three apps.
- `payePaydayShortMonthNote(day) → string | null`: the sentence, or null when the day needs none.

Contract cases: no history; a change from tomorrow; a change from today (no line); two changes waiting (the last one); days 28, 29 and 31.

## 3. After it is on web main

The iPhone takes `PaymentRunMonthCoverage` and the two lines from the rulebook in its next session. Android adds the strip and the two
lines after its sync.
