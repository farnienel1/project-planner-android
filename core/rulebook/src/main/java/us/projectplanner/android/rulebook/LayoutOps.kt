package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A document the rulebook has already laid out: pages of drawing ops in PDF points, top-left origin (RULEBOOK §29: "Neither
 * app wraps, sizes or breaks pages itself"). The app only draws the ops in order. Read from the layout's JSON by
 * [parseDrawingLayout]; nothing here decides where anything goes.
 */
data class DrawingLayout(
    val width: Double,
    val height: Double,
    val pages: List<LayoutPage>,
    /** The file name the rulebook gives the PDF (e.g. `SiteAudit_C646_General_17Nov26.pdf`). */
    val fileName: String?,
    val reference: String?,
)

data class LayoutPage(val number: Int, val ops: List<LayoutOp>)

/** One drawing op, as the rulebook writes it. Missing numbers read as iOS `SiteAuditPDFBuilder.draw` reads them. */
sealed interface LayoutOp {
    data class Rect(val x: Double, val y: Double, val w: Double, val h: Double, val fill: String?, val stroke: String?, val radius: Double) : LayoutOp

    data class Line(val x1: Double, val y1: Double, val x2: Double, val y2: Double, val color: String?, val width: Double, val dash: List<Double>?) : LayoutOp

    data class Circle(val cx: Double, val cy: Double, val r: Double, val fill: String?) : LayoutOp

    /** Text drawn from its [baseline]; the rulebook has already wrapped and shortened it. */
    data class Text(val x: Double, val baseline: Double, val size: Double, val bold: Boolean, val color: String?, val text: String) : LayoutOp

    /** A picture the app loaded, by [ref] (`logo`, or an item's id), fitted to the box the rulebook sized for it. */
    data class Image(val ref: String?, val x: Double, val y: Double, val w: Double, val h: Double) : LayoutOp

    /** A kind this app does not know: drawn as nothing, as iOS's `default: break`. */
    data class Unknown(val kind: String) : LayoutOp
}

private fun JsonElement?.num(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * Reads a laid-out document (`{ page: { width, height }, pages: [{ number, ops }], fileName, reference }`). Null when the
 * answer is not a layout (no page size or no page list): the screen then says "Couldn't load the rules — try again".
 */
fun parseDrawingLayout(json: JsonElement?): DrawingLayout? {
    val row = json as? JsonObject ?: return null
    val page = row["page"] as? JsonObject ?: return null
    val width = page["width"].num() ?: return null
    val height = page["height"].num() ?: return null
    val pages = (row["pages"] as? JsonArray)?.map { entry ->
        val p = entry as? JsonObject ?: return null
        val number = (p["number"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: 0
        LayoutPage(number, (p["ops"] as? JsonArray)?.map { op -> parseLayoutOp(op as? JsonObject ?: return null) }.orEmpty())
    } ?: return null
    return DrawingLayout(width, height, pages, row["fileName"].str(), row["reference"].str())
}

private fun parseLayoutOp(op: JsonObject): LayoutOp {
    fun n(key: String, default: Double = 0.0) = op[key].num() ?: default
    return when (val kind = op["kind"].str().orEmpty()) {
        "rect" -> LayoutOp.Rect(n("x"), n("y"), n("w"), n("h"), op["fill"].str(), op["stroke"].str(), n("radius"))
        "line" -> LayoutOp.Line(
            n("x1"), n("y1"), n("x2"), n("y2"), op["color"].str(), n("width", 1.0),
            (op["dash"] as? JsonArray)?.mapNotNull { it.num() }?.takeIf { it.size == 2 },
        )
        "circle" -> LayoutOp.Circle(n("cx"), n("cy"), n("r"), op["fill"].str())
        "text" -> LayoutOp.Text(
            n("x"), n("baseline"), n("size", 10.0),
            (op["bold"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: false,
            op["color"].str(), op["text"].str().orEmpty(),
        )
        "image" -> LayoutOp.Image(op["ref"].str(), n("x"), n("y"), n("w"), n("h"))
        else -> LayoutOp.Unknown(kind)
    }
}
