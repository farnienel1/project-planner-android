package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.healthSafetyDocumentWriteFields
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.text

/**
 * What one save changes in one list of a job's health & safety document: only the [rows] it adds or changes, never the
 * whole list, so nothing a colleague saved meanwhile is put back or lost (RULEBOOK §1, "Nobody's row is lost to an old
 * copy"). A changed row holds its `id` and only the fields that change; an instant is [storedInstant].
 */
data class HsRowChange(val field: String, val rows: List<JsonObject>)

/** An instant in a row as a stored Timestamp is read, so it is written as one ([StoredRows]). */
fun storedInstant(epochMs: Long): JsonObject = JsonObject(mapOf(
    "seconds" to JsonPrimitive(Math.floorDiv(epochMs, 1_000L)),
    "nanoseconds" to JsonPrimitive(Math.floorMod(epochMs, 1_000L).toInt() * 1_000_000),
))

/** A health & safety update ready to hand over: the builder's fields with every instant as a token of its Timestamp. */
internal data class HsDocumentWrite(val write: RulebookWrite, val tokens: Map<String, Any?>)

/** The stored rows of [field], in order. */
internal fun storedHsRows(stored: JsonObject?, field: String): List<JsonObject> =
    (stored?.get(field) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

/** Where in [rows] the row with [id] is (`normalizeDocumentId` on both), or -1. */
internal suspend fun TransactionWriter.hsRowIndex(engine: RulebookEngine, rows: List<JsonObject>, id: String): Int {
    val keys = engine.normalizeDocumentIds(rows.map { it.text("id").orEmpty() } + id) ?: noAnswer()
    return if (keys.last().isEmpty()) -1 else keys.dropLast(1).indexOf(keys.last())
}

/**
 * [change] made on [stored], the document as this transaction read it, through `healthSafetyDocumentWriteFields`: a new
 * row goes first, a changed one keeps its place, every other row goes back as it is stored. [more] are fields another
 * builder answered for the same update, and [remove] its field paths to delete.
 *
 * The mirror's builder (before 1.165.0) wants the finished list, so it is put together here; with 1.165.0's
 * `keepStoredRows` only [HsRowChange.rows] are sent and the rulebook does it.
 */
internal suspend fun TransactionWriter.hsDocumentWrite(
    engine: RulebookEngine,
    stored: JsonObject?,
    change: HsRowChange,
    more: Map<String, JsonElement> = emptyMap(),
    remove: List<String> = emptyList(),
): HsDocumentWrite {
    val rows = storedHsRows(stored, change.field).toMutableList()
    val added = mutableListOf<JsonObject>()
    for (row in change.rows) {
        val at = hsRowIndex(engine, rows, row.text("id").orEmpty())
        if (at < 0) added += row else rows[at] = JsonObject(rows[at] + row)
    }
    val answer = engine.healthSafetyDocumentWriteFields(stored, JsonObject(mapOf(change.field to JsonArray(added + rows)))) ?: noAnswer()
    val built = RulebookWrite.fromAnswer(answer) ?: noAnswer()
    // One pass over everything written, so two Timestamps never share a token.
    val (set, tokens) = StoredRows.tokenized(JsonObject(more + built.set)) { seconds, nanos -> timestamp(seconds, nanos) }
    return HsDocumentWrite(RulebookWrite(set as JsonObject, built.remove + remove), tokens)
}
