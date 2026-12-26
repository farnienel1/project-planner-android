package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

// RULEBOOK 1.112.0 §29.1: the company logo and name on one row at the top right of a document. iOS:
// `Rulebook+DocumentBrandHeader.swift` (`DocumentBrandRow`).

/** A box on the page, in points from its top left. */
data class DocumentBrandBox(val x: Float, val y: Float, val w: Float, val h: Float)

/** One line of the company name with its baseline. */
data class DocumentBrandLine(val text: String, val baseline: Float)

/** The row as `documentBrandRow` places it. [logo] is the picture, [tile] the space around it; null without a logo. */
data class DocumentBrandRow(
    val width: Float,
    val height: Float,
    val logo: DocumentBrandBox?,
    val tile: DocumentBrandBox?,
    val nameX: Float,
    val nameSize: Float,
    val lines: List<DocumentBrandLine>,
    /** The lines of a name that is longer than the row takes. */
    val nameRest: List<String>,
)

/**
 * `documentBrandRow({ y, right, maxWidth, name, logo, logoPadding, nameOverflow: 'continue', drawsAllLetters: true })`: the row for [name] and a
 * logo of [logoWidth] by [logoHeight] pixels (none: the name alone), its top at [y] and ending at [right]. A name that is too long comes back in
 * [DocumentBrandRow.nameRest], never cut. iOS: `CanonicalBusinessEngine.documentBrandRow`.
 */
suspend fun RulebookEngine.documentBrandRow(
    y: Float, right: Float, maxWidth: Float, name: String, logoWidth: Int?, logoHeight: Int?, logoPadding: Float,
): DocumentBrandRow? {
    val input = JsonObject(
        mapOf(
            "y" to JsonPrimitive(y),
            "right" to JsonPrimitive(right),
            "maxWidth" to JsonPrimitive(maxWidth),
            "name" to JsonPrimitive(name),
            "logo" to if (logoWidth == null || logoHeight == null) JsonNull else JsonObject(mapOf("width" to JsonPrimitive(logoWidth), "height" to JsonPrimitive(logoHeight))),
            "logoPadding" to JsonPrimitive(logoPadding),
            "nameOverflow" to JsonPrimitive("continue"),
            // Android finds a font for every letter, so none is replaced (1.193.0).
            "drawsAllLetters" to JsonPrimitive(true),
        ),
    )
    return (call("documentBrandRow", JsonArray(listOf(input))).valueOrNull() as? JsonObject)?.let(::brandRow)
}

private fun number(value: JsonElement?): Float? = (value as? JsonPrimitive)?.floatOrNull

private fun words(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun box(value: JsonElement?): DocumentBrandBox? {
    val fields = value as? JsonObject ?: return null
    return DocumentBrandBox(
        number(fields["x"]) ?: return null, number(fields["y"]) ?: return null,
        number(fields["w"]) ?: return null, number(fields["h"]) ?: return null,
    )
}

private fun brandRow(row: JsonObject): DocumentBrandRow? {
    val name = row["name"] as? JsonObject ?: return null
    // A box that is there but cannot be read is no answer, never "no logo".
    fun boxOrNone(key: String): Pair<Boolean, DocumentBrandBox?> = box(row[key]).let { (it != null || row[key] is JsonNull) to it }
    val (logoRead, logo) = boxOrNone("logo")
    val (tileRead, tile) = boxOrNone("tile")
    if (!logoRead || !tileRead) return null
    return DocumentBrandRow(
        width = number(row["width"]) ?: return null,
        height = number(row["height"]) ?: return null,
        logo = logo,
        tile = tile,
        nameX = number(name["x"]) ?: return null,
        nameSize = number(name["size"]) ?: return null,
        lines = (name["lines"] as? JsonArray ?: return null).map { line ->
            val fields = line as? JsonObject ?: return null
            DocumentBrandLine(words(fields["text"]) ?: return null, number(fields["baseline"]) ?: return null)
        },
        nameRest = (row["nameRest"] as? JsonArray ?: return null).map { words(it) ?: return null },
    )
}
