package us.projectplanner.android.ui.subcontractors

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorFirmEditing
import us.projectplanner.android.data.SubcontractorFirmInput
import us.projectplanner.android.data.SubcontractorFirmSave
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SubcontractorContactForm
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.people.TradeInventory
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import org.junit.Assert.assertNotEquals
import us.projectplanner.android.ui.keepKeyboardDown
import org.junit.Before

/** The sub contractor list's search, trades and "+", a firm's Edit, Add and rows, and the two sheets (parity A46). Words as iOS `SubcontractorsView`. */
@RunWith(AndroidJUnit4::class)
class SubcontractorFirmEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject
    private val bolt = FirmUi("f1", "Bolt Ltd", "Electrical", null, "1 High Street", listOf(FirmPersonUi("c1", "Al Ash", "Fixer", null)))
    private val acme = FirmUi("f2", "Acme Ltd", "Roofing", null, null, emptyList())
    private val input = SubcontractorFirmInput(
        "Bolt Ltd", "Electrical", "", "1 High Street", listOf(obj("""{"id":"c1","name":"Al Ash","position":"Supervisor","tradeType":"Fixer"}""")),
    )
    private val editor = FirmEditorUi(opened = obj("""{"id":"f1"}"""), input = input, trades = listOf("Electrical", "Roofing"), ready = true)
    private val operative = OperativeEditorUi(
        firm = obj("""{"id":"f1"}"""), firmName = "Bolt Ltd", editing = false, form = SubcontractorContactForm("n1", "", "", "", "", "Installer", ""),
        positions = listOf("Supervisor", "Installer"), trades = listOf("Electrical"),
    )

    /** "sup" typed in the operative's trade. */
    private val typedTrade = operative.copy(form = operative.form.copy(tradeType = "sup"))

    @Test fun theListSearchesPicksATradeAndAdds() {
        val typed = mutableListOf<String>()
        val trades = mutableListOf<String?>()
        var adds = 0
        var ui by mutableStateOf(SubcontractorsUi(listOf(acme, bolt), canManage = true, trades = listOf("Electrical", "Roofing"), allTrades = "All"))
        rule.setContentWithoutKeyboard {
            SubcontractorsContent(PageState.Ready(ui), {}, {}, onSearch = { typed += it }, onTrade = { trades += it }, onAdd = { adds++ })
        }
        rule.onNodeWithTag("subcontractors.trade.All").assertIsSelected()
        rule.onNodeWithTag("subcontractors.trade.Roofing").performClick()
        rule.onNodeWithTag("subcontractors.search").performTextInput("bolt")
        rule.onNodeWithTag("subcontractors.add").performClick()
        assertEquals(listOf<String?>("Roofing"), trades)
        assertEquals(listOf("bolt"), typed)
        assertEquals(1, adds)
        ui = ui.copy(shown = listOf(acme), trade = "Roofing")
        rule.onNodeWithTag("subcontractors.trade.Roofing").assertIsSelected()
        rule.onNodeWithTag("subcontractors.row.f1").assertDoesNotExist()
        rule.onNodeWithTag("subcontractors.row.f2").assertExists()
        // A trade without a firm is not an empty list (known issue #1678): only without any firm does it say to add the first one.
        ui = ui.copy(shown = emptyList())
        rule.onNodeWithText("No sub contractors match your search.").assertExists()
        rule.onNodeWithTag("subcontractors.empty").assertDoesNotExist()
        ui = ui.copy(firms = emptyList())
        rule.onNodeWithText("Add your first sub contractor to start booking them to projects and small works.").assertExists()
    }

    /** A signal, and a rulebook that says nothing: how the sheet fills is `SubcontractorFirmEditorControllerTest`'s. */
    private object Silent : RulebookEngine {
        override val state = MutableStateFlow<EngineState>(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("no stand-in for $function")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private object NoSaves : SubcontractorFirmEditing {
        override val connection = MutableStateFlow(true)
        override suspend fun blocked(): SubcontractorFirmSave? = null
        override suspend fun firmReady(input: SubcontractorFirmInput): Boolean? = true
        override suspend fun contactReady(form: SubcontractorContactForm): Boolean? = true
        override fun newContactId() = "new"
        override suspend fun contactsWith(contacts: List<JsonObject>, form: SubcontractorContactForm): List<JsonObject>? = null
        override suspend fun save(session: Session, opened: JsonObject?, input: SubcontractorFirmInput): SubcontractorFirmSave = SubcontractorFirmSave.RulesUnavailable
        override suspend fun companyTrades(session: Session): List<String>? = null
    }

    /** iOS presents New sub contractor over the list, which stays where it was scrolled to. */
    @Test fun theListComesBackWhereItWasAfterASheet() {
        val session = Session("u1", null, "org1", "Test Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val editors = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val editor = SubcontractorFirmEditorController(Silent, NoSaves, editors, session)
        val ui = PageState.Ready(SubcontractorsUi(List(40) { FirmUi("n$it", "Firm $it", "Electrical", null, null, emptyList()) }, canManage = true))
        rule.setContent { underFirmEditor(editor) { SubcontractorsContent(ui, {}, {}) } }
        rule.onNodeWithTag("subcontractors.page").performScrollToNode(hasTestTag("subcontractors.row.n30"))
        rule.runOnIdle { editor.openNew() }
        rule.onNodeWithTag("subcontractors.page").assertDoesNotExist()
        rule.onNodeWithTag("firmEditor.cancel").performClick()
        rule.onNodeWithTag("subcontractors.row.n30").assertIsDisplayed()
        editors.cancel()
    }

    /** iOS `subcontractorCard` (SubcontractorsView.swift:233, :266, :271): one line each, ending in "…", never cut through a letter. */
    @Test fun longNamesOnAFirmsCardEndInDots() {
        val firm = "Featherstonehaugh and Daughters Mechanical and Electrical Contractors Ltd"
        val person = "Alexandra Bartholomew-Featherstonehaugh of the Northern Region"
        val email = "maximilian.featherstonehaugh@mechanical-and-electrical-contractors.co.uk"
        val long = FirmUi("f9", firm, "Electrical", null, null, listOf(FirmPersonUi("c1", person, "Fixer", null), FirmPersonUi("c2", "Al Ash", "Fixer", email)))
        rule.setContent {
            OnPhone(1f, dark = false, size = SmallPhoneSize) {
                SubcontractorsContent(PageState.Ready(SubcontractorsUi(listOf(long), canManage = true)), {}, {})
            }
        }
        rule.onNodeWithTag("subcontractors.page").performScrollToNode(hasTestTag("subcontractors.row.f9"))
        listOf(firm, person, email).forEach { words ->
            rule.onNodeWithText(words, useUnmergedTree = true).assertTextMatchesIosLimit(lines = 1, ellipsis = true)
        }
    }

    /** A very long contact's name leaves half of its line to the email; a short one leaves an ordinary email whole. */
    @Test fun aContactsLongNameDoesNotPushTheirEmailOut() {
        val person = "Alexandra Bartholomew-Featherstonehaugh of the Northern Region"
        val firm = FirmUi("f9", "Bolt Ltd", "Electrical", null, null, listOf(FirmPersonUi("c1", person, "Fixer", "alex@bolt.co.uk"), FirmPersonUi("c2", "Al Ash", "Fixer", "al.ash@bolt.co.uk")))
        rule.setContent {
            OnPhone(1f, dark = false, size = SmallPhoneSize) {
                SubcontractorsContent(PageState.Ready(SubcontractorsUi(listOf(firm), canManage = true)), {}, {})
            }
        }
        rule.onNodeWithTag("subcontractors.page").performScrollToNode(hasTestTag("subcontractors.row.f9"))
        fun text(words: String) = rule.onNodeWithText(words, useUnmergedTree = true)
        text(person).assertTextMatchesIosLimit(lines = 1, ellipsis = true)
        val email = text("alex@bolt.co.uk").assertIsDisplayed().getUnclippedBoundsInRoot()
        val name = text(person).getUnclippedBoundsInRoot()
        assertTrue("the email has about half the line: $email beside $name", email.right - email.left >= (name.right - name.left) * 0.75f)
        text("al.ash@bolt.co.uk").assertTextNotCut()
    }

    /** Known issue #963 (1), iOS `contactRow(family:)`: Website and Address have a tile colour each. */
    @Test fun aFirmsWebsiteAndAddressHaveTheirOwnColours() {
        rule.setContent { FirmContent(PageState.Ready(bolt), {}, onEdit = null, onAddOperative = null, onOperative = null) }
        val (website, address) = listOf("firm.website", "firm.address").map { tag ->
            rule.onNodeWithTag("firm.page").performScrollToNode(hasTestTag(tag))
            val image = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
            // Inside the tile, beside its symbol.
            image[with(rule.density) { 18.dp.roundToPx() }, image.height / 2]
        }
        assertNotEquals(website, address)
    }

    /** The firm's trade and "12 Operatives": the count goes under the trade where "Operatives" would be split. */
    @Test fun aFirmsCountOfOperativesIsWholeUnderEachCondition() {
        val firm = FirmUi("f9", "Bolt Ltd", "Mechanical and Electrical", null, null, List(12) { FirmPersonUi("c$it", "Al Ash", "Fixer", null) })
        rule.showUnderEachCondition(content = {
            SubcontractorsContent(PageState.Ready(SubcontractorsUi(listOf(firm), canManage = true)), {}, {})
        }) { _ ->
            rule.onNodeWithTag("subcontractors.page").performScrollToNode(hasTestTag("subcontractors.row.f9"))
            rule.onNodeWithTag("subcontractors.row.f9.count", useUnmergedTree = true).assertUsable().assertTextEquals("12 Operatives").assertTextNotCut()
        }
    }

    @Test fun aFirmOpensItsSheetsOnlyForWhoMayChangeIt() {
        val did = mutableListOf<String>()
        var may by mutableStateOf(true)
        rule.setContent {
            FirmContent(
                PageState.Ready(bolt), {}, onEdit = { did += "edit"; Unit }.takeIf { may }, onAddOperative = { did += "add"; Unit }.takeIf { may },
                onOperative = { id: String -> did += id; Unit }.takeIf { may },
            )
        }
        rule.onNodeWithTag("firm.edit").performClick()
        rule.onNodeWithTag("firm.addOperative").performClick()
        rule.onNodeWithTag("firm.person.c1").performClick()
        assertEquals(listOf("edit", "add", "c1"), did)
        may = false
        rule.onNodeWithTag("firm.edit").assertDoesNotExist()
        rule.onNodeWithTag("firm.addOperative").assertDoesNotExist()
    }

    @Test fun theFirmSheet() {
        val changes = mutableListOf<SubcontractorFirmInput>()
        val removed = mutableListOf<String>()
        var saves = 0
        var ui by mutableStateOf(editor)
        var save by mutableStateOf(FirmSaveState())
        rule.setContent { FirmEditorContent(ui, save, {}, { saves++ }, { changes += it }, {}, { removed += it }, {}) }
        rule.onNodeWithText("Edit sub contractor").assertExists()
        // Known issue #682 (2), iOS `tradeSuggestions`: nothing until something is typed, then only what holds it.
        ui = editor.copy(input = input.copy(trade = ""))
        rule.onNodeWithTag("firmEditor.trade.suggestions").assertDoesNotExist()
        ui = editor.copy(input = input.copy(trade = "roof"))
        rule.onNodeWithTag("firmEditor.trade.suggestion.Electrical").assertDoesNotExist()
        rule.onNodeWithTag("firmEditor.trade.suggestion.Roofer").assertExists()
        rule.onNodeWithTag("firmEditor.trade.suggestion.Roofing").performScrollTo().performClick()
        assertEquals("Roofing", changes.single().trade)
        rule.onNodeWithTag("firmEditor.page").performScrollToNode(hasTestTag("firmEditor.person.c1.remove"))
        rule.onNodeWithTag("firmEditor.person.c1.remove").performClick()
        assertEquals(listOf("c1"), removed)
        rule.onNodeWithTag("firmEditor.save").assertIsEnabled().performClick()
        assertEquals(1, saves)
        ui = editor.copy(opened = null, ready = false)
        rule.onNodeWithText("New sub contractor").assertExists()
        rule.onNodeWithTag("firmEditor.save").assertIsNotEnabled()
        ui = editor
        save = FirmSaveState(blocked = "Connect to the internet to change this")
        rule.onNodeWithTag("firmEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("firmEditor.page").performScrollToNode(hasTestTag("firmEditor.offline"))
        rule.onNodeWithTag("firmEditor.offline").assertTextEquals("Connect to the internet to change this")
    }

    /** Known issue #682 (2): the company's trades kept on this phone are suggested in its own sheets and in no other company's. */
    @Test fun aCompanysTradesAreSuggestedInThatCompanyOnly() {
        TradeInventory.remember(rule.activity, "org1", listOf("Thatching", "roofer"))
        var ui by mutableStateOf(editor.copy(input = input.copy(trade = "that"), company = "org1"))
        rule.setContent { FirmEditorContent(ui, FirmSaveState(), {}, {}, {}, {}, {}, {}) }
        rule.onNodeWithTag("firmEditor.trade.suggestion.Thatching").assertExists()
        ui = ui.copy(company = "org2")
        rule.onNodeWithTag("firmEditor.trade.suggestions").assertDoesNotExist()
        // One that comes while the sheet is open is there from the next letter on.
        rule.runOnIdle { TradeInventory.remember(rule.activity, "org2", listOf("Thatch cutter")) }
        ui = ui.copy(input = input.copy(trade = "thatc"))
        rule.onNodeWithTag("firmEditor.trade.suggestion.Thatch cutter").assertExists()
        rule.onNodeWithTag("firmEditor.trade.suggestion.Thatching").assertDoesNotExist()
        assertEquals("in the app's list already", setOf("Thatching"), TradeInventory.typedBefore(rule.activity, "org1"))
        // What Save keeps goes to the company of the sheet.
        ui = ui.copy(input = input.copy(trade = "Cobbling"))
        rule.onNodeWithTag("firmEditor.save").performClick()
        assertEquals(setOf("Thatching"), TradeInventory.typedBefore(rule.activity, "org1"))
        assertEquals(setOf("Thatch cutter", "Cobbling"), TradeInventory.typedBefore(rule.activity, "org2"))
    }

    @After fun noTradesKept() {
        rule.activity.getSharedPreferences("trade_type_inventory", Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** The iPhone's bar stays on both sheets: at the end of the form Save is still there. */
    @Test fun saveStaysInSightDownBothSheets() {
        val saved = mutableListOf<String>()
        var firmSheet by mutableStateOf(true)
        rule.setContent {
            Box(Modifier.height(300.dp)) {
                if (firmSheet) FirmEditorContent(editor, FirmSaveState(), {}, { saved += "firm" }, {}, {}, {}, {})
                else OperativeEditorContent(typedTrade.copy(ready = true), FirmSaveState(), {}, { saved += "operative" }, {}, {}, {})
            }
        }
        rule.onNodeWithTag("firmEditor.page").performScrollToNode(hasTestTag("firmEditor.addOperative"))
        rule.onNodeWithTag("firmEditor.addOperative").assertIsDisplayed()
        rule.onNodeWithTag("firmEditor.cancel").assertIsDisplayed()
        rule.onNodeWithTag("firmEditor.save").assertIsDisplayed().performClick()
        firmSheet = false
        rule.waitForIdle()
        rule.onNodeWithTag("operativeEditor.page").performScrollToNode(hasTestTag("operativeEditor.trade.suggestions"))
        rule.onNodeWithTag("operativeEditor.trade.suggestions").assertIsDisplayed()
        rule.onNodeWithTag("operativeEditor.cancel").assertIsDisplayed()
        rule.onNodeWithTag("operativeEditor.save").assertIsDisplayed().performClick()
        assertEquals(listOf("firm", "operative"), saved)
    }

    /** iOS's Cancel is never greyed out: a slow save does not hold the person in either sheet. */
    @Test fun cancelWorksWhileSaving() {
        var cancels = 0
        var firmSheet by mutableStateOf(true)
        val saving = FirmSaveState(busy = true)
        rule.setContent {
            if (firmSheet) FirmEditorContent(editor, saving, { cancels++ }, {}, {}, {}, {}, {})
            else OperativeEditorContent(operative.copy(ready = true), saving, { cancels++ }, {}, {}, {}, {})
        }
        rule.onNodeWithTag("firmEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("firmEditor.cancel").assertIsEnabled().performClick()
        assertEquals(1, cancels)
        firmSheet = false
        rule.onNodeWithTag("operativeEditor.save").assertIsNotEnabled()
        rule.onNodeWithTag("operativeEditor.cancel").assertIsEnabled().performClick()
        assertEquals(2, cancels)
    }

    /** TalkBack says what stands in a field after its label; an empty one is its label alone, not its hint. */
    @Test fun aFieldIsSaidWithItsLabel() {
        rule.setContent { FirmEditorContent(editor, FirmSaveState(), {}, {}, {}, {}, {}, {}) }
        rule.onNodeWithTag("firmEditor.name").performScrollTo().assertContentDescriptionEquals("Sub Contractor Name *, Bolt Ltd")
        rule.onNodeWithTag("firmEditor.website").performScrollTo().assertContentDescriptionEquals("Website · optional")
    }

    @Test fun theOperativeSheet() {
        val forms = mutableListOf<SubcontractorContactForm>()
        val trades = mutableListOf<String>()
        rule.setContentWithoutKeyboard { OperativeEditorContent(typedTrade, FirmSaveState(), {}, {}, { forms += it }, { trades += it }, {}) }
        rule.onNodeWithTag("operativeEditor.save").assertIsNotEnabled()
        rule.onNodeWithText("Adding to this firm's roster").assertExists()
        rule.onNodeWithTag("operativeEditor.firstName").performTextInput("Dee")
        assertEquals("Dee", forms.single().firstName)
        rule.onNodeWithTag("operativeEditor.page").performScrollToNode(hasTestTag("operativeEditor.trade.suggestions"))
        rule.onNodeWithTag("operativeEditor.trade.suggestion.Installer").assertDoesNotExist()
        rule.onNodeWithTag("operativeEditor.trade.suggestion.Supervisor").performClick()
        assertEquals(listOf("Supervisor"), trades)
    }

    @Test fun notSavedSaysWho() {
        var alert by mutableStateOf(FirmNotSaved("Check your connection and try again.", "Dee Dale"))
        rule.setContent { FirmNotSavedDialog(alert) {} }
        rule.onNodeWithTag("firmEditor.notSaved.message").assertTextEquals("Dee Dale was not saved. Check your connection and try again.")
        alert = FirmNotSaved(null)
        rule.onNodeWithTag("firmEditor.notSaved.message").assertTextEquals("Couldn't load the rules — try again")
    }

    @Test fun thePagesUnderEachPhoneCondition() {
        var page by mutableStateOf("list")
        rule.showUnderEachCondition(content = {
            when (page) {
                "list" -> SubcontractorsContent(PageState.Ready(SubcontractorsUi(listOf(bolt), canManage = true, trades = listOf("Electrical"), allTrades = "All")), {}, {}, onAdd = {})
                "firm" -> FirmContent(PageState.Ready(bolt), {}, onEdit = {}, onAddOperative = {}, onOperative = {})
                "editor" -> FirmEditorContent(editor, FirmSaveState(), {}, {}, {}, {}, {}, {})
                else -> OperativeEditorContent(typedTrade.copy(ready = true), FirmSaveState(), {}, {}, {}, {}, {})
            }
        }) {
            fun shows(name: String, vararg tags: String) {
                rule.runOnIdle { page = name }
                tags.forEach { rule.onNodeWithTag(it).assertUsable() }
            }
            shows("list", "subcontractors.add", "subcontractors.search", "subcontractors.trade.Electrical")
            shows("firm", "firm.edit")
            rule.onNodeWithTag("firm.page").performScrollToNode(hasTestTag("firm.addOperative"))
            rule.onNodeWithTag("firm.addOperative").assertUsable()
            shows("editor", "firmEditor.cancel", "firmEditor.save")
            listOf("firmEditor.details", "firmEditor.addOperative").forEach { rule.onNodeWithTag("firmEditor.page").performScrollToNode(hasTestTag(it)) }
            rule.onNodeWithTag("firmEditor.addOperative").assertUsable()
            shows("operative", "operativeEditor.cancel", "operativeEditor.save")
            rule.onNodeWithTag("operativeEditor.page").performScrollToNode(hasTestTag("operativeEditor.trade.suggestions"))
            rule.runOnIdle { page = "list" }
        }
    }
}
