# Web prompt: P671, a line manager signing off a timesheet (P670 has its own file)

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

## P670: one answer for where a sheet stands with its reviewer

Moved, shorter and checked again against the code of 24 Dec: `docs/reports/WEB_PROMPT_P670_P498.md`.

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
