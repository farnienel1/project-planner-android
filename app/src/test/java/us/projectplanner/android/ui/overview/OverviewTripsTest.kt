package us.projectplanner.android.ui.overview

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Daily Overview's per-update rulebook trips: the days to load (`addCalendarDayKeys` ±1 for each day shown) and the
 * leave rows' slots (`leaveHalfDayLabel` per row) each go in one trip, with the same answers in the same order. Before,
 * one trip per day step (up to six) and one per leave row. The engine is canned (echoes, not the rule).
 */
class OverviewTripsTest {
    /** The functions in each engine trip (one `call`, or one `batch` of many calls), in order. */
    private val trips = mutableListOf<List<String>>()

    private inner class Canned(private val noAnswerFor: String? = null) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            trips += listOf(function)
            return answer(function, args)
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls.map { it.function }
            return calls.map { answer(it.function, it.args) }
        }

        private fun text(e: JsonElement) = (e as JsonPrimitive).content

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            val arg0 = (args[0] as? JsonPrimitive)?.content
            if (noAnswerFor != null && (function == noAnswerFor || arg0 == noAnswerFor)) return RuleAnswer.NoAnswer("canned")
            return when (function) {
                // "<day><+/-n>": a canned echo; the real stepping is the rulebook's (`DailyOverviewLabelsTest`).
                "addCalendarDayKeys" -> RuleAnswer.Value(JsonPrimitive(text(args[0]) + (if (text(args[1]).startsWith("-")) "" else "+") + text(args[1])))
                "leaveHalfDayLabel" -> RuleAnswer.Value(JsonPrimitive("slot:" + text(args[0])))
                "siteMapLeaveSummary" -> RuleAnswer.Value(Json.parseToJsonElement(
                    """{"people":[{"name":"Ann","recordIds":["h1"]},{"name":"Bob","recordIds":["h3"]}]}""",
                ))
                else -> RuleAnswer.NoAnswer("not canned: $function")
            }
        }
    }

    @Test fun theDaysToLoadAreOneTrip() = runTest {
        // Today and the day picked are often the same day: it is asked once.
        val keys = Canned().overviewDaysToLoad(listOf("2026-12-09", "2026-12-09", "2026-12-20"))
        assertEquals(listOf("2026-12-09", "2026-12-09+1", "2026-12-09-1", "2026-12-20", "2026-12-20+1", "2026-12-20-1"), keys)
        assertEquals(listOf(listOf("addCalendarDayKeys", "addCalendarDayKeys", "addCalendarDayKeys", "addCalendarDayKeys")), trips)
    }

    @Test fun noDayStepAnswerLoadsOnlyTheDaysShown() = runTest {
        assertEquals(listOf("2026-12-09"), Canned(noAnswerFor = "addCalendarDayKeys").overviewDaysToLoad(listOf("2026-12-09")))
        assertEquals(1, trips.size)
    }

    @Test fun noDaysShownAskNothing() = runTest {
        assertEquals(emptyList<String>(), Canned().overviewDaysToLoad(emptyList()))
        assertEquals(0, trips.size)
    }

    private fun state(holidayIds: List<String>, holidays: List<String>): DailyOverviewState.Ready {
        val day = JsonObject(mapOf("holidayIds" to JsonArray(holidayIds.map(::JsonPrimitive))))
        val records = holidays.map { Json.parseToJsonElement(it).jsonObject }
        return DailyOverviewState.Ready(
            "2026-12-09", day, JsonObject(emptyMap()), records, emptyList(), emptyList(),
            bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0,
        )
    }

    @Test fun everyLeaveRowsSlotIsOneTrip() = runTest {
        val s = state(
            listOf("h1", "h2", "missing", "h3"),
            listOf("""{"id":"h1","timeSlot":"AM"}""", """{"id":"h2"}""", """{"id":"h3","timeSlot":"FULL DAY"}"""),
        )
        val rows = Canned().overviewLeaveRows(s, "Europe/London")!!
        // In the day's order, a listed id with no record left out, each row's slot its own answer, names from the summary.
        assertEquals(
            listOf(LeaveRow("h1", "Ann", "slot:AM"), LeaveRow("h2", null, "slot:"), LeaveRow("h3", "Bob", "slot:FULL DAY")),
            rows,
        )
        // The leave summary, then every slot in one trip (before: one trip per row, 1 + 3 here).
        assertEquals(listOf(listOf("siteMapLeaveSummary"), List(3) { "leaveHalfDayLabel" }), trips)
    }

    @Test fun oneMissingSlotIsNoLeaveAnswer() = runTest {
        val s = state(listOf("h1", "h3"), listOf("""{"id":"h1","timeSlot":"AM"}""", """{"id":"h3","timeSlot":"PM"}"""))
        assertNull(Canned(noAnswerFor = "PM").overviewLeaveRows(s, "Europe/London"))
    }

    @Test fun noLeaveAsksNothing() = runTest {
        assertEquals(emptyList<LeaveRow>(), Canned().overviewLeaveRows(state(emptyList(), emptyList()), "Europe/London"))
        assertEquals(0, trips.size)
    }
}
