package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PaymentRunRow
import us.projectplanner.android.rulebook.paymentRunScheduleRows
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.invoicingPeriod
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.parseInvoicing
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.weeklyReportDatesText

/** A report range: organisation day keys and the rulebook's text for them ("1–7 Dec"). */
data class ReportRange(val startDayKey: String, val endDayKey: String, val text: String)

sealed interface WeeklyReportState {
    data object Loading : WeeklyReportState
    data object RulesUnavailable : WeeklyReportState
    data class Ready(
        val todayKey: String,
        /** The organisation week holding today (`organizationWeekDayKeys`, Monday to Sunday). */
        val thisWeek: ReportRange,
        /** The week before it (`addCalendarDayKeys` −7). */
        val lastWeek: ReportRange,
        /** `invoicingPeriod` for today under the organisation's `parseInvoicing` settings. */
        val invoicingPeriod: ReportRange,
        val offline: Boolean,
        /** How the payment runs are set up, a row for each (`paymentRunScheduleRows`); none for a run with no days yet. */
        val paymentRuns: List<PaymentRunRow>,
    ) : WeeklyReportState
}

/**
 * The Weekly report's launch page, read only (RULEBOOK §7): the quick ranges. iOS: `WeeklyReportView` quick select
 * (`thisWeekRange` / `lastWeekRange`, which iOS works out in Swift; Android asks `organizationWeekDayKeys`) and the
 * invoicing period card (`InvoicingPeriodResolver` → `invoicingPeriod`, `scheduleRows` → `paymentRunScheduleRows`). [WeeklyReportGenerator] works the report itself out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WeeklyReportData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
) {
    private val zone get() = sources.zone

    fun ranges(): Flow<WeeklyReportState> =
        combine(sources.organizationDocument, sources.midnight) { doc, now -> doc to now }
            .mapLatest { (doc, now) -> build(doc, now) }
            .startedAgain(sources.org.asked) { it == WeeklyReportState.RulesUnavailable }
            .distinctUntilChanged()

    /** The text for any range the person picks (`weeklyReportDatesText`). */
    suspend fun text(startDayKey: String, endDayKey: String): String? = engine.weeklyReportDatesText(startDayKey, endDayKey)

    private suspend fun build(doc: Live, now: Long): WeeklyReportState {
        val unavailable = WeeklyReportState.RulesUnavailable
        if (doc !is Live.Rows) return unavailable
        // A missing organisation document reads as the default invoicing settings (iOS `?? .default`).
        val orgData = doc.items.firstOrNull()
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        val week = engine.organizationWeek(today, zone) ?: return unavailable
        val start = week.text("startDayKey") ?: return unavailable
        val end = week.text("endDayKey") ?: return unavailable
        val lastStart = engine.addCalendarDayKeys(start, -7) ?: return unavailable
        val lastEnd = engine.addCalendarDayKeys(end, -7) ?: return unavailable
        val invoicing = engine.parseInvoicing(orgData?.get("invoicing") as? JsonObject) ?: return unavailable
        val period = engine.invoicingPeriod(JsonObject(mapOf(
            "referenceIso" to JsonPrimitive(DailyOverviewInput.iso(now)),
            "timeZone" to JsonPrimitive(zone),
            "paymentRunMode" to (invoicing["paymentRunMode"] ?: JsonNull),
            "ranges" to (invoicing["paymentRunDateRanges"] ?: JsonArray(emptyList())),
            "recurringRunStartDay" to (invoicing["recurringRunStartDay"] ?: JsonNull),
            "recurringRunEndDay" to (invoicing["recurringRunEndDay"] ?: JsonNull),
        ))) ?: return unavailable
        val periodStart = period.text("startDayKey") ?: return unavailable
        val periodEnd = period.text("endDayKey") ?: return unavailable
        suspend fun range(a: String, b: String): ReportRange? = engine.weeklyReportDatesText(a, b)?.let { ReportRange(a, b, it) }
        return WeeklyReportState.Ready(
            todayKey = today,
            thisWeek = range(start, end) ?: return unavailable,
            lastWeek = range(lastStart, lastEnd) ?: return unavailable,
            invoicingPeriod = range(periodStart, periodEnd) ?: return unavailable,
            offline = doc.failedSources > 0,
            paymentRuns = engine.paymentRunScheduleRows(invoicing) ?: return unavailable,
        )
    }
}
