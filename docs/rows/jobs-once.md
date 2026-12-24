# Rows from branch jobs-once

`OrganizationData.jobs` goes through the rulebook's `workDocuments` (iOS `CanonicalBusinessEngine.workDocuments`,
`ProjectWorksMerge.uniqueWorks`), so a job stored in both `projects` and `smallWorks` is one job. No checklist row changes.

## docs/ANDROID_KNOWN_ISSUES.md

| 842 | **A job stored in both `projects` and `smallWorks` under one id was on Android twice** (older builds saved some that way). [Certain] Lists by id took the small work where the iPhone and the website take the project. **Fixed** (branch `jobs-once`): the rulebook's `workDocuments` keeps each job once, the project first; Small works still lists the small work and opens its own page, edit form, deadlines, health & safety, site audits, variations, schedule and materials send list, as the iPhone. **Left:** (1) a client's page shows such a job once, as the project (the iPhone does the same; the website shows both); (2) two places on such a small work know only the job's id and take the project: the job line of its New task form, and the notice for a material added to it, which names the project and goes to the project's managers | A job number or site name can differ and, for that one notice, who is told; only for a job stored twice. Nothing is saved wrongly | (1) none, unless the owner wants both shown; (2) pass the job's collection along when those pages are next changed |
