# Rows from branch after-478

## docs/ANDROID_KNOWN_ISSUES.md

| 1693 | ~~**A Morning or an Afternoon was counted as custom hours on two pages**~~ (27 Dec 2026; the website chat's list). **Fixed** (branch `after-478`): a timesheet's Edit Hours and Edit booking asked every figure (hours, tiles, breakdown) for the times on the wheels as custom hours, so a Morning of 07:30 to 12:00 said 4.5h where the rulebook pays 4h by its slot; the amount and the save were right. Now every figure is for the hours the save would leave on the booking (`timesheetReviewBookingEditWrites`, `editSlotSave`; a firm's booking `editHoursOnlySave`), as on the website, until the times are changed. The iPhone's main still counts custom hours there (`OperativeCustomHoursSheet.probeBooking`); reported to the website and iPhone chat, 27 Dec | None on Android | The iPhone session takes the same cure |
