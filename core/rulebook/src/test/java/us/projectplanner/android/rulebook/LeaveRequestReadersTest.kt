package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Book time off answers read back as the 1.123.0 pack gives them (node run of canonical-business.js, 14 Dec). */
class LeaveRequestReadersTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test fun aCheckWithNothingToSay() {
        assertEquals(LeaveRequestCheck(null, null), readLeaveRequestCheck(json("""{"refusal":null,"warning":null}""")))
    }

    @Test fun aRefusal() {
        val refusal = "One or more selected days already have an annual leave booking or request."
        assertEquals(LeaveRequestCheck(refusal, null), readLeaveRequestCheck(json("""{"refusal":"$refusal","warning":null}""")))
    }

    @Test fun aWarning() {
        val warning = "In Jan 2026 – Dec 2026 you have 0 days of annual leave left (after booked and pending), but this selection needs 2 days. You can still send it, and your line manager can allow it."
        assertEquals(LeaveRequestCheck(null, warning), readLeaveRequestCheck(json("""{"refusal":null,"warning":"$warning"}""")))
    }

    @Test fun aCheckOfAnotherShapeIsNoAnswer() {
        assertNull(readLeaveRequestCheck(json("""{"refusal":null}""")))
        assertNull(readLeaveRequestCheck(json("""{"refusal":1,"warning":null}""")))
        assertNull(readLeaveRequestCheck(json("""[]""")))
        assertNull(readLeaveRequestCheck(null))
    }

    @Test fun ranges() {
        assertEquals(
            listOf(HolidayRequestRange("2026-12-14", "2026-12-15", "FULL DAY"), HolidayRequestRange("2026-12-17", "2026-12-17", "AM")),
            readHolidayRequestRanges(json("""[{"startDayKey":"2026-12-14","endDayKey":"2026-12-15","timeSlot":"FULL DAY"},{"startDayKey":"2026-12-17","endDayKey":"2026-12-17","timeSlot":"AM"}]""")),
        )
        assertEquals(emptyList<HolidayRequestRange>(), readHolidayRequestRanges(json("[]")))
    }

    @Test fun rangesOfAnotherShapeAreNoAnswer() {
        assertNull(readHolidayRequestRanges(json("""[{"startDayKey":"2026-12-14","timeSlot":"AM"}]""")))
        assertNull(readHolidayRequestRanges(json("""{}""")))
        assertNull(readHolidayRequestRanges(null))
    }
}
