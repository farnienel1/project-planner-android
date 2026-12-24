# Web prompt: P767 ("Me" when choosing who a task is for)

Paste into a web session. Found on rulebook 1.167.0 while finishing Android's task form (A42).

## What happens today

- **iPhone:** New task opens with "Myself" switched on, so a new task is assigned to its creator unless they switch it off (`AddProjectTaskView`, `includeSelf = true`). It adds their `managers` row and their `operatives` row, both found by email.
- **Website:** New task opens with nobody chosen. "Me" adds one row: the `managers` row with their email, else the `operatives` row (`useTaskWorkspace.ts`, `me`).
- **Rulebook:** `TASK_COPY.form.me` has the word. No function says which row is the person.
- **Android:** no "Me" (known issue #782). People pick their own name.

## What is needed

1. **The owner says:** does a new task start with its creator on it (iPhone) or with nobody (website)?
2. Then one function in `lib/canonical`, for example `taskMeChoice({ viewer, managers, operatives, roster })` → `{ kind, id } | null`, plus the starting choice. It should use `taskPersonKeys`, so a person with two rows is one person, and only offer a row `taskAssigneeCandidates` offers.
