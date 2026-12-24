package us.projectplanner.android.ui.overview

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.overviewDayWords

/**
 * Daily Overview's per-update rulebook trips: the days to load (`addCalendarDayKeys` ±1 for each day shown) and the
 * page's own words (`overviewDayWords`) each go in one trip, with the same answers in the same order. The engine is canned (echoes, not the rule).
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
            val arg0 = (args.firstOrNull() as? JsonPrimitive)?.content
            if (noAnswerFor != null && (function == noAnswerFor || arg0 == noAnswerFor)) return RuleAnswer.NoAnswer("canned")
            return when (function) {
                // "<day><+/-n>": a canned echo; the real stepping is the rulebook's (`DailyOverviewLabelsTest`).
                "addCalendarDayKeys" -> RuleAnswer.Value(JsonPrimitive(text(args[0]) + (if (text(args[1]).startsWith("-")) "" else "+") + text(args[1])))
                "LEAVE_COVER_WARNING_TITLE" -> RuleAnswer.Value(JsonPrimitive("Half-day unbooked"))
                "JOB_SCHEDULE_LEGEND" -> RuleAnswer.Value(JsonArray(listOf(JsonPrimitive("Standard"), JsonPrimitive("Std + OT"))))
                "nameInitials" -> RuleAnswer.Value(JsonPrimitive("in:" + text(args[0])))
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

    /** The page's own words go in one trip, each name asked once. */
    @Test fun thePagesWordsAreOneTrip() = runTest {
        val words = Canned().overviewDayWords(listOf("Una Booked", "Ann Leave", "Una Booked"))!!
        assertEquals("Half-day unbooked", words.halfDayUnbookedTitle)
        assertEquals(listOf("Standard", "Std + OT"), words.legend)
        assertEquals(mapOf("Una Booked" to "in:Una Booked", "Ann Leave" to "in:Ann Leave"), words.initials)
        assertEquals(listOf(listOf("LEAVE_COVER_WARNING_TITLE", "JOB_SCHEDULE_LEGEND", "nameInitials", "nameInitials")), trips)
    }

    @Test fun oneMissingWordIsNoAnswer() = runTest {
        for (missing in listOf("LEAVE_COVER_WARNING_TITLE", "JOB_SCHEDULE_LEGEND", "nameInitials")) {
            assertNull(missing, Canned(noAnswerFor = missing).overviewDayWords(listOf("Una Booked")))
        }
    }
}
