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

// MARK: - Job keys and the week (§1)

/**
 * `jobIdQueryValues(ids)`: the values a `projectId` filter must match (the stored id and its other-case spelling older
 * iOS builds wrote). iOS: `JobKeys.queryValues(for:)`.
 */
suspend fun RulebookEngine.jobIdQueryValues(ids: List<String>): List<String>? =
    (call("jobIdQueryValues", args(JsonArray(ids.map(::JsonPrimitive))), memo = true).valueOrNull() as? JsonArray)
        ?.map { it.asText() ?: return null }

/**
 * `organizationWeekDayKeys(dayKey, zone).dayKeys`: Monday to Sunday of the organisation's week that holds [dayKey].
 * iOS: `MaterialsWeekHelpers.weekDays` over `OrganizationRulebookContext.calendar` (rulebook §1: weeks start on Monday).
 */
suspend fun RulebookEngine.organizationWeekDays(dayKey: String, timeZone: String): List<String>? =
    ((call("organizationWeekDayKeys", args(JsonPrimitive(dayKey), JsonPrimitive(timeZone)), memo = true).valueOrNull() as? JsonObject)
        ?.get("dayKeys") as? JsonArray)?.map { it.asText() ?: return null }?.takeIf { it.size == 7 }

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

/** `parseMaterialLineDocument(id, data, { timeZone })` for each line; a line the reader rejects is left out. */
suspend fun RulebookEngine.parseMaterialLines(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? =
    readEach("parseMaterialLineDocument", documents, listOf(zone(timeZone)))

/** `parseMaterialSendRecordDocument(id, data, { timeZone })`. iOS: `FirebaseBackend.materialSendRecord`. */
suspend fun RulebookEngine.parseMaterialSendRecords(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? =
    readEach("parseMaterialSendRecordDocument", documents, listOf(zone(timeZone)))

/** `parseMaterialCatalogueDocument(id, data)`. iOS: `FirebaseBackend.materialCatalogItem`. */
suspend fun RulebookEngine.parseMaterialCatalogue(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseMaterialCatalogueDocument", documents)

/** `parseWholesalerDocument(id, data)`: contacts with ids, exactly one primary. iOS: same name. */
suspend fun RulebookEngine.parseWholesalers(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseWholesalerDocument", documents)

// MARK: - Texts (§28)

/** `MATERIAL_ORDER_UNIT_DETAILS`: each order unit's `{ label, hint, measures, … }`. iOS: `materialOrderUnitDetails`. */
suspend fun RulebookEngine.materialOrderUnitDetails(): JsonObject? =
    constant("MATERIAL_ORDER_UNIT_DETAILS").valueOrNull() as? JsonObject

/**
 * The texts one stored row needs, answered in one trip: `materialSizeText(size)`, `materialBrandText(brand)` and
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
    val answers = batch(calls).map { it.valueOrNull().asText() ?: return null }
    return answers.chunked(3).map { (size, brand, content) -> MaterialTexts(size, brand, content) }
}

/**
 * `materialSendLineText(line)` for each line of a send record: the text it was sent with, never re-rendered.
 * iOS: `MaterialSendLineSnapshot.historyText`.
 */
suspend fun RulebookEngine.materialSendLineTexts(lines: List<JsonObject>): List<String>? {
    if (lines.isEmpty()) return emptyList()
    return batch(lines.map { RuleCall("materialSendLineText", args(it)) }).map { it.valueOrNull().asText() ?: return null }
}

/** `materialOrderIncludesDeliveryRequired(requestType)`. iOS: same name (inside `orderDeliveryRequiredLabel`). */
suspend fun RulebookEngine.materialOrderIncludesDeliveryRequired(requestType: String?): Boolean? =
    call("materialOrderIncludesDeliveryRequired", args(str(requestType)), memo = true).valueOrNull().asBool()

// MARK: - Search (§28)

/** `catalogueRecordFromItem(item)` for each catalogue item, in one trip. iOS: same name. */
suspend fun RulebookEngine.catalogueSearchRecords(items: List<JsonObject>): List<JsonObject>? {
    if (items.isEmpty()) return emptyList()
    return batch(items.map { RuleCall("catalogueRecordFromItem", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/**
 * `rankMaterialRecords(query, records)`: the indexes of [records] that match, best first (every index in order for an
 * empty query). iOS: `CanonicalBusinessEngine.rankMaterialRecords`.
 */
suspend fun RulebookEngine.rankMaterialRecords(query: String, records: List<JsonObject>): List<Int>? =
    call("rankMaterialRecords", args(JsonPrimitive(query), JsonArray(records))).valueOrNull().objects()
        ?.map { (it["index"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null }
