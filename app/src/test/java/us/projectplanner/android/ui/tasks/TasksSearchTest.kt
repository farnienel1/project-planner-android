package us.projectplanner.android.ui.tasks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.JobTasksState
import us.projectplanner.android.data.LeaveApprovalsState
import us.projectplanner.android.data.LeaveDecision
import us.projectplanner.android.data.LeaveDecisionBasis
import us.projectplanner.android.data.LeaveDecisionKind
import us.projectplanner.android.data.LeaveDecisionResult
import us.projectplanner.android.data.LeaveDeciding
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskHubState
import us.projectplanner.android.data.TaskListFilters
import us.projectplanner.android.data.TaskSlice
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.rulebook.TaskWords
import us.projectplanner.android.ui.leave.LeaveDecisionsController
import javax.inject.Provider

/**
 * The search box from what is typed to what the list shows (RULEBOOK 1.169.0 §34, P153). The rulebook is a stand-in: its
 * `taskSearch` keeps a row whose title is what was typed. The real matching is checked on the emulator (`TaskWrappersTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TasksSearchTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private class StandIn : RulebookEngine {
        val asked = mutableListOf<String>()
        var searchAnswers = true
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            asked += c.function
            answer(c.function, c.args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("no stand-in for ${c.function}")
        }

        private fun words(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
        private fun answer(function: String, args: JsonArray): JsonElement? = when (function) {
            "parseTaskFilters", "TASK_NO_FILTERS" -> TaskFilterSet().json()
            "parseTaskSort" -> JsonPrimitive("overdue_first")
            "taskActiveFilterCount" -> JsonPrimitive(0)
            "taskTabCounts" -> JsonObject(mapOf("active" to JsonPrimitive(2), "completed" to JsonPrimitive(1)))
            "sortTasks" -> args[0]
            "taskFilterOptions" -> JsonObject(mapOf("projects" to JsonArray(emptyList()), "smallWorks" to JsonArray(emptyList()), "creators" to JsonArray(emptyList())))
            "TASK_PRIORITY_OPTIONS" -> JsonArray(listOf(words("token" to "High")))
            "taskPriorityLabel" -> args[0]
            "TASK_DUE_FILTERS" -> JsonArray(listOf(words("key" to "overdue", "label" to "Overdue")))
            "TASK_SORTS" -> JsonArray(listOf(words("key" to "overdue_first", "label" to "Overdue first")))
            "taskSortLabel" -> JsonPrimitive("Overdue first")
            "TASK_COPY" -> JsonObject(mapOf(
                "page" to words("searchPlaceholder" to "Search the hub", "searchPlaceholderLocation" to "Search the job", "newTask" to "New task"),
                "empty" to JsonObject(mapOf(
                    "search" to words("title" to "Nothing for {query}", "body" to "Try again."),
                    "active_mine" to words("title" to "Mine none", "body" to "Mine."), "active_everyone" to words("title" to "None active", "body" to "All."),
                    "overdue" to words("title" to "None late", "body" to "Late."), "completed" to words("title" to "None done", "body" to "Done."),
                )),
            ))
            "taskCopyText" -> JsonPrimitive(args[0].jsonPrimitive.content.replace("{query}", args[1].jsonObject["query"]!!.jsonPrimitive.content))
            "taskSearch" -> if (searchAnswers) JsonArray(args[0].jsonArray.filter { it.jsonObject["title"] == args[1] }) else null
            else -> null
        }
    }

    private object NoLeave : LeaveDeciding {
        override val connection = MutableStateFlow(true)
        override suspend fun blocked(): LeaveDecisionResult? = null
        override suspend fun basis(session: Session, org: OrganizationData): LeaveDecisionBasis? = null
        override suspend fun offers(basis: LeaveDecisionBasis, record: JsonObject): Answered<LeaveDecisionKind>? = null
        override suspend fun decide(session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision, seen: JsonObject?): LeaveDecisionResult = error("no leave here")
    }

    private object NothingKept : TaskFilterStore {
        override fun get(key: String): String? = null
        override fun set(key: String, value: String) = Unit
    }

    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
    private val tasks = listOf(obj("id" to "t1", "title" to "gate"), obj("id" to "t2", "title" to "skip"), obj("id" to "t3", "title" to "gate"))
    private val board = TaskBoardState.Ready(
        visible = tasks, mineIds = setOf("t2"), role = JsonObject(emptyMap()), access = emptyMap(), defaultScope = "everyone", scopes = emptyList(),
        tabLabels = listOf("active" to "Active", "completed" to "Completed"),
        tabKeys = mapOf("t1" to listOf("active"), "t2" to listOf("active"), "t3" to listOf("completed")),
        words = listOf("t1", "t2", "t3").associateWith { TaskWords("To do", "grey", "High", "amber", "Due today", null, "amber", false, 0, 0) },
        people = emptyMap(), jobs = emptyMap(), nowMs = 0L, fromCache = false, failedSources = 0,
    )
    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    @Test fun theHubListsWhatIsFoundAndForgetsItWhenThePageCloses() = runTest(UnconfinedTestDispatcher()) {
        val engine = StandIn()
        fun <T> never() = Provider<T> { error("only the app's own open makes these") }
        val model = TasksHubViewModel(NothingKept, never(), never(), never(), never())
        model.open(
            session, engine, { MutableStateFlow(TaskHubState.Ready(board, "everyone", TaskSlice(emptyMap(), emptyMap()), tasks)) },
            MutableStateFlow(LeaveApprovalsState.Loading),
            TaskEditController(engine, TaskEditControllerTest.FakeEditing(), backgroundScope, session, nowMs = { 0L }),
            LeaveDecisionsController(NoLeave, backgroundScope, session) { null },
        )
        backgroundScope.launch { model.ui.collect {} }
        fun shown() = model.ui.value as TasksHubUi.Ready
        assertEquals(listOf("t1", "t2"), shown().tasks.map { it.id })
        assertEquals("Search the hub", shown().search!!.placeholder)
        assertNull("the tab's own words while nothing is typed", shown().search!!.noMatch)

        engine.asked.clear()
        model.search("gate")
        assertEquals(listOf("t1"), shown().tasks.map { it.id })
        assertEquals("counted before the search", listOf(2, 1), shown().tabs.map { it.third })
        assertEquals("a letter typed asks for nothing but the search", setOf("TASK_COPY", "taskSearch", "taskCopyText"), engine.asked.toSet())
        model.chooseTab("completed")
        assertEquals("the words stay on the next tab", listOf("t3"), shown().tasks.map { it.id })
        model.search("skip")
        assertEquals(emptyList<String>(), shown().tasks.map { it.id })
        assertEquals("Nothing for skip", shown().search!!.noMatch!!.title)

        model.startAgain()
        assertEquals("", model.search.value)
        assertEquals(listOf("t1", "t2"), shown().tasks.map { it.id })

        engine.searchAnswers = false
        model.search("gate")
        assertEquals("no answer is never a list", TasksHubUi.RulesUnavailable, model.ui.value)
    }

    @Test fun aJobsPageSearchesAssignedToMeToo() = runTest {
        val filters = TaskListFilters(StandIn(), "Europe/London")
        val listed = JobTasksViewModel.Listed(
            JobTasksState.Ready(board, TaskSlice(emptyMap(), emptyMap()), emptyList(), tasks), RememberedTaskFilters.Ready(TaskFilterSet(), "overdue_first"),
            filters, filters.apply(board, tasks, TaskFilterSet(), "overdue_first", location = true),
        )
        suspend fun page(pill: String, typed: String) = JobTasksViewModel.build(listed, pill, typed) as JobTasksUi.Ready
        assertEquals("Search the job", page("active", "").search!!.placeholder)
        assertEquals(listOf("t1", "t2"), page("active", "").tasks.map { it.id })
        assertEquals(listOf("t1"), page("active", "gate").tasks.map { it.id })
        assertEquals(emptyList<String>(), page("mine", "gate").tasks.map { it.id })
        assertEquals(listOf("t2"), page("mine", "skip").tasks.map { it.id })
        assertEquals(listOf(2, 1), page("mine", "skip").counts.map { it.third })
        assertEquals(JobTasksUi.RulesUnavailable, JobTasksViewModel.build(listed.copy(filtered = null), "active", ""))
    }
}
