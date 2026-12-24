package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The words of the PAYE pages against the real packed rulebook (RULEBOOK §26, P276). */
@RunWith(AndroidJUnit4::class)
class PayePagesRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun thePagesWordsRangesAndPaidDays() = runTest {
        assertEquals(
            PayePagesCopy(
                currentPayrun = "Current PAYE payrun", pastPayruns = "Past PAYE payruns", customRange = "Custom date range", noPastPayruns = "No past PAYE payruns yet.",
                rangeStart = "Start", rangeEnd = "End", savedOvertimeReports = "Saved overtime reports", savedReportsForRange = "Saved reports for this range",
                savedReportsFailed = "Saved reports could not be loaded.", savedReportSaving = "saving…", waitingForApproval = "Waiting for approval",
            ),
            engine.payePagesCopy(),
        )
        assertEquals("26 Oct – 25 Nov", engine.payeRangeText("2026-10-26", "2026-11-25"))
        assertEquals("Paid 25 Nov", engine.payePayrunPaidText("2026-11-25"))
    }

    /** Newest first; a report whose server time is not back yet is last (P276). */
    @Test fun savedOvertimeReportsAreNewestFirst() = runTest {
        fun report(id: String, atMs: Long?) = JsonObject(mapOf("id" to JsonPrimitive(id), "generatedAtMs" to JsonPrimitive(atMs)))
        val reports = listOf(report("a", 100), report("saving", null), report("b", 300))
        assertEquals(listOf("b", "a", "saving"), engine.overtimeReportsNewestFirst(reports)!!.map { it.text("id") })
        assertEquals(emptyList<JsonObject>(), engine.overtimeReportsNewestFirst(emptyList()))
    }

    /** The rulebook's own cases (1.172.0, P769): what a request line asks for, as `parseOvertimeRequestDocument` returns it. */
    private fun ask(action: String = "keep", cancel: Boolean = false, start: String? = null, end: String? = null, rate: Double? = null, before: Double = 2.0, after: Double = 2.0) = JsonObject(mapOf(
        "bookingId" to JsonPrimitive("b1"), "action" to JsonPrimitive(action), "cancel" to JsonPrimitive(cancel), "proposedStart" to JsonPrimitive(start),
        "proposedEnd" to JsonPrimitive(end), "proposedMultiplier" to JsonPrimitive(rate), "overtimeHoursBefore" to JsonPrimitive(before), "overtimeHoursAfter" to JsonPrimitive(after),
    ))
    private val shorter = ask("edit", start = "07:30", end = "17:00", after = 0.5)

    @Test fun whatARequestLineAsks() = runTest {
        assertEquals(
            listOf(
                "Confirmed as booked: 1.5h", "Changed to 07:30–17:00: 2h → 0.5h", "Changed to 07:30–18:00 at ×1.75: 2.25h → 2h",
                "Not worked — trim to 07:30–16:00: 2h → 0h", "Not worked — asks to remove the booking",
            ),
            engine.overtimeRequestLineTexts(listOf(
                ask(before = 1.5, after = 1.5), shorter, ask("edit", start = "07:30", end = "18:00", rate = 1.75, before = 2.25),
                ask("strike", start = "07:30", end = "16:00", after = 0.0), ask("strike", cancel = true, after = 0.0),
            )),
        )
        assertEquals(emptyList<String>(), engine.overtimeRequestLineTexts(emptyList()))
    }

    @Test fun whatALineSays() = runTest {
        fun line(start: String = "07:30", end: String = "18:00", window: String? = "07:30–16:00", asked: JsonObject? = null) = JsonObject(mapOf(
            "dayLabel" to JsonPrimitive("Tue 4 Nov"), "start" to JsonPrimitive(start), "end" to JsonPrimitive(end), "timeSlot" to JsonPrimitive("FULL DAY"),
            "figures" to JsonObject(mapOf("dayWindow" to JsonPrimitive(window))), "requestLine" to (asked ?: JsonNull),
        ))
        assertEquals(
            listOf(
                "Tue 4 Nov · 07:30–18:00 · day 07:30–16:00", "Tue 4 Nov · 07:30–18:00 (asked 07:30–17:00) · day 07:30–16:00",
                "Tue 4 Nov · 07:30–18:00", "Tue 4 Nov · FULL DAY · day 07:30–16:00",
            ),
            engine.overtimeLineDetailTexts(listOf(line(), line(asked = shorter), line(window = null), line(start = "", end = ""))),
        )
    }

    @Test fun anOvertimeRequestsTitle() = runTest {
        assertEquals("Overtime request · 26 Oct – 25 Nov", engine.overtimeRequestTitle("2026-10-26", "2026-11-25"))
    }
}
