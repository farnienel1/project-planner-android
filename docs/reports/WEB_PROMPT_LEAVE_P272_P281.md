# Web prompt: leave exports Android needs (P272, P274, P275, P280, P281)

Paste the block below into a web session. These are proposals for web `lib/canonical`. Each needs a rulebook version
bump. Android then syncs with `scripts/sync-rulebook-from-web.sh` and switches the built features on.

```
Android needs five leave rules added to lib/canonical (rulebook version bump; iOS can then use them too):

P272 ownLeaveRowAction(record, { selfBooks }) -> { action: 'remove' | 'requestCancellation' | 'none' }
  Which of my own leave records offers Remove or Request cancellation. Today iOS decides this in Swift
  (leaveRowAction(for:): approved, no cancellation already asked, not a self-booker). The write builder
  holidayCancellationRequestWriteFields exists but never sees the record. Android's button is built and stays
  off until this ships.

P274 leaveDecisionActions(viewer, record, roster) -> { approve, decline, approveCancellation, keepBooking }
  One definition of "a cancellation request" (the reader and leaveDecisionQueue disagree today).
  Plus holidayDecisionNotice({ kind: 'approved' | 'declined' | 'cancellationApproved', ... }), so the
  requester is told about a decision, in the app and by push.

P275 holidayCancellationRefusalWriteFields() -> { set: { cancellationRequestedAt: null,
  cancellationRequestedByUserId: null }, withWriteMetadata: true }  (Keep booking). Also name approvedAt as
  a server-time field of holidayDecisionWriteFields.

P280 Add 'annual_leave.adjust' to OFFLINE_ACTIONS (decide offline or online-only), so the manager's leave
  adjustment form follows the rulebook rather than the unlisted-action default.

P281 annualLeaveAdjustedNotices export: every notice row (recipient, id, words, relatedId), as
  bookingCreatedNotices does. Also: the form's step and range as constants, a belowZero flag in the preview
  answer, and the form's words as constants ("Adjust leave for this year", "Remaining becomes ... days",
  "... below zero.", "That adjustment could not be saved.", "Success", "Annual leave adjusted for {name}.",
  "Add days", "Take off days", "Reason (required)", "Adjust {name}'s leave", "Save adjustment", "Saving...").

Details: project-planner-android docs/ANDROID_KNOWN_ISSUES.md #182, #184, #185 and #190.
```
