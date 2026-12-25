package us.projectplanner.android.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A dashed edge inside the box, over its background. As written, iOS `StrokeStyle(lineWidth: 1.5, dash: [5, 4])` (the
 * Variation form); the Catalogue CSV page's boxes give their own [width], [dash] and [gap].
 */
internal fun Modifier.dashedEdge(radius: Dp, colour: Color, width: Dp = 1.5.dp, dash: Dp = 5.dp, gap: Dp = 4.dp): Modifier = drawBehind {
    val line = width.toPx()
    drawRoundRect(
        colour, topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line), cornerRadius = CornerRadius(radius.toPx()),
        style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash.toPx(), gap.toPx()))),
    )
}
