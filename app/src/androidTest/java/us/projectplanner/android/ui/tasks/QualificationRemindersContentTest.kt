package us.projectplanner.android.ui.tasks

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import us.projectplanner.android.data.OwnQualificationReminders
import us.projectplanner.android.rulebook.OwnQualificationReminder
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.leave.LeaveApprovalsUi
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * "Qualification reminders" on the Tasks hub (parity A42, P791; iOS `TasksDetailView.qualificationBannersSection`). Which
 * ones there are and their words are the rulebook's (`OwnRemindersAndFiltersTest`, `OwnQualificationRemindersDataTest`).
 */
@RunWith(AndroidJUnit4::class)
class QualificationRemindersContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val due = OwnQualificationReminders.Shown("Qualification reminders", listOf(
        OwnQualificationReminder("qual-op1-cscs", "Qualification expired: CSCS card", "Expired 3 days ago. Tell your manager when you have renewed it."),
        OwnQualificationReminder("qual-op1-ipaf", "Qualification expiry: IPAF", "12 days remaining. Tell your manager when you have renewed it."),
    ))
    private val tabs = listOf(Triple("active", "Active", 0), Triple("overdue", "Overdue", 0), Triple("completed", "Completed", 0))
    private val noTasks = TasksHubUi.Ready(emptyList(), "mine", tabs, "active", emptyList(), offline = false)
    private var asked = 0

    private fun hub(reminders: OwnQualificationReminders, tasks: TasksHubUi = noTasks, approvals: LeaveApprovalsUi = LeaveApprovalsUi.None): @Composable () -> Unit = {
        TasksHubContent(tasks, {}, {}, {}, {}, refresh = PageRefresh(false) { asked++ }, approvals = approvals, reminders = reminders)
    }
    private fun scrollTo(tag: String) = rule.onNodeWithTag("tasks.page").performScrollToNode(hasTestTag(tag))

    @Test fun eachReminderStandsAboveTheTasksInTheRulebooksOrder() {
        rule.setContent(hub(due))
        rule.onNodeWithTag("tasks.qualifications.title").assertTextEquals("Qualification reminders")
        rule.textOf("tasks.qualifications.qual-op1-cscs.title").assertTextEquals("Qualification expired: CSCS card")
        rule.textOf("tasks.qualifications.qual-op1-cscs.text").assertTextEquals("Expired 3 days ago. Tell your manager when you have renewed it.")
        rule.textOf("tasks.qualifications.qual-op1-ipaf.title").assertTextEquals("Qualification expiry: IPAF")
        val first = rule.onNodeWithTag("tasks.qualifications.qual-op1-cscs").getUnclippedBoundsInRoot()
        val second = rule.onNodeWithTag("tasks.qualifications.qual-op1-ipaf").getUnclippedBoundsInRoot()
        assertTrue("the first ends at ${first.bottom}, the second starts at ${second.top}", first.bottom <= second.top)
        scrollTo("tasks.empty")
    }

    @Test fun nothingToRenewShowsNoSection() {
        rule.setContent(hub(OwnQualificationReminders.None))
        rule.onNodeWithTag("tasks.empty").assertIsDisplayed()
        rule.onNodeWithTag("tasks.qualifications.title").assertDoesNotExist()
        rule.onNodeWithTag("tasks.qualifications.rulesUnavailable").assertDoesNotExist()
    }

    /** iOS shows them above the tasks whatever they are doing. */
    @Test fun theyDoNotWaitForTheTasks() {
        rule.setContent(hub(due, tasks = TasksHubUi.Loading))
        rule.onNodeWithTag("tasks.qualifications.qual-op1-cscs").assertIsDisplayed()
    }

    @Test fun withoutTheRulesItSaysSoWithTryAgain() {
        rule.setContent(hub(OwnQualificationReminders.RulesUnavailable))
        rule.onNodeWithTag("tasks.qualifications.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("tasks.qualifications.retry").performClick()
        assertEquals(1, asked)
    }

    /** No rules for the tasks or the leave either: said once. */
    @Test fun withNoRulesForThePageItIsSaidOnce() {
        rule.setContent(hub(OwnQualificationReminders.RulesUnavailable, tasks = TasksHubUi.RulesUnavailable))
        rule.onNodeWithTag("tasks.qualifications.rulesUnavailable").assertDoesNotExist()
        rule.onNodeWithTag("tasks.rulesUnavailable").assertIsDisplayed()
    }

    /** Launch checklist 6.7: the largest text, dark mode, a small phone and all together. */
    @Test fun theyCanBeReadAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = hub(due)) { condition ->
            scrollTo("tasks.qualifications.title")
            rule.textOf("tasks.qualifications.title").assertTextNotCut()
            for (row in due.rows) {
                scrollTo("tasks.qualifications.${row.id}")
                rule.assertTextsNotCut("tasks.qualifications.${row.id}")
                if (condition.dark) for (part in listOf("title", "text")) rule.textOf("tasks.qualifications.${row.id}.$part").assertStandsOutInDark()
            }
        }
    }
}
