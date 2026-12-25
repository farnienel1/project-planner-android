package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Review Timesheet (parity A67): who reviews a sheet, whether its lines may still be decided, and the line manager's
// approve / decline of price work and expenses (RULEBOOK §8; web `lib/canonical/timesheetEntryReviews.ts`,
// `timesheetPeriod.ts`, `lineManager.ts`). iOS: the `CanonicalBusinessEngine` wrappers of the same names
// (`Rulebook+Timesheets.swift`, `Rulebook+TimesheetLateExtras.swift`, `TimesheetApprovalPolicy` in
// `InvoicingView.swift`). Kotlin only passes inputs and returns answers; null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.boolAnswer(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.textAnswer(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.numberAnswer(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/**
 * `timesheetWriterIsReviewer({ writerUserId, subjectUserId, writerIsAdmin, writerFormerIds, writerAliasIds,
 * subjectLineManagerIds, roster })`: the writer reviews this sheet as the subject's line manager or an admin, never their
 * own under any id they go by. [input] carries exactly those keys. iOS: `TimesheetApprovalPolicy.writerIsReviewer`
 * (`InvoicingView.swift` :779) over `CanonicalBusinessEngine.timesheetWriterIsReviewer`.
 */
suspend fun RulebookEngine.timesheetWriterIsReviewer(input: JsonObject): Boolean? =
    call("timesheetWriterIsReviewer", args(input)).valueOrNull().boolAnswer()

/**
 * `lineManagerIds(user, roster)`: the person's active line managers as roster ids (none when they have no line manager).
 * Web passes it as `subjectLineManagerIds` (`lib/timesheets/timesheetApprovalPolicy.ts lineManagerUserIds`); iOS reads
 * the stored `assignedManagerUserIds` (`LineManagerSupport.swift lineManagerUserIds`).
 */
suspend fun RulebookEngine.lineManagerIds(user: JsonObject, roster: List<JsonObject>): List<String>? =
    (call("lineManagerIds", args(user, JsonArray(roster))).valueOrNull() as? JsonArray)?.map { it.textAnswer() ?: return null }

/**
 * `timesheetLineReviewActionsAllowed(sheet)`: no ✓ ✕ ⚙ on any line of an exported sheet. iOS:
 * `TimesheetApprovalPolicy.lineReviewActionsAllowed`.
 */
suspend fun RulebookEngine.timesheetLineReviewActionsAllowed(sheet: JsonObject): Boolean? =
    call("timesheetLineReviewActionsAllowed", args(sheet)).valueOrNull().boolAnswer()

/** `isTimesheetFullySigned(fields, hasLineManager)` over `parseTimesheetStatusFields`. iOS: same name. */
suspend fun RulebookEngine.isTimesheetFullySigned(fields: JsonObject, hasLineManager: Boolean): Boolean? =
    call("isTimesheetFullySigned", args(fields, JsonPrimitive(hasLineManager))).valueOrNull().boolAnswer()

/** `isTimesheetAwaitingSignOff(fields, hasLineManager)` over `parseTimesheetStatusFields`. iOS: same name. */
suspend fun RulebookEngine.isTimesheetAwaitingSignOff(fields: JsonObject, hasLineManager: Boolean): Boolean? =
    call("isTimesheetAwaitingSignOff", args(fields, JsonPrimitive(hasLineManager))).valueOrNull().boolAnswer()

/**
 * `parseTimesheetEntryReviews(sheet)`: the stored `extraEntryReviews` map, or [JsonNull] when the sheet has none (a
 * legacy sheet). Null only when the engine had no answer. iOS: called inside
 * `CanonicalBusinessEngine.timesheetEntryReviewWriteFields` (`Rulebook+TimesheetLateExtras.swift` :260).
 */
suspend fun RulebookEngine.parseTimesheetEntryReviews(sheet: JsonObject): JsonElement? {
    val answer = call("parseTimesheetEntryReviews", args(sheet))
    if (answer !is RuleAnswer.Value) return null
    return answer.json as? JsonObject ?: JsonNull
}

/**
 * `timesheetEntryReviewWriteFields({ stored, entries, reviewedByUserId, reviewedAtMs, exported, sheet, sheetDocId })`:
 * the dotted `extraEntryReviews.{id}` fields of a reviewer's price work and expense decisions, only the ones that
 * changed. [entries] are `{ id, amount, managerDecision, managerRevisedAmount, reviewFingerprint }`. iOS:
 * `CanonicalBusinessEngine.timesheetEntryReviewWriteFields(storedSheet:entryRows:reviewedByUserId:reviewedAtMs:exported:sheetDocId:)`
 * (`Rulebook+TimesheetLateExtras.swift` :249), which passes the parsed stored reviews and the stored sheet as here.
 */
suspend fun RulebookEngine.timesheetEntryReviewWriteFields(
    sheet: JsonObject?,
    stored: JsonElement,
    entries: List<JsonObject>,
    reviewedByUserId: String,
    reviewedAtMs: Long,
    exported: Boolean,
    sheetDocId: String?,
): JsonObject? {
    val input = buildMap<String, JsonElement> {
        put("stored", stored)
        put("entries", JsonArray(entries))
        put("reviewedByUserId", JsonPrimitive(reviewedByUserId))
        put("reviewedAtMs", JsonPrimitive(reviewedAtMs))
        put("exported", JsonPrimitive(exported))
        put("sheet", sheet ?: JsonNull)
        if (!sheetDocId.isNullOrEmpty()) put("sheetDocId", JsonPrimitive(sheetDocId))
    }
    return call("timesheetEntryReviewWriteFields", args(JsonObject(input))).valueOrNull() as? JsonObject
}

/**
 * `timesheetEntryId(sheetDocId, kind, index, entry)`: the stored id of a price work (`priceWork`) or expense (`expense`)
 * row, or the id derived from its position and fields when it has none (the same id `parseTimesheetEntries` gives it).
 * iOS: `CanonicalBusinessEngine.timesheetEntryId`.
 */
suspend fun RulebookEngine.timesheetEntryId(sheetDocId: String, kind: String, index: Int, entry: JsonObject): String? =
    call("timesheetEntryId", args(JsonPrimitive(sheetDocId), JsonPrimitive(kind), JsonPrimitive(index), entry)).valueOrNull().textAnswer()

/**
 * `timesheetEntryEffectiveAmount(decision, revisedAmount, amount)`: what an entry pays under its decision (0 declined,
 * the revised amount in pennies when edited). iOS: `CanonicalBusinessEngine.timesheetEntryEffectiveAmount`.
 */
suspend fun RulebookEngine.timesheetEntryEffectiveAmount(decision: String, revisedAmount: Double?, amount: Double): Double? =
    call(
        "timesheetEntryEffectiveAmount",
        args(JsonPrimitive(decision), revisedAmount?.let(::JsonPrimitive) ?: JsonNull, JsonPrimitive(amount)),
    ).valueOrNull().numberAnswer()

/**
 * `roundPennies(amount)`: money in whole pence, a half upwards (22.125 is 22.13). Null when the engine had no answer. iOS:
 * `CanonicalBusinessEngine.roundPennies`, which gives the amount itself back then.
 */
suspend fun RulebookEngine.roundPennies(amount: Double): Double? =
    call("roundPennies", args(JsonPrimitive(amount))).valueOrNull().numberAnswer()

/**
 * `timesheetEntryDeclinedWaiting(entry)` (1.167.0) for each of [entries] (`{ managerDecision, managerRevisedAmount }`): one the
 * line manager declined and the person has changed since. It pays nothing until it is reviewed again. No iOS wrapper yet.
 */
suspend fun RulebookEngine.timesheetEntriesDeclinedWaiting(entries: List<JsonObject>): List<Boolean>? =
    if (entries.isEmpty()) emptyList()
    else batchInTrips(entries.map { RuleCall("timesheetEntryDeclinedWaiting", args(it)) }).map { it.valueOrNull().boolAnswer() ?: return null }
