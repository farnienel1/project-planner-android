# Web prompt: P784, one answer when the email service refuses some addresses of a quote or order

Paste into a web session. No change to what the website does. Found on rulebook 1.167.0. Not needed before launch.

## What happens today

The email service can take a materials quote or order for some addresses and refuse others. The owner decided on 3 Nov that a
refused address is named, with the reason, and never passed over in silence (the comment in
`components/projects/materials/MaterialsSendListSheet.tsx`). No export in `lib/canonical` holds that decision, and
`docs/RULEBOOK.md` §16 only says that addresses are compared by `materialRecipientEmailKey`. So the apps differ:

| App | The sender is told | The send record names | "Sent to N" |
|---|---|---|---|
| Website | Yes: "Not sent to a, b: reason" | Only those it reached | Those it reached |
| Android (branch `launch-audit`) | Yes, the same words, from the email function's answer | Everybody, until this export exists | Those it reached (the function's count) |
| iPhone | **No**, it is only logged (`FirebaseBackend.swift`) | Everybody | Everybody |

On every app the lines become sent when at least one address got the email. When all are refused, nothing is recorded, no line
changes and the sender sees "Email not sent: reason" (read in the code for the website and Android; the iPhone shows the
email function's error).

## What is needed

An export in `lib/canonical/materialSend.ts`, for example `materialSendOutcome({ recipients, refused })`, where `refused` is
`[{ email, reason }]` as the email service answered, that returns `{ reached, message }`: the recipients the send record names and
the sentence for the sender, or null when nobody was refused. The website uses it in `MaterialsSendListSheet.tsx` with no change
to what people see. Add the sentence and the 3 Nov decision to RULEBOOK §16 and a fixture with none, some and all refused.

Also worth doing: on a part-refused send, `functions/email/handler.js` answers the refused addresses (`failed`) without the
reason it holds in `failures`, so the website and Android can only say "The email was not sent". Adding `failures` to that answer
would let every app give the real reason. The owner deploys functions.

Then: Android passes the function's answer to it and records those reached (`MaterialRequestSender.kt`), and an iOS session does the
same and tells the sender.
