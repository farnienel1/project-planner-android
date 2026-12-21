# Project Planner Android

The rules live in `AGENTS.md`, imported below, so there is still one rulebook. The standing brief imported after it adds how to work, never a rule.

@AGENTS.md

The standing brief for every chat (goal, definition of done, how to work, when to ask the owner):

@docs/MASTER_PROMPT.md

Read `docs/RULEBOOK.md` (a mirror of web's rulebook — never edit it here) before changing bookings, warnings, invoicing, labour, organisation context, dates, people, invites, notifications, or billing.

Read `docs/HANDOVER.md` first in every new chat: it says which phase the work is in and where to stop.

## Always

1. Shared rules come from `RulebookEngine` (`core/rulebook`), which runs `canonical-business.js`. Search the packed exports (`canonical-manifest.json`) and call the existing function. Name the function and its iOS wrapper in your report.
2. Never hand-edit the mirror. Never add a second calculator, status enum or toggle list in a screen or repository.
3. A new shared rule starts in `project-planner-web` `lib/canonical` with a rulebook version bump. Take it with `scripts/sync-rulebook-from-web.sh` in its own PR.
4. Rulebook tests need an emulator: `./gradlew :core:rulebook:connectedDebugAndroidTest`. Fast tests: `./gradlew testDebugUnitTest`.
