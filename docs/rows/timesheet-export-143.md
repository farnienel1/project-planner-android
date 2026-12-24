# Rows from branch timesheet-export-143

## docs/ANDROID_PARITY_CHECKLIST.md

| P597 (new, A66 timesheet PDF, known issue #412) | **Money on the timesheet PDF is never shortened.** Web `lib/timesheets/invoicePdf.ts` cuts the row amount to 56 pt, the total to 74 pt and each value under a label to its column with "…", and the iPhone's `InvoicePDFBuilder` row amount is cut the same way, so "CA$1,234.56" (67.8 pt in a row, 82.5 pt in the total) or "Rate not set" (80.1 pt) prints cut. Proposal: one drawing rule for the invoice family's PDFs on all three apps: the amount and the total end at the table's inner edge and are drawn smaller until whole, a value under a label wraps to two lines (smaller if needed), notes wrap. Android does this now (`TimesheetPdf.kt`). Paste-ready: `docs/reports/WEB_PROMPT_P597.md` | Timesheet PDF |

## docs/ANDROID_KNOWN_ISSUES.md

| 412 | The timesheet PDF draws money whole where web and the iPhone cut it (A66) | Android: a row's amount and the total end at the table's inner edge and are drawn smaller until whole; a value under a label (the revision note) wraps to two lines, smaller if needed; notes wrap. Web (`lib/timesheets/invoicePdf.ts` `text(…, maxWidth)` → `clip`) and the iPhone's row amount cut them with "…" at 56 / 74 pt and the column width | Proposal P597 (`docs/reports/WEB_PROMPT_P597.md`): the same rule on web and the iPhone. |
