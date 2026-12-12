package us.projectplanner.android.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPSystem
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Contrast of the app's text colours on the surfaces they sit on, in light and dark mode (WCAG 2.x relative luminance
 * and contrast ratio). Colour maths on the token values only: look, not a business rule (RULEBOOK §15).
 *
 * Small text (under 18sp, or under 14sp bold) needs 4.5:1, so it is drawn in [PPInk.Ink], [PPInk.Ink2] or a status
 * text variant ([PPInk.AmberText], [PPInk.GreenText], [PPInk.RedText], [PPInk.BlueText], [PPInk.VioletText], or
 * [PPInk.textFor] of a tone). [PPInk.Ink3] and the base status tones are kept for icons, dots, stripes, fills and large
 * text, which need 3:1 (known issue #23).
 */
class InkContrastTest {
    private val modes = listOf(ThemeChoice.Light, ThemeChoice.Dark)

    /** Every surface small text sits on: the page, cards, the tints (capsules, notes, cells) and iOS's grouped backgrounds. */
    private val surfaces: List<Pair<String, () -> Color>> = listOf(
        "Page" to { PPInk.Page },
        "Card" to { PPInk.Card },
        "SlateTint" to { PPInk.SlateTint },
        "BlueTint" to { PPInk.BlueTint },
        "GreenTint" to { PPInk.GreenTint },
        "AmberTint" to { PPInk.AmberTint },
        "RedTint" to { PPInk.RedTint },
        "VioletTint" to { PPInk.VioletTint },
        "GroupedBackground" to { PPSystem.GroupedBackground },
        "SecondaryGroupedBackground" to { PPSystem.SecondaryGroupedBackground },
    )

    private val smallTextTokens: List<Pair<String, () -> Color>> = listOf(
        "Ink" to { PPInk.Ink },
        "Ink2" to { PPInk.Ink2 },
        "AmberText" to { PPInk.AmberText },
        "GreenText" to { PPInk.GreenText },
        "RedText" to { PPInk.RedText },
        "BlueText" to { PPInk.BlueText },
        "VioletText" to { PPInk.VioletText },
    )

    /**
     * Every status tone a helper may be handed for a label ([PPInk.textFor]): the theme's, iOS's system colours, and
     * the light/dark values of the screen palettes (WorksList `Palette`, AnnualLeave `LeavePalette`, Health & safety
     * `HS`, the leave clash sheet's `LeaveTones`), which are private to their screens. People's fixed colours are
     * checked on their own below.
     */
    private val tones: List<Pair<String, () -> Color>> = listOf(
        "PPInk.Amber" to { PPInk.Amber },
        "PPInk.Green" to { PPInk.Green },
        "PPInk.Red" to { PPInk.Red },
        "PPInk.Blue" to { PPInk.Blue },
        "PPInk.Violet" to { PPInk.Violet },
        "PPInk.Slate" to { PPInk.Slate },
        "PPInk.Ink2" to { PPInk.Ink2 },
        "PPColor.WarningAmber" to { PPColor.WarningAmber },
        "PPColor.Brand" to { PPColor.Brand },
        "PPColor.Danger" to { PPColor.Danger },
        "PPSystem.Orange" to { PPSystem.Orange },
        "PPSystem.Green" to { PPSystem.Green },
        "PPSystem.Red" to { PPSystem.Red },
        "PPSystem.Blue" to { PPSystem.Blue },
        "PPSystem.Purple" to { PPSystem.Purple },
        "Palette.Red" to { dyn(0xFFD3453F, 0xFFFF6B6B) },
        "Palette.Violet" to { dyn(0xFF7A5BF0, 0xFFA78BFF) },
        "Palette.Sw" to { dyn(0xFFE07B22, 0xFFF59A45) },
        "Palette.Teal" to { dyn(0xFF12A39A, 0xFF34CDBB) },
        "HS.Green" to { dyn(0xFF12A46A, 0xFF2ED18D) },
        "HS.Amber" to { dyn(0xFFE08A1E, 0xFFF2AE45) },
        "HS.Violet" to { dyn(0xFF6D5AE6, 0xFF9585F5) },
        "HS.Blue" to { dyn(0xFF2F6BFF, 0xFF6B95FF) },
        "LeaveTones.Orange" to { dyn(0xFFD97706, 0xFFFBB45E) },
        "LeaveTones.Purple" to { dyn(0xFF7C3AED, 0xFFC4A8FF) },
    )

    @Test fun smallTextTokensReachFourAndAHalfToOneOnEverySurface() {
        for (mode in modes) inMode(mode) {
            for ((inkName, ink) in smallTextTokens) {
                for ((surfaceName, surface) in surfaces) {
                    val ratio = contrast(ink(), surface())
                    assertTrue("$inkName on $surfaceName in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
                }
            }
        }
    }

    @Test fun everyStatusToneHasATextColourThatReachesFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            for ((toneName, tone) in tones) {
                val text = PPInk.textFor(tone())
                for ((surfaceName, surface) in surfaces) {
                    val ratio = contrast(text, surface())
                    assertTrue("textFor($toneName) on $surfaceName in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
                }
            }
        }
    }

    /**
     * Capsules tinted with their own tone at 12–16 % (Variations' status pills, People's segment pills, the offline
     * badge) over the page or a card: the text variant still reads at 4.5:1.
     */
    @Test fun statusTextReachesFourAndAHalfToOneOnItsOwnTint() {
        val ownTinted = tones + listOf("PeopleColors.Orange" to { Color(0xFFE08600) }, "PeopleColors.Green" to { Color(0xFF15A34A) })
        for (mode in modes) inMode(mode) {
            for ((toneName, tone) in ownTinted) {
                for (base in listOf(PPInk.Page, PPInk.Card, PPSystem.SecondaryGroupedBackground)) {
                    val surface = over(tone().copy(alpha = 0.16f), base)
                    val ratio = contrast(PPInk.textFor(tone()), surface)
                    assertTrue("textFor($toneName) on its own tint in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
                }
            }
        }
    }

    /** People's role badges keep iOS's light tints in both modes, so their words are fixed light text colours. */
    @Test fun peopleBadgesReachFourAndAHalfToOne() {
        val badges = listOf(
            PPInkLight.RedText to Color(0xFFFDECF1),
            PPInkLight.GreenText to Color(0xFFE9F9EF),
            PPInkLight.AmberText to Color(0xFFFFF5E6),
        )
        for ((text, tint) in badges) {
            val ratio = contrast(text, tint)
            assertTrue("People badge: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
        }
        inMode(ThemeChoice.Light) {
            assertEquals(PPInk.AmberText, PPInkLight.AmberText)
            assertEquals(PPInk.GreenText, PPInkLight.GreenText)
            assertEquals(PPInk.RedText, PPInkLight.RedText)
        }
    }

    /** The variants keep their hue: a tone maps to its own variant (Slate to Ink2), and white or ink is left alone. */
    @Test fun textForKeepsTheHue() {
        inMode(ThemeChoice.Light) {
            assertEquals(PPInk.AmberText, PPInk.textFor(PPInk.Amber))
            assertEquals(PPInk.AmberText, PPInk.textFor(PPColor.WarningAmber))
            assertEquals(PPInk.GreenText, PPInk.textFor(PPInk.Green))
            assertEquals(PPInk.RedText, PPInk.textFor(PPInk.Red))
            assertEquals(PPInk.VioletText, PPInk.textFor(PPInk.Violet))
            assertEquals(PPInk.BlueText, PPInk.textFor(PPSystem.Blue))
            assertEquals(PPInk.Ink2, PPInk.textFor(PPInk.Slate))
            assertEquals(PPInk.BlueText, PPInk.textFor(PPInk.Blue))
            assertEquals(PPInk.BlueText, PPInk.textFor(PPColor.Brand))
            assertEquals(Color.White, PPInk.textFor(Color.White))
            assertEquals(PPInk.Ink, PPInk.textFor(PPInk.Ink))
        }
        inMode(ThemeChoice.Dark) {
            assertEquals(PPInk.BlueText, PPInk.textFor(PPInk.Blue))
            assertEquals(PPInk.Amber, PPInk.textFor(PPInk.Amber))
            assertEquals(PPInk.Green, PPInk.textFor(PPInk.Green))
            assertEquals(PPInk.Red, PPInk.textFor(PPInk.Red))
        }
    }

    @Test fun ink3ReachesThreeToOneForIconsAndLargeText() {
        for (mode in modes) inMode(mode) {
            for ((surfaceName, surface) in surfaces) {
                val ratio = contrast(PPInk.Ink3, surface())
                assertTrue("Ink3 on $surfaceName in $mode: ${"%.2f".format(ratio)}:1 < 3:1", ratio >= 3.0)
            }
        }
    }

    /** `.secondaryLabel` stays for icons only (Terms page chevrons): 3:1 on iOS's grouped backgrounds, under 4.5:1 in light mode. */
    @Test fun secondaryLabelIsForIconsOnly() {
        for (mode in modes) inMode(mode) {
            for (surface in listOf(PPSystem.GroupedBackground, PPSystem.SecondaryGroupedBackground)) {
                assertTrue(contrast(PPSystem.SecondaryLabel, surface) >= 3.0)
            }
        }
        inMode(ThemeChoice.Light) { assertTrue(contrast(PPSystem.SecondaryLabel, PPSystem.GroupedBackground) < 4.5) }
    }

    /** Text on the navy header (the same in both modes): the on-navy greys and the overtime amber. */
    @Test fun onNavyTextReachesFourAndAHalfToOne() {
        for (navy in listOf(PPColor.Navy, PPColor.NavyRaised)) {
            for ((name, ink) in listOf("OnNavySecondary" to PPColor.OnNavySecondary, "OnNavyCaption" to PPColor.OnNavyCaption, "WarningAmber" to PPColor.WarningAmber)) {
                val ratio = contrast(ink, navy)
                assertTrue("$name on navy: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
        }
    }

    /** Known values, so the maths itself is checked: black on white is 21:1, #777777 on white about 4.48:1. */
    @Test fun contrastMathsMatchesWcagExamples() {
        assertTrue(contrast(Color.Black, Color.White) in 20.99..21.01)
        assertTrue(contrast(Color(0xFF777777), Color.White) in 4.47..4.49)
        assertTrue(contrast(PPInkLight.Ink3, Color.White) < 4.5)
        // The base tones fail as small text in light mode; that is why the variants exist.
        inMode(ThemeChoice.Light) {
            assertTrue(contrast(PPInk.Amber, PPInk.Card) < 4.5)
            assertTrue(contrast(PPInk.Green, PPInk.Card) < 4.5)
            assertTrue(contrast(PPInk.Red, PPInk.Page) < 4.5)
            assertTrue(contrast(PPInk.Slate, PPInk.Page) < 4.5)
        }
    }

    private fun dyn(light: Long, dark: Long): Color = if (PPAppearance.isDark) Color(dark) else Color(light)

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

    /** [fg] drawn over the opaque [bg] (a translucent colour blended onto it, as it is shown). */
    private fun over(fg: Color, bg: Color): Color {
        val a = fg.alpha
        return Color(red = fg.red * a + bg.red * (1 - a), green = fg.green * a + bg.green * (1 - a), blue = fg.blue * a + bg.blue * (1 - a))
    }

    /** Contrast of [fg] drawn over [bg]: a translucent [fg] (the on-navy greys) is blended onto [bg] first. */
    private fun contrast(fg: Color, bg: Color): Double {
        val shown = over(fg, bg)
        val la = luminance(shown)
        val lb = luminance(bg)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }
}
