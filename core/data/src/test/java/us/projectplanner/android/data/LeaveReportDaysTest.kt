package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The leave report's figures out of `leaveReportRows`' answer: one that is missing or not a number is no answer, never a guess. */
class LeaveReportDaysTest {
    private fun days(report: String) = leaveReportDays(Json.parseToJsonElement(report).jsonObject)

    @Test fun theTotalThenEachRow() {
        assertEquals(listOf(3.5, 3.0, 0.5), days("""{"totalDays":3.5,"rows":[{"id":"h1","days":3},{"id":"h2","days":0.5}]}"""))
        assertEquals(listOf(0.0), days("""{"totalDays":0,"rows":[]}"""))
        // No year chosen: no report, and its total is none.
        assertEquals(listOf(0.0), leaveReportDays(null))
    }

    @Test fun aFigureThatIsNotANumberIsNoAnswer() {
        assertNull(days("""{"totalDays":"x","rows":[{"days":1}]}"""))
        assertNull(days("""{"totalDays":"3","rows":[{"days":3}]}"""))
        assertNull(days("""{"rows":[{"days":3}]}"""))
        assertNull(days("""{"totalDays":3,"rows":[{"days":null}]}"""))
        assertNull(days("""{"totalDays":3,"rows":[{}]}"""))
        assertNull(days("""{"totalDays":3}"""))
    }
}
