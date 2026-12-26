package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/*
 * RULEBOOK 1.190.0 §8: the timesheet and export rules of the owner's list of 26 Dec (web: `TimesheetPeriodPage`,
 * `TimesheetsScreen`). iOS takes them in its own session.
 */

// MARK: - ⚙ a line's amount (point 6)

/** What `timesheetReviewAmountTyped` read: [amount], or [error], why it is no amount. */
data class TimesheetTypedAmount(val amount: Double?, val error: String?)

/** `timesheetReviewAmountTyped(typed)`: the new amount in the ⚙ box; an empty box is refused, 0 is an amount. */
suspend fun RulebookEngine.timesheetReviewAmountTyped(typed: String): TimesheetTypedAmount? {
    val row = ask("timesheetReviewAmountTyped", JsonPrimitive(typed)) as? JsonObject ?: return null
    val amount = (row["amount"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    val error = row["error"].string()
    return if ((amount == null) == (error == null)) null else TimesheetTypedAmount(amount, error)
}

// MARK: - Export (points 10, 11, 13)

/** Whether an export email is asked for once more, and after how long. */
data class ExportEmailRetry(val askAgain: Boolean, val waitMs: Long)

/**
 * `timesheetExportEmailRetry({ status, retryAfter, sends, nowMs })`: after an answer that is not a send. [status] null: no
 * answer; [retryAfter] the answer's header as it came. The same request id each time.
 */
suspend fun RulebookEngine.timesheetExportEmailRetry(status: Int?, retryAfter: String?, sends: Int, nowMs: Long): ExportEmailRetry? {
    val row = ask("timesheetExportEmailRetry", JsonObject(mapOf(
        "status" to (status?.let(::JsonPrimitive) ?: JsonNull), "retryAfter" to JsonPrimitive(retryAfter),
        "sends" to JsonPrimitive(sends), "nowMs" to JsonPrimitive(nowMs),
    ))) as? JsonObject ?: return null
    return ExportEmailRetry(row["askAgain"].bool() ?: return null, (row["waitMs"] as? JsonPrimitive)?.longOrNull ?: return null)
}

/** `timesheetExportTaxNumbersUnreadText(names)`: whose PDF is without the tax numbers that were asked for; "" for nobody. */
suspend fun RulebookEngine.timesheetExportTaxNumbersUnreadText(names: List<String>): String? =
    ask("timesheetExportTaxNumbersUnreadText", JsonArray(names.map(::JsonPrimitive))).string()

// MARK: - A declined entry added again (points 14, 15)

/**
 * `timesheetDeclinedEntryNotices({ subject, before, after, periodStartDayKey, timeZone, revision, currency, roster })`: the
 * inbox rows for whoever signs, when the person's saved change brought back an entry like one that was declined. [before] is
 * the sheet as they had it, [after] as it was saved, both as `timesheetLoadedSheet` reads them. Empty: nobody is told.
 */
suspend fun RulebookEngine.timesheetDeclinedEntryNotices(
    subject: JsonObject, before: JsonObject, after: JsonObject, periodStartDayKey: String, timeZone: String, revision: Int?, currency: String?, roster: List<JsonObject>,
): List<JsonObject>? {
    val rows = ask("timesheetDeclinedEntryNotices", JsonObject(mapOf(
        "subject" to subject, "before" to before, "after" to after, "periodStartDayKey" to JsonPrimitive(periodStartDayKey), "timeZone" to JsonPrimitive(timeZone),
        "revision" to JsonPrimitive(revision), "currency" to JsonPrimitive(currency), "roster" to JsonArray(roster),
    ))) as? JsonArray ?: return null
    return rows.map { it as? JsonObject ?: return null }
}

// MARK: - Days, lists and late extras (points 20, 22, 24, 29)

/**
 * `timesheetDayAdjustmentRows({ sheet, lines, timeZone, currency })`: the days the line manager changed or removed, under
 * [timesheetEntryAdjustmentRows]'. [sheet] holds `payrollLineReviews`; [lines] are the period's worked lines, at their amounts before the
 * decision.
 */
suspend fun RulebookEngine.timesheetDayAdjustmentRows(sheet: JsonObject, lines: JsonArray, timeZone: String, currency: String): List<TimesheetEntryAdjustment>? {
    val rows = ask("timesheetDayAdjustmentRows", JsonObject(mapOf(
        "sheet" to sheet, "lines" to lines, "timeZone" to JsonPrimitive(timeZone), "currency" to JsonPrimitive(currency),
    ))) as? JsonArray ?: return null
    return rows.map { raw ->
        val row = raw as? JsonObject ?: return null
        val detail = row["detail"].string()
        if (detail == null && row["detail"] !is JsonNull) return null
        TimesheetEntryAdjustment(row["title"].string() ?: return null, row["decision"].string() ?: return null, detail)
    }
}

/**
 * `payRunListStartDayKey({ createdAt, storedDayKeys, timeZone })`: the first day a list of pay runs goes back to — the day
 * the organisation was made ([createdAt] as stored), else the earliest of [storedDayKeys]; [Answered.value] null when neither is known.
 */
suspend fun RulebookEngine.payRunListStartDayKey(createdAt: JsonElement?, storedDayKeys: List<String?>, timeZone: String): Answered<String>? =
    when (val answer = ask("payRunListStartDayKey", JsonObject(mapOf(
        "createdAt" to (createdAt ?: JsonNull), "storedDayKeys" to JsonArray(storedDayKeys.map(::JsonPrimitive)), "timeZone" to JsonPrimitive(timeZone),
    )))) {
        JsonNull -> Answered(null)
        else -> answer.string()?.let { Answered(it) }
    }

/**
 * `timesheetLateExtrasDecidable(sheet, { viewerIsReviewer, waitingFor })`: whether a reviewer may decide the sheet's late
 * extras, from the line manager's signature until the export. [waitingFor]: `timesheetLateExtrasOf(...).waitingFor`.
 */
suspend fun RulebookEngine.timesheetLateExtrasDecidable(sheet: JsonObject, viewerIsReviewer: Boolean, waitingFor: String?): Boolean? =
    ask("timesheetLateExtrasDecidable", sheet, JsonObject(mapOf("viewerIsReviewer" to JsonPrimitive(viewerIsReviewer), "waitingFor" to JsonPrimitive(waitingFor)))).bool()

/** `timesheetIsEmpty(sheet)`: nobody wrote, signed or exported anything on it, and it is no revision. [sheet] holds its `revision`. */
suspend fun RulebookEngine.timesheetIsEmpty(sheet: JsonObject): Boolean? = ask("timesheetIsEmpty", sheet).bool()

// MARK: - What a save could not keep (point 41)

/** `timesheetNotSavedMessage(notSaved)`: the sentence over what `timesheetSavePlan(...).notSaved` holds; [Answered.value] null for nothing. */
suspend fun RulebookEngine.timesheetNotSavedMessage(notSaved: JsonArray): Answered<String>? =
    when (val answer = ask("timesheetNotSavedMessage", notSaved)) {
        JsonNull -> Answered(null)
        else -> answer.string()?.let { Answered(it) }
    }

private suspend fun RulebookEngine.ask(function: String, vararg args: JsonElement): JsonElement? = call(function, JsonArray(args.toList())).valueOrNull()

private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
