# Rows from branch next-small

## docs/ANDROID_KNOWN_ISSUES.md

| 2006 | **What stands under a calendar on a page moves a little as the calendar's month arrives** (28 Dec 2026; found through a test of GitHub's that missed its button, not seen on a phone). The rulebook gives the month a moment after the page opens, and the space kept for it is 320 dp: a month of five weeks is about 22 dp lower, one of four weeks about 66 dp lower, one of six weeks about 22 dp higher. On Date Overview, on opening it and on coming back from Book labour, a tap on "Book labour" in that moment can miss. Nothing wrong is booked, a second tap works, and going from month to month doesn't do it | After launch: keep the calendar's height steady | `ui/dates/OrganizationDayPicker.kt` (the `.loading` box), `ui/dates/DayPickers.kt`, `ui/deadlines/DeadlineEditScreens.kt`; `DayPickersContentTest` waits for the month |
