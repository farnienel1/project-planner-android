package us.projectplanner.android.ui.leave

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.components.PageState

/**
 * The decision buttons (parity A62 "Waiting for you", A63 pending-day panel) from plain UI state: what is drawn, what a
 * tap calls, and the buttons greyed out offline. Who may decide and what is written are tested elsewhere
 * (`LeaveDecisionRulesTest`, `LeaveDeciderTest`).
 */
@RunWith(AndroidJUnit4::class)
class LeaveDecisionsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val days = (1..31).map { d ->
        val key = "2026-12-%02d".format(d)
        LeaveDayCell(key, d, if (d == 18) "pendingHalf" else "none", isToday = d == 8, isWeekend = false)
    }
    private val waiting = LeaveRow("h2", "Ollie Op", "18 Dec 2026", "AM", "pending", 0.5)

    private fun team(row: LeaveRow) = LeaveUi.Ready(
        page = LeavePage.Team, teamVisible = true, waitingCount = 1, monthTitle = "December 2026", leadingBlanks = 1, days = days,
        yearTitle = "1 Jan 2026 – 31 Dec 2026", mine = emptyList(), waiting = listOf(row), people = emptyList(),
        teamEmptyMessage = "Nobody reports to you yet.", teamMonthTitle = "December 2026", teamLeadingBlanks = 1,
        teamDays = emptyList(), awayToday = 0, offline = false,
    )

    private val calls = mutableListOf<String>()
    private val actions = LeaveDecisionActions(
        onApprove = { calls += "approve $it" },
        onApproveCancellation = { calls += "approveCancellation $it" },
        onDecline = { id, name, dates -> calls += "decline $id $name $dates" },
        onDeclineNow = { calls += "declineNow $it" },
        onRetry = { calls += "retry" },
    )

    private fun showTeam(row: LeaveRow, ui: LeaveDecisionsUi = LeaveDecisionsUi()) =
        rule.setContent { AnnualLeaveContent(team(row), onPage = {}, onMonth = {}, decisions = LeaveDecisionsBinding(ui, actions)) }
            .also { rule.onNodeWithTag("leave.screen").performScrollToNode(hasTestTag("leave.waiting.h2.approve")) }

    @Test fun aRequestHasDeclineAndApprove() {
        showTeam(waiting)
        rule.onNodeWithTag("leave.waiting.h2.approve").performClick()
        rule.onNodeWithTag("leave.waiting.h2.decline").performClick()
        assertEquals(listOf("approve h2", "decline h2 Ollie Op 18 Dec 2026"), calls)
        rule.onNodeWithTag("leave.waiting.h2.keepBookingMissing").assertDoesNotExist()
    }

    @Test fun aCancellationRequestHasApproveCancellationOnly() {
        showTeam(waiting.copy(status = "cancellation"))
        rule.onNodeWithTag("leave.waiting.h2.approve").assertTextEquals("Approve Cancellation").performClick()
        rule.onNodeWithTag("leave.waiting.h2.decline").assertDoesNotExist()
        rule.onNodeWithTag("leave.waiting.h2.keepBookingMissing").assertIsDisplayed()
        assertEquals(listOf("approveCancellation h2"), calls)
    }

    @Test fun offlineTheButtonsDoNothingAndSaySo() {
        showTeam(waiting, LeaveDecisionsUi(blocked = "Connect to the internet to change this"))
        rule.onNodeWithTag("leave.waiting.h2.approve").performClick()
        rule.onNodeWithTag("leave.waiting.h2.onlineOnly").assertTextEquals("Connect to the internet to change this")
        assertTrue(calls.isEmpty())
    }

    @Test fun withoutTheRulesTheButtonsOfferTryAgain() {
        showTeam(waiting, LeaveDecisionsUi(rulesUnavailable = true))
        rule.onNodeWithTag("leave.waiting.h2.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("leave.waiting.h2.retry").performClick()
        assertEquals(listOf("retry"), calls)
    }

    private fun person(ui: LeaveDecisionsUi) {
        val page = PersonLeavePage.Shown(
            "ollie", "Ollie Op", null, false, "December 2026", 1, days, emptyList(),
            pendingDays = mapOf("2026-12-18" to PendingDayUi("2026-12-18", "h2", "18 Dec 2026 · AM")),
        )
        rule.setContent { PersonLeaveContent(PageState.Ready(page), onBack = {}, onMonth = {}, onReport = {}, decisions = LeaveDecisionsBinding(ui, actions)) }
    }

    private fun openPendingDay() {
        rule.onNodeWithTag("personLeave.day.2026-12-18").performClick()
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.pending"))
    }

    @Test fun aPendingDayOpensItsPanelForSomeoneWhoDecides() {
        person(LeaveDecisionsUi(decidable = mapOf("h2" to true)))
        openPendingDay()
        rule.onNodeWithTag("personLeave.pending.day").assertTextEquals("18 Dec 2026 · AM")
        rule.onNodeWithTag("personLeave.pending.approve").performClick()
        rule.onNodeWithTag("personLeave.pending.decline").performClick()
        assertEquals(listOf("approve h2", "declineNow h2"), calls)
    }

    @Test fun aPendingDaySomeoneElseDecidesSaysSo() {
        person(LeaveDecisionsUi(decidable = mapOf("h2" to false)))
        openPendingDay()
        rule.onNodeWithTag("personLeave.pending.notYours").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.pending.approve").assertDoesNotExist()
    }
}
