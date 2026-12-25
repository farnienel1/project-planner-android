package us.projectplanner.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp

/**
 * Two things on one line, a title and its capsule: the first takes the room the second leaves, and the second stands
 * [gap] after it, or at the line's far end with [atEdge]. Where the first's longest word would no longer fit beside it
 * (the largest text on a small phone) the second goes under it, so no word is split. [endWraps]: the other way round, a
 * capsule and then a long name: the second takes the room the first leaves, and goes under where its longest word would
 * not fit. Layout only.
 */
@Composable
internal fun BesideOrUnder(gap: Dp, modifier: Modifier = Modifier, align: Alignment.Vertical = Alignment.CenterVertically, atEdge: Boolean = false, endWraps: Boolean = false, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        require(measurables.size == 2) { "BesideOrUnder takes two things, not ${measurables.size}" }
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val space = gap.roundToPx()
        val (whole, wraps) = if (endWraps) measurables[0] to measurables[1] else measurables[1] to measurables[0]
        val kept = whole.measure(loose)
        val room = if (constraints.hasBoundedWidth) constraints.maxWidth - space - kept.width else Constraints.Infinity
        val beside = room > 0 && wraps.minIntrinsicWidth(Constraints.Infinity) <= room
        val wrapped = wraps.measure(if (beside) loose.copy(maxWidth = room) else loose)
        val (first, end) = if (endWraps) kept to wrapped else wrapped to kept
        if (beside) {
            val width = if (atEdge && constraints.hasBoundedWidth) constraints.maxWidth else constraints.constrainWidth(first.width + space + end.width)
            val height = maxOf(first.height, end.height)
            layout(width, height) {
                first.placeRelative(0, align.align(first.height, height))
                end.placeRelative(if (atEdge) width - end.width else first.width + space, align.align(end.height, height))
            }
        } else {
            val under = 4.dp.roundToPx()
            layout(constraints.constrainWidth(maxOf(first.width, end.width)), first.height + under + end.height) {
                first.placeRelative(0, 0)
                end.placeRelative(0, first.height + under)
            }
        }
    }
}
