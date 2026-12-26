package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// RULEBOOK 1.146.0 §26 (P276, P277): the words of the PAYE pages (current payrun, past payruns, custom date range, saved
// reports) and the order of the saved overtime reports. iOS writes the same words in Swift (`OvertimeViews.swift`,
// `PayeClaimsViews.swift`), so there is no iOS wrapper to name.

private fun JsonElement?.words(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun range(start: String, end: String) =
    JsonArray(listOf(JsonObject(mapOf("start" to JsonPrimitive(start), "end" to JsonPrimitive(end)))))

/** `PAYE_PAGES_COPY`. */
data class PayePagesCopy(
    val currentPayrun: String,
    val pastPayruns: String,
    val customRange: String,
    val noPastPayruns: String,
    val rangeStart: String,
    val rangeEnd: String,
    val savedOvertimeReports: String,
    val savedReportsForRange: String,
    val savedReportsFailed: String,
    /** A report whose server time is not back yet. */
    val savedReportSaving: String,
    /** Under a report whose bookings are still being read (1.194.2). */
    val savedReportChecking: String,
    /** Above a list of reports of which one could not be checked (1.194.2). */
    val savedReportsUnchecked: String,
    val waitingForApproval: String,
)

/** `PAYE_PAGES_COPY`; null when it, or one of its words, is missing. */
suspend fun RulebookEngine.payePagesCopy(): PayePagesCopy? {
    val copy = constant("PAYE_PAGES_COPY").valueOrNull() as? JsonObject ?: return null
    fun word(key: String) = copy[key].words()
    return PayePagesCopy(
        currentPayrun = word("currentPayrun") ?: return null,
        pastPayruns = word("pastPayruns") ?: return null,
        customRange = word("customRange") ?: return null,
        noPastPayruns = word("noPastPayruns") ?: return null,
        rangeStart = word("rangeStart") ?: return null,
        rangeEnd = word("rangeEnd") ?: return null,
        savedOvertimeReports = word("savedOvertimeReports") ?: return null,
        savedReportsForRange = word("savedReportsForRange") ?: return null,
        savedReportsFailed = word("savedReportsFailed") ?: return null,
        savedReportSaving = word("savedReportSaving") ?: return null,
        savedReportChecking = word("savedReportChecking") ?: return null,
        savedReportsUnchecked = word("savedReportsUnchecked") ?: return null,
        waitingForApproval = word("waitingForApproval") ?: return null,
    )
}

/** `payeRangeText({ start, end })`: "26 Oct – 25 Nov". iOS: `OvertimeScreenSupport.rangeTitle`. */
suspend fun RulebookEngine.payeRangeText(start: String, end: String): String? =
    call("payeRangeText", range(start, end), memo = true).valueOrNull().words()

/** `payeRangeButtonLabel(page)` (1.188.0): "View Overtime", "View Price work" or "View Expenses" under Custom date range; [page]: `overtime`, `priceWork` or `expense`. */
suspend fun RulebookEngine.payeRangeButtonLabel(page: String): String? =
    call("payeRangeButtonLabel", JsonArray(listOf(JsonPrimitive(page))), memo = true).valueOrNull().words()

/** `payePayrunPaidText(payDate)`: "Paid 25 Nov". iOS: the subtitle of `OvertimePastPayrunsView` and `PayeClaimsPastPayrunsView`. */
suspend fun RulebookEngine.payePayrunPaidText(payDate: String): String? =
    call("payePayrunPaidText", JsonArray(listOf(JsonPrimitive(payDate))), memo = true).valueOrNull().words()

/**
 * `overtimeReportsNewestFirst(reports)`: one person's saved overtime reports in the order the pages list them, a report
 * whose server time is not back yet last (P276). iOS sorts them in `FirebaseBackend.loadOvertimeReports`.
 */
suspend fun RulebookEngine.overtimeReportsNewestFirst(reports: List<JsonObject>): List<JsonObject>? =
    if (reports.size < 2) reports
    else (call("overtimeReportsNewestFirst", JsonArray(listOf(JsonArray(reports)))).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }

/** `overtimeRequestTitle({ start, end })`: "Overtime request · 26 Oct – 25 Nov". iOS writes it in `OvertimeRangesView` and `requestReviewCard`. */
suspend fun RulebookEngine.overtimeRequestTitle(start: String, end: String): String? =
    call("overtimeRequestTitle", range(start, end), memo = true).valueOrNull().words()
