package us.projectplanner.android.ui.files

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.lang.reflect.Proxy
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.CatalogueItemInput
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.MaterialSuggestions
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorFirmInput
import us.projectplanner.android.data.WholesalerInput
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.clients.ClientEditorController
import us.projectplanner.android.ui.clients.clientEditorHost
import us.projectplanner.android.ui.materials.CatalogueEditorController
import us.projectplanner.android.ui.materials.CatalogueEditorHost
import us.projectplanner.android.ui.materials.MaterialLineEditorController
import us.projectplanner.android.ui.materials.MaterialLineEditorHost
import us.projectplanner.android.ui.materials.WholesalerEditorController
import us.projectplanner.android.ui.materials.wholesalerEditorHost
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.orgsettings.LogoRedrawResult
import us.projectplanner.android.ui.orgsettings.OrgEditState
import us.projectplanner.android.ui.orgsettings.OrgSection
import us.projectplanner.android.ui.orgsettings.OrgSettingsEditController
import us.projectplanner.android.ui.orgsettings.OrgSettingsPage
import us.projectplanner.android.ui.site.ToolboxIssueController
import us.projectplanner.android.ui.site.ToolboxIssuing
import us.projectplanner.android.ui.subcontractors.SubcontractorFirmEditorController
import us.projectplanner.android.ui.subcontractors.underFirmEditor

/**
 * Known issue #1742: the pages give their open form back after Android closed the app behind another one ([KeepFilledForm]).
 * What of it is kept, and to whom it goes back, is each controller's own test.
 */
@RunWith(AndroidJUnit4::class)
class FormsKeptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object Silent : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("silent")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { RuleAnswer.NoAnswer("silent") }
    }

    /** What the forms ask and save with: a signal, one new id, and no other answer. Nothing is saved here. */
    private inline fun <reified T : Any> unanswered(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, asked, _ ->
        when (asked.returnType) {
            StateFlow::class.java -> MutableStateFlow(true)
            String::class.java -> "NEW-1"
            else -> null
        }
    } as T

    private val session = Session("u1", null, "org1", "Test organisation", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    /** [page] over a view model's [C], which goes with the app: [open] is what a person fills in, and [form] what the page has open. */
    private fun <C : Any> comesBackUntilClosed(make: () -> C, page: @Composable (C) -> Unit, open: (C) -> Unit, form: (C) -> Any?, close: (C) -> Unit) {
        lateinit var now: C
        val tester = StateRestorationTester(rule)
        tester.setContent { page(remember { make().also { now = it } }) }
        fun appEnds() {
            val before = now
            tester.emulateSavedInstanceStateRestore()
            rule.waitForIdle()
            assertNotSame(before, now)
        }
        rule.runOnIdle { open(now) }
        rule.waitForIdle()
        val left = form(now)
        assertNotNull(left)
        appEnds()
        assertEquals(left, form(now))
        rule.runOnIdle { close(now) }
        appEnds()
        assertNull("a closed one stays closed", form(now))
    }

    @Test fun aClient() = comesBackUntilClosed(
        make = { ClientEditorController(unanswered(), MainScope(), session, user = { null }) },
        page = { c -> if (!clientEditorHost(c)) Text("Clients") },
        open = { it.openNew(); it.change(ClientInput(name = "Bolt Retail")) },
        form = { it.editor.value?.input }, close = { it.cancel() },
    )

    @Test fun aWholesaler() = comesBackUntilClosed(
        make = { WholesalerEditorController(unanswered(), MainScope(), session) },
        page = { c -> if (!wholesalerEditorHost(c)) Text("Wholesalers") },
        open = { it.openNew(); it.change(WholesalerInput(name = "Pipe Supplies")) },
        form = { it.editor.value?.input }, close = { it.cancel() },
    )

    @Test fun aCatalogueItem() = comesBackUntilClosed(
        make = { CatalogueEditorController(Silent, unanswered(), MainScope(), session) },
        page = { c -> CatalogueEditorHost(c) { Text("Material Catalogue") } },
        open = { it.openNew(); it.change(CatalogueItemInput(name = "Cable")) },
        form = { it.editor.value?.input }, close = { it.cancel() },
    )

    @Test fun aMaterialLine() = comesBackUntilClosed(
        make = { MaterialLineEditorController(Silent, unanswered(), MaterialSuggestions(Silent), MainScope(), session, "job1") },
        page = { c -> MaterialLineEditorHost(c) { Text("Materials") } },
        open = { it.openNew("2027-01-04"); it.change(it.editor.value!!.form.copy(name = "Cable")) },
        form = { it.editor.value?.form }, close = { it.cancel() },
    )

    @Test fun aSubcontractorsFirm() = comesBackUntilClosed(
        make = { SubcontractorFirmEditorController(Silent, unanswered(), MainScope(), session) },
        page = { c -> underFirmEditor(c) { Text("Sub contractors") } },
        open = { it.openNew(); it.change(SubcontractorFirmInput(name = "Bolt Ltd")) },
        form = { it.firm.value?.input }, close = { it.cancel() },
    )

    private fun orgSettings() = OrgSettingsEditController(unanswered(), MainScope(), LogoRedraw { _, _, _ -> LogoRedrawResult.Failed }, MainScope())

    @Composable private fun OrgPage(section: OrgSection, c: OrgSettingsEditController) =
        OrgSettingsPage(section, session, c, AccountLoad.Loading, OrgEditState(), AccountLoad.Loading, pickLogo = { _, _ -> }, onBack = {})

    @Test fun aPageOfOrganisationSettings() = comesBackUntilClosed(
        make = ::orgSettings, page = { OrgPage(OrgSection.Schedule, it) },
        open = { it.newItem("Site walk") },
        form = { it.state.value.newItem.ifEmpty { null } }, close = { it.newItem("") },
    )

    @Test fun companyDetails() = comesBackUntilClosed(
        make = ::orgSettings, page = { OrgPage(OrgSection.Company, it) },
        open = { it.company(CompanyDraft(name = "Bolt Retail")) },
        form = { it.state.value.company }, close = { it.discard() },
    )

    private fun issuing() = ToolboxIssueController(
        Silent, "Europe/London", MainScope(), job = emptyFlow(), platformTalks = emptyFlow(), people = emptyFlow(),
        issue = { error("nothing is sent here") }, addPeople = { error("nothing is sent here") }, askToSign = { error("nothing is sent here") },
        filledFor = FilledFor("u1", "org1", "job1"),
    )

    @Test fun aToolboxTalksIssue() = comesBackUntilClosed(
        make = ::issuing, page = { ToolboxIssuing(it, mayIssue = true, onAlreadySent = {}) },
        open = { it.openIssue(); it.togglePerson("u2") },
        form = { it.form.value }, close = { it.close() },
    )

    /** Health & Safety is not read yet, or does not offer them the page: it stays away until it does. */
    @Test fun aToolboxTalksIssueWaitsForItsPage() {
        var mayIssue by mutableStateOf(true)
        lateinit var now: ToolboxIssueController
        val tester = StateRestorationTester(rule)
        tester.setContent { ToolboxIssuing(remember { issuing().also { now = it } }, mayIssue, onAlreadySent = {}) }
        rule.runOnIdle { now.openIssue() }
        rule.waitForIdle()
        val left = now.form.value
        mayIssue = false
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertNull(now.form.value)
        mayIssue = true
        rule.waitForIdle()
        assertEquals(left, now.form.value)
    }
}
