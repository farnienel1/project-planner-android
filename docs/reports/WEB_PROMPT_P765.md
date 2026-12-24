# Web prompt: P765, the lines under a grey "Generate Timesheet"

Paste into a web session (`project-planner-web`). Found while building the person's own document on Android (parity A65).

**Today.** Whether the document may be made is the rulebook's (`isTimesheetFullySigned`, `signedTimesheetActions(change).mayGenerateInvoice`,
`timesheetSnapshotNeedsRebuild`). Which line explains a grey button, and its words, are written three times: `TimesheetPeriodPage.tsx`,
the iPhone's `MyTimesheetView` (`InvoicingView.swift`) and Android's `OwnDocumentOffers`, which waits on its branch for this answer. The question before a document with a blank
UTR ("Before you generate your timesheet") is in the apps too.

**Ask.** One function in `lib/canonical` beside `TIMESHEET_GENERATE_LABEL`, of the signed fields, the change, whether a line manager
counter-signs and whether the signed copy needs a rebuild, which answers `{ allowed, message }` with these lines as they read today:

1. Not signed, a line manager signs after them: "Add any expenses or price work, then sign your timesheet. Your line manager will counter-sign before you can generate it."
2. Not signed, they sign for themselves: "Add any expenses or price work, then confirm and approve your timesheet to unlock Generate Timesheet."
3. Signed, waiting for the line manager: "Timesheet pending manager signature — Generate Timesheet unlocks after your line manager counter-signs."
4. Must be signed again: "Re-sign your timesheet to generate it."
5. Being rebuilt (web only today; the iPhone generates): the two lines of `TimesheetPeriodPage`. Decide whether the iPhone waits too.

And one constant each for the blank UTR question's title and text. Version bump, contract examples for each line, then the iPhone and Android take it.
