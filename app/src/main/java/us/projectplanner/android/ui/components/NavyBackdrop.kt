package us.projectplanner.android.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.theme.PPColor
import kotlin.math.ceil

/**
 * iOS `PPNavyBackdrop` (`PPDesign/PPHomeComponents.swift:17–58`): the navy, an 18 pt blueprint grid of 1 pt white
 * lines at 5.5 % faded in from the top-left corner to the bottom-right one (`LinearGradient(.clear → .black)` as the
 * grid's mask), and a radial glow of [PPColor.Glow] at 55 % fading to clear over 150 pt, its 300 pt square set in the
 * top-right corner and moved 90 right and 60 up. Clipped to its box. Look only: no rule.
 *
 * [bleed] is iOS `PPNavyHeaderBackground(bleed:)` (`ppNavyHeader()`, :62–76): the backdrop is laid out [bleed] taller
 * than the header, reaching up behind the status bar and the pull-down area, and only its bottom (the header) shows.
 * The grid's fade and the glow are placed in that taller box, as on iOS: with iOS's 900 the glow sits far above the
 * header and the grid shows at about 70–100 % of its strength. 0 is iOS `PPNavyBackdrop()` used as a card's background
 * (Settings' Organisation card, the leave team hero, the fixed-date Daily Overview), where the glow shows top right.
 *
 * [extendBottom] draws the backdrop that much below the box (unclipped, as iOS's header reaches under the content
 * sheet's rounded top corners); the content drawn after it covers the rest.
 *
 * Tests find it by [PPNavyBackdropKey] (set to the [bleed] in dp).
 */
fun Modifier.ppNavyBackdrop(bleed: Dp = 0.dp, extendBottom: Dp = 0.dp): Modifier =
    this
        .semantics { ppNavyBackdrop = bleed.value }
        .drawBehind { drawNavyBackdrop(bleed.toPx(), extendBottom.toPx()) }

/** iOS `.ppNavyHeader()`: [ppNavyBackdrop] with iOS's default bleed of 900. */
fun Modifier.ppNavyHeader(extendBottom: Dp = 0.dp): Modifier = ppNavyBackdrop(NAVY_HEADER_BLEED, extendBottom)

/** iOS `PPNavyHeaderBackground.bleed`'s default. */
val NAVY_HEADER_BLEED: Dp = 900.dp

/** Marks a node drawn with [ppNavyBackdrop]; the value is its bleed in dp. For tests. */
val PPNavyBackdropKey = SemanticsPropertyKey<Float>("PPNavyBackdrop")
var SemanticsPropertyReceiver.ppNavyBackdrop by PPNavyBackdropKey

/** iOS `PPBlueprintGrid(spacing: 18)` and its stroke. */
internal const val NAVY_GRID_SPACING_DP = 18f
internal const val NAVY_GRID_ALPHA = 0.055f

/** iOS's glow: 55 % at the centre, radius 150, centre 60 in from the right edge and 90 down from the box's top. */
internal const val NAVY_GLOW_ALPHA = 0.55f
internal const val NAVY_GLOW_RADIUS_DP = 150f
internal const val NAVY_GLOW_INSET_RIGHT_DP = 60f
internal const val NAVY_GLOW_DOWN_DP = 90f

private fun DrawScope.drawNavyBackdrop(bleedPx: Float, extendPx: Float) {
    val width = size.width
    val height = size.height + extendPx
    // The iOS box: from `top` (above this one by the bleed) down to this box's bottom.
    val top = -bleedPx
    clipRect(0f, 0f, width, height) {
        drawRect(PPColor.Navy, size = Size(width, height))

        // The grid, masked by a top-left → bottom-right gradient over the whole iOS box (a point's strength is its
        // projection on that diagonal, as SwiftUI's and Compose's linear gradients both work).
        val spacing = NAVY_GRID_SPACING_DP.dp.toPx()
        val stroke = 1.dp.toPx()
        val mask = Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = NAVY_GRID_ALPHA)),
            start = Offset(0f, top),
            end = Offset(width, height),
        )
        var x = 0f
        while (x <= width) {
            drawLine(mask, Offset(x, 0f), Offset(x, height), stroke)
            x += spacing
        }
        // Horizontal lines run from the iOS box's top; the first one inside this box:
        var y = top + ceil((0f - top) / spacing) * spacing
        while (y <= height) {
            drawLine(mask, Offset(0f, y), Offset(width, y), stroke)
            y += spacing
        }

        val radius = NAVY_GLOW_RADIUS_DP.dp.toPx()
        val centre = Offset(width - NAVY_GLOW_INSET_RIGHT_DP.dp.toPx(), top + NAVY_GLOW_DOWN_DP.dp.toPx())
        if (centre.y + radius > 0f) {
            drawCircle(
                Brush.radialGradient(listOf(PPColor.Glow.copy(alpha = NAVY_GLOW_ALPHA), PPColor.Glow.copy(alpha = 0f)), centre, radius),
                radius,
                centre,
            )
        }
    }
}
