# Web prompt: no leave notice to a catalogue row with no account (P500)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.139.0. Android branch `leave-remove-other`
(parity A63, known issue #310) tells a person when a manager books, changes or removes their leave, as the rulebook
says. One case writes a notice nobody can read.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR.
   Android needs no code change: it already asks these exports.

```text
Task: Android proposal P500 (RULEBOOK §13, leave notices). Keep every other answer as it is.

Today: for a leave record with no userId (a catalogue `operatives` row with no account), leaveDecisionRequester(record,
roster) answers { id: <operativeId> }, and holidayDecisionRecipients(requester, actor, roster) answers [<operativeId>].
holidayBookedForYouNotice, holidayCancelledByManagerNotice and holidayDecisionNotice then word a row addressed to that
id, which no account has. The iPhone sends none in that case (OperativeAnnualLeaveCalendarView.resolvedNotificationUserId
finds no account; removeApprovedBooking uses booking.userId ?? person.userId, nil).

Proposal: holidayDecisionRecipients answers no one for a requester that is not a roster account (or the three notice
builders return null for a recipient that is not one), so no app writes an unread notice row. Add a contract case for
a catalogue-only record. Bump the rulebook version and note it in the changelog.

Also (same section): noticePersonName never returns blank (it falls back to "Someone"), so the blank-name wording
the two leave notices hold ("Your manager" / "Manager") can never be reached when an app passes noticePersonName's
answer. Join the two rules: let the notice builders take the person and apply their own fallback, or have
noticePersonName return blank when there is no name or email.
```
