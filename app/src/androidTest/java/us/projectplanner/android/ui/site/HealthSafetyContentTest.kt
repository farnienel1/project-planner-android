package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
        issues = listOf(HsIssueView("I1", "Ladders", "T1", null, false, "2026-12-07", null, "complete", 2)),
        rams = listOf(HsRamsView("R1", "Roof RAMS", "Roofing", "2", "live", 1796115600000, null, "https://files.test/rams.pdf")),
        others = listOf(HsOtherView("O1", "COSHH", null, "site_wide", null, null, null)),
    )

    @Test fun managersStartOnTrackingWithTheRulebooksStatus() {
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", null, onTab = {}, timeZone = "Europe/London", onBack = {}, onOpenFile = {}) }
        rule.onNodeWithText("High Street").assertIsDisplayed()
        rule.onNodeWithText("P1 · Project").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.issue.I1").assertIsDisplayed()
        rule.onNodeWithText("W/C 7 Dec 2026").assertIsDisplayed()
        rule.onNodeWithText("Signed").assertIsDisplayed()
    }

    @Test fun ramsOpenTheirSafeFile() {
        val opened = mutableListOf<String>()
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", "rams", onTab = {}, timeZone = "Europe/London", onBack = {}, onOpenFile = { opened += it }) }
        rule.onNodeWithText("Roofing · v2").assertIsDisplayed()
        rule.onNodeWithText("Uploaded 1 Dec 2026").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.rams.R1.view", useUnmergedTree = true).performClick()
        assertEquals(listOf("https://files.test/rams.pdf"), opened)
    }

    @Test fun otherDocumentsWithNoFile() {
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", "other", onTab = {}, timeZone = "Europe/London", onBack = {}, onOpenFile = {}) }
        rule.onNodeWithText("General · Site Wide").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.other.O1.noFile", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun operativesHaveNoTrackingTab() {
        val picked = mutableListOf<String>()
        rule.setContent { HealthSafetyContent(PageState.Ready(page.copy(operativeMode = true)), "smallWorks", "tracking", onTab = { picked += it }, timeZone = "Europe/London", onBack = {}, onOpenFile = {}) }
        rule.onNodeWithTag("healthSafety.tab.tracking").assertDoesNotExist()
        rule.onNodeWithTag("healthSafety.rams.R1").assertIsDisplayed()
        rule.onNodeWithText("P1 · Small Work").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.tab.other").performClick()
        assertEquals(listOf("other"), picked)
    }

    @Test fun nothingSentYet() {
        rule.setContent { HealthSafetyContent(PageState.Ready(page.copy(issues = emptyList())), "projects", "tracking", onTab = {}, timeZone = "Europe/London", onBack = {}, onOpenFile = {}) }
        rule.onNodeWithTag("healthSafety.tracking.empty").assertIsDisplayed()
    }
}
