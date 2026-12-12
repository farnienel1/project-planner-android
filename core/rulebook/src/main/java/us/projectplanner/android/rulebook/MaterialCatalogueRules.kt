package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

// The material catalogue editor and its CSV download and upload preview (parity A50, RULEBOOK §1 "Partial writes only",
// §28; web `lib/canonical/operationsDocuments.ts`, `materialQuantity.ts`, `materialCatalogueCsv.ts`). iOS: the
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

// MARK: - CSV (§28 "Catalogue CSV")

/** `MATERIAL_CATALOGUE_CSV_HEADER`: the blank template's only line. iOS: `CanonicalBusinessEngine.materialCatalogueCsvHeader`. */
suspend fun RulebookEngine.materialCatalogueCsvHeader(): String? = constant("MATERIAL_CATALOGUE_CSV_HEADER").valueOrNull().asText()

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

// MARK: - Saving an upload (§1 "Partial writes only": "the material catalogue with `materialCatalogueWrites`")

/**
 * One item `materialCatalogueWrites` writes: the document [id] (the stored id when the row names a stored item), whether
 * it is a new document ([create]: [set] written whole) or a partial update of a stored one ([set] and [remove], the
 * `{ set, remove }` of `materialCatalogueItemWriteFields`). An unchanged item is never listed.
 */
data class MaterialCatalogueWriteRow(val id: String, val create: Boolean, val set: JsonObject, val remove: List<String>)

/** `materialCatalogueWrites`'s answer: the items to write ([write]) and the stored ids to delete ([remove]). */
data class MaterialCatalogueWritePlan(val write: List<MaterialCatalogueWriteRow>, val remove: List<String>)

/**
 * `materialCatalogueWrites({ stored, next, loaded })`: saving the catalogue as a list (the CSV upload), never delete-all
 * and rewrite. [stored] is every stored item as `(document id, its data as rulebook JSON)`; [next] the catalogue after
 * the upload, each a `MaterialCatalogueItemInput` (`id`, `name`, … `createdByUserId`, `createdByName`). Items are
 * matched by `normalizeDocumentId`; only changed items are written; a stored item missing from [next] is deleted only
 * when [loaded] (the stored list came from a full read) and [next] is not empty. Null without an answer.
 *
 * iOS: `CanonicalBusinessEngine.materialCatalogueWrites(stored:next:loaded:)` (`Rulebook+OperationsDocuments.swift`, in
 * `FirebaseBackend.writeMaterialCatalogue`). Web: `materialCatalogStore.replaceAllItems`.
 */
suspend fun RulebookEngine.materialCatalogueWrites(
    stored: List<Pair<String, JsonObject>>,
    next: List<JsonObject>,
    loaded: Boolean,
): MaterialCatalogueWritePlan? {
    val input = JsonObject(
        mapOf(
            "stored" to JsonArray(stored.map { (id, data) -> JsonObject(mapOf("id" to JsonPrimitive(id), "data" to data)) }),
            "next" to JsonArray(next),
            "loaded" to JsonPrimitive(loaded),
        ),
    )
    val answer = call("materialCatalogueWrites", args(input)).valueOrNull() as? JsonObject ?: return null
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
    return MaterialCatalogueWritePlan(write, remove)
}
