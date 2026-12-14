# Web prompt: Android proposals P172–P176 (open since 12 Dec)

Written 14 Dec 2026 from the Android chat. It gathers every web proposal that was waiting for a number ("P number pending", "number to be given by the owner") or was raised since 12 Dec. Checked against Android `main` `0a22aef` (mirror 1.122.2), web `5ff59d8f` (rulebook 1.122.3) and iOS `9ca3b11`. Every file:line below was re-read at those commits.

## For you (7 lines)

1. **Order.** This is step 22 and 23 of `docs/reports/PARITY_ROADMAP.md`. Nothing here is needed by an earlier prompt, so you can also paste it sooner if you like.
2. It has two web parts. **PART A** is one small rulebook release (P173, P174, P175, and P176 if the web chat agrees it is worth it). **PART A2** is a Storage rules change only (P172), with a test.
3. Paste each on its own into a **web** chat in `project-planner-web`. Let it finish, get its independent review, and merge it when the checks are green.
4. PART A asks you **two questions**: whether the save wait is 15 s (what web's own pages use) or 20 s (what your 23 Nov decision set for certificates and what both phones use), and whether a stored overtime rate a hair off a step (1.5000001) counts as that step. Each comes with a recommendation.
5. **PART A2 changes `storage.rules`.** The web chat writes and tests it on the emulator only; you deploy the Storage rules yourself, from the steps it gives you. No Firestore rules, indexes, Cloud Functions, billing or Firebase settings change.
6. The iPhone side is in `IOS_PROMPT_P177_P182.md` (P177 needs PART A's timings). The iPhone also swaps its Swift copies from web's hand-off file after PART A, as usual.
7. When web reports a version, type `rulebook <VERSION> merged` in the Android chat. Android syncs it in its own PR titled "Sync rulebook <VERSION>", then wires the screens.

## What was checked and left out

- **None of P172–P176 exists on web `main`** [Certain: grep of `lib/canonical`, `lib/canonical/dist/canonical-manifest.json` (1.122.3, the same 2,533 names as Android's 1.122.2) and `storage.rules`].
- **P172.** `storage.rules` `isOperativeHere` (:95–100) reads only the top-level `operativeMode` (and `role`); `firestore.rules` `plainOperative` (:404–408) reads `permissions.operativeMode` when the top-level flag is absent, as the rulebook does. Storage's `staffLike` (:111) and `orgFileAdmin` (:149) both start from `!isOperativeHere(orgId)`, so a person whose operative flag is stored only under `permissions` is treated as staff by Storage and as an operative by Firestore and the apps. Found by Android CI (`SubcontractorDocumentsEmulatorTest`, PR #158). Was "P number pending" in Android `docs/reports/WAVE8_PLAN.md`.
- **P173.** The save wait and its words are app code on web: `WRITE_CONFIRM_TIMEOUT_MS = 15_000` (`lib/works/watchWrite.ts` :12), `WRITE_UNCONFIRMED_AFTER_MS = 90_000` (:56), the words in `lib/users/profileSaveNotice.ts` :42–52. Owner decisions: 17 Nov "A save never sticks on Saving…" (web `docs/OWNER_DECISIONS.md` :44: stay on the page with an amber note, red "Not confirmed — reload and check" after about 90 s) and 23 Nov (:103: each certificate write waits at most 20 s). The iPhone uses 20 s and its own words (`OperativeQualificationsEditorView.swift` :60–61 `writeWaitSeconds`, `waitingForServerMessage`; `BoundedWait.run` :734). Android uses 20 s, about 90 s and the iPhone's words (`FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS`, `ServerConfirmation.NOT_CONFIRMED_AFTER_MILLIS`; Android known issue #128). No rulebook export holds any of them (checked: `offlineAvailability`, `syncWriteAllowed`, `editOfMissingDocumentIsRefused`, `replayRefusedIsFinal`, `OFFLINE_PENDING_SYNC_LABEL`, `OFFLINE_ONLINE_ONLY_MESSAGE`). P37 (`WRITE_TIMING`, `WEB_PROMPT_P36_P59.md` item 12) asked for the other write timings; P173 sits beside it and should share its home.
- **P174.** The overtime ⚙ sheet's rate menu: the iPhone adds a stored rate to the steps unless one is within 0.0001 (`OvertimeViews.swift` :1425–1429), but ticks a step only on an exact match (`.tag(Double?.some(step))`, :1457–1461). Android copies both (`OvertimeLinesScreen.kt` :414, PR #177). So a stored 1.5000001 is neither added nor ticked on either phone. Which step a stored rate "is" is a business rule, and no export answers it (`OVERTIME_MULTIPLIER_STEPS`, `lib/canonical/payeOvertime.ts` :56, is only the list). Android known issue #132.
- **P175.** Date Overview's calendar runs one calendar year either side of today on the iPhone (`DailyOverviewView.swift` :1400–1406, `date(byAdding: .year, value: ±1)` in the organisation's calendar). The rulebook has `addCalendarDayKeys(dayKey, days)` (`lib/canonical/dueDates.ts` :30) but no year step, so Android asks for ∓365 days and is one day off the iPhone at one end when that year holds 29 February. Android known issue #86 (1), "number to be given by the owner".
- **P176 (optional, low priority).** The inbox order: web sorts in app code with `compareInboxNotificationsByCreatedAt` (`lib/stores/notificationStore.ts` :176); Android sorts through the same packed comparator one pair at a time. Same order on every app today [Certain: node on 1.122.2]; a single export would be the cleaner shape. Android known issue #120.
- **Left out: the transaction wait** (Android known issue #128, last part). Whether a Firestore transaction past 20 s is shown as "may still land" is a question for you, not a web rule yet.
- **Left out: iPhone-only proposals.** They are in `IOS_PROMPT_P177_P182.md`.
- **No new owner question numbers are opened by this prompt.** The web chat asks its questions in its own numbering, as before.

---

## PART A — paste into the web chat (P173, P174, P175, P176)

```text
Task: one small rulebook release with proposals from the Android chat: P173 (the save wait and its words), P174 (the overtime cog sheet's rate choices), P175 (Date Overview's one-year range), and P176 (one inbox sort, optional). Low to medium priority: nothing on screen is wrong today; each moves a number or a rule that the phones hold themselves into lib/canonical.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Android and iOS are read only from here: do not change either repo.
- Follow this repo's AGENTS.md / CLAUDE.md: Rule 0; export through lib/canonical/bundleEntry.ts, tests in lib/canonical/canonical.test.ts, docs/CANONICAL_ARCHITECTURE.md updated; the rule text in docs/RULEBOOK.md, a minor Version bump with a "### <version> — <date>" changelog entry, npm run build:canonical and npm run rulebook:handoff, and give the owner docs/ios-handoff/LATEST.md as the iOS follow-on. npm test green.
- Before adding anything, search lib/canonical for an export that already does it. If one exists, reuse it and say which.
- Plain JSON in and out. Days as YYYY-MM-DD, moments as ISO-8601 UTC, the organisation's IANA zone (never the device's).
- Do not read, query or change production data, and do not deploy. No Firebase rules, indexes, Cloud Functions or Firebase project settings change. Billing is not touched.

P173 — The save wait and its words (Android known issue #128)
Owner decisions: 17 Nov (docs/OWNER_DECISIONS.md :44, "A save never sticks on Saving…": stay on the page with an amber "saved on this device, waiting for the server" note, red "Not confirmed — reload and check" after about 90 s) and 23 Nov (:103, each certificate write waits at most 20 s).
Today the numbers and words live in three places: web app code (lib/works/watchWrite.ts :12 WRITE_CONFIRM_TIMEOUT_MS = 15_000, :56 WRITE_UNCONFIRMED_AFTER_MS = 90_000; lib/users/profileSaveNotice.ts :42–52), iOS Swift (OperativeQualificationsEditorView.swift :60–61 writeWaitSeconds = 20 and waitingForServerMessage), and Android Kotlin (20 s, about 90 s, the iPhone's words).
Ask: one export beside P37's WRITE_TIMING if it has shipped (else on its own), for example
  SAVE_CONFIRMATION_TIMING = { serverAnswerLimitMs, notConfirmedAfterMs }
  SAVE_CONFIRMATION_TEXT = { waiting, notConfirmed }  (the amber and red sentences, with a {name} form if web's people list keeps one)
and have watchWrite.ts and profileSaveNotice.ts read them, so web's own pages keep working from the one copy.
OWNER QUESTION (plain English, with your recommendation; do not pick yourself): web's pages wait 15 s before the amber note; the 23 Nov decision and both phones use 20 s. Should every app use one number, and which? Recommended: 20 s everywhere (the later decision), unless the owner wants web's 15 s.
Tests: the constants' values; watchWrite and the people-list notice give the same answers as before (or the agreed new number).

P174 — The overtime cog sheet's rate choices (Android known issue #132)
iOS OvertimeViews.swift :1425–1429 adds a stored rate to OVERTIME_MULTIPLIER_STEPS unless a step is within 0.0001; its Picker ticks a step only on an exact match (:1457–1461). Android does the same. So a stored 1.5000001 is neither listed nor ticked.
Ask: overtimeCogRateChoices(steps, storedRate | null) → { choices: number[], selectedIndex: number | null } (name your choice), where the stored rate is matched to a step with one tolerance, and choices are what the menu lists.
OWNER QUESTION: is a stored rate within 0.0001 of a step that step (tick it), or its own custom rate (list it)? Recommended: it is that step (tick it, do not list it again), so the menu always shows what is stored.
Tests: null stored; exactly 1.5; 1.5000001; 1.6 (not a step: listed and selected); a step list without 1.

P175 — Date Overview's one-year range (Android known issue #86 (1))
iOS bounds the Date Overview calendar at one calendar year either side of today in the organisation's calendar (DailyOverviewView.swift :1400–1406). The rulebook has addCalendarDayKeys(dayKey, days) (lib/canonical/dueDates.ts :30) but no year step, so Android asks ∓365 days, one day off iOS at one end when that year holds 29 February.
Ask: addCalendarYearsToDayKey(dayKey, years) (29 February → 28 February in a common year, as Foundation's Calendar does) and/or dateOverviewPickerRange(todayKey) → { firstDayKey, lastDayKey }. Say which Foundation behaviour you matched.
Tests: 2027-03-01 ± 1 year; 2028-02-29 ± 1 year; 2028-03-01 ± 1 year.

P176 — One inbox sort (optional, low priority; Android known issue #120)
Web sorts the inbox with compareInboxNotificationsByCreatedAt in app code (lib/stores/notificationStore.ts :176). Android calls the same comparator through the engine one pair at a time. The order agrees on every app today.
Ask, only if you agree it is worth it: sortInboxNotifications(rows) → rows in inbox order (stable), used by notificationStore.ts. If you think it is not worth a version, say so and skip it.

RULES FOR THIS JOB
- Nothing a web user sees changes, except the save wait's number if the owner picks 20 s.
- Own branch, ONE PR, independent review. Use this repo's own PR template and fill it from the table below; put the Android line in the PR's notes. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | watchWrite.ts and profileSaveNotice.ts read P173; notificationStore.ts uses P176 if built | lib/works/watchWrite.ts, lib/users/profileSaveNotice.ts, lib/stores/notificationStore.ts |
| iOS | Nothing in this PR (hand-off file; iOS P177 bounds its remaining saves with P173's numbers; the cog sheet and Date Overview call P174 / P175) | docs/ios-handoff |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>"; then FirestoreWriter / ServerConfirmation, the cog sheet and Date Overview call the new exports and close known issues #86 (1), #120, #128 (words and timings), #132) | — |
| Shared rule | P173 SAVE_CONFIRMATION_TIMING / _TEXT; P174 overtimeCogRateChoices; P175 addCalendarYearsToDayKey / dateOverviewPickerRange; P176 sortInboxNotifications (optional) | lib/canonical/*, lib/canonical/bundleEntry.ts, docs/RULEBOOK.md, lib/canonical/dist |

REPORT BACK: PR link, the new rulebook version, each function's final name and signature, the owner's two answers, whether P176 was built, and the iOS hand-off file name. End with one line the owner can copy: "rulebook X.Y.Z merged".
```

---

## PART A2 — paste into the web chat (P172, Storage rules only)

```text
Task: one small Storage rules change from the Android chat, P172. No rulebook change, no version bump. Own branch, ONE PR, independent review, no merge and no deploy without the owner.

CONTEXT
- storage.rules isOperativeHere (:95–100) reads only the top-level operativeMode (and role) on the caller's users document. firestore.rules plainOperative (:404–408) and the rulebook read permissions.operativeMode when the top-level flag is absent.
- Storage's staffLike (:111) and orgFileAdmin (:149) both start from !isOperativeHere(orgId). So a person whose operative flag is stored only under permissions passes them as staff in Storage, while Firestore and all three apps treat them as an operative.
- Found by the Android chat's CI (SubcontractorDocumentsEmulatorTest, Android PR #158). Android now writes the flag as the rulebook does (top level and permissions), so this is about older or hand-written documents.
- Android and iOS are read only from here. Do not read, query or change production data.

ASK
1. isOperativeHere reads permissions.operativeMode when the top-level operativeMode is absent, exactly as plainOperative does (same truthy values: true or 1).
2. A case in tests/storage.rules.test.ts: a person with the flag only under permissions is refused what staffLike / orgFileAdmin allow, and a person with the top-level flag false and permissions true reads as firestore.rules reads them (say which wins, and keep it the same as plainOperative).
3. Run the Storage rules tests on the emulator. Do not deploy.
4. Give the owner numbered deploy steps (one command each, what he should see), to run himself after merge.

| | What changes | Files |
|---|---|---|
| Web | Storage rules read the operative flag as Firestore does | storage.rules, tests/storage.rules.test.ts |
| iOS | Nothing | — |
| Android | Nothing (Android's emulator rules test already writes both places) | — |
| Shared rule | None (rules only; matches firestore.rules plainOperative and the rulebook) | — |

REPORT BACK: PR link, the test cases added, and the owner's deploy steps.
```

---

## Summary

| Proposal | One line | Part | What Android does after it lands |
|---|---|---|---|
| P172 | `storage.rules` `isOperativeHere` reads `permissions.operativeMode` when the top-level flag is absent, as `firestore.rules` `plainOperative` does | A2 (rules only) | Nothing to sync; the WAVE8_PLAN proposal closes once you deploy |
| P173 | The save wait (20 s or 15 s, your choice), "not confirmed" after about 90 s, and the amber and red sentences, as rulebook constants | A | "Sync rulebook <VERSION>", then `FirestoreWriter` / `ServerConfirmation` and the pages read them (#128) |
| P174 | `overtimeCogRateChoices(steps, stored)`: what the ⚙ menu lists and which step is ticked | A | The ⚙ sheet asks the rulebook (#132) |
| P175 | A calendar-year step for day keys, or `dateOverviewPickerRange(todayKey)` | A | Date Overview's range matches the iPhone's to the day (#86 (1)) |
| P176 | `sortInboxNotifications(rows)` (optional) | A | The inbox sorts in one engine trip (#120) |

⏳ Waiting on you to paste PART A into a web chat (step 22 of `PARITY_ROADMAP.md`) · Next: PART A2 (Storage rules), then the iOS prompt's P177 · Your move: paste PART A when you reach step 22; when web reports a version, type `rulebook <VERSION> merged` here.
