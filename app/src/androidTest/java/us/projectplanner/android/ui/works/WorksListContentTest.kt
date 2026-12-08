package us.projectplanner.android.ui.works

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

@RunWith(AndroidJUnit4::class)
class WorksListContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val row = WorkRow("p1", "P100", "FIT OUT", "High Street", "Acme", "1 High St, Leeds", "Pat Lee", "1 Dec 2026 – 20 Dec 2026", "active")

    private fun ready(tab: String = "all", rows: List<WorkRow>? = listOf(row), showClient: Boolean = true, mineCount: Int? = 1) = WorksUi.Ready(
        tab = tab, hasMine = true, myTabLabel = "My Projects", myEmptyTitle = "No projects in your list yet", mineCount = mineCount,
        counts = mapOf("all" to 3, "active" to 1, "upcoming" to 1, "completed" to 1), rows = rows, showClient = showClient, offline = false,
    )

    private val chosen = mutableListOf<String>()

    private fun show(ui: WorksUi) = rule.setContent { WorksListContent(WorksKind.Projects, ui, onChoose = { chosen += it }) }

    @Test fun theCardShowsTheJob() {
        show(ready())
        rule.onNodeWithText("Projects").assertIsDisplayed()
        rule.onNodeWithTag("projects.row.p1").assertIsDisplayed()
        listOf("P100", "FIT OUT", "High Street", "Acme", "1 High St, Leeds", "Pat Lee", "1 Dec 2026 – 20 Dec 2026").forEach {
            rule.onNodeWithText(it).assertIsDisplayed()
        }
    }

    @Test fun operativesDontSeeClientOrManager() {
        show(ready(showClient = false))
        rule.onNodeWithText("Acme").assertDoesNotExist()
        rule.onNodeWithText("Pat Lee").assertDoesNotExist()
        rule.onNodeWithText("1 High St, Leeds").assertIsDisplayed()
    }

    @Test fun chipsShowTheRulebooksCountsAndPickTabs() {
        show(ready())
        rule.onNodeWithText("My Projects · 1").assertIsDisplayed()
        rule.onNodeWithText("All · 3").assertIsDisplayed()
        rule.onNodeWithTag("projects.filter.upcoming").performClick()
        rule.onNodeWithTag("projects.filter.mine").performClick()
        assertEquals(listOf("upcoming", "mine"), chosen)
    }

    @Test fun aSelectedTileGoesBackToAll() {
        show(ready(tab = "active"))
        rule.onNodeWithTag("projects.tile.active").performClick()
        rule.onNodeWithTag("projects.tile.completed").performClick()
        assertEquals(listOf("all", "completed"), chosen)
    }

    @Test fun anEmptyMyListUsesTheRulebooksTitle() {
        show(ready(tab = "mine", rows = emptyList(), mineCount = 0))
        rule.onNodeWithText("No projects in your list yet").assertIsDisplayed()
    }

    @Test fun anUnknownMyListIsNotShownAsEmpty() {
        show(ready(tab = "mine", rows = null, mineCount = null))
        rule.onNodeWithTag("projects.myList.loading").assertIsDisplayed()
        rule.onNodeWithTag("projects.empty").assertDoesNotExist()
    }

    @Test fun noRulesSaysSo() {
        show(WorksUi.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }
}
