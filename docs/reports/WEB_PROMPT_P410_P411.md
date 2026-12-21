# Web prompt: someone else's leave — notices and Remove (P410, P411)

Written 20 Dec 2026 from the Android chat, against Android `main` (rulebook mirror 1.131.0). Android branch
`leave-book-for-person` (parity A63, known issue #310) books and changes a Team person's leave from their calendar;
these two rules are what it still lacks, because only the iPhone decides them today (in Swift).

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR, then
   adds Remove and the notices.

```text
Task: one rulebook release with Android proposals P410 and P411 (someone else's annual leave, RULEBOOK §9, §13). Keep
behaviour identical to the iPhone today. Own branch, minor version bump, changelog in docs/RULEBOOK.md, build:canonical,
manifest, contract fixtures, tests in canonical.test.ts, iOS hand-off with npm run rulebook:handoff.

P410 — the person's notice when a manager or admin books, changes or removes their leave
Today: iOS NotificationService.notifyAnnualLeaveBookingConfirmation (after OperativeAnnualLeaveCalendarView
bookSelectedDay and saveBookingChange) writes holiday_booked_for_you, and notifyAnnualLeaveCancelledByManager (after
removeApprovedBooking) writes holiday_cancelled_by_manager. NOTIFICATION_CATALOG names both types and their recipients
(holidayDecisionRecipients) but no export words the row, so Android writes none.
Ask:
(a) holidayBookedForYouNotice({ holidayId, recipientUserId, bookedByName, startDayKey, endDayKey, timeSlot }) and
    holidayCancelledByManagerNotice({ holidayId, recipientUserId, managerName, startDayKey, endDayKey, timeSlot }) →
    { id, type, title, message, userId, relatedId } | null, shaped as holidayDecisionNotice (notificationDocumentId key,
    holidayDecisionDateText for the dates), with iOS's titles and messages. Nobody for a ghost (ghostLeaveBooking.notify).
(b) Which Operatives row belongs to an account (iOS AnnualLeavePersonBuilder.candidateRows matches it by email, else a
    converted ghost's row by id), so leave booked for someone carries the same operativeId on every platform.

P411 — removing someone else's approved leave from their calendar
Today: iOS "Remove this annual leave day" (OperativeAnnualLeaveCalendarView.changePanel → removeApprovedBooking →
HolidayStore.deleteBooking), shown only when canDecideLeave allows; confirm "Remove annual leave?" / "Are you sure you
want to remove this user's annual leave booking? It has already been approved and booked in." (HolidayChrome
AnnualLeaveRemoveBookingConfirm), then "Annual leave deleted.".
Ask: an OFFLINE_ACTIONS id for it (online only, as approvals.annual_leave), and the confirmation and success words as
exports, so Android can build it without copying Swift. Pairs with P300 (a), removing your own leave.
```
