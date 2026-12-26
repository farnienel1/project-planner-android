package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
                savedReportsFailed = "Saved reports could not be loaded.", savedReportSaving = "saving…",
                savedReportChecking = "Checking for changes…",
                savedReportsUnchecked = "We could not check whether bookings have changed since these reports were made. You can still download them.", waitingForApproval = "Waiting for approval",
            ),
            engine.payePagesCopy(),
        )
        assertEquals("26 Oct – 25 Nov", engine.payeRangeText("2026-10-26", "2026-11-25"))
        assertEquals("Paid 25 Nov", engine.payePayrunPaidText("2026-11-25"))
    }

    /** The button under Custom date range (1.188.0, point 148): every sample of the contract. */
    @Test fun theCustomRangeButtonSaysWhatItOpens() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"]?.jsonPrimitive?.content == "payeRangeButtonLabel" }
        assertEquals(3, samples.size)
        for (sample in samples) assertEquals(sample.getValue("expected").jsonPrimitive.content, engine.payeRangeButtonLabel(sample.getValue("input").jsonPrimitive.content))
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
                "Tue 4 Nov · 07:30–18:00", "Tue 4 Nov · Full day · day 07:30–16:00",
            ),
            engine.overtimeLineDetailTexts(listOf(line(), line(asked = shorter), line(window = null), line(start = "", end = ""))),
        )
    }

    /** What a line with no times says in place of them: the shift's words, every sample of the contract. */
    @Test fun aShiftIsSaidInWordsAsTheContract() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"]?.jsonPrimitive?.content == "bookingShiftLabel" }
        assertTrue("samples: ${samples.size}", samples.size >= 11)
        assertEquals(samples.map { it.getValue("expected").jsonPrimitive.content }, engine.bookingShiftLabels(samples.map { it.getValue("input").jsonPrimitive.contentOrNull }))
        assertEquals(emptyList<String>(), engine.bookingShiftLabels(emptyList()))
    }

    /**
     * Every sample of the contract (1.175.0, P97): all of a person's waiting requests, and those that share a day with a range,
     * newest first and one with no time last; answered and withdrawn ones are out.
     */
    @Test fun theRequestsStillWaitingReadAsTheContract() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"]?.jsonPrimitive?.content == "overtimePendingRequests" }
        assertTrue("the contract has samples with and without a range", samples.size >= 3)
        for (sample in samples) {
            // One argument is stored as "input", several as "args".
            val args = sample["args"]?.jsonArray
            val requests = (args?.get(0) ?: sample.getValue("input")).jsonArray.map { it.jsonObject }
            val range = args?.get(1)?.jsonObject?.let { it.text("start")!! to it.text("end")!! }
            assertEquals(sample.text("name"), sample.getValue("expected").jsonArray.map { it.jsonObject }, engine.overtimePendingRequests(requests, range))
        }
        assertEquals(emptyList<JsonObject>(), engine.overtimePendingRequests(emptyList(), "2026-12-01" to "2026-12-15"))
    }

    /** A page is asked about by its days, not by the bookings: a request that touches it by one day is on it. */
    @Test fun aWaitingRequestIsOnEveryPageItSharesADayWith() = runTest {
        val request = objOf("""{"id":"r1","status":"pending","rangeStart":"2026-11-26","rangeEnd":"2026-12-25","createdAtMs":1,"lines":[]}""")
        suspend fun on(start: String, end: String) = engine.overtimePendingRequests(listOf(request), start to end)!!.map { it.text("id") }
        assertEquals(listOf("r1"), on("2026-12-25", "2027-01-25"))
        assertEquals(listOf("r1"), on("2026-10-26", "2026-11-26"))
        assertEquals(emptyList<String>(), on("2026-12-26", "2027-01-25"))
        assertEquals(emptyList<String>(), on("2026-10-26", "2026-11-25"))
    }

    @Test fun anOvertimeRequestsTitle() = runTest {
        assertEquals("Overtime request · 26 Oct – 25 Nov", engine.overtimeRequestTitle("2026-10-26", "2026-11-25"))
    }
}
