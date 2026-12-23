# Web prompt: what the variation form still works out in each app (P590 to P596)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.148.0. Android branch `variations-save-146`
(parity A52) adds, edits and changes the status of a variation with the rulebook's answers (1.146.0). A few small
things are still decided separately by the iPhone and the web app. Android leaves them out until the rulebook answers (known
issues #512 to #514 and #516 to #519). **P596 (c) comes first:** every new variation stores its job's name, so Android does not
offer Add variation until the rulebook has a function for it.

## For you

1. **One decision first (P591).** When a job has no job number and no site name, web calls it "Job" on the variation and
   the iPhone leaves the name empty. Which should all three apps use? Put your answer where the block says `<WORDING>`.
2. Open a **web** chat in `project-planner-web` and paste the block below.
3. Let it finish, get its independent review, and merge it when the checks are green.
4. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR, then
   uses the new exports.

P596 (c), with P591, is needed before anyone can add a variation on Android. The rest is low priority: until then a trade is
typed instead of picked, the hours have one shortcut, the unit is one tap, two lines of the same trade are not noticed or
merged, a material needs its quantity typed, and a person with no name on their profile can't add a variation or change its
status.

```text
Task: Android proposals P590 to P596 (RULEBOOK §22, variations). Keep every other answer as it is.

P590. The standard variation trades. iOS VariationTrades.standard and mergedPickerOptions(custom:) (Swift) and web's own
list decide what the trade picker offers and in what order; neither is exported. Proposal: export the standard list and
variationTradeOptions(customTrades) giving the merged, ordered, de-duplicated options, and let variationTradesWriteFields
leave out a trade that is already standard, as iOS addCustomVariationTrade does today.

P591. The job name stored on a variation. Web parentDisplayName(jobNumber, siteName) answers "Job" when both are blank;
iOS stores an empty name. The owner's answer: <WORDING>. Proposal: export variationParentName({ jobNumber, siteName }).

P592. The "Hours each" shortcuts. iOS shows Half day, Full day and Day + 2, worked out from the organisation's
weekdayPaidHours; web shows 4, 8 and 10. Proposal: export variationHourShortcuts(weekdayPaidHours) answering
[{ label, hours }], so an organisation with a 7.5 hour day sees the same shortcuts everywhere.

P593. A catalogue item's unit on a variation. iOS and web each map the catalogue item's defaultUnit to one of
VARIATION_MATERIAL_UNITS (no, m, box, kg); iOS in Swift (VariationEditorSheet.formUnit: box is box, length is m, anything
else is no). Proposal: export variationMaterialUnitFor(defaultUnit).

P594. Merging two labour lines of one trade. When a trade is already on the variation iOS offers Merge, worked out in
Swift: the line becomes one operative with both lines' hours added up. Proposal: export variationLabourMergedLine(existing,
added) answering the stored line (variationLabourLineFields) and the hours, so the crew kept after a merge is decided once.

P595. A material with no quantity typed. iOS saves it as 1 (Swift); variationMaterialQuantityError refuses a blank. Decide
which is right and say it in RULEBOOK §22: either the blank is refused everywhere, or export the default quantity.

P596. Three smaller answers. (a) When two labour lines count as the same trade: iOS compares the text exactly, so
"Electrician" and "electrician " are two trades. Proposal: export variationLabourTwin(lines, trade) answering the line's id
or null. (b) The name stored as createdByName and in statusHistory for a person with no name: iOS stores the full name,
else the email, else "Unknown". Proposal: export variationActorName(user). (c) Needed first, as Android
offers no Add variation without it: how the job's name is put together for parentName from its number and site
("J-1 · Station Road"), answered by variationParentName of P591 when both are there.

Add contract ruleCalls for each. Bump the rulebook version and note it in the changelog.
```
