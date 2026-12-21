# Web prompt: P381, the More sheet's row details (20 Dec 2026)

Written 20 Dec 2026 from the Android chat, against Android `main` (rulebook mirror 1.131.0) and web `main` `b77b56c` (rulebook 1.131.0).

**Why:** the iPhone's More sheet shows a grey detail on the right of some rows: "N on file" (Clients), "N in progress"
(Projects), "N open" (Small Works), "N team members" (Operatives), "N active" (Managers) and, on Qualifications,
"N expiring". iOS works these out in Swift (`MainMenuCatalog.subtitle` and `toolBadge`, MainMenuCatalog.swift
:409–530): only Projects and Small Works use a rulebook function (`worksTabCounts`); which operatives count as active,
which qualifications are "expiring soon", and every word are Swift. Android may not count them itself, so its rows show
no detail (known issue #282).

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it when its checks are green and its review is done.
3. In the Android chat, type `rulebook <VERSION> merged`; Android syncs it and shows the details.

```text
Task: P381 — the Main Menu / More sheet's row details from the rulebook, as the iPhone shows them today.

CONTEXT
- Android runs the packed rulebook through RulebookEngine (twin of iOS CanonicalBusinessEngine.swift); it may not decide
  business rules in Kotlin. Android and iOS are read only from here; write the iOS hand-off with npm run rulebook:handoff.
- Bump the rulebook's minor version, changelog in docs/RULEBOOK.md, own branch, independent review, build:canonical,
  manifest, contract fixtures, tests in canonical.test.ts.

ASK
mainMenuRowDetails({ clients, jobs, people, qualifications, viewer, referenceIso, timeZone }) → { [rowId]: text|null }
for the row ids "clients", "projects", "small_works", "operatives", "managers" and "qualifications", with exactly the
iPhone's counts and words today (MainMenuCatalog.swift :409–530: clients on file; projects / small works through
worksTabCounts(visibleJobs(worksListMembership(...), viewer)).active; active operatives; managers; qualifications
expiring soon, nil when 0). Say in the hand-off where web's menu differs.
```
