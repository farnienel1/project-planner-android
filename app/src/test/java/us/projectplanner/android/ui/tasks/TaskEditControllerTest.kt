package us.projectplanner.android.ui.tasks

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskDraft
import us.projectplanner.android.data.TaskEditing
import us.projectplanner.android.data.TaskSave
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The task pages' controller (parity A42). The words, people, priorities, limits and the complete step are the
 * rulebook's (`tasks-controller-canned.json`, produced with node from the packed `canonical-business.js` 1.124.0); the
 * writes are a fake [TaskEditing] answering each outcome, so these tests check only what the pages show and when they
 * close. The writes themselves are `TaskEditorTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TaskEditControllerTest {
    private val canned: JsonObject = Json.parseToJsonElement(javaClass.getResource("/tasks-controller-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject

    private class Canned(private val calls: List<JsonObject>) : RulebookEngine {
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function $args")
            }
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private class FakeEditing : TaskEditing {
        override val connection: StateFlow<Boolean> = MutableStateFlow(true)
        val answers = ArrayDeque<TaskSave>()
        val created = mutableListOf<TaskDraft>()
        val updated = mutableListOf<Pair<String, TaskDraft>>()
        val acted = mutableListOf<String>()
        val completed = mutableListOf<Pair<List<String>, String>>()
        val deleted = mutableListOf<String>()
        override suspend fun blocked(): TaskSave? = null
        override suspend fun create(session: Session, draft: TaskDraft): TaskSave { created += draft; return answers.removeFirst() }
        override suspend fun update(session: Session, taskId: String, draft: TaskDraft): TaskSave { updated += taskId to draft; return answers.removeFirst() }
        override suspend fun act(session: Session, taskId: String, action: String, isAssignee: Boolean): TaskSave { acted += action; return answers.removeFirst() }
        override suspend fun complete(session: Session, taskId: String, ticks: List<String>, notes: String, isAssignee: Boolean): TaskSave {
            completed += ticks to notes
            return answers.removeFirst()
        }
        override suspend fun saveProgress(session: Session, taskId: String, ticks: List<String>, notes: String, isAssignee: Boolean): TaskSave {
            completed += ticks to notes
            return answers.removeFirst()
        }
        override suspend fun delete(session: Session, taskId: String): TaskSave { deleted += taskId; return answers.removeFirst() }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun engine() = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject })

    private fun rows(name: String) = refs[name]!!.jsonArray.map { it.jsonObject }

    private val task: JsonObject = Json.parseToJsonElement(
        """{"id":"T1","projectId":"J1","title":"Fix gate","details":"","status":"To Do","priority":"High",
           "assignedOperativeId":"op1","assignedOperativeIds":["op1"],"assignedManagerIds":[],"dueDayKey":"2026-12-12",
           "items":[{"id":"i1","title":"Isolate supply"},{"id":"i2","title":"Fit new gate"}],"completedItemIds":[]}""",
    ).jsonObject

    private fun board(role: String = "adminRole", mine: Set<String> = emptySet()) = TaskBoardState.Ready(
        visible = listOf(task),
        mineIds = mine,
        role = refs[role]!!.jsonObject,
        access = emptyMap(),
        defaultScope = "everyone",
        scopes = emptyList(),
        tabLabels = emptyList(),
        tabKeys = emptyMap(),
        words = emptyMap(),
        people = emptyMap(),
        jobs = mapOf("J1" to JsonObject(mapOf("jobNumber" to JsonPrimitive("P-104"), "siteName" to JsonPrimitive("High Street")))),
        nowMs = 0L,
        fromCache = false,
        failedSources = 0,
        roster = rows("roster"),
        managerRows = rows("managers"),
        operativeRows = rows("operatives"),
    )

    @Test fun newTaskOpensOnTheJobWithTheRulebooksPeopleAndWords() = runTest {
        val engine = engine()
        val c = TaskEditController(engine, FakeEditing(), this, session)
        c.openNew(board(), "J1")
        advanceUntilIdle()
        val ui = c.form.value!!
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        assertNull(ui.editingId)
        assertEquals("J1", ui.draft.locationId)
        assertEquals("Normal", ui.draft.priority)
        assertEquals("P-104 · High Street", ui.jobLine)
        assertEquals("New task", ui.copy["titleNew"])
        // `taskAssigneeCandidates`: the inactive operative is not offered.
        assertEquals(listOf(PersonChoice("m1", "Max Field")), ui.managers)
        assertEquals(listOf(PersonChoice("op1", "Olu Ade")), ui.operatives)
        assertEquals(listOf("Low", "Normal", "High", "Urgent"), ui.priorities.map { it.first })
        assertTrue("New task has no status", ui.statuses.isEmpty())
    }

    @Test fun savingWithErrorsKeepsThePageAndShowsThem() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session)
        c.openNew(board(), "J1")
        advanceUntilIdle()
        editing.answers += TaskSave.Invalid(mapOf("title" to "Add a task name."))
        c.saveForm()
        advanceUntilIdle()
        assertEquals(mapOf("title" to "Add a task name."), c.form.value!!.errors)
        c.change(c.form.value!!.draft.copy(title = "Fix gate"))
        c.togglePerson(manager = false, id = "op1")
        c.pickDue("2026-12-12")
        advanceUntilIdle()
        assertEquals("12 Dec", c.form.value!!.dueText)
        editing.answers += TaskSave.Saved
        c.saveForm()
        advanceUntilIdle()
        assertNull("the page closes once saved", c.form.value)
        assertEquals("Task created", c.toast.value)
        assertEquals(listOf("op1"), editing.created.last().operativeIds)
        assertEquals("2026-12-12", editing.created.last().dueDayKey)
    }

    @Test fun cancelAsksFirstOnlyWhenSomethingChanged() = runTest {
        val c = TaskEditController(engine(), FakeEditing(), this, session)
        c.openNew(board(), "J1")
        advanceUntilIdle()
        c.cancelForm()
        assertNull(c.form.value)
        c.openNew(board(), "J1")
        advanceUntilIdle()
        c.change(c.form.value!!.draft.copy(title = "x"))
        c.cancelForm()
        assertTrue(c.form.value!!.confirmDiscard)
        c.keepEditing()
        assertFalse(c.form.value!!.confirmDiscard)
        c.cancelForm()
        c.discard()
        assertNull(c.form.value)
    }

    @Test fun editOpensFilledWithTheStatusOptions() = runTest {
        val c = TaskEditController(engine(), FakeEditing(), this, session)
        c.openEdit(board(), task)
        advanceUntilIdle()
        val ui = c.form.value!!
        assertEquals("T1", ui.editingId)
        assertEquals("Fix gate", ui.draft.title)
        assertEquals(listOf("op1"), ui.draft.operativeIds)
        assertEquals(listOf("To Do", "In Progress"), ui.statuses)
        assertEquals("12 Dec", ui.dueText)
        assertEquals(2, ui.draft.items.size)
    }

    @Test fun theCompleteStepFollowsTheRulebook() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session)
        c.openComplete(task, isAssignee = true)
        advanceUntilIdle()
        assertFalse(c.complete.value!!.step.completeEnabled)
        assertEquals("Tick 2 more to complete", c.complete.value!!.step.hint)
        c.toggleTick("i1")
        advanceUntilIdle()
        c.toggleTick("i2")
        advanceUntilIdle()
        assertTrue(c.complete.value!!.step.completeEnabled)
        c.changeNotes("All done")
        editing.answers += TaskSave.Saved
        c.completeTask()
        advanceUntilIdle()
        assertNull(c.complete.value)
        assertEquals(listOf("i1", "i2") to "All done", editing.completed.single())
        assertEquals("Task completed", c.toast.value)
    }

    @Test fun theButtonsFollowTaskAccessAndTaskActions() = runTest {
        val engine = engine()
        val admin = TaskEditController.actionsFor(engine, board(), task, blocked = null)!!
        assertEquals(listOf("start", "complete"), admin.actions.map { it.first })
        assertEquals("start", admin.primary)
        assertTrue(admin.canEdit && admin.canDelete)
        // An operative not on the task may not act, edit or delete it.
        val stranger = TaskEditController.actionsFor(engine, board("operativeRole"), task, blocked = null)!!
        assertTrue(stranger.actions.isEmpty())
        assertFalse(stranger.canEdit || stranger.canDelete)
        // On the task, they may act on it.
        val assignee = TaskEditController.actionsFor(engine, board("operativeRole", mine = setOf("T1")), task, blocked = "Offline")!!
        assertEquals(listOf("start", "complete"), assignee.actions.map { it.first })
        assertEquals("Offline", assignee.blocked)
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
    }

    @Test fun deleteAsksInTheRulebooksWordsAndClosesThePage() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session)
        c.askDelete("T1", "Fix gate")
        advanceUntilIdle()
        assertEquals("Delete Fix gate?", c.deleteConfirm.value!!.title)
        editing.answers += TaskSave.Failed("Only an admin can delete a task.")
        c.delete("T1")
        advanceUntilIdle()
        assertEquals(TaskAlert.Failed("Only an admin can delete a task."), c.alert.value)
        assertFalse(c.deleted.value)
        c.dismissAlert()
        editing.answers += TaskSave.Saved
        c.delete("T1")
        advanceUntilIdle()
        assertTrue(c.deleted.value)
        assertEquals("Task deleted", c.toast.value)
    }

    @Test fun startAndReopenWriteAtOnce() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session)
        editing.answers += TaskSave.Saved
        c.act("T1", "start", isAssignee = false)
        advanceUntilIdle()
        assertEquals(listOf("start"), editing.acted)
        assertEquals("Task started", c.toast.value)
        editing.answers += TaskSave.RulesUnavailable
        c.act("T1", "reopen", isAssignee = false)
        advanceUntilIdle()
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
    }
}
