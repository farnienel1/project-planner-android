# Web prompt: P792, the other line managers hear about only one of two people off on the same dates

Paste into a web session. Found on 24 Dec 2026 in the review of rulebook 1.169.0 on Android; read in the code, not tried.

`leaveDecisionPeerNotices` (`lib/canonical/leaveDecisions.ts:251`) makes a notice's id from who decided, the dates, the verb and who is told
(`lineManagerPeerNoticeKey`). The person whose leave it is, and the leave record, are not in it. So when a manager approves two people for the
same dates, such as a Christmas shutdown, both notices get the same id: Android and the website skip an id already stored, and the other line
managers hear about the first person only. The iPhone builds the same id; whether it skips or overwrites was not looked at.

**What is needed:** the holiday's id in the key for a leave decision, as a counter-sign has `signedAtMs`. The key without it stays for older
builds. A test: two people, one decider, the same dates and verb, two different ids for one recipient. All three apps take it from the rulebook.
