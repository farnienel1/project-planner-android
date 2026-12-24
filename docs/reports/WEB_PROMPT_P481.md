# Web prompt: Android proposal P481 (the "Operative deleted" notice)

Written 24 Dec 2026 (parity A55 / A56, known issue #381). Checked against rulebook 1.167.0. Not launch-critical.

## For you

1. Open a **web** chat in `project-planner-web` and paste **PART A**.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat.

---

## PART A: paste into the web chat

```text
Task: one rulebook release with one proposal from the Android chat: P481. Bump the minor version, changelog in docs/RULEBOOK.md (cite P481), own branch, independent review, build:canonical, manifest, fixtures in cross-platform-contract.json, tests in canonical.test.ts, iOS hand-off with npm run rulebook:handoff. Before adding a function, search lib/canonical for one that already does it and reuse it. Do not change project-planner-ios or project-planner-android.

P481: the notice the admins get when an operative is deleted
Today: RULEBOOK §13 has the type (operative_deleted), who gets it (companyActivityRecipients) and its related id (the deleted user id). Three things are written twice, in lib/stores/userStore.ts (after the delete) and in iOS UserStore.swift / NotificationService.notifyOperativeDeleted: (a) when it is sent (both: the deleted person is in operative mode and not an admin; iOS also names Super Admins as left out), (b) the name shown, with "An operative" when there is none, and (c) the words "Operative deleted" and "{name} was deleted.". The packed script has none of the three, so Android deletes the person and sends nothing.
Ask: one export, like warningRemovedNotice (input: the deleted person as they were before the delete; output: null when no notice is due, else { type, title, message, relatedId, dedupeKey }). Keep today's words. iOS passes the dedupe key operativeDeleted|<user id> and web passes none: say which one all three apps use. If web and iOS disagree on when it is sent, stop and ask the owner.

Report back: PR link and rulebook version; the export's name and input -> output; anything reused instead of added; owner questions asked and answers; the iOS hand-off file name.
```
