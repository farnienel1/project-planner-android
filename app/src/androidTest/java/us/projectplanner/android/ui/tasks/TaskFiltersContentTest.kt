package us.projectplanner.android.ui.tasks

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
import us.projectplanner.android.rulebook.TaskFilterChoice
import us.projectplanner.android.rulebook.TaskFilterOptions
import us.projectplanner.android.rulebook.TaskFilterSet

/** The Tasks filter bar, chips and Filters sheet (parity A42, iOS `TaskFilterViews.swift`). Layout only. */
@RunWith(AndroidJUnit4::class)
class TaskFiltersContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val tabs = listOf(Triple("active", "Active", 1), Triple("overdue", "Overdue", 0), Triple("completed", "Completed", 0))

    private fun filter(filters: TaskFilterSet, count: Int, showsJobFilters: Boolean = true) = TaskFilterUi(
        filters = filters,
        count = count,
        options = TaskFilterOptions(
            projects = listOf(TaskFilterChoice("j1", "P-1 · High St", 3)),
            smallWorks = listOf(TaskFilterChoice("s1", "SW-1 · Mill Lane", 1)),
            creators = listOf(TaskFilterChoice("p:bo", "Bo Boss", 1)),
        ),
        assignees = listOf(TaskFilterChoice("p:al", "Al Op", 2)),
        priorities = listOf("Low" to "Low", "Normal" to "Normal", "High" to "High", "Urgent" to "Urgent"),
        dues = listOf("overdue" to "Overdue", "today" to "Due today", "week" to "Next 7 days", "none" to "No due date"),
        none = TaskFilterSet(),
        sort = "overdue_first",
        sortLabel = "Overdue first",
        sorts = listOf("overdue_first" to "Overdue first", "due_earliest" to "Due date, earliest first", "due_latest" to "Due date, latest first"),
        showsJobFilters = showsJobFilters,
    )

    private val picked = mutableListOf<Any>()

    @Test fun theHubsBarChipsAndSort() {
        val on = TaskFilterSet(creatorKey = "p:bo", due = "week")
        rule.setContent {
            TasksHubContent(
                TasksHubUi.Ready(emptyList(), "everyone", tabs, "active", emptyList(), offline = false, filter = filter(on, 2)),
                onBack = {}, onScope = {}, onTab = {}, onOpenTask = {},
                onFilters = { picked += it }, onSort = { picked += it },
            )
        }
        rule.onNodeWithText("Filters (2)").assertIsDisplayed()
        rule.onNodeWithText("Assigned by: Bo Boss").assertIsDisplayed()
        rule.onNodeWithText("Next 7 days").assertIsDisplayed()
        rule.onNodeWithTag("tasks.chip.due").performClick()
        rule.onNodeWithTag("taskFilter.chips.clearAll").performClick()
        rule.onNodeWithTag("tasks.sort").performClick()
        rule.onNodeWithTag("tasks.sort.due_latest").performClick()
        assertEquals(listOf(on.copy(due = ""), TaskFilterSet(), "due_latest"), picked)
    }

    @Test fun noFilterOnShowsNoChips() {
        rule.setContent {
            JobTasksContent(JobTasksUi.Ready(tabs, "active", emptyList(), offline = false, filter = filter(TaskFilterSet(), 0, showsJobFilters = false)), {}, {}, {})
        }
        rule.onNodeWithTag("jobTasks.filters").assertIsDisplayed()
        rule.onNodeWithText("Filters").assertIsDisplayed()
        rule.onNodeWithTag("taskFilter.chips.clearAll").assertDoesNotExist()
    }

    @Test fun theSheetPicksAChoice() {
        rule.setContent { TaskFilterSheetContent(filter(TaskFilterSet(projectId = "gone"), 1), onFilters = { picked += it }, onDone = { picked += "done" }) }
        // A remembered value no choice holds reads "Selected (0)", never "All projects".
        rule.onNodeWithTag("taskFilter.project.value", useUnmergedTree = true).assertTextEquals("Selected (0)")
        rule.onNodeWithTag("taskFilter.priority").performClick()
        rule.onNodeWithTag("taskFilter.priority.option.Urgent").performClick()
        rule.onNodeWithTag("taskFilter.clearAll").performClick()
        rule.onNodeWithTag("taskFilter.done").performClick()
        assertEquals(listOf(TaskFilterSet(projectId = "gone", priority = "Urgent"), TaskFilterSet(), "done"), picked)
    }

    @Test fun aJobsSheetHasNoProjectOrSmallWorks() {
        rule.setContent { TaskFilterSheetContent(filter(TaskFilterSet(), 0, showsJobFilters = false), onFilters = {}, onDone = {}) }
        rule.onNodeWithTag("taskFilter.project").assertDoesNotExist()
        rule.onNodeWithTag("taskFilter.smallWorks").assertDoesNotExist()
        rule.onNodeWithTag("taskFilter.creator").assertIsDisplayed()
        rule.onNodeWithTag("taskFilter.clearAll").assertDoesNotExist()
    }
}
