# Web prompt: what Tasks and Deadlines still wait for (P153, P634, P683)

Written 24 Dec 2026 from the Android chat (rulebook mirror 1.164.0). Android's Tasks and Deadlines pages are built except for these. Each is worked out in web's and the iPhone's own app code today, and the two do not agree, so Android shows nothing rather than pick one.

## For you

1. Answer three questions, in one line each (the suggested answer is first):
   - **Q1, task search**: should it look in the title, the details, the job's number and name, and the names of the people on the task (web today)? Or without people's names (the iPhone today)?
   - **Q2, a moved deadline in History**: "Moved 4 days from 10 Dec → 14 Dec · Weather" (web, and the rulebook's own words for a move) or "Pushed 10 Dec → 14 Dec · Weather" (the iPhone)?
   - **Q3, New task on the Tasks page**: only web has it. Should the phones get it, and may a person choose any live job (web today) or only the jobs they can see?
2. Open a **web** chat in `project-planner-web`, paste the block below with your answers in the first lines.
3. When it is merged, type `rulebook <VERSION> merged` in the Android chat.

```text
Task: one rulebook minor release with three Android proposals. Plain JSON in and out; contract samples, changelog, iOS hand-off as usual. Web calls the new functions in place of its own code in the same PR.
My answers: Q1 = … · Q2 = … · Q3 = …

P153 — taskSearch(tasks, query, { locations, names }) -> tasks
lib/canonical/taskViewing.ts has filterTasks and no search. The words are there already (TASK_COPY.page.searchPlaceholder, searchPlaceholderLocation, empty.search).
- Web: components/tasks/upgrade/TaskList.tsx `searched`: title, details, job name, job code, assignee names; on the Tasks page and on a job's tab.
- iPhone: Views/TasksDetailView.swift displayedTasks: title, details, jobNumber, siteName. A job's tab (ProjectDetailView.swift): title and details only, and the text is not trimmed.
- Both: contains, without case, on the trimmed text; nothing typed keeps every task. Fields per Q1, named once, for both pages.
- Say also whether the tab counts are of the searched list (both apps count before the search today).
Fixtures: a match on each field; mixed case and spaces around; no match; a task with no details and no job.

P634 — deadlineHistoryLines(item, timeZone) -> [{ id, type, text, stamp }] and deadlineDependants(items, id)
History, newest first as stored. Both apps already agree on these words: "Progress updated to 40%", "Marked in progress", the note itself, "Completed on 14 Dec", "Assigned to Ada", "Attached file · plan.pdf", "Attached site audit · Riser cupboard", "Created, due 14 Dec" (web: "Created" with no due date).
They differ on a move: web `historyLine` (lib/deadlines/logic.ts) uses deadlineMovedNote; the iPhone (DLChange.line, Views/DLModels.swift) says Pushed or Pulled forward. Per Q2.
- stamp: "Ada Byron · 14 Dec, 09:05", in the organisation's zone. The iPhone's day and time formatters use the phone's own zone.
- type picks the icon and colour in each app.
- The heading "History" and the sentence under it ("Every date change is recorded with who moved it and why. This is the record you will want if the programme is ever disputed.") go into the copy.
Dependants, from dependsOn: deadlineDependants(items, id) -> { before: [{ id, title, line }], after: [{ id, title, line }], warning: { title, lines, foot } | null }
- before: "Must finish first · " + the due words deadlineItemDisplay gives; after: "Waits on this · due 14 Dec", or its due words with no date.
- warning, for Reschedule when the new day is later: "1 deadline depends on this" / "2 deadlines depend on this"; "· Roof — currently due 14 Dec" (web: "no due date"); "They are not moved automatically. Review them after saving."
- An id in dependsOn that is no longer in the list is left out, as both apps do.
Fixtures: one of each type; a move later, a move earlier, a move back to the first day; a deadline with one and with two dependants; an id that is gone.

P683 — taskLocationChoices(jobs, viewer, context) -> [{ id, kind, line }] (only if Q3 says the phones get it, or web's list changes)
Which jobs New task offers when it is not opened from a job. Web today: every project then every small works with isLive not false, for everybody (components/tasks/upgrade/useTaskWorkspace.ts liveLocations), "Project · P-104 High Street" (TaskForm.tsx). For jobs a person can see there is visibleJobs. Who may add a task stays taskAccess(role).canCreate.
Fixtures: an operative, a manager and an admin; an inactive job; a job with no number.
```
