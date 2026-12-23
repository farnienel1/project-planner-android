# Web prompt: P510, a material line's status in words (23 Dec 2026)

Written 23 Dec 2026 from the Android chat (branch `materials-order-emails`), against the Android rulebook mirror 1.139.0.

**Why:** the "Review materials" sheet and the Materials cards show each line's status as "Draft", "Sent for quote" or
"Ordered". [Certain] iOS words it in Swift (`MaterialStatus.displayLabel`, `MaterialsModels.swift`), and the rulebook
has `normalizeMaterialWorkflowStatus` (the three values) but no words for them. Android uses its own strings with
iOS's words until then (known issue #420). Low priority: the words already match.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it when its checks are green and its review is done.
3. In the Android chat, type `rulebook <VERSION> merged`; Android syncs it and reads the words from the rulebook.

```text
Task: P510 — export the words for a material line's status from lib/canonical.

CONTEXT
- Android runs the packed rulebook through RulebookEngine (twin of iOS CanonicalBusinessEngine.swift); it may not decide
  wording of business values in Kotlin. Android and iOS are read only from here; write the iOS hand-off with
  npm run rulebook:handoff.
- Bump the rulebook's minor version, changelog in docs/RULEBOOK.md, own branch, independent review, build:canonical,
  manifest, contract fixtures, tests in canonical.test.ts.

WHAT TO ADD (lib/canonical/materials.ts, next to normalizeMaterialWorkflowStatus)
- MATERIAL_STATUS_LABELS = { draft: "Draft", sentForQuote: "Sent for quote", ordered: "Ordered" } (iOS
  MaterialStatus.displayLabel's words), frozen, and materialStatusLabel(raw) = MATERIAL_STATUS_LABELS[
  normalizeMaterialWorkflowStatus(raw)].
- Use it in web's Materials cards and the Send list's review, so web shows the same words.
- Tests: each synonym in MATERIAL_STATUS_SYNONYMS gives its label; an unknown word gives "Draft".
```
