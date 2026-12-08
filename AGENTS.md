# Project Planner Android

Business rules shared with the web and iOS apps are not reimplemented here.

The rules are `docs/RULEBOOK.md`: a byte-identical mirror of `docs/RULEBOOK.md` in `project-planner-web`, which is canonical. It is never edited here. `scripts/sync-rulebook-from-web.sh` copies it with the packed script (`core/rulebook/src/main/assets/canonical/canonical-business.js`, its `.sha256`, `canonical-manifest.json`) and the test fixtures. This app runs the script through `RulebookEngine` (`core/rulebook`), the twin of iOS `CanonicalBusinessEngine.swift`.

Every web-side gap or rule question found here is reported to the owner as a proposal for a web session. It is never fixed by diverging on Android.

## Hard rules

1. **Never change `project-planner-web` or `project-planner-ios`.** Read them only. Anything Android needs from them is a **proposal for the owner**, done in a web or iOS session through that repo's own process. No script here writes into either folder.
2. **Never edit the rulebook mirror.** `docs/RULEBOOK.md`, `canonical-business.js`, its `.sha256`, `canonical-manifest.json` and the fixtures change only through `scripts/sync-rulebook-from-web.sh`, in a PR titled "Sync rulebook x.y.z". `mirror-intact` fails a hand edit.
3. **Never write a second calculator.** No business rule (hours, pay, overtime, warnings, leave, timesheets, permissions, dates, who sees what, offline decisions…) is written in Kotlin. Kotlin passes inputs to the rulebook and shows its result. If the engine has no answer, the screen says "Couldn't load the rules — try again". It never guesses.
4. **Never touch production data, billing, Firebase rules, indexes, Cloud Functions or Firebase project settings.** Use the Firebase emulator and the owner's test organisation. The owner deploys and changes Firebase settings himself, from steps you give him.
5. **No production releases and no Google Play submissions** until the owner says so.
6. **Work in phases and stop where told.** `docs/HANDOVER.md` says where things stand.
7. **Secrets** (keystores, passwords, API keys) never go in chat, code, commits or docs.

## Rule 0: the rulebook comes first

Before any change that decides who sees what, what is counted, what is written to Firestore, or how a date, booking, warning, timesheet, invite, notification or permission behaves:

- Name the rulebook function the change calls, and the iOS wrapper it mirrors.
- If none exists, the rule is added to web `lib/canonical` first (a proposal for the owner). Kotlin never gets its own version, not even as a stopgap.
- Dates go to the engine as iOS passes them: ISO-8601 UTC for moments, `YYYY-MM-DD` for days, the organisation's IANA zone from `organizationTimeZone(country)`. Never the phone's zone (`scripts/check-no-device-zone.sh` fails it).
- Writes use the rulebook's write builders plus `writeMetadataFields(uid, 'android')`. Partial updates only.
- Reads go through the rulebook's document readers. No Android-only parser of business fields.

## Discrepancies

If Android disagrees with web or iOS, trace the first divergence in this order: database, query, organisation context, business rule, date rule, cache, then UI. Never patch a screen's number.

## How the owner works

- Not a developer. Plain English, numbered steps, one command per step saying what it does and what he should see.
- Don't open by agreeing. Tag claims [Certain] / [Likely] / [Guessing] and show evidence.
- End every message with `⏳ Waiting on … · Next … · Your move …`.
- Every change on its own branch and PR, with an independent review before merge. No model identifier in commits or PRs.
- Every brief and PR has the 4-factor table (Web / iOS / Android / Shared rule). CI checks it (`pr-body`).
