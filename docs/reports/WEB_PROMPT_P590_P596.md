# Web prompt: what the variation form still works out in each app (P590, P592 to P596 (a))

First written 23 Dec 2026; checked again 24 Dec against rulebook 1.176.0, the website's code and the iPhone's. Android
branch `rows-settings` (parity A52, known issues #512 to #514, #517 and #518).

**Done since:** P591 and P596 (c) are `variationParentName` (1.158.0). P596 (b), the writer's name, is `personSignatureName`
(known issue #519). Neither is asked again.

## For you

1. **One decision (P592).** The buttons beside "Hours each" are Half day, Full day and Day + 2 on both apps, but the hours
   differ: the iPhone works them out from the company's paid day (7.5 hours gives 3.75, 7.5 and 9.5), the website always
   uses 4, 8 and 10. Which should all three apps use? Recommended: the company's day. Put the answer at `<ANSWER>`.
2. Open a **web** chat in `project-planner-web` and paste the block below. The other four need no decision: the apps agree
   today, or only the iPhone does it.
3. Merge it when its checks are green and its review is done.
4. In the Android chat, type `rulebook <VERSION> merged`.

Until then a trade is typed instead of picked, there is one hours button, the unit is one tap, two lines of the same trade
are not noticed, and a material needs its quantity typed.

```text
Task: Android proposals P590, P592, P593, P594, P595 and P596 (a) (RULEBOOK §22, variations). Four of them only move code
that both apps already agree on into lib/canonical. Checked against 1.176.0: none of these exports exists yet.

P590. The standard trades. iOS Core/VariationTrades.swift (standard, mergedPickerOptions) and web
lib/variations/variationModel.ts (VARIATION_TRADES, mergedVariationTradeOptions) hold the same 20 trades, then the
company's own A to Z, without repeats whatever the capitals. Move them: the list and variationTradeOptions(customTrades). Let
variationTradesWriteFields leave out a trade that is already standard, as iOS addCustomVariationTrade does.

P592. The "Hours each" buttons. iOS: Half day = half of weekdayPaidHours, Full day, Day + 2 = full + 2. Web
NewVariationSheet DEFAULT_PRESETS: the same three names, fixed at 4, 8 and 10; no caller passes hourPresets.
THE OWNER'S ANSWER: <ANSWER>. Export variationHourShortcuts(weekdayPaidHours) answering [{ label, hours }].

P593. The unit of a material picked from the catalogue. iOS VariationEditorSheet.formUnit: box is box, length is m,
anything else is no. Web's sheet can suggest materials but no page passes it a catalogue, so only the iPhone does this
today. Export variationMaterialUnitFor(defaultUnit), one of VARIATION_MATERIAL_UNITS.

P594 and P596 (a). Two labour lines of one trade. Both apps do the same: when the trade's exact text is already on the
variation they ask "Add separate" or "Merge"; a merge is one operative with both lines' hours added up. Export
variationLabourTwin(lines, trade), the line's id or null, and variationLabourMergedLine(existing, added), the stored line
(variationLabourLineFields) with its hours.

P595. A material with the quantity left blank. Both apps save 1 (web NewVariationSheet `mQty.trim() || '1'`, iOS
commitMaterial), then ask variationMaterialQuantityError, which refuses a blank. Export the default (for example
VARIATION_MATERIAL_DEFAULT_QUANTITY) and say it in RULEBOOK §22.

Add contract ruleCalls for each. Bump the rulebook version and note it in the changelog.
```
