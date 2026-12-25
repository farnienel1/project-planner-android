# Rows from branch people-1182

Rulebook 1.182.0: where a notice opens (P830), deleting a person who shares an email (P812) and another person's email on Edit user (P776).
These rows came out of `leave-notice.md` (1320, P830). Not tried on a phone.

## docs/ANDROID_PARITY_CHECKLIST.md

| P830 (new, A14, known issue #1320) | ~~**Where a "Line manager update" opens**~~ **Done in rulebook 1.182.0** (branch `people-1182`): `notificationDestination` goes by the record the notice names, and Android passes the row's own `deepLinkUserId` only, never who the notice was sent to. Prompt was `docs/reports/WEB_PROMPT_P830.md` | Notifications |

## docs/ANDROID_KNOWN_ISSUES.md

| 1320 | ~~**A "Line manager update" about a leave decision opened User Timesheets, Signed, instead of Annual leave** (A14)~~ **Fixed** (rulebook 1.182.0, P830, branch `people-1182`): one that names a holiday opens Annual leave, one about a signed timesheet the signed list. A notice that names no person opens the list, with no sheet on top of it; before, both phones took the person it was sent to for the one it is about | A tapped notice opens the page it is about. | Nothing left on Android; the iPhone takes the same two lines from web's note for 1.182.0. |
