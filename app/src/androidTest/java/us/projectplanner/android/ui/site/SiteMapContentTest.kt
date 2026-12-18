package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.SiteMapJobView
import us.projectplanner.android.data.SiteMapPage
import us.projectplanner.android.ui.components.PageState

@RunWith(AndroidJUnit4::class)
class SiteMapContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val page = SiteMapPage(
        "2026-12-08",
        "Tue 8 Dec 2026",
        listOf(SiteMapJobView("p1", "projects", "P1", "High Street", "Acme", "", "1 High St, Leeds", 3, 3, "active")),
    )

    @Test fun theDaysJobsAsInfoCards() {
        rule.setContent { SiteMapContent(PageState.Ready(page), onBack = {}, onShift = {}) }
        rule.onNodeWithText("Site Map").assertIsDisplayed()
        rule.onNodeWithText("Tue 8 Dec 2026").assertIsDisplayed()
        rule.onNodeWithTag("siteMap.note").assertIsDisplayed()
        rule.onNodeWithTag("siteMap.job.p1").assertIsDisplayed()
        rule.onNodeWithText("Acme").assertIsDisplayed()
        rule.onNodeWithText("N/A").assertIsDisplayed()
        rule.onNodeWithText("Active").assertIsDisplayed()
    }

    @Test fun previousAndNextMoveADay() {
        val moves = mutableListOf<Int>()
        rule.setContent { SiteMapContent(PageState.Ready(page), onBack = {}, onShift = { moves += it }) }
        rule.onNodeWithTag("siteMap.previous").performClick()
        rule.onNodeWithTag("siteMap.next").performClick()
        assertEquals(listOf(-1, 1), moves)
    }

    @Test fun noJobs() {
        rule.setContent { SiteMapContent(PageState.Ready(page.copy(jobs = emptyList())), onBack = {}, onShift = {}) }
        rule.onNodeWithTag("siteMap.empty").assertIsDisplayed()
    }

    @Test fun loadingIsNeverEmpty() {
        rule.setContent { SiteMapContent(PageState.Loading, onBack = {}, onShift = {}) }
        rule.onNodeWithTag("siteMap.loading").assertIsDisplayed()
        rule.onNodeWithTag("siteMap.empty").assertDoesNotExist()
    }
}
