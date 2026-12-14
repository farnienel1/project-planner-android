# Web prompt: Android proposals P172–P176, with P171 (open since 12 Dec)

Written 14 Dec 2026 from the Android chat. It gathers every web proposal that was waiting for a number ("P number pending", "number to be given by the owner") or was raised since 12 Dec, plus P171, which had a number but no prompt yet. Checked against Android `main` `0a22aef` (mirror 1.122.2), web `5ff59d8f` (rulebook 1.122.3) and iOS `9ca3b11`. Every file:line below was re-read at those commits. The numbers P172–P176 were given by the Android chat, not by you.

## For you (7 lines)

1. **Order.** These are steps 22–24 of `docs/reports/PARITY_ROADMAP.md`. Nothing here is needed by an earlier prompt, so you can also paste them sooner if you like.
2. It has three web parts. **PART A** is one small rulebook release (P173, P174, P175, and P176 if the web chat agrees it is worth it). **PART A2** is a Storage rules change only (P172), with a test. **PART A3** is a docs change only (P171).
3. Paste each on its own into a **web** chat in `project-planner-web`. Let it finish, get its independent review, and merge it when the checks are green.
4. PART A asked you **two questions**. The first, how long a save waits for the server before the amber note on the pages that have no limit today, you **answered on 14 Dec: copy the iPhone** — 15 s (the iPhone's general wait and your 17 Nov decision), with 20 s kept only for certificate (qualification) writes and the sub contractor document link, as on the iPhone. Android uses 15 s on these pages from branch `owner-answers-14dec-save-wait` (known issue #137). The second is still open: whether a stored overtime rate a hair off a step (1.5000001) counts as that step.
5. **PART A2 changes `storage.rules`.** The web chat writes and tests it on the emulator only; you deploy the Storage rules yourself, from the steps it gives you. No Firestore rules, indexes, Cloud Functions, billing or Firebase settings change.
6. The iPhone side is in `IOS_PROMPT_P177_P182.md` (P177 needs PART A's number). The iPhone also swaps its Swift copies from web's hand-off file after PART A, as usual.
7. When web reports a version, type `rulebook <VERSION> merged` in the Android chat. Android syncs it in its own PR titled "Sync rulebook <VERSION>", then wires the screens.

## What was checked and left out

- **None of P171–P176 exists on web `main`** [Certain: grep of `lib/canonical`, `lib/canonical/dist/canonical-manifest.json` (1.122.3, the same 2,533 names as Android's 1.122.2), `storage.rules` and `docs/design/feedback/feedback-sounds-haptics-guide.md`].
- **P172.** `storage.rules` `isOperativeHere` (:95–100) reads only the top-level `operativeMode` (and `role`); `firestore.rules` `plainOperative` (:404–408) reads `permissions.operativeMode` when the top-level flag is absent, as the rulebook does. Storage's `staffLike` (:111) and `orgFileAdmin` (:149) both start from `!isOperativeHere(orgId)`, so a person whose operative flag is stored only under `permissions` is treated as staff by Storage and as an operative by Firestore and the apps. Found by Android CI (`SubcontractorDocumentsEmulatorTest`, PR #158). Was "P number pending" in Android `docs/reports/WAVE8_PLAN.md`. **Only that fallback is in scope**; nothing else in `storage.rules` changes.
- **P173.** How long a save waits for the server, and the amber and red words.
  - Owner decisions: 17 Nov (web `docs/OWNER_DECISIONS.md` :44, "A save never sticks on Saving…": Edit user waits at most 15 s; stay on the page with an amber "saved on this device, waiting for the server" note, red "Not confirmed — reload and check this person" after about 90 s; invite emails wait at most 20 s). 23 Nov (:103, issue 16: each certificate write waits at most 20 s).
  - Web: `WRITE_CONFIRM_TIMEOUT_MS = 15_000` (`lib/works/watchWrite.ts` :12), `WRITE_UNCONFIRMED_AFTER_MS = 90_000` (:56), the words in `lib/users/profileSaveNotice.ts` :42–52. App code, not `lib/canonical`.
  - iOS: the general write wait is 15 s (`FirestoreWriteAck.defaultTimeoutSeconds`, `Core/FirestoreWriteAck.swift` :23); 20 s only for qualification writes (`OperativeQualificationsEditorView.swift` :60, with `waitingForServerMessage` :61) and the sub contractor document link (`FirebaseBackend+SubcontractorDocuments.swift` :177). The claim, file report, legal pack, roster row and organisation settings saves have no limit (iOS P177).
  - Android: 15 s for most saves (`FirestoreWriter.DEFAULT_WAIT_MILLIS`), and since the owner's 14 Dec answer ("copy the iPhone", branch `owner-answers-14dec-save-wait`) 15 s on the pages iOS leaves unbounded too (`SERVER_ANSWER_LIMIT_MILLIS`; was 20 s), and about 90 s for red (`ServerConfirmation.NOT_CONFIRMED_AFTER_MILLIS`), with the iPhone's qualification words. Android known issues #128 and #137.
  - The rulebook holds none of these (checked: `offlineAvailability`, `syncWriteAllowed`, `editOfMissingDocumentIsRefused`, `replayRefusedIsFinal`, `OFFLINE_PENDING_SYNC_LABEL`, `OFFLINE_ONLINE_ONLY_MESSAGE`). P37 (`WEB_PROMPT_P36_P59.md` item 12) already asks for `WRITE_TIMING = { writeAckMs, … }` with iOS's 15 s as `writeAckMs`. **P173 is folded into P37: the wait is `WRITE_TIMING.writeAckMs`, not a second constant**; P173 adds only the "not confirmed" time and the two sentences.
- **P174.** The overtime ⚙ sheet's rate menu: the iPhone adds a stored rate to the steps unless one is within 0.0001 (`OvertimeViews.swift` :1425–1429), but ticks a step only on an exact match (`.tag(Double?.some(step))`, :1457–1461). Android copies both (`OvertimeLinesScreen.kt` :414, PR #177). So a stored 1.5000001 is neither added nor ticked on either phone. Which step a stored rate "is" is a business rule, and no export answers it (`OVERTIME_MULTIPLIER_STEPS`, `lib/canonical/payeOvertime.ts` :56, is only the list). Android known issue #132.
- **P175.** Date Overview's calendar runs one calendar year either side of today on the iPhone (`DailyOverviewView.swift` :1400–1406, `date(byAdding: .year, value: ±1)` in the organisation's calendar). The rulebook has `addCalendarDayKeys(dayKey, days)` (`lib/canonical/dueDates.ts` :30) but no year step, so Android asks for ∓365 days and is one day off the iPhone at one end when that year holds 29 February. Android known issue #86 (1).
- **P176 (optional, low priority).** The inbox order: web sorts in app code with `compareInboxNotificationsByCreatedAt` (`lib/stores/notificationStore.ts` :176); Android sorts through the same packed comparator one pair at a time. Same order on every app today [Certain: node on 1.122.2]. Android known issue #120.
- **P171 (already numbered, no prompt yet).** The shared sound and haptic guide (`docs/design/feedback/feedback-sounds-haptics-guide.md` v1.3) is titled "web + iOS" and names no Android settings or haptics [Certain: read at `5ff59d8f`; the word "Android" does not appear]. Docs only. Android known issue #127; `docs/reports/WAVE8_PLAN.md` P171.
- **P170 was never used** [Certain: no file or commit on Android names it].
- **Left out: the transaction wait** (Android known issue #128, last part). Whether a Firestore transaction past the wait is shown as "may still land" is a question for you, not a web rule yet.
- **Left out: iPhone-only proposals.** They are in `IOS_PROMPT_P177_P182.md`.
- **No new owner question numbers are opened by this prompt.** The web chat asks its questions in its own numbering, as before.

---

## PART A — paste into the web chat (P173, P174, P175, P176)

```text
Task: one small rulebook release with proposals from the Android chat: P173 (the save wait's "not confirmed" time and its words, folded into P37's WRITE_TIMING), P174 (the overtime cog sheet's rate choices), P175 (Date Overview's one-year range), and P176 (one inbox sort, optional). Nothing on screen is wrong today; each moves a number or a rule that the apps hold themselves into lib/canonical.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Android and iOS are read only from here: do not change either repo.
- Follow this repo's AGENTS.md / CLAUDE.md and its PR template: Rule 0; export through lib/canonical/bundleEntry.ts, tests in lib/canonical/canonical.test.ts, docs/CANONICAL_ARCHITECTURE.md updated; the rule text in docs/RULEBOOK.md, a minor Version bump with a "### <version> — <date>" changelog entry, npm run build:canonical and npm run rulebook:handoff, and give the owner docs/ios-handoff/LATEST.md as the iOS follow-on. npm test green.
- Before adding anything, search lib/canonical for an export that already does it. If one exists, reuse it and say which.
- Plain JSON in and out. Days as YYYY-MM-DD, moments as ISO-8601 UTC, the organisation's IANA zone (never the device's).
- Do not read, query or change production data, and do not deploy. No Firebase rules, indexes, Cloud Functions or Firebase project settings change. Billing is not touched.

P173 — The save wait, folded into P37 (Android known issues #128, #137)
The facts, as they are:
- Owner decision 17 Nov (docs/OWNER_DECISIONS.md :44): Edit user waits at most 15 s; then an amber "saved on this device, waiting for the server" note on the page; red "Not confirmed — reload and check this person" after about 90 s; invite emails wait at most 20 s.
- Owner decision 23 Nov (:103): each certificate write waits at most 20 s.
- Web: lib/works/watchWrite.ts :12 WRITE_CONFIRM_TIMEOUT_MS = 15_000, :56 WRITE_UNCONFIRMED_AFTER_MS = 90_000; words in lib/users/profileSaveNotice.ts :42–52.
- iOS: general write wait 15 s (Core/FirestoreWriteAck.swift :23 defaultTimeoutSeconds); 20 s for qualification writes (OperativeQualificationsEditorView.swift :60) and the sub contractor document link (FirebaseBackend+SubcontractorDocuments.swift :177); claims, file reports, the legal pack acceptance, roster rows and organisation settings have no limit.
- Android: 15 s for most saves, and 15 s on the pages iOS leaves unbounded (was 20 s until the owner's 14 Dec answer); about 90 s for red.
Ask:
1. If P37 (WRITE_TIMING, Android's WEB_PROMPT_P36_P59.md item 12) has not shipped, ship it in this release. The wait is WRITE_TIMING.writeAckMs. Do not add a second wait constant.
2. Add only what P37 lacks: the "not confirmed" time (for example WRITE_TIMING.notConfirmedAfterMs) and the two sentences (for example SAVE_CONFIRMATION_TEXT = { waiting, notConfirmed }, with a {name} form if web's people list keeps one).
3. Have watchWrite.ts and profileSaveNotice.ts read them, so web's pages keep working from the one copy.
OWNER ANSWER (14 Dec, given in the Android chat; do not ask again): copy the iPhone. The saves that have no limit on the iPhone today (claims, file reports, the legal pack acceptance, roster rows, organisation settings) wait 15 s before the amber note, so WRITE_TIMING.writeAckMs = 15_000 covers them. Certificate (qualification) writes and the sub contractor document link keep their own 20 s, as on the iPhone (OperativeQualificationsEditorView.swift :60; FirebaseBackend+SubcontractorDocuments.swift :177) and web's SUBCONTRACTOR_DOCUMENT_LINK_CONFIRM_MS; if the release names them, add them as their own WRITE_TIMING entries. The 90 s red time and the words are unchanged.
Tests: the constants' values; watchWrite and the people-list notice give the same answers as before (or the owner's new number).

P174 — The overtime cog sheet's rate choices (Android known issue #132)
iOS OvertimeViews.swift :1425–1429 adds a stored rate to OVERTIME_MULTIPLIER_STEPS unless a step is within 0.0001; its Picker ticks a step only on an exact match (:1457–1461). Android does the same. So a stored 1.5000001 is neither listed nor ticked.
Ask: overtimeCogRateChoices(steps, storedRate | null) → { choices: number[], selectedIndex: number | null } (name your choice), where the stored rate is matched to a step with one tolerance, and choices are what the menu lists.
OWNER QUESTION (neutral, as above): is a stored rate within 0.0001 of a step (a) that step (ticked, not listed again), or (b) its own custom rate (listed and ticked as itself)? Either way the menu then shows what is stored.
Tests: null stored; exactly 1.5; 1.5000001; 1.6 (not a step: listed and selected); a step list without 1.

P175 — Date Overview's one-year range (Android known issue #86 (1))
iOS bounds the Date Overview calendar at one calendar year either side of today in the organisation's calendar (DailyOverviewView.swift :1400–1406). The rulebook has addCalendarDayKeys(dayKey, days) (lib/canonical/dueDates.ts :30) but no year step, so Android asks ∓365 days, one day off iOS at one end when that year holds 29 February.
Ask: addCalendarYearsToDayKey(dayKey, years) (29 February → 28 February in a common year, as Foundation's Calendar does) and/or dateOverviewPickerRange(todayKey) → { firstDayKey, lastDayKey }. Say which Foundation behaviour you matched.
Tests: 2027-03-01 ± 1 year; 2028-02-29 ± 1 year; 2028-03-01 ± 1 year.

P176 — One inbox sort (optional, low priority; Android known issue #120)
Web sorts the inbox with compareInboxNotificationsByCreatedAt in app code (lib/stores/notificationStore.ts :176). Android calls the same comparator through the engine one pair at a time. The order agrees on every app today.
Ask, only if you agree it is worth it: sortInboxNotifications(rows) → rows in inbox order (stable), used by notificationStore.ts. If you think it is not worth a version, say so and skip it.

RULES FOR THIS JOB
- Nothing a web user sees changes, except the save wait's number if the owner picks a new one.
- Own branch, ONE PR, independent review. Use this repo's own PR template and fill it from the table below; put the Android line in the PR's notes. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | watchWrite.ts and profileSaveNotice.ts read WRITE_TIMING and the sentences; notificationStore.ts uses P176 if built | lib/works/watchWrite.ts, lib/users/profileSaveNotice.ts, lib/stores/notificationStore.ts |
| iOS | Nothing in this PR (hand-off file; iOS P177 bounds its remaining saves with WRITE_TIMING.writeAckMs; the cog sheet and Date Overview call P174 / P175) | docs/ios-handoff |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>"; then the writer, the cog sheet and Date Overview call the new exports; known issues #86 (1), #120, #128, #132, #137) | — |
| Shared rule | P37 WRITE_TIMING (if not yet shipped) with notConfirmedAfterMs and SAVE_CONFIRMATION_TEXT (P173); overtimeCogRateChoices (P174); addCalendarYearsToDayKey / dateOverviewPickerRange (P175); sortInboxNotifications (P176, optional) | lib/canonical/*, lib/canonical/bundleEntry.ts, docs/RULEBOOK.md, lib/canonical/dist |

REPORT BACK: PR link, the new rulebook version, each function's final name and signature, the owner's two answers, whether P37 shipped here, whether P176 was built, and the iOS hand-off file name. End with one line the owner can copy: "rulebook X.Y.Z merged".
```

---

## PART A2 — paste into the web chat (P172, Storage rules only)

```text
Task: one small Storage rules change from the Android chat, P172. No rulebook change, no version bump.

Follow this repo's AGENTS.md / CLAUDE.md and its PR template. Own branch, ONE PR, independent review, no merge and no deploy without the owner. Android and iOS are read only from here: do not change either repo. Do not read, query or change production data.

CONTEXT
- storage.rules isOperativeHere (:95–100) reads only the top-level operativeMode (and role) on the caller's users document. firestore.rules plainOperative (:404–408) and the rulebook read permissions.operativeMode when the top-level flag is absent.
- Storage's staffLike (:111) and orgFileAdmin (:149) both start from !isOperativeHere(orgId). So a person whose operative flag is stored only under permissions passes them as staff in Storage, while Firestore and all three apps treat them as an operative.
- Found by the Android chat's CI (SubcontractorDocumentsEmulatorTest, Android PR #158). Android now writes the flag as the rulebook does (top level and permissions), so this is about older or hand-written documents.

SCOPE: only the permissions.operativeMode fallback in isOperativeHere. Change nothing else in storage.rules; report anything else you notice as a follow-up.

ASK
1. isOperativeHere reads permissions.operativeMode when the top-level operativeMode is absent, exactly as plainOperative does (same truthy values: true or 1).
2. A case in tests/storage.rules.test.ts: a person with the flag only under permissions is refused what staffLike / orgFileAdmin allow; a person with the top-level flag false and permissions true reads as firestore.rules reads them (the top-level flag wins when present, as in plainOperative).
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

## PART A3 — paste into the web chat (P171, docs only)

```text
Task: one docs change from the Android chat, P171: the shared sound and haptic guide names Android. No code, no rulebook change, no version bump (the guide's §0 and RULEBOOK §15: feedback is per platform, not a business rule).

Follow this repo's AGENTS.md / CLAUDE.md and its PR template. Own branch, ONE PR, independent review, no merge without the owner. Android and iOS are read only from here: do not change either repo (the iOS copy of the guide is updated by an iOS session from yours, as usual).

CONTEXT
docs/design/feedback/feedback-sounds-haptics-guide.md (v1.3) is titled "web + iOS". §1.5 and §5 give the Sounds / Haptics settings for iOS and web only; §3's haptic table names only iOS generators; §4's "iOS haptic" column has no Android twin. Android plays the same seven sound files on the same events, with these system haptics: success → CONFIRM, error → REJECT, sent → KEYBOARD_TAP, removed → CONTEXT_CLICK, warn → LONG_PRESS, select → CLOCK_TICK (Android 10 falls back to VIRTUAL_KEY / LONG_PRESS); Sounds and Haptics switches stored on the phone only (default on), "Applies to this phone only."; sounds play only when the ringer is on normal.

ASK
Add an "Android" column to §3 and §4 and an Android line to §1.5 and §5 with these values (or the owner's own; ask him if any should change), retitle the guide "web + iOS + Android", bump its version, and add a changelog line. Docs only.

| | What changes | Files |
|---|---|---|
| Web | The feedback guide names Android | docs/design/feedback/feedback-sounds-haptics-guide.md |
| iOS | Nothing in this PR (its copy of the guide follows) | — |
| Android | Nothing | — |
| Shared rule | None | — |

REPORT BACK: PR link and the guide's new version.
```

---

## Summary

| Proposal | One line | Part | What Android does after it lands |
|---|---|---|---|
| P173 | P37's `WRITE_TIMING.writeAckMs` is the save wait (15 s for the pages with no limit: owner answer 14 Dec, copy the iPhone), plus the "not confirmed" time and the amber and red sentences | A | "Sync rulebook <VERSION>", then the writer and pages read them (#128, #137) |
| P174 | `overtimeCogRateChoices(steps, stored)`: what the ⚙ menu lists and which step is ticked | A | The ⚙ sheet asks the rulebook (#132) |
| P175 | A calendar-year step for day keys, or `dateOverviewPickerRange(todayKey)` | A | Date Overview's range matches the iPhone's to the day (#86 (1)) |
| P176 | `sortInboxNotifications(rows)` (optional) | A | The inbox sorts in one engine trip (#120) |
| P172 | `storage.rules` `isOperativeHere` reads `permissions.operativeMode` when the top-level flag is absent (only that) | A2 (rules only) | Nothing to sync; the WAVE8_PLAN proposal closes once you deploy |
| P171 | The feedback guide names Android | A3 (docs only) | Nothing to sync; known issue #127's guide gap closes |

⏳ Waiting on you to paste PART A into a web chat (step 22 of `PARITY_ROADMAP.md`) · Next: PART A2 (Storage rules), PART A3 (guide), then the iOS prompt's P177 · Your move: paste PART A when you reach step 22; when web reports a version, type `rulebook <VERSION> merged` here.
