package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PaymentRunRow
import us.projectplanner.android.rulebook.PlannedQuery

/**
 * The Weekly report page when the rulebook does not say how the payment runs are set up: "Couldn't load the rules — try
 * again" (`WeeklyReportContentTest.noRulesSaysSo` checks the words), never a card without its runs. The rulebook's answers
 * are stand-ins; the real rules run on the emulator (`ScheduleDataTest`).
 */
class WeeklyReportDataTest {
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
    private val session = Session("u1", null, "o1", "TEST", "UTC", "admin", json("""{"id":"u1"}""").jsonObject, JsonObject(emptyMap()))

    /** Everything the page asks but `paymentRunScheduleRows`. */
    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "dayKeyInOrganizationZone" to { _ -> JsonPrimitive("2026-12-08") },
        "organizationDayStartMs" to { _ -> JsonPrimitive(86_400_000L) },
        "organizationWeekDayKeys" to { _ -> json("""{"startDayKey":"2026-12-07","endDayKey":"2026-12-13"}""") },
        "addCalendarDayKeys" to { _ -> JsonPrimitive("2026-12-01") },
        "parseInvoicing" to { _ -> json("""{"paymentRunMode":"date_ranges","paymentRunDateRanges":[{"startDay":1,"endDay":15}]}""") },
        "invoicingPeriod" to { _ -> json("""{"startDayKey":"2026-12-01","endDayKey":"2026-12-15"}""") },
        "weeklyReportDatesText" to { a -> JsonPrimitive(a.joinToString(" to ") { (it as JsonPrimitive).content }) },
    )

    private object Listener : PlannedListener {
        override val retryAsks = MutableSharedFlow<Unit>()
        private val none = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = none
        override fun listenUsers(organizationId: String) = none
        override fun listenOrganization(organizationId: String) = none
        override fun listenDocument(path: String) = none
    }

    /** What the page shows when `paymentRunScheduleRows` answers [runs]; null: it gives no answer. */
    private suspend fun TestScope.page(runs: String?): WeeklyReportState {
        val engine = CannedEngine(if (runs == null) rules else rules + ("paymentRunScheduleRows" to { _ -> json(runs) }))
        val org = OrganizationData(engine, Listener, session, flowOf(null), flowOf(listOf("2026-12-08")), backgroundScope, nowMs = { 0L })
        val state = WeeklyReportData(engine, ScheduleSources(engine, org, Listener, session, backgroundScope, { 0L })).ranges().first()
        assertTrue("the page asks the rulebook for the runs", "paymentRunScheduleRows" in engine.calls)
        return state
    }

    @Test fun noAnswerForThePaymentRunsIsRulesUnavailable() = runTest {
        // Answered: the same page is ready, so below only the payment runs are missing.
        val ready = page("""[{"label":"Period 1","text":"1st – 15th of each month"}]""") as WeeklyReportState.Ready
        assertEquals(listOf(PaymentRunRow("Period 1", "1st – 15th of each month")), ready.paymentRuns)
        assertEquals("2026-12-01" to "2026-12-15", ready.invoicingPeriod.startDayKey to ready.invoicingPeriod.endDayKey)

        assertEquals("no answer", WeeklyReportState.RulesUnavailable, page(null))
        assertEquals("null is no list", WeeklyReportState.RulesUnavailable, page(JsonNull.toString()))
        assertEquals("a run without its words", WeeklyReportState.RulesUnavailable, page("""[{"label":"Period 1"}]"""))
    }

    /** No run has its days yet: an answer, and the page stays. */
    @Test fun noRunSetUpYetIsAnAnswer() = runTest {
        assertEquals(emptyList<PaymentRunRow>(), (page("[]") as WeeklyReportState.Ready).paymentRuns)
    }
}
