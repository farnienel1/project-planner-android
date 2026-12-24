# Web prompt: P779, one reader for "the invitation this person sent"

Paste into a web session. No rule changes. Found on rulebook 1.167.0. Not needed before launch.

## What happens today

`editUserAccess` takes `invitation: { accepted, invitedBy }` and decides whether a manager with Operatives may change the line
manager of somebody they invited (RULEBOOK §11, "an invitation they sent that is not accepted yet"). No export turns the stored
`invitations` rows into that input, so each app does it itself, the same way:

| App | Where |
|---|---|
| Website | `lib/orgSetup/openInvitation.ts` (`rows.some((data) => data.isUsed !== true)`) |
| iPhone | `FirebaseBackend.loadSentInvitation` |
| Android | `SentInvitations.kt` (`isUsed`, and one that is not used yet when there are several) |

## What is needed

An export in `lib/canonical`, for example `sentInvitationState(rows, senderId)`, that takes the stored rows the look-up returned
and answers `{ accepted, invitedBy }` or `null`, with several invitations settled there. The website uses it in
`openInvitation.ts`; the iPhone and Android then drop their own reading of `isUsed`.
