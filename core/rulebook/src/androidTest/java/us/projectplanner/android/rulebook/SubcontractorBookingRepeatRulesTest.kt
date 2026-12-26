package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** SubcontractorBookingRepeatRules.kt and `LEAVE_NOTE_HINT` (RULEBOOK §37 and §9, 1.192.0) against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class SubcontractorBookingRepeatRulesTest {
    private val engine get() = TestEngine.engine

    private fun booking(id: String, day: String, more: String = "") = objOf(
        """{"id":"$id","subcontractorId":"F1","projectId":"J1","dayKey":"$day","timeSlot":"FULL DAY","bookedContactIds":["C1"],"bookedOperativeNames":["Sam Steele"]$more}""",
    )

    @Test fun aRepeatIsLeftOutAndThePressesOwnBookingIsSaved() = runTest {
        val press = listOf(booking("A", "2027-02-01"), booking("B", "2027-02-02"), booking("C", "2027-02-03"))
        val plan = engine.subcontractorBookingSavePlan(press, listOf(booking("a", "2027-02-01"), booking("X", "2027-02-02", ""","status":"Confirmed"""")))
        assertEquals(SubcontractorBookingSavePlan(create = listOf("C"), alreadySaved = listOf("A"), skipSame = listOf("B"), message = null), plan)
    }

    @Test fun whenEveryDayIsARepeatTheRulebookSaysWhy() = runTest {
        val plan = engine.subcontractorBookingSavePlan(listOf(booking("A", "2027-02-01")), listOf(booking("X", "2027-02-01")))!!
        assertEquals(emptyList<String>() to listOf("A"), plan.create to plan.skipSame)
        assertEquals("This sub contractor is already booked on this job at these times.", plan.message)
        val cancelled = engine.subcontractorBookingSavePlan(listOf(booking("A", "2027-02-01")), listOf(booking("X", "2027-02-01", ""","status":"Cancelled"""")))!!
        assertEquals("a cancelled booking is no repeat", listOf("A"), cancelled.create)
    }

    /** What the app gives: the booking as its create builder is asked for it, and a stored one as its reader gives it. */
    @Test fun aStoredBookingIsComparedAsItsReaderGivesIt() = runTest {
        val dateMs = engine.organizationDayStartMs("2027-02-01", "Europe/London")!!
        val stored = engine.parseSubcontractorBookings(
            listOf(StoredDocument("X", objOf("""{"subcontractorId":"f1","projectId":"J1","date":"${java.time.Instant.ofEpochMilli(dateMs)}","timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"14:00","status":"Confirmed","bookedContactIds":[],"bookedOperativeNames":[]}"""))),
            "Europe/London",
        )!!
        fun asked(end: String) = objOf(
            """{"id":"A","subcontractorId":"F1","projectId":"J1","jobCollection":"projects","dateMs":$dateMs,"createdAtMs":1,"bookedBy":"Ada","isBreakRemoved":false,"dayKey":"2027-02-01","timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"$end","bookedContactIds":[],"bookedOperativeNames":[]}""",
        )
        assertEquals(listOf("A"), engine.subcontractorBookingSavePlan(listOf(asked("14:00")), stored)!!.skipSame)
        assertEquals("other hours", listOf("A"), engine.subcontractorBookingSavePlan(listOf(asked("15:00")), stored)!!.create)
    }

    @Test fun theWordsAreTheRulebooks() = runTest {
        assertEquals(
            "It is not known yet whether this booking was saved. Check your connection, then confirm it again: the same booking is never made twice.",
            engine.subcontractorBookingUnknownMessage(),
        )
        assertEquals("Please don't write medical details here.", engine.leaveNoteHint())
    }
}
