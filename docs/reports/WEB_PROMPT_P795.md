# Web prompt: P795, which total a reviewer sees on an old exported timesheet nobody signed off

Paste into a web session. Found on 24 Dec 2026 in the review of Android's take-up of `timesheetDecisionsApply` (P764, rulebook 1.171.0);
read in the code of all three apps, not tried. **It starts with a question for the owner.**

**Which timesheets:** exported, with no line manager's signature and no signed copy stored (`weeklyReportOverride`), not a revision, and with a
decision on its price work or expenses. That is an older export. When a line manager or admin opens one:

- **The website** totals the amounts as **decided**, on purpose. `components/timesheets/TimesheetPeriodPage.tsx`, `shownTotals`:
  `decided: decisions.inTotals || (mode === 'review' && viewerIsReviewer)` ("Review of #413: a reviewer viewing an exported sheet keeps the
  decided totals they saw before 1.71.0").
- **The iPhone** (`InvoicingView.swift`, `reviewTotals`) and **Android** (`ManagerSheetBuilder`) total the amounts as **submitted**.
- All three strike the declined entry through in the list, so on the two apps the list and the total do not agree.

**An example:** a £40 expense was declined, then the sheet was exported. The website's total leaves the £40 out. The two apps count it.

**The rulebook says both.** `timesheetDecisionsApply(sheet).inTotals` answers `false` for this sheet (submitted). RULEBOOK §8 "Timesheet totals"
and the comment on `timesheetTotals` (`lib/canonical/timesheetTotals.ts`) say `decided` is used for "a reviewer's screen".

**The question for the owner:** on such a sheet, should the reviewer's total be what was **decided** (the £40 left out, as the website) or what
was **submitted** and exported (the £40 counted, as the iPhone and Android)?

**What is needed**

- One function's answer for every app. If "decided": `timesheetDecisionsApply(sheet, { reviewing: true })` (or a function beside it) answers
  `inTotals: true` for a reviewer's page, and the website's own `|| (mode === 'review' && viewerIsReviewer)` goes. If "submitted": the
  website's own condition goes, and RULEBOOK §8 and the comment on `timesheetTotals` name this one exception.
- The person's own page stays as `timesheetDecisionsApply` answers it today.
- Contract cases: this sheet with a declined expense, as the person and as the reviewer; the same sheet with a line manager's signature; the
  same with a signed copy; the same as a revision. The last three are `decided` for both.
- Android and the iPhone take the answer after their sync. Android passes `timesheetDecisionsApply`'s answer on already, so only its reviewer's
  page changes.
