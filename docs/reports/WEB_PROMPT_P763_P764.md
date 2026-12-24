# Web prompt: P763 and P764, two gaps found while Android took rulebook 1.167.0

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself. Checked against web
`main` at rulebook 1.167.0.

```text
Two small rulebook changes from the Android app, both about the person's own timesheet (RULEBOOK §8). Follow the repo's own
process: lib/canonical first, contract examples, a version bump, a review.

P763. timesheetSavePlan can blank a note on a first signature.
- Case: Sam opens a pay run with nothing stored yet, so the page has `loaded: null`. From another phone Sam saves only a note, so
  the server now has { userId, weekStartKey, weekEndKey, managerNote: "From another phone" }. Sam signs on the first phone.
- Today: the plan writes managerNote: '' (the page's own empty note) over it. With `loaded` given, the same plan keeps the stored
  note, because the person did not change it.
- Wanted: with `loaded: null`, a stored note the person did not change on the page is kept. If they did write one, theirs is saved.
- Please check price work, expenses and late extras stored in the same moment too, and add a contract example for each.
- Android always passes the sheet on the page as `loaded`, the empty one too (`timesheetLoadedSheet` of nothing), so it keeps the note. An app that
  passes null for "nothing stored" loses it; please check that the web page and the iPhone do not.

P764. Whether the line manager's decisions count on the person's own sheet should be a function.
- §8 (1.167.0) says it in words: they count on every sheet that is not exported; an exported sheet no line manager signed keeps the
  figures it was exported with. TimesheetPeriodPage works it out itself:
    decisionsApply = managerHasSigned || !draft.exportedAt || figuresDraft.weeklyReportOverride != null
  and passes it to timesheetLineAmountShown, the entries' struck amounts and the mode of timesheetTotals.
- timesheetInvoiceRows already works it out from the sheet when applyLabourReviews is missing, but without the signed copy case.
- Wanted: one function of the stored sheet (for example timesheetDecisionsApply(sheet)), used by TimesheetPeriodPage and by the apps, so
  that no app writes the condition. Contract examples: not signed; signed off; exported without a line manager; exported with a
  signed copy; a revision.
- Android waits for it: until then its own page shows the amounts entered until the line manager signs (known issue #777), and the person's own
  document is not offered (#699).
```

**Android then:** sync the rulebook, use the function on the person's own page, and bring in the document from branch `use-rulebook-1167`
(P764, with P765). Nothing changes for P763: `OwnTimesheetSignRulesEmulatorTest.aNoteFromAnotherPhoneIsKept` holds the case already.
