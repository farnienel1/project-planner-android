# Rows from branch variation-rules

The A52 row was in `ready-variations-audits.md` and the others in `rows-settings.md`, which are not applied yet; the newer text is here.

## docs/ANDROID_PARITY_CHECKLIST.md

| P590 (new, A52 editor, known issue #512) | ~~**The standard variation trades and the picker's order.**~~ **Done** in 1.178.0 (branch `variation-rules`): `VARIATION_STANDARD_TRADES`, `variationTradeOptions(customTrades)` | Variations |
| P593 (new, A52 editor, known issue #514) | ~~**A catalogue item's unit on a variation.**~~ **Done** in 1.178.0 (branch `variation-rules`): `variationMaterialUnitFor(defaultUnit)` | Variations |
| P594 (new, A52 editor, known issue #517) | ~~**Merging two labour lines of one trade.**~~ **Done** in 1.178.0 (branch `variation-rules`): `variationLabourMergedLine(existing, added)` | Variations |
| P595 (new, A52 editor, known issue #518) | ~~**A material with no quantity typed.**~~ **Done** in 1.178.0 (branch `variation-rules`): `variationMaterialQuantityTyped(typed)` | Variations |
| P596 (new, A52 editor, known issues #517 and #519) | ~~(a) When two labour lines are the same trade~~ **Done** in 1.178.0 (branch `variation-rules`): `variationLabourTwin(lines, trade)`. ~~(b) The name stored for a person with no name~~ **Answered** by `personSignatureName` (known issue #519). ~~(c) The stored `parentName`~~ **Done** in 1.158.0 (`variationParentName`) | Variations |

## docs/ANDROID_KNOWN_ISSUES.md

| 512 | ~~**The trade picker offers your saved trades and any trade you type, not the standard list** (parity A52)~~ **Fixed** (P590, rulebook 1.178.0, branch `variation-rules`). [Certain] "All trades" and the chips show `variationTradeOptions` (the 20 standard trades, then the organisation's own A to Z, each once), after the trades typed on this form (iOS `VariationTrades.mergedPickerOptions`). A typed trade is saved to the organisation's list at once, in one transaction (`variationTradesWriteFields`), unless the list has it already, whatever its capitals (iOS `addCustomVariationTrade`). If that fails the form says why, and the trade stays on the line. The website saves it after the variation: which moment is right is with the owner | None | Nothing |
| 514 | ~~**Picking a material from the catalogue keeps the unit already chosen** (parity A52)~~ **Fixed** (P593, rulebook 1.178.0, branch `variation-rules`). [Certain] Each suggestion shows its unit, and picking it sets it: `variationMaterialUnitFor` of the item's `defaultUnit` (iOS `formUnit`). With no answer the unit stays as chosen and the form says "Couldn't load the rules — try again" | None | Nothing |
| 517 | ~~**Two labour lines of the same trade aren't noticed or merged on Android** (parity A52)~~ **Fixed** (P594 and P596 (a), rulebook 1.178.0, branch `variation-rules`). [Certain] "Add" asks `variationLabourTwin`; when the trade is there the amber box offers "Add separate" (a line of its own at the end) or "Merge" (`variationLabourMergedLine`, in the place of the line that is there). A line being edited is never asked about. The words are the iPhone's; the website's leave out "at 8 hrs each": which to keep is with the owner | None | Nothing |
| 518 | ~~**A material added with no quantity is refused on Android** (parity A52)~~ **Fixed** (P595, rulebook 1.178.0, branch `variation-rules`). [Certain] A blank quantity is 1 (`variationMaterialQuantityTyped`, asked before `variationMaterialQuantityError`), also when a line is changed. 0 is still refused, and a custom or subcontractor line still refuses a blank, as on the iPhone | None | Nothing |
