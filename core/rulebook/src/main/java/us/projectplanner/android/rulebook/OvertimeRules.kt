package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// PAYE overtime writes (wave 5 slice 3, parity A68; RULEBOOK §4.5, §25, §13). Web `lib/canonical/payeOvertime.ts`,
// `overtimeChoices.ts`, `reportHeader.ts`. iOS twins: the `CanonicalBusinessEngine` wrappers of the same names in
// `Core/Rulebook+PayeOvertime.swift` (named on each function below). The read-only wrappers (`payeOvertimeLines`,
// `overtimeHubAccess`, the readers) are in PayRules.kt. Kotlin only passes inputs and returns answers: every choice,
// figure, write, word and recipient here is the rulebook's.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.textOf(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.boolOf(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.texts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

/**
 * One answer per call, in order, in trips of [perTrip] ([batchInTrips]; [READ_EACH_PER_TRIP] unless every call carries a
 * large shared argument, [tripSizeCarrying]). Null when any call had no answer.
 */
private suspend fun RulebookEngine.answers(function: String, rows: List<JsonArray>, perTrip: TripSize = TripSize.MOST): List<JsonElement>? {
    if (rows.isEmpty()) return emptyList()
    val answers = batchInTrips(rows.map { RuleCall(function, it) }, perTrip)
    if (answers.size != rows.size) return null
    return answers.map { (it as? RuleAnswer.Value)?.json ?: return null }
}

/** An answer that may be JSON null (“none”): [Answered.value] null then. Null when there was no answer. */
private fun JsonElement?.orNone(): Answered<JsonObject>? = when (this) {
    null -> null
    JsonNull -> Answered(null)
    is JsonObject -> Answered(this)
    else -> null
}

/** The `OFFLINE_ACTIONS` ids of overtime (proposal P91; unlisted ids answer `onlineOnly`, `canonical-business.js` :20375). */
object OvertimeOfflineAction {
    const val SEND = "overtime.send"
    const val WITHDRAW = "overtime.withdraw"
    const val DECIDE = "overtime.decide"
    const val REPORT = "overtime.report"

    /** Every overtime action that is online only. */
    val ALL = listOf(SEND, WITHDRAW, DECIDE, REPORT)
}

// MARK: - Who

/**
 * `canEditOwnBookingOvertime({ viewer, isPaye, booking, job, managers, todayKey, editableUntilKey, person, roster })`:
 * `direct`, `request` or `none` for one of the person's own lines. iOS: `CanonicalBusinessEngine.canEditOwnBookingOvertime`.
 */
suspend fun RulebookEngine.canEditOwnBookingOvertime(input: JsonObject): String? =
    call("canEditOwnBookingOvertime", args(input)).valueOrNull().textOf()

/** `canDecideOvertimeRequest(viewer, requester, roster)`. iOS: `CanonicalBusinessEngine.canDecideOvertimeRequest`. */
suspend fun RulebookEngine.canDecideOvertimeRequest(viewer: JsonObject, requester: JsonObject, roster: List<JsonObject>): Boolean? =
    call("canDecideOvertimeRequest", args(viewer, requester, JsonArray(roster))).valueOrNull().boolOf()

/** `overtimeEditableUntil(organization, todayKey)`. iOS: `CanonicalBusinessEngine.overtimeEditableUntil`. */
suspend fun RulebookEngine.overtimeEditableUntil(organization: JsonObject, todayKey: String): String? =
    call("overtimeEditableUntil", args(organization, JsonPrimitive(todayKey))).valueOrNull().textOf()

/** `hasActiveLineManager(person, roster)`. iOS: `CanonicalBusinessEngine.overtimeHasActiveLineManager`. */
suspend fun RulebookEngine.hasActiveLineManager(person: JsonObject, roster: List<JsonObject>): Boolean? =
    call("hasActiveLineManager", args(person, JsonArray(roster))).valueOrNull().boolOf()

// MARK: - ✓ ✕ ⚙ choices

/**
 * `overtimeLineChoice(line, choices)` for every line, in trips of [tripSizeCarrying] (every call carries [choices]): JSON null for a line that cannot be marked (deleted,
 * cancelled). iOS: `CanonicalBusinessEngine.overtimeLineChoice`.
 */
suspend fun RulebookEngine.overtimeLineChoices(lines: List<JsonObject>, choices: JsonObject): List<JsonElement>? =
    answers("overtimeLineChoice", lines.map { args(it, choices) }, TripSize.carrying(choices))

/**
 * `overtimeLineDetailText(line, slotText)` for every line: "Fri 6 Nov · overtime 06:15–07:00 + 16:00–20:00 · booked 06:15–20:00
 * (asked 07:00–20:00) · day 07:00–16:00" (1.194.2). Each line goes in whole: the overtime's own times are its `figures.parts`.
 * A line with no times says its shift in words, [bookingShiftLabels] of its `timeSlot`, never the word as stored (1.187.0).
 * iOS: `OvertimeLinesView.lineDetail` (its own copy of the words).
 */
suspend fun RulebookEngine.overtimeLineDetailTexts(lines: List<JsonObject>): List<String>? {
    val shifts = bookingShiftLabels(lines.map { it.text("timeSlot") }) ?: return null
    return answers("overtimeLineDetailText", lines.zip(shifts) { line, shift -> args(line, JsonPrimitive(shift)) })?.map { it.textOf() ?: return null }
}

/**
 * `overtimePartLines(figures)` (1.194.2 §25) for every line's `figures`, each as the rulebook gave them (null: a line with
 * none): "06:15–07:00 · 0.75h × 1.5 = 1.13h" and "16:00–20:00 · 4h × 1.5 = 6h" for overtime before and after the working
 * day; empty for a line with one part or none. iOS: none yet.
 */
suspend fun RulebookEngine.overtimePartLines(figures: List<JsonElement?>): List<List<String>>? =
    answers("overtimePartLines", figures.map { args(it ?: JsonNull) })?.map { it.texts() ?: return null }

/**
 * `overtimeRequestPartLines({ line, booking, organization, timeZone })` (1.194.2 §25) for every line of a request with its
 * booking: the same under the line in the line manager's review, for the overtime the booking has when they agree. Empty when that
 * is one part or none, and when the booking or the working hours changed since. iOS: none yet.
 */
suspend fun RulebookEngine.overtimeRequestPartLines(lines: List<Pair<JsonObject, JsonObject?>>, organization: JsonObject, timeZone: String): List<List<String>>? =
    answers("overtimeRequestPartLines", lines.map { (line, booking) ->
        args(obj("line" to line, "booking" to (booking ?: JsonNull), "organization" to organization, "timeZone" to JsonPrimitive(timeZone)))
    }, TripSize.carrying(organization))?.map { it.texts() ?: return null }

/**
 * `bookingShiftLabel(timeSlot)` for every stored shift: "Morning (AM)", "Full day", "Custom hours"; none is a full day.
 * iOS: none yet.
 */
suspend fun RulebookEngine.bookingShiftLabels(timeSlots: List<String?>): List<String>? =
    answers("bookingShiftLabel", timeSlots.map { args(it?.let(::JsonPrimitive) ?: JsonNull) })?.map { it.textOf() ?: return null }

/**
 * `overtimeRequestLineText(line)` for every line of a request (`parseOvertimeRequestDocument`): "Changed to 07:30–17:00 at
 * ×2: 2h → 1h", without its day. iOS: `OvertimeLinesView.describe` (its own copy of the words).
 */
suspend fun RulebookEngine.overtimeRequestLineTexts(lines: List<JsonObject>): List<String>? =
    answers("overtimeRequestLineText", lines.map { args(it) })?.map { it.textOf() ?: return null }

/**
 * `overtimeChoiceAfter(choice, event)`: the one ✓ ✕ ⚙ state machine, [event] `{ kind: tick | cross | reset }` or
 * `{ kind: 'cog', start, end, multiplier, booking, requestLine }` (1.167.0: the booking, and for whoever decides a request its
 * line, so a time left as it was passes off the quarter hour; a refused one gives [choice] back unchanged). iOS:
 * `CanonicalBusinessEngine.overtimeChoiceAfter`.
 */
suspend fun RulebookEngine.overtimeChoiceAfter(choice: JsonElement?, event: JsonObject): JsonObject? =
    call("overtimeChoiceAfter", args(choice ?: JsonNull, event)).valueOrNull() as? JsonObject

/**
 * `overtimeChoiceView({ choice, booking, organization, timeZone, role })` for every input, in trips of [READ_EACH_PER_TRIP]: what a line's
 * ✓ ✕ ⚙ and figure look like (`tick`, `cross`, `cog`, `figureStruck`, `oldFigure`, `newFigure`, `label`, `complete`).
 * iOS: `CanonicalBusinessEngine.overtimeChoiceView`.
 */
suspend fun RulebookEngine.overtimeChoiceViews(inputs: List<JsonObject>): List<JsonObject>? =
    answers("overtimeChoiceView", inputs.map { args(it) })?.map { it as? JsonObject ?: return null }

/**
 * `overtimeChoiceDecision(choice)`: ✓ → approve, ⚙ + ✓ → edit, ✕ → strike; [Answered.value] null while unmarked.
 * iOS: `CanonicalBusinessEngine.overtimeChoiceDecision`.
 */
suspend fun RulebookEngine.overtimeChoiceDecision(choice: JsonElement?): Answered<JsonObject>? =
    call("overtimeChoiceDecision", args(choice ?: JsonNull)).valueOrNull().orNone()

/** `overtimeLineIsStale(storedFingerprint, booking)` for every pair. iOS: `CanonicalBusinessEngine.overtimeLineIsStale`. */
suspend fun RulebookEngine.overtimeLinesStale(pairs: List<Pair<String, JsonObject?>>): List<Boolean>? =
    answers("overtimeLineIsStale", pairs.map { (print, booking) -> args(JsonPrimitive(print), booking ?: JsonNull) })
        ?.map { it.boolOf() ?: return null }

/** `overtimeBookingIsTheirs(booking, personIds)` for every booking. iOS: `CanonicalBusinessEngine.overtimeBookingIsTheirs`. */
suspend fun RulebookEngine.overtimeBookingsAreTheirs(bookings: List<JsonObject>, personIds: List<String>): List<Boolean>? {
    val ids = JsonArray(personIds.map(::JsonPrimitive))
    return answers("overtimeBookingIsTheirs", bookings.map { args(it, ids) }, TripSize.carrying(ids))?.map { it.boolOf() ?: return null }
}

/**
 * `overtimeLineOutcomeLabel(outcome)`: "Changed since they sent it — …" and the other left-out reasons; [Answered.value]
 * null for none. iOS: `CanonicalBusinessEngine.overtimeLineOutcomeLabel`.
 */
suspend fun RulebookEngine.overtimeLineOutcomeLabel(outcome: String): Answered<String>? =
    when (val v = call("overtimeLineOutcomeLabel", args(JsonPrimitive(outcome)), memo = true).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.textOf()?.let { Answered(it) }
    }

// MARK: - Send and withdraw

/**
 * `overtimeSubmitReady({ lines, choices })`: `{ ready, undecidedCount, bookingIds, message }` for Send for approval.
 * iOS: `CanonicalBusinessEngine.overtimeSubmitReady`.
 */
suspend fun RulebookEngine.overtimeSubmitReady(lines: List<JsonObject>, choices: JsonObject): JsonObject? =
    call("overtimeSubmitReady", args(obj("lines" to JsonArray(lines), "choices" to choices))).valueOrNull() as? JsonObject

/**
 * `overtimeSubmitLines({ lines, choices, bookings, organization, timeZone, personIds })`: `{ lines, refused }`, the
 * request lines as stored. iOS: `CanonicalBusinessEngine.overtimeSubmitLines`.
 */
suspend fun RulebookEngine.overtimeSubmitLines(input: JsonObject): JsonObject? =
    call("overtimeSubmitLines", args(input)).valueOrNull() as? JsonObject

/**
 * `overtimeRequestWriteFields({ userId, rangeStart, rangeEnd, lines, personIds, bookings })`: the new
 * `overtimeRequests/{id}` fields; [Answered.value] null when there is nothing to send. No `createdAt` (P90: the app adds
 * the server time). iOS: `CanonicalBusinessEngine.overtimeRequestWriteFields`.
 */
suspend fun RulebookEngine.overtimeRequestWriteFields(input: JsonObject): Answered<JsonObject>? =
    call("overtimeRequestWriteFields", args(input)).valueOrNull().orNone()

/**
 * `overtimePendingRequests(requests, range?)` (1.175.0 §25, P97): the requests of one person still waiting for an answer,
 * newest first, one with no time last. With a [range] (first and last day) only those that share a day with it, whether or
 * not their bookings are still there; without, all of them.
 * iOS: its own filter in `OvertimeLinesView` (`pending`) and `OvertimeRangesView`.
 */
suspend fun RulebookEngine.overtimePendingRequests(requests: List<JsonObject>, range: Pair<String, String>? = null): List<JsonObject>? {
    if (requests.isEmpty()) return emptyList()
    val days = range?.let { (start, end) -> obj("start" to JsonPrimitive(start), "end" to JsonPrimitive(end)) }
    val answer = call("overtimePendingRequests", JsonArray(listOfNotNull(JsonArray(requests), days))).valueOrNull() as? JsonArray
    return answer?.map { it as? JsonObject ?: return null }
}

/**
 * `overtimeRequestsSuperseded(requests, userId, bookingIds)`: the person's pending requests a new Send withdraws.
 * iOS: `CanonicalBusinessEngine.overtimeRequestsSuperseded`.
 */
suspend fun RulebookEngine.overtimeRequestsSuperseded(requests: List<JsonObject>, userId: String, bookingIds: List<String>): List<String>? =
    call("overtimeRequestsSuperseded", args(JsonArray(requests), JsonPrimitive(userId), JsonArray(bookingIds.map(::JsonPrimitive))))
        .valueOrNull().texts()

/**
 * `overtimeRequestWithdrawWriteFields(request)`: `{ status: 'withdrawn' }` for a pending request, [Answered.value] null
 * otherwise. No `withdrawnAt` (P90). iOS: `CanonicalBusinessEngine.overtimeRequestWithdrawWriteFields`.
 */
suspend fun RulebookEngine.overtimeRequestWithdrawWriteFields(request: JsonObject): Answered<JsonObject>? =
    call("overtimeRequestWithdrawWriteFields", args(request)).valueOrNull().orNone()

// MARK: - Return

/**
 * `overtimeReturnReady({ request, decisions, skipBookingIds })`: `{ ready, undecidedCount, message }` for Return overtime.
 * iOS: `CanonicalBusinessEngine.overtimeReturnReady`.
 */
suspend fun RulebookEngine.overtimeReturnReady(request: JsonObject, decisions: JsonObject, skipBookingIds: List<String>): JsonObject? =
    call(
        "overtimeReturnReady",
        args(obj("request" to request, "decisions" to decisions, "skipBookingIds" to JsonArray(skipBookingIds.map(::JsonPrimitive)))),
    ).valueOrNull() as? JsonObject

/**
 * `overtimeReturnWrites({ request, decisions, bookings, organization, timeZone, deciderId, requesterIds,
 * unreadableBookingIds, platform: 'android' })`: everything one Return transaction writes (booking changes, deletes with
 * their tombstones, reviews, the request), or `{ ok: false, message }`. No `reviewedAt`, `decidedAt` or tombstone
 * `deletedAt` (P90). iOS: `CanonicalBusinessEngine.overtimeReturnWrites` (`platform: "ios"`).
 */
suspend fun RulebookEngine.overtimeReturnWrites(input: JsonObject): JsonObject? =
    call("overtimeReturnWrites", args(JsonObject(input + ("platform" to JsonPrimitive("android"))))).valueOrNull() as? JsonObject

// MARK: - The red ✕ and the cog

/**
 * `overtimeStrikeOutcome({ booking, organization, timeZone })`: `none`, `trim`, `delete` (with the
 * `OVERTIME_DELETE_WARNING` words and the booking's summary) or `notAllowed` (with its message).
 * iOS: `CanonicalBusinessEngine.overtimeStrikeOutcome`.
 */
suspend fun RulebookEngine.overtimeStrikeOutcome(input: JsonObject): JsonObject? =
    call("overtimeStrikeOutcome", args(input)).valueOrNull() as? JsonObject

/**
 * `overtimeCogPreview({ booking, requestLine, organization, timeZone, start, end, multiplier })`: `{ beforeText, afterText,
 * changed, error }`; `requestLine` for whoever decides a request. iOS: `CanonicalBusinessEngine.overtimeCogPreview`.
 */
suspend fun RulebookEngine.overtimeCogPreview(input: JsonObject): JsonObject? =
    call("overtimeCogPreview", args(input)).valueOrNull() as? JsonObject

/**
 * `overtimeCogStart({ booking, requestLine })` (1.167.0): `{ start, end, multiplier }` the ⚙ opens at, the booking's own, or for
 * whoever decides a request ([requestLine]) what the person asked for. iOS: `OvertimeCogSheet.init` words it in Swift.
 */
suspend fun RulebookEngine.overtimeCogStart(booking: JsonObject, requestLine: JsonObject?): JsonObject? =
    call("overtimeCogStart", args(obj("booking" to booking, "requestLine" to (requestLine ?: JsonNull)))).valueOrNull() as? JsonObject

/**
 * `overtimeEditValidationError(change, kept)` (1.167.0): why a changed start, finish and rate may not be saved, off the quarter
 * hour included (`OVERTIME_QUARTER_HOUR_MESSAGE`); [Answered.value] null when it may. [kept] are the `{ start, end }` the change
 * starts from: one left as it was passes. No iOS wrapper yet.
 */
suspend fun RulebookEngine.overtimeEditValidationError(change: JsonObject, kept: List<JsonObject>): Answered<String>? =
    when (val v = call("overtimeEditValidationError", args(change, JsonArray(kept))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.textOf()?.let { Answered(it) }
    }

/**
 * `overtimeRateControl({ booking, organization, timeZone })` → `{ show, organizationMultiplier, organizationLabel
 * ("Organisation (×1.5)"), customMultiplier, steps (`OVERTIME_MULTIPLIER_STEPS`) }`: Edit booking's "Overtime rate" and
 * the overtime cog sheet's rate rows. [booking] is an `OvertimeBookingInput` (`{ id, collection, personId, dayKey,
 * timeSlot, workStartTime, workEndTime, isBreakRemoved, otMultiplierOverride, status, jobId, jobNumber, jobName }`, every
 * key present, as iOS `OvertimeBookingInput.json`); [organization] the organisation document. iOS:
 * `CanonicalBusinessEngine.overtimeRateControl` (`Rulebook+PayeOvertime.swift`). The only wrapper of this rule (known
 * issue #110).
 */
suspend fun RulebookEngine.overtimeRateControl(booking: JsonObject, organization: JsonObject, timeZone: String): JsonObject? =
    call("overtimeRateControl", args(obj(
        "booking" to booking,
        "organization" to organization,
        "timeZone" to JsonPrimitive(timeZone),
    ))).valueOrNull() as? JsonObject

/** `OVERTIME_MULTIPLIER_STEPS`: 1, 1.25 … 3. iOS: `CanonicalBusinessEngine.overtimeMultiplierSteps`. */
suspend fun RulebookEngine.overtimeMultiplierSteps(): List<Double>? =
    (constant("OVERTIME_MULTIPLIER_STEPS").valueOrNull() as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull ?: return null }

// MARK: - Report

/**
 * `overtimeGenerateReady({ lines, hasLineManager, choices, reports, reportsState })`: `{ ready, message, retry? }` for Generate
 * overtime report. [reports]: the saved reports of exactly this range; [reportsState] (1.198.0): how far they have come,
 * [OvertimeReadState.Read] only when the server answered, never for the phone's own copy. `retry` true: "Try again" goes beside the
 * message. iOS: `CanonicalBusinessEngine.overtimeGenerateReady`.
 */
suspend fun RulebookEngine.overtimeGenerateReady(
    lines: List<JsonObject>, hasLineManager: Boolean, choices: JsonObject, reports: List<JsonObject>, reportsState: OvertimeReadState,
): JsonObject? = call(
    "overtimeGenerateReady",
    args(obj(
        "lines" to JsonArray(lines), "hasLineManager" to JsonPrimitive(hasLineManager), "choices" to choices, "reports" to JsonArray(reports),
        "reportsState" to JsonPrimitive(reportsState.id),
    )),
).valueOrNull() as? JsonObject

/**
 * `overtimeReportSnapshot({ userId, userName, companyName, rangeStart, rangeEnd, lines, generatedBy })`: the saved
 * copy's fields. No `generatedAt` (P90). iOS: `CanonicalBusinessEngine.overtimeReportSnapshot`.
 */
suspend fun RulebookEngine.overtimeReportSnapshot(input: JsonObject): JsonObject? =
    call("overtimeReportSnapshot", args(input)).valueOrNull() as? JsonObject

/**
 * `overtimeReportOutOfDate({ report, lines })` for every report, in trips of [tripSizeCarrying] (every call carries every line). iOS:
 * `CanonicalBusinessEngine.overtimeReportOutOfDate`.
 */
suspend fun RulebookEngine.overtimeReportsOutOfDate(reports: List<JsonObject>, lines: List<JsonObject>): List<Boolean>? {
    val all = JsonArray(lines)
    return answers("overtimeReportOutOfDate", reports.map { args(obj("report" to it, "lines" to all)) }, TripSize.carrying(all))?.map { it.boolOf() ?: return null }
}

/** `OvertimeReadState`: how far one of the lists behind a saved report's check has come. */
enum class OvertimeReadState(val id: String) {
    Reading("reading"),
    Read("read"),
    Failed("failed"),
}

/** `OvertimeReportReads`: what must have been read before a saved report can be called out of date or up to date. */
data class OvertimeReportReads(
    /** The organisation document. */
    val workingHours: OvertimeReadState,
    /** The users and the operatives rows, which tell every id the person goes by. */
    val people: OvertimeReadState,
    val bookings: OvertimeReadState,
    val managerSiteBookings: OvertimeReadState,
    val requests: OvertimeReadState,
    val reviews: OvertimeReadState,
) {
    private val all get() = listOf(workingHours, people, bookings, managerSiteBookings, requests, reviews)

    /** Every one of them was read. */
    val read: Boolean get() = all.all { it == OvertimeReadState.Read }

    /** Some of them have not been answered yet. */
    val reading: Boolean get() = OvertimeReadState.Reading in all

    /** Some of them could not be read. */
    val failed: Boolean get() = OvertimeReadState.Failed in all

    /** The page has waited long enough: what has not answered counts as not read. */
    fun waited(): OvertimeReportReads {
        fun OvertimeReadState.over() = if (this == OvertimeReadState.Reading) OvertimeReadState.Failed else this
        return OvertimeReportReads(workingHours.over(), people.over(), bookings.over(), managerSiteBookings.over(), requests.over(), reviews.over())
    }

    internal fun json(): JsonObject = obj(
        "workingHours" to JsonPrimitive(workingHours.id), "people" to JsonPrimitive(people.id), "bookings" to JsonPrimitive(bookings.id),
        "managerSiteBookings" to JsonPrimitive(managerSiteBookings.id), "requests" to JsonPrimitive(requests.id), "reviews" to JsonPrimitive(reviews.id),
    )
}

/** `OvertimeReportCheck`: [Checking] while something is still being read, [Unread] when something could not be, so nobody can say. */
enum class OvertimeReportCheck(val id: String) {
    OutOfDate("outOfDate"),
    UpToDate("upToDate"),
    Checking("checking"),
    Unread("unread"),
}

/**
 * `overtimeReportCheck({ report, reads, personIds, bookings, reviews, requests, organization, timeZone })` (1.194.2 §25) for every
 * one of [reports] (`parseOvertimeReportDocument`), in trips of [tripSizeCarrying]: whether it still matches the bookings of its own
 * range, the one answer for every list of saved reports and for the note on the PDF. [organization] null: not read. iOS: none yet
 * (its range page calls `overtimeReportOutOfDate`).
 */
suspend fun RulebookEngine.overtimeReportChecks(
    reports: List<JsonObject>, reads: OvertimeReportReads, personIds: List<String>, bookings: List<JsonObject>,
    reviews: List<JsonObject>, requests: List<JsonObject>, organization: JsonObject?, timeZone: String,
): List<OvertimeReportCheck>? {
    if (reports.isEmpty()) return emptyList()
    val lists = obj(
        "reads" to reads.json(), "personIds" to JsonArray(personIds.map(::JsonPrimitive)), "bookings" to JsonArray(bookings), "reviews" to JsonArray(reviews),
        "requests" to JsonArray(requests), "organization" to (organization ?: JsonNull), "timeZone" to JsonPrimitive(timeZone),
    )
    return answers("overtimeReportCheck", reports.map { args(JsonObject(mapOf<String, JsonElement>("report" to it) + lists)) }, TripSize.carrying(lists))
        ?.map { answer -> OvertimeReportCheck.entries.firstOrNull { it.id == answer.textOf() } ?: return null }
}

/** `OvertimeReportEarlyWarning`: the question before an overtime report is made while its period is still running, with both buttons. */
data class OvertimeEarlyWarning(val title: String, val message: String, val confirm: String, val cancel: String)

/**
 * `overtimeReportEarlyWarning({ rangeEnd, todayKey })` (1.194.2 §25): [Answered.value] null when there is nothing to ask. [todayKey]
 * is the organisation's day. iOS: none yet.
 */
suspend fun RulebookEngine.overtimeReportEarlyWarning(rangeEnd: String, todayKey: String): Answered<OvertimeEarlyWarning>? {
    val answer = call("overtimeReportEarlyWarning", args(obj("rangeEnd" to JsonPrimitive(rangeEnd), "todayKey" to JsonPrimitive(todayKey)))).valueOrNull().orNone() ?: return null
    val warning = answer.value ?: return Answered(null)
    return Answered(OvertimeEarlyWarning(
        warning.text("title") ?: return null, warning.text("message") ?: return null, warning.text("confirm") ?: return null, warning.text("cancel") ?: return null,
    ))
}

/**
 * `parseOvertimeReportDocument(id, data)` for every saved report (a document it rejects is left out). The only reader of
 * overtime reports (the Overtime page and the Payrun snapshot; known issue #117). iOS:
 * `CanonicalBusinessEngine.parseOvertimeReportDocument(docId:data:)` (`Rulebook+PayeOvertime.swift`).
 */
suspend fun RulebookEngine.parseOvertimeReports(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseOvertimeReportDocument", documents)

/**
 * `overtimeReportRows(snapshot, { timeZone, generatedByName, nowMs, organization, outOfDate })`: every text of the report PDF
 * (header, generated by / at, columns, table, total, footer, out-of-date note). 1.194.2: with [organization] the times are the
 * overtime's own, before and after the working day as two rows of one booking; only the document itself once it has been read,
 * null until then and never an empty map (the default working hours would give wrong times). [outOfDate]: `overtimeReportCheck`
 * said so. iOS: `CanonicalBusinessEngine.overtimeReportRows`.
 */
suspend fun RulebookEngine.overtimeReportRows(
    snapshot: JsonObject, timeZone: String, generatedByName: String?, nowMs: Long, organization: JsonObject? = null, outOfDate: Boolean = false,
): JsonObject? {
    val options = LinkedHashMap<String, JsonElement>()
    options["timeZone"] = JsonPrimitive(timeZone)
    options["generatedByName"] = str(generatedByName)
    options["nowMs"] = JsonPrimitive(nowMs)
    organization?.let { options["organization"] = it }
    if (outOfDate) options["outOfDate"] = JsonPrimitive(true)
    return call("overtimeReportRows", args(snapshot, JsonObject(options))).valueOrNull() as? JsonObject
}

// MARK: - Notices (§13)

/** `overtimeRequestRecipients(requester, roster)`. iOS: `CanonicalBusinessEngine.overtimeRequestRecipients`. */
suspend fun RulebookEngine.overtimeRequestRecipients(requester: JsonObject, roster: List<JsonObject>): List<String>? =
    call("overtimeRequestRecipients", args(requester, JsonArray(roster))).valueOrNull().texts()

/**
 * `overtimeRequestSubmittedMessage({ requesterName, rangeStart, rangeEnd })`: `{ title, message }`.
 * iOS: `CanonicalBusinessEngine.overtimeRequestSubmittedMessage`.
 */
suspend fun RulebookEngine.overtimeRequestSubmittedMessage(requesterName: String?, rangeStart: String, rangeEnd: String): JsonObject? =
    call(
        "overtimeRequestSubmittedMessage",
        args(obj("requesterName" to str(requesterName), "rangeStart" to JsonPrimitive(rangeStart), "rangeEnd" to JsonPrimitive(rangeEnd))),
    ).valueOrNull() as? JsonObject

/**
 * `overtimeReturnedRecipients(requester, decider, roster)`: the requester, unless they decided.
 * iOS: `CanonicalBusinessEngine.overtimeReturnedRecipients`.
 */
suspend fun RulebookEngine.overtimeReturnedRecipients(requesterId: String, decider: JsonObject, roster: List<JsonObject>): List<String>? =
    call("overtimeReturnedRecipients", args(JsonPrimitive(requesterId), decider, JsonArray(roster))).valueOrNull().texts()

/** `overtimeDeciderIsLineManager(decider, requester, roster)`. iOS: `CanonicalBusinessEngine.overtimeDeciderIsLineManager`. */
suspend fun RulebookEngine.overtimeDeciderIsLineManager(decider: JsonObject, requester: JsonObject, roster: List<JsonObject>): Boolean? =
    call("overtimeDeciderIsLineManager", args(decider, requester, JsonArray(roster))).valueOrNull().boolOf()

/**
 * `overtimeReturnedMessage({ deciderName, deciderIsLineManager })`: `{ title, message }`.
 * iOS: `CanonicalBusinessEngine.overtimeReturnedMessage`.
 */
suspend fun RulebookEngine.overtimeReturnedMessage(deciderName: String?, deciderIsLineManager: Boolean): JsonObject? =
    call(
        "overtimeReturnedMessage",
        args(obj("deciderName" to str(deciderName), "deciderIsLineManager" to JsonPrimitive(deciderIsLineManager))),
    ).valueOrNull() as? JsonObject

/** `OVERTIME_REQUEST_SUBMITTED_TYPE` / `OVERTIME_REQUEST_REVIEWED_TYPE`: the inbox row types. iOS: `AppNotificationType`. */
suspend fun RulebookEngine.overtimeNoticeType(name: String): String? = constant(name).valueOrNull().textOf()

// MARK: - A direct change (a person who may change their own booking at once)

/**
 * `overtimeDirectWrites({ booking, action, userId, reviewerId, organization, timeZone, platform: 'android' })`: a tick, ✕
 * or ⚙ on the person's own booking as its writes, `{ bookingWrite, bookingDelete, reviewWrite, hoursChanged }`.
 * [Answered.value] null: not allowed on this booking. [action] is `{ action: 'approve' | 'strike' }` or
 * `{ action: 'edit', start, end, multiplier }`. iOS: `CanonicalBusinessEngine.overtimeDirectWrites`.
 */
suspend fun RulebookEngine.overtimeDirectWrites(booking: JsonObject, action: JsonObject, userId: String, organization: JsonObject, timeZone: String): Answered<JsonObject>? =
    call("overtimeDirectWrites", args(obj(
        "booking" to booking, "action" to action, "userId" to JsonPrimitive(userId), "reviewerId" to JsonPrimitive(userId),
        "organization" to organization, "timeZone" to JsonPrimitive(timeZone), "platform" to JsonPrimitive("android"),
    ))).valueOrNull().orNone()

/**
 * `bookingHoursChangedNotice({ owner, booking, removed })`: the inbox row (`{ type, title, message, relatedId, dayKey }`)
 * for each of `bookingHoursChangedRecipients`. iOS words it in Swift (`notifyBookingHoursChangedByOwner`), the same text.
 */
suspend fun RulebookEngine.bookingHoursChangedNotice(owner: JsonObject, booking: JsonObject, removed: Boolean): JsonObject? =
    call("bookingHoursChangedNotice", args(obj("owner" to owner, "booking" to booking, "removed" to JsonPrimitive(removed)))).valueOrNull() as? JsonObject

/**
 * `OVERTIME_BOOKING_CHANGED_MEANWHILE_MESSAGE` (1.198.0): the booking under a direct ✓ ✕ ⚙ is no longer the one on screen (changed, deleted
 * or given to somebody else), so nothing was saved. iOS: none yet.
 */
suspend fun RulebookEngine.overtimeBookingChangedMeanwhileMessage(): String? = textConstant("OVERTIME_BOOKING_CHANGED_MEANWHILE_MESSAGE")
