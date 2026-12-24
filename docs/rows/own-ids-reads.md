# Rows from branch own-ids-reads

## docs/ANDROID_PARITY_CHECKLIST.md

| P727 (new, bookings and annual leave, known issue #730) | **An operative working in a second company with an old login sees no bookings and no leave there.** Their own users document lists the old login (`formerUserIds`), and web, the iPhone and Android all pass it to `bookingQueryPlan` and `leaveQueryPlan` in every company. The security rules accept it only in the person's home company (`callerOwnsBookingId`: `homeOrgIs(home, orgId) &&`), and one id they refuse refuses the whole query. Proposal: the rulebook says which stored ids count in the open company (`bookingIdsForAccount` given the person's home company and the open one), and the three apps pass its answer. `docs/reports/WEB_PROMPT_P727.md` | My Schedule, jobs, Annual leave |

## docs/ANDROID_KNOWN_ISSUES.md

| 729 | Fixed (branch `own-ids-reads`): an operative with a second users document on the same email that is not linked to theirs saw no bookings, no jobs and no leave | Android asked for the bookings and leave of every id the person goes by, the second document's included. The security rules accept only the ids stored on their own document (`formerUserIds`, `sameEmailUserIds`) and the Operatives rows on their email, and one other id refuses the whole query. Android now asks for just those, as web and the iPhone do. Bookings and leave filed under the unlinked document are still not shown to them, as on web and the iPhone | Nothing in the app: the two logins need linking (`sameEmailUserIds`) or the records moving |
| 730 | An operative working in a second company, whose users document lists an old login, sees no bookings and no leave there once `enforcedReads` and `operativeOwnLeave` are on | The rules accept old logins only in the person's home company; web and the iPhone ask the same way. Checked against web's rules on the emulator | P727 |
