package us.projectplanner.android.ui.components

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * iOS `lineLimit(n)` with `minimumScaleFactor(minScale)` for a short label, in Compose's text auto-size. Layout only:
 * no rule. Use with the Text's `maxLines = n` and `overflow = TextOverflow.Ellipsis`.
 *
 * The label is drawn at the largest size, from [maxFontSize] down to [minScale] of it, at which it fits in its lines
 * with every word whole ([fitsWholeWords]): a word too wide for the box makes the label shrink before it is broken,
 * where Compose's `TextAutoSize.StepBased` keeps the larger size and splits the word. That iOS shrinks before it
 * splits a word is [Guessing]: not seen on an iPhone (owner check listed on PR #196). At the floor it is drawn as it
 * is: the line limit then ends it in "…". It never goes under the floor, as iOS.
 */
data class IosLineLimitShrink(val maxFontSize: TextUnit, val minScale: Float) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val floor = maxFontSize.value * minScale
        var size = maxFontSize.value
        while (size > floor) {
            if (fitsWholeWords(performLayout(constraints, text, size.sp))) return size.sp
            size -= STEP
        }
        return floor.sp
    }

    private companion object {
        const val STEP = 0.25f
    }
}
