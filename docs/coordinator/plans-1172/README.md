# Plans for rulebooks 1.168.0 to 1.172.0 (24 Dec 2026)

What to build when 1.172.0 is on web `main` and in Android's mirror, screen by screen. Written on 24 Dec by reading web's branch
`claude/release-af-1172`, the iPhone and Android; **no code was written for them**. Nothing here may be built before the version is merged on web
and synced (`AGENTS.md`). Web's branch may still change: check every name and shape against the merged manifest first.

| Plan | What | Can be ✅ after it |
|---|---|---|
| `G1.md` | Bookings waiting on the phone (`offlinePendingBookingOverlay`) | A28, A29, A30 |
| `G2.md` | Timesheets (`timesheetEntryRowsForSave`, `timesheetSavePlan`, `timesheetDecisionsApply`) | A67, if the owner accepts P671 as a written difference |
| `G3.md` | Overtime words, payment run lines, exported versions | A35 |
| `G4.md` | Leave: the other line managers' notices, the allowance | A61, A62, A63 |
| `G5.md` | Task search, deadline history, reminders | A77 |
| `G6.md` | Catalogue figures, stored files, reporting a file, document search | A24, A50 |
| `G7.md` | Profile, role counts, qualifications, Super Admin | A18, A70 (and P789, the logo letters) |
| `G8.md` | Schedule words, online Replace, variation numbers, second company | none; closes known issues |

That is 12 screens, 13 with A67. The rest of A27, A42, A43, A54, A56, A59, A65, A68, A76 and A81 waits for rules that are in none of the five.

**Already built from these plans, because it needed no new rule** (#425 and the batch after it): Start / Complete / Reopen, the pencil and "Annual
leave approvals" on Tasks; a site audit photo in the app's viewer and "Image N"; the numbered steps, day menus and PAYE grid on Payment runs; the
person's leave and the empty sentence on Review timesheet. The logo letters were built and taken out again: the iPhone and web differ (P789).

**Order:** G6 before G7 (both change `QualificationsEditorScreen.kt`); in G8, P688, P718, P727 and P658 first, P712 and P713 after G1 is merged;
A42 on its own branch, A43 and A77 together on another. From `use-rulebook-1167` take only what G2 says.
