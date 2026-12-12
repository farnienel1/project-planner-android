package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Known issue #123: [filterTasks] and [taskFilterMatchCounts] read a `filterTasks` answer with one reader
 * ([tasksKeptByFilterAnswer]), so a filter choice's count is always the number of tasks that filter then shows, and both
 * have no answer when any answered row has no text `id`. The engine is canned (it gives back [answer] for every call):
 * the real rule is checked on the emulator (`TaskFilterRulesTest`).
 */
class TaskFilterAnswerReaderTest {
    private class Canned(private val answer: JsonElement?) : RulebookEngine {
        val asked = mutableListOf<RuleCall>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map {
            asked += it
            if (answer != null) RuleAnswer.Value(answer) else RuleAnswer.NoAnswer("canned")
        }
    }

    private fun task(id: String?, title: String) =
        JsonObject(listOfNotNull(id?.let { "id" to JsonPrimitive(it) }, "title" to JsonPrimitive(title)).toMap())

    private fun rows(vararg ids: String?) = JsonArray(ids.map { id -> JsonObject(id?.let { mapOf("id" to JsonPrimitive(it)) } ?: emptyMap()) })

    private val tasks = listOf(task("t1", "A"), task("t2", "B"), task("t3", "C"))
    private val context = JsonObject(mapOf("timeZone" to JsonPrimitive("Europe/London")))
    private val sets = listOf(TaskFilterSet(assigneeKey = "p:al"), TaskFilterSet(due = "week"))

    /** The list and every count read one canned answer the same way: the count is the list's size. */
    private suspend fun agree(answer: JsonElement, tasks: List<JsonObject>, expected: List<String?>?) {
        val list = Canned(answer).filterTasks(tasks, TaskFilterSet(assigneeKey = "p:al").json(), context)
        val counts = Canned(answer).taskFilterMatchCounts(tasks, sets, context)
        assertEquals(expected, list?.map { (it["title"] as JsonPrimitive).content })
        assertEquals(expected?.let { e -> List(sets.size) { e.size } }, counts)
    }

    @Test fun theCountIsWhatTheFilterThenShows() = runBlocking<Unit> {
        agree(rows("t3", "t1"), tasks, listOf("A", "C")) // in the tasks' order, as the list shows them
        agree(rows(), tasks, emptyList())
        // An id the rulebook gives back that is not one of the tasks keeps nothing (before, the count said 1).
        agree(rows("gone"), tasks, emptyList())
    }

    /** Two tasks with one id: the list shows both, and now the count says 2 (before, the rulebook's 1 row). */
    @Test fun twoTasksSharingAnIdCountAsTheListShowsThem() = runBlocking<Unit> {
        val twins = listOf(task("t1", "A"), task("t1", "A again"), task("t2", "B"))
        agree(rows("t1"), twins, listOf("A", "A again"))
    }

    /** A row without a text id is no answer for the list and, now, for the counts too (before, the count still showed). */
    @Test fun aRowWithoutATextIdIsNoAnswerForBoth() = runBlocking<Unit> {
        agree(rows("t1", null), tasks, null)
        agree(JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive(1))))), tasks, null)
        agree(JsonArray(listOf(JsonPrimitive("t1"))), tasks, null)
        agree(JsonObject(emptyMap()), tasks, null)
        agree(JsonNull, tasks, null)
    }

    @Test fun noAnswerIsNoListAndNoCounts() = runBlocking<Unit> {
        assertNull(Canned(null).filterTasks(tasks, TaskFilterSet().json(), context))
        assertNull(Canned(null).taskFilterMatchCounts(tasks, sets, context))
    }

    @Test fun theReaderAloneKeepsTheTasksWhoseIdsWereAnswered() {
        assertEquals(listOf(tasks[1]), tasksKeptByFilterAnswer(tasks, rows("t2")))
        assertNull(tasksKeptByFilterAnswer(tasks, null))
        assertNull(tasksKeptByFilterAnswer(tasks, rows("t2", null)))
        // A task without an id is never kept, as before.
        assertEquals(emptyList<JsonObject>(), tasksKeptByFilterAnswer(listOf(task(null, "X")), rows("t2")))
    }

    /** The counts send the same JSON per filter set as the list does for that set: task rows, the set, the context. */
    @Test fun theCountsAskWhatTheListAsks() = runBlocking<Unit> {
        val list = Canned(rows("t1")).also { it.filterTasks(tasks, sets[1].json(), context) }
        val counts = Canned(rows("t1")).also { it.taskFilterMatchCounts(tasks, sets, context) }
        assertEquals(list.asked.single(), counts.asked[1])
        assertEquals(2, counts.asked.size)
    }

    /** Many filter sets go in trips sized by the rows every call carries, each call still with every row. */
    @Test fun manyFilterSetsGoInTrips() = runBlocking<Unit> {
        val trips = mutableListOf<Int>()
        val engine = object : RulebookEngine {
            override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
            override suspend fun start() = Unit
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
                trips += calls.size
                return calls.map { RuleAnswer.Value(rows("t1")) }
            }
        }
        val many = List(300) { TaskFilterSet(assigneeKey = "p:$it") }
        assertEquals(List(300) { 1 }, engine.taskFilterMatchCounts(tasks, many, context))
        assertEquals(listOf(250, 50), trips)
    }
}
