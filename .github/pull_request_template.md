<!--
Fill every section. CI (.github/workflows/pr-checklist.yml → scripts/check-pr-body.mjs) fails the PR
when a required heading is missing or left empty. Write "none" or "n/a" where nothing applies.
Docs-only PRs (every file under docs/ or .github/, or *.md) need only 4-factor and What I did NOT check.
Rules: AGENTS.md (this repo); project-planner-web docs/agent-rules/platform-guardrails.md and docs/OWNER_DECISIONS.md.
Tag claims [Certain], [Likely] or [Guessing].
-->

## Summary

<!-- What changed and why, in two or three sentences. -->

## 4-factor

<!-- Every change considers all four (owner decision 3 Nov, Android row 8 Dec). Keep the four rows. -->

| | What changes | Files |
|---|---|---|
| Web | | |
| iOS | | |
| Android | | |
| Shared rule | | |

## Owner decisions

<!-- Every docs/ANDROID_DECISIONS.md and web docs/OWNER_DECISIONS.md row this work implements or touches: ✓ done / ✗ not done. List judgement calls for the owner to confirm. -->

| Date | Decision (row) | Status in this PR |
|---|---|---|
| | | |

## Call sites

<!-- Every rulebook function this PR calls, and the iOS wrapper it mirrors. Kotlin never calculates a business answer itself. -->

| Path | Rulebook function ✓ / own calculation ✗ (fixed here / follow-up) |
|---|---|
| | |

## Ways in checked

<!-- Every link, button, notification, Home tile and deep link that opens the screen, on Android and iOS. -->

## Screen map rows updated

<!-- project-planner-web docs/SCREEN_MAP.md rows this PR affects (the map is updated in the web repo), or "none (no screen touched)". -->

## Deploy needed

<!-- Android never deploys Firebase. If web must deploy rules / indexes / functions, name the web PR — or "nothing to deploy". -->

## minimumAndroidBuild needed

<!-- yes / no, and why (web docs/agent-rules/platform-guardrails.md §4: pay, hours or who may write a document). -->

## Not done / follow-ups

<!-- Every finding not fixed here. "Out of scope" is fine; "not mentioned" is not. -->

## What I did NOT check

<!-- No real phone, emulator only, no production data, no Firebase… -->

## Checklist

- [ ] Call sites table: every rulebook function named, no Kotlin business rule
- [ ] Rulebook mirror untouched by hand (scripts/sync-rulebook-from-web.sh only)
- [ ] Rulebook parity tests pass on an emulator
- [ ] Screenshots light and dark (screen changes)
- [ ] Decisions table: every owner decision ✓/✗, judgement calls listed
- [ ] Not done / follow-ups listed
- [ ] What I did NOT check
