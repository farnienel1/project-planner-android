package us.projectplanner.android.ui.tasks

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.LeaveDecisionKind
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.leave.LeaveApprovalsUi
import us.projectplanner.android.ui.leave.LeaveDecisionActions
import us.projectplanner.android.ui.leave.LeaveDecisionsBinding
import us.projectplanner.android.ui.leave.LeaveDecisionsUi
import us.projectplanner.android.ui.leave.LeaveRow
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * "Annual leave approvals" on the Tasks hub (parity A42; iOS `TasksDetailView.holidayBannersSection`): the Team page's card
 * and buttons, with the iPhone's title and words. Who may decide is the rulebook's (`LeaveApprovalsDataTest`), and what a
 * decision writes is `LeaveDeciderTest`'s.
 */
@RunWith(AndroidJUnit4::class)
class LeaveApprovalsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val rows = listOf(
        LeaveRow("h1", "Ollie Op", "Mon 7 Dec – Fri 11 Dec", cancellation = false),
        LeaveRow("h2", null, "Wed 30 Dec · PM", cancellation = true),
    )
    private val offers = mapOf("h1" to LeaveDecisionKind.REQUEST, "h2" to LeaveDecisionKind.CANCELLATION)
    private val tabs = listOf(Triple("active", "Active", 0), Triple("overdue", "Overdue", 0), Triple("completed", "Completed", 0))
    private val noTasks = TasksHubUi.Ready(emptyList(), "mine", tabs, "active", emptyList(), offline = false)

    private val calls = mutableListOf<String>()
    private val actions = LeaveDecisionActions(
        onApprove = { calls += "approve $it" },
        onApproveCancellation = { calls += "approveCancellation $it" },
        onKeepBooking = { calls += "keepBooking $it" },
        onDecline = { id, _, _ -> calls += "decline $id" },
        onRetry = { calls += "retry" },
    )

    private fun hub(
        approvals: LeaveApprovalsUi = LeaveApprovalsUi.Shown(rows, emptyMap()),
        decisions: LeaveDecisionsUi = LeaveDecisionsUi(offers = offers),
        tasks: TasksHubUi = noTasks,
    ): @Composable () -> Unit = {
        TasksHubContent(
            tasks, {}, {}, {}, {}, refresh = PageRefresh(false) { calls += "refresh" },
            approvals = approvals, decisions = LeaveDecisionsBinding(decisions, actions),
        )
    }
    private fun scrollTo(tag: String) = rule.onNodeWithTag("tasks.page").performScrollToNode(hasTestTag(tag))

    @Test fun aRequestAndACancellationRequestInTheIPhonesWords() {
        rule.setContent(hub())
        rule.onNodeWithTag("tasks.leave.title").assertTextEquals("Annual leave approvals")
        rule.onNodeWithTag("tasks.leave.h1.title").assertTextEquals("Annual leave request")
        rule.onNodeWithTag("tasks.leave.h1.pending").assertTextEquals("Pending")
        rule.onNodeWithTag("tasks.leave.h1.name").assertTextEquals("Ollie Op")
        rule.onNodeWithTag("tasks.leave.h1.dates").assertTextEquals("Mon 7 Dec – Fri 11 Dec")
        scrollTo("tasks.leave.h1.approve")
        rule.onNodeWithTag("tasks.leave.h1.decline").assertTextEquals("Decline").performClick()
        rule.onNodeWithTag("tasks.leave.h1.approve").assertTextEquals("Approve").performClick()
        scrollTo("tasks.leave.h2.approve")
        rule.onNodeWithTag("tasks.leave.h2.title").assertTextEquals("Annual leave cancellation request")
        rule.onNodeWithTag("tasks.leave.h2.name").assertTextEquals("Operative")
        rule.onNodeWithTag("tasks.leave.h2.cancellation").assertDoesNotExist()
        rule.onNodeWithTag("tasks.leave.h2.keepBooking").assertTextEquals("Keep Booking").performClick()
        rule.onNodeWithTag("tasks.leave.h2.approve").assertTextEquals("Approve Cancellation").performClick()
        assertEquals(listOf("decline h1", "approve h1", "keepBooking h2", "approveCancellation h2"), calls)
        // The tasks go on below.
        scrollTo("tasks.empty")
    }

    @Test fun nothingWaitingShowsNoSection() {
        rule.setContent(hub(approvals = LeaveApprovalsUi.None))
        rule.onNodeWithTag("tasks.empty").assertIsDisplayed()
        rule.onNodeWithTag("tasks.leave.title").assertDoesNotExist()
    }

    /** iOS `.onlineOnly`: greyed out offline, with the rulebook's words under the buttons. */
    @Test fun offlineTheDecisionsWaitForTheConnection() {
        rule.setContent(hub(decisions = LeaveDecisionsUi(offers = offers, blocked = "Connect to the internet to change this")))
        scrollTo("tasks.leave.h1.onlineOnly")
        rule.onNodeWithTag("tasks.leave.h1.onlineOnly").assertTextEquals("Connect to the internet to change this")
        rule.onNodeWithTag("tasks.leave.h1.approve").assertIsNotEnabled().performClick()
        assertTrue(calls.isEmpty())
    }

    @Test fun withoutTheRulesTheSectionSaysSoWithTryAgain() {
        rule.setContent(hub(approvals = LeaveApprovalsUi.RulesUnavailable))
        rule.onNodeWithTag("tasks.leave.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("tasks.leave.retry").performClick()
        assertEquals(listOf("refresh"), calls)
    }

    /** The Team page's words, over what the phone holds. */
    @Test fun leaveThatCouldNotBeReadSaysSoWithRetry() {
        val shown = mutableStateOf(LeaveApprovalsUi.Shown(emptyList(), emptyMap(), leaveFailed = true))
        rule.setContent { hub(approvals = shown.value)() }
        rule.onNodeWithTag("tasks.leave.title").assertTextEquals("Annual leave approvals")
        rule.onNodeWithTag("tasks.leave.syncFailed.title").assertTextEquals("Some annual leave data could not be synced.")
        rule.onNodeWithTag("tasks.leave.syncFailed.note").assertTextEquals("Annual leave could not be read. What is shown may be out of date.")
        rule.onNodeWithTag("tasks.leave.retry2").assertTextEquals("Retry").performClick()
        assertEquals(listOf("refresh"), calls)
        shown.value = LeaveApprovalsUi.Shown(rows, emptyMap(), leaveFailed = true)
        scrollTo("tasks.leave.h1.approve")
        rule.onNodeWithTag("tasks.leave.h1.approve").performClick()
        assertEquals("approve h1", calls.last())
        shown.value = LeaveApprovalsUi.Shown(rows, emptyMap())
        rule.onNodeWithTag("tasks.leave.syncFailed").assertDoesNotExist()
    }

    /** No rules at all: the page's own message, once. */
    @Test fun withNoRulesForTheTasksEitherThePageSaysItOnce() {
        rule.setContent(hub(approvals = LeaveApprovalsUi.RulesUnavailable, tasks = TasksHubUi.RulesUnavailable))
        rule.onNodeWithTag("tasks.leave.title").assertDoesNotExist()
        rule.onNodeWithTag("tasks.leave.rulesUnavailable").assertDoesNotExist()
    }

    /** iOS shows it above the tasks whatever they are doing. */
    @Test fun theApprovalsDoNotWaitForTheTasks() {
        rule.setContent(hub(tasks = TasksHubUi.Loading))
        rule.onNodeWithTag("tasks.leave.h1.approve").performClick()
        assertEquals(listOf("approve h1"), calls)
    }

    /** Launch checklist 6.7: the largest text, dark mode, a small phone and all together. */
    @Test fun theApprovalsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = hub(approvals = LeaveApprovalsUi.Shown(rows, emptyMap(), leaveFailed = true))) { condition ->
            scrollTo("tasks.leave.retry2")
            rule.onNodeWithTag("tasks.leave.retry2").assertUsable()
            rule.assertTextsNotCut("tasks.leave.syncFailed")
            for (tag in listOf("h1.decline", "h1.approve", "h2.keepBooking", "h2.approve")) {
                scrollTo("tasks.leave.$tag")
                rule.onNodeWithTag("tasks.leave.$tag").assertUsable().performClick()
                rule.assertTextsNotCut("tasks.leave.$tag")
            }
            for (id in listOf("h1", "h2")) {
                scrollTo("tasks.leave.$id.title")
                rule.assertTextsNotCut("tasks.leave.$id")
                if (condition.dark) rule.textOf("tasks.leave.$id").assertStandsOutInDark()
            }
        }
        assertEquals(PhoneCondition.entries.size * 4, calls.size)
    }
}
