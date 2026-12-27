package us.projectplanner.android.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HomeOverviewState
import us.projectplanner.android.data.HomeUpNextDay
import us.projectplanner.android.data.HomeUpNextRow
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertCornerRadius
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.PPColor

/** Home's overview title, Up next, the Site map card and the Maintenance teaser, from plain state (iOS wording). */
@RunWith(AndroidJUnit4::class)
class HomeOverviewContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var schedule = 0
    private var retries = 0
    private var siteMaps = 0

    private val days = listOf(
        HomeUpNextDay("2026-12-09", "Wednesday 9th December", listOf(
            HomeUpNextRow("b1", "labour", "2026-12-09", "Acme House", "07:30 · C123 · Ana Diaz"),
            HomeUpNextRow("b2", "labour", "2026-12-09", "Deleted job", "09:00"),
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
            HomeSheetSections(state, onRetry = { retries++ }, onOpenSchedule = { schedule++ }, onOpenSiteMap = { siteMaps++ })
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
        // Every title is the rulebook's (`homeUpNextLabourRowText`), shown as given.
        rule.onNodeWithTag("home.row.b2.title", useUnmergedTree = true).assertTextEquals("Deleted job")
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

    /** Known issue #1678: bookings nobody had read were "No upcoming bookings". With a signal they are still loading. */
    @Test fun bookingsThatWereNotReadAreNotNone() {
        val unread = HomeOverviewState.Ready(4, emptyList(), siteMapCard = true, maintenanceTeaser = true, fromCache = true, upNextUnread = NotRead.WAITING)
        var online by mutableStateOf(true)
        rule.setContent { WithSignal(online) { HomeSheetSections(unread, onRetry = {}, onOpenSchedule = {}, onOpenSiteMap = {}) } }
        rule.onNodeWithTag("home.upNext.empty").assertTextEquals("Loading…")
        rule.runOnIdle { online = false }
        rule.onNodeWithTag("home.upNext.empty").assertTextEquals("Not loaded yet")
    }

    /** iOS `siteMapHomeCard`: "Open full map" and the card both open the site map. */
    @Test fun adminsGetTheSiteMapCardAndTheMaintenanceTeaser() {
        show(ready())
        rule.onNodeWithTag("home.siteMap.open").performScrollTo().performClick()
        rule.onNodeWithTag("home.siteMap.card").performScrollTo().performClick()
        assertEquals(2, siteMaps)
        rule.onNodeWithTag("home.maintenance").assertExists()
        rule.onNodeWithTag("home.maintenance.badge", useUnmergedTree = true).assertTextEquals("SOON")
    }

    /** iOS `PPUpNextRowLabel` (`PPMetrics.rowCardRadius`) and `siteMapHomeCard`: the corners, and 20 under "Site map". */
    @Test fun theCardsHaveThePhonesCornersAndGaps() {
        rule.setContent {
            Column(Modifier.background(PPInk.Page).verticalScroll(rememberScrollState())) {
                HomeSheetSections(ready(), onRetry = {}, onOpenSchedule = {}, onOpenSiteMap = {})
            }
        }
        rule.onNodeWithTag("home.row.b1").performScrollTo()
        rule.assertCornerRadius("home.row.b1", 20.dp)
        rule.onNodeWithTag("home.siteMap.card").performScrollTo()
        rule.assertCornerRadius("home.siteMap.card", 16.dp)
        val gap = rule.onNodeWithTag("home.siteMap.card").getUnclippedBoundsInRoot().top - rule.onNodeWithTag("home.siteMap.open").getUnclippedBoundsInRoot().bottom
        assertEquals(20f, gap.value, 1f)
    }

    /** iOS `homeGreetingHeader`: the date, the ↻, the bell and the avatar all start at the row's top. */
    @Test fun theGreetingRowIsAlignedToItsTop() {
        rule.setContent {
            Column(Modifier.background(PPColor.Navy)) {
                HomeGreetingRow("Tuesday 8 December", "Hi, Ada", refreshing = false, unread = false, avatar = HomeAvatar("AA", null), onRefresh = {}, onBell = {}, onAvatar = {})
            }
        }
        fun top(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().top.value
        for (tag in listOf("home.date", "home.profile")) assertEquals(tag, 0f, top(tag), 0.6f)
        assertEquals("1 between the date and the greeting", 1f, top("home.greeting") - rule.onNodeWithTag("home.date").getUnclippedBoundsInRoot().bottom.value, 0.6f)
    }

    @Test fun othersSeeNeither() {
        show(ready(siteMap = false, maintenance = false))
        rule.onNodeWithTag("home.siteMap").assertDoesNotExist()
        rule.onNodeWithTag("home.maintenance").assertDoesNotExist()
    }

    /** A first look at Home on a slow phone: it says it is loading, and guesses no figure and no "No upcoming bookings". */
    @Test fun whileLoadingItSaysSoAndGuessesNothing() {
        show(HomeOverviewState.Loading)
        rule.onNodeWithTag("home.overview.loading").assertIsDisplayed()
        rule.onNodeWithTag("home.upNext.empty").assertDoesNotExist()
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

    /**
     * Launch checklist 6.7: Home's navy header (the greeting row, the ↻, bell and avatar, the overview title) and its
     * sheet (Up next, the Site map card) at the largest text, in dark mode, on a small phone and all together: each
     * button and row can be reached and pressed, and the greeting and the title are drawn whole.
     */
    @Test fun homeStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var refreshes = 0
        var bells = 0
        var avatars = 0
        rule.showUnderEachCondition(content = {
            Column(Modifier.fillMaxSize().background(PPInk.Page).verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().background(PPColor.Navy).padding(16.dp)) {
                    HomeGreetingRow(
                        dayLabel = "Tuesday 8 December", greeting = "Hi, Ada", refreshing = false, unread = true,
                        avatar = HomeAvatar("AA", null),
                        onRefresh = { refreshes++ }, onBell = { bells++ }, onAvatar = { avatars++ },
                    )
                    HomeOverviewTitle(ready(), modifier = Modifier.padding(top = 34.dp), figures = HomeFiguresContentTest.adminFigures, onCustomise = {})
                    HomeStatusChips(HomeFiguresContentTest.adminChips, onWarnings = {}, onTasks = {}, modifier = Modifier.padding(top = 18.dp))
                }
                Column(Modifier.padding(horizontal = 16.dp)) {
                    HomeSheetSections(ready(), onRetry = { retries++ }, onOpenSchedule = { schedule++ }, onOpenSiteMap = {})
                }
            }
        }) { condition ->
            rule.onNodeWithTag("home.greeting").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("home.refresh").assertUsable().performClick()
            rule.onNodeWithTag("home.notifications").assertUsable().performClick()
            rule.onNodeWithTag("home.profile").assertUsable().performClick()
            // iOS `PPOverviewTitle` `.lineLimit(1)` (PPHomeComponents.swift :168): cut with "…" when the ⚙ and the pill
            // leave no room, as the iPhone.
            rule.onNodeWithTag("home.overview.label").assertUsable().assertTextMatchesIosLimit(lines = 1, ellipsis = true)
            rule.onNodeWithTag("home.customize").assertUsable()
            rule.onNodeWithTag("home.status").assertUsable()
            rule.onNodeWithTag("home.status.text", useUnmergedTree = true).assertTextNotCut()
            rule.onNodeWithTag("home.warnings").assertUsable()
            rule.onNodeWithTag("home.tasks").assertUsable()
            rule.onNodeWithTag("home.row.b1").assertUsable().performClick()
            rule.textOf("home.row.b1.title").assertUsable()
            if (condition.dark) rule.textOf("home.row.b1.title").assertStandsOutInDark()
            rule.onNodeWithTag("home.seeAll").assertUsable().performClick()
        }
        val times = PhoneCondition.entries.size
        assertEquals(listOf(times, times, times, 2 * times), listOf(refreshes, bells, avatars, schedule))
    }

    /**
     * Known issue #1910: the calendar stub of Up next and My Schedule is 46 wide, and at the largest text "MON" was 48, so it was
     * drawn as "MO" over "N". The iPhone's weekday (`PPCalendarStub`) does not grow, so it never breaks.
     */
    @Test fun theCalendarStubKeepsItsWeekdayAndDayWhole() {
        val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").zip(22..28)
        rule.showUnderEachCondition(content = {
            Column(Modifier.verticalScroll(rememberScrollState())) { for ((weekday, day) in days) CalendarStub(weekday, "$day") }
        }) {
            for ((weekday, day) in days) {
                rule.onNodeWithText(weekday.uppercase()).assertUsable().assertTextNotCut()
                rule.onNodeWithText("$day").assertUsable().assertTextNotCut()
            }
        }
    }
}
