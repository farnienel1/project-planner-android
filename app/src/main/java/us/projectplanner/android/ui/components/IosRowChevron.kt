package us.projectplanner.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp

/**
 * iOS's row chevron, `Image(systemName: "chevron.right")` in `.footnote.weight(.semibold)` and `.tertiary`
 * (InvoicingView.swift:5258–5260, PPDesign/PPMenuComponents.swift:98–102): about 8 × 13 at footnote's 13 pt, growing
 * with the text size as Dynamic Type. Drawn in [PPInk.Ink3] (an icon, 3:1). Look only.
 */
@Composable
fun IosRowChevron() {
    val colour = PPInk.Ink3
    val (width, height) = with(LocalDensity.current) { 8.sp.toDp() to 13.sp.toDp() }
    Canvas(Modifier.size(width, height)) {
        val stroke = size.width * 0.25f
        val path = Path().apply {
            moveTo(stroke / 2, stroke / 2)
            lineTo(size.width - stroke / 2, size.height / 2)
            lineTo(stroke / 2, size.height - stroke / 2)
        }
        drawPath(path, colour, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
