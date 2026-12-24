package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// A timesheet's versions, its status and changes cards, its leave lines and the payment runs a list may be narrowed to
// (parity A65, A66; RULEBOOK §8; web `lib/canonical/timesheetRevisions.ts`, `timesheetClarity.ts`, `timesheetPeriod.ts`,
// `timesheetTotals.ts`). iOS: `Rulebook+TimesheetRevisions.swift`, `Rulebook+TimesheetClarity.swift`,
// `Rulebook+Timesheets.swift` and `CanonicalBusinessEngine.swift`, wrappers of the same names. Kotlin only passes inputs
// and returns answers; null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private suspend fun RulebookEngine.answerOf(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

/** One answer per row, in order. Null when any row had no answer. */
private suspend fun RulebookEngine.eachOf(function: String, rows: List<JsonArray>): List<JsonElement>? {
    if (rows.isEmpty()) return emptyList()
    val answers = batchInTrips(rows.map { RuleCall(function, it) })
    if (answers.size != rows.size) return null
    return answers.map { (it as? RuleAnswer.Value)?.json ?: return null }
}

private fun JsonElement.numberOrNull(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

// MARK: - Versions of a pay run

/** `timesheetEarlierVersions(chain)` for each chain (oldest first): the versions before its last one, newest first. */
suspend fun RulebookEngine.timesheetEarlierVersionsEach(chains: List<JsonArray>): List<List<JsonObject>>? =
    eachOf("timesheetEarlierVersions", chains.map { args(it) })?.map { rows ->
        (rows as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
    }

/**
 * `timesheetExportedTotal(data)` for each stored version: what it was signed at, or the rule's own null for an older
 * export without a signed copy (its total cannot be read from the document).
 */
suspend fun RulebookEngine.timesheetExportedTotals(sheets: List<JsonObject>): List<Answered<Double>>? =
    eachOf("timesheetExportedTotal", sheets.map { args(it) })?.map { answer ->
        if (answer is JsonNull) Answered(null) else Answered(answer.numberOrNull() ?: return null)
    }

/** [timesheetRevisionCopy] for many versions: `{ label, invoiceNumber, differenceText, note }` each. */
suspend fun RulebookEngine.timesheetRevisionCopies(inputs: List<JsonObject>): List<JsonObject>? =
    eachOf("timesheetRevisionCopy", inputs.map { args(it) })?.map { it as? JsonObject ?: return null }

/** [documentInstantMs] for many stored times; the rule's own null where there is none. */
suspend fun RulebookEngine.documentInstantsMs(values: List<JsonElement?>): List<Answered<Long>>? =
    eachOf("documentInstantMs", values.map { args(it ?: JsonNull) })?.map { answer ->
        if (answer is JsonNull) Answered(null) else Answered(answer.numberOrNull()?.toLong() ?: return null)
    }

/**
 * `timesheetRevisionDue({ chain, change })`: `{ due, nextRevision, documentId, label, message, reviewerMessage }` — the
 * latest version is exported and the live bookings differ from what it signed.
 */
suspend fun RulebookEngine.timesheetRevisionDue(chain: JsonArray, change: JsonElement): JsonObject? =
    answerOf("timesheetRevisionDue", JsonObject(mapOf("chain" to chain, "change" to change))) as? JsonObject

// MARK: - The payment runs a list may be narrowed to

/**
 * `selectableTimesheetPaymentRunPeriods({ current, historicalWindows, observedPeriods, referenceDayKey, timeZone })`:
 * `[{ startDayKey, endDayKey, source }]`, newest first. [invoicing] is `parseInvoicing`'s answer (its window and its
 * `paymentRunHistory`); [observed] the runs of the sheets on the list. The look-back is the rule's own.
 */
suspend fun RulebookEngine.selectableTimesheetPaymentRunPeriods(
    invoicing: JsonObject, observed: List<Pair<String, String>>, referenceDayKey: String, timeZone: String,
): List<JsonObject>? {
    val input = JsonObject(mapOf(
        "current" to JsonObject(mapOf(
            "paymentRunMode" to (invoicing["paymentRunMode"] ?: JsonNull),
            "ranges" to (invoicing["paymentRunDateRanges"] ?: JsonArray(emptyList())),
            "recurringRunStartDay" to (invoicing["recurringRunStartDay"] ?: JsonNull),
            "recurringRunEndDay" to (invoicing["recurringRunEndDay"] ?: JsonNull),
        )),
        "historicalWindows" to (invoicing["paymentRunHistory"] as? JsonArray ?: JsonArray(emptyList())),
        "observedPeriods" to JsonArray(observed.map { (start, end) ->
            JsonObject(mapOf("startDayKey" to JsonPrimitive(start), "endDayKey" to JsonPrimitive(end)))
        }),
        "referenceDayKey" to JsonPrimitive(referenceDayKey),
        "timeZone" to JsonPrimitive(timeZone),
    ))
    return (answerOf("selectableTimesheetPaymentRunPeriods", input) as? JsonArray)?.map { it as? JsonObject ?: return null }
}

// MARK: - The status and changes cards

/**
 * `timesheetNextStep({ sheet, viewerRole, selfSigned, change, revision, revisionLabel, personName, lineManagerName,
 * changedDayLabel, changedBookingCount, hasInvoiceDays, hasLineManager })`: whose turn it is and what happens next —
 * `{ whoseTurn, viewerActs, text, tone, generateInvoice }`. iOS: `CanonicalBusinessEngine.timesheetNextStep`.
 */
suspend fun RulebookEngine.timesheetNextStep(input: JsonObject): JsonObject? = answerOf("timesheetNextStep", input) as? JsonObject

/**
 * `signedTimesheetChangeDetails({ sheet, liveLines, liveBookings, personIds, liveLoaded, selfSigned, jobs, timeZone,
 * entryOptions, currency, viewerIsReviewer, payLoaded })`: the "Changed since you signed" card — `{ rows, bookingRows,
 * firstDayLabel, heading, summary, collapsedCount, showAllLabel }`. iOS: `CanonicalBusinessEngine.signedTimesheetChangeDetails`.
 */
suspend fun RulebookEngine.signedTimesheetChangeDetails(input: JsonObject): JsonObject? =
    answerOf("signedTimesheetChangeDetails", input) as? JsonObject

/**
 * `timesheetLateExtraFingerprintMap(rows)`: each late extra's reader fingerprint by its own key, beside
 * [timesheetEntryFingerprintMap]'s. iOS: `TimesheetLateExtrasSupport.fingerprints`.
 */
suspend fun RulebookEngine.timesheetLateExtraFingerprintMap(rows: List<JsonObject>): JsonObject? =
    answerOf("timesheetLateExtraFingerprintMap", JsonArray(rows)) as? JsonObject

/**
 * `lineManagerSummary(person, roster)`: the person's line managers with their names (`{ ids: [{ id, name, resolved }],
 * label, … }`). iOS: `TimesheetClarityNames.lineManagerName` calls it by name.
 */
suspend fun RulebookEngine.lineManagerSummary(person: JsonObject, roster: List<JsonObject>): JsonObject? =
    answerOf("lineManagerSummary", person, JsonArray(roster)) as? JsonObject

// MARK: - Leave on a timesheet

/**
 * `timesheetLeaveLines(records, { startDayKey, endDayKey }, timeZone, nonWorkingDayKeys)`: one information row per
 * approved leave day in the pay run (`{ id, leaveId, dayKey, timeSlot, label }`), never hours or pay. Each record is
 * `{ id, startDayKey, endDayKey, timeSlot, status }`. The rule's fifth argument (the working day in effect, for each half
 * day's clock times) is a function and cannot be passed to the packed script, so no `timeRange` comes back: ask
 * [leaveSlotClockRanges] for it, as iOS does (`withLeaveTimeRange`).
 * iOS: `CanonicalBusinessEngine.timesheetLeaveLines`.
 */
suspend fun RulebookEngine.timesheetLeaveLines(
    records: List<JsonObject>, startDayKey: String, endDayKey: String, timeZone: String, nonWorkingDayKeys: List<String>,
): List<JsonObject>? =
    (answerOf(
        "timesheetLeaveLines", JsonArray(records),
        JsonObject(mapOf("startDayKey" to JsonPrimitive(startDayKey), "endDayKey" to JsonPrimitive(endDayKey))),
        JsonPrimitive(timeZone), JsonArray(nonWorkingDayKeys.map(::JsonPrimitive)),
    ) as? JsonArray)?.map { it as? JsonObject ?: return null }

/**
 * The clock range of each leave line ("06:30–10:30"; the whole day for full-day leave) under the working day in effect
 * that day: `effectivePayrollTimePolicy(state, dayKey, timeZone)`, its `leaveHalfDayWindows`, and `formatClockMinutes`.
 * [lines] are day key and the rule's own slot (`FULL DAY`, `AM`, `PM`); [policyState] is `parsePayrollTimePolicyState`'s
 * answer. iOS: `CanonicalBusinessEngine.leaveSlotClockRange`.
 */
suspend fun RulebookEngine.leaveSlotClockRanges(lines: List<Pair<String, String>>, policyState: JsonObject, timeZone: String): List<String>? {
    val policies = eachOf("effectivePayrollTimePolicy", lines.map { (day, _) -> args(policyState, JsonPrimitive(day), JsonPrimitive(timeZone)) }) ?: return null
    val halves = eachOf("leaveHalfDayWindows", policies.map { args(it) }) ?: return null
    val minutes = halves.zip(lines).flatMap { (windows, line) ->
        val name = when (line.second) { "AM" -> "am"; "PM" -> "pm"; else -> "day" }
        val window = (windows as? JsonObject)?.get(name) as? JsonObject ?: return null
        listOf(window["start"] ?: return null, window["end"] ?: return null)
    }
    val clocks = eachOf("formatClockMinutes", minutes.map { args(it) })?.map { (it as? JsonPrimitive)?.takeIf { text -> text.isString }?.content ?: return null } ?: return null
    return clocks.chunked(2) { (start, end) -> "$start–$end" }
}

// MARK: - The recent pay runs, and people who have left

/** How many pay runs the lists look at, the current one included (web `RECENT_PAY_RUN_COUNT`; iOS writes its own six). */
suspend fun RulebookEngine.timesheetChangeScanRuns(): Int? =
    (constant("TIMESHEET_CHANGE_SCAN_RUNS").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

/**
 * `timesheetPaymentRunPeriodsFromWindow({ …window, referenceDayKey, lookbackCount, timeZone })`: the pay run of
 * [referenceDayKey] and the [earlier] ones before it, newest first, as first and last day. [invoicing] is
 * `parseInvoicing`'s answer. iOS: `TimesheetPayrollPolicy.previousPayPeriods`.
 */
suspend fun RulebookEngine.timesheetPaymentRunPeriodsFromWindow(
    invoicing: JsonObject, referenceDayKey: String, earlier: Int, timeZone: String,
): List<Pair<String, String>>? {
    val input = JsonObject(mapOf(
        "paymentRunMode" to (invoicing["paymentRunMode"] ?: JsonNull),
        "ranges" to (invoicing["paymentRunDateRanges"] ?: JsonArray(emptyList())),
        "recurringRunStartDay" to (invoicing["recurringRunStartDay"] ?: JsonNull),
        "recurringRunEndDay" to (invoicing["recurringRunEndDay"] ?: JsonNull),
        "referenceDayKey" to JsonPrimitive(referenceDayKey),
        "lookbackCount" to JsonPrimitive(earlier),
        "timeZone" to JsonPrimitive(timeZone),
    ))
    return (answerOf("timesheetPaymentRunPeriodsFromWindow", input) as? JsonArray)?.map { raw ->
        val run = raw as? JsonObject ?: return null
        (run.text("startDayKey") ?: return null) to (run.text("endDayKey") ?: return null)
    }
}

/**
 * `formerPersonForId(personId, formerPeople)`: the deleted person's record a stored id names, or the rule's own null.
 * [formerPeople] are `parseFormerPersonDocument`'s answers. iOS: `CanonicalBusinessEngine.formerPersonForId`.
 */
suspend fun RulebookEngine.formerPersonForId(personId: String, formerPeople: List<JsonObject>): Answered<JsonObject>? =
    when (val answer = answerOf("formerPersonForId", JsonPrimitive(personId), JsonArray(formerPeople))) {
        is JsonNull -> Answered(null)
        is JsonObject -> Answered(answer)
        else -> null
    }

/** `formerPersonLabel(name)`: "Former: Jane Smith". iOS: `CanonicalBusinessEngine.formerPersonLabel`. */
suspend fun RulebookEngine.formerPersonLabel(name: String): String? =
    (answerOf("formerPersonLabel", JsonPrimitive(name)) as? JsonPrimitive)?.takeIf { it.isString }?.content

/** `bookingPersonIdHint(personId)`: the first eight characters of an id nobody goes by. iOS calls it by name. */
suspend fun RulebookEngine.bookingPersonIdHint(personId: String): String? =
    (answerOf("bookingPersonIdHint", JsonPrimitive(personId)) as? JsonPrimitive)?.takeIf { it.isString }?.content
