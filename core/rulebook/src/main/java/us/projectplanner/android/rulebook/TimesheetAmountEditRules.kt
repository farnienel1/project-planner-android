package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The line manager's ⚙ on a price work or expense amount in Review Timesheet (parity A67, RULEBOOK §8 1.139.0 / 1.140.0;
// web `lib/canonical/timesheetAmountEdit.ts`, `timesheetSavePlan.ts`, `timesheetLateExtras.ts`). iOS has no wrapper of
// these yet (its mirror is 1.133.0): the twins will be `CanonicalBusinessEngine` wrappers of the same names. Kotlin only
// passes inputs and returns answers; null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/**
 * `timesheetEntryAmountEdit({ priorDecision, originalAmount, revisedAmount })`: `{ managerDecision, managerRevisedAmount }`,
 * the decision and revised amount a typed amount gives one entry. Rulebook 1.140.0 keeps a declined entry's decision
 * "approved with the amount beside it", which pays the entry's own amount; 1.145.0 changes that (owner decision).
 */
suspend fun RulebookEngine.timesheetEntryAmountEdit(priorDecision: String?, originalAmount: Double, revisedAmount: Double): JsonObject? =
    call(
        "timesheetEntryAmountEdit",
        args(JsonObject(mapOf(
            "priorDecision" to (priorDecision?.let(::JsonPrimitive) ?: JsonNull),
            "originalAmount" to JsonPrimitive(originalAmount),
            "revisedAmount" to JsonPrimitive(revisedAmount),
        ))),
    ).valueOrNull() as? JsonObject

/** Which entry list of a sheet an amount edit is on (`timesheetReviewAmountEdit`'s `list`). */
object TimesheetAmountEditLists {
    const val PRICE_WORK = "priceWorkEntries"
    const val EXPENSES = "expenseEntries"
    const val LATE_EXTRAS = "lateExtras"
}

/**
 * `timesheetReviewAmountEdit({ sheet, list, entryId, newAmount, writerUserId, writerIsReviewer, reviewedAtMs })`:
 * `{ refusal, message, entry, sheet, reviewWrite, entryReviews, follows }`. [sheet] is the sheet as read (its entries from
 * `parseTimesheetEntries`, late extras from `parseTimesheetLateExtras`). [newAmount] is the typed amount: a number, or the
 * text itself when it is not one, so the rule's own `badAmount` refusal answers it. The answer's `sheet` is saved as
 * `next` through [timesheetSavePlan]; `reviewWrite` is never written on its own (RULEBOOK §8 1.140.0).
 */
suspend fun RulebookEngine.timesheetReviewAmountEdit(
    sheet: JsonObject,
    list: String,
    entryId: String,
    newAmount: JsonPrimitive,
    writerUserId: String,
    writerIsReviewer: Boolean,
    reviewedAtMs: Long,
): JsonObject? =
    call(
        "timesheetReviewAmountEdit",
        args(JsonObject(mapOf(
            "sheet" to sheet,
            "list" to JsonPrimitive(list),
            "entryId" to JsonPrimitive(entryId),
            "newAmount" to newAmount,
            "writerUserId" to JsonPrimitive(writerUserId),
            "writerIsReviewer" to JsonPrimitive(writerIsReviewer),
            "reviewedAtMs" to JsonPrimitive(reviewedAtMs),
        ))),
    ).valueOrNull() as? JsonObject

/**
 * `timesheetSavePlan(input)`: `{ action, update, deleteKeys, timestampFields, serverTimestampFields, withWriteMetadata,
 * refusal, entryReviews }` (RULEBOOK §8 1.139.0). [input] carries the keys the rule documents: `stored` (the sheet read
 * fresh, instants as `{ seconds, nanoseconds }`), `loaded`, `next`, `writerUserId`, `writerIsReviewer`,
 * `subjectHasLineManager`, `organizationId`, `userId`, `documentId`, `ownerUserIds`, `timeZone`,
 * `period { startDayKey, endDayKey }`, `nowMs`, `makingChanges`.
 */
suspend fun RulebookEngine.timesheetSavePlan(input: JsonObject): JsonObject? =
    call("timesheetSavePlan", args(input)).valueOrNull() as? JsonObject

/**
 * `parseTimesheetLateExtras(sheetDocId, sheet, { timeZone, organizationId, ownerUserIds })`: the stored late extras in
 * stored order, each with its kind and late decision. Null: no answer.
 */
suspend fun RulebookEngine.parseTimesheetLateExtras(
    documentId: String,
    sheet: JsonObject,
    timeZone: String,
    organizationId: String,
    ownerUserIds: List<String>,
): JsonArray? =
    call(
        "parseTimesheetLateExtras",
        args(
            JsonPrimitive(documentId),
            sheet,
            JsonObject(mapOf(
                "timeZone" to JsonPrimitive(timeZone),
                "organizationId" to JsonPrimitive(organizationId),
                "ownerUserIds" to JsonArray(ownerUserIds.map(::JsonPrimitive)),
            )),
        ),
    ).valueOrNull() as? JsonArray

