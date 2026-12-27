package us.projectplanner.android.rulebook

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// The sub contractor firm and operative editors, and the firms list's trades and search (parity A46; RULEBOOK §30 "The
// firm and its operatives" and "The firms list", 1.156.0, P106, P107; web `lib/canonical/subcontractorForms.ts`). iOS
// decides these in Swift and has no wrapper yet: `SubcontractorFirmEditorView.isValid` / `save`,
// `SubcontractorOperativeEditorSheet.canSave` / `saveOperative`, `SubcontractorsView.availableTradeFilters` /
// `filteredSubcontractors`.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asFlag(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

private fun JsonElement?.asRows(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/** The list page's trade chips and the firms under them: `subcontractorTrades`, `subcontractorFirmList`, `SUBCONTRACTOR_ALL_TRADES` ("All"). */
data class SubcontractorFirmsPage(val allTrades: String, val trades: List<String>, val firms: List<JsonObject>)

/**
 * `subcontractorTrades(firms)` and `subcontractorFirmList(firms, { trade, query })` ([trade] null: all) for reader rows
 * [firms], by name. Null without an answer.
 */
suspend fun RulebookEngine.subcontractorFirmsPage(firms: List<JsonObject>, trade: String?, query: String): SubcontractorFirmsPage? {
    val rows = JsonArray(firms)
    val filter = JsonObject(mapOf("trade" to (trade?.let(::JsonPrimitive) ?: JsonNull), "query" to JsonPrimitive(query)))
    val (trades, shown) = batch(listOf(RuleCall("subcontractorTrades", args(rows)), RuleCall("subcontractorFirmList", args(rows, filter)))).map { it.valueOrNull() ?: return null }
    return SubcontractorFirmsPage(constant("SUBCONTRACTOR_ALL_TRADES").valueOrNull().asText() ?: return null, trades.asTexts() ?: return null, shown.asRows() ?: return null)
}

/** `subcontractorTrades(firms)`: the trades of the company's own firms, each once; what the Trade boxes suggest. */
suspend fun RulebookEngine.subcontractorTrades(firms: List<JsonObject>): List<String>? =
    call("subcontractorTrades", args(JsonArray(firms))).valueOrNull().asTexts()

/** `SUBCONTRACTOR_CONTACT_POSITIONS`, in the order the operative editor lists them. */
suspend fun RulebookEngine.subcontractorContactPositions(): List<String>? = constant("SUBCONTRACTOR_CONTACT_POSITIONS").valueOrNull().asTexts()

/** `SUBCONTRACTOR_DEFAULT_POSITION` ("Installer"): what a new operative starts on. */
suspend fun RulebookEngine.subcontractorDefaultPosition(): String? = constant("SUBCONTRACTOR_DEFAULT_POSITION").valueOrNull().asText()

/** `subcontractorFirmReady({ name, subcontractorType })`: whether the firm editor's Save is on (a name and a trade). */
suspend fun RulebookEngine.subcontractorFirmReady(name: String, trade: String): Boolean? =
    call("subcontractorFirmReady", args(JsonObject(mapOf("name" to JsonPrimitive(name), "subcontractorType" to JsonPrimitive(trade))))).valueOrNull().asFlag()

/** `subcontractorContactReady({ firstName, lastName })`: whether the operative editor's Save is on. */
suspend fun RulebookEngine.subcontractorContactReady(firstName: String, lastName: String): Boolean? =
    call("subcontractorContactReady", args(JsonObject(mapOf("firstName" to JsonPrimitive(firstName), "lastName" to JsonPrimitive(lastName))))).valueOrNull().asFlag()

/** `subcontractorContactNameParts(name)`: a stored name for the two boxes, the first word and the rest. */
suspend fun RulebookEngine.subcontractorContactNameParts(name: String): Pair<String, String>? {
    val parts = call("subcontractorContactNameParts", args(JsonPrimitive(name))).valueOrNull() as? JsonObject ?: return null
    return (parts["firstName"].asText() ?: return null) to (parts["lastName"].asText() ?: return null)
}

/** An operative as typed. [id] and [createdAtMs] are the stored ones on an edit; [createdAtMs] null for a new one. */
@Serializable
data class SubcontractorContactForm(
    val id: String,
    val firstName: String,
    val lastName: String,
    val email: String,
    val contactNumber: String,
    val position: String,
    val tradeType: String,
    val createdAtMs: JsonElement? = null,
)

/** `subcontractorContactFields(input, { nowMs })`: one operative as the firm holds them, [JsonNull] until there is a first and a last name. Null without an answer. */
suspend fun RulebookEngine.subcontractorContactFields(form: SubcontractorContactForm, nowMs: Long): JsonElement? {
    val input = JsonObject(mapOf(
        "id" to JsonPrimitive(form.id), "firstName" to JsonPrimitive(form.firstName), "lastName" to JsonPrimitive(form.lastName),
        "email" to JsonPrimitive(form.email), "contactNumber" to JsonPrimitive(form.contactNumber),
        "position" to JsonPrimitive(form.position), "tradeType" to JsonPrimitive(form.tradeType), "createdAtMs" to (form.createdAtMs ?: JsonNull),
    ))
    return call("subcontractorContactFields", args(input, now(nowMs))).valueOrNull()?.takeIf { it is JsonObject || it is JsonNull }
}

/** `subcontractorContactsWith(contacts, contact)`: the operatives with [contact] in its place, or at the end. */
suspend fun RulebookEngine.subcontractorContactsWith(contacts: List<JsonObject>, contact: JsonObject): List<JsonObject>? =
    call("subcontractorContactsWith", args(JsonArray(contacts), contact)).valueOrNull().asRows()

/** `subcontractorFirmFields`' answer: the firm to save (an edit: a box nobody here changed is left out); the named fields are epoch milliseconds to write as Timestamps. */
data class SubcontractorFirmFields(val fields: JsonObject, val timestampFields: List<String>, val contactTimestampFields: List<String>)

/**
 * `subcontractorFirmFields(firm, { nowMs, storedContacts, opened })`: the firm to create, or to pass to
 * [subcontractorWriteFields] for an edit. An edit gives both [storedContacts], the stored document's `contacts` exactly as
 * read with the save, and [opened], the whole firm as the editor opened it (1.174.0, RULEBOOK §1 "Two people edit one
 * document", §30): the answer then holds the name, trade, website and address only when this person changed them, and only
 * the changed boxes of an operative are laid over the stored row. A new firm gives neither. iOS: no wrapper yet.
 * Null without an answer; a null value when the firm has no name or trade.
 */
suspend fun RulebookEngine.subcontractorFirmFields(
    firm: JsonObject,
    nowMs: Long,
    storedContacts: JsonArray?,
    opened: JsonObject?,
): Answered<SubcontractorFirmFields?>? {
    val context = JsonObject(now(nowMs) + mapOf(
        "storedContacts" to (storedContacts ?: JsonNull),
        "opened" to (opened ?: JsonNull),
    ))
    val answer = call("subcontractorFirmFields", args(firm, context)).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    val row = answer as? JsonObject ?: return null
    return Answered(SubcontractorFirmFields(
        fields = row["fields"] as? JsonObject ?: return null,
        timestampFields = row["timestampFields"].asTexts() ?: return null,
        contactTimestampFields = row["contactTimestampFields"].asTexts() ?: return null,
    ))
}

/** `subcontractorWriteFields(before, next)` → `{ set, remove }`: only what changed; [before] null: a new firm, whole. */
suspend fun RulebookEngine.subcontractorWriteFields(before: JsonObject?, next: JsonObject): JsonObject? =
    call("subcontractorWriteFields", args(before ?: JsonNull, next)).valueOrNull() as? JsonObject

/**
 * `parseTradeTypeInventory(data)`: the company's trade types in `settings/{TRADE_TYPE_INVENTORY_DOCUMENT_ID}` ([stored], null
 * when there is none yet), in stored order, each once whatever its capitals. iOS:
 * `CanonicalBusinessEngine.parseTradeTypeInventory(_:)`. Null without an answer.
 */
suspend fun RulebookEngine.parseTradeTypeInventory(stored: JsonObject?): List<String>? =
    (call("parseTradeTypeInventory", args(stored ?: JsonNull)).valueOrNull() as? JsonObject)?.get("trades").asTexts()

/**
 * `tradeTypeInventoryWriteFields(stored, incoming)`: the fields to merge into `settings/{TRADE_TYPE_INVENTORY_DOCUMENT_ID}`
 * ([stored], null when there is none yet), the stored trade types with the new ones of [incoming]; a null value when
 * nothing is new. iOS: `CanonicalBusinessEngine.tradeTypeInventoryWriteFields(stored:incoming:)`. Null without an answer.
 */
suspend fun RulebookEngine.tradeTypeInventoryWriteFields(stored: JsonObject?, incoming: List<String>): Answered<JsonObject?>? {
    val answer = call("tradeTypeInventoryWriteFields", args(stored ?: JsonNull, JsonArray(incoming.map(::JsonPrimitive)))).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    return Answered((answer as? JsonObject)?.get("set") as? JsonObject ?: return null)
}

private fun now(nowMs: Long) = JsonObject(mapOf("nowMs" to JsonPrimitive(nowMs)))
