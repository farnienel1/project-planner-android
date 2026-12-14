package us.projectplanner.android.ui.components

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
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
 * fits (but never under 6 dp as drawn). A word is never split across lines or cut off (owner, 11 Nov: never
 * mid-word). Use with no `maxLines` on the Text, so the wrap at the floor can add lines.
 */
data class WholeWordsAutoSize(val maxFontSize: TextUnit, val minScale: Float, val lines: Int) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val max = maxFontSize.value
        val floor = max * minScale
        var size = max
        while (size >= floor) {
            val layout = performLayout(constraints, text, size.sp)
            if (layout.lineCount <= lines && fitsWholeWords(layout)) return size.sp
            size -= STEP
        }
        if (fitsWholeWords(performLayout(constraints, text, floor.sp))) return floor.sp
        // Below the floor, never above it: smaller in steps until the longest word fits, but not under SMALLEST as
        // drawn (after the phone's text size), so the floor of a small label (the bar's 5 sp) still has room to go.
        var smallest = floor
        size = floor - STEP
        while (size > 0f) {
            val layout = performLayout(constraints, text, size.sp)
            if (with(layout.layoutInput.density) { size.sp.toDp() } < SMALLEST) break
            smallest = size
            if (fitsWholeWords(layout)) return size.sp
            size -= STEP
        }
        return smallest.sp
    }

    private companion object {
        const val STEP = 0.5f
        val SMALLEST = 6.dp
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
