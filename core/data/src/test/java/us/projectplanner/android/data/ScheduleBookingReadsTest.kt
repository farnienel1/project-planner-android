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
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * What the Schedule booking wizard reads before it asks for a plan (S5): the stored bookings near the days, as the
 * plan's reader reads them ([readExistingBookings]), and whether the booking downloads reach the days yet
 * ([bookingsCover]). The rulebook's answers are the packed script's ([SCHEDULE_READS_ANSWERS], generated with node
 * from rulebook 1.124.0).
 */
open class ScheduleBookingReadsTest {
    protected open fun engine(): RulebookEngine = Canned(SCHEDULE_READS_ANSWERS)

    protected class Canned(answers: Map<String, String>) : RulebookEngine {
        private val parsed = answers.mapValues { Json.parseToJsonElement(it.value) }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun answer(key: String): RuleAnswer = parsed[key]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(key)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = answer("$function $args")
        override suspend fun batch(calls: List<RuleCall>) = calls.map { answer((if (it.constant) "#" else "") + "${it.function} ${it.args}") }
    }

    /** The plan's reader, scripted per booking id: a booking, rejected (a null value), or no answer (null). */
    private class Reader(val answers: Map<String, Answered<BookingSaveExisting>?>) : BookingSaving {
        override suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String?): BookingSavePlan? = null
        override suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String) = answers[id]
        override suspend fun save(session: Session, read: suspend (kept: Set<String>) -> BookingSaveInput?): BookingSaveReport = error("never saved")
    }

    private fun booking(id: String) = BookingSaveExisting(id = id, collection = BookingCollection.LABOUR, personId = "OP-1", dayKey = MONDAY, timeSlot = "FULL DAY")
    private fun candidate(id: String) = ExistingCandidate(BookingCollection.LABOUR, id, JsonObject(emptyMap()), mayDelete = false)

    @Test
    fun aBookingTheReaderRejectsIsLeftOutAndTheRestAreRead() = runTest {
        val reader = Reader(mapOf("B-1" to Answered(booking("B-1")), "B-2" to Answered(null), "B-3" to Answered(booking("B-3"))))
        val read = readExistingBookings(reader, listOf(candidate("B-1"), candidate("B-2"), candidate("B-3")), ZONE)
        assertEquals(listOf("B-1", "B-3"), read?.map { it.id })
    }

    @Test
    fun noAnswerForAnyBookingIsNoListSoNothingIsPlannedWithoutIt() = runTest {
        val reader = Reader(mapOf("B-1" to Answered(booking("B-1")), "B-2" to null))
        assertNull(readExistingBookings(reader, listOf(candidate("B-1"), candidate("B-2")), ZONE))
    }

    @Test
    fun theBookingsCoverTheDaysOnlyOnceTheDownloadReachesTheDayBefore() = runTest {
        val engine = engine()
        val days = listOf(MONDAY, TUESDAY)
        // The whole collection, or a download from the Sunday before: covered.
        assertEquals(true, bookingsCover(engine, listOf(DownloadStart.From(null), DownloadStart.From(null)), days, false, ZONE))
        assertEquals(true, bookingsCover(engine, listOf(DownloadStart.From(THURSDAY_10_MS), DownloadStart.From(null)), days, false, ZONE))
        // From Monday itself: an overnight booking from Sunday could reach in, so not yet (loading).
        assertEquals(false, bookingsCover(engine, listOf(DownloadStart.From(MONDAY_MS), DownloadStart.From(null)), days, false, ZONE))
        // A download not started yet is still loading.
        assertEquals(false, bookingsCover(engine, listOf(null, DownloadStart.From(null)), days, false, ZONE))
        // The rulebook gave no answer for moving it back: "Couldn't load the rules — try again".
        assertNull(bookingsCover(engine, listOf(DownloadStart.From(MONDAY_MS), DownloadStart.From(null)), days, true, ZONE))
        // No answer for the check itself.
        assertNull(bookingsCover(Canned(emptyMap()), listOf(DownloadStart.From(MONDAY_MS), DownloadStart.From(null)), days, false, ZONE))
    }

    companion object {
        const val ZONE = "Europe/London"
        const val MONDAY = "2026-12-14"
        const val TUESDAY = "2026-12-15"
        /** 2026-12-14T00:00:00Z, Monday's start in London. */
        const val MONDAY_MS = 1797206400000L
        /** 2026-12-10T00:00:00Z, the Thursday before. */
        const val THURSDAY_10_MS = 1796860800000L
    }
}
