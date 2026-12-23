# Web prompt: the overtime notices' row id and names (P573)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.147.0. Android branch `booking-rules-144`
(parity A32, known issues #493 and #72 (3)) sends the overtime reopen notice with `overtimeReopenedNotifications`.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below. It asks you one question (b).
2. Let it finish, get its independent review, and merge it when the checks are green.
3. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR.

```text
Task: Android proposal P573 (RULEBOOK §25 "Who hears that a line reopened", §13 "A person's name in a notice").

(a) overtimeReopenedNotifications (1.146.0) gives each row whole except its id. iOS writes it with a random id, so a
    retry or a second replay of a queued change can write the notice twice. Android makes the id itself:
    notificationDocumentId("overtimeReopened|{changeId}|{bookingId}|{recipientUserId}"), where changeId is one id per
    change (the queue entry's id for a change made offline). Proposal: the builder takes changeId and gives each row its
    id, as bookingCancelledNotices does, with a contract ruleCall for it. Without a changeId it answers as today.
(b) Owner question: who returned the overtime, when that person has no name saved. §13 (1.134.0, row 14) says a person in
    a notice is noticePersonName: their name, else their email. lib/overtime/overtimeData.ts and the iPhone pass
    overtimeReturnedMessage the first name and surname or nothing, so the person reads "Your line manager has returned
    your overtime request" (or "An admin…"). Android passes the email. Option 1: noticePersonName, so the email shows, as
    §13 says. Option 2: keep "Your line manager" / "An admin" and say so in §13. Put the answer in the rulebook, with a
    contract ruleCall, and make web follow it. Bump the version and the changelog.

Also for the iPhone: NotificationService.notifyOvertimeLineReopened decides the types, the deep link and the PAYE check in
Swift. It should call overtimeReopenedNotifications.
```
