# Web prompt: P820 and P821, pay figures and PDFs that do not say the same

Paste this into a web session (`project-planner-web`). Read in the code on 25 Dec 2026 at rulebook 1.178.0. The three apps do the
same today, so each point is a shared rule. Two of them (P820 (a) and P821 (b)) need the owner's answer first.

## P820: what is sent to payroll must say what is not accepted

### (a) A crossed claim in the report: the owner decides

`payeClaimReportSnapshot` adds every item in the range (`payeClaimsTotal`), and the report's PDF (`payeClaimReportRows`) says nothing
of the review. An expense of £120.00 that a reviewer crossed is in the total like any other.

RULEBOOK §26 says the review is optional, "informs the accounts team and never gates the report". The accounts team only sees the PDF,
and the PDF does not carry it.

**Question for the owner:** in the report, should a crossed item

1. stay in the list, marked "Rejected", and out of the total (suggested), or
2. stay in the list and the total, marked "Rejected", or
3. stay as today?

For 1 or 2 the saved copy needs each item's review state when it is made (`payeClaimReviewState`), `payeClaimReportRows` its word
(`PAYE_CLAIM_REVIEW_STATE_LABELS`), and for 1 the page's own total has to leave it out too, so page and PDF agree. A copy saved before
has no state and stays as it is. The server's check of a saved claims report has to count the same way.

### (b) An overtime report that is out of date

The page works it out from the live lines (`overtimeReportOutOfDate({ report, lines })`) and shows "Out of date". The PDF's notice
(`overtimeReportRows`: `outOfDate`, `outOfDateNote`) only looks at a mark on the saved copy (`outOfDate`, `outOfDateAt`), and nothing
was found that writes that mark. So the PDF shared from a report the page calls out of date says nothing.

**Needed:** `overtimeReportRows` takes the answer from the caller, for example an option `outOfDate: boolean`, used as well as the mark.
Each app then passes the answer its page already shows. No new words.

**Contract samples:** no option and no mark (as today, no notice); option true; mark on the copy and option false (still the notice).

## P821: a self-employed person's timesheet entries

### (a) Declined entries in the read-only total

Users → a self-employed person → Price work or Expenses says "Total … · read-only, from their timesheets". `timesheetClaimRows` keeps a
declined entry at its full amount (`managerRevisedAmount ?? amount`; a decline stores no revised amount), and `payeClaimsTotal` adds it.
The timesheet, its PDF and the exported total leave it out (`timesheetInvoiceRows`).

**Needed:** the row's amount is what is paid, `timesheetEntryEffectiveAmount(managerDecision, managerRevisedAmount, amount)`, so a
declined entry counts 0. The row keeps `managerDecision`, so an app can still say "Declined".

**Contract samples:** an approved, an edited, a declined and a "declined, changed since" entry of the same amount, with the total.

### (b) Evidence pages after an exported timesheet: the owner decides

RULEBOOK §8 (1.45.0): "the invoice PDF: one page per piece of evidence after the invoice" (`timesheetEvidencePages`). The person's own
PDF has those pages. The PDF an administrator exports, emails and downloads again does not, on the website (`TimesheetsScreen.tsx`), the
iPhone (`TimesheetExportHelper.makeSheetPDF`) or Android.

**Question for the owner:** should the exported PDFs have the evidence pages too? They make each file larger, so more of them would be
sent as a link instead of an attachment. If not, §8 should say that only the person's own PDF has them.

## After it is on web main

Android takes P820 (b) and P821 (a) with its sync and one call each. The others follow the owner's answer. The iPhone needs the same.
