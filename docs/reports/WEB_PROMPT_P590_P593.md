# Web prompt: what the variation form still works out in each app (P590 to P593)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.147.0. Android branch `variations-save-146`
(parity A52) adds, edits and changes the status of a variation with the rulebook's answers (1.146.0). Four small things
are still decided separately by the iPhone and the web app, so Android leaves them out (known issues #512, #513, #514 and
#516).

## For you

1. **One decision first (P591).** When a job has no job number and no site name, web calls it "Job" on the variation and
   the iPhone leaves the name empty. Which should all three apps use? Put your answer where the block says `<WORDING>`.
2. Open a **web** chat in `project-planner-web` and paste the block below.
3. Let it finish, get its independent review, and merge it when the checks are green.
4. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR, then
   uses the new exports.

Low priority: until then a trade is typed instead of picked, the hours have one shortcut, the unit is one tap, and Add
variation is off on a job with neither a number nor a name.

```text
Task: Android proposals P590 to P593 (RULEBOOK §22, variations). Keep every other answer as it is.

P590. The standard variation trades. iOS VariationTrades.standard and mergedPickerOptions(custom:) (Swift) and web's own
list decide what the trade picker offers and in what order; neither is exported. Proposal: export the standard list and
variationTradeOptions(customTrades) giving the merged, ordered, de-duplicated options, and let variationTradesWriteFields
leave out a trade that is already standard, as iOS addCustomVariationTrade does today.

P591. The job name stored on a variation. Web parentDisplayName(jobNumber, siteName) answers "Job" when both are blank;
iOS stores an empty name. The owner's answer: <WORDING>. Proposal: export variationParentName({ jobNumber, siteName }).

P592. The "Hours each" shortcuts. iOS shows Half day, Full day and Day + 2, worked out from the organisation's
weekdayPaidHours; web shows 4, 8 and 10. Proposal: export variationHourShortcuts(weekdayPaidHours) answering
[{ label, hours }], so an organisation with a 7.5 hour day sees the same shortcuts everywhere.

P593. A catalogue item's unit on a variation. iOS maps the catalogue item's order unit to one of
VARIATION_MATERIAL_UNITS (no, m, box, kg) in Swift (formUnit). Proposal: export variationMaterialUnitFor(orderUnit).

Add contract ruleCalls for each. Bump the rulebook version and note it in the changelog.
```
