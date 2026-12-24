# Web prompt: P773, the words for the payment runs in the Weekly report

**Answered.** Web has written `paymentRunScheduleRows(settings)`, which answers the whole card as `{ label, text }[]`, in rulebook 1.170.0
(settings as `parseInvoicing` answers them). It is not merged yet, so there is nothing to paste. The lines of the payment runs settings page
("At a glance", P586) are `paymentRunGlanceLines(settings)` in 1.169.0.

**What was asked.** The iPhone's Weekly report has an "Invoicing Period" card that lists how the company is paid, above the current
period. The words are written in Swift (Android known issue #794).

| Run mode | Label | Words | iPhone code | In rulebook 1.167.0 |
|---|---|---|---|---|
| Date ranges | "Period 1", "Period 2" … | "1st – 15th of each month", or "26th – 10th of the following month" when it runs over the month end | `InvoicingPeriodResolver.scheduleRows`, `rangeScheduleSummary` | none |
| By weekdays | "Schedule" | "In arrears: Monday to Sunday (of the previous week)" | `OrganizationInvoicingSettings.recurringRunDisplaySummary` | `invoicingToFirestore`'s `recurringPaymentRunSummary` |

**Android then:** once 1.170.0 is synced, shows the rows above the current period, and A35 closes.
