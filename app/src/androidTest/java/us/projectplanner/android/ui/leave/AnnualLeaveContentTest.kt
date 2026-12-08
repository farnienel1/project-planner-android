package us.projectplanner.android.ui.leave

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AnnualLeaveContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val days = (1..31).map { d ->
        val key = "2026-12-%02d".format(d)
        LeaveDayCell(key, d, if (d == 11) "approvedFull" else if (d == 18) "pendingHalf" else "none", isToday = d == 8, isWeekend = d % 7 in setOf(5, 6))
    }
    private val mine = LeaveRow("h1", null, "11 Dec 2026 – 15 Dec 2026", "FULL DAY", "approved", 3.0)
    private val waiting = LeaveRow("h2", "Ollie Op", "18 Dec 2026", "AM", "pending", null)

    private fun ready(page: LeavePage = LeavePage.Mine, teamVisible: Boolean = true, people: List<TeamPersonRow> = listOf(TeamPersonRow("ollie", "Ollie Op", "operative"))) = LeaveUi.Ready(
        page = page, teamVisible = teamVisible, waitingCount = 1, monthTitle = "December 2026", leadingBlanks = 1, days = days,
        yearTitle = "1 Jan 2026 – 31 Dec 2026", mine = listOf(mine), waiting = listOf(waiting), people = people,
        teamEmptyMessage = "Nobody reports to you yet. People you line-manage appear here.",
        teamMonthTitle = "December 2026", teamLeadingBlanks = 1,
        teamDays = (1..31).map { d ->
            val key = "2026-12-%02d".format(d)
            TeamDayCell(key, d, "$d Dec 2026", if (d == 11) listOf(TeamOff("Ollie Op", "Full day", false)) else emptyList(), isToday = d == 8, isWeekend = false)
        },
        awayToday = 2, offline = false,
    )

    private val pages = mutableListOf<LeavePage>()
    private val months = mutableListOf<Int>()
    private val opened = mutableListOf<String>()

    private fun show(ui: LeaveUi) = rule.setContent { AnnualLeaveContent(ui, onPage = { pages += it }, onMonth = { months += it }, onPerson = { opened += it }) }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("leave.screen").performScrollToNode(hasTestTag(tag))

    @Test fun myLeaveShowsTheCalendarAndMyRecords() {
        show(ready())
        rule.onNodeWithText("Annual leave").assertIsDisplayed()
        rule.onNodeWithText("December 2026").assertIsDisplayed()
        rule.onNodeWithTag("leave.day.2026-12-11").assertIsDisplayed()
        scrollTo("leave.mine.h1")
        rule.onNodeWithText("11 Dec 2026 – 15 Dec 2026").assertIsDisplayed()
        rule.onNodeWithText("FULL DAY · 3 days").assertIsDisplayed()
        rule.onNodeWithTag("leave.mine.h1.status").assertIsDisplayed()
    }

    @Test fun theMonthButtonsMoveTheMonth() {
        show(ready())
        rule.onNodeWithTag("leave.month.next").performClick()
        rule.onNodeWithTag("leave.month.previous").performClick()
        assertEquals(listOf(1, -1), months)
    }

    @Test fun theTeamTabShowsTheWaitingCount() {
        show(ready())
        rule.onNodeWithTag("leave.page.team.badge", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("leave.page.team").performClick()
        assertEquals(listOf(LeavePage.Team), pages)
    }

    @Test fun noTeamTabWhenTheRulebookHidesIt() {
        show(ready(teamVisible = false))
        rule.onNodeWithTag("leave.page.team").assertDoesNotExist()
    }

    @Test fun theTeamPageListsWaitingRequestsAndPeople() {
        show(ready(page = LeavePage.Team))
        rule.onNodeWithText("Waiting for you").assertIsDisplayed()
        rule.onNodeWithTag("leave.waiting.h2").assertIsDisplayed()
        rule.onNodeWithText("Pending approval").assertIsDisplayed()
        scrollTo("leave.person.ollie")
        rule.onNodeWithTag("leave.person.ollie").assertIsDisplayed()
    }

    /** A63: tapping a person on "Your team" opens their leave calendar. */
    @Test fun tappingATeamPersonOpensTheirCalendar() {
        show(ready(page = LeavePage.Team))
        scrollTo("leave.person.ollie")
        rule.onNodeWithTag("leave.person.ollie").performClick()
        assertEquals(listOf("ollie"), opened)
    }

    @Test fun theTeamHeroAndCalendarShowWhoIsOff() {
        show(ready(page = LeavePage.Team))
        rule.onNodeWithTag("leave.awayToday").assertTextEquals("2")
        scrollTo("leave.teamCalendar")
        rule.onNodeWithTag("leave.teamDay.2026-12-11").performClick()
        rule.onNodeWithTag("leave.teamDaySummary").assertIsDisplayed()
        rule.onNodeWithText("Full day").assertExists()
    }

    @Test fun anEmptyTeamShowsTheRulebooksMessage() {
        show(ready(page = LeavePage.Team, people = emptyList()))
        scrollTo("leave.people.empty")
        rule.onNodeWithText("Nobody reports to you yet. People you line-manage appear here.").assertIsDisplayed()
    }

    @Test fun noRulesSaysSo() {
        show(LeaveUi.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }
}
