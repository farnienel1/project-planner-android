package us.projectplanner.android.ui.tasks

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.ProjectPlannerTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        // iOS `tasksContent`: Filters and the sort, then the pills.
        val filters = rule.onNodeWithTag("jobTasks.filters").getUnclippedBoundsInRoot().bottom
        val pills = rule.onNodeWithTag("jobTasks.pill.active").assertIsDisplayed().getUnclippedBoundsInRoot().top
        assertTrue("filters end at $filters, pills start at $pills", filters <= pills)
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

    /**
     * In light mode the Filters sheet is the grey grouped background (iOS's form sheet), so its white choice cards stand
     * apart from it: a white card on a white sheet would show no edge.
     */
    @Test fun theFilterFieldsStandApartFromTheSheetInLightMode() {
        PPAppearance.choice = ThemeChoice.Light
        try {
            rule.setContent { ProjectPlannerTheme { TaskFilterSheetHost(filter(TaskFilterSet(), 0), onFilters = {}, onDone = {}) } }
            rule.waitForIdle()
            val sheet = rule.onNodeWithTag("taskFilter").fetchSemanticsNode().boundsInRoot
            val card = rule.onNodeWithTag("taskFilter.project").fetchSemanticsNode().boundsInRoot
            val image = rule.onNodeWithTag("taskFilter").captureToImage().toPixelMap()
            val y = (card.center.y - sheet.top).toInt()
            val inside = image[(card.left - sheet.left + 6 * rule.density.density).toInt(), y]
            val beside = image[(card.left - sheet.left - 6 * rule.density.density).toInt(), y]
            fun near(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color) =
                maxOf(kotlin.math.abs(a.red - b.red), kotlin.math.abs(a.green - b.green), kotlin.math.abs(a.blue - b.blue)) <= 3f / 255f
            org.junit.Assert.assertTrue("the card is $inside, not the card colour ${PPInk.Card}", near(inside, PPInk.Card))
            org.junit.Assert.assertTrue("the sheet is $beside, not the page colour ${PPInk.Page}", near(beside, PPInk.Page))
            org.junit.Assert.assertTrue("the card and the sheet are the same colour $inside", !near(inside, beside))
        } finally {
            PPAppearance.choice = ThemeChoice.DEFAULT
        }
    }
}
