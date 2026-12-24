package us.projectplanner.android.ui.tasks

import java.lang.reflect.Proxy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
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
import us.projectplanner.android.data.TaskEditing
import us.projectplanner.android.data.TaskHubState
import us.projectplanner.android.data.TaskSlice
import us.projectplanner.android.data.WorksListState
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState

/**
 * New task from the Tasks page (known issue #154): pick the job, then the form on it. The form's words and people are the
 * rulebook's (`tasks-controller-canned.json`, as `TaskEditControllerTest`); what is saved is that test's and `TaskEditorTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HubNewTaskTest {
    private val canned: JsonObject = Json.parseToJsonElement(javaClass.getResource("/tasks-controller-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject

    private val engine = object : RulebookEngine {
        private val calls = canned["calls"]!!.jsonArray.map { it.jsonObject }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }?.let { RuleAnswer.Value(it["answer"]!!) }
                ?: RuleAnswer.NoAnswer("not canned: $function $args")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    /** Picking a job writes nothing: any call here fails the test. */
    private val noWrites = Proxy.newProxyInstance(TaskEditing::class.java.classLoader, arrayOf(TaskEditing::class.java)) { _, method, _ ->
        error("nothing is written here: ${method.name}")
    } as TaskEditing

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun rows(name: String) = refs[name]!!.jsonArray.map { it.jsonObject }

    private fun board(access: Map<String, Boolean> = mapOf("canCreate" to true)) = TaskBoardState.Ready(
        visible = emptyList(), mineIds = emptySet(), role = refs["adminRole"]!!.jsonObject, access = access, defaultScope = "everyone",
        scopes = emptyList(), tabLabels = listOf("active" to "Active"), tabKeys = emptyMap(), words = emptyMap(), people = emptyMap(),
        jobs = mapOf("J1" to JsonObject(mapOf("jobNumber" to JsonPrimitive("P-104"), "siteName" to JsonPrimitive("High Street")))),
        nowMs = 0L, fromCache = false, failedSources = 0, roster = rows("roster"), managerRows = rows("managers"), operativeRows = rows("operatives"),
    )

    private fun job(id: String, number: String, address: String? = null) = JsonObject(
        listOfNotNull("id" to JsonPrimitive(id), "jobNumber" to JsonPrimitive(number), "siteName" to JsonPrimitive("Site $id"), address?.let { "siteAddress" to JsonPrimitive(it) }).toMap(),
    )

    private val works = WorksListState.Ready(
        visible = listOf(job("J1", "P-104", "1 High St"), job("J2", "P-2")),
        tabs = mapOf("active" to listOf(job("J2", "P-2")), "upcoming" to emptyList(), "completed" to listOf(job("J1", "P-104"))),
        counts = emptyMap(), statuses = emptyMap(), cards = emptyMap(), defaultTab = "mine", hasMine = false, mine = null, myTabLabel = "",
        myEmptyTitle = "", operativeMode = false, fromCache = false, failedSources = 1,
    )

    private fun TestScope.hub(board: () -> TaskBoardState, asked: MutableList<String> = mutableListOf()) = HubNewTask(
        TaskEditController(engine, noWrites, backgroundScope, session, nowMs = { 1_797_500_000_123L }),
        board = board,
        jobs = { kind -> asked += kind; MutableStateFlow(if (kind == "projects") works else WorksListState.Loading) },
        scope = backgroundScope,
    )

    @Test fun thePickerListsTheJobsThePersonSeesUnderTheRulebooksChips() {
        val state = taskJobChoices(works) as PageState.Ready
        assertTrue("a list that did not load whole says so", state.offline)
        assertEquals(TaskJobRow("J1", "P-104", "Site J1", "1 High St"), state.value.jobs.first())
        assertNull(state.value.jobs.last().address)
        assertEquals(listOf("J1", "J2"), state.value.under("all").map { it.id })
        assertEquals(listOf("J2"), state.value.under("active").map { it.id })
        assertEquals(listOf("J1"), state.value.under("completed").map { it.id })
        assertEquals(emptyList<TaskJobRow>(), state.value.under("upcoming"))
        assertEquals(PageState.Loading, taskJobChoices(WorksListState.Loading))
        assertEquals(PageState.RulesUnavailable, taskJobChoices(WorksListState.RulesUnavailable))
    }

    @Test fun aTappedJobOpensTheFormOnThatJob() = runTest(UnconfinedTestDispatcher()) {
        val asked = mutableListOf<String>()
        val hub = hub({ board() }, asked)
        backgroundScope.launch { hub.projects.collect {} }
        backgroundScope.launch { hub.smallWorks.collect {} }
        assertEquals(listOf("projects", "smallWorks"), asked)
        assertTrue(hub.projects.value is PageState.Ready)
        assertEquals(PageState.Loading, hub.smallWorks.value)
        assertFalse(hub.picking.value)
        hub.start()
        assertTrue(hub.picking.value)
        hub.close()
        assertFalse(hub.picking.value)
        assertNull("closing the picker opens nothing", hub.controller.form.value)
        hub.start()
        hub.pick("J1")
        runCurrent()
        assertFalse(hub.picking.value)
        val form = hub.controller.form.value!!
        assertEquals("J1", form.draft.locationId)
        assertEquals("P-104 · High Street", form.jobLine)
        assertNull("a new task", form.editingId)
    }

    @Test fun untilTheTasksAreReadThePickerStays() = runTest(UnconfinedTestDispatcher()) {
        var board: TaskBoardState = TaskBoardState.Loading
        val hub = hub({ board })
        hub.start()
        hub.pick("J1")
        assertTrue(hub.picking.value)
        assertNull(hub.controller.form.value)
        board = board()
        hub.pick("J1")
        assertEquals("J1", hub.controller.form.value!!.draft.locationId)
    }

    @Test fun newTaskShowsOnlyWhereTheRulebookSaysThePersonMayCreate() {
        fun ui(access: Map<String, Boolean>) =
            TasksHubViewModel.present(TaskHubState.Ready(board(access), "everyone", TaskSlice(emptyMap(), emptyMap())), null) as TasksHubUi.Ready
        assertTrue(ui(mapOf("canCreate" to true)).canCreate)
        assertFalse(ui(mapOf("canCreate" to false)).canCreate)
        assertFalse(ui(emptyMap()).canCreate)
    }
}
