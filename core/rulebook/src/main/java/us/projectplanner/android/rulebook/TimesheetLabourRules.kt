package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// The person's own timesheet (parity A65): its labour lines, their order and wording, its totals and whether it changed
// since it was signed (RULEBOOK §8; web `lib/canonical/timesheetPayrollLines.ts` (1.136.0, P232), `timesheetTotals.ts`,
// `timesheetLineDisplay.ts`, `timesheetLines.ts`, `timesheetSnapshot.ts`, `timesheetEntryReviews.ts`,
// `dayRateOvertimeText.ts`, `payrollHours.ts`, `payProfile.ts`, `payrollPolicySchedule.ts`, `peopleDocuments.ts`).
// iOS: the `CanonicalBusinessEngine` wrappers of the same names (`Rulebook+Money.swift`, `Rulebook+TimesheetReviewerEdits.swift`,
// `Rulebook+WeekdayPaidDay.swift`, `Rulebook+SignedTimesheetChanges.swift`); iOS still builds the lines with its Swift
// `TimesheetPayrollCollector` (hand-off v1.136.0), Android calls the rule. Kotlin only passes inputs and returns answers;
// null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textAnswer(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** One answer per call, in order; null when any call had no answer. */
private suspend fun RulebookEngine.eachAnswer(function: String, rows: List<JsonArray>, perTrip: TripSize = TripSize.MOST): List<JsonElement>? {
    if (rows.isEmpty()) return emptyList()
    val answers = batchInTrips(rows.map { RuleCall(function, it) }, perTrip)
    if (answers.size != rows.size) return null
    return answers.map { (it as? RuleAnswer.Value)?.json ?: return null }
}

/**
 * `timesheetPayrollLines({ person, payProfile?, aliasUserIds?, roster?, bookings, managerSiteBookings, operatives, jobs,
 * payRateHistory, policyState, period, timeZone })` → `{ lines, shiftCount, totalHours, overtimeHours, baseAmount,
 * overtimeAmount, calculationFailed }`. [input] carries exactly those keys (instants as ISO or epoch ms). A throw inside
 * the rules gives `calculationFailed` and no lines. iOS: `TimesheetPayrollCollector.collect` (Swift, not yet the rule).
 */
suspend fun RulebookEngine.timesheetPayrollLines(input: JsonObject): JsonObject? =
    call("timesheetPayrollLines", args(input)).valueOrNull() as? JsonObject

/**
 * `signedTimesheetChangeForPeriod({ sheet, ...the inputs of timesheetPayrollLines, liveLoaded, payLoaded, selfSigned })`:
 * the one change answer for a signed sheet in its pay run (`{ changed, reopened, waitingFor, message, bookingsChanged, … }`).
 * [JsonNull] for a sheet nobody has signed; null only when the engine had no answer (it also throws, so has no answer,
 * when the bookings loaded but the lines cannot be worked out: `TimesheetPayrollLinesError`). iOS:
 * `SignedTimesheetChanges.change` over `CanonicalBusinessEngine.signedTimesheetBookingChanges`.
 */
suspend fun RulebookEngine.signedTimesheetChangeForPeriod(input: JsonObject): JsonElement? {
    val answer = call("signedTimesheetChangeForPeriod", args(input))
    if (answer !is RuleAnswer.Value) return null
    return answer.json as? JsonObject ?: JsonNull
}

/**
 * `ownTimesheetManagerBookings({ personId, sheet, change, otherSheets, managerSiteBookings })` (1.183.0, §8): the manager
 * site bookings that are on the timesheet of somebody who is no longer a manager, for their own page. A sheet that stands as
 * signed has only those it was signed with; one nobody signed, or one waiting for them again, also every one under their
 * account, never one another signed or exported sheet of theirs holds. Asked only when the person does not read every
 * booking ([bookingQueryPlan]) and has their own sheet open. The rows come back as given, some left out.
 *
 * - [personId]: their account's id.
 * - [sheet]: the stored sheet, or null when nothing is stored.
 * - [change]: [signedTimesheetChangeForPeriod]'s answer, worked out from every booking; null when nobody signed.
 * - [otherSheets]: their other stored timesheets, without the one open and its other versions; null when they could not be
 *   read: then only the bookings the sheet was signed with.
 * - [managerSiteBookings]: every manager site booking of theirs that was read (`id`, `userId`, `restoredFrom`).
 *
 * Null when the engine had no answer. Web: `lib/timesheets/ownManagerDays.ts`. iOS has no wrapper yet (it reads no manager
 * site booking for an operative, `TimesheetPayrollCollector`).
 */
suspend fun RulebookEngine.ownTimesheetManagerBookings(
    personId: String,
    sheet: JsonObject?,
    change: JsonObject?,
    otherSheets: List<JsonObject>?,
    managerSiteBookings: List<JsonObject>,
): List<JsonObject>? {
    val input = JsonObject(mapOf(
        "personId" to JsonPrimitive(personId),
        "sheet" to (sheet ?: JsonNull),
        "change" to (change ?: JsonNull),
        "otherSheets" to (otherSheets?.let(::JsonArray) ?: JsonNull),
        "managerSiteBookings" to JsonArray(managerSiteBookings),
    ))
    val rows = call("ownTimesheetManagerBookings", args(input)).valueOrNull() as? JsonArray ?: return null
    return rows.map { it as? JsonObject ?: return null }
}

/**
 * `timesheetTotals({ sheet, payrollLines, extrasMode, timeZone, timesheetDays?, entryFingerprints?, applyLabourReviews? })`
 * → `{ hours, labour, extras, submittedExtras, total, source, … }`. iOS: `CanonicalBusinessEngine.timesheetTotals`
 * (`TimesheetTotalsSource.totals`, `Rulebook+Money.swift`).
 */
suspend fun RulebookEngine.timesheetTotals(input: JsonObject): JsonObject? =
    call("timesheetTotals", args(input)).valueOrNull() as? JsonObject

/**
 * `timesheetLineDisplayOrder(lines)`: the positions of [lines] in the order a timesheet shows them (booking by booking,
 * each standard line then its overtime), a booking's empty 0h / £0 standard part left out unless
 * [hideEmptyStandardParts] is false. Each row is sent with its
 * position as `__index` and read back from it, as iOS `CanonicalBusinessEngine.timesheetLineDisplayOrder`
 * (`Rulebook+TimesheetReviewerEdits.swift` :114). Null when the engine had no answer.
 */
suspend fun RulebookEngine.timesheetLineDisplayOrder(lines: List<JsonObject>, hideEmptyStandardParts: Boolean = true): List<Int>? {
    if (lines.isEmpty()) return emptyList()
    val rows = lines.mapIndexed { i, line -> JsonObject(line + ("__index" to JsonPrimitive(i))) }
    val options = JsonObject(mapOf("hideEmptyStandardParts" to JsonPrimitive(hideEmptyStandardParts)))
    val ordered = call("timesheetLineDisplayOrder", args(JsonArray(rows), options)).valueOrNull() as? JsonArray ?: return null
    val indexes = ordered.map { ((it as? JsonObject)?.get("__index") as? JsonPrimitive)?.intOrNull ?: return null }
    return indexes.takeIf { it.all { i -> i in lines.indices } }
}

/**
 * `timesheetLineDisplay({ jobNumber, projectName, details, dayKey }, policyState)` for each line: `{ title, times }`, a
 * named slot read as its window on that day ("Full day 07:30–16:00"). iOS: `CanonicalBusinessEngine.timesheetLineDisplay`.
 */
suspend fun RulebookEngine.timesheetLineDisplays(lines: List<JsonObject>, policyState: JsonObject): List<JsonObject>? =
    eachAnswer("timesheetLineDisplay", lines.map { args(it, policyState) }, TripSize.carrying(policyState))
        ?.map { it as? JsonObject ?: return null }

/**
 * `timesheetSnapshotReady({ bookingsLoaded, bookingsFailed, payProfileLoaded, rateHistoryLoaded })` → `{ ready, failed,
 * message }`: whether the pay run's bookings and pay inputs are in, else the words to show
 * (`TIMESHEET_SNAPSHOT_LOADING_MESSAGE`, `TIMESHEET_SNAPSHOT_FAILED_MESSAGE`, `TIMESHEET_PAY_INPUTS_LOADING_MESSAGE`).
 * iOS: `CanonicalBusinessEngine.timesheetSnapshotReady` (`PayInputsLoad.blockMessage`).
 */
suspend fun RulebookEngine.timesheetSnapshotReady(
    bookingsLoaded: Boolean,
    bookingsFailed: Boolean,
    payProfileLoaded: Boolean,
    rateHistoryLoaded: Boolean,
): JsonObject? = call(
    "timesheetSnapshotReady",
    args(JsonObject(mapOf(
        "bookingsLoaded" to JsonPrimitive(bookingsLoaded),
        "bookingsFailed" to JsonPrimitive(bookingsFailed),
        "payProfileLoaded" to JsonPrimitive(payProfileLoaded),
        "rateHistoryLoaded" to JsonPrimitive(rateHistoryLoaded),
    ))),
).valueOrNull() as? JsonObject

/**
 * `liveDayRateOvertimeText({ paidHours, clockHours?, breakHours?, multiplier, dayRate, dayRateHours, amount }, { currency })`
 * for each row: a day-rate overtime line's whole text ("3h × 2 = 6h · 6h × £33.75/h = £202.50 (£270.00/day ÷ 8h)"), or
 * null for a line it cannot show. The outer null: no engine answer. iOS: `CanonicalBusinessEngine.liveDayRateOvertimeText`
 * (`Rulebook+WeekdayPaidDay.swift` :614, its `text`).
 */
suspend fun RulebookEngine.liveDayRateOvertimeTexts(rows: List<JsonObject>, currency: String): List<String?>? {
    val options = JsonObject(mapOf("currency" to JsonPrimitive(currency)))
    return eachAnswer("liveDayRateOvertimeText", rows.map { args(it, options) })?.map { (it as? JsonObject)?.get("text").textAnswer() }
}

/**
 * `parseMultipliedHoursText(text)` for each text: `{ clockHours, multiplier, breakHours }`, or null for any other text.
 * The outer null: no engine answer. iOS: `CanonicalBusinessEngine.parseMultipliedHoursText`.
 */
suspend fun RulebookEngine.parseMultipliedHoursTexts(texts: List<String>): List<JsonObject?>? =
    eachAnswer("parseMultipliedHoursText", texts.map { args(JsonPrimitive(it)) })?.map { it as? JsonObject }

/** `multipliedHoursText({ clockHours, multiplier, breakHours })` ("3h × 2 = 6h"). iOS: `CanonicalBusinessEngine.multipliedHoursText`. */
suspend fun RulebookEngine.multipliedHoursText(parts: JsonObject): String? =
    call("multipliedHoursText", args(parts)).valueOrNull().textAnswer()

/** `overlappingBookingNote({ reviewing })`. iOS: `CanonicalBusinessEngine.overlappingBookingNote(reviewing:)`. */
suspend fun RulebookEngine.overlappingBookingNote(reviewing: Boolean): String? =
    call("overlappingBookingNote", args(JsonObject(mapOf("reviewing" to JsonPrimitive(reviewing)))), memo = true).valueOrNull().textAnswer()

/**
 * `timesheetDaysForPerson(person, { startDayKey, endDayKey }, timeZone)`: the period's days on which the person is
 * self-employed (passed to `timesheetTotals` as `timesheetDays`). iOS: `TimesheetTotalsSource.timesheetDays`.
 */
suspend fun RulebookEngine.timesheetDaysForPerson(person: JsonObject, startDayKey: String, endDayKey: String, timeZone: String): List<String>? =
    (call(
        "timesheetDaysForPerson",
        args(person, JsonObject(mapOf("startDayKey" to JsonPrimitive(startDayKey), "endDayKey" to JsonPrimitive(endDayKey))), JsonPrimitive(timeZone)),
    ).valueOrNull() as? JsonArray)?.map { it.textAnswer() ?: return null }

/**
 * `timesheetEntryStartDayKey({ todayKey, dayKeys })` (1.201.0, RULEBOOK §8): the day a new expense or price work line starts
 * on. [dayKeys]: [timesheetDaysForPerson]'s answer for the sheet it is added to.
 */
suspend fun RulebookEngine.timesheetEntryStartDayKey(todayKey: String, dayKeys: List<String>): String? =
    call(
        "timesheetEntryStartDayKey",
        args(JsonObject(mapOf("todayKey" to JsonPrimitive(todayKey), "dayKeys" to JsonArray(dayKeys.map(::JsonPrimitive))))),
    ).valueOrNull().textAnswer()

/**
 * `timesheetEntryFingerprintMap(entries)`: each price work / expense entry's reader fingerprint by id, for
 * `timesheetTotals`' `entryFingerprints`. iOS: `TimesheetDraftStore.entryFingerprints`.
 */
suspend fun RulebookEngine.timesheetEntryFingerprintMap(entries: List<JsonObject>): JsonObject? =
    call("timesheetEntryFingerprintMap", args(JsonArray(entries))).valueOrNull() as? JsonObject

/**
 * `payrollLineReview(sheet, lineId, liveLine)` for each line: the line manager's labour decision for it (`{ decision,
 * revisedAmount, … }`), or [JsonNull] for none (none stored, or made against a booking that changed since). Null when
 * the engine had no answer. iOS: `TimesheetDraftAdjustments.payrollReviewLookup` (`TimesheetManagerReviewSupport.swift` :66).
 */
suspend fun RulebookEngine.payrollLineReviews(reviews: JsonObject, lines: List<JsonObject>): List<JsonElement>? {
    val sheet = JsonObject(mapOf("payrollLineReviews" to reviews))
    return eachAnswer(
        "payrollLineReview",
        lines.map { args(sheet, JsonPrimitive(it.text("id").orEmpty()), it) },
        TripSize.carrying(sheet),
    )?.map { it as? JsonObject ?: JsonNull }
}

/**
 * `rateHistoryQueryPlan(viewer, subjects, roster, { privatePay })` → `{ kind: 'all' }` or `{ kind: 'people', userIds,
 * operativeIds }`: which pay-rate history the viewer reads. iOS: `CanonicalBusinessEngine.rateHistoryQueryPlan`.
 */
suspend fun RulebookEngine.rateHistoryQueryPlan(viewer: JsonObject, subjects: List<JsonObject>, roster: List<JsonObject>, privatePay: Boolean): JsonObject? =
    call(
        "rateHistoryQueryPlan",
        args(viewer, JsonArray(subjects), JsonArray(roster), JsonObject(mapOf("privatePay" to JsonPrimitive(privatePay)))),
    ).valueOrNull() as? JsonObject

/**
 * `parsePayRateHistoryDocuments(docs, timeZone)`: the pay-rate history rows, unreadable ones dropped, oldest first.
 * iOS: `CanonicalBusinessEngine.parsePayRateHistoryDocuments`.
 */
suspend fun RulebookEngine.parsePayRateHistoryDocuments(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? {
    val rows = JsonArray(documents.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
    return (call("parsePayRateHistoryDocuments", args(rows, JsonPrimitive(timeZone))).valueOrNull() as? JsonArray)
        ?.map { it as? JsonObject ?: return null }
}

/**
 * `parsePayrollTimePolicyState(orgDoc, timeZone)`: the organisation's working-hours state (`{ current, prior,
 * effectiveFrom, scheduled }`), each day priced under the policy in effect on it. iOS: the organisation's
 * `payrollTimePolicyState`.
 */
suspend fun RulebookEngine.parsePayrollTimePolicyState(organization: JsonObject, timeZone: String): JsonObject? =
    call("parsePayrollTimePolicyState", args(organization, JsonPrimitive(timeZone))).valueOrNull() as? JsonObject

/**
 * `timesheetLineIsEmptyStandardPart(line, lines)` for each of [asked] (positions in [lines]): the 0h / £0 standard part
 * of a booking that has an overtime line among [lines]. The engine cannot pass the rule's `isDeclined` function, so, as
 * iOS `CanonicalBusinessEngine.timesheetLineIsEmptyStandardPart` (`Rulebook+TimesheetReviewerEdits.swift` :123), a
 * caller passes [lines] without the declined overtime lines for the declined-aware answer. Null without an answer.
 */
suspend fun RulebookEngine.timesheetLineIsEmptyStandardParts(asked: List<Int>, lines: List<JsonObject>): List<Boolean>? {
    if (asked.isEmpty()) return emptyList()
    val all = JsonArray(lines)
    return eachAnswer("timesheetLineIsEmptyStandardPart", asked.map { args(lines[it], all) }, TripSize.carrying(all))
        ?.map { (it as? JsonPrimitive)?.booleanOrNull ?: return null }
}
