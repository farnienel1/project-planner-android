# Web prompt: P380, the Warnings priorities (20 Dec 2026)

Written 20 Dec 2026 from the Android chat, against Android `main` (rulebook mirror 1.131.0) and web `main` `b77b56c` (rulebook 1.131.0).

**Why:** the iPhone's Warnings hero shows how many active warnings are **High**, **Medium** and **Low**, and its empty state
and hero legend describe the three. Which warning is which priority is decided in Swift (iOS `Warning.priority` in
`WarningModels.swift`, counted by `WarningsService.highCount` / `mediumCount` / `lowCount`). The rulebook gives a
`severity` on some rows only (`qualificationExpiryRows` and `materialCutOffWarningRows` say "low"; `leaveCoverageRows`
says "high" for a booking during leave and "medium" for half-day unbooked), and none on `operativeClashGroups`,
`managerClashGroups`, `unverifiedOperativeRows` or `unbookedLabourRows`.
Android may not decide priorities in Kotlin, so its hero shows the active count only (known issue #281).

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it when its checks are green and its review is done.
3. In the Android chat, type `rulebook <VERSION> merged`; Android syncs it and draws the High / Medium / Low counts.

```text
Task: P380 — give every Warnings row its priority from the rulebook, as the iPhone shows it today.

CONTEXT
- Android runs the packed rulebook through RulebookEngine (twin of iOS CanonicalBusinessEngine.swift); it may not decide
  business rules in Kotlin. Android and iOS are read only from here; write the iOS hand-off with npm run rulebook:handoff.
- Bump the rulebook's minor version, changelog in docs/RULEBOOK.md, own branch, independent review, build:canonical,
  manifest, contract fixtures, tests in canonical.test.ts.

ASK
(a) A `severity` field ("high" | "medium" | "low") on every row of operativeClashGroups (iOS: operative booking clash =
    high), managerClashGroups (manager / admin overlap = medium), unbookedLabourRows (unbooked labour = high) and
    unverifiedOperativeRows (iOS: low, under Qualifications), matching what the iPhone's `Warning.priority` gives each type today.
(b) warningSeverityCounts(rows) → { high, medium, low }: the hero's three counts over the active rows, so no platform
    counts them itself.
(c) WARNINGS_PRIORITY_LEGEND_TEXT: the hero's legend line ("High: operative booking clashes, unbooked labour, and
    bookings during annual leave (approve clashes for the weekly report) · Medium: manager/admin overlaps and
    half-day unbooked · Low: materials and qualifications", built with LEAVE_COVER_WARNING_TITLE as iOS does), and the
    empty state's line ("High: operative booking clashes and unbooked labour. Medium: manager/admin overlaps (tick for
    weekly report). Low: materials and qualifications.").
Keep the iPhone's behaviour exactly; say in the hand-off if web's Warnings page differs.
```
