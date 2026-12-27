package us.projectplanner.android.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.catalogueSearchRecords
import us.projectplanner.android.rulebook.materialIdentityKeys
import us.projectplanner.android.rulebook.rankMaterialRecords
import us.projectplanner.android.rulebook.text

/**
 * One Add material prediction (iOS `MaterialAutocompleteSuggestion`): a catalogue item, or a material used before on
 * this job. The fields are the readers' (`parseMaterialCatalogueDocument`, `parseMaterialLineDocument`) and their
 * rulebook texts; nothing is worked out here.
 *
 * @param brand the brand as stored (`materialBrandStored`, "" for none); [brandText] what the brand slot shows
 *   (`materialBrandText`, "N/A" for none).
 * @param unitLabel `MATERIAL_ORDER_UNIT_DETAILS[orderUnit].label`; [content] `materialContentText` ("50m", "" for none).
 * @param size the stored size; [sizeText] `materialSizeText`.
 * @param contentAmount what is in one as the reader gave it ("50"), "" for none.
 * @param catalogueItemId the catalogue item's id, null for a material used before.
 */
@Serializable
data class MaterialSuggestion(
    val id: String,
    val fromCatalogue: Boolean,
    val name: String,
    val brand: String,
    val brandText: String,
    val productCode: String?,
    val unitLabel: String,
    val content: String,
    val size: String?,
    val sizeText: String,
    val category: String?,
    val orderUnit: String,
    val contentAmount: String,
    val contentMeasure: String?,
    val catalogueItemId: String?,
    /** A catalogue item's `defaultUnit` as the reader gave it (`variationMaterialUnitFor`); null for a material used before. */
    val defaultUnit: String? = null,
)

/** The predictions to search, with their search records (`catalogueRecordFromItem`), in the same order. */
class MaterialSuggestionPool(val suggestions: List<MaterialSuggestion>, internal val records: List<JsonObject>) {
    companion object {
        val Empty = MaterialSuggestionPool(emptyList(), emptyList())
    }
}

/**
 * Add material's predictions (iOS `MaterialsAddWithCatalogueSheet.rebuildSuggestionPool` / `rankSuggestionPool`): the
 * organisation's catalogue first, then the job's past lines, each material once (`materialIdentityKey` of its name and
 * product code; iOS keys them the same way in Swift), searched with `rankMaterialRecords`, best first, at most
 * [LIMIT] (iOS's limit).
 */
class MaterialSuggestions(private val engine: RulebookEngine) {
    /**
     * The pool from the catalogue's items and the job's lines, catalogue first. [unitDetails] is
     * `MATERIAL_ORDER_UNIT_DETAILS`. Null without a rulebook answer.
     */
    suspend fun pool(catalogue: List<CatalogueItem>, lines: List<MaterialLine>, unitDetails: JsonObject): MaterialSuggestionPool? {
        val fromCatalogue = catalogue.map { item ->
            val row = item.row
            suggestion(
                id = "cat:" + row.text("id").orEmpty(), fromCatalogue = true, row = row, name = row.text("name").orEmpty(),
                texts = item.texts, unitLabel = item.unitLabel, catalogueItemId = row.text("id"),
            )
        }
        val fromLines = lines.map { line ->
            val row = line.row
            val unit = row.text("orderUnit").orEmpty()
            suggestion(
                id = "recent:" + row.text("id").orEmpty(), fromCatalogue = false, row = row, name = row.text("material").orEmpty(),
                texts = line.texts, unitLabel = (unitDetails[unit] as? JsonObject)?.text("label") ?: unit, catalogueItemId = null,
            )
        }
        val all = fromCatalogue + fromLines
        val keys = engine.materialIdentityKeys(all.map { it.name to it.productCode.orEmpty() }) ?: return null
        val seen = HashSet<String>()
        val kept = all.filterIndexed { index, _ -> seen.add(keys[index]) }
        val records = engine.catalogueSearchRecords(
            kept.map { s ->
                JsonObject(
                    mapOf(
                        "name" to JsonPrimitive(s.name),
                        "brand" to JsonPrimitive(s.brand),
                        "productCode" to JsonPrimitive(s.productCode.orEmpty()),
                        "category" to JsonPrimitive(s.category.orEmpty()),
                        "size" to JsonPrimitive(s.size.orEmpty()),
                        "length" to (s.length?.let(::JsonPrimitive) ?: JsonPrimitive("")),
                    ),
                )
            },
        ) ?: return null
        return MaterialSuggestionPool(kept.map { it.suggestion }, records)
    }

    /** The predictions for [query], best first; empty for a blank query (iOS shows none). Null without an answer. */
    suspend fun rank(query: String, pool: MaterialSuggestionPool): List<MaterialSuggestion>? {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val hits = engine.rankMaterialRecords(q, pool.records, LIMIT) ?: return null
        return hits.mapNotNull { pool.suggestions.getOrNull(it) }
    }

    /** A prediction with the stored length, which is searched but never shown or copied (iOS `length`). */
    private class Keyed(val suggestion: MaterialSuggestion, val length: String?) {
        val name get() = suggestion.name
        val productCode get() = suggestion.productCode
        val brand get() = suggestion.brand
        val category get() = suggestion.category
        val size get() = suggestion.size
    }

    private fun suggestion(
        id: String,
        fromCatalogue: Boolean,
        row: JsonObject,
        name: String,
        texts: us.projectplanner.android.rulebook.MaterialTexts,
        unitLabel: String,
        catalogueItemId: String?,
    ): Keyed {
        val amount = (row["contentAmount"] as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.content.orEmpty()
        return Keyed(
            MaterialSuggestion(
                id = id,
                fromCatalogue = fromCatalogue,
                name = name,
                brand = row.text("brand").orEmpty(),
                brandText = texts.brand,
                productCode = row.text("productCode")?.takeIf(String::isNotBlank),
                unitLabel = unitLabel,
                content = texts.content,
                size = row.text("size")?.takeIf(String::isNotBlank),
                sizeText = texts.size.trim(),
                category = row.text("category")?.takeIf(String::isNotBlank),
                orderUnit = row.text("orderUnit") ?: "Each",
                contentAmount = amount,
                contentMeasure = row.text("contentMeasure"),
                catalogueItemId = catalogueItemId,
                defaultUnit = row.text("defaultUnit"),
            ),
            length = row.text("length"),
        )
    }

    companion object {
        /** iOS `rankMaterialRecords(query:records:limit: 80)`. */
        const val LIMIT = 80
    }
}
