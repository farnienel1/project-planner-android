package us.projectplanner.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/**
 * Tiles side by side at equal widths (iOS's `HStack`: Start and End, Edit booking's slot chips), or one under another, full width, when a
 * tile's longest word would not fit its share (large text on a small phone), so no word is split. Look only.
 */
@Composable
internal fun EqualOrStacked(spacing: Dp, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val width = constraints.maxWidth
        val count = measurables.size.coerceAtLeast(1)
        val share = (width - gap * (count - 1)) / count
        val beside = share > 0 && measurables.all { it.minIntrinsicWidth(Constraints.Infinity) <= share }
        if (beside) {
            val height = measurables.maxOf { it.maxIntrinsicHeight(share) }
            val placeables = measurables.map { it.measure(Constraints.fixed(share, height)) }
            layout(width, height) { placeables.forEachIndexed { i, p -> p.placeRelative(i * (share + gap), 0) } }
        } else {
            val placeables = measurables.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
            val height = placeables.sumOf { it.height } + gap * (placeables.size - 1).coerceAtLeast(0)
            layout(width, height) {
                var y = 0
                placeables.forEach { p -> p.placeRelative(0, y); y += p.height + gap }
            }
        }
    }
}
