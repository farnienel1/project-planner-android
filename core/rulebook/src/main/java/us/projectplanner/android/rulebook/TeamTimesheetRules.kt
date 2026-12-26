package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The rows of User / Operative timesheets (parity A66; RULEBOOK §8 and §37; web `lib/canonical/timesheetPayrollLines.ts`,
// `timesheetTotals.ts`, `timesheetRevisions.ts`): the same rules as one person's sheet (`TimesheetLabourRules.kt`), asked
// for many sheets at once. iOS: `OperativeTimesheetsView.operativeSummary` and `statusPillCore`. Kotlin only passes inputs
// and returns answers; null means the engine had no answer.

/** One answer per row, in order. Null when any row had no answer. */
private suspend fun RulebookEngine.answersOf(function: String, rows: List<JsonArray>, perTrip: Int = READ_EACH_PER_TRIP): List<JsonElement>? {
    if (rows.isEmpty()) return emptyList()
    val answers = batchInTrips(rows.map { RuleCall(function, it) }, perTrip)
    return answers.map { (it as? RuleAnswer.Value)?.json ?: return null }
}

/**
 * [timesheetPayrollLines] for each input. One carries a person's bookings of the period and the whole roster, so as many go
 * per trip as [tripSizeCarrying] allows for the first. iOS: `TimesheetPayrollCollector.collect`, row by row.
 */
suspend fun RulebookEngine.timesheetPayrollLinesEach(inputs: List<JsonObject>): List<JsonObject>? {
    if (inputs.isEmpty()) return emptyList()
    return answersOf("timesheetPayrollLines", inputs.map { JsonArray(listOf(it)) }, tripSizeCarrying(inputs.maxOf { it.toString().length }))
        ?.map { it as? JsonObject ?: return null }
}

/**
 * `paymentRunPeriodText(startDayKey, endDayKey)` for each of [periods] (first and last day): "16 – 30 November 2026", '' for a
 * day that is not one. Web `formatPaymentPeriodLine`; iOS has no wrapper yet.
 */
suspend fun RulebookEngine.paymentRunPeriodTexts(periods: List<Pair<String, String>>): List<String>? =
    answersOf("paymentRunPeriodText", periods.map { (start, end) -> JsonArray(listOf(JsonPrimitive(start), JsonPrimitive(end))) })
        ?.map { answer -> (answer as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }

/** [timesheetTotals] for each input. iOS: `TimesheetTotalsSource.totals`. */
suspend fun RulebookEngine.timesheetTotalsEach(inputs: List<JsonObject>): List<JsonObject>? =
    answersOf("timesheetTotals", inputs.map { JsonArray(listOf(it)) })?.map { it as? JsonObject ?: return null }

/**
 * `timesheetRowFigures(totals, { currency }).lineText` for each of [totals] ([timesheetTotals]' `decided` answers): "Hrs 42.5 ·
 * OT 3 · PW £120.00 · Exp £0.00", hours to the nearest half hour. iOS: the line `OperativeTimesheetsView` writes from
 * `operativeSummary` (`formatHours`, `OrgMoney.format`; no engine wrapper yet).
 */
suspend fun RulebookEngine.timesheetRowFigureLines(totals: List<JsonObject>, currency: String): List<String>? {
    val options = JsonObject(mapOf("currency" to JsonPrimitive(currency)))
    return answersOf("timesheetRowFigures", totals.map { JsonArray(listOf(it, options)) })?.map { answer ->
        ((answer as? JsonObject)?.get("lineText") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    }
}

/**
 * [timesheetRevisionDue]'s `due` for each exported pay run: its versions and the booking change of its latest one (null:
 * none was read). iOS: `SignedTimesheetChangeContext.revisionDue`.
 */
suspend fun RulebookEngine.timesheetRevisionsDue(rows: List<Pair<JsonArray, JsonObject?>>): List<Boolean>? =
    answersOf("timesheetRevisionDue", rows.map { (chain, change) -> JsonArray(listOf(JsonObject(mapOf("chain" to chain, "change" to (change ?: JsonNull))))) })
        ?.map { (it as? JsonObject)?.flag("due") ?: return null }

/** A stored sheet to read for a list ([timesheetLoadedSheetsForList]) and every id its person goes by. */
data class ListedSheet(val documentId: String, val data: JsonObject, val ownerUserIds: List<String>)

/** [timesheetLoadedSheet] for each sheet, without the signature images (`includeSignatures: false`, "lists, reports"). */
suspend fun RulebookEngine.timesheetLoadedSheetsForList(sheets: List<ListedSheet>, timeZone: String, nowMs: Long): List<JsonObject>? =
    answersOf("timesheetLoadedSheet", sheets.map { sheet ->
        JsonArray(listOf(sheet.data, JsonObject(mapOf(
            "documentId" to JsonPrimitive(sheet.documentId),
            "timeZone" to JsonPrimitive(timeZone),
            "ownerUserIds" to JsonArray(sheet.ownerUserIds.map(::JsonPrimitive)),
            "includeSignatures" to JsonPrimitive(false),
            "nowMs" to JsonPrimitive(nowMs),
        ))))
    })?.map { it as? JsonObject ?: return null }

/** [timesheetEntryFingerprintMap] for the entries of each sheet. */
suspend fun RulebookEngine.timesheetEntryFingerprintMaps(entries: List<List<JsonObject>>): List<JsonObject>? =
    answersOf("timesheetEntryFingerprintMap", entries.map { JsonArray(listOf(JsonArray(it))) })?.map { it as? JsonObject ?: return null }

/** [timesheetDaysForPerson] for each person and period. */
suspend fun RulebookEngine.timesheetDaysEach(people: List<Pair<JsonObject, DayKeyRange>>, timeZone: String): List<JsonArray>? =
    answersOf("timesheetDaysForPerson", people.map { (person, days) ->
        JsonArray(listOf(
            person,
            JsonObject(mapOf("startDayKey" to JsonPrimitive(days.startDayKey), "endDayKey" to JsonPrimitive(days.endDayKey))),
            JsonPrimitive(timeZone),
        ))
    })?.map { it as? JsonArray ?: return null }
