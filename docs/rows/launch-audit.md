# Rows from branch launch-audit

Launch checks 7.7 (no dead buttons) and 5.4 (nothing for testing in the release build). The report is
`docs/reports/LAUNCH_AUDIT_24DEC.md`.

## docs/ANDROID_KNOWN_ISSUES.md

| 830 | **The release app wrote email addresses in the phone's own log** (launch check 5.4). [Certain] When the email service refused an address on a materials quote or order, `MaterialRequestSender` logged the address; five clean-up errors were logged with their own words, which can hold a record's path. **Fixed** (branch `launch-audit`): the log now holds the number of refused addresses and the kind of error only, and `MaterialRequestSenderTest` and `ReleaseHasNoTestPartsTest` guard it. Crash reports never held them (`CrashReportScrub`) | Any test build made before this fix still does it. The log stays on the phone; other apps can't read it | None once the next build is out. |
| 831 | **Nobody is told when the email service refuses one address of a materials quote or order** (A49). [Certain] The page says it was sent to everybody ticked (`recipientCount`), and the refused address is only counted in the log. The iPhone does the same (`MaterialsSendListSheet.swift:743`, `FirebaseBackend.swift:11504`) | One supplier may never get an order that the app says was sent | Owner: should all three apps say which address was refused? The words would be a rulebook sentence first. Until then, ask the supplier to confirm an order. |
| 832 | **Quick Add's Full day, AM and PM can be greyed out with no reason beside them** (A17). [Certain] It happens only when the rulebook gives no half-day times for the company's working hours (`halfDayWindows` has no answer). iOS turns the same three off without a reason (`slotClocks`) | Custom can still be used | The reason would be a rulebook sentence: a proposal, if the owner wants it. |
