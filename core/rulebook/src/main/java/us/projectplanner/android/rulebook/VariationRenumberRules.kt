package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Changing the tracker's order and a variation's number (RULEBOOK §22 "Tracker order and numbers", 1.52.0 to 1.109.0,
// and the copies and notice of 1.146.0: P133, P247, P248). iOS twins: the `CanonicalBusinessEngine` functions of the same
// names in `Rulebook+Variations.swift`, called by `FirebaseBackend.applyVariationOrder` and `changeVariationNumber`.
// Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun obj(vararg fields: Pair<String, JsonElement>) = JsonObject(mapOf(*fields))

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asFlag(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/**
 * A row of `parseVariationDocument` as the renumber rules take it (web `variationNumberChangeRow`, iOS
 * `Variation.rulebookInput`): the reader's `submittedAtMs` / `closedAtMs` under the names the rules read.
 */
fun variationRenumberInput(row: JsonObject): JsonObject = JsonObject(
    listOf("id", "voNumber", "status", "isDeleted", "voNumberLocked", "sequence", "numberHistory", "statusHistory").associateWith { row[it] ?: JsonNull } +
        mapOf("submittedAt" to (row["submittedAtMs"] ?: JsonNull), "closedAt" to (row["closedAtMs"] ?: JsonNull)),
)

/** The tracker's `prefix`, `padding` and `orderLocked` (`parseVariationTrackerDocument`), as the number rules take them. */
data class VariationNumbering(val prefix: String, val padding: Int, val orderLocked: Boolean) {
    internal val json get() = obj("prefix" to JsonPrimitive(prefix), "padding" to JsonPrimitive(padding), "orderLocked" to JsonPrimitive(orderLocked))
}

/**
 * `variationRenumberConflict(base, live)`: a number, place, status or removal changed, or a variation appeared, since
 * [base] was on screen. iOS: `CanonicalBusinessEngine.variationRenumberConflict`.
 */
suspend fun RulebookEngine.variationRenumberConflict(base: List<JsonObject>, live: List<JsonObject>): Boolean? =
    call("variationRenumberConflict", args(JsonArray(base), JsonArray(live))).valueOrNull().asFlag()

/** `variationStaleNumberLocks(rows)`: the ids of Open variations still stored with `voNumberLocked: true`. iOS: same name. */
suspend fun RulebookEngine.variationStaleNumberLocks(rows: List<JsonObject>): List<String>? =
    call("variationStaleNumberLocks", args(JsonArray(rows))).valueOrNull().asTexts()

/**
 * `variationRenumberMissingRefusal(changes, storedIds)`: why an order cannot be saved when a changed row has no
 * `variations/{id}` document; [Answered.value] null when none is missing. iOS: same name.
 */
suspend fun RulebookEngine.variationRenumberMissingRefusal(changes: List<VariationPlanRow>, storedIds: List<String>): Answered<String>? {
    val rows = changes.map { obj("id" to JsonPrimitive(it.id), "from" to JsonPrimitive(it.from)) }
    return textOrNone(call("variationRenumberMissingRefusal", args(JsonArray(rows), JsonArray(storedIds.map(::JsonPrimitive)))).valueOrNull())
}

private fun textOrNone(answer: JsonElement?): Answered<String>? = when (answer) {
    null -> null
    JsonNull -> Answered(null)
    else -> answer.asText()?.let { Answered(it) }
}

/**
 * `variationRenumberWriteFields({ stored, to, sequence, at, byUid }).set`: the number (with its history) and place to
 * write on one variation; [Answered.value] null when it already has them. [atMs] is written into the history entry's
 * `at`: its path is `numberHistory.{last}.at`. iOS: same name.
 */
suspend fun RulebookEngine.variationRenumberWriteFields(stored: JsonObject, to: String, sequence: Int, atMs: Long, byUid: String): Answered<JsonObject>? {
    val input = obj("stored" to stored, "to" to JsonPrimitive(to), "sequence" to JsonPrimitive(sequence), "at" to JsonPrimitive(atMs), "byUid" to JsonPrimitive(byUid))
    return when (val answer = call("variationRenumberWriteFields", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> ((answer as? JsonObject)?.get("set") as? JsonObject)?.let { Answered(it) }
    }
}

/** `variationNumberChangeChoice`'s answer. */
sealed interface VariationNumberChange {
    /** [number] as it will be written; [question] is asked first when the number was on another variation. */
    data class Allowed(val number: String, val question: String?) : VariationNumberChange
    data class Refused(val message: String) : VariationNumberChange
}

/**
 * `variationNumberChangeChoice({ typed, variationId, variations, tracker, role, managesJob })`: whether [typed] may become
 * this Open variation's number. [variations] are every variation of the job, removed ones included
 * ([variationRenumberInput]). iOS: same name.
 */
suspend fun RulebookEngine.variationNumberChangeChoice(
    typed: String,
    variationId: String,
    variations: List<JsonObject>,
    tracker: VariationNumbering,
    role: JsonObject,
    managesJob: Boolean,
): VariationNumberChange? {
    val input = obj(
        "typed" to JsonPrimitive(typed), "variationId" to JsonPrimitive(variationId), "variations" to JsonArray(variations),
        "tracker" to tracker.json, "role" to role, "managesJob" to JsonPrimitive(managesJob),
    )
    val answer = call("variationNumberChangeChoice", args(input)).valueOrNull() as? JsonObject ?: return null
    return when (answer["ok"].asFlag()) {
        true -> VariationNumberChange.Allowed(answer.text("number") ?: return null, answer.text("needsConfirm")?.takeIf { it.isNotEmpty() })
        false -> VariationNumberChange.Refused(answer.text("message") ?: return null)
        null -> null
    }
}

/** What Change number writes on `variations/{id}`; [clearStaleLockFirst]: the stored lock is cleared on its own first. */
data class VariationNumberWrite(val set: JsonObject, val clearStaleLockFirst: Boolean)

/**
 * `variationNumberChangeWriteFields({ stored, number, at, byUid, platform: 'android', variationId, variations, tracker })`:
 * number, history, place and stamps. [Answered.value] null when there is nothing to change (pinned, or already its number).
 * iOS: same name.
 */
suspend fun RulebookEngine.variationNumberChangeWriteFields(
    stored: JsonObject,
    variationId: String,
    variations: List<JsonObject>,
    tracker: VariationNumbering,
    number: String,
    atMs: Long,
    byUid: String,
): Answered<VariationNumberWrite>? {
    val input = obj(
        "stored" to stored, "number" to JsonPrimitive(number), "at" to JsonPrimitive(atMs), "byUid" to JsonPrimitive(byUid), "platform" to JsonPrimitive("android"),
        "variationId" to JsonPrimitive(variationId), "variations" to JsonArray(variations), "tracker" to tracker.json,
    )
    return when (val answer = call("variationNumberChangeWriteFields", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonObject)?.let {
            Answered(VariationNumberWrite(it["set"] as? JsonObject ?: return null, it["clearStaleLockFirst"].asFlag() ?: return null))
        }
    }
}

/** What a renumber writes on `variationTrackers/{jobId}`: a new document ([create]) or a partial update. */
data class VariationTrackerWrite(val set: JsonObject, val remove: List<String>, val create: Boolean)

/**
 * `variationTrackerWriteFields(stored, { kind: 'renumbered' })`: one version more, in the same transaction as the order.
 * [Answered.value] null with no tracker document. iOS: `CanonicalBusinessEngine.variationTrackerRenumberedFields`.
 */
suspend fun RulebookEngine.variationTrackerRenumberedFields(stored: JsonObject?): Answered<VariationTrackerWrite>? =
    when (val answer = call("variationTrackerWriteFields", args(stored ?: JsonNull, obj("kind" to JsonPrimitive("renumbered")))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> trackerWrite(answer, create = false)?.let { Answered(it) }
    }

private fun trackerWrite(answer: JsonElement, create: Boolean?): VariationTrackerWrite? {
    val row = answer as? JsonObject ?: return null
    return VariationTrackerWrite(row["set"] as? JsonObject ?: return null, row["remove"].asTexts() ?: return null, create ?: row["create"].asFlag() ?: return null)
}

/**
 * `variationNumberChangeTrackerWriteFields(stored, { parentId, parentType, actorUid, at })`: the tracker write of Change
 * number, always written: one version more, or the job's first tracker document (`enabledAt` is [atMs]). iOS: same name.
 */
suspend fun RulebookEngine.variationNumberChangeTrackerWriteFields(stored: JsonObject?, parentId: String, parentType: String, actorUid: String, atMs: Long): VariationTrackerWrite? {
    val input = obj("parentId" to JsonPrimitive(parentId), "parentType" to JsonPrimitive(parentType), "actorUid" to JsonPrimitive(actorUid), "at" to JsonPrimitive(atMs))
    return trackerWrite(call("variationNumberChangeTrackerWriteFields", args(stored ?: JsonNull, input)).valueOrNull() ?: return null, create = null)
}

/** The two copies of a renumbered variation: [item] for `settings/variationItem_{id}` (null: nothing to write), [log] its entry in the job's log. */
data class VariationCopyWrites(val item: VariationSaveFields?, val log: VariationSaveFields)

/**
 * `variationRenumberCopyWrites({ variationId, stored, set, item, actorUserId, atMs, numberChange })`: what a saved
 * renumber ([set] on the variation as the transaction read it, [stored]) writes on its settings copies. [numberChange]:
 * for Change number, the job's variations and tracker as [variationNumberChangeWriteFields] took them. iOS builds the same
 * two in Swift (`applyVariationOrder`, `changeVariationNumber`).
 */
suspend fun RulebookEngine.variationRenumberCopyWrites(
    variationId: String,
    stored: JsonObject,
    set: JsonObject,
    item: JsonObject?,
    actorUserId: String,
    atMs: Long,
    numberChange: Pair<List<JsonObject>, VariationNumbering>? = null,
): VariationCopyWrites? {
    val input = obj(
        "variationId" to JsonPrimitive(variationId), "stored" to stored, "set" to set, "item" to (item ?: JsonNull),
        "actorUserId" to JsonPrimitive(actorUserId), "atMs" to JsonPrimitive(atMs),
        "numberChange" to (numberChange?.let { (rows, tracker) -> obj("variations" to JsonArray(rows), "tracker" to tracker.json) } ?: JsonNull),
    )
    val answer = call("variationRenumberCopyWrites", args(input)).valueOrNull() as? JsonObject ?: return null
    val copy = when (val value = answer["item"]) {
        null, JsonNull -> null
        else -> variationSaveFields(value) ?: return null
    }
    return VariationCopyWrites(copy, variationSaveFields(answer["log"]) ?: return null)
}

/**
 * `variationRenumberedNotices(input)`: "Variation numbers updated on {job} by {name}" for everyone who hears about the job,
 * never the person who did it. Only when a number changed. iOS: `NotificationService.notifyVariationRenumbered`.
 */
suspend fun RulebookEngine.variationRenumberedNotices(
    organizationId: String,
    parentId: String,
    parentName: String?,
    actorName: String,
    roster: List<JsonObject>,
    jobManagerUserIds: List<String>,
    actorUserId: String,
): List<JsonObject>? {
    val input = obj(
        "organizationId" to JsonPrimitive(organizationId), "parentId" to JsonPrimitive(parentId), "parentName" to (parentName?.let(::JsonPrimitive) ?: JsonNull),
        "actorName" to JsonPrimitive(actorName), "roster" to JsonArray(roster), "jobManagerUserIds" to JsonArray(jobManagerUserIds.map(::JsonPrimitive)), "actorUserId" to JsonPrimitive(actorUserId),
    )
    return (call("variationRenumberedNotices", args(input)).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }
}

// MARK: - The tracker's words

/** `variationRenumberSavedMessage(changed, copiesFailed)`: "Saved: VO-003 → VO-004." or "Order saved. No numbers changed.". iOS: same name. */
suspend fun RulebookEngine.variationRenumberSavedMessage(changed: List<Pair<String, String>>, copiesFailed: Boolean): String? {
    val rows = changed.map { (from, to) -> obj("from" to JsonPrimitive(from), "to" to JsonPrimitive(to)) }
    return call("variationRenumberSavedMessage", args(JsonArray(rows), JsonPrimitive(copiesFailed))).valueOrNull().asText()
}

/** `variationRenumberFailedMessage(reason)`: "Nothing was renumbered: {reason}". iOS: same name. */
suspend fun RulebookEngine.variationRenumberFailedMessage(reason: String): String? =
    call("variationRenumberFailedMessage", args(JsonPrimitive(reason))).valueOrNull().asText()

/** `variationReopenedMessage(voNumber)`: "VO-003 is open again. …". iOS: same name. */
suspend fun RulebookEngine.variationReopenedMessage(voNumber: String): String? =
    call("variationReopenedMessage", args(JsonPrimitive(voNumber))).valueOrNull().asText()

/** The renumber's fixed words (iOS `CanonicalBusinessEngine` constants of the same names). */
object VariationRenumberText {
    const val PINNED_MESSAGE = "VARIATION_PINNED_MESSAGE"
    const val STALE_MESSAGE = "VARIATION_RENUMBER_STALE_MESSAGE"
    const val REOPEN_BUTTON_LABEL = "VARIATION_REOPEN_BUTTON_LABEL"
    const val CHANGE_NUMBER_BUTTON_LABEL = "VARIATION_NUMBER_CHANGE_BUTTON_LABEL"
    const val CHANGE_NUMBER_NOT_FOUND_MESSAGE = "VARIATION_NUMBER_CHANGE_NOT_FOUND_MESSAGE"
    const val REUSE_CONFIRM_BUTTON_LABEL = "VARIATION_NUMBER_REUSE_CONFIRM_BUTTON_LABEL"
}
