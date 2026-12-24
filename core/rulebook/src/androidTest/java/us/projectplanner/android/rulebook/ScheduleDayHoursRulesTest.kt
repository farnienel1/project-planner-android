package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * My Schedule's "Total hours" wrappers (ScheduleDayHoursRules.kt) against the real packed rulebook. Expected values are
 * worked out by hand from web `lib/canonical` (`payrollHours.ts`, `bookingHoursText.ts`): a 07:30–16:00 day less its
 * 30 minute break is 8 hours; 16:00–18:00 at × 1.5 adds 3.
 */
@RunWith(AndroidJUnit4::class)
class ScheduleDayHoursRulesTest {
    private val engine get() = TestEngine.engine
    private val policy = objOf(
        """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,
            "breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5}""",
    )

    private fun day(bookings: String, results: List<JsonObject> = emptyList(), dayKey: String = "2026-12-16") =
        ScheduleDayHoursInput(dayKey, listOf("OP1"), objsOf(bookings), policy, results)

    /** The pay rule's own answer for a booking of these times on Wednesday 16 December, as My Schedule passes it on. */
    private suspend fun paid(from: String, to: String): JsonObject = engine.payrollHoursResult(
        objOf("""{"id":"$from","dayKey":"2026-12-16","timeSlot":"CUSTOM","workStartTime":"$from","workEndTime":"$to"}"""), "2026-12-16", policy, "Europe/London",
    )!!

    @Test fun aDayWithOvertimeAnEmptyDayAndAPaidBreak() = runTest {
        val long = day(
            """[{"id":"b1","dayKey":"2026-12-16","personId":"OP1","timeSlot":"CUSTOM","workStartTime":"07:30","workEndTime":"18:00"}]""",
            listOf(paid("07:30", "18:00")),
        )
        val paidBreak = day("[]").copy(policy = objOf(policy.toString().dropLast(1) + ""","breakPaid":true}"""))
        val answers = engine.scheduleDayHours(listOf(long, day("[]"), paidBreak), "Europe/London")!!
        assertEquals(
            DayTotalHours("11", "07:30", "16:00", "8", "incl. 2h OT × 1.5 = 3h", ScheduleDayBreak("30", "12:00", "12:30", 720, 750)),
            answers[0],
        )
        assertEquals("0", answers[1].totalText)
        assertNull(answers[1].overtimeText)
        // A paid break takes nothing off: 8.5 hours, and no break line.
        assertEquals("8.5", answers[2].paidDayText)
        assertNull(answers[2].unpaidBreak)
        assertEquals(emptyList<DayTotalHours>(), engine.scheduleDayHours(emptyList(), "Europe/London"))
    }

    /** 05:30–07:30 and 16:00–18:00 are 2 hours each at × 1.5; the day between them has none (P688, known issue #678 (1)). */
    @Test fun aDayOfSeveralBookingsAddsTheirOvertime() = runTest {
        val three = day("[]", listOf(paid("05:30", "07:30"), paid("07:30", "16:00"), paid("16:00", "18:00")))
        assertEquals(listOf("incl. 4h OT × 1.5 = 6h", null), engine.scheduleDayHours(listOf(three, day("[]", listOf(paid("07:30", "16:00")))), "Europe/London")!!.map { it.overtimeText })
    }

    /** One rate, a break worked in it, two rates, none, three minutes, only the break: the contract's words. */
    @Test fun everyOvertimeSampleReadsAsTheContract() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"]?.jsonPrimitive?.content == "dayOvertimeIncludedText" }
        assertTrue("the contract has samples", samples.size >= 6)
        // A sample's empty place (no answer for a booking) is one My Schedule never sends: without an answer it shows no page.
        val days = samples.map { sample -> day("[]", sample.getValue("input").jsonArray.filterIsInstance<JsonObject>()) }
        assertEquals(
            samples.map { it.getValue("name").jsonPrimitive.content to it.getValue("expected").jsonPrimitive.content.ifEmpty { null } },
            samples.map { it.getValue("name").jsonPrimitive.content }.zip(engine.scheduleDayHours(days, "Europe/London")!!.map { it.overtimeText }),
        )
    }

    @Test fun leaveSlotsAreTheRulebooksThree() = runTest {
        assertEquals(listOf("AM", "PM", "FULL DAY", "FULL DAY"), listOf("morning", "pm", "full_day", null).map { engine.normalizeHolidayTimeSlot(it) })
    }
}
