# Web prompt: P766 ("Create manager…" on a job form)

A question for the owner first, then an iOS or web job. Found on rulebook 1.167.0 while finishing Android's job forms (A40).

## What happens today

- **iPhone:** the Managers list on Create project, Create small works and Edit job ends with "Create manager…". It opens "New Manager" (`CreateManagerView`) and saves a `managers` row with no account behind it.
- **Website:** the same page was taken away. `/dashboard/managers/new` sends you elsewhere, because staff are invited from Manage users.
- **Rulebook:** `jobManagerCandidates` offers only people whose account is accepted. So the manager just made on the iPhone cannot be picked for the job. No function creates such a row (`managerRowWriteFields` only updates one).
- **Android:** the shortcut is left out (known issue #781).

## The question

1. **Recommended:** take "Create manager…" off the iPhone. A new manager is added with Add user, and can be picked once they accept the invite.
2. Or keep a shortcut that opens Add user on all three apps. The person still cannot be picked until they accept.

If the answer is 2, please add who sees the shortcut and its words to `lib/canonical`, so the three apps say the same.
