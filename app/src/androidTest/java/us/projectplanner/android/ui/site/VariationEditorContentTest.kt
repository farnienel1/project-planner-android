package us.projectplanner.android.ui.site

import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.data.NotRead
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsFocused
import us.projectplanner.android.ui.assertTextsNotCut
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.lang.reflect.Proxy
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VariationView
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.rulebook.VariationCostInput
import us.projectplanner.android.rulebook.VariationHourShortcut
import us.projectplanner.android.rulebook.VariationTwinWarning
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.files.AttachmentPicker
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition

/** Add variation, Edit and the status control (parity A52; iOS `VariationEditorSheet`, `VariationDetailView.statusControl`). */
@RunWith(AndroidJUnit4::class)
class VariationEditorContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    /** Every call the form makes, as "name(arguments)". */
    private val calls = mutableListOf<String>()
    private val actions = Proxy.newProxyInstance(VariationEditorActions::class.java.classLoader, arrayOf(VariationEditorActions::class.java)) { self, method, args ->
        when (method.name) {
            // Compose compares and hashes what it is given: those are not calls the form makes.
            "equals" -> self === args[0]
            "hashCode" -> System.identityHashCode(self)
            "toString" -> "the form's actions"
            else -> {
                calls += method.name + (args?.joinToString(",", "(", ")") ?: "()")
                null
            }
        }
    } as VariationEditorActions

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private val empty = VariationEditorUi(
        editingId = null, jobName = "J-1 · Station Road", number = "VO-002", numberNote = VariationNumberNote.NEXT, heading = "Extra lighting",
        materialComposer = MaterialComposer(unit = "no"), units = listOf("no", "m", "box", "kg"), trades = listOf("Electrician", "Plumber"),
        fullDayHours = 8.0, hourShortcuts = listOf(VariationHourShortcut("Half day", 4.0), VariationHourShortcut("Full day", 8.0), VariationHourShortcut("Day + 2", 10.0)), canSeeCosts = true, currencySymbol = "£", evidenceLimit = 10,
        figures = VariationFigures(labourHours = 0.0, hoursTexts = mapOf(0.0 to "0"), customTotal = "£0.00", subcontractorTotal = "£0.00", customComposerTotal = "£0.00", subcontractorComposerTotal = "£0.00"),
    )

    private val full = empty.copy(
        labour = listOf(json("""{"id":"L1","trade":"Electrician","operatives":2,"hoursEach":4,"hours":8}"""), json("""{"id":"L2","trade":"Plasterer","hours":3}""")),
        materials = listOf(json("""{"id":"M1","name":"Cable","quantity":"2.5m","quantityValue":2.5,"unit":"m"}""")),
        customLines = listOf(json("""{"id":"C1","name":"Skip","description":"Eight yard","quantity":2,"cost":150}""")),
        subcontractorLines = listOf(json("""{"id":"S1","subcontractorId":"f1","name":"Acme","quoteNumber":"Q-9","quantity":1,"cost":99.5}""")),
        evidence = listOf(VariationEvidenceRow("E1", "photo.jpg"), VariationEvidenceRow("E2", "A plan of the riser cupboard on level 4.pdf", queued = true)),
        firms = listOf("f1" to "Acme", "f2" to "Bolt Ltd"),
        figures = VariationFigures(
            labourHours = 11.0, hoursTexts = mapOf(11.0 to "11", 8.0 to "8", 4.0 to "4", 3.0 to "3"), crewTexts = mapOf("L1" to "2 × 4h = 8h"), customTotal = "£300.00", subcontractorTotal = "£99.50",
            costTexts = mapOf("C1" to "2 × £150.00 = £300.00", "S1" to "1 × £99.50 = £99.50"), customComposerTotal = "£0.00", subcontractorComposerTotal = "£0.00",
        ),
    )

    /**
     * Typing opens no on-screen keyboard here. On a phone it comes up a moment later, outside what the test waits for, and
     * moves the page between the scroll to a button and the tap on it, so the tap can miss (seen on GitHub, 24 Dec).
     */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun show(ui: VariationEditorUi) = rule.setContent {
        InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) { VariationEditorContent(ui, actions) }
    }

    private fun reach(tag: String) = rule.onNodeWithTag("variationEditor.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }

    // MARK: - Evidence (iOS `evidenceCard`)

    private val picked = mutableListOf<String>()
    private val picker = AttachmentPicker({ picked += "camera" }, { picked += "library" }, { picked += "files" })

    @Test fun evidenceIsAddedFromTheCameraTheLibraryOrFiles() {
        rule.setContent { VariationEditorContent(empty, actions, picker) }
        rule.onNodeWithTag("variationEditor.page").performScrollToNode(hasText("Please upload any supporting evidence here"))
        reach("variationEditor.evidence.note").assertTextEquals("Add as many as you need — up to 10 photos or PDFs per variation.")
        for (tag in listOf("takePhoto", "photoLibrary", "chooseFiles")) {
            reach("variationEditor.takePhotosOrChooseFiles").performClick()
            rule.onNodeWithTag("variationEditor.$tag").performClick()
            rule.onNodeWithTag("variationEditor.$tag").assertDoesNotExist()
        }
        reach("variationEditor.takePhotosOrChooseFiles").performClick()
        rule.onNodeWithTag("variationEditor.cancel2").performClick()
        assertEquals(listOf("camera", "library", "files"), picked)
        assertTrue(calls.isEmpty())
    }

    /** Known issue #1131: a photo out of the cloud may never come, so the page says it waits and can go on without it. */
    @Test fun aPhotoOnItsWayIsSaidAndCanBeLetGo() {
        var ui by mutableStateOf(full.copy(checkingFiles = true))
        rule.setContent { VariationEditorContent(ui, actions, picker) }
        reach("variationEditor.evidence.coming").assertTextEquals("Preparing\u2026")
        reach("variationEditor.evidence.coming.stop").performClick()
        assertEquals(listOf("stopWaiting()"), calls)
        ui = full
        rule.onNodeWithTag("variationEditor.evidence.coming").assertDoesNotExist()
    }

    @Test fun filesAreListedAndRemoved() {
        var ui by mutableStateOf(full.copy(evidenceNotice = "The file itself is kept."))
        rule.setContent { VariationEditorContent(ui, actions, picker) }
        rule.onNodeWithTag("variationEditor.page").performScrollToNode(hasTestTag("variationEditor.evidence.note"))
        rule.onNodeWithTag("variationEditor.evidence.total", useUnmergedTree = true).assertTextEquals("2 files")
        rule.onNodeWithTag("variationEditor.evidence.0.name", useUnmergedTree = true).assertTextEquals("photo.jpg")
        rule.onNodeWithTag("variationEditor.evidence.1.name", useUnmergedTree = true).assertTextEquals("A plan of the riser cupboard on level 4.pdf — queued")
        rule.onNodeWithTag("variationEditor.evidence.note").assertTextEquals("2 of 10 added. Photos and PDFs.")
        reach("variationEditor.evidence.0.remove").performClick()
        assertEquals(listOf("removeEvidence(E1)"), calls)
        reach("variations.evidence.keptNotice").assertTextEquals("The file itself is kept.")
        ui = full.copy(evidence = List(10) { VariationEvidenceRow("E$it", "$it.jpg") })
        reach("variationEditor.evidence.note").assertTextEquals("10 of 10 added — that is the limit")
        reach("variationEditor.addMoreEvidence").assertIsNotEnabled()
    }

    @Test fun whatWentWrongWithTheFiles() {
        var error by mutableStateOf<VariationEditorError>(VariationEditorError.SavedWithoutFiles(1, null))
        rule.setContent { VariationEditorContent(empty.copy(error = error), actions) }
        for ((why, words) in listOf(
            VariationEditorError.SavedWithoutFiles(1, null) to "The variation was saved. One file did not upload.",
            VariationEditorError.SavedWithoutFiles(2, null) to "The variation was saved. 2 files did not upload.",
            VariationEditorError.SavedWithoutFiles(2, VariationEditorError.EvidenceOverLimit(10, 2)) to "The variation was saved. Up to 10 files per variation. 2 files were not added.",
            VariationEditorError.FileNotRemoved(VariationEditorError.Words("No permission.")) to "Could not remove this file. No permission.",
        )) {
            error = why
            rule.onNodeWithTag("variationEditor.error").assertIsDisplayed().assertTextEquals(words)
        }
    }

    // MARK: - The form

    @Test fun aNewVariationShowsItsNumberItsCardsAndWhatSavingDoes() {
        show(empty)
        rule.onNodeWithText("New variation").assertIsDisplayed()
        rule.onNodeWithText("VO-002 · next number", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Saves as Open on J-1 · Station Road and notifies every admin").assertIsDisplayed()
        for (line in listOf("No labour added yet.", "No materials added yet.", "No custom items added yet.", "No subcontractors added yet.")) {
            rule.onNodeWithTag("variationEditor.page").performScrollToNode(hasText(line))
        }
        reach("variationEditor.evidence.note").assertIsDisplayed()
        // The bar scrolls with the page here (every `PPPage`); "Save variation" at the foot stays.
        rule.onNodeWithTag("variationEditor.saveVariation").assertIsEnabled().performClick()
        reach("variationEditor.save").assertIsEnabled().performClick()
        assertEquals(listOf("save()", "save()"), calls)
    }

    @Test fun withNoHeadingOrWhileSavingSaveIsOff() {
        var ui by mutableStateOf(empty.copy(heading = " "))
        rule.setContent { VariationEditorContent(ui, actions) }
        rule.onNodeWithTag("variationEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("variationEditor.saveVariation").assertIsNotEnabled()
        ui = empty.copy(busy = true)
        rule.onNodeWithText("Saving…").assertIsDisplayed()
        rule.onNodeWithTag("variationEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("variationEditor.cancel").assertIsEnabled().performClick()
        assertEquals("the form can be left while it saves, as on the iPhone", listOf("cancel()"), calls)
    }

    /** While it saves nothing can be typed or picked: the form closes once its files are up, and that would never have been sent. */
    @Test fun nothingCanBeTypedOrPickedWhileItSaves() {
        val typing = full.copy(
            labourComposer = LabourComposer(open = true, hours = "8"), materialComposer = MaterialComposer(name = "Clip", unit = "no"),
            suggestions = listOf(VariationMaterialHit("Clips", "box")),
        )
        var ui by mutableStateOf(typing.copy(busy = true))
        rule.setContent { VariationEditorContent(ui, actions, picker) }
        val held = listOf(
            "number", "heading", "description", "labour.0.edit", "labour.0.remove", "labour.trade", "labour.chip.0", "labour.allTrades", "labour.operatives", "labour.operatives.more",
            "labour.hours", "labour.hours.more", "labour.hours.0", "material.0.edit", "material.0.remove", "material.name", "material.quantity", "material.unit.m", "material.suggestion.0",
            "material.commit", "custom.0.remove", "subcontractor.pick", "evidence.0.remove", "addMoreEvidence",
        ).map { "variationEditor.$it" }
        held.forEach { reach(it).assertIsNotEnabled() }
        ui = typing
        held.forEach { reach(it).assertIsEnabled() }
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun offlineOrWithoutTheRulesItSaysSo() {
        var ui by mutableStateOf(empty.copy(blocked = "Connect to the internet to change this"))
        rule.setContent { VariationEditorContent(ui, actions) }
        rule.onNodeWithText("Connect to the internet to change this").assertIsDisplayed()
        rule.onNodeWithTag("variationEditor.save").assertIsNotEnabled()
        ui = empty.copy(rulesUnavailable = true, number = null)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("variationEditor.retry").performClick()
        assertEquals(listOf("retry()"), calls)
    }

    @Test fun theNumberIsTypedOverOrGoesBackToTheNextOne() {
        var ui by mutableStateOf(empty)
        rule.setContentWithoutKeyboard { VariationEditorContent(ui, actions) }
        rule.onNodeWithTag("variationEditor.number").performClick()
        rule.onNodeWithTag("variationEditor.number.next").assertDoesNotExist()
        rule.onNodeWithTag("variationEditor.number.field").performTextReplacement("EX-9")
        rule.onNodeWithTag("variationEditor.number.save").performClick()
        ui = empty.copy(number = "EX-9", numberNote = VariationNumberNote.OWN)
        rule.onNodeWithTag("variationEditor.number").performClick()
        rule.onNodeWithTag("variationEditor.number.next").performClick()
        assertEquals(listOf("setNumber(EX-9)", "useNextNumber()"), calls)
    }

    @Test fun anEditKeepsItsNumberAndTellsNobody() {
        show(full.copy(editingId = "v1", numberNote = VariationNumberNote.FIXED))
        rule.onNodeWithText("Edit variation").assertIsDisplayed()
        rule.onNodeWithText("VO-002 · fixed", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("variationEditor.number").assertIsNotEnabled()
        rule.onNodeWithTag("variationEditor.savesAs").assertDoesNotExist()
    }

    // MARK: - Lines

    @Test fun linesShowTheRulebooksFiguresAndAreEditedOrRemoved() {
        show(full)
        rule.onNodeWithTag("variationEditor.labour.total").assertExists()
        rule.onNodeWithText("2 × 4h = 8h").assertExists()
        reach("variationEditor.labour.0.edit").performClick()
        reach("variationEditor.labour.1.remove").performClick()
        reach("variationEditor.material.0.remove").performClick()
        reach("variationEditor.custom.0.edit").performClick()
        rule.onNodeWithText("2 × £150.00 = £300.00").assertExists()
        reach("variationEditor.subcontractor.0.remove").performClick()
        rule.onNodeWithText("Quote Q-9").assertExists()
        rule.onNodeWithContentDescription("Remove Acme").assertExists()
        assertEquals(listOf("editLabour(L1)", "removeLabour(L2)", "removeMaterial(M1)", "editCustom(C1)", "removeSubcontractor(S1)"), calls)
    }

    @Test fun aLabourItemIsTypedWithAChipStepsAndAdd() {
        var ui by mutableStateOf(empty)
        rule.setContent { VariationEditorContent(ui, actions) }
        reach("variationEditor.labour.add").performClick()
        ui = empty.copy(labourComposer = LabourComposer(open = true, hours = "8"))
        reach("variationEditor.labour.chip.1").performClick()
        reach("variationEditor.labour.commit").assertIsNotEnabled()
        ui = empty.copy(labourComposer = LabourComposer(open = true, trade = "Plumber", operatives = "2", hours = "4"), figures = empty.figures.copy(composerHours = 7.25, hoursTexts = mapOf(0.0 to "0", 7.25 to "7.25")))
        reach("variationEditor.labour.operatives.more").performClick()
        reach("variationEditor.labour.hours.less").performClick()
        reach("variationEditor.labour.hours.1").performClick()
        rule.onNodeWithText("Add · 7.25 hrs").assertExists()
        reach("variationEditor.labour.commit").performClick()
        assertEquals(listOf("openLabour()", "chooseTrade(Plumber)", "bumpOperatives(1)", "bumpHours(-0.5)", "setHours(8)", "commitLabour()"), calls)
    }

    /** iOS `hourPresets` (P592): a button for each answer of the rule, in its order, and none while it has none. */
    @Test fun theHoursButtonsEachSetTheirHours() {
        var ui by mutableStateOf(empty.copy(labourComposer = LabourComposer(open = true, trade = "Plumber")))
        rule.setContent { VariationEditorContent(ui, actions) }
        // The page first, by what stands under the line of buttons; then the line sideways: a scroll moves only what is nearest around it.
        reach("variationEditor.labour.commit")
        for ((index, label) in listOf("Half day", "Full day", "Day + 2").withIndex()) {
            rule.onNodeWithTag("variationEditor.labour.hours.$index").performScrollTo().assertTextEquals(label).performClick()
        }
        assertEquals(listOf("setHours(4)", "setHours(8)", "setHours(10)"), calls)
        ui = ui.copy(hourShortcuts = emptyList())
        for (index in 0..2) rule.onNodeWithTag("variationEditor.labour.hours.$index").assertDoesNotExist()
        reach("variationEditor.labour.hours").assertExists()
    }

    /** iOS `accessibilityLabel`: what the box is for, where its own words are short. */
    @Test fun theBoxesSayWhatTheyAreFor() {
        show(empty.copy(labourComposer = LabourComposer(open = true, trade = "Plumber", hours = "8")))
        reach("variationEditor.labour.trade").assertContentDescriptionContains("Change Plumber")
        reach("variationEditor.material.quantity").assertContentDescriptionContains("Quantity or length")
    }

    /** TalkBack says what stands in a box after what the box is for. */
    @Test fun aFieldIsSaidWithWhatStandsInIt() {
        show(empty.copy(materialComposer = MaterialComposer("Cable", "2", "m")))
        reach("variationEditor.material.name").assertContentDescriptionEquals("Material name, Cable")
        reach("variationEditor.material.quantity").assertContentDescriptionEquals("Quantity or length, 2")
    }

    /** The same for the numbers between − and +. */
    @Test fun aSteppedNumberIsSaidWithItsLabel() {
        show(empty.copy(labourComposer = LabourComposer(open = true, trade = "Plumber", operatives = "2", hours = "8")))
        reach("variationEditor.labour.operatives").assertContentDescriptionEquals("Number of operatives, 2")
        reach("variationEditor.labour.hours").assertContentDescriptionEquals("Hours per operative, 8")
    }

    /** iOS `focusedField`: the keyboard goes to the field the form names, once. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun theFormPutsTheCursorWhereTheIphoneDoes() {
        var ui by mutableStateOf(empty.copy(labourComposer = LabourComposer(open = true, trade = "Plumber", hours = "8")))
        val typing = object : VariationEditorActions by actions {
            override fun focused() { calls += "focused"; ui = ui.copy(focus = null) }
        }
        rule.setContent { InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) { VariationEditorContent(ui, typing) } }
        for ((field, tag) in listOf(
            VariationEditorField.HOURS to "variationEditor.labour.hours",
            VariationEditorField.MATERIAL_QUANTITY to "variationEditor.material.quantity",
            VariationEditorField.MATERIAL_NAME to "variationEditor.material.name",
        )) {
            reach(tag)
            rule.runOnIdle { ui = ui.copy(focus = field) }
            rule.onNodeWithTag(tag).assertIsFocused()
        }
        assertEquals(List(3) { "focused" }, calls)
    }

    /** "All trades" stands in for the form; coming back, "More detail" is still open. */
    @Test fun theFormIsAsItWasAfterAllTrades() {
        show(empty.copy(labourComposer = LabourComposer(open = true, trade = "Plumber", hours = "8")))
        reach("variationEditor.more").performClick()
        rule.onNodeWithText("Less").assertExists()
        reach("variationEditor.labour.trade").performClick()
        rule.onNodeWithTag("variationEditor.page").assertDoesNotExist()
        rule.onNodeWithTag("variationTrades.back").performClick()
        reach("variationEditor.more")
        rule.onNodeWithText("Less").assertExists()
    }

    @Test fun theOperativesBoxCanBeClearedAndTypedAgain() {
        var ui by mutableStateOf(empty.copy(labourComposer = LabourComposer(open = true, trade = "Plumber", hours = "8")))
        val typing = object : VariationEditorActions by actions {
            override fun setOperatives(text: String) { ui = ui.copy(labourComposer = ui.labourComposer.copy(operatives = text)) }
        }
        rule.setContentWithoutKeyboard { VariationEditorContent(ui, typing) }
        reach("variationEditor.labour.operatives").performTextReplacement("")
        assertEquals("", ui.labourComposer.operatives)
        reach("variationEditor.labour.commit").assertIsNotEnabled()
        reach("variationEditor.labour.operatives").performTextInput("4")
        assertEquals("4", ui.labourComposer.operatives)
        reach("variationEditor.labour.commit").assertIsEnabled()
    }

    private val sameTrade = full.copy(labourComposer = LabourComposer(open = true, trade = "Electrician", hours = "8", duplicateOf = "L1"),
        figures = full.figures.copy(twinWarning = VariationTwinWarning("Electrician is already on this variation", " at 4 hrs each. Merge them into one line, or add a second line if this was a separate visit.")))

    /** iOS's amber box and its two buttons, in place of Cancel and Add. */
    @Test fun aTradeAlreadyThereAsksToAddSeparateOrMerge() {
        show(sameTrade)
        reach("variationEditor.labour.sameTrade")
        rule.onNodeWithText("Electrician is already on this variation at 4 hrs each. Merge them into one line, or add a second line if this was a separate visit.", substring = true).assertExists()
        reach("variationEditor.labour.separate").performClick()
        reach("variationEditor.labour.merge").performClick()
        assertEquals(listOf("addSeparateLabour()", "mergeLabour()"), calls)
        rule.onNodeWithTag("variationEditor.labour.commit").assertDoesNotExist()
        rule.onNodeWithTag("variationEditor.labour.cancel").assertDoesNotExist()
    }

    /** The line it asked about was removed: Cancel and Add are back. */
    @Test fun withNothingToAskAboutTheButtonsAreCancelAndAdd() {
        show(sameTrade.copy(labour = full.labour.drop(1)))
        reach("variationEditor.labour.cancel").performClick()
        reach("variationEditor.labour.commit").performClick()
        assertEquals(listOf("cancelLabour()", "commitLabour()"), calls)
        rule.onNodeWithTag("variationEditor.labour.sameTrade").assertDoesNotExist()
    }

    @Test fun aMergeIsSaid() {
        rule.setContent { VariationEditorContent(full.copy(toast = VariationToast.Merged("Electrician", "16")), actions) }
        rule.onNodeWithText("Electrician merged — 16 hrs").assertIsDisplayed()
    }

    /** The form has closed on the saved variation: "Trade not added" and the iPhone's sentence, never a title about the variation. */
    @Test fun aTypedTradeThatWasNotAddedIsSaidOverThePage() {
        var closed = 0
        rule.setContent { VariationAlertDialog(VariationAlert(VariationAlert.About.TRADE, VariationEditorError.TradeNotAdded), onDismiss = { closed++ }) }
        rule.onNodeWithTag("variation.alert.title").assertTextEquals("Trade not added")
        rule.onNodeWithTag("variation.alert.message").assertTextEquals("Variation saved. The new trade was not added to the company list.")
        rule.onNodeWithTag("variation.alert.ok").performClick()
        assertEquals(1, closed)
    }

    @Test fun withoutTheTradesTheBoxSaysSoAndOffersTryAgain() {
        show(empty.copy(trades = emptyList(), tradesUnavailable = true, labourComposer = LabourComposer(open = true, hours = "8")))
        reach("variationEditor.trades.rulesUnavailable").assertIsDisplayed()
        reach("variationEditor.trades.retry").performClick()
        assertEquals(listOf("retry()"), calls)
    }

    @Test fun withoutANameSaveIsOffAndSaysWhy() {
        show(empty.copy(noName = true))
        rule.onNodeWithTag("variationEditor.noName").assertIsDisplayed()
        rule.onNodeWithText("Your profile has no name, and your name is saved with the variation. Add your name first, then try again.").assertIsDisplayed()
        rule.onNodeWithTag("variationEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("variationEditor.saveVariation").assertIsNotEnabled()
    }

    @Test fun aMaterialIsTypedOrPicked() {
        show(empty.copy(materialComposer = MaterialComposer("Cab", "", "no"), suggestions = listOf(VariationMaterialHit("Cable", "m"), VariationMaterialHit("Cabinet", "box"))))
        // Each with the unit it starts with.
        reach("variationEditor.material.suggestion.0").assertTextEquals("Cable", "m")
        reach("variationEditor.material.unit.no").assertIsSelected()
        reach("variationEditor.material.unit.m").performClick()
        reach("variationEditor.material.quantity").performTextInput("2")
        reach("variationEditor.material.suggestion.1").performClick()
        reach("variationEditor.material.commit").performClick()
        assertEquals(
            listOf("setMaterial(${MaterialComposer("Cab", "", "m")})", "setMaterial(${MaterialComposer("Cab", "2", "no")})", "pickMaterial(${VariationMaterialHit("Cabinet", "box")})", "commitMaterial()"),
            calls,
        )
    }

    /** Failed before: no answer looked like no suggestions. */
    @Test fun withoutTheRulesTheMaterialSaysSoAndOffersTryAgain() {
        show(empty.copy(materialComposer = MaterialComposer("Cab", "", "no"), suggestionsUnavailable = true))
        reach("variationEditor.material.suggestions.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        reach("variationEditor.material.suggestions.retry").performClick()
        assertEquals(listOf("retry()"), calls)
    }

    @Test fun aSubcontractorIsPickedFromTheOrganisationsList() {
        show(full)
        reach("variationEditor.subcontractor.pick").performClick()
        rule.onNodeWithTag("variationEditor.subcontractor.firm.1").performClick()
        reach("variationEditor.subcontractor.commit").performClick()
        assertEquals(listOf("setSubcontractor(${VariationCostInput(subcontractorId = "f2", name = "Bolt Ltd")})", "commitSubcontractor()"), calls)
    }

    @Test fun peopleWhoMayNotSeeCostsHaveNoCostCards() {
        show(full.copy(canSeeCosts = false))
        reach("variationEditor.evidence")
        rule.onNodeWithTag("variationEditor.custom").assertDoesNotExist()
        rule.onNodeWithTag("variationEditor.subcontractors").assertDoesNotExist()
    }

    @Test fun aRefusalAndAnUndoAreShown() {
        show(full.copy(error = VariationEditorError.Words("VO-002 is already used on this job. Pick another number."), toast = VariationToast.Removed("Cable")))
        rule.onNodeWithText("Cable removed").assertIsDisplayed()
        rule.onNodeWithTag("variationEditor.undo").performClick()
        rule.onNodeWithTag("variationEditor.error").assertIsDisplayed()
        assertEquals(listOf("undo()"), calls)
    }

    private val notAdded = "The labour line (Heating and ventilation engineer, 7.25 hrs) is not added yet. Add it or clear it first."

    /** Rulebook 1.201.0: Save stops for a line that is typed but not added, and Add takes the sentence away. */
    @Test fun aLineNotAddedIsNamedOnSaveUntilItIsAdded() {
        var ui by mutableStateOf(empty.copy(labourComposer = LabourComposer(open = true, trade = "Heating and ventilation engineer", hours = "7.25")))
        val form = object : VariationEditorActions by actions {
            override fun save() { calls += "save"; ui = ui.copy(error = VariationEditorError.OpenLine(notAdded)) }
            override fun commitLabour() { calls += "add"; ui = ui.copy(error = null, labourComposer = LabourComposer(open = true)) }
        }
        rule.setContent { VariationEditorContent(ui, form) }
        rule.onNodeWithTag("variationEditor.error").assertDoesNotExist()
        rule.onNodeWithTag("variationEditor.save").performClick()
        rule.onNodeWithTag("variationEditor.error").assertIsDisplayed().assertTextEquals(notAdded)
        reach("variationEditor.labour.commit").performClick()
        rule.onNodeWithTag("variationEditor.error").assertDoesNotExist()
        assertEquals(listOf("save", "add"), calls)
    }

    @Test fun aLineNotAddedIsSaidWholeUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationEditorContent(empty.copy(error = VariationEditorError.OpenLine(notAdded)), actions) }) {
            rule.onNodeWithTag("variationEditor.error").assertIsDisplayed().assertTextNotCut()
        }
    }

    @Test fun allTradesAreSearchedAndAnotherIsTyped() {
        val picked = mutableListOf<String>()
        rule.setContentWithoutKeyboard { VariationTradesContent(listOf("Electrician", "Plumber"), onChoose = { picked += it }, onAdd = { picked += "+$it" }, onClose = {}) }
        rule.onNodeWithTag("variationTrades.search").performTextInput("plu")
        rule.onNodeWithText("Electrician").assertDoesNotExist()
        rule.onNodeWithTag("variationTrades.row.0").performClick()
        rule.onNodeWithTag("variationTrades.custom").performClick()
        // iOS `focusedField = .customTrade` (VariationEditorSheet.swift:1490).
        rule.onNodeWithTag("variationTrades.name").assertIsFocused()
        rule.onNodeWithTag("variationTrades.add").assertIsNotEnabled()
        rule.onNodeWithTag("variationTrades.name").performTextInput("Roofer")
        rule.onNodeWithTag("variationTrades.add").performClick()
        assertEquals(listOf("Plumber", "+Roofer"), picked)
        rule.onNodeWithTag("variationTrades.note").assertTextEquals("Saved to your organisation’s trade list for next time.")
    }

    @Test fun withoutTheRulesAllTradesSaysSo() {
        var retried = 0
        rule.setContent { VariationTradesContent(emptyList(), onChoose = {}, onAdd = {}, onClose = {}, rulesUnavailable = true, onRetry = { retried++ }) }
        rule.onNodeWithTag("variationTrades.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("variationTrades.retry").performClick()
        assertEquals(1, retried)
        rule.onNodeWithTag("variationTrades.custom").assertIsEnabled()
    }

    // MARK: - The list's Add and the detail page's Edit and status

    private fun variation(status: String) = VariationView(
        id = "v1", voNumber = "VO-001", fromTracker = false, status = status, heading = "Extra socket", description = "", previousNumbers = emptyList(),
        hours = "8", materialsCount = 0, evidenceCount = 0, cost = null, raisedBy = "Bo Boss", raisedOn = "1 Dec 2026", createdAtMs = 1796115600000,
        labour = emptyList(), materials = emptyList(), costLines = emptyList(), evidence = emptyList(), removedHeading = null, removed = emptyList(),
        statusHistory = emptyList(), numberHistory = emptyList(),
    )

    private fun page(status: String = "open", jobStoredName: String? = "J-1 · Station Road") = VariationsPage(
        job = SiteJob("j1", "projects", "J-1", "Station Road"), allowed = true, trackerEnabled = false, variations = listOf(variation(status)),
        openCount = 1, hours = "8", cost = null, jobStoredName = jobStoredName,
    )

    @Test fun theListStillOpensAVariationWithAddUnderIt() {
        val opened = mutableListOf<String>()
        rule.setContent { VariationsListContent(PageState.Ready(page()), "all", onFilter = {}, onBack = {}, onOpen = { opened += it }) }
        rule.onNodeWithTag("variations.add.off").assertDoesNotExist()
        rule.onNodeWithTag("variations.row.v1").performClick()
        assertEquals(listOf("v1"), opened)
    }

    @Test fun addVariationOpensTheForm() {
        var opened = 0
        rule.setContent { VariationsListContent(PageState.Ready(page()), "all", onFilter = {}, onBack = {}, onOpen = {}, onAdd = { opened++ }) }
        rule.onNodeWithText("Add variation").assertIsDisplayed()
        rule.onNodeWithTag("variations.add").assertIsEnabled().performClick()
        assertEquals(1, opened)
    }

    @Test fun addSaysWhyItIsOffUntilTheJobIsLoaded() {
        rule.setContent { VariationsListContent(PageState.Ready(page(jobStoredName = null)), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.add").assertIsNotEnabled()
        rule.onNodeWithTag("variations.add.off").assertIsDisplayed()
    }

    private val numberingWords = "Variation numbering settings did not load. Check the connection and reload before adding variations."

    /** Row 1783: the tracker's settings could not be read, so the next number is not known. Not here yet, the form opens and waits. */
    @Test fun addIsOffWhenTheTrackersSettingsCouldNotBeRead() {
        var why by mutableStateOf<NotRead?>(NotRead.FAILED)
        var online by mutableStateOf(true)
        rule.setContent { WithSignal(online) { VariationsListContent(PageState.Ready(page().copy(trackerUnread = why)), "all", onFilter = {}, onBack = {}, onOpen = {}) } }
        rule.onNodeWithTag("variations.add").assertIsNotEnabled()
        rule.onNodeWithTag("variations.add.off").assertTextEquals(numberingWords)
        for ((unread, signal) in listOf(NotRead.WAITING to true, NotRead.WAITING to false, null to false)) {
            why = unread
            online = signal
            rule.waitForIdle()
            rule.onNodeWithTag("variations.add").assertIsEnabled()
            rule.onNodeWithTag("variations.add.off").assertDoesNotExist()
        }
    }

    @Test fun whoeverMayNotSeeVariationsHasNoAdd() {
        rule.setContent { VariationsListContent(PageState.Ready(page().copy(allowed = false)), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.add").assertDoesNotExist()
    }

    @Test fun submittedAsksFirstAndTheOthersDoNot() {
        val sent = mutableListOf<String>()
        var edits = 0
        rule.setContent { VariationDetailContent(PageState.Ready(page()), "v1", "Europe/London", onBack = {}, onOpenFile = {}, onEdit = { edits++ }, onStatus = { sent += it }) }
        rule.onNodeWithTag("variation.edit").performClick()
        rule.onNodeWithTag("variation.status.open").assertIsSelected().performClick()
        rule.onNodeWithTag("variation.status.submitted").performClick()
        rule.onNodeWithText("Submit to client?").assertIsDisplayed()
        rule.onNodeWithTag("variation.submit.cancel").performClick()
        assertTrue("the current status and a cancel send nothing", sent.isEmpty())
        rule.onNodeWithTag("variation.status.submitted").performClick()
        rule.onNodeWithTag("variation.submit.confirm").performClick()
        rule.onNodeWithTag("variation.status.closed").performClick()
        assertEquals(listOf("submitted", "closed"), sent)
        assertEquals(1, edits)
    }

    @Test fun whileAStatusIsOnItsWayTheControlWaits() {
        rule.setContent { VariationDetailContent(PageState.Ready(page("submitted")), "v1", "Europe/London", onBack = {}, onOpenFile = {}, statusBusy = true) }
        rule.onNodeWithTag("variation.status.open").assertIsNotEnabled()
    }

    @Test fun whatWentWrongIsSaidUnderWhatWasTried() {
        var alert by mutableStateOf(VariationAlert(VariationAlert.About.STATUS, VariationEditorError.Words("Missing or insufficient permissions.")))
        rule.setContent { VariationAlertDialog(alert, onDismiss = {}) }
        rule.onNodeWithText("Could not update status").assertIsDisplayed()
        rule.onNodeWithText("Missing or insufficient permissions.").assertIsDisplayed()
        alert = VariationAlert(VariationAlert.About.EDIT, VariationEditorError.Rules)
        rule.onNodeWithText("Edit variation").assertIsDisplayed()
        alert = VariationAlert(VariationAlert.About.SAVE, VariationEditorError.Words("Missing or insufficient permissions."))
        rule.onNodeWithText("Save variation").assertIsDisplayed()
        // Photos that failed once the form had closed: which variation, on which job; the same words over the app.
        alert = VariationAlert(VariationAlert.About.SAVE, VariationEditorError.SavedWithoutFiles(2, null), VariationNamed("VO-003", "J-1 · Station Road"))
        val words = "VO-003 on J-1 · Station Road: The variation was saved. 2 files did not upload."
        rule.onNodeWithTag("variation.alert.message").assertTextEquals(words)
        assertEquals(words, rule.activity.resources.variationAlertText(alert))
    }

    @Test fun whileAVariationIsReadForEditItsButtonShowsIt() {
        rule.mainClock.autoAdvance = false
        rule.setContent { VariationDetailContent(PageState.Ready(page()), "v1", "Europe/London", onBack = {}, onOpenFile = {}, opening = true) }
        rule.onNodeWithTag("variation.edit").assertIsNotEnabled()
        rule.onNodeWithTag("variation.edit.busy", useUnmergedTree = true).assertExists()
        // The form is about to come over the page: its question would be there again once the form closes.
        rule.onNodeWithTag("variation.status.submitted").assertIsNotEnabled()
    }

    // MARK: - Every phone

    @Test fun theFormFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationEditorContent(full.copy(labourComposer = LabourComposer(open = true, trade = "Plumber", hours = "8"), toast = VariationToast.Removed("Cable")), actions) }) {
            rule.onNodeWithTag("variationEditor.cancel").assertUsable()
            rule.onNodeWithTag("variationEditor.save").assertUsable()
            for (tag in listOf(
                "variationEditor.number", "variationEditor.heading", "variationEditor.labour.0.edit", "variationEditor.labour.0.remove", "variationEditor.labour.trade",
                "variationEditor.labour.operatives", "variationEditor.labour.hours.more", "variationEditor.labour.commit", "variationEditor.material.name", "variationEditor.material.quantity",
                "variationEditor.material.unit.box", "variationEditor.custom.cost", "variationEditor.custom.commit", "variationEditor.subcontractor.pick", "variationEditor.subcontractor.commit",
                "variationEditor.evidence.0.remove", "variationEditor.evidence.1.remove", "variationEditor.addMoreEvidence", "variationEditor.evidence.note",
            )) reach(tag).assertUsable()
            // In a row that scrolls sideways, as the trades above it: the page first, by the button under it.
            reach("variationEditor.labour.commit")
            for (index in 0..2) rule.onNodeWithTag("variationEditor.labour.hours.$index").performScrollTo().assertUsable()
        }
    }

    @Test fun theSameTradeBoxFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationEditorContent(sameTrade, actions) }) {
            reach("variationEditor.labour.sameTrade")
            rule.assertTextsNotCut("variationEditor.labour.sameTrade")
            for (tag in listOf("variationEditor.labour.separate", "variationEditor.labour.merge")) {
                reach(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun suggestionsWithTheirUnitsFitUnderEachCondition() {
        val hits = listOf(VariationMaterialHit("Galvanised steel cable tray, heavy duty, 300 mm wide", "box"))
        rule.showUnderEachCondition(content = { VariationEditorContent(empty.copy(materialComposer = MaterialComposer("Ga", "", "no"), suggestions = hits), actions) }) {
            reach("variationEditor.material.suggestion.0").assertUsable()
            rule.assertTextsNotCut("variationEditor.material.suggestion.0")
        }
    }

    @Test fun allTradesFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationTradesContent(listOf("Electrician", "Heating and ventilation engineer"), onChoose = {}, onAdd = {}, onClose = {}) }) {
            for (tag in listOf("variationTrades.search", "variationTrades.custom", "variationTrades.row.0", "variationTrades.row.1")) {
                rule.onNodeWithTag("variationTrades.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
            }
            rule.onNodeWithTag("variationTrades.row.1").assertTextNotCut()
        }
    }

    /** iOS's dashed box for evidence before there is any. */
    @Test fun noEvidenceFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationEditorContent(empty, actions, picker) }) {
            reach("variationEditor.takePhotosOrChooseFiles").assertUsable()
            rule.assertTextsNotCut("variationEditor.takePhotosOrChooseFiles")
            reach("variationEditor.evidence.note").assertTextNotCut()
        }
    }

    @Test fun theFootFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationEditorContent(full, actions) }) { condition ->
            if (condition.fontScale > 1.3f) reach("variationEditor.saveVariation")
            rule.onNodeWithTag("variationEditor.saveVariation").assertUsable()
            if (condition.fontScale > 1.3f) reach("variationEditor.savesAs")
            rule.onNodeWithTag("variationEditor.savesAs").assertUsable().assertTextNotCut()
        }
    }

    @Test fun theListAndTheStatusFitUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationDetailContent(PageState.Ready(page()), "v1", "Europe/London", onBack = {}, onOpenFile = {}) }) {
            rule.onNodeWithTag("variation.edit").assertUsable()
            for (tag in listOf("variation.status.open", "variation.status.submitted", "variation.status.closed", "variation.status.who")) {
                rule.onNodeWithTag("variation.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
            }
        }
    }

    @Test fun addVariationFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationsListContent(PageState.Ready(page(jobStoredName = null)), "all", onFilter = {}, onBack = {}, onOpen = {}) }) {
            rule.onNodeWithTag("variations.add").assertIsDisplayed()
            rule.onNodeWithText("Add variation", useUnmergedTree = true).assertTextNotCut()
            rule.onNodeWithTag("variations.add.off").assertUsable().assertTextNotCut()
        }
    }

    @Test fun whyAddWaitsForTheTrackerFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationsListContent(PageState.Ready(page().copy(trackerUnread = NotRead.FAILED)), "all", onFilter = {}, onBack = {}, onOpen = {}) }) {
            rule.onNodeWithTag("variations.add.off").assertUsable().assertTextNotCut()
        }
    }
}
