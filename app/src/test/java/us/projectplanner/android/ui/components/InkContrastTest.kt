package us.projectplanner.android.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.theme.PPAppearance
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Contrast of [PPInk]'s text colours on the surfaces they sit on, in light and dark mode (WCAG 2.x relative luminance
 * and contrast ratio). Colour maths on the token values only: look, not a business rule (RULEBOOK §15).
 *
 * Small text (under 18sp, or under 14sp bold) needs 4.5:1, so it is drawn in [PPInk.Ink] or [PPInk.Ink2]. [PPInk.Ink3]
 * is kept for icons and large text, which need 3:1 (known issue #23).
 */
class InkContrastTest {
    private val surfaces: List<Pair<String, () -> Color>> = listOf(
        "Page" to { PPInk.Page },
        "Card" to { PPInk.Card },
        "SlateTint" to { PPInk.SlateTint },
        "BlueTint" to { PPInk.BlueTint },
        "GreenTint" to { PPInk.GreenTint },
        "AmberTint" to { PPInk.AmberTint },
        "RedTint" to { PPInk.RedTint },
        "VioletTint" to { PPInk.VioletTint },
    )

    @Test fun smallTextTokensReachFourAndAHalfToOneOnEverySurface() {
        for (mode in listOf(ThemeChoice.Light, ThemeChoice.Dark)) inMode(mode) {
            for ((inkName, ink) in listOf("Ink" to PPInk.Ink, "Ink2" to PPInk.Ink2)) {
                for ((surfaceName, surface) in surfaces) {
                    val ratio = contrast(ink, surface())
                    assertTrue("$inkName on $surfaceName in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
                }
            }
        }
    }

    @Test fun ink3ReachesThreeToOneForIconsAndLargeText() {
        for (mode in listOf(ThemeChoice.Light, ThemeChoice.Dark)) inMode(mode) {
            for ((surfaceName, surface) in surfaces) {
                val ratio = contrast(PPInk.Ink3, surface())
                assertTrue("Ink3 on $surfaceName in $mode: ${"%.2f".format(ratio)}:1 < 3:1", ratio >= 3.0)
            }
        }
    }

    /** Known values, so the maths itself is checked: black on white is 21:1, #777777 on white about 4.48:1. */
    @Test fun contrastMathsMatchesWcagExamples() {
        assertTrue(contrast(Color.Black, Color.White) in 20.99..21.01)
        assertTrue(contrast(Color(0xFF777777), Color.White) in 4.47..4.49)
        assertTrue(contrast(PPInkLight.Ink3, Color.White) < 4.5)
    }

    private fun inMode(mode: ThemeChoice, block: () -> Unit) {
        val before = PPAppearance.choice
        try {
            PPAppearance.choice = mode
            block()
        } finally {
            PPAppearance.choice = before
        }
    }

    private fun channel(c: Float): Double = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun luminance(c: Color): Double = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }
}
