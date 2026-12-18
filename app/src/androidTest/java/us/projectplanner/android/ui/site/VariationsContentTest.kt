package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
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
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import java.io.File

@RunWith(AndroidJUnit4::class)
class VariationsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun variation(id: String, vo: String, status: String, heading: String = "Extra socket") = VariationView(
        id = id, voNumber = vo, fromTracker = false, status = status, heading = heading, description = "Client asked for one more",
        previousNumbers = listOf("VO-003"), hours = 8.0, materialsCount = 1, evidenceCount = 1, cost = "£300.00",
        raisedBy = "Bo Boss", raisedOn = "1 Dec 2026", createdAtMs = 1796115600000,
        labour = listOf(VariationLabour("Electrician", "2 × 4h = 8h")), materials = listOf(VariationMaterial("Cable", "20")),
        costLines = listOf(VariationCost("Skip", "8 yard", false, "£300.00", "2 × £150.00")),
        evidence = listOf(VariationFile("e1", "photo.jpg", false, "https://files.test/photo.jpg")),
        removedHeading = null, removed = emptyList(), statusHistory = emptyList(), numberHistory = listOf("VO-003" to "VO-001"),
    )

    private val page = VariationsPage(
        job = SiteJob("p1", "projects", "P1", "High Street"), allowed = true, trackerEnabled = true,
        variations = listOf(variation("v1", "VO-001", "open"), variation("v2", "VO-002", "submitted", "Moved wall").copy(previousNumbers = emptyList(), raisedBy = "Pat Lee")),
        openCount = 1, hours = 16.0, cost = "£600.00",
    )

    @Test fun theListShowsTheRulebooksTotalsAndCards() {
        val opened = mutableListOf<String>()
        rule.setContent { VariationsListContent(PageState.Ready(page), "all", onFilter = {}, onBack = {}, onOpen = { opened += it }) }
        rule.onAllNodesWithText("Variations").onFirst().assertIsDisplayed()
        rule.onNodeWithText("P1 · High Street").assertIsDisplayed()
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
        rule.onNodeWithTag("variations.filter.closed").performClick()
        assertEquals(listOf("closed"), picked)
    }

    @Test fun noVariations() {
        rule.setContent { VariationsListContent(PageState.Ready(page.copy(variations = emptyList())), "all", onFilter = {}, onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("variations.empty").assertIsDisplayed()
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

    @Test fun aMissingVariationIsNotFound() {
        rule.setContent { VariationDetailContent(PageState.Ready(page), "gone", "Europe/London", onBack = {}, onOpenFile = {}) }
        rule.onNodeWithTag("variation.notFound").assertIsDisplayed()
    }

    /** The readers do not dedupe ids: two variations with one id must not crash the list. */
    @Test fun duplicateIdsDoNotCrashTheList() {
        val twin = variation("v1", "VO-009", "open", "Twin")
        rule.setContent { VariationsListContent(PageState.Ready(page.copy(variations = page.variations + twin)), "all", onFilter = {}, onBack = {}, onOpen = {}) }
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
