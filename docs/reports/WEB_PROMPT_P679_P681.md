# Web prompt: the phone's own reminders (P679, P680, P681)

Written 24 Dec 2026 from the Android chat, against rulebook 1.164.0. Android branch `phone-reminders` (parity A77) reminds
on the phone about the material cut-off, a qualification about to run out and deadlines, with the 1.157.0 plans (P243).
These three things are what it still lacks. Nothing waits on them: the reminders work without.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. In the Android chat, type `rulebook <VERSION> merged`.

```text
Task: one rulebook release with Android proposals P679, P680 and P681 (RULEBOOK §13, lib/canonical/localReminders.ts). Keep
behaviour identical to the iPhone today. Own branch, minor version bump, changelog in docs/RULEBOOK.md, build:canonical,
manifest, contract fixtures, tests in canonical.test.ts, iOS hand-off with npm run rulebook:handoff.

P679 — the inbox rows of a deadline's reminder and due morning
Today: iOS NotificationService.syncDeadlineInboxNotifications writes one `deadline_reminder` and one `deadline_due` row per
assignee, with a future `createdAt`, removes them when the deadline is finished, moved or loses that assignee, and builds
their ids in Swift (`deadlineReminder|{deadline id}|{user id}`, `deadlineDue|…`, through its own stable-id function).
Only an iPhone writes them, so a deadline added on web or Android is never listed in anybody's Notifications until an
iPhone opens that job's Deadlines.
Ask: deadlineReminderRowPlan({ deadline, previousDeadline, jobName, organizationId, timeZone, nowMs }) →
{ upserts: [{ documentId, fields }], removes: [documentId] }, using deadlineReminderNotices for the words and times, with
the iPhone's exact ids and field values (check them against rows an iPhone wrote), so every app that saves a deadline can
write and tidy the same rows and none doubles another's. Say in §13 that every app writes them, whether a person already
shown one keeps it as read, and that firestore.rules allow it (they allow both types without actorUserId today).

P680 — the moments of the material cut-off reminder
Today: materialCutOffReminderPlan gives a clock time and ISO weekdays. iOS hands them to a repeating calendar trigger in
the organisation's zone. Android has no such trigger, so it steps the days from organizationWeekDayKeys with
addCalendarDayKeys and asks materialDeliveryInstant for each moment.
Ask: materialCutOffReminderInstants({ plan, nowMs, timeZone, count }) → number[]: the next `count` moments after nowMs, in
order, in the organisation's zone, right on clock-change days. Fixtures: a week across each London clock change, a
Saturday-only addition, New York, and nowMs exactly on a moment (that one is left out).

P681 — until when a late reminder may still be shown
Today: nothing says so. iOS leaves a missed local notification to the phone. Android shows a missed one when the phone starts
again; it drops "Deadline due today" and the material cut-off at the organisation's next midnight, asked as addCalendarDayKeys
+ organizationDayStartMs, and has no end for the other two.
Ask: an `endsAtMs` (number or null) beside `fireAtMs` on each deadlineReminderNotices and qualificationExpiryReminders row,
and on P680's moments: the organisation's next midnight for `deadline_due` and the cut-off; for `deadline_reminder` the
due-morning notice's moment, and for a qualification the next window's, unless the owner says otherwise. State it in §13.
```
