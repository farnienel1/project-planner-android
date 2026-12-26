package us.projectplanner.android.ui.tasks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.LeaveApprovalsState
import us.projectplanner.android.data.LeaveDecision
import us.projectplanner.android.data.LeaveDecisionBasis
import us.projectplanner.android.data.LeaveDecisionKind
import us.projectplanner.android.data.LeaveDecisionResult
import us.projectplanner.android.data.LeaveDeciding
import us.projectplanner.android.data.LeaveRecordWords
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskHubState
import us.projectplanner.android.data.TaskSave
import us.projectplanner.android.data.TaskSlice
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.LeaveRowStatusAnswer
import us.projectplanner.android.ui.leave.LeaveApprovalsUi
import us.projectplanner.android.ui.leave.LeaveDecisionsController
import javax.inject.Provider

/**
 * The Tasks hub from its lists to what a tap does, through [TasksHubViewModel]: a card's button, the complete step kept and
 * closed, and "Annual leave approvals" with its buttons. The rulebook's answers are `tasks-controller-canned.json`'s; the
 * tasks, the leave waiting, the writes and the decisions are fakes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TasksHubWiringTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private class Deciding : LeaveDeciding {
        override val connection = MutableStateFlow(true)
        val offered = mutableListOf<JsonObject>()
        val decided = mutableListOf<Pair<String, LeaveDecision>>()
        override suspend fun blocked(): LeaveDecisionResult? = null
        override suspend fun basis(session: Session, org: OrganizationData): LeaveDecisionBasis? = null
        override suspend fun offers(basis: LeaveDecisionBasis, record: JsonObject): Answered<LeaveDecisionKind>? {
            offered += record
            return Answered(LeaveDecisionKind.REQUEST)
        }
        override suspend fun decide(session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision, seen: JsonObject?): LeaveDecisionResult {
            decided += recordId to decision
            return LeaveDecisionResult.Saved
        }
    }

    private object NoFilters : TaskFilterStore {
        override fun get(key: String): String? = null
        override fun set(key: String, value: String) = Unit
    }

    private val canned = Json.parseToJsonElement(javaClass.getResource("/tasks-controller-canned.json")!!.readText()).jsonObject
    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
    /** The task the rulebook's answers were recorded for. */
    private fun task(id: String, status: String) = Json.parseToJsonElement(
        """{"id":"$id","projectId":"J1","title":"Fix gate","details":"","status":"$status","priority":"High",
           "assignedOperativeId":"op1","assignedOperativeIds":["op1"],"assignedManagerIds":[],"dueDayKey":"2026-12-12",
           "items":[{"id":"i1","title":"Isolate supply"},{"id":"i2","title":"Fit new gate"}],"completedItemIds":[]}""",
    ).jsonObject
    private val tasks = listOf(task("T1", "To Do"), task("T2", "In Progress"))
    private val board = TaskBoardState.Ready(
        visible = tasks, mineIds = emptySet(), role = canned["refs"]!!.jsonObject["adminRole"]!!.jsonObject, access = emptyMap(), defaultScope = "everyone",
        scopes = emptyList(), tabLabels = emptyList(), tabKeys = emptyMap(), words = emptyMap(), people = emptyMap(), jobs = emptyMap(),
        nowMs = 0L, fromCache = false, failedSources = 0,
    )

    private fun waiting(vararg records: JsonObject) = LeaveApprovalsState.Ready(
        records.toList(),
        records.associate { (it["id"] as JsonPrimitive).content to LeaveRecordWords("Mon 7 Dec", "1 day", "", LeaveRowStatusAnswer("pending", "", "amber"), 1.0) },
        listOf(obj("id" to "ollie", "displayName" to "Ollie Op")),
    )
    private val request = obj("id" to "h1", "userId" to "ollie")

    private inner class Rig(test: TestScope) {
        val editing = TaskEditControllerTest.FakeEditing()
        val deciding = Deciding()
        val leave = MutableStateFlow<LeaveApprovalsState>(LeaveApprovalsState.Loading)
        private val hub: Flow<TaskHubState> = MutableStateFlow(TaskHubState.Ready(board, "everyone", TaskSlice(emptyMap(), emptyMap()), tasks))
        private fun <T> never() = Provider<T> { error("only the app's own open makes these") }
        val model = TasksHubViewModel(NoFilters, never(), never(), never())

        init {
            val engine = TaskEditControllerTest.Canned(canned["calls"]!!.jsonArray.map { it.jsonObject })
            val scope = test.backgroundScope
            model.open(
                session, engine, { hub }, leave,
                TaskEditController(engine, editing, scope, session, nowMs = { 1_797_500_000_123L }),
                LeaveDecisionsController(deciding, scope, session) { LeaveDecisionBasis(obj("id" to "u1"), emptyList()) },
            )
            // The page is on screen.
            scope.launch(UnconfinedTestDispatcher(test.testScheduler)) { model.cardActions.collect {} }
            scope.launch(UnconfinedTestDispatcher(test.testScheduler)) { model.approvals.collect {} }
        }

        val decisions get() = model.decisions.value!!
        val completing get() = model.controller.value!!.complete.value
    }

    /** Without the ask a card has no buttons at all. */
    @Test fun whatEachRequestOffersIsAskedAsTheListComesAndChanges() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this)
        assertTrue(rig.deciding.offered.isEmpty())
        rig.leave.value = waiting(request)
        assertEquals(1, (rig.model.approvals.value as LeaveApprovalsUi.Shown).rows.size)
        assertEquals(mapOf("h1" to LeaveDecisionKind.REQUEST), rig.decisions.controller.ui.value.offers)
        val second = obj("id" to "h2", "userId" to "ollie")
        rig.leave.value = waiting(request, second)
        assertEquals("each asked once", listOf(request, second), rig.deciding.offered)
        assertEquals(setOf("h1", "h2"), rig.decisions.controller.ui.value.offers.keys)
    }

    /** iOS `HolidayApprovalTaskCard`: Decline goes at once; only Annual leave's Team page asks for a reason. */
    @Test fun declineOnTheHubGoesAtOnceWithNoReasonAsked() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this)
        rig.leave.value = waiting(request)
        rig.decisions.actions.onDecline("h1", "Ollie Op", "Mon 7 Dec")
        assertNull("no reason sheet", rig.decisions.controller.decline.value)
        assertEquals(listOf<Pair<String, LeaveDecision>>("h1" to LeaveDecision.Decline("")), rig.deciding.decided)
        rig.decisions.actions.onApprove("h1")
        assertEquals("h1" to LeaveDecision.Approve, rig.deciding.decided.last())
    }

    @Test fun aCardsButtonActsOnItsOwnTask() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this)
        rig.editing.answers += TaskSave.Failed("Not saved.")
        rig.model.act("T1")
        assertEquals(listOf("start"), rig.editing.acted)
        assertEquals(mapOf("T1" to "Not saved."), rig.model.controller.value!!.cardWrites.value.refused)
        rig.model.act("nobody's")
        assertEquals(1, rig.editing.acted.size)
        rig.model.act("T2")
        assertEquals("Complete opens its step", "T2", rig.completing?.taskId)
        assertEquals("and writes nothing yet", 1, rig.editing.acted.size)
    }

    /** What Android closed comes back on the task it was for; what the person closed does not. */
    @Test fun theCompleteStepComesBackAfterAndroidClosedTheAppAndGoesWithThePage() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this)
        rig.editing.answers += TaskSave.Failed("Not saved.")
        rig.model.act("T1")
        rig.model.act("T2")
        val kept = rig.model.filled()
        assertNotNull(kept)
        rig.model.startAgain()
        assertNull(rig.completing)
        assertTrue(rig.model.controller.value!!.cardWrites.value.refused.isEmpty())
        assertNull(rig.model.filled())

        val again = Rig(this)
        again.model.reopen(kept!!)
        assertEquals("T2", again.completing?.taskId)
    }
}
