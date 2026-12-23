# Web prompt P597: money on the timesheet PDF is never shortened (23 Dec 2026)

Written from the Android chat (branch `timesheet-export-143`, A66), against rulebook 1.148.0.

**Why:** [Certain, read in the code] web `lib/timesheets/invoicePdf.ts` draws each row's amount with
`text(money(line.amountText), MARGIN + tableWidth - 64, y + 26, 11.5, true, 56)`, the total with
`text(money(document.totalText), MARGIN + tableWidth - 90, y + 28, 14, true, 74)` and each value under a label with
`text(value, x, rowY + 14, 12.5, true, col)`. `clip` then cuts anything wider with "…". "CA$1,234.56" needs 67.8 pt in a
row and 82.5 pt in the total, and "Rate not set" needs 80.1 pt, so they print cut. The iPhone's `InvoicePDFBuilder` row
amount has the same limit. Android draws them whole now.

## For the owner

1. Open a **web** chat in `project-planner-web` and paste PART A.
2. Do the same in an **iPhone** chat for its `InvoicePDFBuilder` (the row amount).

---

## PART A: paste into the web chat

In the invoice-family PDFs (`lib/timesheets/invoicePdf.ts`, `lib/pdf/invoiceFamilyPdf.ts`), money is never shortened:

1. A row's amount and the total end at the table's inner right edge (8 pt and 16 pt in) and are drawn at a smaller
   size until the whole text fits the room left of them (a row: from 10 pt after the details; the total: from 16 pt
   after its label). Never "…".
2. A value under a label (the revision note "REV 1 · +£44.12 from the previous version", the period) wraps to two
   lines, as the iPhone's 30 pt box does, drawn smaller when two lines do not hold it.
3. Notes wrap onto as many lines as they need.
4. Golden tests with "CA$12,345.67", "kr 12,345.67" and "Rate not set" that the drawn text is whole.

Only the date and the job number in a row may still be cut with "…".
