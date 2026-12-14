package us.projectplanner.android.ui.components

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * iOS `lineLimit(lines)` with `minimumScaleFactor(minScale)` for a short label (a tile's name, a tab's name), in
 * Compose's text auto-size. Layout only: no rule.
 *
 * The label is drawn at [maxFontSize] when it fits in [lines] lines with every word whole; otherwise a step smaller,
 * down to [minScale] of it (iOS's floor). If it still doesn't fit at the floor, it stays at the floor and wraps on to
 * more lines, at spaces only. Only a single word wider than the whole box at the floor goes smaller still, until it
 * fits. At no step is it drawn under [minDrawn], in dp as drawn (after the phone's text size): there it stops, even if
 * a word is then wider than the box. The last step lands on [minDrawn] exactly, whatever the phone's text size. Use
 * with no `maxLines` on the Text, so the wrap at the floor can add lines.
 *
 * With [stopAtFloor] it is iOS's `minimumScaleFactor` exactly: never under the floor. Use it with the Text's `maxLines`
 * set to [lines] and `TextOverflow.Ellipsis`, so a label that doesn't fit whole even at the floor ends in "…" as on
 * iOS (owner decision 14 Dec, match iOS).
 */
data class WholeWordsAutoSize(
    val maxFontSize: TextUnit,
    val minScale: Float,
    val lines: Int,
    val minDrawn: Dp = 6.dp,
    val stopAtFloor: Boolean = false,
) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val max = maxFontSize.value
        val sizes = sizes(performLayout(constraints, text, maxFontSize).layoutInput.density)
        val floor = max * minScale
        val down = sizes.filter { it >= floor }.let { steps ->
            // With [stopAtFloor] the last step is iOS's floor exactly (the steps of 0.5 can stop up to 0.5 above it).
            if (stopAtFloor && steps.last() - floor > EXACT_GAP) steps + floor else steps
        }
        for (size in down) {
            val layout = performLayout(constraints, text, size.sp)
            if (layout.lineCount <= lines && fitsWholeWords(layout)) return size.sp
        }
        if (stopAtFloor) return down.last().sp
        if (fitsWholeWords(performLayout(constraints, text, down.last().sp))) return down.last().sp
        for (size in sizes.drop(down.size)) {
            if (fitsWholeWords(performLayout(constraints, text, size.sp))) return size.sp
        }
        return sizes.last().sp
    }

    /**
     * The smallest size the label is ever drawn at under [density] (the phone's text size): where a word wider than
     * its box stops shrinking. A box at least as wide as each word at this size never splits a word.
     */
    fun smallest(density: Density): TextUnit = sizes(density).last().sp

    /**
     * Every size tried, largest first: from the largest in steps, while drawn at [minDrawn] or more (always the
     * largest, if even that is drawn smaller), and last the size drawn at exactly [minDrawn] when the steps skip past
     * it (at text ×1.8 the last step was drawn at 10.8 dp, not 10: #190 review M1).
     */
    private fun sizes(density: Density): List<Float> {
        val max = maxFontSize.value
        val steps = generateSequence(max) { it - STEP }
            .takeWhile { it > 0f && (it == max || with(density) { it.sp.toDp() } >= minDrawn - SLACK) }
            .toList()
        val exact = with(density) { minDrawn.toSp() }.value
        return if (exact > 0f && exact < steps.last() - EXACT_GAP) steps + exact else steps
    }

    private companion object {
        const val STEP = 0.5f

        /** A size this close above [minDrawn]'s is close enough: no extra step for it. */
        const val EXACT_GAP = 0.01f
        val SLACK = 0.01.dp
    }
}

/** True when no line is dropped, the lines fit the box's height, and every line but the last ends at a word's end. */
internal fun fitsWholeWords(layout: TextLayoutResult): Boolean {
    if (layout.multiParagraph.didExceedMaxLines || layout.didOverflowHeight) return false
    val text = layout.layoutInput.text.text
    for (i in 0 until layout.lineCount - 1) {
        val end = layout.getLineEnd(i)
        val before = text[end - 1]
        if (!(before.isWhitespace() || before == '-' || before == '/' || text.getOrNull(end)?.isWhitespace() == true)) return false
    }
    return true
}
