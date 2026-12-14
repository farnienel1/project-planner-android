package us.projectplanner.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A row that shares its width as SwiftUI's `HStack` does, where Compose's `Row` gives the first items all they want and
 * can leave a later text no room at all. Layout only: no rule.
 *
 * As `HStack`: the items are served from the least flexible (ideal width minus narrowest width) to the most. Each is
 * offered an equal share of what is left; it takes its ideal width when that is less, and the room it does not use goes
 * to the items after it. An item that cannot get narrower (a pill, "REV 1", an icon: ideal and narrowest the same)
 * keeps its ideal width. An [iosSpacer] item, as SwiftUI's `Spacer`, is served last and takes what is left (at least its
 * own width). An [iosFixedSize] item keeps its ideal width, as SwiftUI's `fixedSize()`. Items are centred vertically by
 * default, as `HStack`.
 */
@Composable
fun IosHStack(
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val spacers = measurables.map { it.parentData === IosSpacerData }
        val fixed = measurables.map { it.parentData === IosFixedSizeData }
        val ideal = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val narrowest = measurables.map { it.minIntrinsicWidth(Constraints.Infinity) }
        val widths = IntArray(measurables.size)
        if (constraints.hasBoundedWidth) {
            var left = constraints.maxWidth - gap * (measurables.size - 1).coerceAtLeast(0)
            val order = measurables.indices.sortedWith(
                compareBy<Int> { if (spacers[it]) 1 else 0 }.thenBy { if (fixed[it]) 0 else (ideal[it] - narrowest[it]).coerceAtLeast(0) },
            )
            order.forEachIndexed { served, i ->
                val share = (left / (order.size - served)).coerceAtLeast(0)
                widths[i] = when {
                    spacers[i] -> maxOf(left, narrowest[i]).coerceAtLeast(0)
                    fixed[i] || ideal[i] <= narrowest[i] -> ideal[i]
                    else -> minOf(ideal[i], share)
                }
                left -= widths[i]
            }
        } else {
            measurables.indices.forEach { widths[it] = ideal[it] }
        }
        val placeables = measurables.mapIndexed { i, m ->
            m.measure(Constraints(minWidth = if (spacers[i]) widths[i] else 0, maxWidth = widths[i].coerceAtLeast(0), maxHeight = constraints.maxHeight))
        }
        val used = placeables.sumOf { it.width } + gap * (placeables.size - 1).coerceAtLeast(0)
        val width = if (constraints.hasBoundedWidth) maxOf(used, constraints.minWidth).coerceAtMost(constraints.maxWidth) else used
        val height = (placeables.maxOfOrNull { it.height } ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var x = 0
            placeables.forEach { p ->
                p.placeRelative(x, verticalAlignment.align(p.height, height))
                x += p.width + gap
            }
        }
    }
}

/** SwiftUI's `fixedSize()` inside an [IosHStack]: the item keeps its ideal width (a pill and its "REV N"). */
fun Modifier.iosFixedSize(): Modifier = this.then(IosFixedSizeData)

private object IosFixedSizeData : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this@IosFixedSizeData
}

/** SwiftUI's `Spacer` inside an [IosHStack]: served last, it takes the width the other items leave. */
fun Modifier.iosSpacer(): Modifier = this.then(IosSpacerData)

private object IosSpacerData : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this@IosSpacerData
}
