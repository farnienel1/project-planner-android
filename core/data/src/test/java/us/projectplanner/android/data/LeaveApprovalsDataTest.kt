package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text

/**
 * The Tasks hub's "Annual leave approvals" (parity A42): plumbing only. The rulebook is a stand-in that records what it is
 * asked; the real queue is asked on the emulator (`AnnualLeaveDataTest`). The tests check that who decides is
 * `leaveDecisionQueue`'s answer for the signed-in id and role, that your own requests are left out first, and that a
 * missing answer is never an empty list.
 */
class LeaveApprovalsDataTest {
    /** [hasTeam]: `annualLeaveTeamTabVisible`'s answer, null for none. */
    private class Rules(private val silent: String? = null, private val hasTeam: Boolean? = true) : RulebookEngine {
        val calls = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            this.calls += c.function to c.args
            val answer = if (c.function == silent) null else answer(c.function, c.args)
            answer?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("no answer: ${c.function}")
        }

        private fun answer(function: String, args: JsonArray): JsonElement? = when (function) {
            "leaveRecordsForAccount" -> JsonArray(args[0].jsonArray.filter { it.jsonObject["userId"] == args[1].jsonObject["id"] })
            // The stand-in's queue: everything pending, in the order given.
            "leaveDecisionQueue" -> JsonArray(args[1].jsonArray.filter { it.jsonObject.text("status") == "pending" })
            "leaveRowsForPerson" -> {
                val rows = args[0].jsonObject.getValue("records").jsonArray.map { it.jsonObject }.map { r ->
                    JsonObject(mapOf(
                        "id" to r.getValue("id"), "title" to JsonPrimitive("t"), "spanText" to JsonPrimitive("span " + r.text("id")), "days" to JsonPrimitive(1),
                        "slotText" to JsonPrimitive("Full day"), "status" to JsonPrimitive("pending"), "statusText" to JsonPrimitive("Awaiting approval"), "tone" to JsonPrimitive("amber"),
                    ))
                }
                val none = JsonArray(emptyList())
                JsonObject(mapOf("upcoming" to JsonArray(rows), "requests" to none, "declined" to none, "months" to none))
            }
            "leaveDaysText" -> JsonPrimitive("1 day")
            "rosterPeople" -> JsonObject(mapOf("people" to args[0]))
            "catalogueOperativePaySubjects", "annualLeaveTeamPeople" -> JsonArray(emptyList())
            "annualLeaveTeamTabVisible" -> hasTeam?.let(::JsonPrimitive)
            else -> null
        }

        fun args(function: String) = calls.filter { it.first == function }.map { it.second }
    }

    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
    private fun leave(id: String, user: String, status: String) = obj("id" to id, "userId" to user, "status" to status, "startDayKey" to "2026-12-18", "endDayKey" to "2026-12-18")
    private fun rows(vararg items: JsonObject) = Live.Rows(items.toList(), fromCache = false, failedSources = 0)

    private val role = JsonObject(mapOf("isManager" to JsonPrimitive(true)))
    private val viewer = ViewerState.Ready(ReadViewer(JsonObject(mapOf("role" to role)), listOf("mia"), null, enforcedReads = false, operativeOwnLeave = false))
    private val session = Session("mia", null, "orgA", "Test organisation", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val users = rows(obj("id" to "mia"), obj("id" to "ollie", "displayName" to "Ollie Op"))
    private val operatives = rows(obj("id" to "op-bob", "name" to "Bob Fox"))
    private val booked = rows(leave("own", "mia", "pending"), leave("second", "ollie", "pending"), leave("done", "ollie", "approved"), leave("first", "ollie", "pending"))

    private fun notRead(vararg items: JsonObject) = Live.Rows(items.toList(), fromCache = true, failedSources = 1)

    private suspend fun build(rules: Rules, viewer: ViewerState = this.viewer, users: Live = this.users, leave: Live? = booked) =
        LeaveApprovalsData.build(rules, session, viewer, users, operatives, leave)

    @Test fun whatWaitsIsTheQueuesAnswerForThisPersonWithoutTheirOwn() = runTest {
        val rules = Rules()
        val ready = build(rules) as LeaveApprovalsState.Ready
        assertEquals("the queue's order", listOf("second", "first"), ready.waiting.map { it.text("id") })
        val asked = rules.args("leaveDecisionQueue").single()
        assertEquals(JsonObject(mapOf("id" to JsonPrimitive("mia"), "role" to role)), asked[0])
        assertEquals("your own request never waits for you", listOf("second", "done", "first"), asked[1].jsonArray.map { it.jsonObject.text("id") })
        assertEquals(JsonArray(users.items), asked[2])
        assertEquals(mapOf("second" to "span second", "first" to "span first"), ready.words.mapValues { it.value.spanText })
        assertEquals("Europe/London", rules.args("leaveRowsForPerson").single()[0].jsonObject.getValue("timeZone").jsonPrimitive.content)
        assertEquals("the accounts last: under a shared id their name wins", operatives.items + users.items, ready.people)
        assertFalse(ready.leaveFailed)
        assertTrue("who has a Team is not asked while all is well", rules.args("annualLeaveTeamTabVisible").isEmpty())
    }

    @Test fun aMissingAnswerIsNeverNothingWaiting() = runTest {
        for (silent in listOf("leaveRecordsForAccount", "leaveDecisionQueue", "leaveRowsForPerson", "leaveDaysText")) {
            assertEquals(silent, LeaveApprovalsState.RulesUnavailable(approver = true), build(Rules(silent)))
        }
        assertEquals(LeaveApprovalsState.RulesUnavailable(approver = true), build(Rules(), leave = Live.RulesUnavailable))
    }

    /** As the Team page, which is there only for somebody the rulebook says has a Team. */
    @Test fun onlySomebodyWithATeamIsToldTheRulesGaveNoAnswer() = runTest {
        val stranger = LeaveApprovalsState.RulesUnavailable(approver = false)
        for (hasTeam in listOf(false, null)) {
            for (silent in listOf("leaveRecordsForAccount", "leaveDecisionQueue")) assertEquals("$silent $hasTeam", stranger, build(Rules(silent, hasTeam)))
            assertEquals(stranger, build(Rules(hasTeam = hasTeam), leave = Live.RulesUnavailable))
        }
        assertEquals("not even who they are", stranger, build(Rules(), viewer = ViewerState.RulesUnavailable))
        assertEquals("the queue did say something waits for them", LeaveApprovalsState.RulesUnavailable(approver = true), build(Rules("leaveRowsForPerson", hasTeam = false)))
    }

    /** What the phone holds is still listed; without any, only somebody with a Team is told. */
    @Test fun aLeaveListThatCouldNotBeReadIsNeverNothingWaitingForAnApprover() = runTest {
        suspend fun ready(rules: Rules, leave: Live) = build(rules, leave = leave) as LeaveApprovalsState.Ready
        ready(Rules(), notRead()).let { assertTrue(it.leaveFailed); assertTrue(it.waiting.isEmpty()) }
        assertFalse(ready(Rules(hasTeam = false), notRead()).leaveFailed)
        assertFalse(ready(Rules(hasTeam = null), notRead()).leaveFailed)
        ready(Rules(hasTeam = false), notRead(leave("h", "ollie", "pending"))).let {
            assertTrue(it.leaveFailed)
            assertEquals(listOf("h"), it.waiting.map { r -> r.text("id") })
        }
    }

    @Test fun untilTheListsAreReadNothingIsAsked() = runTest {
        val rules = Rules()
        assertEquals(LeaveApprovalsState.Loading, build(rules, viewer = ViewerState.Loading))
        assertEquals(LeaveApprovalsState.Loading, build(rules, leave = null))
        assertTrue(rules.calls.isEmpty())
        assertEquals("nothing waits", emptyList<JsonObject>(), (build(rules, leave = rows()) as LeaveApprovalsState.Ready).waiting)
    }
}
