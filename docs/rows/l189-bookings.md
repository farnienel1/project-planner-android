# Rows from branch l189-bookings

## docs/ANDROID_KNOWN_ISSUES.md

| 1290 | ~~Without a signal Daily Overview can stay at "Loading…"~~ **Fixed** (rulebook 1.185.0 `dailyOverviewMayPublish`, P817 b; branch `l189-bookings`) (A26, `DailyOverviewData`) | The day shows the bookings that have come, as the website: until the rulebook lets people be named as unbooked and the bank holidays are there, the figure is "…", nobody is named and the leave cover card waits. Home's card waits for the bookings (RULEBOOK §6). A day with nothing on it so far still says "Loading…": the list on its way may hold its bookings, where the website says there are none | The iPhone names everybody as unbooked until the bookings arrive (for an iOS session) |
