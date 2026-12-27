# Rows from branch clock-strip-99

Found in the pictures of the walk through the whole app, 27 Dec 2026.

## docs/ANDROID_KNOWN_ISSUES.md

| 1670 | ~~**A pale page's words ran through the phone's clock while it was scrolled**~~ **Fixed** (branch `clock-strip-99`; the pages with the system's own bar, #140 item 6: a timesheet and its review, price work and expenses, tasks, a job, site audits, insurance and accreditations, job visibility, data health). | The bar scrolls away with the page, and what followed it passed behind the clock, the signal and the battery: "25 Dec 2026" and "£200.00" could not be read there. The iPhone's bar stays. The navy pages had been cured already (#1498). [Certain, seen in the walk's pictures] | The page's own colour stays behind the clock (`BelowStatusBarPage`); the bar itself still scrolls away, as on the navy pages. `StatusBarContentTest.aPalePagesWordsNeverRunThroughTheClock`. |
