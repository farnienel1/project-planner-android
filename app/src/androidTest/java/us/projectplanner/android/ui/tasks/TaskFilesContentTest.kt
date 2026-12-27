package us.projectplanner.android.ui.tasks

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.DeadlineAudit
import us.projectplanner.android.data.TaskDraft
import us.projectplanner.android.data.TaskDraftItem
import us.projectplanner.android.rulebook.TaskCompleteStep
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/** A task's files on screen (parity A42, known issue #154): "Attachments" on the form, "Proof of work" on the complete step. */
@RunWith(AndroidJUnit4::class)
class TaskFilesContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val events = mutableListOf<String>()
    private val files = TaskFilesUi(
        title = "Attachments", sources = listOf("camera" to "Take photo", "library" to "Photo library", "files" to "Files", "site_audit" to "Site audit"),
        help = "Photos (JPG, PNG, WebP, HEIC) or PDF, up to 10 MB each, 10 files max", retry = "Retry", remove = "Remove",
        files = listOf(
            TaskFileUi("a", "", image = true, TaskFileUi.State.STORED, number = 1),
            TaskFileUi("b", "Riser plan.pdf", image = false, TaskFileUi.State.UPLOADING, percent = 40),
            TaskFileUi("c", "Photo.jpg", image = true, TaskFileUi.State.FAILED, error = "Photo.jpg didn’t upload"),
        ),
        audit = DeadlineAudit("SA-1", "Riser cupboard"),
    )

    @androidx.compose.runtime.Composable
    private fun Section(ui: TaskFilesUi, enabled: Boolean = true) =
        TaskFilesSection(ui, enabled, { events += "add $it" }, { events += "remove $it" }, { events += "retry $it" }, { events += "remove audit" }, { events += "stop" })

    @Test fun filesAreAddedRetriedAndRemoved() {
        var enabled by mutableStateOf(true)
        rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { Section(files, enabled) } }
        listOf("camera", "library", "files", "site_audit").forEach { rule.onNodeWithTag("taskFiles.add.$it").performScrollTo().performClick() }
        rule.onNodeWithTag("taskFiles.file.0.name", useUnmergedTree = true).assertTextEquals("Image 1")
        rule.onNodeWithTag("taskFiles.file.2.error").performScrollTo().assertTextEquals("Photo.jpg didn’t upload")
        rule.onNodeWithTag("taskFiles.file.2.retry").performClick()
        rule.onNodeWithTag("taskFiles.file.0.remove").performScrollTo().performClick()
        rule.onNodeWithTag("taskFiles.audit.remove").performScrollTo().performClick()
        assertEquals(listOf("add camera", "add library", "add files", "add site_audit", "retry c", "remove a", "remove audit"), events)
        enabled = false
        rule.onNodeWithTag("taskFiles.add.camera").assertIsNotEnabled()
        rule.onNodeWithTag("taskFiles.file.0.remove").assertIsNotEnabled()
    }

    /** A photo on its way from the camera or the phone is said; another can be added meanwhile. */
    @Test fun aFileOnItsWayIsSaid() {
        var coming by mutableStateOf(true)
        rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { Section(files.copy(coming = coming)) } }
        rule.onNodeWithTag("taskFiles.coming").performScrollTo().assertTextEquals("Preparing\u2026")
        rule.onNodeWithTag("taskFiles.add.camera").performScrollTo().assertIsEnabled()
        // Nothing is added while files go up, so a file that failed waits for this one.
        rule.onNodeWithTag("taskFiles.file.2.retry").performScrollTo().assertIsNotEnabled()
        // Known issue #1131: one out of the cloud may never come, so the form can go on without it.
        rule.onNodeWithTag("taskFiles.coming.stop").performScrollTo().performClick()
        assertEquals(listOf("stop"), events)
        coming = false
        rule.onNodeWithTag("taskFiles.coming").assertDoesNotExist()
        rule.onNodeWithTag("taskFiles.file.2.retry").performScrollTo().assertIsEnabled()
    }

    private val draft = TaskDraft(title = "Replace fuse board", locationId = "J1", operativeIds = listOf("op1"), dueDayKey = "2026-12-12", items = listOf(TaskDraftItem("i1", "Isolate supply")))
    private fun form(busy: Boolean) = TaskFormUi(
        editingId = "T1", draft = draft, opened = draft, jobLine = "P-104 High Street", managers = emptyList(), operatives = listOf(PersonChoice("op1", "Olu Ade")), priorities = listOf("Normal" to "Normal"),
        statuses = listOf("To Do"), limits = emptyMap(), copy = mapOf("cancel" to "Cancel", "save" to "Save changes", "titleEdit" to "Edit task", "statusLabel" to "Status"), dueText = "12 Dec", busy = busy,
    )

    /** While files go up, and while the task is then saved, the form can be left, not saved again. */
    @Test fun theFormShowsThemAndCanBeLeftWhileTheyGoUp() {
        var uploading by mutableStateOf(true)
        rule.setContent { TaskFormContent(form(busy = true), { events += "cancel" }, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}, uploading = uploading, attachments = { Section(files, enabled = false) }) }
        rule.onNodeWithTag("taskForm.save").assertIsNotEnabled()
        rule.onNodeWithTag("taskForm.cancel").assertIsEnabled().performClick()
        assertEquals(listOf("cancel"), events)
        uploading = false
        rule.onNodeWithTag("taskForm.save").assertIsNotEnabled()
        rule.onNodeWithTag("taskForm.cancel").assertIsEnabled()
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskFiles"))
        rule.onNodeWithTag("taskFiles.add.camera").assertIsNotEnabled()
    }

    /** While it saves nothing can be typed or picked: the page closes once it is saved, and that would never have been sent. */
    @Test fun nothingCanBeTypedOrPickedWhileItSaves() {
        var busy by mutableStateOf(true)
        rule.setContent { TaskFormContent(form(busy), {}, {}, { events += "change" }, { _, _ -> events += "person" }, { events += "add" }, { _, _ -> events += "item" }, { events += "remove" }, {}) }
        val held = listOf(
            "taskForm.name", "taskForm.details", "taskForm.people.open", "taskForm.picked.operative.0.remove", "taskForm.priority.Normal",
            "taskForm.item.0", "taskForm.item.0.tick", "taskForm.item.0.remove", "taskForm.addItem", "taskForm.status.To Do",
        )
        fun reach(tag: String) = rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
        held.forEach { reach(it).assertIsNotEnabled() }
        reach("taskForm.due").performClick()
        rule.onNodeWithTag("taskForm.due.picker").assertDoesNotExist()
        busy = false
        held.forEach { reach(it).assertIsEnabled() }
        assertEquals(emptyList<String>(), events)
    }

    /** The complete step's notes as well: off while its photos go up, with the words still there, and open again after a failed save. */
    @Test fun theNotesAreOffWhileTheStepIsSaved() {
        val step = TaskCompleteStep(total = 0, done = 0, remaining = 0, completeEnabled = true, saveProgressEnabled = true, hint = null, showChecklist = false)
        var busy by mutableStateOf(true)
        rule.setContent {
            TaskCompleteContent(TaskCompleteUi("T1", true, emptyList(), emptyList(), "Gate fixed", step, mapOf("title" to "Complete task", "notesLabel" to "Notes"), null, busy = busy), {}, {}, {}, {}, {}, uploading = busy)
        }
        rule.onNodeWithTag("taskComplete.notes").assertIsNotEnabled().assertTextEquals("Gate fixed")
        busy = false
        rule.onNodeWithTag("taskComplete.notes").assertIsEnabled().assertTextEquals("Gate fixed")
    }

    @Test fun theCompleteStepOffersProofOfWork() {
        val step = TaskCompleteStep(total = 1, done = 1, remaining = 0, completeEnabled = true, saveProgressEnabled = true, hint = null, showChecklist = true)
        val ui = TaskCompleteUi("T1", true, draft.items, listOf("i1"), "", step, mapOf("title" to "Complete task", "notesLabel" to "Notes", "saveProgress" to "Save progress", "confirm" to "Complete task"), null)
        rule.setContent { TaskCompleteContent(ui, {}, {}, {}, {}, { events += "complete" }, proof = { Section(files.copy(title = "Proof of work", sources = files.sources.dropLast(1), files = emptyList(), audit = null)) }) }
        rule.onNodeWithTag("taskComplete.page").performScrollToNode(hasTestTag("taskFiles"))
        rule.onNodeWithTag("taskFiles.add.site_audit").assertDoesNotExist()
        rule.onNodeWithTag("taskFiles.add.camera").performScrollTo().performClick()
        rule.onNodeWithTag("taskComplete.confirm").performClick()
        assertEquals(listOf("add camera", "complete"), events)
    }

    @Test fun aTasksFilesStayUsableOnEveryPhone() {
        rule.showUnderEachCondition(content = { Column(Modifier.verticalScroll(rememberScrollState())) { Section(files) } }) {
            listOf("taskFiles.add.camera", "taskFiles.add.library", "taskFiles.add.files", "taskFiles.add.site_audit", "taskFiles.file.2.retry").forEach { tag ->
                rule.onNodeWithTag(tag).performScrollTo().assertUsable()
                rule.assertTextsNotCut(tag)
            }
            listOf("taskFiles.file.0.remove", "taskFiles.file.1.remove", "taskFiles.audit.remove").forEach { rule.onNodeWithTag(it).performScrollTo().assertUsable() }
        }
    }
}
