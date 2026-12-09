package us.projectplanner.android.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HomeOverviewState
import us.projectplanner.android.data.HomeUpNextDay
import us.projectplanner.android.data.HomeUpNextRow

/** Home's overview title, Up next, the Site map card and the Maintenance teaser, from plain state (iOS wording). */
@RunWith(AndroidJUnit4::class)
class HomeOverviewContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var schedule = 0
    private var map = 0
    private var retries = 0

    private val days = listOf(
        HomeUpNextDay("2026-12-09", "Wednesday 9th December", listOf(
            HomeUpNextRow("b1", "labour", "2026-12-09", "Acme House", "07:30 · C123 · Ana Diaz"),
            HomeUpNextRow("b2", "labour", "2026-12-09", null, "09:00"),
        )),
        HomeUpNextDay("2026-12-10", "Thursday 10th December", listOf(
            HomeUpNextRow("m1", "manager", "2026-12-10", "Office", "08:00 · 08:00–16:00"),
        )),
    )

    private fun ready(upNext: List<HomeUpNextDay> = days, siteMap: Boolean = true, maintenance: Boolean = true, active: Int? = 4) =
        HomeOverviewState.Ready(active, upNext, siteMap, maintenance, fromCache = false)

    private fun show(state: HomeOverviewState) = rule.setContent {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            HomeOverviewTitle(state)
            HomeSheetSections(state, onRetry = { retries++ }, onOpenSchedule = { schedule++ }, onOpenSiteMap = { map++ })
        }
    }

    @Test fun theTitleCountsActiveProjects() {
        show(ready(active = 4))
        rule.onNodeWithTag("home.overview.count").assertTextEquals("4")
        rule.onNodeWithTag("home.overview.label").assertTextEquals("active projects")
    }

    @Test fun oneActiveProjectIsSingular() {
        show(ready(active = 1))
        rule.onNodeWithTag("home.overview.label").assertTextEquals("active project")
    }

    @Test fun noCountShowsNoNumberButKeepsUpNextAndTheCards() {
        show(ready(active = null))
        rule.onNodeWithTag("home.overview").assertExists()
        rule.onNodeWithTag("home.overview.count").assertDoesNotExist()
        rule.onNodeWithTag("home.overview.label").assertDoesNotExist()
        rule.onNodeWithTag("home.upNext").assertExists()
        rule.onNodeWithTag("home.siteMap").assertExists()
        rule.onNodeWithTag("home.maintenance").assertExists()
        rule.onNodeWithTag("home.overview.rulesUnavailable").assertDoesNotExist()
    }

    @Test fun upNextShowsEachDayAndRowAndOpensMySchedule() {
        show(ready())
        rule.onNodeWithTag("home.upNext.day.2026-12-09").assertTextEquals("Wednesday 9th December")
        rule.onNodeWithTag("home.row.b1.title", useUnmergedTree = true).assertTextEquals("Acme House")
        rule.onNodeWithTag("home.row.b1.subtitle", useUnmergedTree = true).assertTextEquals("07:30 · C123 · Ana Diaz")
        // No job loaded: iOS "Scheduled work".
        rule.onNodeWithTag("home.row.b2.title", useUnmergedTree = true).assertTextEquals("Scheduled work")
        rule.onNodeWithTag("home.row.m1.title", useUnmergedTree = true).assertTextEquals("Office")
        rule.onNodeWithTag("home.row.b1").performClick()
        rule.onNodeWithTag("home.seeAll").performClick()
        assertEquals(2, schedule)
        rule.onNodeWithTag("home.upNext.empty").assertDoesNotExist()
    }

    @Test fun noBookingsSaysSo() {
        show(ready(upNext = emptyList()))
        rule.onNodeWithTag("home.upNext.empty").assertTextEquals("No upcoming bookings on your schedule.")
    }

    @Test fun adminsGetTheSiteMapCardAndTheMaintenanceTeaser() {
        show(ready())
        rule.onNodeWithTag("home.siteMap.card").performClick()
        rule.onNodeWithTag("home.siteMap.open").performClick()
        assertEquals(2, map)
        rule.onNodeWithTag("home.maintenance").assertExists()
        rule.onNodeWithTag("home.maintenance.badge", useUnmergedTree = true).assertTextEquals("SOON")
    }

    @Test fun othersSeeNeither() {
        show(ready(siteMap = false, maintenance = false))
        rule.onNodeWithTag("home.siteMap").assertDoesNotExist()
        rule.onNodeWithTag("home.maintenance").assertDoesNotExist()
    }

    @Test fun loadingDrawsNothing() {
        show(HomeOverviewState.Loading)
        rule.onNodeWithTag("home.overview").assertDoesNotExist()
        rule.onNodeWithTag("home.upNext").assertDoesNotExist()
        rule.onNodeWithTag("home.overview.rulesUnavailable").assertDoesNotExist()
    }

    @Test fun noRulesSaysSoAndTriesAgain() {
        show(HomeOverviewState.RulesUnavailable)
        rule.onNodeWithTag("home.overview").assertDoesNotExist()
        rule.onNodeWithTag("home.overview.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("home.overview.retry").performClick()
        assertEquals(1, retries)
    }
}
