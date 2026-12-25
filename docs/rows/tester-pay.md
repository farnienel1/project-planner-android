# Rows from branch tester-pay

## docs/ANDROID_KNOWN_ISSUES.md

| 990 | **Timesheets for a line manager, first look (A66, A67, branch `tester-pay`): what still differs from the iPhone** | [Certain, read in the Swift] (1) While an export is sending, Android says "Sending timesheets…" above the lists, on every tab and when the page is opened again. The iPhone says it only on the button. Android needs the line because a sheet leaves Signed off the moment it is exported and the button goes with the last one; the iPhone reads its list again only at the end. (2) Under a grey "Sign off & finalise" Android says what is still being read in the rulebook's words ("Loading bookings…"); the iPhone says "Checking the bookings on this timesheet…". (3) The export button is drawn once the page knows whether it may be pressed; the iPhone draws it at once. | (1) and (2) stay: none misleads. (3) Draw the button grey until then, if a tester ever sees it missing. |
