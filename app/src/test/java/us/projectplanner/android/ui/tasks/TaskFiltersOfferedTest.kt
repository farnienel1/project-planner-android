package us.projectplanner.android.ui.tasks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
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
import us.projectplanner.android.data.OwnQualificationReminders
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskHubState
import us.projectplanner.android.data.TaskListFilters
import us.projectplanner.android.data.TaskSlice
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.OwnQualificationReminder
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.rulebook.TaskWords
import us.projectplanner.android.ui.leave.LeaveDecisionsController
import javax.inject.Provider

/**
 * A remembered filter that is no longer offered goes, and stays gone on this phone (RULEBOOK 1.179.0 §34, P154); and the
 * hub's "Qualification reminders" reach the page. The rulebook is a stand-in: its `pruneTaskFilters` drops a project no job
 * has, an "Assigned by" who assigned nothing and an "Assigned to" none of the people is, once everything has loaded. The real judging is checked on the emulator (`OwnRemindersAndFiltersTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TaskFiltersOfferedTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private class StandIn(private val prunes: Boolean = true) : RulebookEngine {
        /** These have no answer for now. */
        val silent = mutableSetOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            answer(c.function, c.args)?.takeUnless { c.function in silent }?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("no stand-in for ${c.function}")
        }

        private fun words(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
        private fun creators(tasks: JsonArray) = JsonArray(tasks.mapNotNull { it.jsonObject["creatorKey"] }.groupBy { it }.map { (key, theirs) ->
            JsonObject(mapOf("value" to key, "label" to key, "count" to JsonPrimitive(theirs.size)))
        })
        private fun answer(function: String, args: JsonArray): JsonElement? = when (function) {
            "parseTaskFilters" -> args[0] as? JsonObject ?: TaskFilterSet().json()
            "TASK_NO_FILTERS" -> TaskFilterSet().json()
            "parseTaskSort" -> JsonPrimitive("overdue_first")
            "taskActiveFilterCount" -> JsonPrimitive(args[0].jsonObject.values.count { it.jsonPrimitive.content.isNotEmpty() })
            "filterTasks" -> JsonArray(args[0].jsonArray.filter { task ->
                args[1].jsonObject.filterValues { it.jsonPrimitive.content.isNotEmpty() }.all { (key, value) -> task.jsonObject[key] == value }
            })
            "pruneTaskFilters" -> if (!prunes) null else {
                val filters = args[0].jsonObject
                val offered = args[1].jsonObject
                fun kept(key: String, list: String, id: String) =
                    filters.getValue(key).takeIf { value -> offered.getValue(list).jsonArray.any { it.jsonObject[id] == value } } ?: JsonPrimitive("")
                val people = offered["personKeys"]?.jsonObject?.values
                val assignee = filters.getValue("assigneeKey").takeIf { people == null || it in people } ?: JsonPrimitive("")
                if (offered["loaded"] != JsonPrimitive(true)) filters
                else JsonObject(filters + mapOf("projectId" to kept("projectId", "locations", "id"), "creatorKey" to kept("creatorKey", "creators", "value"), "assigneeKey" to assignee))
            }
            "taskTabCounts" -> JsonObject(mapOf("active" to JsonPrimitive(args[0].jsonArray.size)))
            "sortTasks" -> args[0]
            "taskFilterOptions" -> JsonObject(mapOf("projects" to JsonArray(emptyList()), "smallWorks" to JsonArray(emptyList()), "creators" to creators(args[0].jsonObject.getValue("tasks").jsonArray)))
            "TASK_PRIORITY_OPTIONS" -> JsonArray(listOf(words("token" to "High")))
            "taskPriorityLabel" -> args[0]
            "TASK_DUE_FILTERS" -> JsonArray(listOf(words("key" to "overdue", "label" to "Overdue")))
            "TASK_SORTS" -> JsonArray(listOf(words("key" to "overdue_first", "label" to "Overdue first")))
            "taskSortLabel" -> JsonPrimitive("Overdue first")
            "TASK_COPY" -> JsonObject(mapOf(
                "page" to words("searchPlaceholder" to "Search the hub", "searchPlaceholderLocation" to "Search the job", "newTask" to "New task"),
                "empty" to JsonObject(listOf("search", "active_mine", "active_everyone", "overdue", "completed").associateWith { words("title" to it, "body" to it) }),
            ))
            else -> null
        }
    }

    private class Kept(vararg values: Pair<String, String>) : TaskFilterStore {
        val values = mutableMapOf(*values)
        var written = 0
        override fun get(key: String): String? = values[key]
        override fun set(key: String, value: String) { written++; values[key] = value }
        fun filters(scope: String) = TaskFilterSet.of(Json.parseToJsonElement(values.getValue("pp.tasks.filters.$scope.org1")))
    }

    private object NoLeave : LeaveDeciding {
        override val connection = MutableStateFlow(true)
        override suspend fun blocked(): LeaveDecisionResult? = null
        override suspend fun basis(session: Session, org: OrganizationData): LeaveDecisionBasis? = null
        override suspend fun offers(basis: LeaveDecisionBasis, record: JsonObject): Answered<LeaveDecisionKind>? = null
        override suspend fun decide(session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision, seen: JsonObject?): LeaveDecisionResult = error("no leave here")
    }

    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
    private val tasks = listOf(obj("id" to "t1", "projectId" to "j1", "priority" to "High", "creatorKey" to "kim"), obj("id" to "t2", "projectId" to "j1", "priority" to "Low", "creatorKey" to "kim"))
    private val board = TaskBoardState.Ready(
        visible = tasks, mineIds = emptySet(), role = JsonObject(emptyMap()), access = emptyMap(), defaultScope = "everyone", scopes = emptyList(),
        tabLabels = listOf("active" to "Active"), tabKeys = mapOf("t1" to listOf("active"), "t2" to listOf("active")),
        words = listOf("t1", "t2").associateWith { TaskWords("To do", "grey", "High", "amber", "Due today", null, "amber", false, 0, 0) },
        people = emptyMap(), jobs = mapOf("j1" to obj("id" to "j1", "collection" to "projects")), nowMs = 0L, fromCache = true, failedSources = 0,
        personKeys = mapOf("u-kim" to "kim"),
    )
    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val gone = TaskFilterSet(projectId = "gone", priority = "High")

    private fun <T> never() = Provider<T> { error("only the app's own open makes these") }

    private inner class Rig(test: TestScope, engine: StandIn, val store: Kept) {
        val hub = MutableStateFlow<TaskHubState>(at(loaded = false))
        val reminders = MutableStateFlow<OwnQualificationReminders>(OwnQualificationReminders.None)
        /** "Try again" on the page. */
        val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val model = TasksHubViewModel(store, never(), never(), never(), never())

        fun at(loaded: Boolean): TaskHubState = TaskHubState.Ready(this@TaskFiltersOfferedTest.board.copy(listsLoaded = loaded), "everyone", TaskSlice(emptyMap(), emptyMap()), tasks)
        fun shown() = model.ui.value as TasksHubUi.Ready

        init {
            val scope = test.backgroundScope
            model.open(
                session, engine, { hub }, MutableStateFlow(LeaveApprovalsState.Loading),
                TaskEditController(engine, TaskEditControllerTest.FakeEditing(), scope, session, nowMs = { 0L }),
                LeaveDecisionsController(NoLeave, scope, session) { null },
                reminders,
                asked,
            )
            scope.launch(UnconfinedTestDispatcher(test.testScheduler)) { model.ui.collect {} }
            scope.launch(UnconfinedTestDispatcher(test.testScheduler)) { model.reminders.collect {} }
        }
    }

    @Test fun aProjectThatIsGoneGoesOnceEverythingHasLoadedAndStaysGone() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, StandIn(), Kept("pp.tasks.filters.main.org1" to gone.json().toString()))
        assertEquals("not judged on a partial load", gone, rig.shown().filter!!.filters)
        assertEquals(emptyList<String>(), rig.shown().tasks.map { it.id })
        assertEquals(0, rig.store.written)

        rig.hub.value = rig.at(loaded = true)
        assertEquals("the priority stays", gone.copy(projectId = ""), rig.shown().filter!!.filters)
        assertEquals(1, rig.shown().filter!!.count)
        assertEquals(listOf("t1"), rig.shown().tasks.map { it.id })
        assertEquals("the next time the page opens too", gone.copy(projectId = ""), rig.store.filters("main"))
        assertEquals(1, rig.store.written)

        rig.model.setFilters(TaskFilterSet(projectId = "j1"))
        assertEquals("one that is offered stays", TaskFilterSet(projectId = "j1"), rig.shown().filter!!.filters)
        assertEquals(TaskFilterSet(projectId = "j1"), rig.store.filters("main"))
    }

    /** "Assigned to" somebody who has left goes too, on the page and on this phone; somebody still here stays. */
    @Test fun assignedToSomebodyWhoHasLeftGoes() = runTest(UnconfinedTestDispatcher()) {
        val left = TaskFilterSet(assigneeKey = "left", priority = "High")
        val rig = Rig(this, StandIn(), Kept("pp.tasks.filters.main.org1" to left.json().toString()))
        assertEquals("not judged on a partial load", left, rig.shown().filter!!.filters)
        assertEquals(emptyList<String>(), rig.shown().tasks.map { it.id })

        rig.hub.value = rig.at(loaded = true)
        assertEquals("the priority stays", left.copy(assigneeKey = ""), rig.shown().filter!!.filters)
        assertEquals("the list is no longer empty", listOf("t1"), rig.shown().tasks.map { it.id })
        assertEquals("the next time the page opens too", left.copy(assigneeKey = ""), rig.store.filters("main"))

        rig.model.setFilters(TaskFilterSet(assigneeKey = "kim"))
        assertEquals("somebody still here stays", TaskFilterSet(assigneeKey = "kim"), rig.shown().filter!!.filters)
        assertEquals(TaskFilterSet(assigneeKey = "kim"), rig.store.filters("main"))
    }

    /** The same on a job's own Tasks page, with the filters it keeps for itself: an "Assigned by" of somebody who assigned nothing any more. */
    @Test fun aJobsTasksPageDropsAFilterThatIsNoLongerOfferedToo() = runTest(UnconfinedTestDispatcher()) {
        val left = TaskFilterSet(creatorKey = "left", priority = "High")
        val store = Kept("pp.tasks.filters.location.org1" to left.json().toString(), "pp.tasks.filters.main.org1" to left.json().toString())
        val engine = StandIn()
        val read = MutableStateFlow(board.copy(listsLoaded = false))
        val model = JobTasksViewModel(store, never(), never(), never())
        model.open(
            session, engine, read, read.map { JobTasksState.Ready(it, TaskSlice(emptyMap(), emptyMap()), emptyList(), tasks) }, "j1",
            TaskEditController(engine, TaskEditControllerTest.FakeEditing(), backgroundScope, session, nowMs = { 0L }),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
        fun shown() = model.ui.value as JobTasksUi.Ready
        assertEquals("not judged on a partial load", left, shown().filter!!.filters)
        assertEquals(emptyList<String>(), shown().tasks.map { it.id })
        assertEquals(0, store.written)

        read.value = board.copy(listsLoaded = true)
        assertEquals("the priority stays", left.copy(creatorKey = ""), shown().filter!!.filters)
        assertEquals(1, shown().filter!!.count)
        assertEquals(listOf("t1"), shown().tasks.map { it.id })
        assertEquals("the next time the page opens too", left.copy(creatorKey = ""), store.filters("location"))
        assertEquals("the hub's own are not touched from here", left, store.filters("main"))
        assertEquals(1, store.written)

        model.setFilters(TaskFilterSet(creatorKey = "kim"))
        assertEquals("one that is offered stays", TaskFilterSet(creatorKey = "kim"), shown().filter!!.filters)
        assertEquals(listOf("t1", "t2"), shown().tasks.map { it.id })
        assertEquals(TaskFilterSet(creatorKey = "kim"), store.filters("location"))
    }

    /** As the iPhone is told to do: without an answer the filters stay as the person left them. */
    @Test fun withoutAnAnswerTheFiltersStay() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, StandIn(prunes = false), Kept("pp.tasks.filters.main.org1" to gone.json().toString()))
        rig.hub.value = rig.at(loaded = true)
        assertEquals(gone, rig.shown().filter!!.filters)
        assertEquals(0, rig.store.written)
    }

    /**
     * The tasks are there and the rulebook had no answer for their filters, sort or search when the page opened: Try again has them.
     * Fails without the cure: only the tasks were asked for again, and the page said "Couldn't load the rules — try again" until sign-out.
     */
    @Test fun tryAgainAsksForTheFiltersToo() = runTest(UnconfinedTestDispatcher()) {
        for (rule in listOf("parseTaskFilters", "parseTaskSort", "taskTabCounts", "TASK_COPY")) {
            val engine = StandIn().apply { silent += rule }
            val rig = Rig(this, engine, Kept())
            assertEquals(rule, TasksHubUi.RulesUnavailable, rig.model.ui.value)
            rig.asked.emit(Unit)
            assertEquals("still no answer: $rule", TasksHubUi.RulesUnavailable, rig.model.ui.value)
            engine.silent.clear()
            rig.asked.emit(Unit)
            assertEquals(rule, listOf("t1", "t2"), rig.shown().tasks.map { it.id })
            // Once they are there, a pull changes nothing the person picked.
            rig.model.setFilters(TaskFilterSet(priority = "High"))
            rig.asked.emit(Unit)
            assertEquals(rule, listOf("t1"), rig.shown().tasks.map { it.id })
        }
    }

    /** The same on a job's own Tasks page. */
    @Test fun tryAgainAsksForTheFiltersOfAJobsTasksToo() = runTest(UnconfinedTestDispatcher()) {
        for (rule in listOf("parseTaskFilters", "taskTabCounts")) {
            val engine = StandIn().apply { silent += rule }
            val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
            val model = JobTasksViewModel(Kept(), never(), never(), never())
            model.open(
                session, engine, MutableStateFlow(board), MutableStateFlow(JobTasksState.Ready(board, TaskSlice(emptyMap(), emptyMap()), emptyList(), tasks)), "j1",
                TaskEditController(engine, TaskEditControllerTest.FakeEditing(), backgroundScope, session, nowMs = { 0L }), asked,
            )
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
            assertEquals(rule, JobTasksUi.RulesUnavailable, model.ui.value)
            engine.silent.clear()
            asked.emit(Unit)
            assertEquals(rule, listOf("t1", "t2"), (model.ui.value as JobTasksUi.Ready).tasks.map { it.id })
        }
    }

    /** A job's Tasks page keeps its own; and an answer that comes late never goes over what was picked meanwhile. */
    @Test fun aLateAnswerNeverUndoesANewChoice() = runTest {
        val store = Kept("pp.tasks.filters.location.org1" to gone.json().toString())
        val engine = StandIn()
        val choices = TaskFilterChoices(TaskFilterPreference.LOCATION)
        choices.load(TaskFilterPreference(engine, store), "org1")
        val opened = choices.state.value
        val filters = TaskListFilters(engine, "Europe/London")
        val loaded = board.copy(listsLoaded = true)
        assertEquals("nothing is judged before the tasks are read", opened, choices.keepOffered(null, opened, filters))

        val picked = TaskFilterSet(due = "overdue")
        choices.setFilters(picked)
        choices.keepOffered(loaded, opened, filters)
        assertEquals(RememberedTaskFilters.Ready(picked, "overdue_first"), choices.state.value)
        assertEquals(picked, store.filters("location"))

        choices.setFilters(gone)
        val kept = choices.keepOffered(loaded, choices.state.value, filters)
        assertEquals(RememberedTaskFilters.Ready(gone.copy(projectId = ""), "overdue_first"), kept)
        assertEquals(kept, choices.state.value)
        assertEquals(gone.copy(projectId = ""), store.filters("location"))
    }

    @Test fun theRemindersReachThePageWhateverTheTasksAreDoing() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, StandIn(), Kept())
        rig.hub.value = TaskHubState.Loading
        assertEquals(OwnQualificationReminders.None, rig.model.reminders.value)
        val due = OwnQualificationReminders.Shown("Qualification reminders", listOf(OwnQualificationReminder("q1", "Qualification expiry: CSCS card", "12 days remaining.")))
        rig.reminders.value = due
        assertEquals(TasksHubUi.Loading, rig.model.ui.value)
        assertEquals(due, rig.model.reminders.value)
    }
}
