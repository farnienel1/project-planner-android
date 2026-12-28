package us.projectplanner.android.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.pow

/**
 * The words that a person could hardly read: nothing within a text's own lines differs enough from what is behind them
 * (WCAG's 3:1, its least for large text; the app's own colours are held to 4.5:1 in `InkContrastTest`). Looked for in the
 * picture, so it doesn't matter how a colour came about: a job's Tasks page had three white buttons on a pale page, and
 * every other test of it passed.
 *
 * Left out: what is turned off (it may be faint), what a long list keeps after it has left the screen (it still says where it last
 * stood, and the walk of 28 December called a hundred such words hard to read), a page that another one lies over, what is partly out of sight, what lies behind the tab bar, and what reaches above
 * [from] in the picture: a page's words pass behind the phone's own bar on their way up. And words over a see-through part of a
 * window's own picture: what shows behind them is not in it.
 *
 * [nodes]: those of one window, unmerged. [picture]: of the window, or of the whole screen with [shift] from the one to the other.
 * [onLooked] is told of every text that was measured, so a check that sees nothing can't pass for a page without faults.
 */
internal fun hardToRead(picture: Bitmap, nodes: List<SemanticsNode>, shift: (SemanticsNode) -> Offset = { Offset.Zero }, from: Float = 0f, onLooked: () -> Unit = {}): List<Faint> {
    val bar = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "tab.bar" }
    return nodes.mapNotNull { node ->
        val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            .ifBlank { node.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty() }
        if (words.isBlank() || !node.layoutInfo.isPlaced || node.isOfACoveredPage() || node.andAbove().any { SemanticsProperties.Disabled in it.config }) return@mapNotNull null
        if (bar != null && node.boundsInRoot.overlaps(bar.boundsInRoot) && node.andAbove().none { it.id == bar.id }) return@mapNotNull null
        val lines = node.linesInRoot() ?: return@mapNotNull null
        val at = lines.translate(shift(node))
        if (at.top < from) return@mapNotNull null
        val best = bestContrast(picture, at) ?: return@mapNotNull null
        onLooked()
        val tag = node.andAbove().firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }
        if (best >= 3.0) null else Faint(words.take(60), tag, best, at)
    }.distinct()
}

/** The words that stand above [from], under the phone's own bar, though nothing on the page was scrolled to bring them there. */
internal fun wordsUnderThePhonesBar(nodes: List<SemanticsNode>, from: Float, shift: (SemanticsNode) -> Offset): List<String> = nodes.filter { node ->
    val lines = if (node.layoutInfo.isPlaced && !node.isOfACoveredPage()) node.linesInRoot() else null
    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.isNotBlank() } && lines != null && lines.translate(shift(node)).top < from &&
        node.andAbove().none { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() ?: 0f) > 0f }
}.map { node -> node.config[SemanticsProperties.Text].joinToString(" ") { it.text }.take(60) }.distinct()

/** [words] on what is tagged [tag], measured [at] this place of the picture, stand out from what is behind them by only [contrast] to 1. */
internal data class Faint(val words: String, val tag: String?, val contrast: Double, val at: Rect) {
    /** The same words in the same place, whatever was measured: over a picture that moves, it is never twice the same. */
    fun isAlso(other: Faint) = words == other.words && tag == other.tag

    override fun toString() = "\"$words\" (${"%.2f".format(contrast)}:1, $tag)"
}

/** [SemanticsNode.parent] is a new object at every call: tell nodes apart by their id and root, never with `==`. */
internal fun SemanticsNode.andAbove(): Sequence<SemanticsNode> = generateSequence(this) { it.parent }

/**
 * Whether another page lies over this one in the same window ([us.projectplanner.android.ui.components.UnderAnotherPage]): the app takes
 * all of it from TalkBack, and only the tree of every node still has it. A small part that is taken from TalkBack, because it is read
 * out elsewhere, is still seen: only what is as wide as its window and more than half as high is such a page.
 */
private fun SemanticsNode.isOfACoveredPage(): Boolean {
    val window = andAbove().last().size
    return andAbove().any { it.config.isClearingSemantics && it.config.none() && it.size.width >= window.width && it.size.height > window.height / 2 }
}

/** Where the text's lines are: the middle of the node, without the room around them. Null when not all of it is in sight. */
private fun SemanticsNode.linesInRoot(): Rect? {
    val layouts = mutableListOf<TextLayoutResult>()
    if (config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) != true) return null
    val text = layouts.firstOrNull()?.size ?: return null
    val seen = boundsInRoot
    if (seen.width < size.width - 1 || seen.height < size.height - 1 || seen.width < 4 || seen.height < 4) return null
    // What is typed stands at the start of its box, not in its middle.
    if (SemanticsProperties.EditableText in config) return seen
    val width = minOf(text.width.toFloat(), seen.width)
    val height = minOf(text.height.toFloat(), seen.height)
    return Rect(seen.center.x - width / 2, seen.center.y - height / 2, seen.center.x + width / 2, seen.center.y + height / 2)
}

private fun bestContrast(picture: Bitmap, at: Rect): Double? {
    val left = at.left.toInt().coerceIn(0, picture.width)
    val top = at.top.toInt().coerceIn(0, picture.height)
    val width = at.right.toInt().coerceIn(0, picture.width) - left
    val height = at.bottom.toInt().coerceIn(0, picture.height) - top
    if (width < 4 || height < 4) return null
    val pixels = IntArray(width * height).also { picture.getPixels(it, 0, width, left, top, width, height) }
    if (pixels.any { it ushr 24 != 0xFF }) return null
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
