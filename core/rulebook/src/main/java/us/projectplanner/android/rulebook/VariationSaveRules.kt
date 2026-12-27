package us.projectplanner.android.rulebook

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Saving a variation (RULEBOOK §22 "Saving a variation" 1.146.0, "Line items" 1.52.0; web
// `lib/canonical/variationSaves.ts`, `variations.ts`). iOS builds the same documents in Swift
// (`FirebaseBackend+Variations.swift` `saveVariation`, `Variation.withStatus`, `NotificationService.notifyVariationAdded`)
// and calls `variationLabourLineFields`, `variationMaterialQuantityError`, `variationCustomLineError` and
// `variationSubcontractorLineError` through its `CanonicalBusinessEngine` wrappers. Kotlin only passes inputs and
// returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun obj(vararg fields: Pair<String, JsonElement>) = JsonObject(mapOf(*fields))

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/** A list of field paths in an answer; null when it is not a list of texts. */
private fun JsonObject.paths(name: String): List<String>? = when (val v = this[name]) {
    null, is JsonNull -> emptyList()
    else -> v.asTexts()
}

/**
 * What a variation save writes: [fields] hold epoch milliseconds (or a stored `{ seconds, nanoseconds }`) at every path
 * in [timestampFields] ("statusHistory.0.at"), which the app writes as its SDK Timestamps. Web: `VariationSaveFields`.
 */
data class VariationSaveFields(val fields: JsonObject, val timestampFields: List<String>)

/** A partial update of a variation: `{ set, remove, timestampFields }` (`variationEditFields`, `variationStatusChangeFields`). */
data class VariationWrite(val set: JsonObject, val remove: List<String>, val timestampFields: List<String>) {
    val isEmpty: Boolean get() = set.isEmpty() && remove.isEmpty()
}

private fun saveFields(answer: JsonElement?): VariationSaveFields? {
    val row = answer as? JsonObject ?: return null
    return VariationSaveFields(row["fields"] as? JsonObject ?: return null, row.paths("timestampFields") ?: return null)
}

private fun write(answer: JsonElement?): VariationWrite? {
    val row = answer as? JsonObject ?: return null
    return VariationWrite(row["set"] as? JsonObject ?: return null, row.paths("remove") ?: return null, row.paths("timestampFields") ?: return null)
}

private fun VariationSaveFields.json() = obj("fields" to fields, "timestampFields" to JsonArray(timestampFields.map(::JsonPrimitive)))

// MARK: - Reading and writing a variation

/**
 * `variationSaveRow(docId, data, { nowMs })`: a stored variation as a save reads it, a line's crew or quantity number only
 * where the stored line has them. Null without an answer or an id.
 */
suspend fun RulebookEngine.variationSaveRow(docId: String, data: JsonObject, nowMs: Long): JsonObject? =
    call("variationSaveRow", args(JsonPrimitive(docId), data, obj("nowMs" to JsonPrimitive(nowMs)))).valueOrNull() as? JsonObject

/** `variationRowWithCounters(row)`: [row] with the three stored counters worked out from its lines (`variationTotals`). */
suspend fun RulebookEngine.variationRowWithCounters(row: JsonObject): JsonObject? =
    call("variationRowWithCounters", args(row)).valueOrNull() as? JsonObject

/** `variationFields(row)`: the whole document of `variations/{id}`. iOS: `VariationCodec.map`. */
suspend fun RulebookEngine.variationFields(row: JsonObject): VariationSaveFields? =
    saveFields(call("variationFields", args(row)).valueOrNull())

/** `variationItemCopyFields(row, organizationId)`: what `settings/variationItem_{id}` carries beside the variation's own fields. */
suspend fun RulebookEngine.variationItemCopyFields(row: JsonObject, organizationId: String): JsonObject? =
    call("variationItemCopyFields", args(row, JsonPrimitive(organizationId))).valueOrNull() as? JsonObject

/** The settings document ids of a variation's two copies: [item] `variationItem_{id}`, [log] `variations_{parentId}`. */
data class VariationCopyIds(val item: String, val log: String)

/** `variationCopyDocumentIds({ variationId, parentId })`. */
suspend fun RulebookEngine.variationCopyDocumentIds(variationId: String, parentId: String): VariationCopyIds? {
    val answer = call("variationCopyDocumentIds", args(obj("variationId" to JsonPrimitive(variationId), "parentId" to JsonPrimitive(parentId)))).valueOrNull() as? JsonObject
    return VariationCopyIds(answer?.text("item") ?: return null, answer.text("log") ?: return null)
}

/**
 * `variationEditFields(opened, next, stored)`: only what differs between the copy the editor opened and the edited one.
 * [stored] (1.198.0): the document as it is stored now, read in the transaction that writes the answer; a changed list of
 * lines is then laid over the stored one, so a line somebody else added stays. Null: the lines as they are in [next].
 */
suspend fun RulebookEngine.variationEditFields(opened: JsonObject, next: JsonObject, stored: JsonObject? = null): VariationWrite? =
    write(call("variationEditFields", JsonArray(listOfNotNull(opened, next, stored))).valueOrNull())

/**
 * `variationLogEntryFields(base, next, stored)`: the settings log's entry — whole with [base] null, else the id and what
 * changed, with [stored] as in [variationEditFields].
 */
suspend fun RulebookEngine.variationLogEntryFields(base: JsonObject?, next: JsonObject, stored: JsonObject? = null): VariationSaveFields? =
    saveFields(call("variationLogEntryFields", JsonArray(listOfNotNull(base ?: JsonNull, next, stored))).valueOrNull())

/**
 * `variationLogSave(stored, entry, { parentId, parentType, organizationId })`: the job's settings log
 * (`settings/variations_{parentId}`) with [entry] laid over its stored one. [stored] is the log document, null when there
 * is none (then the answer also carries the log's own fields). Null without an answer (an entry always has an id here).
 */
suspend fun RulebookEngine.variationLogSave(stored: JsonObject?, entry: VariationSaveFields, parentId: String, parentType: String, organizationId: String): VariationSaveFields? {
    val context = obj("parentId" to JsonPrimitive(parentId), "parentType" to JsonPrimitive(parentType), "organizationId" to JsonPrimitive(organizationId))
    return saveFields(call("variationLogSave", args(stored ?: JsonNull, entry.json(), context)).valueOrNull())
}

// MARK: - A new variation

/** `newVariationNumberChoice`'s answer: the number as it will be saved, and why it is refused (null: free). */
data class VariationNumberChoice(val voNumber: String, val error: String?)

/**
 * `newVariationNumberChoice(typed, existing)`: a blank number, or one another variation of the job holds or ever held
 * ([existing], removed ones included), is refused. iOS: `VariationStore.newVariationNumberChoice`.
 */
suspend fun RulebookEngine.newVariationNumberChoice(typed: String, existing: List<JsonObject>): VariationNumberChoice? {
    val answer = call("newVariationNumberChoice", args(JsonPrimitive(typed), JsonArray(existing))).valueOrNull() as? JsonObject
    return VariationNumberChoice(answer?.text("voNumber") ?: return null, answer.text("error"))
}

/**
 * `nextVariationNumber(rows, prefix, padding)`: the number after the highest ever issued on the job. iOS:
 * `VariationStore.nextVoNumber`.
 */
suspend fun RulebookEngine.nextVariationNumber(existing: List<JsonObject>, prefix: String?, padding: Int?): String? {
    val given = listOfNotNull(JsonArray(existing), prefix?.let(::JsonPrimitive), if (prefix == null) null else padding?.let(::JsonPrimitive))
    return call("nextVariationNumber", JsonArray(given)).valueOrNull().asText()
}

/**
 * `variationParentName({ jobNumber, siteName })` (1.158.0): the job's name kept on a variation (`parentName`),
 * "J-1 · Station Road". Stored and shown exactly as it answers, also for a job with neither. iOS:
 * `VariationNumbering.parentName`.
 */
suspend fun RulebookEngine.variationParentName(jobNumber: String, siteName: String): String? =
    call("variationParentName", args(obj("jobNumber" to JsonPrimitive(jobNumber), "siteName" to JsonPrimitive(siteName)))).valueOrNull().asText()

/** `newVariationRow`'s answer: the row to save whole, or why its number is refused. */
sealed interface NewVariation {
    data class Row(val row: JsonObject) : NewVariation
    data class Refused(val message: String) : NewVariation
}

/** `newVariationRow(input)`: a new variation with its number, place, first status entry and counters. Web `NewVariationInput`. */
suspend fun RulebookEngine.newVariationRow(input: JsonObject): NewVariation? {
    val answer = call("newVariationRow", args(input)).valueOrNull() as? JsonObject ?: return null
    (answer["row"] as? JsonObject)?.let { return NewVariation.Row(it) }
    return NewVariation.Refused(answer.text("error") ?: return null)
}

// MARK: - The status

/** The person a save is made by, as the variation stores them. */
data class VariationActor(val uid: String, val name: String) {
    val json: JsonObject get() = obj("uid" to JsonPrimitive(uid), "name" to JsonPrimitive(name))
}

private fun statusChange(status: String, actor: VariationActor, nowMs: Long) =
    obj("status" to JsonPrimitive(status), "actor" to actor.json, "nowMs" to JsonPrimitive(nowMs))

/** `variationRowWithStatus(row, change)`: the variation after its status change. iOS: `Variation.withStatus`. */
suspend fun RulebookEngine.variationRowWithStatus(row: JsonObject, status: String, actor: VariationActor, nowMs: Long): JsonObject? =
    call("variationRowWithStatus", args(row, statusChange(status, actor, nowMs))).valueOrNull() as? JsonObject

/**
 * `variationStatusChangeFields(row, change)`: the partial update of a status change — the status, its history, the number
 * lock, and the submitted or closed date (reopening keeps both dates).
 */
suspend fun RulebookEngine.variationStatusChangeFields(row: JsonObject, status: String, actor: VariationActor, nowMs: Long): VariationWrite? =
    write(call("variationStatusChangeFields", args(row, statusChange(status, actor, nowMs))).valueOrNull())

// MARK: - Evidence (RULEBOOK §22 "Evidence" 1.52.0, §24)

/** `VARIATION_EVIDENCE_MAX_FILES`: how many files one variation holds. iOS `VariationEditorSheet.maxEvidence`. */
suspend fun RulebookEngine.variationEvidenceMaxFiles(): Int? =
    (constant("VARIATION_EVIDENCE_MAX_FILES").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toInt()

/**
 * [variationEvidenceAddWriteFields]' answer. [set] is null when nothing is added. The lists name files by Storage path
 * (else id): only a [refused] one (over the limit) may be deleted again; an [alreadyLinked] one is on the variation.
 */
data class VariationEvidenceAdd(val set: JsonObject?, val added: List<String>, val alreadyLinked: List<String>, val refused: List<String>)

/**
 * `variationEvidenceAddWriteFields(stored, entries)`: [stored]'s evidence with every new entry not on it yet, up to the
 * limit. iOS: `CanonicalBusinessEngine.variationEvidenceAddWriteFields`.
 */
suspend fun RulebookEngine.variationEvidenceAddWriteFields(stored: JsonObject, entries: List<JsonObject>): VariationEvidenceAdd? {
    val answer = call("variationEvidenceAddWriteFields", args(stored, JsonArray(entries))).valueOrNull() as? JsonObject ?: return null
    val set = when (val s = answer["set"]) {
        null, is JsonNull -> null
        else -> s as? JsonObject ?: return null
    }
    return VariationEvidenceAdd(set, answer.paths("added") ?: return null, answer.paths("alreadyLinked") ?: return null, answer.paths("refused") ?: return null)
}

/** [variationEvidenceRemovalWriteFields]' answer: [set] is null when the file is not on the variation. */
data class VariationEvidenceRemovalFields(val set: JsonObject?)

/**
 * `variationEvidenceRemovalWriteFields(stored, { evidenceId, removedBy, removedAt, variationId })`: the evidence without
 * one file, which goes on `removedEvidence`. [removedAt] is written as given. iOS: same name.
 */
suspend fun RulebookEngine.variationEvidenceRemovalWriteFields(stored: JsonObject, evidenceId: String, removedBy: String, removedAt: JsonElement, variationId: String): VariationEvidenceRemovalFields? {
    val input = obj("evidenceId" to JsonPrimitive(evidenceId), "removedBy" to JsonPrimitive(removedBy), "removedAt" to removedAt, "variationId" to JsonPrimitive(variationId))
    return when (val answer = call("variationEvidenceRemovalWriteFields", args(stored, input)).valueOrNull()) {
        is JsonNull -> VariationEvidenceRemovalFields(null)
        is JsonObject -> VariationEvidenceRemovalFields(answer["set"] as? JsonObject ?: return null)
        else -> null
    }
}

/** `variationEvidenceKeys(stored)`: the Storage paths (else ids) of the evidence on a stored variation. iOS: same name. */
suspend fun RulebookEngine.variationEvidenceKeys(stored: JsonObject): List<String>? =
    call("variationEvidenceKeys", args(stored)).valueOrNull().asTexts()

// MARK: - The copies of a renumber

/** [variationRenumberCopyWrites]' answer: [item] null when there is no `settings/variationItem_{id}` copy or it already agrees. */
data class VariationRenumberCopies(val item: VariationSaveFields?, val log: VariationSaveFields)

/** What `variationNumberChangeWriteFields` decided a number's place from: every variation of the job, and the tracker's `prefix` and `padding`. */
data class VariationNumberChangeContext(val variations: List<JsonObject>, val prefix: String, val padding: Int) {
    internal val tracker: JsonObject get() = obj("prefix" to JsonPrimitive(prefix), "padding" to JsonPrimitive(padding))
}

/**
 * `variationRenumberCopyWrites({ variationId, stored, set, item, actorUserId, atMs, numberChange })`: what the two
 * settings copies take after a renumber wrote [set] on the variation [stored]. [numberChange] for Change number, null
 * for a new order. iOS: `applyVariationOrder` / `changeVariationNumber` after their transactions
 * (`FirebaseBackend+Variations.swift`).
 */
suspend fun RulebookEngine.variationRenumberCopyWrites(
    variationId: String,
    stored: JsonObject,
    set: JsonObject,
    item: JsonObject?,
    actorUserId: String,
    atMs: Long,
    numberChange: VariationNumberChangeContext?,
): VariationRenumberCopies? {
    val change = numberChange?.let { obj("variations" to JsonArray(it.variations), "tracker" to it.tracker) }
    val input = obj(
        "variationId" to JsonPrimitive(variationId),
        "stored" to stored,
        "set" to set,
        "item" to (item ?: JsonNull),
        "actorUserId" to JsonPrimitive(actorUserId),
        "atMs" to JsonPrimitive(atMs),
        "numberChange" to (change ?: JsonNull),
    )
    val answer = call("variationRenumberCopyWrites", args(input)).valueOrNull() as? JsonObject ?: return null
    val copy = when (val i = answer["item"]) {
        null, JsonNull -> null
        else -> saveFields(i) ?: return null
    }
    return VariationRenumberCopies(copy, saveFields(answer["log"]) ?: return null)
}

// MARK: - Notices

/**
 * `variationNoticeRecipients({ roster, jobManagerUserIds, actorUserId })`: admins and the job's own managers, never the
 * person who made the change. iOS works them out in `NotificationService.notifyVariationAdded`.
 */
suspend fun RulebookEngine.variationNoticeRecipients(roster: List<JsonObject>, jobManagerUserIds: List<String>, actorUserId: String): List<String>? =
    call("variationNoticeRecipients", args(people(roster, jobManagerUserIds, actorUserId))).valueOrNull().asTexts()

/**
 * `variationAddedNotices({ …, organizationId, variation })`: "New variation added" for everyone of
 * [variationNoticeRecipients], one `notificationCreateFields` input each. [variation] is the saved row.
 */
suspend fun RulebookEngine.variationAddedNotices(
    organizationId: String,
    variation: JsonObject,
    roster: List<JsonObject>,
    jobManagerUserIds: List<String>,
    actorUserId: String,
): List<JsonObject>? {
    val named = JsonObject(listOf("id", "voNumber", "origin", "parentName", "parentType").associateWith { variation[it] ?: JsonNull })
    val input = JsonObject(people(roster, jobManagerUserIds, actorUserId) + mapOf("organizationId" to JsonPrimitive(organizationId), "variation" to named))
    return (call("variationAddedNotices", args(input)).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }
}

/**
 * `variationRenumberedNotices({ …, organizationId, parentId, parentName, actorName })`: "Variation numbers updated" for
 * everyone of [variationNoticeRecipients], one `notificationCreateFields` input each. [parentName] is the name stored on
 * the job's variations; null reads "this job". iOS: `NotificationService.notifyVariationRenumbered`.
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
    val input = JsonObject(
        people(roster, jobManagerUserIds, actorUserId) + mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "parentId" to JsonPrimitive(parentId),
            "parentName" to (parentName?.let(::JsonPrimitive) ?: JsonNull),
            "actorName" to JsonPrimitive(actorName),
        ),
    )
    return (call("variationRenumberedNotices", args(input)).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }
}

private fun people(roster: List<JsonObject>, jobManagerUserIds: List<String>, actorUserId: String) = obj(
    "roster" to JsonArray(roster),
    "jobManagerUserIds" to JsonArray(jobManagerUserIds.map(::JsonPrimitive)),
    "actorUserId" to JsonPrimitive(actorUserId),
)

// MARK: - The lines of the form

/** `VARIATION_MATERIAL_UNITS`: `no`, `m`, `box`, `kg`. iOS: `CanonicalBusinessEngine.variationMaterialUnits`. */
suspend fun RulebookEngine.variationMaterialUnits(): List<String>? = constant("VARIATION_MATERIAL_UNITS").valueOrNull().asTexts()

/**
 * `variationMaterialUnitFor(defaultUnit)` for many materials: the unit each one starts with when it is picked from the
 * company's list. [defaultUnits] are the catalogue reader's `defaultUnit`s. iOS: `VariationEditorSheet.formUnit(for:)`.
 */
suspend fun RulebookEngine.variationMaterialUnitForEach(defaultUnits: List<String?>): List<String>? {
    if (defaultUnits.isEmpty()) return emptyList()
    val answers = batchInTrips(defaultUnits.map { RuleCall("variationMaterialUnitFor", args(it?.let(::JsonPrimitive) ?: JsonNull)) })
    if (answers.size != defaultUnits.size) return null
    return answers.map { it.valueOrNull().asText() ?: return null }
}

/** `variationLabourLineFields`: the stored labour row, `hours` = operatives × hours each. iOS: same name. */
suspend fun RulebookEngine.variationLabourLineFields(id: String, trade: String, operatives: Int, hoursEach: Double): JsonObject? =
    call("variationLabourLineFields", args(obj("id" to JsonPrimitive(id), "trade" to JsonPrimitive(trade), "operatives" to JsonPrimitive(operatives), "hoursEach" to JsonPrimitive(hoursEach)))).valueOrNull() as? JsonObject

/**
 * `variationLabourTwin(lines, trade)`: the id of the first of [lines] with exactly this trade, [Answered.value] null when
 * there is none. Asked on "Add", never while a line is being edited. iOS: `VariationEditorSheet.commitLabour`.
 */
suspend fun RulebookEngine.variationLabourTwin(lines: List<JsonObject>, trade: String): Answered<String>? =
    refusal(call("variationLabourTwin", args(JsonArray(lines), JsonPrimitive(trade))).valueOrNull())

/** What the box says when a trade is on the variation already: [bold], then [rest], which begins with its space. */
data class VariationTwinWarning(val bold: String, val rest: String)

/** `variationLabourTwinWarning(trade, hoursEach)` (1.187.0, #162): [hoursEach] of the line that is there. iOS: `CanonicalBusinessEngine.variationLabourTwinWarning`. */
suspend fun RulebookEngine.variationLabourTwinWarning(trade: String, hoursEach: Double?): VariationTwinWarning? {
    val row = call("variationLabourTwinWarning", args(JsonPrimitive(trade), JsonPrimitive(hoursEach))).valueOrNull() as? JsonObject ?: return null
    return VariationTwinWarning(row["bold"].asText() ?: return null, row["rest"].asText() ?: return null)
}

/**
 * `variationLabourMergedLine(existing, added)`, "Merge": [existing] with its id and trade, as one operative with both
 * lines' hours. iOS: `VariationEditorSheet.commitLabour(.merge)`.
 */
suspend fun RulebookEngine.variationLabourMergedLine(existing: JsonObject, operatives: Int, hoursEach: Double): JsonObject? =
    call("variationLabourMergedLine", args(existing, obj("operatives" to JsonPrimitive(operatives), "hoursEach" to JsonPrimitive(hoursEach)))).valueOrNull() as? JsonObject

/**
 * `variationMaterialQuantityTyped(typed, storedNotANumberText)`: the quantity as typed, "1" when it is left blank; what
 * [variationMaterialQuantityError] and [variationMaterialLineFields] are then given. [stored] (1.190.0, point 27): the text of
 * the line being edited when it is no number ("1-"); a blank box is then refused until a number is typed. iOS: `VariationEditorSheet.commitMaterial`.
 */
suspend fun RulebookEngine.variationMaterialQuantityTyped(typed: String, stored: String? = null): String? =
    call("variationMaterialQuantityTyped", if (stored == null) args(JsonPrimitive(typed)) else args(JsonPrimitive(typed), JsonPrimitive(stored))).valueOrNull().asText()

/** `variationMaterialQuantityError(typed)`: why the quantity is refused, [Answered.value] null when it is fine. iOS: same name. */
suspend fun RulebookEngine.variationMaterialQuantityError(typed: String): Answered<String>? =
    refusal(call("variationMaterialQuantityError", args(JsonPrimitive(typed))).valueOrNull())

/** `variationMaterialLineFields`: the stored material row (the text older builds read, the number and the unit). iOS: same name. */
suspend fun RulebookEngine.variationMaterialLineFields(id: String, name: String, quantity: String, unit: String): JsonObject? =
    call("variationMaterialLineFields", args(obj("id" to JsonPrimitive(id), "name" to JsonPrimitive(name), "quantity" to JsonPrimitive(quantity), "unit" to JsonPrimitive(unit)))).valueOrNull() as? JsonObject

/** `variationMaterialQuantity(row)`: a line's text, number (null when the text is not a quantity) and unit, for the form. */
suspend fun RulebookEngine.variationMaterialQuantity(row: JsonObject): JsonObject? =
    call("variationMaterialQuantity", args(row)).valueOrNull() as? JsonObject

/** A custom or subcontractor line as typed; the fields its kind does not have are left "". */
@Serializable
data class VariationCostInput(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val subcontractorId: String = "",
    val quoteNumber: String = "",
    val quantity: String = "1",
    val cost: String = "",
    /** The cost a stored line opened with; null on a new line. While [cost] still shows it, it is this number and not a typed text (`moneyFieldValue`); a line saved again is stored in whole pennies, as on the iPhone. */
    val storedCost: Double? = null,
) {
    internal fun json(cost: JsonPrimitive): JsonObject = obj(
        "id" to JsonPrimitive(id), "name" to JsonPrimitive(name), "description" to JsonPrimitive(description),
        "subcontractorId" to JsonPrimitive(subcontractorId), "quoteNumber" to JsonPrimitive(quoteNumber),
        "quantity" to JsonPrimitive(quantity), "cost" to cost,
    )
}

/** The cost of [line] as the rules read it: the stored number while nobody edited it, else what was typed. iOS: `costValue`. */
suspend fun RulebookEngine.variationCostValue(line: VariationCostInput): JsonPrimitive? =
    line.storedCost.let { if (it == null) JsonPrimitive(line.cost) else moneyFieldValue(line.cost, JsonPrimitive(it)) }

/** `variationCustomLineError` / `variationSubcontractorLineError`: why the line is refused, [Answered.value] null when it is fine. iOS: same names. */
suspend fun RulebookEngine.variationCostLineError(line: VariationCostInput, subcontractor: Boolean): Answered<String>? =
    refusal(call(if (subcontractor) "variationSubcontractorLineError" else "variationCustomLineError", args(line.json(variationCostValue(line) ?: return null))).valueOrNull())

/** `variationCustomLineFields` / `variationSubcontractorLineFields`: the stored line. iOS: same names. */
suspend fun RulebookEngine.variationCostLineFields(line: VariationCostInput, subcontractor: Boolean): JsonObject? =
    call(if (subcontractor) "variationSubcontractorLineFields" else "variationCustomLineFields", args(line.json(variationCostValue(line) ?: return null))).valueOrNull() as? JsonObject

/** One box of the variation form with a line in it that is not added yet, for [variationOpenLineMessage]. */
data class VariationOpenLine(
    val kind: Kind,
    /** The trade, or the name typed. */
    val name: String,
    /** Something but the name was typed: a cost, a quantity, a description. */
    val typed: Boolean = false,
    /** Labour: the hours of the whole line. */
    val hours: Double? = null,
    /** A line that is on the variation already is being changed. */
    val editing: Boolean = false,
) {
    enum class Kind(internal val stored: String) { LABOUR("labour"), MATERIAL("material"), CUSTOM("custom"), SUBCONTRACTOR("subcontractor") }
}

/**
 * `variationOpenLineMessage(lines)` (1.201.0 §22): what Save says, and it saves nothing, while a line was typed but not added.
 * [lines] in the page's order; [Answered.value] null when none is open. iOS: `VariationEditorSheet.save` (hand-off 1.201.0, point 6).
 */
suspend fun RulebookEngine.variationOpenLineMessage(lines: List<VariationOpenLine>): Answered<String>? {
    val rows = lines.map {
        obj("kind" to JsonPrimitive(it.kind.stored), "name" to JsonPrimitive(it.name), "typed" to JsonPrimitive(it.typed), "hours" to JsonPrimitive(it.hours), "editing" to JsonPrimitive(it.editing))
    }
    return refusal(call("variationOpenLineMessage", args(JsonArray(rows))).valueOrNull())
}

private fun refusal(answer: JsonElement?): Answered<String>? = when (answer) {
    null -> null
    JsonNull -> Answered(null)
    else -> answer.asText()?.let { Answered(it) }
}

/** `parseVariationTrades(settings/variationTrades)`: the organisation's own trades. iOS: `VariationStore.customTrades`. */
suspend fun RulebookEngine.parseVariationTrades(stored: JsonObject?): List<String>? =
    (call("parseVariationTrades", args(stored ?: JsonNull)).valueOrNull() as? JsonObject)?.get("customTrades").asTexts()

/** `VARIATION_STANDARD_TRADES`: the trades every company can pick, in their order. iOS: `VariationTrades.standard`. */
suspend fun RulebookEngine.variationStandardTrades(): List<String>? = constant("VARIATION_STANDARD_TRADES").valueOrNull().asTexts()

/**
 * `variationTradeOptions(customTrades)`: the trades to pick from, the standard ones and then [customTrades] A to Z, each
 * once whatever its capitals. iOS: `VariationTrades.mergedPickerOptions(custom:)`.
 */
suspend fun RulebookEngine.variationTradeOptions(customTrades: List<String>): List<String>? =
    call("variationTradeOptions", args(JsonArray(customTrades.map(::JsonPrimitive)))).valueOrNull().asTexts()

/**
 * `variationTradesWriteFields(stored, { add })`: `{ customTrades }` to write for [add] on the stored list, [Answered.value]
 * null when nothing changes. iOS: same name, in `FirebaseBackend.addCustomVariationTrade`.
 */
suspend fun RulebookEngine.variationTradesWriteFields(stored: JsonObject?, add: List<String>): Answered<JsonObject>? =
    when (val answer = call("variationTradesWriteFields", args(stored ?: JsonNull, obj("add" to JsonArray(add.map(::JsonPrimitive))))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> ((answer as? JsonObject)?.get("set") as? JsonObject)?.let { Answered(it) }
    }

/** `VARIATION_TRADES_DOCUMENT_ID`: the settings document of [parseVariationTrades]. */
suspend fun RulebookEngine.variationTradesDocumentId(): String? = constant("VARIATION_TRADES_DOCUMENT_ID").valueOrNull().asText()
