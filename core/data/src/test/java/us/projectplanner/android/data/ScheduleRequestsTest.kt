package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * What the Schedule booking wizard asks the plan to book ([buildScheduleRequests]): each person's hours on each day,
 * with the custom times, and the stored overtime rate asked per day (`overtimeRateCreateControl`, then
 * `overtimeMultiplierCreateFields`, as iOS `createOtMultiplierOverride`). The rulebook's answers are the packed
 * script's ([SCHEDULE_REQUESTS_ANSWERS], generated with node from rulebook 1.124.0).
 */
open class ScheduleRequestsTest {
    protected open fun engine(): RulebookEngine = Canned(SCHEDULE_REQUESTS_ANSWERS)

    protected class Canned(answers: Map<String, String>) : RulebookEngine {
        private val parsed = answers.mapValues { Json.parseToJsonElement(it.value) }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun answer(key: String): RuleAnswer = parsed[key]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(key)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = answer("$function $args")
        override suspend fun batch(calls: List<RuleCall>) = calls.map { answer((if (it.constant) "#" else "") + "${it.function} ${it.args}") }
    }

    private val priced = ArrayList<Pair<ScheduleHoursChoice, List<String>>>()

    /** The wizard's pricing, scripted: the choice's own times (or 07:30–16:00 for a named slot) on each day. */
    private suspend fun price(choice: ScheduleHoursChoice, days: List<String>): List<ScheduleDayHours> {
        priced += choice to days
        return days.map { ScheduleDayHours(it, 8.0, "8", choice.start ?: "07:30", choice.end ?: "16:00") }
    }

    private suspend fun build(engine: RulebookEngine, selection: ScheduleBookingSelection) =
        buildScheduleRequests(engine, selection, "JOB-1", "jobs", "Site", JsonObject(emptyMap()), ZONE, ::price)

    @Test
    fun everyoneTakesTheCustomTimesAndTheRateIsStoredOnlyWhereItIsNotTheOrganisationsThatDay() = runTest {
        val custom = ScheduleHoursChoice(CUSTOM, "07:00", "17:00", breakRemoved = true, rate = 1.5)
        val requests = build(engine(), ScheduleBookingSelection(listOf(MONDAY, SATURDAY), listOf(ANN, BEN), custom))!!
        assertEquals(listOf("ann|$MONDAY", "ann|$SATURDAY", "ben|$MONDAY", "ben|$SATURDAY"), requests.map { it.requestId })
        for (r in requests) {
            assertEquals(CUSTOM, r.timeSlot)
            assertEquals("07:00", r.workStartTime)
            assertEquals("17:00", r.workEndTime)
            assertEquals(true, r.isBreakRemoved)
            assertEquals("07:00", r.summary?.startTime)
        }
        // ×1.5 is the organisation's weekday rate (no override stored) but not its Saturday rate (×2), so Saturday stores it.
        assertEquals(listOf(null, 1.5, null, 1.5), requests.map { it.otMultiplierOverride })
        // One choice: priced once, on both days.
        assertEquals(listOf(custom to listOf(MONDAY, SATURDAY)), priced)
    }

    @Test
    fun theSameRateIsAskedAgainForEachDay() = runTest {
        val custom = ScheduleHoursChoice(CUSTOM, "07:00", "17:00", rate = 2.0)
        val requests = build(engine(), ScheduleBookingSelection(listOf(MONDAY, SATURDAY), listOf(ANN), custom))!!
        // ×2 is above the weekday rate (stored) and is Saturday's own rate (not stored).
        assertEquals(listOf(2.0, null), requests.map { it.otMultiplierOverride })
    }

    @Test
    fun onePersonsOwnHoursOnOneDayAreBookedForThemAlone() = runTest {
        val shared = ScheduleHoursChoice("FULL DAY")
        val own = ScheduleHoursChoice(CUSTOM, "06:00", "14:00")
        val selection = ScheduleBookingSelection(
            listOf(MONDAY, TUESDAY), listOf(ANN, BEN), shared,
            overrides = mapOf(ScheduleBookingData.requestId("ben", TUESDAY) to own),
        )
        val requests = build(engine(), selection)!!.associateBy { it.requestId }
        assertEquals("FULL DAY", requests.getValue("ann|$TUESDAY").timeSlot)
        assertNull(requests.getValue("ann|$TUESDAY").workStartTime)
        assertEquals("FULL DAY", requests.getValue("ben|$MONDAY").timeSlot)
        assertEquals(CUSTOM, requests.getValue("ben|$TUESDAY").timeSlot)
        assertEquals("06:00", requests.getValue("ben|$TUESDAY").workStartTime)
        assertEquals("14:00", requests.getValue("ben|$TUESDAY").workEndTime)
        assertEquals(listOf(shared to listOf(MONDAY, TUESDAY), own to listOf(TUESDAY)), priced)
    }

    @Test
    fun noAnswerForTheRateIsNoRequestsSoNothingIsBookedWithoutIt() = runTest {
        val custom = ScheduleHoursChoice(CUSTOM, "07:00", "17:00", rate = 2.0)
        assertNull(build(Canned(emptyMap()), ScheduleBookingSelection(listOf(MONDAY), listOf(ANN), custom)))
        // A choice with no rate asks nothing.
        val plain = ScheduleHoursChoice(CUSTOM, "07:00", "17:00")
        assertEquals(1, build(Canned(emptyMap()), ScheduleBookingSelection(listOf(MONDAY), listOf(ANN), plain))?.size)
    }

    companion object {
        const val ZONE = "Europe/London"
        const val CUSTOM = "CUSTOM_HOURS"
        const val MONDAY = "2026-12-14"
        const val TUESDAY = "2026-12-15"
        const val SATURDAY = "2026-12-19"
        val ANN = SchedulablePerson("ann", "OP-A", listOf("OP-A"), "Ann", null, "Operative", null, false)
        val BEN = SchedulablePerson("ben", "OP-B", listOf("OP-B"), "Ben", null, "Operative", null, false)
    }
}
