# Web prompt: the starter qualification library in the rulebook (P751)

Written 24 Dec 2026 from the Android chat, against rulebook 1.166.0 (Android's mirror). Parity A59, known issue #659.
A company that has never opened Qualifications on the website or an iPhone has an empty library on Android. The
website fills it when a company is made, so few companies are affected. Not needed for the launch.

## For you

1. Open a **web** chat in `project-planner-web` and paste the box below, together with P673 and P674
   (`docs/reports/WEB_PROMPT_P673_P674.md`) if those are not done yet: the three belong in one release.
2. When it is reviewed and merged, type `rulebook <VERSION> merged` in the Android chat.

```text
Task: add one Android proposal to a rulebook release (with P673 and P674 if they are still open). Additive only: no
existing answer changes. Changelog citing P751, a contract case in the cross-platform fixture, build:canonical, manifest,
iOS hand-off naming the lines that can call it. Do not touch production data, Firebase rules, indexes or Cloud Functions.

P751. The starter qualification library.
Today: the packed script has `missingStarterQualificationCodes(existingDocumentIds, libraryCodes)`, which says which codes
a company lacks, but not the library itself. Web keeps the 272 rows in
lib/qualifications/starter/starterQualificationLibrary.ts and iOS a second copy in
Resources/starter-qualification-library.json. What is written for each row is built twice in app code:
`qualificationTemplateFirestoreFields` (lib/qualifications/orgQualificationStorage.ts) and
FirebaseBackend.swift `seedStarterQualificationLibraryIfEmpty` (L4294), which also stamps the organisation with
`starterQualificationLibraryVersion`. Android has neither, and will not copy them.
Ask: (1) the rows and their version as exports in lib/canonical (for example STARTER_QUALIFICATION_LIBRARY and
STARTER_QUALIFICATION_LIBRARY_VERSION), web reading them from there; (2) one builder, for example
`starterQualificationWrites({ existingDocumentIds, nowMs }) -> [{ id, fields, timestampFields }]`, for the missing rows
only, with the fields P673's builder gives a new entry; (3) who may write them and when (web and iOS: whoever may manage
the library, on opening it), or say that a function that exists already answers it. Compare the two copies of the rows
first; if they differ, ask the owner.
If the packed script grows by more than about 80 KB, say so in the report before merging.
```
