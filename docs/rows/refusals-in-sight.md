# Rows from branch refusals-in-sight

## docs/ANDROID_KNOWN_ISSUES.md

| 1671 | **The app-wide settings (`platformConfig/app`) are not asked for again after a refused read** (27 Dec 2026). [Certain, from the code] `PlatformConfigRepository` has a listener of its own, outside `PlannedListener`, and Firestore ends a listener for good once it answers with an error. Everybody may read that document, so a refusal is unlikely; no signal does not end it | The pay pages could go on saying that the pay details could not be loaded, also after "Try again", until the page is opened anew | After the launch: start it again as every other list is |
| 1672 | **My Timesheets opened from a notification by somebody who is wholly on PAYE now shows the current pay run's card, without a word that they have no timesheets** (27 Dec 2026). [Likely, from the code] Reached the usual way, Timesheets says "Timesheets follow employment type", as the iPhone. It needs an old notification from before their employment type changed | The card opens a sheet with nothing to sign | After the launch: the same sentence on that page |
