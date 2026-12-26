package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Materials, the material catalogue and wholesalers (RULEBOOK §1 "Document readers" and "Job keys", §16, §28; web
// `lib/canonical/operationsDocuments.ts`, `materialQuantity.ts`, `materialSearch.ts`). iOS: the `CanonicalBusinessEngine`
// wrappers of the same names (`Rulebook+OperationsDocuments.swift`, `Rulebook+MaterialQuantity.swift`,
// `Rulebook+MaterialOrderAccess.swift`, `CanonicalBusinessEngine.swift`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun zone(timeZone: String) = JsonObject(mapOf("timeZone" to JsonPrimitive(timeZone)))

// MARK: - Job keys (§1)

/**
 * `jobIdQueryValues(ids)`: the values a `projectId` filter must match (the stored id and its other-case spelling older
 * iOS builds wrote). iOS: `JobKeys.queryValues(for:)`.
 */
suspend fun RulebookEngine.jobIdQueryValues(ids: List<String>): List<String>? =
    (call("jobIdQueryValues", args(JsonArray(ids.map(::JsonPrimitive))), memo = true).valueOrNull() as? JsonArray)
        ?.map { it.asText() ?: return null }

/**
 * `jobRecordIds(jobId)` (1.188.0): the ids a job's material lines and orders may be filed under, at most three, its own
 * first: [jobIdQueryValues], and the id an older iPhone worked out for a job whose id is not a UUID. Empty for no id.
 */
suspend fun RulebookEngine.jobRecordIds(jobId: String): List<String>? =
    (call("jobRecordIds", args(JsonPrimitive(jobId)), memo = true).valueOrNull() as? JsonArray)?.map { it.asText() ?: return null }

/**
 * `jobRecordRows(rows, jobId)` (1.188.0) of each of [jobIds]: its own among [rows], material lines or orders found by their
 * `projectId`, whichever of [jobRecordIds] it holds. Null when any answer is missing.
 */
suspend fun RulebookEngine.jobRecordRowsOfEach(rows: List<JsonObject>, jobIds: List<String>): List<List<JsonObject>>? {
    if (jobIds.isEmpty()) return emptyList()
    return batchInTrips(jobIds.map { RuleCall("jobRecordRows", args(JsonArray(rows), JsonPrimitive(it))) })
        .map { answer -> (answer.valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null }
}

// MARK: - Who sees what (§16)

/** `canViewMaterialOrderHistory(role)`: the job's Quote & order history. iOS: same name, with `UserStore.staffAccountRole`. */
suspend fun RulebookEngine.canViewMaterialOrderHistory(role: JsonElement): Boolean? =
    call("canViewMaterialOrderHistory", args(role)).valueOrNull().asBool()

/**
 * `canManageMaterialCatalogue(role)`: add, edit and delete catalogue items. iOS: same name (`Rulebook+MaterialOrderAccess`),
 * which `UserStore.canManageMaterialCatalogue` calls. The only wrapper of this rule (known issue #110).
 */
suspend fun RulebookEngine.canManageMaterialCatalogue(role: JsonElement): Boolean? =
    call("canManageMaterialCatalogue", args(role)).valueOrNull().asBool()

// MARK: - Document readers (§1)

/**
 * `parseMaterialLineDocument(id, data, { timeZone })` for each line; a line the reader rejects is left out. Its `dayKey` is
 * the stored day, else the day of `date`, else the day it was added (1.179.0, P782), all in [timeZone], the organisation's;
 * null for a line with none of them. iOS: `CanonicalBusinessEngine.parseMaterialLineDocument`.
 */
suspend fun RulebookEngine.parseMaterialLines(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? =
    readEach("parseMaterialLineDocument", documents, listOf(zone(timeZone)), leaveOutOdd = true)

/** `parseMaterialSendRecordDocument(id, data, { timeZone })`. iOS: `FirebaseBackend.materialSendRecord`. */
suspend fun RulebookEngine.parseMaterialSendRecords(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? =
    readEach("parseMaterialSendRecordDocument", documents, listOf(zone(timeZone)), leaveOutOdd = true)

/** `parseMaterialCatalogueDocument(id, data)`. iOS: `FirebaseBackend.materialCatalogItem`. */
suspend fun RulebookEngine.parseMaterialCatalogue(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseMaterialCatalogueDocument", documents, leaveOutOdd = true)

/** `parseWholesalerDocument(id, data)`: contacts with ids, exactly one primary. iOS: same name. */
suspend fun RulebookEngine.parseWholesalers(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseWholesalerDocument", documents, leaveOutOdd = true)

// MARK: - Texts (§28)

/**
 * `MATERIAL_STATUS_LABELS` (P510): what each line status is called ("Draft", "Sent for quote", "Ordered"), by the status
 * `parseMaterialLineDocument` gives (`draft`, `sentForQuote`, `ordered`). Null when a word is missing: none is made up.
 * iOS twin: none (`MaterialStatus.displayLabel`, in Swift).
 */
suspend fun RulebookEngine.materialStatusLabels(): Map<String, String>? =
    (constant("MATERIAL_STATUS_LABELS").valueOrNull() as? JsonObject)?.mapValues { (_, word) -> word.asText() ?: return null }

/** `MATERIAL_ORDER_UNIT_DETAILS`: each order unit's `{ label, hint, measures, … }`. iOS: `materialOrderUnitDetails`. */
suspend fun RulebookEngine.materialOrderUnitDetails(): JsonObject? =
    constant("MATERIAL_ORDER_UNIT_DETAILS").valueOrNull() as? JsonObject

/**
 * The texts one stored row needs, answered in trips of [READ_EACH_PER_TRIP] calls: `materialSizeText(size)`, `materialBrandText(brand)` and
 * `materialContentText(row)` for each row. Null when any answer is missing.
 */
data class MaterialTexts(val size: String, val brand: String, val content: String)

suspend fun RulebookEngine.materialTexts(rows: List<JsonObject>): List<MaterialTexts>? {
    if (rows.isEmpty()) return emptyList()
    val calls = rows.flatMap { row ->
        listOf(
            RuleCall("materialSizeText", args(row["size"] ?: JsonNull)),
            RuleCall("materialBrandText", args(row["brand"]?.takeUnless { it is JsonNull } ?: JsonPrimitive(""))),
            RuleCall("materialContentText", args(row)),
        )
    }
    val answers = batchInTrips(calls).map { it.valueOrNull().asText() ?: return null }
    if (answers.size != calls.size) return null
    return answers.chunked(3).map { (size, brand, content) -> MaterialTexts(size, brand, content) }
}

/**
 * `materialSendLineText(line)` for each line of a send record: the text it was sent with, never re-rendered.
 * iOS: `MaterialSendLineSnapshot.historyText`.
 */
suspend fun RulebookEngine.materialSendLineTexts(lines: List<JsonObject>): List<String>? {
    if (lines.isEmpty()) return emptyList()
    return batchInTrips(lines.map { RuleCall("materialSendLineText", args(it)) }).map { it.valueOrNull().asText() ?: return null }
}

/** `materialOrderIncludesDeliveryRequired(requestType)`. iOS: same name (inside `orderDeliveryRequiredLabel`). */
suspend fun RulebookEngine.materialOrderIncludesDeliveryRequired(requestType: String?): Boolean? =
    call("materialOrderIncludesDeliveryRequired", args(str(requestType)), memo = true).valueOrNull().asBool()

// MARK: - Search (§28)

/** `catalogueRecordFromItem(item)` for each catalogue item, in trips of [READ_EACH_PER_TRIP]. iOS: same name. */
suspend fun RulebookEngine.catalogueSearchRecords(items: List<JsonObject>): List<JsonObject>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("catalogueRecordFromItem", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/**
 * `rankMaterialRecords(query, records, limit)`: the indexes of [records] that match, best first (every index in order
 * for an empty query), at most [limit] when one is given (Add material passes 80, as iOS). iOS:
 * `CanonicalBusinessEngine.rankMaterialRecords(query:records:limit:)`.
 */
suspend fun RulebookEngine.rankMaterialRecords(query: String, records: List<JsonObject>, limit: Int? = null): List<Int>? =
    call(
        "rankMaterialRecords",
        if (limit == null) args(JsonPrimitive(query), JsonArray(records))
        else args(JsonPrimitive(query), JsonArray(records), JsonPrimitive(limit)),
    ).valueOrNull().objects()
        ?.map { (it["index"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null }
