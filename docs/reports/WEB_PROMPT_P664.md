# Web prompt: P664 (telling the other line managers about a leave decision)

Paste into a web session. Android found it on rulebook 1.164.0.

When one line manager approves or declines leave, the iPhone tells the person's other line managers. Android does not, and RULEBOOK §13 (`line_manager_peer_update`) says the website does not either. The rulebook says who is told (`lineManagerPeerRecipients`) and how the notice's id is made (`lineManagerPeerNoticeKey`). It has no words for a leave decision, so they exist only in the iPhone's own code (`NotificationService.notifyLineManagerPeerAction`): the title "Line manager update" and a message like "Pat Lee approved Jo Smith's annual leave request. 12 Jan – 16 Jan". Part of that text is also part of the notice's id, so an app that words it differently would send the same news twice.

Please add one function, for example `lineManagerPeerLeaveNotices({ subject, actor, roster, organizationId, holiday, decision })`, that returns one row for each person to tell, ready to save, as `materialAddedNotices` does: `id` or the key it is made from, `type`, `title`, `message`, `userId`, `actorUserId`, `relatedId`, `dayKey`.

Please decide, and put it in the rulebook:

1. Which decisions tell them: approve and decline only, or also an accepted or refused cancellation, approved leave a manager removes, and leave a manager books for somebody?
2. Is a decline worded with its reason, or without it?
3. How are the days written in the message, and in which time zone? The id contains them, so all three apps need the same text.
4. Does the website start sending it too?

Please also give the contract samples and the rulebook version, so all three apps can take it together. Until then Android tells only the person whose leave it is (known issue #203).
