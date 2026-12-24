# Web prompt: P667, what a talk's row in the library shows (24 Dec 2026)

**Not needed any more (24 Dec 2026): do not paste this.** The rulebook's `toolboxTalksForJob` already gives all of it, and
Android now shows it (known issue #650).

Written 24 Dec 2026 from the Android chat, against rulebook 1.164.0.

**Why:** the iPhone's Library tab shows, on every talk, its purpose line, its trade and "Approved" or "Draft". The
rulebook's `toolboxTalkPicker` gives each row only an id, a reference, a title, one small line and whether it has a file,
so Android's Library tab cannot show those until the talk is opened (known issue #650). Android may not work them out.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it when its checks are green and its review is done.
3. In the Android chat, type `rulebook <VERSION> merged`; Android syncs it and adds the three to the rows.

```text
Task: P667 — give the toolbox talk library's rows what the iPhone's Library tab shows on them.

CONTEXT
- Android runs the packed rulebook through RulebookEngine (twin of iOS CanonicalBusinessEngine.swift); it may not decide
  business rules in Kotlin. Android and iOS are read only from here; write the iOS hand-off with npm run rulebook:handoff.
- Bump the rulebook's minor version, changelog in docs/RULEBOOK.md, own branch, independent review, build:canonical,
  manifest, contract fixtures, tests in canonical.test.ts.
- toolboxTalkPicker (lib/canonical/toolboxTalkLibrary.ts) returns ToolboxTalkPickerRow
  { id, reference, title, detailText, hasFile }.

ASK
Add to ToolboxTalkPickerRow, leaving the fields it has as they are:
(a) purpose: the talk's purpose line, as stored ('' when it has none).
(b) tradeText: toolboxTalkTradeText(talk).
(c) statusText and approved: "Approved" / "Draft" from the talk's status, as iOS HSLibraryRow draws them.
(d) uploaded: true when the organisation uploaded it (source 'uploaded'), for the "Your upload" pill.
Keep the iPhone's words (HSComponents.swift HSLibraryRow); say in the hand-off if web's library differs.
```
