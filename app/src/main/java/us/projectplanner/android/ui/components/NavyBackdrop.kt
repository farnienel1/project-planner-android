package us.projectplanner.android.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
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
        .drawWithCache {
            // Built once per size: the brushes and the lines' positions; drawing only replays them.
            val backdrop = NavyBackdropGeometry(this, bleed.toPx(), extendBottom.toPx())
            onDrawBehind { backdrop.draw(this) }
        }

/**
 * iOS `.ppNavyNavigationBar()` (`PPNavyPageComponents.swift:16–21`) with no `ppNavyHeader()` below it: flat navy, no
 * grid and no glow. [extendBottom] as in [ppNavyBackdrop]. Tests find it by [PPNavyPlainBarKey].
 */
fun Modifier.ppNavyPlainBar(extendBottom: Dp = 0.dp): Modifier =
    this
        .semantics { ppNavyPlainBar = true }
        .drawBehind { drawRect(PPColor.Navy, size = Size(size.width, size.height + extendBottom.toPx())) }

/** Marks a node drawn with [ppNavyPlainBar]. For tests. */
val PPNavyPlainBarKey = SemanticsPropertyKey<Boolean>("PPNavyPlainBar")
var SemanticsPropertyReceiver.ppNavyPlainBar by PPNavyPlainBarKey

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

/** What [ppNavyBackdrop] draws for one size, worked out once in `drawWithCache`. */
private class NavyBackdropGeometry(scope: CacheDrawScope, bleedPx: Float, extendPx: Float) {
    private val width: Float
    private val height: Float
    private val stroke: Float
    private val mask: Brush
    private val verticals: FloatArray
    private val horizontals: FloatArray
    private val glow: Brush?
    private val glowCentre: Offset
    private val glowRadius: Float

    init {
        val box = scope.size
        width = box.width
        height = box.height + extendPx
        // The iOS box: from `top` (above this one by the bleed) down to this box's bottom.
        val top = -bleedPx
        fun Float.px() = this * scope.density
        val spacing = NAVY_GRID_SPACING_DP.px()
        stroke = 1f.px()
        // The grid, masked by a top-left → bottom-right gradient over the whole iOS box (a point's strength is its
        // projection on that diagonal, as SwiftUI's and Compose's linear gradients both work).
        mask = Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = NAVY_GRID_ALPHA)),
            start = Offset(0f, top),
            end = Offset(width, height),
        )
        verticals = steps(0f, width, spacing)
        // Horizontal lines run from the iOS box's top; the first one inside this box:
        horizontals = steps(top + ceil((0f - top) / spacing) * spacing, height, spacing)
        glowRadius = NAVY_GLOW_RADIUS_DP.px()
        glowCentre = Offset(width - NAVY_GLOW_INSET_RIGHT_DP.px(), top + NAVY_GLOW_DOWN_DP.px())
        glow = if (glowCentre.y + glowRadius > 0f) {
            Brush.radialGradient(listOf(PPColor.Glow.copy(alpha = NAVY_GLOW_ALPHA), PPColor.Glow.copy(alpha = 0f)), glowCentre, glowRadius)
        } else {
            null
        }
    }

    fun draw(scope: DrawScope) = with(scope) {
        clipRect(0f, 0f, width, height) {
            drawRect(PPColor.Navy, size = Size(width, height))
            for (x in verticals) drawLine(mask, Offset(x, 0f), Offset(x, height), stroke)
            for (y in horizontals) drawLine(mask, Offset(0f, y), Offset(width, y), stroke)
            glow?.let { drawCircle(it, glowRadius, glowCentre) }
        }
    }

    private companion object {
        fun steps(from: Float, to: Float, step: Float): FloatArray {
            if (from > to || step <= 0f) return FloatArray(0)
            val count = ((to - from) / step).toInt() + 1
            return FloatArray(count) { from + it * step }
        }
    }
}
