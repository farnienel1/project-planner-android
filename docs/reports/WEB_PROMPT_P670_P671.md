# Web prompt: P670 and P671, a line manager reviewing and signing off a timesheet

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

## P670: one answer for where a sheet stands with its reviewer

**What happens today.** Web (`TimesheetPeriodPage`), the iPhone (`OperativeTimesheetReviewView`) and Android each put the
same page together from about ten rulebook answers: `timesheetWriterIsReviewer`, `timesheetLineReviewActionsAllowed`,
`isTimesheetExported`, `isTimesheetManagerSigned`, `isTimesheetFullySigned`, `isTimesheetAwaitingSignOff`,
`signedTimesheetChangeForPeriod`, `signedTimesheetActions`, `timesheetTotals` (`pendingEntries`) and
`timesheetLateExtrasSummary` (`pending`). How they are joined ("may review", "only late extras wait", "sign again", "not
yet: something needs a decision") is each app's own code. The three agree today; nothing keeps them so.

**Please add to `lib/canonical`, with a rulebook version bump:** one function, for example
`timesheetReviewerStanding({ sheet, documentId, change, reviewer, subjectSelfSigned, timeZone })`, answering:

- `canReview`: the labour lines, price work and expenses may be decided;
- `lateExtrasOpen`: late extras may be decided;
- `signOff`: `none`, `done`, `open` or `again`, with whether it may be pressed and, when not, the words;
- `decisionsPending`: something still needs approving, declining or editing;
- `bookingsReopened`, as `timesheetSnapshotStep` takes it.

Contract samples: waiting for the line manager; an entry pending; signed off; signed off with a late extra pending; the
person's bookings changed (theirs to sign); only the pay changed (the line manager signs again); exported; the person signs
for themselves; a viewer who is not the reviewer.

## P671: the notices after a sign-off as whole rows

**What happens today.** The rulebook has who is told (`timesheetSignedRecipients`, `lineManagerPeerRecipients`), the words of
the notice to the person (`timesheetSignedNoticeText`), the summary (`timesheetPeerSummaryText`) and both ids
(`timesheetNotificationDedupeKey`, `lineManagerPeerNoticeKey`). The rows themselves are built in each app, and the
**other line managers'** notice has its title ("Line manager update") and message ("{name} signed: {summary}") written in
`lib/timesheets/timesheetNotifications.ts` and `NotificationService.swift`. Android sends the person's notice and leaves the
other line managers' out until the words are a rule.

**Please add to `lib/canonical`, with a rulebook version bump:** one function like `timesheetSubmittedNotice`, for example
`timesheetSignedNotices({ subject, signer, signedByName, roster, startDayKey, endDayKey, revision, signedAtMs,
changedByReviewer, payChanged, timeZone })`, answering every row to write: recipient, `type`, `title`, `message`, id,
`deepLinkUserId` and `deepLinkWeekStart`, for the person and for the other line managers.

Contract samples: a first sign-off; signed again (a new id); changed by the line manager; the pay changed; two other line
managers; the person has one line manager; an admin signs.
