package us.projectplanner.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A row that shares its width as SwiftUI's `HStack` does, where Compose's `Row` gives the first items all they want and
 * can leave a later text no room at all. Layout only: no rule.
 *
 * As `HStack`: the items other than spacers are served from the least flexible (ideal width minus narrowest width) to
 * the most. Each is offered an equal share of what is left among them; it takes its ideal width when that is less, and
 * the room it does not use goes to the items after it. Room still left then goes to items short of their ideal, so a
 * row whose items all fit cuts none ([iosHStackWidths]). A text offered less than its longest word breaks it, as SwiftUI `Text` does. Copy iOS's
 * modifiers item by item:
 * - [iosFixedSize] only where iOS has `.fixedSize()` (or a fixed frame): the item keeps its ideal width.
 * - [iosShrinksTo] where iOS's item cannot get narrower than a floor, such as a one-line text ending in "…" (it never
 *   goes below the "…") or a nested [IosHStack]: the item takes its share, but not less than that floor.
 * - [iosSpacer] for SwiftUI's `Spacer`: not in the divide; it takes what the other items leave (at least its own
 *   width), and two spacers split that evenly.
 * Items are centred vertically by default, as `HStack`.
 */
@Composable
fun IosHStack(
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier, remember(spacing, verticalAlignment) { IosHStackPolicy(spacing, verticalAlignment) })
}

private class IosHStackPolicy(val spacing: Dp, val verticalAlignment: Alignment.Vertical) : MeasurePolicy {
    private fun IntrinsicMeasurable.item(): IosItem? = parentData as? IosItem

    private fun Density.narrowest(m: IntrinsicMeasurable): Int {
        val item = m.item()
        return item?.floor?.roundToPx() ?: m.minIntrinsicWidth(Constraints.Infinity)
    }

    /** Each item's width in a row [maxWidth] wide (its ideal width each when the row is unbounded). */
    private fun Density.widths(measurables: List<IntrinsicMeasurable>, maxWidth: Int): IntArray = iosHStackWidths(
        kinds = measurables.map { it.item()?.kind },
        ideal = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) },
        narrowest = measurables.map { narrowest(it) },
        maxWidth = maxWidth,
        gap = spacing.roundToPx(),
    )

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gap = spacing.roundToPx()
        val kinds = measurables.map { it.item()?.kind }
        val widths = widths(measurables, if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity)
        val placeables = measurables.mapIndexed { i, m ->
            val w = widths[i].coerceAtLeast(0)
            m.measure(Constraints(minWidth = if (kinds[i] == Kind.Spacer) w else 0, maxWidth = w, maxHeight = constraints.maxHeight))
        }
        val used = placeables.sumOf { it.width } + gap * (placeables.size - 1).coerceAtLeast(0)
        val width = if (constraints.hasBoundedWidth) maxOf(used, constraints.minWidth).coerceAtMost(constraints.maxWidth) else used
        val height = (placeables.maxOfOrNull { it.height } ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        return layout(width, height) {
            var x = 0
            placeables.forEach { p ->
                p.placeRelative(x, verticalAlignment.align(p.height, height))
                x += p.width + gap
            }
        }
    }

    // As an item of an outer [IosHStack]: narrowest is every item at its narrowest (spacers at their own width), ideal
    // every item at its ideal.
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        measurables.sumOf { if (it.item()?.kind == Kind.Fixed) it.maxIntrinsicWidth(height) else minOf(narrowest(it), it.maxIntrinsicWidth(height)) } +
            spacing.roundToPx() * (measurables.size - 1).coerceAtLeast(0)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        measurables.sumOf { it.maxIntrinsicWidth(height) } + spacing.roundToPx() * (measurables.size - 1).coerceAtLeast(0)

    // The height at [width]: the tallest item at the width this row gives it there.
    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int {
        val widths = widths(measurables, width)
        return measurables.indices.maxOfOrNull { measurables[it].minIntrinsicHeight(widths[it].coerceAtLeast(0)) } ?: 0
    }

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int {
        val widths = widths(measurables, width)
        return measurables.indices.maxOfOrNull { measurables[it].maxIntrinsicHeight(widths[it].coerceAtLeast(0)) } ?: 0
    }
}

internal enum class Kind { Fixed, ShrinksTo, Spacer }

private data class IosItem(val kind: Kind, val floor: Dp? = null) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this@IosItem
}

/** SwiftUI's `fixedSize()` inside an [IosHStack]: the item keeps its ideal width. Only where iOS has it. */
fun Modifier.iosFixedSize(): Modifier = this.then(IosItem(Kind.Fixed))

/**
 * Inside an [IosHStack], an item that takes its share but not less than [floor] (its own narrowest width when null):
 * as SwiftUI's one-line text, which ends in "…" but never goes below the "…", or a nested [IosHStack].
 */
fun Modifier.iosShrinksTo(floor: Dp? = null): Modifier = this.then(IosItem(Kind.ShrinksTo, floor))

/** SwiftUI's `Spacer` inside an [IosHStack]: not in the divide, it takes the width the other items leave. */
fun Modifier.iosSpacer(): Modifier = this.then(IosItem(Kind.Spacer))

/**
 * The width-sharing arithmetic of [IosHStack], in pixels, apart from Compose so it can be tested on its own. [kinds] is
 * each item's marker (null for a plain item), [ideal] its width with room to spare, [narrowest] the least it can take.
 *
 * As SwiftUI's `HStack`: spacers are not in the divide (their own width is set aside). The other items are served from
 * the least flexible (ideal minus narrowest) to the most, each offered an equal share of what is left; a fixed item
 * takes its ideal, a shrinkable one its share between its floor and its ideal, a plain one its share up to its ideal.
 * Then what is left goes, least flexible first, to any item still short of its ideal, so that when every item's ideal
 * fits, every item gets it and nothing is cut. Only then do the spacers split the remainder evenly.
 */
internal fun iosHStackWidths(kinds: List<Kind?>, ideal: List<Int>, narrowest: List<Int>, maxWidth: Int, gap: Int): IntArray {
    val n = kinds.size
    val widths = IntArray(n)
    if (maxWidth == Constraints.Infinity) {
        for (i in 0 until n) widths[i] = ideal[i]
        return widths
    }
    val spacerIndices = (0 until n).filter { kinds[it] == Kind.Spacer }
    var left = maxWidth - gap * (n - 1).coerceAtLeast(0) - spacerIndices.sumOf { narrowest[it] }
    val order = (0 until n).filter { kinds[it] != Kind.Spacer }
        .sortedBy { if (kinds[it] == Kind.Fixed) 0 else (ideal[it] - narrowest[it]).coerceAtLeast(0) }
    order.forEachIndexed { served, i ->
        val share = (left / (order.size - served)).coerceAtLeast(0)
        widths[i] = when (kinds[i]) {
            Kind.Fixed -> ideal[i]
            Kind.ShrinksTo -> share.coerceIn(minOf(narrowest[i], ideal[i]), ideal[i])
            else -> if (ideal[i] <= narrowest[i]) ideal[i] else minOf(ideal[i], share)
        }
        left -= widths[i]
    }
    order.forEach { i ->
        val more = minOf(ideal[i] - widths[i], left).coerceAtLeast(0)
        widths[i] += more
        left -= more
    }
    val extra = left.coerceAtLeast(0)
    spacerIndices.forEachIndexed { k, i ->
        widths[i] = narrowest[i] + extra / spacerIndices.size + if (k < extra % spacerIndices.size) 1 else 0
    }
    return widths
}
