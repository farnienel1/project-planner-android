package us.projectplanner.android.ui.leave

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.LeaveDeciding
import us.projectplanner.android.data.LeaveDecision
import us.projectplanner.android.data.LeaveDecisionBasis
import us.projectplanner.android.data.LeaveDecisionKind
import us.projectplanner.android.data.LeaveDecisionResult
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The decision buttons (parity A62 "Waiting for you", A63 pending-day panel) from plain UI state: what is drawn, what a
 * tap calls, and the buttons greyed out offline. Which decisions a record offers (the rulebook's answer, given here
 * as [LeaveDecisionsUi.offers]) and what is written are tested elsewhere (`LeaveDecisionRulesTest`, `LeaveDeciderTest`).
 */
@RunWith(AndroidJUnit4::class)
class LeaveDecisionsContentTest {
    private val noLeave = LeaveListUi("", "", emptyList())

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val days = (1..31).map { d ->
        val key = "2026-12-%02d".format(d)
        LeaveDayCell(key, d, if (d == 18) "pendingHalf" else "none", isToday = d == 8, isWeekend = false, colours = LeaveDayColours(if (d == 18) "pending" else "none", "selected"))
    }
    private val waiting = LeaveRow("h2", "Ollie Op", "Fri 18 Dec · AM · 0.5 days", cancellation = false)

    private fun team(row: LeaveRow) = LeaveUi.Ready(
        page = LeavePage.Team, teamVisible = true, waitingCount = 1, monthTitle = "December 2026", leadingBlanks = 1, days = days,
        teamHero = null, upcoming = emptyList(), requests = emptyList(), waiting = listOf(row), team = TeamListUi(),
        teamEmptyMessage = "Nobody reports to you yet.", teamMonthTitle = "December 2026", teamLeadingBlanks = 1,
        teamDays = emptyList(), offline = false,
    )

    private val calls = mutableListOf<String>()
    private val actions = LeaveDecisionActions(
        onApprove = { calls += "approve $it" },
        onApproveCancellation = { calls += "approveCancellation $it" },
        onKeepBooking = { calls += "keepBooking $it" },
        onDecline = { id, name, dates -> calls += "decline $id $name $dates" },
        onDeclineNow = { calls += "declineNow $it" },
        onRetry = { calls += "retry" },
    )

    private val request = mapOf("h2" to LeaveDecisionKind.REQUEST)

    private fun showTeam(row: LeaveRow, ui: LeaveDecisionsUi = LeaveDecisionsUi(offers = request), scrollTo: String = "leave.waiting.h2.approve") =
        rule.setContent { AnnualLeaveContent(team(row), onPage = {}, onMonth = {}, decisions = LeaveDecisionsBinding(ui, actions)) }
            .also { rule.onNodeWithTag("leave.screen").performScrollToNode(hasTestTag(scrollTo)) }

    @Test fun aRequestHasDeclineAndApprove() {
        showTeam(waiting)
        rule.onNodeWithTag("leave.waiting.h2.approve").performClick()
        rule.onNodeWithTag("leave.waiting.h2.decline").performClick()
        assertEquals(listOf("approve h2", "decline h2 Ollie Op Fri 18 Dec · AM · 0.5 days"), calls)
        rule.onNodeWithTag("leave.waiting.h2.keepBooking").assertDoesNotExist()
    }

    /** Launch checklist 6.7: at the largest text the two buttons go one under the other, so "Cancellation" is never split. */
    @Test fun theCancellationButtonsStayWholeAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val ui = LeaveDecisionsUi(offers = mapOf("h2" to LeaveDecisionKind.CANCELLATION))
        rule.showUnderEachCondition(content = { AnnualLeaveContent(team(waiting), onPage = {}, onMonth = {}, decisions = LeaveDecisionsBinding(ui, actions)) }) { _ ->
            for (tag in listOf("leave.waiting.h2.keepBooking", "leave.waiting.h2.approve")) {
                rule.onNodeWithTag("leave.screen").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun aCancellationRequestHasKeepBookingAndApproveCancellation() {
        // The rulebook's answer draws the buttons, whatever the row's own status says.
        showTeam(waiting, LeaveDecisionsUi(offers = mapOf("h2" to LeaveDecisionKind.CANCELLATION)))
        rule.onNodeWithTag("leave.waiting.h2.approve").assertTextEquals("Approve Cancellation").performClick()
        rule.onNodeWithTag("leave.waiting.h2.decline").assertDoesNotExist()
        rule.onNodeWithTag("leave.waiting.h2.keepBooking").assertTextEquals("Keep Booking").performClick()
        assertEquals(listOf("approveCancellation h2", "keepBooking h2"), calls)
    }

    @Test fun offlineTheButtonsDoNothingAndSaySo() {
        showTeam(waiting, LeaveDecisionsUi(offers = request, blocked = "Connect to the internet to change this"))
        rule.onNodeWithTag("leave.waiting.h2.approve").performClick()
        rule.onNodeWithTag("leave.waiting.h2.onlineOnly").assertTextEquals("Connect to the internet to change this")
        assertTrue(calls.isEmpty())
    }

    @Test fun withoutTheRulesTheButtonsOfferTryAgain() {
        showTeam(waiting, LeaveDecisionsUi(offers = request, rulesUnavailable = true))
        rule.onNodeWithTag("leave.waiting.h2.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("leave.waiting.h2.retry").performClick()
        assertEquals(listOf("retry"), calls)
    }

    @Test fun noButtonsUntilTheRulebookOffersThem() {
        // Not answered yet, or no decision offered: the card has no buttons.
        showTeam(waiting, LeaveDecisionsUi(), scrollTo = "leave.waiting.h2.dates")
        rule.onNodeWithTag("leave.waiting.h2.approve").assertDoesNotExist()
        rule.onNodeWithTag("leave.waiting.h2.decline").assertDoesNotExist()
    }

    @Test fun noAnswerForTheRecordSaysSoWithTryAgain() {
        showTeam(waiting, LeaveDecisionsUi(undecided = setOf("h2")), scrollTo = "leave.waiting.h2.retry")
        rule.onNodeWithTag("leave.waiting.h2.approve").assertDoesNotExist()
        rule.onNodeWithTag("leave.waiting.h2.retry").performClick()
        assertEquals(listOf("retry"), calls)
    }

    private fun person(ui: LeaveDecisionsUi) {
        val page = PersonLeavePage.Shown(
            "ollie", "Ollie Op", null, false, "December 2026", 1, days, noLeave, noLeave, noLeave, emptyList(),
            pendingDays = mapOf("2026-12-18" to PendingDayUi("2026-12-18", "h2", "18 Dec 2026 · AM")),
        )
        rule.setContent { PersonLeaveContent(PageState.Ready(page), onBack = {}, onMonth = {}, onReport = {}, decisions = LeaveDecisionsBinding(ui, actions)) }
    }

    private fun openPendingDay() {
        rule.onNodeWithTag("personLeave.day.2026-12-18").performClick()
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.pending"))
    }

    @Test fun aPendingDayOpensItsPanelForSomeoneWhoDecides() {
        person(LeaveDecisionsUi(offers = request))
        openPendingDay()
        rule.onNodeWithTag("personLeave.pending.day").assertTextEquals("18 Dec 2026 · AM")
        rule.onNodeWithTag("personLeave.pending.approve").performClick()
        rule.onNodeWithTag("personLeave.pending.decline").performClick()
        assertEquals(listOf("approve h2", "declineNow h2"), calls)
    }

    @Test fun aPendingDaySomeoneElseDecidesSaysSo() {
        person(LeaveDecisionsUi(offers = mapOf("h2" to null)))
        openPendingDay()
        rule.onNodeWithTag("personLeave.pending.notYours").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.pending.approve").assertDoesNotExist()
    }

    /** 1.192.0: the rulebook's hint is under the reason; without its words the sheet is as it was. */
    @Test fun theReasonAsksForNoMedicalDetails() {
        val hint = "Please don't write medical details here."
        var words by mutableStateOf<String?>(hint)
        rule.showUnderEachCondition(content = {
            DeclineRequestDialog(DeclineDraft("h2", "Ollie Op", "Fri 18 Dec · AM", "Busy"), enabled = true, onReason = {}, onCancel = {}, onConfirm = { calls += "confirm" }, noteHint = words)
        }) { _ ->
            rule.onNodeWithTag("leave.reason.hint", useUnmergedTree = true).assertUsable().assertTextEquals(hint)
        }
        words = null
        rule.waitForIdle()
        rule.onNodeWithTag("leave.reason.hint", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("leave.decline.confirm").performClick()
        assertEquals(listOf("confirm"), calls)
    }

    /** Cancel on a Decline already sent would take nothing back; without an answer the sheet does not hold the person for long. */
    @Test fun cancelIsOffWhileADeclineIsOnItsWay() {
        var sending by mutableStateOf(true)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            DeclineRequestDialog(DeclineDraft("h2", "Ollie Op", "Fri 18 Dec · AM", "Busy"), enabled = !sending, onReason = {}, onCancel = { calls += "cancel" }, onConfirm = {}, sending = sending)
        }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithTag("leave.decline.cancel").assertIsNotEnabled()
        rule.mainClock.advanceTimeBy(15_000)
        rule.onNodeWithTag("leave.decline.cancel").assertIsEnabled()
        sending = false
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithTag("leave.decline.cancel").performClick()
        assertEquals(listOf("cancel"), calls)
    }

    /** Row 1766: the sheet went on Decline, so a decision that was not saved lost the reason typed. */
    @Test fun aDeclineThatWasNotSavedKeepsTheReason() {
        val reasons = mutableListOf<String>()
        var answer: LeaveDecisionResult = LeaveDecisionResult.Failed("No access.")
        val deciding = object : LeaveDeciding {
            override val connection = MutableStateFlow(true)
            override suspend fun blocked(): LeaveDecisionResult? = null
            override suspend fun basis(session: Session, org: OrganizationData): LeaveDecisionBasis? = null
            override suspend fun offers(basis: LeaveDecisionBasis, record: JsonObject): Answered<LeaveDecisionKind>? = null
            override suspend fun decide(session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision, seen: JsonObject?): LeaveDecisionResult {
                reasons += (decision as LeaveDecision.Decline).note
                return answer
            }
        }
        val nobody = JsonObject(emptyMap())
        val controller = LeaveDecisionsController(deciding, CoroutineScope(Dispatchers.Main.immediate), Session("boss", null, "o1", "TEST", "Europe/London", "manager", nobody, nobody)) {
            LeaveDecisionBasis(nobody, emptyList())
        }
        controller.openDecline("h2", "Ollie Op", "Fri 18 Dec · AM")
        // The clock is turned by hand: a box for typing in a dialog never comes to rest in the local screen tests.
        rule.mainClock.autoAdvance = false
        fun settle() = rule.mainClock.advanceTimeBy(500)
        rule.setContentWithoutKeyboard { LeaveDecisionDialogs(controller) }
        settle()
        rule.onNodeWithTag("leave.reason").performTextInput("Busy week")
        settle()
        rule.onNodeWithTag("leave.decline.confirm").performClick()
        settle()
        rule.onNodeWithTag("leave.decision.alert.text").assertTextEquals("No access.")
        rule.onNodeWithTag("leave.decision.ok").performClick()
        settle()
        rule.onNodeWithTag("leave.reason").assertTextContains("Busy week")
        answer = LeaveDecisionResult.Saved
        rule.onNodeWithTag("leave.decline.confirm").performClick()
        settle()
        rule.onNodeWithTag("leave.decline.sheet").assertDoesNotExist()
        assertEquals(listOf("Busy week", "Busy week"), reasons)
    }
}
