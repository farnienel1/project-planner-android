package us.projectplanner.android.ui.deadlines

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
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
class DeadlinesContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val firstFix = DeadlineCardUi(
        id = "d1", title = "1st fix", statusLabel = "Behind pace", tone = "amber", group = "thisWeek", dueText = "Due in 2 days", pill = "2d",
        progressPercent = 20, paceText = "20% · expected 95%", dueDay = "Thu 10 Dec 2026", startDay = "Sun 1 Nov 2026", movedNote = "Moved 3 days from 7 Dec", critical = true,
        location = "Ground Floor", trade = "Electrical", responsible = listOf("Al Op"), company = null, reminderDays = 3, scope = "Sockets and lighting",
    )
    private val handover = firstFix.copy(id = "d2", title = "Handover", movedNote = "")
    private val tabs = listOf(Triple("all", "All", 1), Triple("overdue", "Overdue", 0), Triple("thisWeek", "This week", 1), Triple("behindPace", "Behind pace", 1), Triple("completed", "Completed", 0))

    private fun ready(tab: String = "all", groups: List<Pair<String, List<DeadlineCardUi>>> = listOf("This week" to listOf(firstFix))) = DeadlinesUi.Ready(
        smallWorks = false, subtitle = "High Street · P-104", summary = "0 of 1 complete · 0 on time · Next: 1st fix, Thu 10 Dec",
        tabs = tabs, tab = tab, groups = groups, all = listOf(firstFix), offline = false,
    )

    @Test fun theListGroupsTheTabsDeadlines() {
        val events = mutableListOf<String>()
        rule.setContent { DeadlinesContent(ready(), onBack = {}, onTab = { events += "tab:$it" }, onOpen = { events += "open:$it" }) }
        rule.onNodeWithTag("deadlines.summary").assertTextEquals("0 of 1 complete · 0 on time · Next: 1st fix, Thu 10 Dec")
        rule.onNodeWithText("THIS WEEK").assertIsDisplayed()
        rule.onNodeWithTag("deadlines.row.d1.due", useUnmergedTree = true).assertTextEquals("Due in 2 days · Thu 10 Dec 2026")
        rule.onNodeWithTag("deadlines.row.d1.status", useUnmergedTree = true).assertTextEquals("Behind pace")
        rule.onNodeWithTag("deadlines.tab.overdue").performClick()
        rule.onNodeWithTag("deadlines.row.d1").performClick()
        assertEquals(listOf("tab:overdue", "open:d1"), events)
    }

    @Test fun aMovedDeadlineShowsTheRulebooksNoteOnItsCardAndDetail() {
        rule.setContent { DeadlinesContent(ready(groups = listOf("This week" to listOf(firstFix, handover))), {}, {}, {}) }
        rule.onNodeWithTag("deadlines.row.d1.moved", useUnmergedTree = true).assertTextEquals("Moved 3 days from 7 Dec")
        rule.onNodeWithTag("deadlines.row.d2.moved", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theDetailShowsTheMovedNote() {
        rule.setContent { DeadlineDetailContent(ready(), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.moved").assertTextEquals("Moved 3 days from 7 Dec")
    }

    @Test fun aDeadlineThatNeverMovedHasNoNoteInTheDetail() {
        rule.setContent { DeadlineDetailContent(ready(groups = listOf("This week" to listOf(handover))).copy(all = listOf(handover)), "d2", onBack = {}) }
        rule.onNodeWithTag("deadline.moved").assertDoesNotExist()
    }

    @Test fun emptyTabsSayWhy() {
        rule.setContent { DeadlinesContent(ready(tab = "overdue", groups = emptyList()), {}, {}, {}) }
        rule.onNodeWithText("Nothing overdue").assertIsDisplayed()
        rule.onNodeWithText("Nothing matches this filter right now. Switch back to All to see the full programme.").assertIsDisplayed()
    }

    @Test fun theDetail() {
        rule.setContent { DeadlineDetailContent(ready(), "d1", onBack = {}) }
        rule.onNodeWithTag("deadline.title").assertTextEquals("1st fix")
        rule.onNodeWithTag("deadline.pace").assertTextEquals("Behind pace: 20% · expected 95% by today.")
        rule.onNodeWithText("3 days before, and on the day").assertIsDisplayed()
        rule.onNodeWithText("Al Op").assertIsDisplayed()
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { DeadlinesContent(DeadlinesUi.RulesUnavailable, {}, {}, {}) }
        rule.onNodeWithTag("deadlines.rulesUnavailable").assertIsDisplayed()
    }

    @Test fun anOperativeIsToldDeadlinesAreNotOnAndroidYet() {
        rule.setContent { DeadlinesContent(DeadlinesUi.NotForOperativesYet, {}, {}, {}) }
        rule.onNodeWithText("Your deadlines aren't on Android yet. Use the iPhone or web app for now.").assertIsDisplayed()
        rule.onNodeWithTag("deadlines.rulesUnavailable").assertDoesNotExist()
    }

    @Test fun aMissingJobSaysNotFound() {
        rule.setContent { DeadlinesContent(DeadlinesUi.NotFound, {}, {}, {}) }
        rule.onNodeWithTag("deadlines.notShown").assertIsDisplayed()
    }
}
