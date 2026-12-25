# Rows from branch rules-left

Proposals that still read as open, though the rulebook answers them and Android asks it (checked against 1.179.0).

## docs/ANDROID_PARITY_CHECKLIST.md

| P47 (new) | ~~The switcher's rows~~ **Done**: `organizationSwitcherRows` (1.124.0) gives the order, the words and which companies can be opened; Android's Switch organisation asks it | Switch organisation |
| P169 (new, known issue #114, for web then iOS) | ~~On-site hours ("15h on site" in the booking editor's glance)~~ **Done** on Android: `bookingOnSiteHours(start, end)` (1.127.0, P211). Left: the iPhone still works it out in Swift (`BookingHoursEditSheet.onSiteHours`) | iOS |
| P340 (new, A48 material lines, known issue #240) | ~~**Who may edit or delete a material line**~~ **Done** on Android: `canManageMaterialLine` (1.156.0) | Materials (A48) |
| P402 (new, A49 email, known issue #300) | ~~**A one-off row's address**~~ **Done** on Android: `materialOneOffRecipient` and `materialOneOffNeedsName` (1.147.0) | Materials Send list |
| P403 (new, A49 email, known issue #300) | ~~**An address added twice**~~ **Done** on Android: `materialOneOffRecipientsWith` (1.160.0) puts the new row in place of the old one | Materials Send list |
| P404 (new, A49 email, known issue #300) | ~~**The send's write values**~~ **Done** on Android (branch `rules-left`): `materialSendStatusUpdate` and `materialSendRecordCreateDocument` (1.147.0) give the fields and name the ones stored as Timestamps; Kotlin named them itself before. What is stored is the same. The iPhone still names them in Swift | Materials Send list |
| P405 (new, A49 email, known issue #300) | ~~**Retries**~~ **Done** on Android: `materialSendRetryStep` (1.147.0). The iPhone's own `MaterialRequestSendRetry` stays until an iOS session takes the rule | Materials Send list |
| P496 (new, A65, known issue #405) | ~~A rulebook constant for the pay-rate history collection~~ **Done**: `PAY_RATE_HISTORY_COLLECTION` (1.151.0), used on Android | Timesheets |
| P510 (new, A49 resend review, known issue #420) | ~~**A material line's status in words**~~ **Done** on Android: `MATERIAL_STATUS_LABELS` (1.157.0) on the Materials page, the Send list and "Review materials" | Materials, Send list |
| P769 (new, A68, known issue #72) | ~~**Two texts of the overtime pages**~~ **Done** on Android: `overtimeLineDetailText` and `overtimeRequestLineText` (1.172.0) | Overtime |
