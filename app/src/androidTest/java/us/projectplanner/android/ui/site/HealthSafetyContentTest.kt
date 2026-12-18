package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsOtherView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.ui.components.PageState

@RunWith(AndroidJUnit4::class)
class HealthSafetyContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val page = HealthSafetyPage(
        job = SiteJob("p1", "projects", "P1", "High Street"),
        operativeMode = false,
        issues = listOf(HsIssueView("I1", "Ladders", "T1", null, false, "2026-12-07", null, "7 Dec 2026", null, "complete", 2)),
        rams = listOf(HsRamsView("R1", "Roof RAMS", "Roofing", "2", "live", 1796115600000, "1 Dec 2026", null, "https://files.test/rams.pdf")),
        others = listOf(HsOtherView("O1", "COSHH", null, "site_wide", null, null, null, null)),
    )

    @Test fun managersStartOnTrackingWithTheRulebooksStatus() {
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", null, onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithText("High Street").assertIsDisplayed()
        rule.onNodeWithText("P1 · Project").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.issue.I1").assertIsDisplayed()
        rule.onNodeWithText("W/C 7 Dec 2026").assertIsDisplayed()
        rule.onNodeWithText("Signed").assertIsDisplayed()
    }

    @Test fun ramsOpenTheirSafeFile() {
        val opened = mutableListOf<String>()
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", "rams", onTab = {}, onBack = {}, onOpenFile = { opened += "${it.ref}|${it.title}|${it.noun}" }) }
        rule.onNodeWithText("Roofing · v2").assertIsDisplayed()
        rule.onNodeWithText("Uploaded 1 Dec 2026").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.rams.R1.view", useUnmergedTree = true).performClick()
        // iOS `HSDocumentPreviewItem(title: doc.title, remoteURL:, noun: "RAMS")` (parity A24).
        assertEquals(listOf("https://files.test/rams.pdf|Roof RAMS|RAMS"), opened)
    }

    @Test fun otherDocumentsWithNoFile() {
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", "other", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithText("General · Site Wide").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.other.O1.noFile", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun operativesHaveNoTrackingTab() {
        val picked = mutableListOf<String>()
        rule.setContent { HealthSafetyContent(PageState.Ready(page.copy(operativeMode = true)), "smallWorks", "tracking", onTab = { picked += it }, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithTag("healthSafety.tab.tracking").assertDoesNotExist()
        rule.onNodeWithTag("healthSafety.rams.R1").assertIsDisplayed()
        rule.onNodeWithText("P1 · Small Work").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.tab.other").performClick()
        assertEquals(listOf("other"), picked)
    }

    @Test fun nothingSentYet() {
        rule.setContent { HealthSafetyContent(PageState.Ready(page.copy(issues = emptyList())), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithTag("healthSafety.tracking.empty").assertIsDisplayed()
    }

    /** The rulebook's reader does not dedupe ids: two rows with one id must not crash the list. */
    private val doubled = page.copy(
        issues = listOf(page.issues.first(), page.issues.first().copy(title = "Ladders again")),
        rams = listOf(page.rams.first(), page.rams.first()),
        others = listOf(page.others.first(), page.others.first()),
    )

    @Test fun duplicateIssueIdsDoNotCrash() {
        rule.setContent { HealthSafetyContent(PageState.Ready(doubled), "projects", null, onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithText("Ladders again").assertExists()
    }

    @Test fun duplicateRamsIdsDoNotCrash() {
        rule.setContent { HealthSafetyContent(PageState.Ready(doubled), "projects", "rams", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onAllNodesWithText("Roof RAMS").assertCountEquals(2)
    }

    @Test fun duplicateOtherIdsDoNotCrash() {
        rule.setContent { HealthSafetyContent(PageState.Ready(doubled), "projects", "other", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onAllNodesWithText("COSHH").assertCountEquals(2)
    }
}
