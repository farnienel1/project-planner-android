# Web prompt: Android proposal P330 (job lists' empty state, after rulebook 1.131.0)

Written 20 Dec 2026 from the Android chat (branch `jobs-works-empty-states`), against the packed rulebook 1.131.0, web `2e16412` and iOS `9ca3b11`. Android's Projects and Small works lists now show the iPhone's empty states (no jobs, a status filter that hides every job, a load problem), except one that the iPhone decides in Swift (known issue #231).

## For you

1. Open a **web** chat in `project-planner-web` and paste **PART A**.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat.

---

## PART A — paste into the web chat

```text
Task: one rulebook release with one proposal from the Android chat (job lists): P330. Bump the minor version, changelog in docs/RULEBOOK.md, own branch, independent review, build:canonical, manifest, fixtures in cross-platform-contract.json, tests in canonical.test.ts, iOS hand-off with npm run rulebook:handoff.

P330 — worksListUnmatchedOperative: "Jobs couldn't be matched to you"
Today: iOS ProjectsView / SmallWorksView (isUnmatchedOperativeWithJobs, resolvedCurrentOperative) show "Jobs couldn't be matched to you" with "Your account isn't matched to an operative record yet, so assigned jobs can't be listed. Pull to refresh, or ask an admin to check the email on your operative profile." and a Retry button when the list is empty, the person is in operative mode, no operatives row has their email (trimmed, lower case), and the organisation holds at least one job of that kind. The match is Swift; §21 says a person is matched to rows by every id and by email (worksListPersonIds), never by name, so the two may disagree. Android leaves the state out.
Ask: worksListUnmatchedOperative({ viewer, operatives, jobCount }) → boolean (or one empty-state answer for the lists: { title, message, action } for the no-jobs, filter-only, load-problem and unmatched cases, with the words), using the same person match as worksListPersonIds. Fixtures: an operative whose email matches a row in another case (false); an operative with no row and jobs (true); no jobs of the kind (false); a manager (false).
```
