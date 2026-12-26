package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The task write wrappers (TaskWriteRules.kt, parity A42) answer from the real packed rulebook: RULEBOOK §23 / §34
 * (`taskFields`, `taskWriteFields`, `taskStatusChangeFields`, `taskActions`, `taskEditStatus`, `taskChecklistAfterEdit`,
 * `taskToggleChecklistItem`, `taskCompleteStep`, `taskFormErrors`, `taskAssigneeCandidates`, `TASK_COPY`). Each
 * expected value is what the packed `canonical-business.js` 1.125.0 answered under node.
 */
@RunWith(AndroidJUnit4::class)
class TaskWriteRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun aNewTasksFieldsAndItsWrite() = runTest {
        val fields = engine.taskFields(obj(
            """{"id":"T1","projectId":"J1","title":"Fix gate","details":"","status":"To Do","priority":"High",
               "assignedManagerIds":[],"assignedOperativeIds":["op1"],"assignedManagerId":null,"assignedOperativeId":"op1",
               "dueDate":"DUE","items":[{"id":"I1","title":"Isolate supply","description":""}],"completedItemIds":[],
               "createdBy":"Site Lead","createdByUserId":"u1","createdAt":"NOW","organizationId":"org1"}""",
        ))!!
        val write = engine.taskWriteFields(null, fields) as JsonObject
        val set = write["set"] as JsonObject
        assertEquals(JsonPrimitive("DUE"), set["dueDate"])
        assertEquals(JsonPrimitive("NOW"), set["createdAt"])
        assertEquals(JsonPrimitive("Site Lead"), set["createdBy"])
        assertTrue("empty lists are not written", "assignedManagerIds" !in set)
    }

    @Test fun statusChangesAndActions() = runTest {
        val none = obj("""{"completedAt":null,"completedBy":null}""")
        assertEquals(
            obj("""{"status":"Completed","completedAt":"NOW","completedBy":"Site Lead"}"""),
            engine.taskStatusChangeFields(none, "Completed", "Site Lead", JsonPrimitive("NOW")),
        )
        val done = obj("""{"completedAt":{"seconds":5,"nanoseconds":0},"completedBy":"X"}""")
        val reopened = engine.taskStatusChangeFields(done, "In Progress", "Site Lead", JsonPrimitive("NOW"))!!
        assertEquals(JsonNull, reopened["completedAt"])
        assertEquals(TaskActions("start", listOf("start", "complete")), engine.taskActions("To Do"))
        assertEquals(TaskActions("reopen", listOf("reopen")), engine.taskActions("Completed"))
        assertEquals("In Progress", engine.taskActionStatus("reopen"))
        assertEquals(mapOf("start" to "Start", "complete" to "Complete", "reopen" to "Reopen"), engine.taskActionLabels())
        assertEquals("Completed", engine.taskEditStatus("Completed", "To Do"))
        assertEquals(listOf("To Do", "In Progress"), engine.taskEditStatusOptions())
        assertEquals("Normal", engine.taskDefaultPriority())
    }

    @Test fun theChecklistAndTheCompleteStep() = runTest {
        assertEquals(listOf("i1"), engine.taskToggleChecklistItem(emptyList(), "i1"))
        assertEquals(emptyList<String>(), engine.taskToggleChecklistItem(listOf("I1"), "i1"))
        assertEquals(listOf("i2"), engine.taskChecklistAfterEdit(listOf(obj("""{"id":"i2"}""")), listOf("i1", "i2")))
        val items = listOf(obj("""{"id":"i1","title":"Isolate supply"}"""), obj("""{"id":"i2","title":"Fit new gate"}"""))
        assertEquals(TaskCompleteStep(2, 1, 1, false, true, "Tick 1 more to complete", true), engine.taskCompleteStep(items, listOf("i1")))
        assertTrue(engine.taskCompleteStep(items, listOf("i1", "i2"))!!.completeEnabled)
    }

    @Test fun theFormsChecksAndLimits() = runTest {
        assertEquals(
            mapOf("title" to "Add a task name.", "assignees" to "Assign at least one person.", "dueDate" to "Pick a due date."),
            engine.taskFormErrors("", "J1", 0, null, 0),
        )
        assertEquals(emptyMap<String, String>(), engine.taskFormErrors("Fix gate", "J1", 1, "2026-12-20", 0))
        assertEquals(120, engine.taskFieldLimits()!!["titleMax"])
    }

    @Test fun thePickerOffersCurrentPeopleOnly() = runTest {
        val candidates = engine.taskAssigneeCandidates(
            managers = listOf(obj("""{"id":"m1","firstName":"Max","lastName":"Field","isActive":true}""")),
            operatives = listOf(
                obj("""{"id":"op1","firstName":"Olu","lastName":"Ade","isActive":true}"""),
                obj("""{"id":"op2","firstName":"Gone","lastName":"Person","isActive":false}"""),
            ),
            roster = listOf(
                obj("""{"id":"m1","firstName":"Max","surname":"Field","role":"manager","passwordSet":true,"isActive":true}"""),
                obj("""{"id":"op1","firstName":"Olu","surname":"Ade","role":"operative","passwordSet":true,"isActive":true}"""),
            ),
        )!!
        assertEquals(listOf("m1"), candidates.managerIds)
        assertEquals(listOf("op1"), candidates.operativeIds)
        assertFalse("op2" in candidates.operativeIds)
    }

    @Test fun theWordsAreTaskCopy() = runTest {
        assertEquals("Delete Fix gate?", engine.taskCopy("delete", "title", mapOf("title" to "Fix gate")))
        assertEquals("Task created", engine.taskCopyGroup("toasts")!!["created"])
        assertEquals("Only an admin can delete a task.", engine.taskCopy("errors", "deleteRefused"))
    }

    /** Every contract case of two people saving one task (1.174.0, P682, P246; web `twoPeopleSave.samples.ts`). */
    @Test fun whatEachPersonChangedStaysAsTheContractSays() = runTest {
        val cases = ruleCalls("taskEditFields")
        assertTrue("${cases.size}", cases.size >= 15)
        for (c in cases) {
            val (stored, opened, next) = listOf("stored", "opened", "next").map { c.getValue("input").jsonObject.getValue(it).jsonObject }
            val expected = c.getValue("expected").jsonObject
            val answer = engine.taskEditFields(stored, opened, next)!!
            assertEquals(c.getValue("name").jsonPrimitive.content, expected["fields"] to expected["message"], answer.fields to JsonPrimitive(answer.message))
            assertEquals(c.getValue("name").jsonPrimitive.content, expected.text("refusal"), answer.refusal)
        }
        assertEquals("a checklist changed meanwhile is refused (1.190.0, point 38)", engine.taskCopy("errors", "checklistChanged"), cases.firstNotNullOf { it.getValue("expected").jsonObject.text("refusal") })
        assertEquals("the message is TASK_COPY's", engine.taskCopy("toasts", "pdfReplaced"), cases.firstNotNullOf { it.getValue("expected").jsonObject.text("message") })
    }

    /** What the app sends: instants as stored Timestamps read. An unchanged due day is no change; a changed one and a completion come back as given. */
    @Test fun theInstantsAreComparedAndGivenBackAsStoredTimestampsRead() = runTest {
        fun at(seconds: Long) = obj("""{"seconds":$seconds,"nanoseconds":0}""")
        val task = obj("""{"id":"T1","title":"Fix gate","status":"To Do","priority":"High","assignedOperativeId":"op1","assignedOperativeIds":["op1"]}""")
        val opened = engine.taskFields(JsonObject(task + ("dueDate" to at(1_797_033_600))))!!
        val next = JsonObject(task + mapOf("dueDate" to at(1_797_033_600), "status" to JsonPrimitive("Completed"), "completedBy" to JsonPrimitive("Bo Lee"), "completedAt" to at(1_797_100_000)))
        val stored = JsonObject(opened + mapOf("dueDate" to at(1_797_724_800), "title" to JsonPrimitive("Fix rear gate")))
        val done = engine.taskEditFields(stored, opened, engine.taskFields(next)!!)!!
        assertEquals(obj("""{"status":"Completed","completedBy":"Bo Lee","completedAt":{"seconds":1797100000,"nanoseconds":0}}"""), done.fields)
        val write = engine.taskWriteFields(stored, done.fields) as JsonObject
        assertEquals(done.fields, write["set"])
        // Run again on what was just stored: nothing is left to write, which is how the app knows the first try landed.
        val again = engine.taskWriteFields(JsonObject(stored + done.fields), done.fields) as JsonObject
        assertEquals(obj("{}") to JsonArray(emptyList()), again["set"] to again["remove"])
        val moved = engine.taskEditFields(stored, opened, engine.taskFields(JsonObject(task + ("dueDate" to at(1_798_000_000))))!!)!!
        assertEquals(JsonObject(mapOf("dueDate" to at(1_798_000_000))), moved.fields)
    }

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.list(name: String) = getValue(name).jsonArray.map { it.jsonObject }

    /** Every contract case of the task notices (P239): who is told, the words and the row's id. */
    @Test fun whoIsToldOfATaskIsTheContracts() = runTest {
        val created = ruleCalls("taskCreatedNotices")
        val completed = ruleCalls("taskCompletedNotices")
        assertTrue(created.isNotEmpty() && completed.size >= 3)
        for (c in created) {
            val input = c.getValue("input").jsonObject
            val rows = engine.taskCreatedNotices(input.getValue("task").jsonObject, input.getValue("actor").jsonObject, input.list("roster"), input.list("operatives"), input.list("managers"))
            assertEquals(c.getValue("name").jsonPrimitive.content, c["expected"], JsonArray(rows!!))
        }
        for (c in completed) {
            val input = c.getValue("input").jsonObject
            // The app has one row for the person who completed it: their name is on it.
            val actor = (input["actorName"] ?: input.getValue("actor")).jsonObject
            val rows = engine.taskCompletedNotices(input.getValue("task").jsonObject, actor, input.list("roster"))
            assertEquals(c.getValue("name").jsonPrimitive.content, c["expected"], JsonArray(rows!!))
        }
    }

    /** Every contract case of the search box (1.169.0, P153), and the words around it. */
    @Test fun theSearchKeepsWhatTheContractDoes() = runTest {
        val cases = ruleCalls("taskSearch")
        assertTrue(cases.size >= 4)
        for (c in cases) {
            val (rows, query) = c.getValue("args").jsonArray
            assertEquals(c.getValue("name").jsonPrimitive.content, c["expected"], JsonArray(engine.taskSearch(rows.jsonArray.map { it.jsonObject }, query.jsonPrimitive.content)!!))
        }
        assertEquals("Search tasks, projects or people", engine.taskCopy("page", "searchPlaceholder"))
        assertEquals("Search tasks or people", engine.taskCopy("page", "searchPlaceholderLocation"))
        assertEquals(TaskEmptyWords("No tasks match \"gate\"", "Try a different word or clear the filters."), engine.taskNoMatchWords("gate"))
        assertEquals("New task", engine.taskCopy("page", "newTask"))
        assertEquals(
            mapOf(
                "active_mine" to TaskEmptyWords("Nothing assigned to you", "Tasks assigned to you will show here."),
                "active_everyone" to TaskEmptyWords("No active tasks", "Create a task to get work moving."),
                "overdue" to TaskEmptyWords("Nothing overdue", "Every active task is on time."),
                "completed" to TaskEmptyWords("No completed tasks yet", "Completed tasks show here with who finished them."),
            ),
            engine.taskEmptyWords(),
        )
    }
}
