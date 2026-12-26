package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

// The material catalogue editor, its CSV download and the CSV upload (parity A50, RULEBOOK §1 "Partial writes only",
// §28; web `lib/canonical/operationsDocuments.ts`, `materialQuantity.ts`, `materialCatalogueCsv.ts`,
// `materialCatalogueImport.ts`). iOS: the
// `CanonicalBusinessEngine` wrappers of the same names (`Rulebook+OperationsDocuments.swift`,
// `Rulebook+MaterialQuantity.swift`, `Rulebook+PeopleDocuments.swift`). Kotlin passes the typed values in and returns
// the answers; it checks no value, builds no field and reads no CSV cell itself.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asTexts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

/** A text answer that may be null (the rule said "nothing wrong"): null = no answer, `.value` null = none. */
private fun JsonElement?.optionalText(): Answered<String>? = when (this) {
    null -> null
    JsonNull -> Answered(null)
    else -> asText()?.let { Answered(it) }
}

// MARK: - The editor (§28)

/** `MATERIAL_ORDER_UNITS`: the order units, in order (Each, Box, … Metre). iOS: `CanonicalBusinessEngine.materialOrderUnits`. */
suspend fun RulebookEngine.materialOrderUnits(): List<String>? = constant("MATERIAL_ORDER_UNITS").valueOrNull().asTexts()

/**
 * `materialContentError(amount, measure, orderUnit)`: why "What's in one" cannot be saved, or none. [amount] is the text
 * as typed (trimmed), as iOS passes it. iOS: `CanonicalBusinessEngine.materialContentError(amount:measure:orderUnit:)`.
 */
suspend fun RulebookEngine.materialContentError(amount: String, measure: String?, orderUnit: String): Answered<String>? =
    call("materialContentError", args(JsonPrimitive(amount), str(measure), JsonPrimitive(orderUnit)), memo = true)
        .valueOrNull().optionalText()

/**
 * `materialCatalogueItemFields(item)`: a catalogue document's fields from the item as typed (name, brand, code, order
 * unit and what is in one with the old `defaultUnit` / length fields, size, category "Other" when blank, the creator
 * fields when given). iOS: `CanonicalBusinessEngine.materialCatalogueItemFields` (in
 * `FirebaseBackend.materialCatalogueItemPayload`).
 */
suspend fun RulebookEngine.materialCatalogueItemFields(item: JsonObject): JsonObject? =
    call("materialCatalogueItemFields", args(item)).valueOrNull() as? JsonObject

/**
 * `materialCatalogueItemWriteFields(before, next)`: the `{ set, remove }` partial write ([before] null for a new item,
 * else the stored document; `id`, `createdAt` and the creator fields are never rewritten). iOS:
 * `CanonicalBusinessEngine.peopleDocumentWrite("materialCatalogueItemWriteFields", before:next:)` (in
 * `FirebaseBackend.writeChangedRosterRow`). The raw answer; `RulebookWrite.fromAnswer` in core:data reads it.
 */
suspend fun RulebookEngine.materialCatalogueItemWriteFields(before: JsonObject?, next: JsonObject): JsonElement? =
    call("materialCatalogueItemWriteFields", args(before ?: JsonNull, next)).valueOrNull()

// MARK: - The header's figures (§28)

/**
 * `MATERIAL_CATALOGUE_QUANTITY_WRITE_GROUP`: the fields a catalogue item's quantity is stored in (the order unit, what is in
 * one, and the old unit and length beside them), always written together. iOS has no wrapper.
 */
suspend fun RulebookEngine.materialCatalogueQuantityFields(): Set<String>? = constant("MATERIAL_CATALOGUE_QUANTITY_WRITE_GROUP").valueOrNull().asTexts()?.toSet()

/** `materialCatalogueCounts(...)`: how many brands (each once whatever its capitals, 1.187.0) and categories the whole catalogue has, and what was added today. */
data class MaterialCatalogueCounts(val brands: Int, val categories: Int, val addedToday: Int)

/**
 * `materialCatalogueCounts(items, { nowMs, timeZone })` (1.169.0): the three figures at the top of the catalogue, of the
 * whole of [items] whatever is searched, "today" being the organisation's day in [timeZone]. Only the fields the rule
 * reads are sent. Null when the engine had no answer. iOS counts them in Swift (`MaterialCatalogStore.brandCount`,
 * `categoryCount`, `countAddedToday`).
 */
suspend fun RulebookEngine.materialCatalogueCounts(items: List<JsonObject>, nowMs: Long, timeZone: String): MaterialCatalogueCounts? {
    val rows = JsonArray(items.map { item -> JsonObject(COUNTED_FIELDS.mapNotNull { key -> item[key]?.let { key to it } }.toMap()) })
    val options = JsonObject(mapOf("nowMs" to JsonPrimitive(nowMs), "timeZone" to JsonPrimitive(timeZone)))
    val answer = call("materialCatalogueCounts", args(rows, options)).valueOrNull() as? JsonObject ?: return null
    fun count(key: String) = (answer[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toInt()
    return MaterialCatalogueCounts(count("brands") ?: return null, count("categories") ?: return null, count("addedToday") ?: return null)
}

private val COUNTED_FIELDS = listOf("brand", "category", "createdAtMs")

// MARK: - CSV (§28 "Catalogue CSV")

/** `MATERIAL_CATALOGUE_CSV_HEADER`: the blank template's only line. iOS: `CanonicalBusinessEngine.materialCatalogueCsvHeader`. */
suspend fun RulebookEngine.materialCatalogueCsvHeader(): String? = constant("MATERIAL_CATALOGUE_CSV_HEADER").valueOrNull().asText()

/**
 * `MATERIAL_CATALOGUE_CSV_LIMIT_TEXT` (1.132.0, row 3): the size and row limit shown under each upload ("max 2 MB ·
 * 10,000 items"). Null with no answer. iOS: `CanonicalBusinessEngine.materialCatalogueCsvLimitText`.
 */
suspend fun RulebookEngine.materialCatalogueCsvLimitText(): String? = constant("MATERIAL_CATALOGUE_CSV_LIMIT_TEXT").valueOrNull().asText()

/** `MATERIAL_CATALOGUE_CSV_MAX_BYTES` (2 MB): how much of a picked file is read before `materialCatalogueCsvFileError` decides. */
suspend fun RulebookEngine.materialCatalogueCsvMaxBytes(): Long? =
    (constant("MATERIAL_CATALOGUE_CSV_MAX_BYTES").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

/**
 * `materialQuantityWriteFields(model, { unitField })` for each of [models] (`{ orderUnit, contentAmount, contentMeasure }`),
 * in trips of [READ_EACH_PER_TRIP]: the model with the old columns that go with it. iOS:
 * `CanonicalBusinessEngine.materialQuantityWriteFields(_:unitField:)` (in `MaterialCatalogItem.quantityFieldsForScript`).
 */
suspend fun RulebookEngine.materialQuantityWriteFieldsEach(models: List<JsonObject>, unitField: String): List<JsonObject>? {
    if (models.isEmpty()) return emptyList()
    val options = JsonObject(mapOf("unitField" to JsonPrimitive(unitField)))
    return batchInTrips(models.map { RuleCall("materialQuantityWriteFields", args(it, options)) })
        .map { it.valueOrNull() as? JsonObject ?: return null }
}

/**
 * `materialCatalogueCsvExport(items)`: the whole CSV (header, then one row per item, every cell through
 * `materialCatalogueCsvCell`, formula apostrophe included). [items] in the order to write them, each as iOS
 * `MaterialCatalogueCsv.csvString(for:)` builds it ([materialQuantityWriteFieldsEach] plus id, name, category, brand,
 * code and size). iOS:
 * `CanonicalBusinessEngine.materialCatalogueCsvExport` (in `MaterialCatalogCSV.csvString(for:)`).
 */
suspend fun RulebookEngine.materialCatalogueCsvExport(items: List<JsonObject>): String? =
    call("materialCatalogueCsvExport", args(JsonArray(items))).valueOrNull().asText()

/**
 * `materialCatalogueCsvFileError({ fileName, byteLength })`: a picked file refused by its name (not `.csv`) or size
 * (empty, over 2 MB), or none. iOS: `CanonicalBusinessEngine.materialCatalogueCsvFileError(fileName:byteLength:)`.
 */
suspend fun RulebookEngine.materialCatalogueCsvFileError(fileName: String, byteLength: Long): Answered<String>? =
    call(
        "materialCatalogueCsvFileError",
        args(JsonObject(mapOf("fileName" to JsonPrimitive(fileName), "byteLength" to JsonPrimitive(byteLength)))),
        memo = true,
    ).valueOrNull().optionalText()

/**
 * `materialCatalogueCsvTextError(text)`: the file's text refused (empty, binary, not UTF-8), or none. iOS:
 * `CanonicalBusinessEngine.materialCatalogueCsvTextError`.
 */
suspend fun RulebookEngine.materialCatalogueCsvTextError(text: String): Answered<String>? =
    call("materialCatalogueCsvTextError", args(JsonPrimitive(text))).valueOrNull().optionalText()

/**
 * What `parseMaterialCatalogueCsv` read: [rows] (each `{ id, name, category, brand, productCode, orderUnit,
 * contentAmount, contentMeasure, size, rowNumber }`), the refused rows' sentences ("Row 4: …", or the file's one
 * refusal) and the file rows left out as repeats of an earlier name + code. iOS: `MaterialCatalogueCsvParse`.
 */
data class MaterialCatalogueCsvParse(val rows: List<JsonObject>, val errors: List<String>, val duplicateRows: List<Int>)

/** `parseMaterialCatalogueCsv(text)`. iOS: `CanonicalBusinessEngine.parseMaterialCatalogueCsv`. */
suspend fun RulebookEngine.parseMaterialCatalogueCsv(text: String): MaterialCatalogueCsvParse? {
    val answer = call("parseMaterialCatalogueCsv", args(JsonPrimitive(text))).valueOrNull() as? JsonObject ?: return null
    val rows = (answer["rows"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
    val errors = answer["errors"].asTexts() ?: return null
    val duplicates = (answer["duplicateRows"] as? JsonArray)?.map {
        (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.content?.toDoubleOrNull()?.toInt() ?: return null
    } ?: return null
    return MaterialCatalogueCsvParse(rows, errors, duplicates)
}

// MARK: - Saving an upload (§28 "Uploading a catalogue file", 1.127.0 P83; §1 "Partial writes only")

/**
 * One item the upload writes: the document [id] (the stored id when a row matched a stored item, else one of the new
 * ids passed in), whether it is a new document ([create]: [set] written whole) or a partial update of a stored one
 * ([set] and [remove], the `{ set, remove }` of `materialCatalogueItemWriteFields`). An unchanged item is never listed.
 */
data class MaterialCatalogueWriteRow(val id: String, val create: Boolean, val set: JsonObject, val remove: List<String>)

/**
 * `materialCatalogueImportPlan`'s answer. [error] is the rulebook's sentence when nothing may be written
 * (`MATERIAL_CATALOGUE_IMPORT_NOT_LOADED_MESSAGE`, `MATERIAL_CATALOGUE_IMPORT_EMPTY_MESSAGE`), else null. [write] are the
 * items to write, [remove] the stored ids to delete; [added], [updated] and [unchanged] are its counts.
 */
data class MaterialCatalogueImportPlan(
    val error: String?,
    val write: List<MaterialCatalogueWriteRow>,
    val remove: List<String>,
    val added: Int,
    val updated: Int,
    val unchanged: Int,
)

private fun JsonElement?.asCount(): Int? =
    (this as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toInt()

/**
 * `materialCatalogueImportPlan({ rows, stored, loaded, newIds, createdByUserId, createdByName, unreadRows })`: what a
 * catalogue upload writes, Update and "Replace entire catalogue" alike. Each row keeps the item it names, by Catalogue
 * ID (without case), else by name and product code (`materialIdentityKey`); a row nobody matches is a new item on one of
 * [newIds]; only changed items are written (`materialCatalogueWrites`), and items missing from the file are removed,
 * except when any row could not be read ([unreadRows] above 0) or the stored catalogue was not just read in full
 * ([loaded]).
 *
 * [rows] are `parseMaterialCatalogueCsv`'s rows as it gave them; [stored] every stored item as `(document id, its data
 * as rulebook JSON)`; [newIds] one fresh id per row. `createdAt` is left out: the writer stamps the server's time on a
 * new item. Null without an answer.
 *
 * iOS: no wrapper yet in the iOS checkout read for this change (iOS matches rows in Swift,
 * `MaterialCatalogStore.makeImportPlan`, then calls `CanonicalBusinessEngine.materialCatalogueWrites(stored:next:loaded:)`).
 * Web: `lib/canonical/materialCatalogueImport.ts` (1.127.0).
 */
suspend fun RulebookEngine.materialCatalogueImportPlan(
    rows: List<JsonObject>,
    stored: List<Pair<String, JsonObject>>,
    loaded: Boolean,
    newIds: List<String>,
    createdByUserId: String,
    createdByName: String,
    unreadRows: Int,
): MaterialCatalogueImportPlan? {
    val input = JsonObject(
        mapOf(
            "rows" to JsonArray(rows),
            "stored" to JsonArray(stored.map { (id, data) -> JsonObject(mapOf("id" to JsonPrimitive(id), "data" to data)) }),
            "loaded" to JsonPrimitive(loaded),
            "newIds" to JsonArray(newIds.map(::JsonPrimitive)),
            "createdByUserId" to JsonPrimitive(createdByUserId),
            "createdByName" to JsonPrimitive(createdByName),
            "unreadRows" to JsonPrimitive(unreadRows),
        ),
    )
    val answer = call("materialCatalogueImportPlan", args(input)).valueOrNull() as? JsonObject ?: return null
    val error = when (val e = answer["error"]) {
        null, JsonNull -> null
        else -> e.asText() ?: return null
    }
    val write = (answer["write"] as? JsonArray)?.map { entry ->
        val row = entry as? JsonObject ?: return null
        val id = row["id"].asText() ?: return null
        val create = (row["create"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull() ?: return null
        val set = row["set"] as? JsonObject ?: return null
        val remove = when (val r = row["remove"]) {
            null, JsonNull -> emptyList()
            else -> r.asTexts() ?: return null
        }
        MaterialCatalogueWriteRow(id, create, set, remove)
    } ?: return null
    val remove = answer["remove"].asTexts() ?: return null
    return MaterialCatalogueImportPlan(
        error = error,
        write = write,
        remove = remove,
        added = answer["added"].asCount() ?: return null,
        updated = answer["updated"].asCount() ?: return null,
        unchanged = answer["unchanged"].asCount() ?: return null,
    )
}
