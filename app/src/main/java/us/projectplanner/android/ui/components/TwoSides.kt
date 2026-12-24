package us.projectplanner.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/**
 * [title] on the left and [value] on the right of one row, as SwiftUI's `HStack` with a `Spacer` shares it. In a plain
 * `Row` a long title at large text takes all the width and the value vanishes. Here each side keeps at least its longest
 * word, so both wrap between words; when even those don't fit side by side, the value goes under the title.
 */
@Composable
internal fun TwoSides(
    modifier: Modifier = Modifier,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    title: @Composable () -> Unit,
    value: @Composable ColumnScope.() -> Unit,
) {
    Layout(
        content = {
            Column { title() }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp), content = value)
        },
        modifier = modifier,
    ) { (left, right), constraints ->
        val width = constraints.maxWidth
        val room = (width - 12.dp.roundToPx()).coerceAtLeast(0)
        val any = Constraints.Infinity
        val leftWord = left.minIntrinsicWidth(any)
        val rightWord = right.minIntrinsicWidth(any)
        if (leftWord + rightWord > room) {
            val top = left.measure(Constraints(maxWidth = width))
            val under = right.measure(Constraints(maxWidth = width))
            val gap = 2.dp.roundToPx()
            layout(width, top.height + gap + under.height) {
                top.placeRelative(0, 0)
                under.placeRelative(width - under.width, top.height + gap)
            }
        } else {
            val share = maxOf(room - left.maxIntrinsicWidth(any), room / 2).coerceIn(rightWord, room - leftWord)
            val end = right.measure(Constraints(maxWidth = share))
            val start = left.measure(Constraints(maxWidth = room - end.width))
            val height = maxOf(start.height, end.height)
            layout(width, height) {
                start.placeRelative(0, verticalAlignment.align(start.height, height))
                end.placeRelative(width - end.width, verticalAlignment.align(end.height, height))
            }
        }
    }
}
