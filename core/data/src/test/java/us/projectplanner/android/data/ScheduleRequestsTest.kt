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
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * What the Schedule booking wizard asks the plan to book ([buildScheduleRequests]): each person's hours on each day,
 * with the custom times, and the stored overtime rate asked per day (`overtimeRateCreateControl`, then
 * `overtimeMultiplierCreateFields`, as iOS `createOtMultiplierOverride`). The rulebook's answers are the packed
 * script's ([SCHEDULE_REQUESTS_ANSWERS], generated with node from rulebook 1.124.0). Where each person is booked is
 * `scheduleQuickAddTarget`'s answer ([TARGETS], written from the rulebook's source; the real rulebook gives the same on
 * the emulator, `ScheduleRequestsEngineTest`).
 */
open class ScheduleRequestsTest {
    protected open fun engine(): RulebookEngine = Canned(SCHEDULE_REQUESTS_ANSWERS + TARGETS)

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

    private suspend fun build(engine: RulebookEngine, selection: ScheduleBookingSelection, jobCollection: String = "projects") =
        buildScheduleRequests(engine, selection, "JOB-1", jobCollection, "Site", JsonObject(emptyMap()), ZONE, ::price)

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
        assertNull(build(Canned(TARGETS), ScheduleBookingSelection(listOf(MONDAY), listOf(ANN), custom)))
        // A choice with no rate asks nothing.
        val plain = ScheduleHoursChoice(CUSTOM, "07:00", "17:00")
        assertEquals(1, build(Canned(TARGETS), ScheduleBookingSelection(listOf(MONDAY), listOf(ANN), plain))?.size)
    }

    /**
     * Web `ScheduleOperativeForm` books a `kind: 'manager'` person in `managerSiteBookings` with the place and the job;
     * the rate and the times are stored the same way for both kinds.
     */
    @Test
    fun aManagerIsBookedAsAManagerAndAnOperativeAsAnOperative() = runTest {
        val custom = ScheduleHoursChoice(CUSTOM, "07:00", "17:00", breakRemoved = true, rate = 2.0)
        val (ann, max) = build(engine(), ScheduleBookingSelection(listOf(MONDAY), listOf(ANN, MAX), custom))!!
        assertEquals(BookingCollection.LABOUR, ann.collection)
        assertEquals("OP-A", ann.personId)
        assertNull(ann.locationType)
        assertEquals("JOB-1", ann.locationId)

        assertEquals(BookingCollection.MANAGER_SCHEDULE, max.collection)
        assertEquals("U-M", max.personId)
        assertEquals(listOf("U-M", "U-OLD"), max.personIds)
        assertEquals("project", max.locationType)
        assertEquals("JOB-1", max.locationId)
        assertEquals("projects", max.jobCollection)
        assertEquals(CUSTOM, max.timeSlot)
        assertEquals("07:00", max.workStartTime)
        assertEquals("17:00", max.workEndTime)
        assertEquals(true, max.isBreakRemoved)
        assertEquals(2.0, max.otMultiplierOverride!!, 0.0)
    }

    @Test
    fun onSmallWorksAManagersPlaceIsSmallWork() = runTest {
        val day = ScheduleBookingSelection(listOf(MONDAY), listOf(MAX), ScheduleHoursChoice("FULL DAY"))
        val request = build(engine(), day, jobCollection = "smallWorks")!!.single()
        assertEquals(BookingCollection.MANAGER_SCHEDULE, request.collection)
        assertEquals("small_work", request.locationType)
        assertEquals("smallWorks", request.jobCollection)
    }

    @Test
    fun noAnswerForWhereSomebodyIsBookedIsNoRequestsSoNobodyIsBookedAsTheWrongKind() = runTest {
        val day = ScheduleBookingSelection(listOf(MONDAY), listOf(ANN, MAX), ScheduleHoursChoice("FULL DAY"))
        assertNull(build(Canned(TARGETS - targetCall(MAX, "projects")), day))
        // The rulebook books nobody for one of them: nothing is guessed for them either.
        assertNull(build(Canned(TARGETS + (targetCall(MAX, "projects") to "null")), day))
    }

    companion object {
        const val ZONE = "Europe/London"
        const val CUSTOM = "CUSTOM_HOURS"
        const val MONDAY = "2026-12-14"
        const val TUESDAY = "2026-12-15"
        const val SATURDAY = "2026-12-19"
        val ANN = SchedulablePerson("ann", "OP-A", listOf("OP-A"), "Ann", null, "Operative", null, false)
        val BEN = SchedulablePerson("ben", "OP-B", listOf("OP-B"), "Ben", null, "Operative", null, false)
        val MAX = SchedulablePerson("max", "U-M", listOf("U-M", "U-OLD"), "Max", null, "Manager", null, false, kind = "manager")

        /** The question for one person: their own `schedulablePeople` entry, whichever of its ids is asked about. */
        fun targetCall(person: SchedulablePerson, jobCollection: String): String {
            val ids = person.personIds.joinToString(",", "[", "]") { "\"$it\"" }
            return """scheduleQuickAddTarget [{"personIds":$ids,"people":[{"id":"${person.personId}","kind":"${person.kind}",""" +
                """"name":"${person.name}","bookingIds":$ids}],"jobCollection":"$jobCollection"}]"""
        }

        val TARGETS: Map<String, String> = mapOf(
            targetCall(ANN, "projects") to """{"collection":"bookings","personId":"OP-A","locationType":null,"showNotes":true}""",
            targetCall(BEN, "projects") to """{"collection":"bookings","personId":"OP-B","locationType":null,"showNotes":true}""",
            targetCall(MAX, "projects") to """{"collection":"managerSiteBookings","personId":"U-M","locationType":"project","showNotes":false}""",
            targetCall(MAX, "smallWorks") to """{"collection":"managerSiteBookings","personId":"U-M","locationType":"small_work","showNotes":false}""",
        )
    }
}
