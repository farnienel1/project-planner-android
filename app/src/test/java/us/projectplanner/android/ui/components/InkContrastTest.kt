package us.projectplanner.android.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.ui.booking.LeaveTones
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.deadlines.deadlineHeroColours
import us.projectplanner.android.ui.leave.LeavePalette
import us.projectplanner.android.ui.materials.MaterialsTheme
import us.projectplanner.android.ui.offline.ListTint
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.site.HS
import us.projectplanner.android.ui.switchorg.TrialAmber
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.DarkColors
import us.projectplanner.android.ui.theme.LightColors
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.warnings.WarningsChosenChipFill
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
 * text, which need 3:1 (known issue #23). Words on a solid fill (white on a pill, badge, selected chip or filled button)
 * sit on a fill token deep enough for them ([PPInk.BrandFill], [PPInk.GreenFill], [PPInk.RedFill], [PPInk.BlueFill],
 * [PPInk.VioletFill], [PPSystem.BlueFill], the leave screen's fills) or are dark ([PPInk.OnAmberFill]).
 *
 * Colours are Compose `Color`s, which keep 8 bits a channel, so a blend ([over]) is rounded as it is on screen.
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
        "IndigoText" to { PPInk.IndigoText },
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
        "PPSystem.Indigo" to { PPSystem.Indigo },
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

    /**
     * Every tone [PPInk.textFor] lists (light lists in light mode, dark lists in dark mode) maps to words that read at
     * 4.5:1 on the page, a card and the tone's own 16 % tint over either. A tone added to a list with a variant that
     * does not reach it fails here.
     */
    @Test fun everyToneTextForListsReachesFourAndAHalfToOne() {
        val light = PPInk.LightAmbers + PPInk.LightGreens + PPInk.LightReds + PPInk.LightViolets + PPInk.LightBlues + PPInk.LightSlate + PPInk.LightIndigo
        val dark = PPInk.DarkBlues + PPInk.DarkGreens + PPInk.DarkPurples + PPInk.DarkReds + PPInk.DarkIndigo
        for ((mode, listed) in listOf(ThemeChoice.Light to light, ThemeChoice.Dark to dark)) inMode(mode) {
            for (tone in listed) {
                val text = PPInk.textFor(tone)
                assertTrue("textFor($tone) in $mode is the tone itself: the list has no variant for it", text != tone)
                for ((baseName, base) in listOf("Page" to PPInk.Page, "Card" to PPInk.Card)) {
                    for ((surfaceName, surface) in listOf(baseName to base, "own tint on $baseName" to over(tone.copy(alpha = 0.16f), base))) {
                        val ratio = contrast(text, surface)
                        assertTrue("textFor($tone) on $surfaceName in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
                    }
                }
            }
        }
    }

    /** Words on a solid fill: white on the deep fill tokens, ink on the half-day green and the amber badges. */
    private val wordsOnFills: List<Triple<String, () -> Color, () -> Color>> = listOf(
        Triple("white on PPInk.BrandFill", { Color.White }, { PPInk.BrandFill }),
        Triple("white on PPInk.BlueFill", { Color.White }, { PPInk.BlueFill }),
        Triple("white on PPInk.GreenFill", { Color.White }, { PPInk.GreenFill }),
        Triple("white on PPInk.RedFill", { Color.White }, { PPInk.RedFill }),
        Triple("white on PPInk.VioletFill", { Color.White }, { PPInk.VioletFill }),
        Triple("white on PPInk.SlateFill", { Color.White }, { PPInk.SlateFill }),
        Triple("white on PPSystem.BlueFill", { Color.White }, { PPSystem.BlueFill }),
        Triple("white on LeavePalette.ApprovedFill", { Color.White }, { LeavePalette.ApprovedFill }),
        Triple("white on LeavePalette.ManyAway", { Color.White }, { LeavePalette.ManyAway }),
        Triple("white on LeavePalette.LeaveFill", { Color.White }, { LeavePalette.LeaveFill }),
        Triple("white on the hero's pane", { Color.White }, { over(LeavePalette.HeroPane, LeavePalette.LeaveFill) }),
        Triple("ink on LeavePalette.ApprovedHalfFill", { LeavePalette.Ink }, { LeavePalette.ApprovedHalfFill }),
        Triple("ink on LeavePalette.ApprovedTint", { LeavePalette.Ink }, { LeavePalette.ApprovedTint }),
        Triple("HS.TealText on HS.TealBg", { HS.TealText }, { HS.TealBg }),
        Triple("OnAmberFill on LeavePalette.Amber", { PPInk.OnAmberFill }, { LeavePalette.Amber }),
        Triple("OnAmberFill on PPColor.WarningAmber", { PPInk.OnAmberFill }, { PPColor.WarningAmber }),
    )

    /** Small words in a colour of their own on the tint, chip or page they stand on. */
    private val wordsOnTints: List<Triple<String, () -> Color, () -> Color>> = listOf(
        Triple("My Schedule's OT chip", { PPInk.AmberText }, { over(PPFamily.Trade.top.copy(alpha = 0.16f), PPInk.Card) }),
        Triple("Materials' blue words on their tint", { MaterialsTheme.PrimaryText }, { MaterialsTheme.PrimaryTint }),
        Triple("Materials' blue words on a card", { MaterialsTheme.PrimaryText }, { PPInk.Card }),
        Triple("Materials' green words on their tint", { MaterialsTheme.SuccessText }, { PPInk.GreenTint }),
        Triple("Materials' green words on a card", { MaterialsTheme.SuccessText }, { PPInk.Card }),
        Triple("muted words on the grouped grey", { RevampColors.Muted }, { if (PPAppearance.isDark) Color.Black else Color(0xFFF2F2F7) }),
        Triple("muted words on the works canvas", { RevampColors.Muted }, { RevampColors.Canvas }),
        Triple("Home's Soon badge", { PPInk.AmberText }, { over(PPFamily.Trade.bottom.copy(alpha = 0.14f), PPInk.SlateTint) }),
        Triple("a sent quote's label", { PPInk.BlueText }, { over(PPFamily.Plan.top.copy(alpha = 0.16f), PPInk.Card) }),
        Triple("a sent order's label", { PPInk.GreenText }, { over(PPFamily.Sites.top.copy(alpha = 0.16f), PPInk.Card) }),
        Triple("a quick day choice", { PPInk.BlueText }, { PPInk.BlueTint }),
    )

    /** A deadline page's card: its name, due line and moved note are white anywhere on the gradient, "Critical path" on its darker chip. */
    @Test fun aDeadlinesCardCarriesWhiteWords() {
        for (mode in modes) inMode(mode) {
            for (tone in listOf("red", "amber", "green", "grey", "primary")) deadlineHeroColours(tone).forEachIndexed { stop, colour ->
                val ratio = contrast(Color.White, colour)
                assertTrue("white on a $tone deadline's card, colour ${stop + 1}, in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
        }
    }

    @Test fun wordsOnTintsReachFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            for ((name, text, ground) in wordsOnTints) {
                val ratio = contrast(text(), ground())
                assertTrue("$name in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
        }
    }

    @Test fun wordsOnFillsReachFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            for ((name, text, fill) in wordsOnFills) {
                val ratio = contrast(text(), fill())
                assertTrue("$name in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
        }
    }

    /**
     * Annual leave's own hues as small words: the waiting card's initials ([LeavePalette.LeaveText] on
     * [LeavePalette.LeaveTint] and on the card), the "Cancellation" tag ([PPInk.VioletText] on
     * [LeavePalette.VioletTint]), a pending or bank holiday day number ([PPInk.textFor] of the tone on its tint) and a
     * leave card's status words ([PPInk.textFor] of amber, green and red on the card).
     */
    @Test fun leaveHuesAsSmallTextReachFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            val pairs = listOf(
                "LeaveText on LeaveTint" to (LeavePalette.LeaveText to LeavePalette.LeaveTint),
                "LeaveText on Card" to (LeavePalette.LeaveText to LeavePalette.Card),
                "VioletText on VioletTint" to (PPInk.VioletText to LeavePalette.VioletTint),
                "textFor(Amber) on AmberTint" to (PPInk.textFor(LeavePalette.Amber) to LeavePalette.AmberTint),
                "textFor(Violet) on VioletTint" to (PPInk.textFor(LeavePalette.Violet) to LeavePalette.VioletTint),
                "textFor(Amber) on Card" to (PPInk.textFor(LeavePalette.Amber) to LeavePalette.Card),
                "textFor(Approved) on Card" to (PPInk.textFor(LeavePalette.Approved) to LeavePalette.Card),
                "textFor(Red) on Card" to (PPInk.textFor(LeavePalette.Red) to LeavePalette.Card),
            )
            for ((name, pair) in pairs) {
                val ratio = contrast(pair.first, pair.second)
                assertTrue("$name in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
        }
        // Why LeaveText exists: the hero's pink as words on its own tint is 3.37:1 in light mode.
        inMode(ThemeChoice.Light) { assertTrue(contrast(LeavePalette.Leave, LeavePalette.LeaveTint) < 4.5) }
    }

    /** The balance hero's large number ("over" in the red tint) is large text: 3:1 on the hero's fill. */
    @Test fun leaveHeroLargeNumberReachesThreeToOne() {
        for (mode in modes) inMode(mode) {
            for (ink in listOf(Color.White, LeavePalette.RedTint)) {
                val ratio = contrast(ink, LeavePalette.LeaveFill)
                assertTrue("$ink on LeavePalette.LeaveFill in $mode: ${"%.2f".format(ratio)}:1 < 3:1", ratio >= 3.0)
            }
        }
    }

    /**
     * The base tones that iOS fills under white words, and why the fill tokens exist: each is under 4.5:1 in at least
     * one mode. If a base tone is ever deepened enough, this fails and its fill token can go.
     */
    @Test fun baseTonesAreTooLightForWhiteWords() {
        inMode(ThemeChoice.Light) {
            assertTrue(contrast(Color.White, PPInk.Green) < 4.5)
            assertTrue(contrast(Color.White, LeavePalette.Leave) < 4.5)
            assertTrue(contrast(Color.White, PPSystem.Blue) < 4.5)
            assertTrue(contrast(Color.White, LeavePalette.Amber) < 4.5)
        }
        inMode(ThemeChoice.Dark) {
            assertTrue(contrast(Color.White, PPColor.Brand) < 4.5)
            assertTrue(contrast(Color.White, PPInk.Green) < 4.5)
            assertTrue(contrast(Color.White, PPInk.Red) < 4.5)
            assertTrue(contrast(Color.White, PPInk.Violet) < 4.5)
            assertTrue(contrast(Color.White, PPInk.Blue) < 4.5)
        }
    }

    /**
     * The leave clash sheet's pending rows: the tint and border fade to [LeaveTones.PENDING_ALPHA] over the sheet, the
     * words do not. The purple detail line reads at 4.5:1 on the faded tint; faded with it (iOS's 0.8 on the whole row)
     * it would not in light mode. Sheet colours: Material's light `surfaceContainerLow` (#F7F2FA) or white, and dark
     * mode's #1C1C1E.
     */
    @Test fun leaveClashPendingDetailReachesFourAndAHalfToOne() {
        val cases = listOf(
            Triple(LeaveTones.PurpleLight, LeaveTones.PurpleTintLight, listOf(Color(0xFFF7F2FA), Color.White)),
            Triple(LeaveTones.PurpleDark, LeaveTones.PurpleTintDark, listOf(Color(0xFF1C1C1E))),
        )
        for ((tone, tint, sheets) in cases) {
            for (sheet in sheets) {
                val faded = over(tint.copy(alpha = LeaveTones.PENDING_ALPHA), sheet)
                val ratio = contrast(tone, faded)
                assertTrue("clash detail $tone on faded tint over $sheet: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
        }
        val sheet = Color(0xFFF7F2FA)
        val fadedWithRow = contrast(over(LeaveTones.PurpleLight.copy(alpha = LeaveTones.PENDING_ALPHA), sheet), over(LeaveTones.PurpleTintLight.copy(alpha = LeaveTones.PENDING_ALPHA), sheet))
        assertTrue(fadedWithRow < 4.5)
    }

    /**
     * The booking save's orange double-booking rows (S4): the detail words ([PPInk.textFor] of the orange) on the orange
     * tint, and Replace's words chosen (the dark ink on the orange fill), reach 4.5:1 in both modes. iOS draws the
     * orange itself as the words, 3.0:1 on the tint in light mode (known issue #23).
     */
    @Test fun clashRowWordsReachFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            val dark = mode == ThemeChoice.Dark
            val tone = if (dark) LeaveTones.OrangeDark else LeaveTones.OrangeLight
            val tint = if (dark) LeaveTones.OrangeTintDark else LeaveTones.OrangeTintLight
            val onTint = contrast(PPInk.textFor(tone), tint)
            assertTrue("clash detail on its tint in $mode: ${"%.2f".format(onTint)}:1 < 4.5:1", onTint >= 4.5)
            val onFill = contrast(PPInk.OnAmberFill, tone)
            assertTrue("Replace chosen in $mode: ${"%.2f".format(onFill)}:1 < 4.5:1", onFill >= 4.5)
        }
        inMode(ThemeChoice.Light) { assertTrue(contrast(LeaveTones.OrangeLight, LeaveTones.OrangeTintLight) < 4.5) }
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

    /**
     * The "REV N" badge (iOS `TimesheetRevisionBadge`, SignedTimesheetChangeViews.swift:77–82): its words on indigo's
     * 14 % capsule over a card or the page in both modes, and on the navy header of a timesheet.
     */
    @Test fun revisionBadgeWordsReachFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            for (base in listOf(PPInk.Page, PPInk.Card)) {
                val ratio = contrast(PPInk.textFor(PPSystem.Indigo), over(PPSystem.Indigo.copy(alpha = 0.14f), base))
                assertTrue("REV badge in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
            val onNavy = contrast(PPInk.IndigoTextOnNavy, over(PPSystem.Indigo.copy(alpha = 0.14f), PPColor.Navy))
            assertTrue("REV badge on the navy in $mode: ${"%.2f".format(onNavy)}:1 < 4.5:1", onNavy >= 4.5)
        }
    }

    /**
     * "REV N" on a card (owner ruling 16 Dec, the iPhone's indigo): [PPInk.IndigoTextOnCard] on indigo's 14 % capsule
     * over [PPInk.Card] in both modes; in light mode it is iOS's `.systemIndigo` itself.
     */
    @Test fun revisionBadgeOnACardReachesFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            val ratio = contrast(PPInk.IndigoTextOnCard, over(PPSystem.Indigo.copy(alpha = 0.14f), PPInk.Card))
            assertTrue("REV badge on a card in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
        }
        inMode(ThemeChoice.Light) { assertEquals(PPSystem.Indigo, PPInk.IndigoTextOnCard) }
    }

    /**
     * The Warnings chosen filter chip: white words on [WarningsChosenChipFill] reach 4.5:1 in both modes. iOS's dark
     * `PPColor.brand` (#5A8BFF) gives only about 3.2:1, so dark mode uses [PPInk.BrandFill]; the readability rule wins.
     */
    /**
     * Switch organisation's Trial and Locked pills (iOS `SwitchOrganisationView`): [PPInk.Ink2] words on the amber 18 %
     * and the danger 12 % tints over a card, in light and dark.
     */
    @Test fun switchOrganisationPillsReachFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            for ((name, tint) in listOf("Trial" to TrialAmber.copy(alpha = 0.18f), "Locked" to PPColor.Danger.copy(alpha = 0.12f))) {
                val ratio = contrast(PPInk.Ink2, over(tint, PPInk.Card))
                assertTrue("$name pill words in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
        }
    }

    @Test fun warningsChosenChipReachesFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            val ratio = contrast(Color.White, WarningsChosenChipFill)
            assertTrue("Warnings chosen chip in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
        }
        inMode(ThemeChoice.Light) { assertEquals(PPColor.BrandLight, WarningsChosenChipFill) }
        inMode(ThemeChoice.Dark) { assertTrue(contrast(Color.White, PPColor.Brand) < 4.5) }
    }

    /** iOS `PPSegmentedPills`: white words on the chosen pill (`PPBookingColor.selected`) reach 4.5:1 in both modes. */
    @Test fun segmentedPillsChosenWordsReachFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            val ratio = contrast(Color.White, PPSegmentedPillsSelected)
            assertTrue("chosen pill in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
        }
    }

    /** The lock screen, its privacy cover and the sign-in offer are drawn in iOS's `ProjectWorksRevampColors` (parity A6). */
    @Test fun lockScreenWordsReachFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            listOf("Ink" to RevampColors.Ink, "Muted" to RevampColors.Muted).forEach { (name, words) ->
                assertTrue("$name on the lock's page in $mode", contrast(words, RevampColors.Canvas) >= 4.5)
            }
            assertTrue("white on the unlock button in $mode", contrast(Color.White, RevampColors.BlueFill) >= 4.5)
        }
    }

    /** The buttons of "Changes to sync" and "Not synced" (parity A16) are small words on iOS's grouped list. */
    @Test fun syncListButtonsReachFourAndAHalfToOne() {
        for (mode in modes) inMode(mode) {
            listOf("page" to PPSystem.GroupedBackground, "card" to PPSystem.SecondaryGroupedBackground).forEach { (name, surface) ->
                val ratio = contrast(ListTint, surface)
                assertTrue("sync list button on the $name in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
        }
    }

    /**
     * Dark mode's page and card are iOS `PPColor.page` / `PPColor.card` (black / #1C1C1E; owner ruling 16 Dec), so a card
     * stands out from the page as on the iPhone (about 1.23:1).
     */
    @Test fun darkPageAndCardAreTheIphones() {
        inMode(ThemeChoice.Dark) {
            assertEquals(Color.Black, PPInk.Page)
            assertEquals(Color(0xFF1C1C1E), PPInk.Card)
            assertTrue(contrast(PPInk.Card, PPInk.Page) in 1.22..1.25)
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

    /**
     * Muted words on a bleed-0 navy card (`ppNavyBackdrop()`) can sit on the glow's centre: navy under the glow at
     * 55 % and a grid line at 5.5 %. The team hero's tile labels sit on the 10 % fill at least 60 dp below the centre.
     */
    @Test fun onGlowTextReachesFourAndAHalfToOne() {
        val grid = Color.White.copy(alpha = NAVY_GRID_ALPHA)
        val centre = over(grid, over(PPColor.Glow.copy(alpha = NAVY_GLOW_ALPHA), PPColor.Navy))
        val centreRatio = contrast(PPColor.OnGlowSecondary, centre)
        assertTrue("OnGlowSecondary on the glow's centre: ${"%.2f".format(centreRatio)}:1 < 4.5:1", centreRatio >= 4.5)
        assertTrue("OnNavySecondary would do there", contrast(PPColor.OnNavySecondary, centre) < 4.5)
        val tileGlow = NAVY_GLOW_ALPHA * (1f - 60f / NAVY_GLOW_RADIUS_DP)
        val tile = over(PPColor.OnNavyFill, over(grid, over(PPColor.Glow.copy(alpha = tileGlow), PPColor.Navy)))
        val tileRatio = contrast(PPColor.OnGlowSecondary, tile)
        assertTrue("OnGlowSecondary on a hero tile: ${"%.2f".format(tileRatio)}:1 < 4.5:1", tileRatio >= 4.5)
        // The fixed-date overview's unbooked chip sits on the glow's centre: navy under its amber tint keeps it readable.
        val amberTint = PPColor.WarningAmber.copy(alpha = 0.14f)
        assertTrue("amber chip without navy", contrast(PPColor.WarningAmber, over(amberTint, centre)) < 4.5)
        val chipRatio = contrast(PPColor.WarningAmber, over(amberTint, PPColor.Navy))
        assertTrue("amber chip on navy: ${"%.2f".format(chipRatio)}:1 < 4.5:1", chipRatio >= 4.5)
    }

    /**
     * Light and dark mode set every Material colour slot to an iOS colour (Theme.kt `LightColors`, `DarkColors`): none
     * is left at Material's lavender or purple default, which dialogs, menus, sheets, pickers and switches draw with.
     */
    @Test fun noMaterialDefaultColourIsLeft() {
        listOf("light" to (LightColors to lightColorScheme()), "dark" to (DarkColors to darkColorScheme())).forEach { (mode, schemes) ->
            val (ours, material) = schemes
            slots(ours).zip(slots(material)).forEach { (mine, theirs) ->
                // Pure white and black are iOS's too (words on accents, the light card): only Material's own hues count.
                if (theirs.second == Color.White || theirs.second == Color.Black) return@forEach
                assertTrue("$mode ${mine.first} is still Material's ${theirs.second}", mine.second != theirs.second)
            }
        }
    }

    /** Words Material draws on its surfaces (dialogs, menus, sheets, pickers, fields, containers) reach 4.5:1 in both modes. */
    @Test fun materialWordsReachFourAndAHalfToOne() {
        listOf("light" to LightColors, "dark" to DarkColors).forEach { (mode, c) ->
            val surfaces = listOf(
                "background" to c.background, "surface" to c.surface, "surfaceVariant" to c.surfaceVariant,
                "surfaceDim" to c.surfaceDim, "surfaceBright" to c.surfaceBright,
                "surfaceContainerLowest" to c.surfaceContainerLowest, "surfaceContainerLow" to c.surfaceContainerLow,
                "surfaceContainer" to c.surfaceContainer, "surfaceContainerHigh" to c.surfaceContainerHigh,
                "surfaceContainerHighest" to c.surfaceContainerHighest,
            )
            surfaces.forEach { (name, bg) ->
                listOf("onSurface" to c.onSurface, "onSurfaceVariant" to c.onSurfaceVariant).forEach { (word, fg) ->
                    val ratio = contrast(fg, bg)
                    assertTrue("$mode $word on $name is ${"%.2f".format(ratio)}:1", ratio >= 4.5)
                }
            }
            listOf(
                "onPrimary/primary" to (c.onPrimary to c.primary),
                "onPrimaryContainer/primaryContainer" to (c.onPrimaryContainer to c.primaryContainer),
                "onSecondary/secondary" to (c.onSecondary to c.secondary),
                "onSecondaryContainer/secondaryContainer" to (c.onSecondaryContainer to c.secondaryContainer),
                "onTertiary/tertiary" to (c.onTertiary to c.tertiary),
                "onTertiaryContainer/tertiaryContainer" to (c.onTertiaryContainer to c.tertiaryContainer),
                "onError/error" to (c.onError to c.error),
                "onErrorContainer/errorContainer" to (c.onErrorContainer to c.errorContainer),
                "onBackground/background" to (c.onBackground to c.background),
                "inverseOnSurface/inverseSurface" to (c.inverseOnSurface to c.inverseSurface),
            ).forEach { (pair, colours) ->
                val ratio = contrast(colours.first, colours.second)
                assertTrue("$mode $pair is ${"%.2f".format(ratio)}:1", ratio >= 4.5)
            }
            // An input's edge and a switch's off thumb (non-text, 3:1) on a card.
            val edge = contrast(c.outline, c.surface)
            if (mode == "light") assertTrue("light outline on surface is ${"%.2f".format(edge)}:1", edge >= 3.0)
        }
    }

    /**
     * The words of a text button (OK, Cancel, Try again) on what it can stand on: a question's box and a date picker's card
     * (`surfaceContainerHigh`), and a bottom sheet in Material's colour or the app's page and card. The box is the only one
     * where dark mode's plain blue is too dark, so only there it is another ([onADialog]).
     */
    @Test fun textButtonsReachFourAndAHalfToOne() {
        for ((mode, page) in listOf(ThemeChoice.Light to LightColors, ThemeChoice.Dark to DarkColors)) inMode(mode) {
            val dialog = page.onADialog()
            listOf(
                Triple("dialog and date picker", dialog.primary, dialog.surfaceContainerHigh),
                Triple("bottom sheet", page.primary, page.surfaceContainerLow),
                Triple("bottom sheet in the page's colour", page.primary, PPInk.Page),
                Triple("dialog window in a card's colour", page.primary, PPInk.Card),
            ).forEach { (name, words, surface) ->
                val ratio = contrast(words, surface)
                assertTrue("text button on a $name in $mode: ${"%.2f".format(ratio)}:1 < 4.5:1", ratio >= 4.5)
            }
        }
        inMode(ThemeChoice.Dark) { assertTrue("the plain blue would do", contrast(DarkColors.primary, DarkColors.surfaceContainerHigh) < 4.5) }
    }

    /** A dialog changes that blue only, in dark mode only; light mode's reads at 6.2:1 and stays. */
    @Test fun aDialogChangesNothingButTheBlueInDarkMode() {
        inMode(ThemeChoice.Light) { assertEquals(slots(LightColors), slots(LightColors.onADialog())) }
        inMode(ThemeChoice.Dark) {
            assertEquals(slots(DarkColors).map { if (it.first == "primary") "primary" to PPInk.BlueText else it }, slots(DarkColors.onADialog()))
        }
    }

    private fun slots(c: ColorScheme): List<Pair<String, Color>> = listOf(
        "primary" to c.primary, "onPrimary" to c.onPrimary, "primaryContainer" to c.primaryContainer,
        "onPrimaryContainer" to c.onPrimaryContainer, "inversePrimary" to c.inversePrimary,
        "secondary" to c.secondary, "onSecondary" to c.onSecondary, "secondaryContainer" to c.secondaryContainer,
        "onSecondaryContainer" to c.onSecondaryContainer, "tertiary" to c.tertiary, "onTertiary" to c.onTertiary,
        "tertiaryContainer" to c.tertiaryContainer, "onTertiaryContainer" to c.onTertiaryContainer,
        "background" to c.background, "onBackground" to c.onBackground, "surface" to c.surface, "onSurface" to c.onSurface,
        "surfaceVariant" to c.surfaceVariant, "onSurfaceVariant" to c.onSurfaceVariant, "surfaceTint" to c.surfaceTint,
        "inverseSurface" to c.inverseSurface, "inverseOnSurface" to c.inverseOnSurface, "error" to c.error,
        "onError" to c.onError, "errorContainer" to c.errorContainer, "onErrorContainer" to c.onErrorContainer,
        "outline" to c.outline, "outlineVariant" to c.outlineVariant, "surfaceBright" to c.surfaceBright,
        "surfaceDim" to c.surfaceDim, "surfaceContainer" to c.surfaceContainer, "surfaceContainerHigh" to c.surfaceContainerHigh,
        "surfaceContainerHighest" to c.surfaceContainerHighest, "surfaceContainerLow" to c.surfaceContainerLow,
        "surfaceContainerLowest" to c.surfaceContainerLowest,
    )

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
