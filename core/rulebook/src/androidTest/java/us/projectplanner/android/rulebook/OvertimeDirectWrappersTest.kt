package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An admin's or manager's own ✓ ✕ ⚙ (#72) against the real packed rulebook: the writes, who hears of them and the words.
 */
@RunWith(AndroidJUnit4::class)
class OvertimeDirectWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val organization = objOf("{}")

    private fun booking(day: String, start: String, end: String, collection: String = "bookings") = objOf(
        """{"id":"b1","collection":"$collection","personId":"lee","dayKey":"$day","timeSlot":"CUSTOM_HOURS","workStartTime":"$start",
            "workEndTime":"$end","isBreakRemoved":false,"otMultiplierOverride":null,"status":"Confirmed","jobId":"j1","jobNumber":"J-100",
            "jobName":"High St"}""",
    )

    /** Tue 8 Dec 07:00–18:00: overtime either side of the working day (07:30–16:00). */
    private val long = booking("2026-12-08", "07:00", "18:00")
    /** Wed 9 Dec 17:00–19:00: all overtime. */
    private val evening = booking("2026-12-09", "17:00", "19:00")

    private suspend fun writes(booking: JsonObject, action: String) = answered(engine.overtimeDirectWrites(booking, objOf(action), "lee", organization, zone))

    private fun review(decision: String, print: String) =
        """{"docId":"lee_b1","fields":{"userId":"lee","bookingId":"b1","collection":"bookings","decision":"$decision","fingerprint":"$print",
            "reviewedBy":"lee","requestId":null}}"""

    @Test fun aTickWritesOnlyTheReview() = runTest {
        assertEquals(
            objOf(
                """{"bookingWrite":null,"bookingDelete":null,
                    "reviewWrite":${review("approved", "2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed")},"hoursChanged":false}""",
            ),
            writes(long, """{"action":"approve"}""").value,
        )
    }

    @Test fun aCrossTrimsToTheWorkingDay() = runTest {
        assertEquals(
            objOf(
                """{"bookingWrite":{"collection":"bookings","bookingId":"b1","set":{"workStartTime":"07:30","workEndTime":"16:00"},"remove":[]},
                    "bookingDelete":null,"reviewWrite":${review("trimmed", "2026-12-08|CUSTOM HOURS|07:30|16:00|||confirmed")},"hoursChanged":true}""",
            ),
            writes(long, """{"action":"strike"}""").value,
        )
    }

    @Test fun aCrossOnAllOvertimeRemovesTheBooking() = runTest {
        assertEquals(
            objOf(
                """{"bookingWrite":null,"bookingDelete":{"collection":"bookings","bookingId":"b1",
                      "tombstone":{"bookingId":"b1","collection":"bookings","deletedBy":"lee","deletedFrom":"android"}},
                    "reviewWrite":${review("deleted", "2026-12-09|CUSTOM HOURS|17:00|19:00|||confirmed")},"hoursChanged":true}""",
            ),
            writes(evening, """{"action":"strike"}""").value,
        )
    }

    @Test fun aCogChangesTheTimesAndTheRate() = runTest {
        val answer = writes(long, """{"action":"edit","start":"07:30","end":"17:00","multiplier":2}""").value!!
        assertEquals(
            objOf("""{"collection":"bookings","bookingId":"b1","set":{"workStartTime":"07:30","workEndTime":"17:00","otMultiplierOverride":2},"remove":[]}"""),
            answer["bookingWrite"],
        )
        assertEquals("edited", ((answer["reviewWrite"] as JsonObject)["fields"] as JsonObject).text("decision"))
        assertEquals(JsonPrimitive(true), answer["hoursChanged"])
    }

    /** A site booking cannot be removed from here, and a finish that is not a time is refused: answered, with no writes. */
    @Test fun notAllowedIsAnAnswerNotAMissingOne() = runTest {
        assertNull(writes(booking("2026-12-09", "17:00", "19:00", "managerSiteBookings"), """{"action":"strike"}""").value)
        assertNull(writes(long, """{"action":"edit","start":"07:30","end":"","multiplier":null}""").value)
    }

    @Test fun theJobsManagersAreToldInTheRulebooksWords() = runTest {
        val owner = objOf("""{"id":"lee","firstName":"Lee","surname":"Jones","role":"manager","isActive":true}""")
        val roster = listOf(owner, objOf("""{"id":"max","firstName":"Max","surname":"Boss","role":"manager","isActive":true}"""))
        assertEquals(listOf("max"), engine.bookingHoursChangedRecipients(owner, listOf("lee", "max"), roster))
        assertEquals(
            objOf(
                """{"type":"booking_hours_changed_by_owner","title":"Hours changed",
                    "message":"Lee Jones changed the hours of their booking on 2026-12-08 (J-100).","relatedId":"b1","dayKey":"2026-12-08"}""",
            ),
            engine.bookingHoursChangedNotice(owner, long, removed = false),
        )
        assertEquals(
            "Lee Jones removed their booking on 2026-12-09 (J-100) (overtime not worked).",
            engine.bookingHoursChangedNotice(owner, evening, removed = true)?.text("message"),
        )
    }

    @Test fun aBookingChangedMeanwhileHasTheRulebooksWords() = runTest {
        assertEquals("Somebody else changed this booking in the meantime. Nothing was saved. Look at it and try again.", engine.overtimeBookingChangedMeanwhileMessage())
        assertEquals("one that is gone is not the one on screen", listOf(true), engine.overtimeLinesStale(listOf("2026-12-09|CUSTOM HOURS|17:00|19:00|||confirmed" to null)))
        assertEquals(listOf(true), engine.overtimeBookingsAreTheirs(listOf(evening), listOf("lee")))
        assertEquals("one somebody else has now", listOf(false), engine.overtimeBookingsAreTheirs(listOf(evening), listOf("max")))
        assertEquals("a refused read", OfflineRefusalDecision.REFUSE_PERMISSION, engine.offlineDeleteRefusalDecision("permission-denied"))
    }
}
