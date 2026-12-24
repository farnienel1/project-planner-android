# Rows from finish-batch-12 (found by the security rules tests)

## docs/ANDROID_KNOWN_ISSUES.md

| 840 | **Cancel changes leaves an expense or price work at £0 when the line manager had declined it** (A67). They approve it, sign the sheet off, press Make changes, decline it, then Cancel changes: it still pays £0 and the sheet asks to be signed off again | [Certain, read in all three; seen in Android's rules test] The same on the website and the iPhone. The decision is stored in the review map and on the entry; the rulebook's `timesheetReviewerUndoPlan` puts back the first only, and `timesheetEntryDecision` takes the entry's own value when it pays less. A declined one that was given an amount is put back right | P785 (`docs/reports/WEB_PROMPT_P785.md`): the plan answers the entry's own value too. Until then the line manager sets the full amount again with ⚙ and signs the sheet off again |
