# Rows from branch own-sheet-rest

## docs/ANDROID_PARITY_CHECKLIST.md


## docs/ANDROID_KNOWN_ISSUES.md

| 642 | ~~The note to the line manager on your own timesheet (A65) can be read on Android, not written~~ **Built** (branch `own-sheet-rest`) | "Note to manager" stands under "Add to this timesheet" on a sheet a line manager counter-signs, and saves by itself | What differs from the iPhone is known issue #779. |
| 779 | "Note to manager" (A65) saves differently from the iPhone: (1) one save a second and a half after the last letter, not one at each letter; signing waits until it is saved; (2) a note that could not be saved is kept on this phone and sent with "Try again", when the sheet is opened again, or by itself when the phone comes back online while the app is open; it goes with a sign-out; (3) when another device changed the note meanwhile the person chooses which one stays; the iPhone and web write theirs over it; (4) on an exported sheet and on a line manager's draft update the note is read only. For the exported sheet the security rules decide it: they refuse any change the person makes to it after the export, so Android shows the note without letting them type, because the save would be refused; the iPhone lets them type and the save fails. Whether a sheet is exported, read as those rules read it, is the rulebook's `timesheetSignaturesFrozen`; the draft update is `timesheetRevisionDraftState` | No note is lost without a word | Android's choice, for the owner to say if he wants the iPhone's. |
