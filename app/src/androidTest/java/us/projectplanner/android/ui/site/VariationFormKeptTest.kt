package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AttachmentOutcome
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.AttachmentUploads
import us.projectplanner.android.data.MaterialSuggestions
import us.projectplanner.android.data.PickChecks
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.StoredFileRemover
import us.projectplanner.android.data.StoredUpload
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.VariationEvidenceFile
import us.projectplanner.android.data.VariationEvidenceLink
import us.projectplanner.android.data.VariationEvidenceSaving
import us.projectplanner.android.data.VariationFormInput
import us.projectplanner.android.data.VariationJob
import us.projectplanner.android.data.VariationOpened
import us.projectplanner.android.data.VariationSave
import us.projectplanner.android.data.VariationSaving
import us.projectplanner.android.data.VariationView
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.orgsettings.LogoRedrawResult

/**
 * Known issue #810: the variation form after Android closed the app behind the camera or a file picker. Its page is brought back
 * with a new controller, and gives the form back once the variations are read. What is in the form: `VariationEditorControllerTest`.
 * And the page under the form, which is left as it was.
 */
@RunWith(AndroidJUnit4::class)
class VariationFormKeptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Nothing here is worked out: the form opens and says that the rules did not load. */
    private object Silent : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("silent")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { RuleAnswer.NoAnswer("silent") }
    }

    /** Nothing is saved or uploaded here. */
    private object Unused : VariationSaving, AttachmentUploads, StoredFileRemover, VariationEvidenceSaving {
        override val online = MutableStateFlow(true)
        override suspend fun gate(): ActionGate = ActionGate.Enabled
        override suspend fun savedTrades(session: Session): List<String>? = null
        override suspend fun saveTrade(session: Session, trade: String): VariationSave = VariationSave.RulesUnavailable
        override fun newId() = "NEW-1"
        override suspend fun open(session: Session, variationId: String, jobId: String?): VariationOpened = VariationOpened.NotRead
        override suspend fun add(session: Session, id: String, job: VariationJob, form: VariationFormInput, existing: List<JsonObject>, prefix: String, padding: Int): VariationSave = VariationSave.RulesUnavailable
        override suspend fun edit(session: Session, opened: JsonObject, form: VariationFormInput): VariationSave = VariationSave.RulesUnavailable
        override suspend fun setStatus(session: Session, variationId: String, status: String, jobId: String?): VariationSave = VariationSave.RulesUnavailable
        override suspend fun checkBeforeCopy(kind: String, fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? = null
        override suspend fun check(kind: String, source: UploadSource): UploadCheckResult = UploadCheckResult.RulesUnavailable
        override fun picks(kind: String): PickChecks = error("nothing is picked here")
        override suspend fun upload(session: Session, place: AttachmentPlace, source: UploadSource, stallMs: Long?, onSent: (Long) -> Unit): AttachmentOutcome = AttachmentOutcome.RulesUnavailable
        override fun takeBack(session: Session, files: List<StoredUpload>) = Unit
        override suspend fun remove(session: Session, path: String, uploadedAtMs: Long?): Boolean = false
        override suspend fun linkEvidence(session: Session, variationId: String, files: List<VariationEvidenceFile>, jobId: String?) = VariationEvidenceLink()
        override suspend fun removeEvidence(session: Session, variationId: String, evidenceId: String, jobId: String?): VariationSave = VariationSave.RulesUnavailable
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val page = VariationsPage(
        job = SiteJob("j1", "projects", "J-1", "Station Road"), allowed = true, trackerEnabled = false, variations = emptyList(),
        openCount = 0, hours = "0", cost = null, jobStoredName = "Station Road",
    )
    private fun controller() = VariationEditorController(
        Silent, Unused, MaterialSuggestions(Silent), MainScope(), session,
        VariationEvidenceTools(Unused, Unused, Unused, AttachmentIntake(Unused, "variation_evidence", LogoRedraw { _, _, _ -> LogoRedrawResult.Failed }, "unreadable", Dispatchers.IO)),
    )

    @Test fun theFormComesBackOnceItsPageIsRead() {
        // Read as each page is drawn: the variations are read again first.
        var state: SiteState<VariationsPage> = SiteState.Ready(page, offline = false)
        lateinit var now: VariationEditorController
        val tester = StateRestorationTester(rule)
        tester.setContent {
            // A new one when the page is drawn anew, as in an app that was closed.
            val controller = remember { controller().also { now = it } }
            variationEditorPage(controller, state)
        }
        rule.runOnIdle {
            now.openNew()
            now.setHeading("Extra lighting")
        }
        state = SiteState.Loading
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertNull("not before the variations are read", now.editor.value)

        // Closed again meanwhile: still kept.
        state = SiteState.Ready(page, offline = false)
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("Extra lighting", now.editor.value?.heading)

        // Cancelled: a later restart has nothing to bring back.
        rule.runOnIdle { now.cancel() }
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertNull(now.editor.value)
    }

    private val many = page.copy(variations = List(40) {
        VariationView(
            id = "v$it", voNumber = "VO-$it", fromTracker = false, status = "open", heading = "Extra socket", description = "", previousNumbers = emptyList(),
            hours = "0", materialsCount = 0, evidenceCount = 0, cost = null, raisedBy = "Bo Boss", raisedOn = "1 Dec 2026", createdAtMs = 1796115600000,
            labour = emptyList(), materials = emptyList(), costLines = emptyList(), evidence = emptyList(),
            removedHeading = null, removed = emptyList(), statusHistory = emptyList(), numberHistory = emptyList(),
        )
    })

    /** Scrolled down to [last], the form opened over the page and cancelled: [last] is still on the screen. */
    private fun comesBack(now: VariationEditorController, pageTag: String, last: String) {
        rule.onNodeWithTag(pageTag).performScrollToNode(hasTestTag(last))
        rule.runOnIdle { now.openNew() }
        rule.onNodeWithTag(pageTag).assertDoesNotExist()
        rule.runOnIdle { now.cancel() }
        rule.onNodeWithTag(last).assertIsDisplayed()
    }

    /** iOS presents the form over the list, which stays where it was scrolled to. */
    @Test fun theListComesBackWhereItWasAfterTheForm() {
        lateinit var now: VariationEditorController
        rule.setContent {
            UnderVariationForm(remember { controller().also { now = it } }, SiteState.Ready(many, offline = false)) {
                VariationsListContent(PageState.Ready(many), "all", onFilter = {}, onBack = {}, onOpen = {})
            }
        }
        comesBack(now, "variations.page", "variations.row.v30")
    }

    /** The same for a variation's own page. */
    @Test fun aVariationsPageComesBackWhereItWasAfterTheForm() {
        lateinit var now: VariationEditorController
        rule.setContent {
            // Low enough that the history is not on the screen before the page is scrolled.
            Box(Modifier.height(400.dp)) {
                UnderVariationForm(remember { controller().also { now = it } }, SiteState.Ready(many, offline = false)) {
                    VariationDetailContent(PageState.Ready(many), "v1", "Europe/London", onBack = {}, onOpenFile = {})
                }
            }
        }
        rule.onNodeWithTag("variation.history").assertIsNotDisplayed()
        comesBack(now, "variation.page", "variation.history")
    }
}
