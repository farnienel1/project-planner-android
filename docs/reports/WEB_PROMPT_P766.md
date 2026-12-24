# iOS prompt: P766 ("Create manager…" on a job form)

Paste into an iOS session. Nothing changes on Android or the website. Found on rulebook 1.167.0 while finishing Android's job forms (A40).

## What happens today

- **iPhone:** the Managers list on Create project, Create small works and Edit job ends with "Create manager…". It opens "New Manager" (`CreateManagerView`) and saves a `managers` row with no account behind it.
- **Website:** the same page was taken away. `/dashboard/managers/new` sends you elsewhere, because staff are invited from Manage users.
- **Rulebook:** `jobManagerCandidates` offers only people whose account is accepted. So the manager just made on the iPhone cannot be picked for the job. No function creates such a row (`managerRowWriteFields` only updates one).
- **Android:** the shortcut is left out, as on the website (known issue #781).

## What is needed

Take "Create manager…" and `CreateManagerView` off the iPhone's job forms. A new manager is added with Add user, and can be picked for the job once they accept the invite, as on the website and Android.

If the shortcut should stay instead, it should open Add user on all three apps; then who sees it and its words belong in `lib/canonical` first.
