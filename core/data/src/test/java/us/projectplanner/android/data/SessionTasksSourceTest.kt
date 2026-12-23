package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import java.util.concurrent.atomic.AtomicReference

/**
 * Known issue #18: one live tasks listener per session, shared by every page that shows tasks (Home's active count, the
 * Projects and Small works lists, the Tasks hub, a job's Tasks page, a task's page, the data check), and a new one for
 * another session (a company switch or another account), the old one stopping at once with its session's store.
 * Plumbing only. The rulebook answers are canned: the listen register (`liveCollection("tasks")`) as the packed rulebook gives it, and a
 * reader stand-in that keeps each task's id.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionTasksSourceTest {
    /**
     * `liveCollection("tasks")` as the packed rulebook's register gives it, and a stand-in for `parseTaskDocument` that
     * keeps the id. Anything else has no answer.
     */
    private object RegisterEngine : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            val answer: JsonElement? = when {
                c.function == "liveCollection" && c.args == JsonArray(listOf(JsonPrimitive("tasks"))) ->
                    JsonObject(mapOf("path" to JsonPrimitive("organizations/{orgId}/tasks")))
                // A reader stand-in that keeps only the id, so each organisation's rows can be told apart.
                c.function == "parseTaskDocument" -> JsonObject(mapOf("id" to c.args[0]))
                else -> null
            }
            answer?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: ${c.function}")
        }
    }

    /** Counts how often the `tasks` collection is listened to, per organisation, and how often a listener stops. */
    private class CountingListener : PlannedListener {
        val opened = mutableMapOf<String, Int>()
        val closed = mutableMapOf<String, Int>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            if (queries != listOf<PlannedQuery>(PlannedQuery.All("tasks"))) return emptyFlow()
            return flow {
                opened[organizationId] = (opened[organizationId] ?: 0) + 1
                try {
                    // One task per organisation, tagged with it, so a leak would show another company's row.
                    emit(PlannedRows(listOf(StoredDocument("task-$organizationId", JsonObject(emptyMap()))), fromCache = false, failedSources = 0))
                    awaitCancellation()
                } finally {
                    closed[organizationId] = (closed[organizationId] ?: 0) + 1
                }
            }
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private fun session(uid: String, org: String) =
        Session(uid, "$uid@test.example", org, "TEST $org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private fun organization(listener: PlannedListener, session: Session, scope: CoroutineScope) =
        OrganizationData(RegisterEngine, listener, session, flowOf(null), flowOf(emptyList()), scope, nowMs = { 1_800_000_000_000 })

    /** A scope that ends with [parent] (a page inside the session, or the session inside the test). */
    private fun child(parent: CoroutineScope) = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))

    private fun TestScope.collect(scope: CoroutineScope, vararg flows: Flow<*>) {
        flows.forEach { f -> scope.launch { f.collect { } } }
        runCurrent()
    }

    @Test fun everyTaskPageOfOneSessionSharesOneListener() = runTest {
        val listener = CountingListener()
        val s = session("ann", "org-1")
        val org = organization(listener, s, backgroundScope)
        val home = HomeOverviewData(RegisterEngine, org, listener, s, backgroundScope, watchHolidays = { _, _ -> flowOf(BankHolidayYears()) }, online = flowOf(true))
        val projects = WorksListData(RegisterEngine, org, listener, s, "projects", backgroundScope)
        val smallWorks = WorksListData(RegisterEngine, org, listener, s, "smallWorks", backgroundScope)
        // TasksViewModel makes one TasksData per page (hub, a job's Tasks, a task), JobDetailViewModel one more.
        val hub = TasksData(RegisterEngine, org, s, backgroundScope)
        val jobTasks = TasksData(RegisterEngine, org, s, backgroundScope)
        val task = TasksData(RegisterEngine, org, s, backgroundScope)

        collect(backgroundScope, home.tasks, projects.tasks, smallWorks.tasks, hub.tasks, jobTasks.tasks, task.tasks, org.tasks, *org.parityHolds.toTypedArray())

        assertEquals("one tasks listener for the whole session", mapOf("org-1" to 1), listener.opened)
        assertEquals(emptyMap<String, Int>(), listener.closed)
    }

    @Test fun aCompanySwitchOrAnotherAccountGetsItsOwnListenerAndTheOldOneStopsAtOnce() = runTest {
        val listener = CountingListener()
        // One session's view-model store (SessionDataViewModel's scope). `SessionStores.store(key)` clears every other
        // session's store when a new session opens, and sign-out clears it, so a switch ends the old scope at once.
        val firstSession = child(backgroundScope)
        val keyed = SessionKeyed { s -> organization(listener, s, firstSession) }
        val first = keyed.get(session("ann", "org-1"))
        assertSame("the same session gets the same data", first, keyed.get(session("ann", "org-1")))
        val held = AtomicReference<Live?>(null)
        firstSession.launch { first.tasks.collect { held.set(it) } }
        collect(firstSession, TasksData(RegisterEngine, first, session("ann", "org-1"), firstSession).tasks, first.parityHolds.last())
        assertEquals(mapOf("org-1" to 1), listener.opened)
        assertEquals("org-1's rows only", listOf("task-org-1"), taskIds(held.get()))
        // Within one store a different key also gets new data (SessionKeyed), never org-1's.
        assertNotSame(first, keyed.get(session("ann", "org-2")))

        // Company switch: the old session's store is cleared at once, which stops its listener with no 5 s wait.
        firstSession.cancel()
        runCurrent()
        assertEquals(mapOf("org-1" to 1), listener.closed)
        val secondSession = child(backgroundScope)
        val switched = SessionKeyed { s -> organization(listener, s, secondSession) }.get(session("ann", "org-2"))
        val switchedRows = AtomicReference<Live?>(null)
        secondSession.launch { switched.tasks.collect { switchedRows.set(it) } }
        collect(secondSession, TasksData(RegisterEngine, switched, session("ann", "org-2"), secondSession).tasks)
        assertEquals(mapOf("org-1" to 1, "org-2" to 1), listener.opened)
        assertEquals("the new company sees only its own tasks", listOf("task-org-2"), taskIds(switchedRows.get()))

        // Sign-out (or another account) clears that store too: every listener has stopped.
        secondSession.cancel()
        runCurrent()
        assertEquals(mapOf("org-1" to 1, "org-2" to 1), listener.closed)
    }

    private fun taskIds(live: Live?): List<String>? =
        (live as? Live.Rows)?.items?.map { (it["id"] as JsonPrimitive).content }
}
