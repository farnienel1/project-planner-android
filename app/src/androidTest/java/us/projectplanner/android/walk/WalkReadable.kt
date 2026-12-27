package us.projectplanner.android.walk

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.pow

/**
 * The words on the screen that a person could hardly read: nothing within a text's own lines differs enough from what is
 * behind them (WCAG's 3:1, its least for large text; the app's own rule for small text is checked elsewhere). Looked for in
 * the picture, so it doesn't matter how a colour came about: a job's Tasks page had three white buttons on a pale page and
 * every other test of it passed.
 *
 * Left out: what is turned off (it may be faint), what is partly off the screen, and what lies behind another window or the
 * tab bar.
 */
internal fun hardToRead(picture: Bitmap, nodes: List<SemanticsNode>): List<String> {
    val top = nodes.lastOrNull { it.isRoot } ?: return emptyList()
    val bar = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "tab.bar" }?.takeIf { it.root() == top }
    return nodes.mapNotNull { node ->
        val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            .ifBlank { node.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty() }
        if (words.isBlank() || node.root() != top || node.isOff()) return@mapNotNull null
        if (bar != null && node.boundsInWindow.overlaps(bar.boundsInWindow) && generateSequence(node) { it.parent }.none { it.id == bar.id }) return@mapNotNull null
        val lines = node.linesOnScreen() ?: return@mapNotNull null
        val best = bestContrast(picture, lines) ?: return@mapNotNull null
        if (best >= 3.0) null else "\"${words.take(60)}\" (${"%.2f".format(best)}:1${node.nearestTag()?.let { ", $it" }.orEmpty()})"
    }.distinct()
}

private fun SemanticsNode.root(): SemanticsNode = generateSequence(this) { it.parent }.last()

private fun SemanticsNode.isOff() = generateSequence(this) { it.parent }.any { SemanticsProperties.Disabled in it.config }

private fun SemanticsNode.nearestTag() = generateSequence(this) { it.parent }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }

/** Where the text's lines are on the screen: the middle of the node, without the room around them. Null when not all in sight. */
private fun SemanticsNode.linesOnScreen(): Rect? {
    val layouts = mutableListOf<TextLayoutResult>()
    if (config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) != true) return null
    val text = layouts.firstOrNull()?.size ?: return null
    val seen = boundsInWindow
    if (seen.width < size.width - 1 || seen.height < size.height - 1 || seen.width < 4 || seen.height < 4) return null
    val shift = positionOnScreen - positionInWindow
    val middle = seen.center + shift
    val width = minOf(text.width.toFloat(), seen.width)
    val height = minOf(text.height.toFloat(), seen.height)
    return Rect(middle.x - width / 2, middle.y - height / 2, middle.x + width / 2, middle.y + height / 2)
}

private fun bestContrast(picture: Bitmap, at: Rect): Double? {
    val left = at.left.toInt().coerceIn(0, picture.width)
    val top = at.top.toInt().coerceIn(0, picture.height)
    val width = at.right.toInt().coerceIn(0, picture.width) - left
    val height = at.bottom.toInt().coerceIn(0, picture.height) - top
    if (width < 4 || height < 4) return null
    val pixels = IntArray(width * height).also { picture.getPixels(it, 0, width, left, top, width, height) }
    val counts = HashMap<Int, Int>()
    pixels.forEach { counts.merge(it, 1, Int::plus) }
    val backdrop = luminance(counts.maxBy { it.value }.key)
    return counts.keys.maxOf { pixel ->
        val other = luminance(pixel)
        (maxOf(other, backdrop) + 0.05) / (minOf(other, backdrop) + 0.05)
    }
}

private fun luminance(pixel: Int): Double {
    fun channel(value: Int): Double = (value / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    return 0.2126 * channel(pixel shr 16 and 0xFF) + 0.7152 * channel(pixel shr 8 and 0xFF) + 0.0722 * channel(pixel and 0xFF)
}
