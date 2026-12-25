# Variations and site audits (A52, A53) after rulebook 1.178.0: plan
**Built** on 25 Dec 2026 (branches `variation-rules` and `audit-photos`, batch 24): kept for its file list. It was written before the rules came, when they were planned for 1.180.0; they are all in 1.178.0. Names only: read each signature in `canonical-manifest.json` and RULEBOOK first; where it differs from this page, the rulebook wins.
Short paths: DATA = `core/data/src/main/java/us/projectplanner/android/data`, UI = `app/src/main/java/us/projectplanner/android/ui/site`, RULES = `core/rulebook/src/main/java/us/projectplanner/android/rulebook`, UITEST = `app/src/androidTest/java/us/projectplanner/android/ui/site`, JVM = `app/src/test/java/us/projectplanner/android/ui/site`, RULETEST = `core/rulebook/src/androidTest/java/us/projectplanner/android/rulebook`. iPhone = `project-planner-ios/Project Planner/Views`.
Line numbers are those of branch `ready-variations-audits`. Two branches can work at once: 1 to 4 (variations) and 5 to 6 (audits) share no file.

## 1. `variationTradeOptions` (P590, #512)
iPhone: `Variations/VariationEditorSheet.swift`, "All trades" and the chips; saving a typed trade :1484, :1773, `Core/FirebaseBackend+Variations.swift`:982.
1. RULES/`VariationSaveRules.kt`:365, beside `parseVariationTrades`: the wrapper. Null = no answer.
2. UI/`VariationEditorController.kt`:464 `load()` (:481 to :485): ask it with the saved trades; :270 `savedTrades`, :610 `addTrade`, :618 `shownTrades()` go through its answer. No merging, sorting or "same trade" test stays in Kotlin (`distinctBy { lowercase() }` at :618 and `equals(ignoreCase)` at :613 go).
3. :207 `tradeChips`: typed trades and the first of the list, six at most (iPhone). If the function gives the chips, use those.
4. UI/`VariationEditorScreens.kt`:903 `VariationTradesContent`: the whole list. The line `variationTrades.note` (:915) and `variationTrades.empty` (:921) and their strings (`variation_editor_trade_note`, `variation_editor_no_saved_trades`) go.
5. A typed trade is also saved to the organisation's list, except where the function says it is there already: `variationTradesWriteFields` (packed today), one transaction in DATA beside `savedTrades`. Words: "Saved to your organisation’s trade list for next time." and, if it fails, "“X” was not saved to your trade list. … It is still used on this line."
Tests: RULETEST/`VariationSaveRulesTest.kt` (the fixture's order and duplicates); JVM/`VariationEditorControllerTest.kt` `aTypedTradeIsUsedAndOfferedFirst`, a typed trade saved once, a failed save said, no answer = "Couldn't load the rules — try again"; UITEST/`VariationEditorContentTest.kt` `allTradesAreSearchedAndAnotherIsTyped`, and "All trades" under each phone condition.

## 2. `variationLabourTwin`, `variationLabourMergedLine` (P594, P596 (a), #517)
iPhone: `VariationEditorSheet.swift`:192 `duplicateOf`, :789 to :830 the amber box, :1633 to :1691 the commit.
1. RULES/`VariationSaveRules.kt`:317, beside `variationLabourLineFields`: two wrappers (`Answered` for the twin, as "none" is an answer).
2. UI/`VariationEditorController.kt`:65 `LabourComposer`: new `duplicateOf: String? = null` (the form is kept across a restart, so a default value). :641 `commitLabour()`: when adding, ask the twin; found = set `duplicateOf`, add nothing. New `addSeparate()` (today's add) and `mergeLabour()` (`variationLabourMergedLine`, the line replaced in place, toast "<trade> merged — 16 hrs"). `duplicateOf` clears on a change of trade, crew or hours and on Cancel.
3. UI/`VariationEditorScreens.kt`:480 `LabourComposerBox`: the amber box "<trade> is already on this variation at 8 hrs each. Merge them into one line, or add a second line if this was a separate visit." with "Add separate" and "Merge" in place of Add. "Done" on the hours (the `onDone` in the hours `Stepper`) does nothing while the box shows (iPhone :453).
Tests: RULETEST/`VariationSaveRulesTest.kt`, both functions; JVM `aTradeAddedTwiceIsTwoLines` becomes "asks, then two lines with Add separate", plus Merge; UITEST `aTradeAlreadyThereIsAddedLikeAnyOther` becomes the box with its two buttons, and the box under each phone condition.

## 3. `variationMaterialQuantityTyped` (P595, #518)
iPhone: `VariationEditorSheet.swift` about :1709 (a blank is 1).
1. RULES/`VariationSaveRules.kt`:321, beside `variationMaterialQuantityError`.
2. UI/`VariationEditorController.kt`:703 in `commitMaterial()`: its answer in place of `composer.quantity.trim()`, before `variationMaterialQuantityError`.
Tests: RULETEST wrapper (blank, spaces, a number); JVM `aMaterialIsCheckedThenAdded` (its blank case is then added as the rule says; "0" is still refused).

## 4. `variationMaterialUnitFor` (P593, #514)
iPhone: `VariationEditorSheet.swift`:392 (the unit beside each suggestion), :1820 `formUnit`.
1. RULES/`VariationSaveRules.kt`:314, beside `variationMaterialUnits`.
2. UI/`VariationEditorController.kt`:184 `suggestions` holds name and unit, not only the name; :676 to :688 `setMaterial` keeps the item's default unit and asks the rule; :693 `pickMaterial` sets both. No answer: the unit stays as chosen, as today.
3. UI/`VariationEditorScreens.kt`:630 to :640: the unit at the end of each suggestion.
Tests: RULETEST wrapper for each unit of the fixture; JVM (new) a picked material takes its unit, and keeps the chosen one with no answer; UITEST `aMaterialIsTypedOrPicked`.

## 5. `SITE_AUDIT_PHOTO_SPEC` (P131 (b), #693, #78 (2)): 1280 px, JPEG quality 0.72
iPhone: `SiteAudit/SiteAuditMediaProcessor.swift`:16, :25, :90.
1. RULES/`SiteAuditRules.kt`: the constant's wrapper. The two numbers are never written in Kotlin.
2. The redraw exists for profile photos: `ui/profile/ProfilePhotoJpeg.kt`:19 (turned upright, no EXIF or GPS). Lift the part that draws one file at a size and a quality; do not copy it.
3. Where: when the photo is picked, before it is kept, so the draft, the PDF and the upload all hold the small one.
   - A job's audit: UI/`SiteAuditCreateController.kt`:399 (beside `stripLocation`, :123), wired at UI/`SiteAuditCreateScreens.kt`:204. `SiteAuditSender.kt`:314 to :317 then sends what is kept; its "never shrunk" comment (:140) goes.
   - A personal audit: UI/`PersonalAuditFormController.kt`:261 (beside `stripLocation`, :113), wired at UI/`PersonalSiteAuditCreateScreens.kt`:135; sent at `PersonalSiteAuditEditor.kt`:208.
   - The kept file is a JPEG then: its name and type go with it (`uploadFileExtension`). A photo that cannot be drawn is refused as today, never sent whole.
Tests: RULETEST/`SiteAuditRulesTest.kt`; JVM: both controllers keep the smaller file, no answer = the photo is not taken and the rules line shows; emulator: a 4000 px photo comes out 1280 on its longer side, upright, a small one is not enlarged.

## 6. `siteAuditPhotosNotLoadedText` (P130 (f), #77 (1))
iPhone: `SiteAuditView.swift`:2271 to :2282 (alert), :2422 to :2443 (share); `SiteAudit/SiteAuditPDFBuilder.swift`:199.
1. RULES/`SiteAuditReportRules.kt`: the wrapper (`Answered`: nothing to say is an answer).
2. UI/`SiteAuditReportController.kt`:156 `build()`: count the photos with a link (`photoLoads`) and those not drawn, and hand both to the rule after the file is written; `Built.Ready` (:151) carries its words. :67 `SiteAuditReportUi`: `warning: String? = null`, with the file held back; new `shareAnyway()` and `cancelShare()` (the file is deleted).
3. The alert "Some photos are missing" with "Share anyway" and "Cancel" on the audit's page (UI/`SiteAuditScreens.kt`:668, beside the share effect) and on the Submitted page (UI/`SiteAuditCreateScreens.kt`:369). The iPhone warns on these only, not for a personal audit's PDF (UI/`SiteAuditScreens.kt`:884): follow RULEBOOK §29 if it says otherwise.
Tests: RULETEST/`SiteAuditReportRulesTest.kt` (none, one, some, all missing); JVM/`SiteAuditReportControllerTest.kt`: warned before sharing, Share anyway, Cancel deletes the file, all loaded = shared at once; UITEST/`SiteAuditContentTest.kt` the alert, and under each phone condition.

## When these are in
Known issues to close: #512, #514, #517, #518 and #77 (1); #693 and #78 (2) lose their photo size part. Rows then say only: A52 P592 (the owner's); A53 P700, P701, P702 (the owner's). Both still need a try on a real phone.
