package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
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

    @Test fun anOvertimeRequestsTitle() = runTest {
        assertEquals("Overtime request · 26 Oct – 25 Nov", engine.overtimeRequestTitle("2026-10-26", "2026-11-25"))
    }
}
