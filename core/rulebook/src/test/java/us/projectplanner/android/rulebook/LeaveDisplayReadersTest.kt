package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The leave display answers (LeaveDisplayRules.kt, RULEBOOK §9 1.144.0) read back as `ruleCalls` of
 * CrossPlatformContract.json (rulebook 1.145.0) give them; anything of another shape is no answer, never a shorter list.
 */
class LeaveDisplayReadersTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    private val row = """{"id":"a","title":"Thu 24 Dec – Tue 29 Dec · 2 days","spanText":"Thu 24 Dec – Tue 29 Dec","days":2,"slotText":"Full day","status":"approved","statusText":"Approved","tone":"green"}"""
    private val month = """{"monthKey":"2026-12","label":"December 2026","days":2.5,"daysText":"2.5 days","rowIds":["a","c"]}"""

    @Test fun aPersonsLists() {
        val read = readLeavePersonRows(json("""{"upcoming":[$row],"requests":[],"declined":[$row],"months":[$month]}"""))
        val a = LeavePersonRow("a", "Thu 24 Dec – Tue 29 Dec · 2 days", "Thu 24 Dec – Tue 29 Dec", 2.0, "Full day", "approved", "Approved", "green")
        assertEquals(LeavePersonRows(listOf(a), emptyList(), listOf(a), listOf(LeaveMonth("2026-12", "December 2026", 2.5, "2.5 days", listOf("a", "c")))), read)
    }

    @Test fun aListThatCannotBeReadIsNoAnswer() {
        assertNull(readLeavePersonRows(null))
        assertNull(readLeavePersonRows(json("""{"upcoming":[],"requests":[],"months":[]}""")))
        assertNull(readLeavePersonRows(json("""{"upcoming":[${row.replace("\"tone\":\"green\"", "\"tone\":null")}],"requests":[],"declined":[],"months":[]}""")))
        assertNull(readLeavePersonRows(json("""{"upcoming":[],"requests":["a"],"declined":[],"months":[]}""")))
        assertNull(readLeavePersonRows(json("""{"upcoming":[],"requests":[],"declined":[],"months":[${month.replace("2.5,", "\"2.5\",")}]}""")))
    }

    @Test fun aPersonsPageLists() {
        val list = """{"title":"Booked annual leave","note":"","emptyText":"No booked annual leave.","rows":[$row]}"""
        val read = LeavePageList("Booked annual leave", "No booked annual leave.", listOf(LeavePageRow("a", "Thu 24 Dec – Tue 29 Dec · 2 days", "Full day", "approved", "Approved", "green")))
        assertEquals(LeavePersonPageLists(read, read, read), readLeavePersonPageLists(json("""{"booked":$list,"pending":$list,"upcomingBooked":$list}""")))
        assertNull(readLeavePersonPageLists(json("""{"booked":$list,"pending":$list}""")))
        assertNull(readLeavePersonPageLists(json("""{"booked":$list,"pending":$list,"upcomingBooked":${list.replace("\"slotText\":\"Full day\",", "")}}""")))
    }

    @Test fun whoIsAwaySoonAndAlsoOff() {
        assertEquals(
            TeamLeaveSoon(listOf("U-1"), listOf("U-1", "u-2", "u-3"), 1, 3, "3 soon"),
            readTeamLeaveSoon(json("""{"awayTodayIds":["U-1"],"soonIds":["U-1","u-2","u-3"],"awayTodayCount":1,"soonCount":3,"soonText":"3 soon"}""")),
        )
        assertNull(readTeamLeaveSoon(json("""{"awayTodayIds":[],"soonIds":[],"awayTodayCount":"0","soonCount":0,"soonText":"0 soon"}""")))
        assertEquals(LeaveAlsoOff(listOf("Bob Fox"), "Also off: Bob Fox"), readLeaveAlsoOff(json("""{"names":["Bob Fox"],"text":"Also off: Bob Fox"}""")))
        assertEquals(LeaveAlsoOff(emptyList(), ""), readLeaveAlsoOff(json("""{"names":[],"text":""}""")))
        assertNull(readLeaveAlsoOff(json("""{"names":[]}""")))
        assertEquals(LeaveRowStatusAnswer("pending", "Awaiting approval", "amber"), readLeaveRowStatus(json("""{"status":"pending","text":"Awaiting approval","tone":"amber"}""")))
        assertNull(readLeaveRowStatus(json("""{"status":"pending"}""")))
    }

    // MARK: - What the calls carry

    private class CannedEngine(private val answer: (RuleCall) -> RuleAnswer) : RulebookEngine {
        val trips = mutableListOf<List<RuleCall>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls
            return calls.map(answer)
        }
    }

    /** A person's own calendar never says how many of a team are away; the Team calendar says both. */
    @Test fun aDaysColourIsAskedWithWhatIsKnown() = runBlocking<Unit> {
        val engine = CannedEngine { RuleAnswer.Value(JsonPrimitive("none")) }
        engine.leaveCalendarDayColours(listOf(LeaveDayColourInput(kind = "approvedHalf", weekend = true), LeaveDayColourInput(teamCount = 2, teamPending = true, inMonth = false)))
        val asked = engine.trips.single().map { it.args.single().jsonObject }
        assertEquals(json("""{"kind":"approvedHalf","bankHoliday":false,"weekend":true,"selected":false,"inMonth":true}"""), asked[0])
        assertEquals(json("""{"teamCount":2,"teamPending":true,"bankHoliday":false,"weekend":false,"selected":false,"inMonth":false}"""), asked[1])
    }

    @Test fun oneDayWithoutAnAnswerIsNoAnswer() = runBlocking<Unit> {
        val engine = CannedEngine { if ("teamCount" in it.args.single().jsonObject) RuleAnswer.NoAnswer("canned") else RuleAnswer.Value(JsonPrimitive("none")) }
        assertNull(engine.leaveCalendarDayColours(listOf(LeaveDayColourInput(), LeaveDayColourInput(teamCount = 1))))
        assertEquals(emptyList<String>(), engine.leaveCalendarDayColours(emptyList()))
        assertEquals(emptyList<LeaveAlsoOff>(), engine.leaveAlsoOff(emptyList(), emptyList(), emptyList(), emptyList(), "Europe/London", emptyList()))
        assertNull(engine.leaveAlsoOff(listOf(JsonObject(emptyMap())), emptyList(), emptyList(), emptyList(), "Europe/London", emptyList()))
    }
}
