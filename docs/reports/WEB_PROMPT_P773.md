# Web prompt: P773, the words for the payment runs in the Weekly report

Paste this into a web session (`project-planner-web`). Best done together with P586, which asks for the same kind of lines on the
payment runs settings page. Android changes nothing on web or the iPhone itself.

**What happens today.** The iPhone's Weekly report has an "Invoicing Period" card that lists how the company is paid, above the
current period. The words are written in Swift, so Android leaves them out (Android known issue #794).

| Run mode | Label | Words | iPhone code |
|---|---|---|---|
| Date ranges | "Period 1", "Period 2" … | "1st – 15th of each month", or "26th – 10th of the following month" when it runs over the month end | `InvoicingPeriodResolver.scheduleRows`, `rangeScheduleSummary` |
| By weekdays | "Schedule" | "In arrears: Monday to Sunday (of the previous week)" | `OrganizationInvoicingSettings.recurringRunDisplaySummary` |

**Please add** a function in `lib/canonical`, for example `paymentRunScheduleRows(settings)`, that takes the stored invoicing settings
(as `parseInvoicing` reads them) and answers the list of `{ label, summary }`, in the order of the runs, with a version bump and a
fixture. If the words should match P586's ("Run 1: work from the 1st – 15th"), choose one wording for both pages.

**Android then:** calls it, shows the rows above the current period, and A35 closes.
