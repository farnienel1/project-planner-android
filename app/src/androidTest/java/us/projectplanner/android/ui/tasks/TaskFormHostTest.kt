package us.projectplanner.android.ui.tasks

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskDraft
import us.projectplanner.android.data.TaskEditing
import us.projectplanner.android.data.TaskProof
import us.projectplanner.android.data.TaskSave
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.files.rememberFilledForm
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes

/**
 * Edit task wired to its controller ([TaskFormHost]): a box tapped and saved, and Delete task asked and confirmed. The rulebook's
 * answers are those of `tasks-controller-canned.json` (JVM tests) for a task nobody is on; the writes are a fake [TaskEditing].
 */
@RunWith(AndroidJUnit4::class)
class TaskFormHostTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val answers = Json.parseToJsonElement(
        """[
        {"function":"TASK_COPY","args":[],"answer":{
          "form":{"titleEdit":"Edit task","save":"Save changes","cancel":"Cancel","titleLabel":"Task","titlePlaceholder":"What needs doing? e.g. Replace fuse board",
            "descriptionLabel":"Details","descriptionPlaceholder":"Anything the team needs to know first","locationLabel":"Project or small works",
            "assigneesLabel":"Assign to","dueDateLabel":"Due date","priorityLabel":"Priority","checklistLabel":"Checklist",
            "checklistEditHelper":"Ticked items stay ticked when you save. Untick one here if the work needs redoing.","statusLabel":"Status",
            "statusCompletedHint":"To complete a task, use Complete so the checklist and proof of work are captured.","unsavedTitle":"Discard changes?",
            "unsavedBody":"Your changes to this task haven’t been saved.","discard":"Discard","keepEditing":"Keep editing"},
          "detail":{"delete":"Delete task"},
          "delete":{"title":"Delete {title}?","body":"This removes the task and its checklist for everyone on iOS and web. Its files are kept for recovery for 30 days.","confirm":"Delete"},
          "toasts":{"saved":"Changes saved","deleted":"Task deleted"}}},
        {"function":"TASK_FIELD_LIMITS","args":[],"answer":{"titleMax":120,"descriptionMax":2000,"checklistMaxItems":30,"itemMax":120,"completionNotesMax":2000}},
        {"function":"TASK_EDIT_STATUS_OPTIONS","args":[],"answer":["To Do","In Progress"]},
        {"function":"TASK_PRIORITY_OPTIONS","args":[],"answer":[{"token":"Low"},{"token":"Normal"},{"token":"High"},{"token":"Urgent"}]},
        {"function":"taskPriorityLabel","args":["Low"],"answer":"Low"},
        {"function":"taskPriorityLabel","args":["Normal"],"answer":"Normal"},
        {"function":"taskPriorityLabel","args":["High"],"answer":"High"},
        {"function":"taskPriorityLabel","args":["Urgent"],"answer":"Urgent"},
        {"function":"taskAssigneeCandidates","args":[{"managers":[],"operatives":[],"roster":[]}],"answer":{"managerIds":[],"operativeIds":[],"goneIds":[]}},
        {"function":"taskItemTicked","args":[{"completedItemIds":[]},"i1"],"answer":false},
        {"function":"taskItemTicked","args":[{"completedItemIds":[]},"i2"],"answer":false},
        {"function":"taskItemTicked","args":[{"completedItemIds":["i1"]},"i1"],"answer":true},
        {"function":"taskItemTicked","args":[{"completedItemIds":["i1"]},"i2"],"answer":false},
        {"function":"taskToggleChecklistItem","args":[[],"i1"],"answer":["i1"]},
        {"function":"taskCopyText","args":["Delete {title}?",{"title":"Fix gate"}],"answer":"Delete Fix gate?"}
        ]""",
    ).jsonArray.map { it.jsonObject }

    private inner class Canned : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answers.firstOrNull { it.getValue("function").jsonPrimitive.content == function && it["args"] == args }
                ?.let { RuleAnswer.Value(it.getValue("answer")) } ?: RuleAnswer.NoAnswer("not canned: $function $args")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, memo = false) }
    }

    private class Saves : TaskEditing {
        override val connection: StateFlow<Boolean> = MutableStateFlow(true)
        val updated = mutableListOf<TaskDraft>()
        val deleted = mutableListOf<String>()
        override suspend fun blocked(): TaskSave? = null
        override suspend fun create(session: Session, draft: TaskDraft): TaskSave = TaskSave.RulesUnavailable
        override suspend fun update(session: Session, opened: JsonObject, draft: TaskDraft): TaskSave { updated += draft; return TaskSave.Saved }
        override suspend fun act(session: Session, opened: JsonObject, action: String, isAssignee: Boolean): TaskSave = TaskSave.RulesUnavailable
        override suspend fun complete(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave = TaskSave.RulesUnavailable
        override suspend fun saveProgress(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave = TaskSave.RulesUnavailable
        override suspend fun delete(session: Session, taskId: String): TaskSave { deleted += taskId; return TaskSave.Saved }
    }

    private val task = Json.parseToJsonElement(
        """{"id":"T1","projectId":"J1","title":"Fix gate","details":"","status":"To Do","priority":"High",
           "items":[{"id":"i1","title":"Isolate supply"},{"id":"i2","title":"Fit new gate"}],"completedItemIds":[]}""",
    ).jsonObject
    private val board = TaskBoardState.Ready(
        visible = listOf(task), mineIds = emptySet(), role = JsonObject(emptyMap()), access = mapOf("canDelete" to true), defaultScope = "everyone",
        scopes = emptyList(), tabLabels = emptyList(), tabKeys = emptyMap(), words = emptyMap(), people = emptyMap(), jobs = emptyMap(),
        nowMs = 0L, fromCache = false, failedSources = 0,
    )
    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    /** Edit, then Cancel: the task's page is where it was left (here something opened on it), as from under the iPhone's sheet. */
    @Test fun theTasksPageComesBackAsItWasLeft() {
        val c = TaskEditController(Canned(), Saves(), MainScope(), session)
        rule.setContent {
            TaskPageHost(c, hero = null, rememberFilledForm { c.filled() }) {
                var opened by rememberSaveable { mutableStateOf(false) }
                Text(if (opened) "Opened" else "Closed", Modifier.testTag("page").clickable { opened = true })
            }
        }
        rule.onNodeWithTag("page").performClick()
        rule.runOnIdle { c.openEdit(board, task) }
        rule.onNodeWithTag("taskForm.page").assertIsDisplayed()
        rule.onNodeWithTag("page").assertDoesNotExist()
        rule.runOnIdle { c.cancelForm() }
        rule.onNodeWithTag("page").assertTextEquals("Opened")
    }

    private lateinit var nav: Navigator

    /** The task's page, open over the tabs with Edit on it, [typed] as its new title (null: nothing changed). */
    private fun editing(typed: String?): TaskEditController {
        val c = TaskEditController(Canned(), Saves(), MainScope(), session)
        rule.setContent {
            PageHost(
                selectTab = {},
                tabs = { LocalNavigator.current.let { SideEffect { nav = it } }; Text("Tabs", Modifier.testTag("tabs")) },
                page = { if (it.route == Routes.TASK) TaskPageHost(c, hero = null, rememberFilledForm { c.filled() }) { Text("The task", Modifier.testTag("page")) } else Text("Pushed page", Modifier.testTag("pushed")) },
            )
        }
        rule.runOnIdle { nav.open(Routes.TASK, "id" to "T1") }
        rule.runOnIdle { c.openEdit(board, task) }
        rule.waitForIdle()
        if (typed != null) rule.runOnIdle { c.change(c.form.value!!.draft.copy(title = typed)) }
        rule.waitForIdle()
        return c
    }

    /** Known issue #1552: a tapped notice closed a half-typed task without a word, though Cancel asks "Discard changes?". */
    @Test fun aTappedNoticeOpensOnTopOfAHalfTypedTask() {
        val c = editing("Fix the back gate")
        rule.runOnIdle { nav.openPush(Page(Routes.WARNINGS)) }
        rule.onNodeWithTag("pushed").assertIsDisplayed()
        rule.runOnIdle { nav.back() }
        rule.onNodeWithTag("taskForm.page").assertIsDisplayed()
        rule.runOnIdle { assertEquals("Fix the back gate", c.form.value!!.draft.title) }
        // Leaving for a tab asks, and Discard throws it away.
        rule.runOnIdle { nav.showTab("Home") }
        rule.onNodeWithTag("mainTab.discard.confirm").performClick()
        rule.onNodeWithTag("tabs").assertIsDisplayed()
        rule.runOnIdle { assertNull(c.form.value) }
    }

    /**
     * Known issue #1552: Android closed the app over the form. Until the task is read again the page has it only as text, and a
     * notice tapped meanwhile closed the page with it.
     */
    @Test fun aTappedNoticeLeavesAFormThatIsNotOpenAgainYet() {
        lateinit var c: TaskEditController
        val restore = StateRestorationTester(rule)
        restore.setContent {
            PageHost(
                selectTab = {},
                tabs = { LocalNavigator.current.let { SideEffect { nav = it } } },
                page = {
                    LocalNavigator.current.let { SideEffect { nav = it } }
                    if (it.route == Routes.TASK) {
                        // Gone with the app, as the page's view model is.
                        val mine = remember { TaskEditController(Canned(), Saves(), MainScope(), session) }
                        SideEffect { c = mine }
                        TaskPageHost(mine, hero = null, rememberFilledForm { mine.filled() }) { Text("The task", Modifier.testTag("page")) }
                    } else Text("Pushed page", Modifier.testTag("pushed"))
                },
            )
        }
        rule.runOnIdle { nav.open(Routes.TASK, "id" to "T1") }
        rule.runOnIdle { c.openEdit(board, task) }
        rule.waitForIdle()
        rule.runOnIdle { c.change(c.form.value!!.draft.copy(title = "Fix the back gate")) }
        rule.waitForIdle()
        restore.emulateSavedInstanceStateRestore()
        rule.runOnIdle { assertNull("another controller, its form not open", c.form.value) }
        rule.onNodeWithTag("page").assertIsDisplayed()
        rule.runOnIdle { nav.openPush(Page(Routes.WARNINGS)) }
        rule.onNodeWithTag("pushed").assertIsDisplayed()
        rule.runOnIdle { nav.back() }
        rule.onNodeWithTag("page").assertIsDisplayed()
    }

    /** A form with nothing changed is closed by the notice, as Cancel closes it: without a question. */
    @Test fun aTappedNoticeClosesAnUntouchedForm() {
        editing(typed = null)
        rule.runOnIdle { nav.openPush(Page(Routes.WARNINGS)) }
        rule.onNodeWithTag("pushed").assertIsDisplayed()
        rule.runOnIdle { nav.back() }
        rule.onNodeWithTag("tabs").assertIsDisplayed()
    }

    @Test fun aBoxIsTickedAndSavedAndDeleteTaskAsksFirst() {
        val saves = Saves()
        val c = TaskEditController(Canned(), saves, MainScope(), session)
        rule.setContent {
            val ui by c.form.collectAsState()
            ui?.let { TaskFormHost(c, it) }
        }
        fun open() {
            rule.runOnIdle { c.openEdit(board, task) }
            rule.waitForIdle()
        }
        fun reach(tag: String) = rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag(tag))

        open()
        reach("taskForm.item.0.tick")
        rule.onNodeWithTag("taskForm.item.0.tick").assertIsOff().performClick()
        rule.onNodeWithTag("taskForm.item.0.tick").assertIsOn()
        rule.onNodeWithTag("taskForm.item.1.tick").assertIsOff()
        rule.onNodeWithTag("taskForm.save").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(listOf("i1"), saves.updated.single().ticks)
            assertNull("the form closed", c.form.value)
        }

        open()
        reach("taskForm.delete")
        rule.onNodeWithTag("taskForm.delete").performClick()
        rule.onNodeWithTag("task.deleteConfirm.title").assertTextEquals("Delete Fix gate?")
        rule.onNodeWithTag("task.deleteConfirm.cancel").performClick()
        rule.onNodeWithTag("task.deleteConfirm.title").assertDoesNotExist()
        rule.runOnIdle { assertTrue("asked, not deleted", saves.deleted.isEmpty()) }
        rule.onNodeWithTag("taskForm.delete").performClick()
        rule.onNodeWithTag("task.deleteConfirm.delete").performClick()
        rule.runOnIdle {
            assertEquals(listOf("T1"), saves.deleted)
            assertNull("the form went with its task", c.form.value)
        }
    }
}
