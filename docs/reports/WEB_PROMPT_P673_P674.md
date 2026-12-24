# Web prompt: Android proposals P673 and P674 (qualification library writes, and a missing staff profile)

Written 24 Dec 2026 while building the qualifications editor on Android (parity A59, known issues #657 and #658). P673 replaces what is left of P351 and P352 in `WEB_PROMPT_P350_P352.md`: Android's save now works on the released functions, and `canManageOrganisationQualifications` (1.156.0) already says who may change the library. Not launch-critical.

## For you

1. Open a **web** chat in `project-planner-web` and paste **PART A**.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat.

---

## PART A: paste into the web chat

```text
Task: one rulebook release with two proposals from the Android chat (qualifications): P673 and P674. Bump the minor version, changelog in docs/RULEBOOK.md (cite the P numbers), own branch, independent review, build:canonical, manifest, fixtures in cross-platform-contract.json, tests in canonical.test.ts, iOS hand-off with npm run rulebook:handoff. Before adding a function, search lib/canonical for one that already does it and reuse it. Do not change project-planner-ios or project-planner-android. Do not touch production data, Firebase rules, indexes, Cloud Functions or settings.

P673 — adding and renaming an organisation qualification
Today: web and iOS each decide in their own code (a) whether the name is taken: qualificationNameTaken, used in components/qualifications/QualificationsScreen.tsx, and QualificationsManagementView.swift:300 and :440 (trimmed, ignoring case; "A qualification with this name already exists."); and (b) what is stored: qualificationTemplateFirestoreFields in lib/qualifications/orgQualificationStorage.ts and iOS's OperativeStore.addQualification. The packed script has neither, so Android can delete an entry but not add or rename one.
Ask: (1) a name check export (input: the typed name, the library's records, the id being renamed or null; output: ok, or the message); (2) a write builder export for organizations/{orgId}/qualifications/{id} (input: the typed name, the stored entry or null, the moment; output: the fields to store and those to leave as they are, so a rename never drops the code, section, awarding body, level or renewal details). Say in the changelog how a new entry's document id is chosen. Where web and iOS store different fields, ask the owner (plain English, one question per difference).

P674 — a person with no staff profile row
Today: qualifications are stored on a person's organizations/{orgId}/operatives row. When there is none, iOS decides in Swift whether to create it (Core/OperativeProfileLinkPolicy.swift: only staff, only from the server's list, never by name) and web creates one in lib/stores/operativeStore.ts. The packed script has no function for the decision or for the new row's fields, so on Android the page says "Profile not linked".
Ask: (1) the decision (input: the person, the viewer, the operatives rows, whether the list came from the server; output: the existing row's id, create, or the message to show); (2) the new row's fields and document id. Match firestore.rules (read only; if the rules disagree, stop and tell the owner).

Report back: PR link and rulebook version; each export's name and input -> output; anything reused instead of added; owner questions asked and answers; the iOS hand-off file name.
```
