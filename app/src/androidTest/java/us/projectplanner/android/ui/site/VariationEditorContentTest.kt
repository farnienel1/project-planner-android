package us.projectplanner.android.ui.site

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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VariationView
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.rulebook.VariationCostInput
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition

/** Add variation, Edit and the status control (parity A52; iOS `VariationEditorSheet`, `VariationDetailView.statusControl`). */
@RunWith(AndroidJUnit4::class)
class VariationEditorContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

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
        fullDayHours = 8.0, canSeeCosts = true, currencySymbol = "£",
        figures = VariationFigures(labourHours = 0.0, customTotal = "£0.00", subcontractorTotal = "£0.00", customComposerTotal = "£0.00", subcontractorComposerTotal = "£0.00"),
    )

    private val full = empty.copy(
        labour = listOf(json("""{"id":"L1","trade":"Electrician","operatives":2,"hoursEach":4,"hours":8}"""), json("""{"id":"L2","trade":"Plasterer","hours":3}""")),
        materials = listOf(json("""{"id":"M1","name":"Cable","quantity":"2.5m","quantityValue":2.5,"unit":"m"}""")),
        customLines = listOf(json("""{"id":"C1","name":"Skip","description":"Eight yard","quantity":2,"cost":150}""")),
        subcontractorLines = listOf(json("""{"id":"S1","subcontractorId":"f1","name":"Acme","quoteNumber":"Q-9","quantity":1,"cost":99.5}""")),
        evidence = listOf("photo.jpg"),
        firms = listOf("f1" to "Acme", "f2" to "Bolt Ltd"),
        figures = VariationFigures(
            labourHours = 11.0, crewTexts = mapOf("L1" to "2 × 4h = 8h"), customTotal = "£300.00", subcontractorTotal = "£99.50",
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
        rule.setContent { VariationEditorContent(ui, actions) }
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
        ui = empty.copy(labourComposer = LabourComposer(open = true, trade = "Plumber", operatives = "2", hours = "4"), figures = empty.figures.copy(composerHours = 8.0))
        reach("variationEditor.labour.operatives.more").performClick()
        reach("variationEditor.labour.hours.less").performClick()
        reach("variationEditor.labour.fullDay").performClick()
        rule.onNodeWithText("Add · 8 hrs").assertExists()
        reach("variationEditor.labour.commit").performClick()
        assertEquals(listOf("openLabour()", "chooseTrade(Plumber)", "bumpOperatives(1)", "bumpHours(-0.5)", "setHours(8)", "commitLabour()"), calls)
    }

    @Test fun theOperativesBoxCanBeClearedAndTypedAgain() {
        var ui by mutableStateOf(empty.copy(labourComposer = LabourComposer(open = true, trade = "Plumber", hours = "8")))
        val typing = object : VariationEditorActions by actions {
            override fun setOperatives(text: String) { ui = ui.copy(labourComposer = ui.labourComposer.copy(operatives = text)) }
        }
        rule.setContent { VariationEditorContent(ui, typing) }
        reach("variationEditor.labour.operatives").performTextReplacement("")
        assertEquals("", ui.labourComposer.operatives)
        reach("variationEditor.labour.commit").assertIsNotEnabled()
        reach("variationEditor.labour.operatives").performTextInput("4")
        assertEquals("4", ui.labourComposer.operatives)
        reach("variationEditor.labour.commit").assertIsEnabled()
    }

    @Test fun aTradeAlreadyThereIsAddedLikeAnyOther() {
        show(full.copy(labourComposer = LabourComposer(open = true, trade = "Electrician", hours = "8")))
        reach("variationEditor.labour.cancel").performClick()
        reach("variationEditor.labour.commit").performClick()
        assertEquals(listOf("cancelLabour()", "commitLabour()"), calls)
    }

    @Test fun withoutANameSaveIsOffAndSaysWhy() {
        show(empty.copy(noName = true))
        rule.onNodeWithTag("variationEditor.noName").assertIsDisplayed()
        rule.onNodeWithText("Your profile has no name, and your name is saved with the variation. Add your name first, then try again.").assertIsDisplayed()
        rule.onNodeWithTag("variationEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("variationEditor.saveVariation").assertIsNotEnabled()
    }

    @Test fun aMaterialIsTypedOrPicked() {
        show(empty.copy(materialComposer = MaterialComposer("Cab", "", "no"), suggestions = listOf("Cable", "Cabinet")))
        reach("variationEditor.material.unit.no").assertIsSelected()
        reach("variationEditor.material.unit.m").performClick()
        reach("variationEditor.material.quantity").performTextInput("2")
        reach("variationEditor.material.suggestion.1").performClick()
        reach("variationEditor.material.commit").performClick()
        assertEquals(
            listOf("setMaterial(${MaterialComposer("Cab", "", "m")})", "setMaterial(${MaterialComposer("Cab", "2", "no")})", "pickMaterial(Cabinet)", "commitMaterial()"),
            calls,
        )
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
        reach("variationEditor.error").assertIsDisplayed()
        assertEquals(listOf("undo()"), calls)
    }

    @Test fun allTradesAreSearchedAndAnotherIsTyped() {
        val picked = mutableListOf<String>()
        rule.setContent { VariationTradesContent(listOf("Electrician", "Plumber"), onChoose = { picked += it }, onAdd = { picked += "+$it" }, onClose = {}) }
        rule.onNodeWithTag("variationTrades.search").performTextInput("plu")
        rule.onNodeWithText("Electrician").assertDoesNotExist()
        rule.onNodeWithTag("variationTrades.row.0").performClick()
        rule.onNodeWithTag("variationTrades.custom").performClick()
        rule.onNodeWithTag("variationTrades.add").assertIsNotEnabled()
        rule.onNodeWithTag("variationTrades.name").performTextInput("Roofer")
        rule.onNodeWithTag("variationTrades.add").performClick()
        assertEquals(listOf("Plumber", "+Roofer"), picked)
    }

    // MARK: - The list's Add and the detail page's Edit and status

    private fun variation(status: String) = VariationView(
        id = "v1", voNumber = "VO-001", fromTracker = false, status = status, heading = "Extra socket", description = "", previousNumbers = emptyList(),
        hours = 8.0, materialsCount = 0, evidenceCount = 0, cost = null, raisedBy = "Bo Boss", raisedOn = "1 Dec 2026", createdAtMs = 1796115600000,
        labour = emptyList(), materials = emptyList(), costLines = emptyList(), evidence = emptyList(), removedHeading = null, removed = emptyList(),
        statusHistory = emptyList(), numberHistory = emptyList(),
    )

    private fun page(status: String = "open", jobStoredName: String? = "J-1 · Station Road") = VariationsPage(
        job = SiteJob("j1", "projects", "J-1", "Station Road"), allowed = true, trackerEnabled = false, variations = listOf(variation(status)),
        openCount = 1, hours = 8.0, cost = null, jobStoredName = jobStoredName,
    )

    /** Until the rulebook has the job's name for a new variation (P596): no button, and nothing said about one. */
    @Test fun addVariationIsNotOnTheList() {
        val opened = mutableListOf<String>()
        rule.setContent { VariationsListContent(PageState.Ready(page()), "all", onFilter = {}, onBack = {}, onOpen = { opened += it }) }
        rule.onNodeWithTag("variations.add").assertDoesNotExist()
        rule.onNodeWithTag("variations.add.off").assertDoesNotExist()
        rule.onNodeWithText("Add variation").assertDoesNotExist()
        rule.onNodeWithTag("variations.row.v1").performClick()
        assertEquals("the list still opens a variation", listOf("v1"), opened)
    }

    @Test fun addVariationOpensTheForm() {
        var opened = 0
        rule.setContent { VariationsListContent(PageState.Ready(page()), "all", onFilter = {}, onBack = {}, onOpen = {}, onAdd = { opened++ }, offerAdd = true) }
        rule.onNodeWithText("Add variation").assertIsDisplayed()
        rule.onNodeWithTag("variations.add").assertIsEnabled().performClick()
        assertEquals(1, opened)
    }

    @Test fun aJobWithNoNumberAndNoNameSaysWhyAddIsOff() {
        rule.setContent { VariationsListContent(PageState.Ready(page(jobStoredName = "")), "all", onFilter = {}, onBack = {}, onOpen = {}, offerAdd = true) }
        rule.onNodeWithTag("variations.add").assertIsNotEnabled()
        rule.onNodeWithTag("variations.add.off").assertIsDisplayed()
    }

    @Test fun whoeverMayNotSeeVariationsHasNoAdd() {
        rule.setContent { VariationsListContent(PageState.Ready(page().copy(allowed = false)), "all", onFilter = {}, onBack = {}, onOpen = {}, offerAdd = true) }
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
    }

    @Test fun whileAVariationIsReadForEditItsButtonShowsIt() {
        rule.mainClock.autoAdvance = false
        rule.setContent { VariationDetailContent(PageState.Ready(page()), "v1", "Europe/London", onBack = {}, onOpenFile = {}, opening = true) }
        rule.onNodeWithTag("variation.edit").assertIsNotEnabled()
        rule.onNodeWithTag("variation.edit.busy", useUnmergedTree = true).assertExists()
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
                "variationEditor.evidence.note",
            )) reach(tag).assertUsable()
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
        rule.showUnderEachCondition(content = { VariationsListContent(PageState.Ready(page(jobStoredName = "")), "all", onFilter = {}, onBack = {}, onOpen = {}, offerAdd = true) }) {
            rule.onNodeWithTag("variations.add").assertIsDisplayed()
            rule.onNodeWithText("Add variation", useUnmergedTree = true).assertTextNotCut()
            rule.onNodeWithTag("variations.add.off").assertUsable().assertTextNotCut()
        }
    }
}
