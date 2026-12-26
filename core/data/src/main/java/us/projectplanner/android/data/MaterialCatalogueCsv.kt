package us.projectplanner.android.data

import java.text.Collator
import java.util.Locale
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.materialCatalogueCsvExport
import us.projectplanner.android.rulebook.materialCatalogueCsvFileError
import us.projectplanner.android.rulebook.materialCatalogueCsvHeader
import us.projectplanner.android.rulebook.materialCatalogueCsvLimitText
import us.projectplanner.android.rulebook.materialCatalogueCsvMaxBytes
import us.projectplanner.android.rulebook.materialCatalogueCsvTextError
import us.projectplanner.android.rulebook.materialQuantityWriteFieldsEach
import us.projectplanner.android.rulebook.parseMaterialCatalogueCsv
import us.projectplanner.android.rulebook.text

/** What a picked catalogue CSV came to (iOS `MaterialCatalogCSV.parse(data:fileName:)`). Nothing is written. */
sealed interface CatalogueCsvRead {
    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : CatalogueCsvRead

    /** The rulebook refused the file as a whole ([message]: `materialCatalogueCsvFileError` / `…TextError`). */
    data class Refused(val message: String) : CatalogueCsvRead

    /** The file read, but it holds no material row and no refused row (iOS "No material rows found in the CSV."). */
    data object NoRows : CatalogueCsvRead

    /**
     * `parseMaterialCatalogueCsv`'s answer: the [rows] it would import, the refused rows' sentences ([errors], "Row 4: …",
     * or the header refusal) and the file rows left out as repeats of an earlier name + code ([duplicateRows]).
     */
    data class Preview(val rows: List<JsonObject>, val errors: List<String>, val duplicateRows: List<Int>) : CatalogueCsvRead
}

/**
 * The catalogue CSV, both ways, read on the phone only (iOS `MaterialCatalogCSV`; parity A50). Every cell, refusal and
 * row comes from the rulebook; this class only passes the file's name, size and text in.
 *
 * - Download: `materialCatalogueCsvExport(items)` for the catalogue, `MATERIAL_CATALOGUE_CSV_HEADER` and a line end
 *   for the blank template (iOS `templateContents`).
 * - Upload: `materialCatalogueCsvFileError({ fileName, byteLength })`, then the bytes as UTF-8 text (a byte that is not
 *   UTF-8 becomes U+FFFD, which `materialCatalogueCsvTextError` refuses with `MATERIAL_CATALOGUE_CSV_ENCODING_MESSAGE`;
 *   a NUL byte stays a NUL, which it refuses with `…BINARY_MESSAGE`), then `materialCatalogueCsvTextError(text)` and
 *   `parseMaterialCatalogueCsv(text)`. iOS checks NUL and UTF-8 in Swift before the same two calls; the outcome is the
 *   same rulebook sentence.
 *
 * Saving an upload is [MaterialCatalogueUpload] (`materialCatalogueImportPlan`), which takes the parsed rows as they are.
 */
class MaterialCatalogueCsv(private val engine: RulebookEngine) {
    /** The catalogue's CSV, items A to Z by name as iOS `csvString(for:)` sorts them. [items] are `parseMaterialCatalogueDocument` rows. */
    suspend fun export(items: List<JsonObject>): String? {
        val sorted = items.catalogueByName()
        // iOS `csvString(for:)`: each item's quantity model (as the reader gave it) with the old columns that go with it
        // (`materialQuantityWriteFields(model, { unitField: 'defaultUnit' })`), never a stored old field.
        val models = sorted.map { row ->
            JsonObject(QUANTITY_KEYS.associateWith { row[it] ?: JsonNull })
        }
        val quantities = engine.materialQuantityWriteFieldsEach(models, "defaultUnit") ?: return null
        val rows = sorted.zip(quantities) { row, quantity ->
            JsonObject(
                quantity + mapOf(
                    "id" to (row["id"] ?: JsonNull),
                    "name" to (row["name"] ?: JsonNull),
                    "category" to (row["category"] ?: JsonNull),
                    "brand" to (row["brand"] ?: JsonPrimitive("")),
                    "productCode" to (row["productCode"] ?: JsonNull),
                    "size" to (row["size"] ?: JsonNull),
                ),
            )
        }
        return engine.materialCatalogueCsvExport(rows)
    }

    /** The blank template: the header line only (iOS `MaterialCatalogCSV.templateContents`). */
    suspend fun template(): String? = engine.materialCatalogueCsvHeader()?.let { "$it\n" }

    /** The limit line under each upload, `MATERIAL_CATALOGUE_CSV_LIMIT_TEXT` (1.132.0); null with no answer. */
    suspend fun limitText(): String? = engine.materialCatalogueCsvLimitText()

    /**
     * How many bytes of a picked file to read: one more than `MATERIAL_CATALOGUE_CSV_MAX_BYTES`, so a larger file is
     * still seen as larger by `materialCatalogueCsvFileError`. Null without an answer.
     */
    suspend fun readLimit(): Long? = engine.materialCatalogueCsvMaxBytes()?.plus(1)

    /** A picked file: [bytes] as read (at most [readLimit]), [fileName] as the system names it. */
    suspend fun read(fileName: String, bytes: ByteArray): CatalogueCsvRead {
        val fileError = engine.materialCatalogueCsvFileError(fileName, bytes.size.toLong()) ?: return CatalogueCsvRead.RulesUnavailable
        fileError.value?.let { return CatalogueCsvRead.Refused(it) }
        val text = String(bytes, Charsets.UTF_8)
        val textError = engine.materialCatalogueCsvTextError(text) ?: return CatalogueCsvRead.RulesUnavailable
        textError.value?.let { return CatalogueCsvRead.Refused(it) }
        val parsed = engine.parseMaterialCatalogueCsv(text) ?: return CatalogueCsvRead.RulesUnavailable
        if (parsed.rows.isEmpty() && parsed.errors.isEmpty()) return CatalogueCsvRead.NoRows
        return CatalogueCsvRead.Preview(parsed.rows, parsed.errors, parsed.duplicateRows)
    }

    private companion object {
        val QUANTITY_KEYS = listOf("orderUnit", "contentAmount", "contentMeasure")
    }
}

/**
 * Catalogue items A to Z by name, a letter with an accent beside the same letter without: iOS
 * `localizedCaseInsensitiveCompare` (`MaterialCatalogStore`, `MaterialCatalogCSV`), web `localeCompare`.
 */
internal fun List<JsonObject>.catalogueByName(): List<JsonObject> {
    val byName = Collator.getInstance(Locale.UK).apply { strength = Collator.SECONDARY }
    return map { it to it.text("name").orEmpty() }.sortedWith { a, b -> byName.compare(a.second, b.second) }.map { it.first }
}
