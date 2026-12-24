# Web prompt: P630 to P636 (24 Dec 2026), deadlines

Written from the Android chat against rulebook 1.164.0. Android can now add and change deadlines through the rulebook. These are the decisions that still have no function, so each app makes its own.

## For you

1. **P635 needs your decision first**: today the security rules let any member of a company write its deadlines. The apps hide the buttons from operatives, but the server does not refuse. Should only admins and managers be able to?
2. Open a **web** chat in `project-planner-web` and paste the block below, with your answer to 1.
3. Merge it once it is green and reviewed, then tell the Android chat the version. Security rules are deployed by you.

```text
Task: one rulebook minor release with the Android deadline proposals P630 to P634 and P636, and P635 in firestore.rules if the owner says yes. Plain JSON in and out; contract samples, changelog, iOS hand-off as usual. Where web and the iPhone differ, ask the owner; do not pick.

P630 — canManageDeadlines(user) -> boolean
Today web and iOS ask "not in operative mode" and Android asks permissionLevelOf for admin or manager. The answer is the same in all three, so nothing changes for anybody; this is only an export, so that there is one function to ask. RULEBOOK §23 says "an admin or manager" for Add deadline.

P631 — deadlineAssignablePeople({ roster, item }) -> [{ id, name }]
Who the form offers: active people, whether a pending invite is offered (iPhone and web differ), and people already on the deadline who are no longer active, under the name stored on it.

P632 — the "on this job" split
Web (liveUserIdsOnJob, used by DeadlinePanels.tsx) and iOS (WorkAccess.peopleForJob) each put the people on the job first in app code, and offer "Select all live users". Android shows one list. Ask: one split, as part of P631's answer, with the line under each name (trade, else email on web; trade, else Operative/Staff on iOS).

P633 — deadlineTradeChoices(...) and the floor choices
iOS offers "General" and the staff trade types; web offers another list. Floors are the same constant in each app: export it.

P634 — deadlineHistoryLines(item, timeZone) -> [{ id, text, stamp }] and deadlineDependants(items, id)
The words of each history line (created, rescheduled with its reason, progress, completed, status, note, attachments) and "who, when"; the deadlines that depend on one and the sentence above them ("They are not moved automatically. Review them after saving.").

P635 — firestore.rules (only if the owner says yes)
settings/deadlines_* and settings/deadlineAssignments: write for admins and managers only. tests/firestore.rules.test.ts expects an operative's write to pass today.

P636 — deadlineFormOverNewer({ opened, typed, newer }) -> { form, both, message }
What a form shows when somebody else saved the deadline meanwhile: an untouched field takes the newer value, a typed one stays, and both names the fields each changed. Today in web's lib/deadlines/editForm.ts with its words. Android has no version of its own: until this ships it refuses the save, and Refresh opens the newer copy without what was typed. iOS has nothing. Move it to lib/canonical, words included, so all three call it.
```
