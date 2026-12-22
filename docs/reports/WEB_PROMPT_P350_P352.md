# Web prompt: Android proposals P350–P352 (people search, qualification saves and library)

Written 22 Dec 2026 from the Android docs catch-up, against the packed rulebook 1.133.0, from known issues #251 and #252 (`docs/ANDROID_KNOWN_ISSUES.md`). Not launch-critical: send it after the 21 Dec launch prompt, its core addendum and the H&S prompt (`WEB_PROMPT_P470_P473.md`), unless the owner says otherwise.

## For you

1. Open a **web** chat in `project-planner-web` and paste **PART A**.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat.

---

## PART A — paste into the web chat

```text
Task: one rulebook release with three proposals from the Android chat (people and qualifications): P350, P351, P352. Bump the minor version, changelog in docs/RULEBOOK.md (cite the P numbers), own branch, independent review, build:canonical, manifest, fixtures in cross-platform-contract.json, tests in canonical.test.ts, iOS hand-off with npm run rulebook:handoff. Before adding a function, search lib/canonical for one that already does it and reuse it. Do not change project-planner-ios or project-planner-android. Do not touch production data, Firebase rules, indexes, Cloud Functions or settings.

P350 — people search and the Operatives filter
Today: iOS matches and orders people in Swift: ManageOperativesSearch.matches / rank / sorted (Views/ManageOperativesSearch.swift, used at OperativesView.swift:291 and :407) and the first name / surname / trade filter of OperativeFilterOptionsView (OperativesView.swift:185–230). The rulebook has search only for materials and qualifications (rankMaterialRecords, rankQualificationRecords). Android has no search box and no filter sheet on Managers, Operatives and Manage users.
Ask: a people search export (the fields searched, the match, the rank order; e.g. rankPeopleRecords(people, query)) and the filter fields and their matching (e.g. peopleFilterOptions(people) and peopleMatchingFilter(people, filter)). Where web's own people search differs from the iPhone's, ask the owner (plain English, one question per difference).

P351 — what one save of a person's qualifications changes
Today: iOS OperativeQualificationPatch.changes / MapChanges (Core/OperativeQualificationPatch.swift:60–171, used at OperativeQualificationsEditorView.swift:707 and :791, written by FirebaseBackend.swift:3774 / :3812) diffs the expiry and certificate maps against what the editor loaded, and mergedWrite picks the baseline ids around the rulebook's removedQualificationCertificateIds and mergeOperativeQualificationWrite.
Ask: export the per-save map changes (set / remove for qualificationExpiryDates and qualificationCertificateURLs, judged against the loaded maps) with the baseline merge, so a save is one rulebook call that returns Firestore-ready fields.

P352 — who may change the organisation's qualification library, and its writes
Today: iOS QualificationsAccessPolicy.canManageOrganisationCatalogue (Core/QualificationsAccessPolicy.swift:18) decides in Swift; the rulebook has only canOpenQualificationsHub and no template write builder.
Ask: canManageQualificationCatalogue(viewer) and a template write builder (add / rename / delete under organizations/{orgId}/qualifications), matching firestore.rules (read only; if the rules disagree, stop and tell the owner).

Report back: PR link and rulebook version; each export's name and input -> output; anything reused instead of added; owner questions asked and answers; the iOS hand-off file name.
```
