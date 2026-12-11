package us.projectplanner.android.ui.tasks

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TasksContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val late = TaskCardUi(
        id = "t-late", title = "Fix fuse board", details = "Board in the riser", statusLabel = "To do", statusTone = "grey",
        priorityLabel = "High", priorityTone = "amber", dueLabel = "7 days overdue", dueSecondary = "1 Dec 2026", dueTone = "red",
        overdue = true, checklistDone = 1, checklistTotal = 2, jobLine = "P-104 · High Street", jobIsSmallWorks = false,
        managers = listOf("Mo Manager"), operatives = listOf("Al Op"), createdBy = "Bo Boss",
    )
    private val tabs = listOf(Triple("active", "Active", 3), Triple("overdue", "Overdue", 1), Triple("completed", "Completed", 0))

    private val picked = mutableListOf<String>()

    @Test fun theHubListsTheTabsTasks() {
        rule.setContent {
            TasksHubContent(
                TasksHubUi.Ready(listOf("mine" to "My tasks", "everyone" to "Everyone"), "everyone", tabs, "active", listOf(late), offline = false),
                onBack = {}, onScope = { picked += "scope:$it" }, onTab = { picked += "tab:$it" }, onOpenTask = { picked += "open:$it" },
            )
        }
        rule.onNodeWithTag("tasks.stat.active").assertIsDisplayed()
        rule.onNodeWithText("Active · 3").assertIsDisplayed()
        rule.onNodeWithTag("tasks.row.t-late.due", useUnmergedTree = true).assertTextEquals("7 days overdue")
        rule.onNodeWithText("P-104 · High Street").assertIsDisplayed()
        rule.onNodeWithTag("tasks.scope.mine").performClick()
        rule.onNodeWithTag("tasks.tab.overdue").performClick()
        rule.onNodeWithTag("tasks.row.t-late").performClick()
        assertEquals(listOf("scope:mine", "tab:overdue", "open:t-late"), picked)
    }

    @Test fun anOperativeHasNoScopePillsAndAnEmptyMessage() {
        rule.setContent {
            TasksHubContent(TasksHubUi.Ready(emptyList(), "mine", tabs, "active", emptyList(), offline = false), {}, {}, {}, {})
        }
        rule.onNodeWithText("Nothing assigned to you").assertIsDisplayed()
        rule.onNodeWithTag("tasks.scope.everyone").assertDoesNotExist()
    }

    @Test fun aJobsTasksPills() {
        rule.setContent {
            JobTasksContent(JobTasksUi.Ready(tabs, "active", listOf(late), offline = false), onBack = {}, onPill = { picked += it }, onOpenTask = {})
        }
        rule.onNodeWithText("Assigned to me").assertIsDisplayed()
        rule.onNodeWithText("Overdue · 1").assertIsDisplayed()
        // Completed shows no count at 0, as the iPhone.
        rule.onNodeWithTag("jobTasks.pill.completed").assertTextEquals("Completed")
        rule.onNodeWithText("Created by Bo Boss").assertIsDisplayed()
        rule.onNodeWithTag("jobTasks.pill.mine").performClick()
        assertEquals(listOf("mine"), picked)
    }

    @Test fun anEmptyJobTab() {
        rule.setContent { JobTasksContent(JobTasksUi.Ready(tabs, "overdue", emptyList(), offline = false), {}, {}, {}) }
        rule.onNodeWithText("No overdue tasks").assertIsDisplayed()
    }

    /** Known issue #19: a job that isn't loaded shows "Project unavailable", as its own page, never "no tasks". */
    @Test fun aMissingJob() {
        rule.setContent { JobTasksContent(JobTasksUi.NotFound, {}, {}, {}) }
        rule.onNodeWithTag("jobTasks.notFound").assertIsDisplayed()
        rule.onNodeWithText("Project unavailable").assertIsDisplayed()
        rule.onNodeWithText("Pull to refresh and try again.").assertIsDisplayed()
    }

    @Test fun aTaskPage() {
        rule.setContent {
            TaskDetailContent(
                TaskDetailUi.Ready(
                    card = late, createdDay = "20 Nov", removedNote = "Someone on this task was removed. Edit the task to assign someone else.",
                    checklist = listOf("Isolate" to true, "Replace" to false), photos = 1, hasFile = true, fileName = "spec.pdf",
                    completedBy = null, completedDay = null, completionNotes = null, completionPhotos = 0, completionFiles = 0, offline = false,
                ),
                onBack = {},
            )
        }
        rule.onNodeWithTag("task.title").assertTextEquals("Fix fuse board")
        rule.onNodeWithText("Bo Boss · 20 Nov").assertIsDisplayed()
        rule.onNodeWithText("Mo Manager, Al Op").assertIsDisplayed()
        rule.onNodeWithTag("task.removedNote").assertIsDisplayed()
        rule.onNodeWithTag("task.page").performScrollToNode(hasText("CHECKLIST · 1 OF 2 DONE"))
        rule.onNodeWithText("CHECKLIST · 1 OF 2 DONE").assertIsDisplayed()
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
        rule.onNodeWithText("spec.pdf").assertIsDisplayed()
    }

    @Test fun attachmentsOpenTheAttachmentViewer() {
        val opened = mutableListOf<String>()
        rule.setContent {
            TaskDetailContent(
                TaskDetailUi.Ready(
                    card = late, createdDay = "20 Nov", removedNote = null, checklist = emptyList(), photos = 1, hasFile = true, fileName = "spec.pdf",
                    completedBy = null, completedDay = null, completionNotes = null, completionPhotos = 0, completionFiles = 0, offline = false,
                    fileUrl = "https://files.test/spec.pdf", imageUrls = listOf("https://files.test/p1.jpg"),
                ),
                onBack = {},
                onOpenAttachment = { url, title -> opened += "$url|$title" },
            )
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
        rule.onNodeWithTag("task.attachment.file", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("task.attachment.image.1", useUnmergedTree = true).performClick()
        // iOS `TaskAttachmentViewerItem(url:, title:)`; the viewer itself asks `safeExternalUrl` (parity A24).
        assertEquals(listOf("https://files.test/spec.pdf|spec.pdf", "https://files.test/p1.jpg|Photo 1"), opened)
    }

    @Test fun aTaskThatIsGone() {
        rule.setContent { TaskDetailContent(TaskDetailUi.NotFound, {}) }
        rule.onNodeWithTag("task.notFound").assertIsDisplayed()
    }
}
