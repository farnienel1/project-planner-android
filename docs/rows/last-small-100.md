# Rows from branch last-small-100

## docs/ANDROID_KNOWN_ISSUES.md

| 1671 | ~~The app-wide settings (`platformConfig/app`) are not asked for again after a refused read~~ **fixed** (27 Dec 2026, branch `last-small-100`): the listener is attached again after 2, 4, 8 … 60 seconds, as every other list is (`PlatformConfigAskedAgainTest`) | None | None |
| 1672 | ~~My Timesheets opened from an old notification by somebody who is wholly on PAYE now shows the current pay run's card~~ **fixed** (27 Dec 2026, branch `last-small-100`): "Timesheets follow employment type" stands there, as on Timesheets; the runs they have stay in the list | None | None |
