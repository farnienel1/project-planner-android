package us.projectplanner.android.ui.site

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.flow.MutableStateFlow
import us.projectplanner.android.data.FileReportForm
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.FileReportPeople
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.FileReports
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.filereport.LocalFileReports
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VariationCost
import us.projectplanner.android.data.VariationFile
import us.projectplanner.android.data.VariationLabour
import us.projectplanner.android.data.VariationMaterial
import us.projectplanner.android.data.VariationView
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.showUnderEachCondition
import java.io.File

@RunWith(AndroidJUnit4::class)
class VariationsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun variation(id: String, vo: String, status: String, heading: String = "Extra socket") = VariationView(
        id = id, voNumber = vo, fromTracker = false, status = status, heading = heading, description = "Client asked for one more",
        previousNumbers = listOf("VO-003"), hours = "8", materialsCount = 1, evidenceCount = 1, cost = "£300.00",
        raisedBy = "Bo Boss", raisedOn = "1 Dec 2026", createdAtMs = 1796115600000,
        labour = listOf(VariationLabour("Electrician", "2 × 4h = 8h")), materials = listOf(VariationMaterial("Cable", "20")),
        costLines = listOf(VariationCost("Skip", "8 yard", false, "£300.00", "2 × £150.00")),
        evidence = listOf(VariationFile("e1", "photo.jpg", false, "https://files.test/photo.jpg")),
        removedHeading = null, removed = emptyList(), statusHistory = emptyList(), numberHistory = listOf("VO-003" to "VO-001"),
    )

    private val page = VariationsPage(
        job = SiteJob("p1", "projects", "P1", "High Street"), allowed = true, trackerEnabled = true,
        variations = listOf(variation("v1", "VO-001", "open"), variation("v2", "VO-002", "submitted", "Moved wall").copy(previousNumbers = emptyList(), raisedBy = "Pat Lee")),
        openCount = 1, hours = "16", cost = "£600.00",
    )

    @Test fun theListShowsTheRulebooksTotalsAndCards() {
        val opened = mutableListOf<String>()
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = { opened += it }) }
        rule.onAllNodesWithText("Variations").onFirst().assertIsDisplayed()
        rule.onNodeWithText("P1 · HIGH STREET").assertIsDisplayed()
        rule.onNodeWithText("£600.00").assertIsDisplayed()
        rule.onNodeWithText("All 2").assertIsDisplayed()
        rule.onNodeWithTag("variations.row.v1").assertIsDisplayed()
        rule.onNodeWithText("was VO-003").assertExists()
        rule.onNodeWithText("Raised by Bo Boss · 1 Dec 2026").assertExists()
        rule.onNodeWithTag("variations.row.v1").performClick()
        assertEquals(listOf("v1"), opened)
    }

    @Test fun aStatusSegmentShowsItsDefinitionAndItsVariations() {
        rule.setContent { VariationsListContent(PageState.Ready(page), "submitted", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.definition").assertIsDisplayed()
        rule.onNodeWithTag("variations.row.v2").assertIsDisplayed()
        rule.onNodeWithTag("variations.row.v1").assertDoesNotExist()
    }

    @Test fun segmentsPickAFilter() {
        val picked = mutableListOf<String>()
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = { picked += it }, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.filter.all").assertIsSelected()
        rule.onNodeWithTag("variations.filter.closed").assertIsNotSelected().performClick()
        assertEquals(listOf("closed"), picked)
    }

    /** iOS `PPSegmentedControl` over the list. */
    @Test fun theFilterFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}) }) {
            for (id in listOf("all", "open", "submitted", "closed")) {
                rule.onNodeWithTag("variations.page").performScrollToNode(hasTestTag("variations.filter.$id"))
                rule.onNodeWithTag("variations.filter.$id").assertUsable()
                rule.assertTextsNotCut("variations.filter.$id")
            }
        }
    }

    /** Twelve submitted ones and that status chosen: its words are the longest and the boldest, in the control and above it. */
    @Test fun twelveSubmittedAreNotCutUnderEachCondition() {
        val twelve = page.copy(variations = page.variations.take(1) + (1..12).map { variation("s$it", "VO-1$it", "submitted") })
        rule.showUnderEachCondition(content = { VariationsListContent(PageState.Ready(twelve), "submitted", onFilter = {}, onBack = {}, onOpen = {}) }) {
            rule.onNodeWithTag("variations.page").performScrollToNode(hasTestTag("variations.counts"))
            rule.onNodeWithTag("variations.counts").assertUsable()
            rule.assertTextsNotCut("variations.counts")
            rule.onNodeWithTag("variations.page").performScrollToNode(hasTestTag("variations.filter.submitted"))
            rule.onNodeWithTag("variations.filter.submitted").assertUsable().assertIsSelected()
            rule.onNode(hasText("Submitted 12") and hasAnyAncestor(hasTestTag("variations.filter.submitted")), useUnmergedTree = true).assertExists()
            listOf("all", "open", "submitted", "closed").forEach { rule.assertTextsNotCut("variations.filter.$it") }
        }
    }

    /** iOS's paper clip says how many files there are, not only the number (`accessibilityLabel`). */
    @Test fun thePaperClipSaysWhatItCounts() {
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.row.v1.files", useUnmergedTree = true).assertContentDescriptionEquals("1 evidence file")
    }

    /** Hours, materials, cost and files: on to a second line rather than squeezed away. */
    @Test fun aCardsFiguresAreNotCutUnderEachCondition() {
        val large = page.copy(variations = listOf(variation("v1", "VO-001", "open").copy(hours = "112.5", materialsCount = 12, evidenceCount = 10, cost = "£12,300.00")))
        rule.showUnderEachCondition(content = { VariationsListContent(PageState.Ready(large), "all", onFilter = {}, onBack = {}, onOpen = {}) }) {
            rule.onNodeWithTag("variations.page").performScrollToNode(hasTestTag("variations.row.v1"))
            for (figure in listOf("112.5 hrs", "12 materials", "£12,300.00")) {
                rule.onNode(hasText(figure) and hasAnyAncestor(hasTestTag("variations.row.v1")), useUnmergedTree = true).assertTextNotCut()
            }
            // The paper clip (13) and "10" inside 8 each side: narrower only when squeezed.
            rule.onNodeWithTag("variations.row.v1.files", useUnmergedTree = true).assertWidthIsAtLeast(40.dp)
        }
    }

    /** As the form's "1 material" (the iPhone's card says "1 materials"). */
    @Test fun oneMaterialIsNotOneMaterials() {
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.page").performScrollToNode(hasTestTag("variations.row.v1"))
        rule.onNode(hasText("1 material") and hasAnyAncestor(hasTestTag("variations.row.v1")), useUnmergedTree = true).assertExists()
    }

    @Test fun noVariations() {
        rule.setContent { VariationsListContent(PageState.Ready(page.copy(variations = emptyList())), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.empty").assertIsDisplayed()
    }

    /** Known issue #1221: "No variations" and 0 hours stood here for a job this phone had never opened, without a signal. */
    @Test fun variationsThatWereNotReadAreNotNone() {
        val none = page.copy(variations = emptyList(), openCount = 0, hours = "0", cost = null)
        rule.setContent { WithSignal(online = false) { VariationsListContent(PageState.Ready(none, unread = NotRead.WAITING), "all", onFilter = {}, onBack = {}, onOpen = {}) } }
        rule.onNodeWithTag("variations.notRead").assertIsDisplayed()
        rule.onNodeWithText("Not loaded yet").assertIsDisplayed()
        rule.onNodeWithTag("variations.empty").assertDoesNotExist()
        rule.onNodeWithTag("variations.stats.0.value", useUnmergedTree = true).assertTextEquals("–")
        rule.onNodeWithTag("variations.stats.1.value", useUnmergedTree = true).assertTextEquals("–")
        // "Open 0 · Submitted 0 · Closed 0" either.
        rule.onNodeWithTag("variations.counts").assertDoesNotExist()
    }

    /** Known issue #1678: a variation that is not in this phone's copy may be new, not gone. */
    @Test fun aVariationNobodyCouldReadIsNotGone() {
        rule.setContent { WithSignal(online = false) { VariationDetailContent(PageState.Ready(page, missing = NotRead.WAITING), "v-new", "Europe/London", onBack = {}, onOpenFile = {}) } }
        rule.onNodeWithTag("variation.notRead").assertIsDisplayed()
        rule.onNodeWithTag("variation.notFound").assertDoesNotExist()
    }

    /** The one card of every such list: with a signal it is still loading; a failed read says so and asks again. */
    @Test fun aListThatWasNotReadSaysWhy() {
        var online by mutableStateOf(true)
        var why by mutableStateOf(NotRead.WAITING)
        var asked = 0
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asked++ }) { WithSignal(online) { NotReadCard(why, "list") } } }
        rule.onNodeWithTag("list.loading").assertIsDisplayed()
        rule.runOnIdle { online = false }
        rule.onNodeWithTag("list.loading").assertDoesNotExist()
        rule.onNodeWithText("This list hasn't loaded on this phone. Anything in it appears when you're back online.").assertIsDisplayed()
        rule.onNodeWithTag("list.notRead.retry").assertDoesNotExist()
        rule.runOnIdle { why = NotRead.FAILED }
        rule.onNodeWithText("Could not load this list").assertIsDisplayed()
        rule.onNodeWithTag("list.notRead.retry").performClick()
        rule.runOnIdle { assertEquals(1, asked) }
    }

    /** A weak signal, or a wifi that asks to sign in: the phone says it is online and nothing comes. The list may still arrive by itself. */
    @Test fun aListThatNeverComesWithASignalSaysSoAfterTenSeconds() {
        var why by mutableStateOf<NotRead?>(NotRead.WAITING)
        var asked = 0
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asked++ }) { WithSignal(online = true) { why?.let { NotReadCard(it, "list") } ?: Text("The list") } } }
        rule.mainClock.advanceTimeBy(9_000)
        rule.onNodeWithTag("list.loading").assertIsDisplayed()
        rule.onNodeWithTag("list.notRead").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(1_100)
        rule.onNodeWithTag("list.loading").assertDoesNotExist()
        rule.onNodeWithText("Could not load this list").assertIsDisplayed()
        rule.onNodeWithTag("list.notRead.retry").performClick()
        rule.runOnIdle { assertEquals(1, asked); why = null }
        rule.onNodeWithText("The list").assertIsDisplayed()
    }

    @Test fun aListThatWasNotReadUnderEachCondition() {
        rule.showUnderEachCondition(content = { WithSignal(online = false) { NotReadCard(NotRead.WAITING, "list") } }) { rule.assertTextsNotCut("list.notRead") }
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { VariationsListContent(PageState.RulesUnavailable, "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun theDetailShowsLinesAndOpensSafeFiles() {
        val files = mutableListOf<String>()
        rule.setContent { VariationDetailContent(PageState.Ready(page), "v1", "Europe/London", onBack = {}, onOpenFile = { files += it.id }) }
        rule.onNodeWithTag("variation.title").assertIsDisplayed()
        rule.onNodeWithText("Labour · 8 hrs").assertExists()
        rule.onNodeWithTag("variation.page").performScrollToNode(hasTestTag("variation.evidence.e1"))
        rule.onNodeWithText("2 × 4h = 8h").assertExists()
        rule.onNodeWithText("Costs · £300.00").assertExists()
        rule.onNodeWithTag("variation.evidence.e1").performClick()
        assertEquals(listOf("e1"), files)
    }

    /** Edit was pressed and the form is on its way: a file opened now would be there again once the form closes. */
    @Test fun aFileCannotBePressedWhileTheVariationOpensForEdit() {
        var opening by mutableStateOf(false)
        rule.setContent { VariationDetailContent(PageState.Ready(page), "v1", "Europe/London", onBack = {}, onOpenFile = {}, opening = opening) }
        rule.onNodeWithTag("variation.page").performScrollToNode(hasTestTag("variation.evidence.e1"))
        rule.onNodeWithTag("variation.evidence.e1").assertHasClickAction()
        opening = true
        rule.waitForIdle()
        rule.onNodeWithTag("variation.evidence.e1").assertHasNoClickAction()
    }

    /** iOS `VariationDetailView`: "Report a problem with this file" on a long press, not on what you uploaded yourself (P80). */
    @Test fun ownEvidenceHasNoReport() {
        val files = listOf(VariationFile("mine", "a.jpg", false, null, "p/a.jpg", "u1"), VariationFile("theirs", "b.jpg", false, null, "p/b.jpg", "u2"))
        val shown = page.copy(variations = listOf(variation("v1", "VO-001", "open").copy(evidence = files)))
        val reported = mutableListOf<FileReportTarget>()
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides Reports) {
                VariationDetailContent(PageState.Ready(shown), "v1", "Europe/London", onBack = {}, onOpenFile = {}, onReportFile = { reported += it }, viewerUserId = "u1")
            }
        }
        rule.onNodeWithTag("variation.page").performScrollToNode(hasTestTag("variation.evidence.mine"))
        rule.onNodeWithTag("variation.evidence.mine").performTouchInput { longClick() }
        rule.onNodeWithText("Report a problem with this file").assertDoesNotExist()
        rule.onNodeWithTag("variation.evidence.theirs").performTouchInput { longClick() }
        rule.onNodeWithTag("variation.evidence.theirs.report").performClick()
        assertEquals(listOf(FileReportTarget("variation_evidence", "v1", "p/b.jpg", "b.jpg")), reported)
    }

    private object Reports : FileReports {
        override val online = MutableStateFlow(true)
        override suspend fun linkLabel(target: FileReportTarget, people: FileReportPeople?) =
            "Report a problem with this file".takeIf { people?.uploadedByUserId != people?.viewerUserId }
        override suspend fun form(): FileReportForm? = null
        override suspend fun sendGate(online: Boolean): ActionGate = ActionGate.Enabled
        override suspend fun send(organizationId: String, uid: String, target: FileReportTarget, reason: String, details: String): FileReportOutcome = FileReportOutcome.Sent
    }

    @Test fun aMissingVariationIsNotFound() {
        rule.setContent { VariationDetailContent(PageState.Ready(page), "gone", "Europe/London", onBack = {}, onOpenFile = {}) }
        rule.onNodeWithTag("variation.notFound").assertIsDisplayed()
    }

    /** The readers do not dedupe ids: two variations with one id must not crash the list. */
    @Test fun duplicateIdsDoNotCrashTheList() {
        val twin = variation("v1", "VO-009", "open", "Twin")
        rule.setContent { VariationsListContent(PageState.Ready(page.copy(variations = page.variations + twin)), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        // Under the phone's own bars the third card can start below the edge, where the list has not made it yet.
        rule.onNodeWithTag("variations.page").performScrollToNode(hasText("Twin"))
        rule.onNodeWithText("Twin").assertExists()
    }

    // MARK: - Tracker button (A52, iOS VariationsListView toolbar "Tracker" while `store.tracker.enabled`)

    @Test fun theTrackerButtonOpensTheTracker() {
        var opened = 0
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}, onTracker = { opened++ }) }
        rule.onNodeWithTag("variations.tracker").assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    @Test fun withTheTrackerOffThereIsNoTrackerButton() {
        rule.setContent { VariationsListContent(PageState.Ready(page.copy(trackerEnabled = false)), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.tracker").assertDoesNotExist()
        rule.onNodeWithTag("variations.export").assertExists()
    }

    @Test fun someoneNotAllowedHasNoTrackerButton() {
        rule.setContent { VariationsListContent(PageState.Ready(page.copy(allowed = false, variations = emptyList())), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.tracker").assertDoesNotExist()
    }

    /** The navy bar holds Back, the export icon and "Tracker" at every text size and on a small phone. */
    @Test fun theToolbarFitsUnderEachCondition() {
        rule.showUnderEachCondition(content = { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}) }) {
            rule.onNodeWithTag("variations.back").assertUsable()
            rule.onNodeWithTag("variations.export").assertUsable()
            rule.onNodeWithTag("variations.tracker").assertUsable()
            rule.onNodeWithText("Tracker", useUnmergedTree = true).assertTextNotCut()
            rule.onNodeWithTag("variations.title").assertUsable().assertTextNotCut()
        }
    }

    // MARK: - Excel export (A52, iOS VariationsListView toolbar "Export variations to Excel")

    @Test fun theExportButtonExportsTheShownPage() {
        val exported = mutableListOf<VariationsPage>()
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}, onExport = { exported += it }) }
        rule.onNodeWithContentDescription("Export variations to Excel").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithTag("variations.export").performClick()
        assertEquals(listOf(page), exported)
    }

    @Test fun withNoVariationsTheExportIsGreyed() {
        val exported = mutableListOf<VariationsPage>()
        rule.setContent { VariationsListContent(PageState.Ready(page.copy(variations = emptyList())), "all", onFilter = {}, onBack = {}, onOpen = {}, onExport = { exported += it }) }
        rule.onNodeWithTag("variations.export").assertIsNotEnabled().performClick()
        assertTrue(exported.isEmpty())
    }

    @Test fun whilePreparingTheExportWaits() {
        val exported = mutableListOf<VariationsPage>()
        rule.setContent {
            VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}, export = VariationsExportUi(preparing = true), onExport = { exported += it })
        }
        rule.onNodeWithTag("variations.export.preparing", useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("Preparing the Excel file…").assertIsNotEnabled()
        rule.onNodeWithTag("variations.export").performClick()
        assertTrue(exported.isEmpty())
    }

    @Test fun noRulesForTheExportSaysSoWithTryAgain() {
        var retried = 0
        val ui = VariationsExportUi(notice = VariationsExportNotice.RulesUnavailable { retried++ })
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}, export = ui) }
        rule.onNodeWithTag("variations.export.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("variations.export.retry").performClick()
        assertEquals(1, retried)
        // The list itself still shows.
        rule.onNodeWithTag("variations.row.v1").assertExists()
    }

    @Test fun aFileThatCouldNotBeWrittenSaysSo() {
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}, export = VariationsExportUi(notice = VariationsExportNotice.Failed)) }
        rule.onNodeWithTag("variations.export.failed").assertIsDisplayed()
    }

    @Test fun aFileReadyToShareShowsNoNotice() {
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = {}, export = VariationsExportUi(share = File("P1-variations.xlsx"))) }
        rule.onNodeWithTag("variations.export").assertIsEnabled()
        rule.onNodeWithTag("variations.export.rulesUnavailable").assertDoesNotExist()
        rule.onNodeWithTag("variations.export.failed").assertDoesNotExist()
    }

    @Test fun peopleWhoMayNotSeeVariationsHaveNoExport() {
        rule.setContent { VariationsListContent(PageState.Ready(page.copy(allowed = false, variations = emptyList())), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.notAllowed").assertIsDisplayed()
        rule.onNodeWithTag("variations.export").assertDoesNotExist()
    }
}
