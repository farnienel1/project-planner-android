package us.projectplanner.android.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.ui.settings.ThemeChoice

/**
 * The app's light or dark mode (Settings → Appearance; iOS `ThemePreference.applyToKeyWindows()`). Light and dark mode
 * are a per-platform choice (RULEBOOK §15): nothing here is a business rule.
 *
 * Held as snapshot state so every colour token below can read it from anywhere (a composable, a plain helper called
 * while composing, a draw lambda) and Compose redraws what read it when it changes. It is written only outside
 * composition: by `MainActivity` (the saved choice and the phone's own mode, on every create) and by the Appearance
 * page when the person picks a mode.
 */
object PPAppearance {
    /** The saved choice (iOS `AppSettings.theme`). */
    var choice: ThemeChoice by mutableStateOf(ThemeChoice.DEFAULT)

    /** Whether the phone itself is in dark mode (iOS `.unspecified` follows it). */
    var systemDark: Boolean by mutableStateOf(false)

    /** True while the app draws in dark mode. */
    val isDark: Boolean get() = choice.isDark(systemDark)
}

/** iOS `Color.ppDynamic(light:dark:)` / `AppAdaptiveColor.dynamic` / `hsDyn`: [light] in light mode, [dark] in dark mode. */
fun ppDynamic(light: Color, dark: Color): Color = if (PPAppearance.isDark) dark else light

/**
 * iOS's system colours that change with the mode (UIKit's published light and dark values; iOS uses them by name, so
 * they are not in the iOS repo as numbers).
 */
object PPSystem {
    val Blue: Color get() = ppDynamic(Color(0xFF007AFF), Color(0xFF0A84FF))
    val Red: Color get() = ppDynamic(Color(0xFFFF3B30), Color(0xFFFF453A))
    val Orange: Color get() = ppDynamic(Color(0xFFFF9500), Color(0xFFFF9F0A))
    val Green: Color get() = ppDynamic(Color(0xFF34C759), Color(0xFF30D158))
    val Purple: Color get() = ppDynamic(Color(0xFFAF52DE), Color(0xFFBF5AF2))

    /**
     * `.systemIndigo` (iOS `TimesheetRevisionBadge`, SignedTimesheetChangeViews.swift:81–82: the "REV N" words and, at
     * 14 %, their capsule). For icons and tints; small words in it use `PPInk.IndigoText` (known issue #23).
     */
    val Indigo: Color get() = ppDynamic(Color(0xFF5856D6), Color(0xFF5E5CE6))
    val Gray: Color get() = Color(0xFF8E8E93)

    /**
     * A filled button in [Blue] with white words (the Terms page's Accept and Welcome): #0070EB light, 4.6:1 ([Blue]
     * #007AFF 4.0), #0072E6 dark, 4.6:1 ([Blue] #0A84FF 3.6). Known issue #23; `InkContrastTest`.
     */
    val BlueFill: Color get() = ppDynamic(Color(0xFF0070EB), Color(0xFF0072E6))

    /**
     * `.label`, `.secondaryLabel`, `.tertiaryLabel`. The last two are for icons and chevrons only: in light mode they
     * are 3.3:1 and 1.7:1 on the grouped background, under 4.5:1 for small text, which uses `PPInk.Ink2` (known issue #23).
     */
    val Label: Color get() = ppDynamic(Color.Black, Color.White)
    val SecondaryLabel: Color get() = ppDynamic(Color(0x993C3C43), Color(0x99EBEBF5))
    val TertiaryLabel: Color get() = ppDynamic(Color(0x4D3C3C43), Color(0x4DEBEBF5))

    /** `.separator`, `tertiarySystemFill`. */
    val Separator: Color get() = ppDynamic(Color(0x4A3C3C43), Color(0x99545458))
    val TertiaryFill: Color get() = ppDynamic(Color(0x1F767680), Color(0x3D767680))

    /** `systemGroupedBackground`, `secondarySystemGroupedBackground`. */
    val GroupedBackground: Color get() = ppDynamic(Color(0xFFF2F2F7), Color.Black)
    val SecondaryGroupedBackground: Color get() = ppDynamic(Color.White, Color(0xFF1C1C1E))

    /** `secondarySystemBackground`. */
    val SecondaryBackground: Color get() = ppDynamic(Color(0xFFF2F2F7), Color(0xFF1C1C1E))
}

/**
 * Fonts that stand in for iOS's. Look only, no rule.
 *
 * [Rounded] is Nunito (SIL Open Font License 1.1, text in `assets/licenses/nunito-OFL.txt`; Copyright 2014 The Nunito
 * Project Authors), the owner's 14 Dec stand-in for iOS's SF Rounded (`.design(.rounded)`), which is not bundled on
 * Android. The full static regular (400), semibold (600) and bold (700) instances of Nunito 3.602 (every glyph), the
 * three weights iOS's rounded texts use; a text asking for another weight gets the nearest of them. Its digits are all
 * 600 units wide, so figures line up as iOS's `.monospacedDigit()`. Used only where iOS draws `.design(.rounded)`;
 * everywhere iOS uses the system font, Android keeps its own.
 */
object PPFont {
    val Rounded = FontFamily(
        Font(R.font.nunito_regular, FontWeight.Normal),
        Font(R.font.nunito_semibold, FontWeight.SemiBold),
        Font(R.font.nunito_bold, FontWeight.Bold),
    )
}

/**
 * Colour tokens from iOS `PPDesign/PPTheme.swift` (`PPColor`), the visual parity target. UI only: no rules here.
 * The navy header and the colours on it are the same in both modes, as on iOS.
 */
object PPColor {
    val Navy = Color(0xFF0E1A2E)
    val NavyRaised = Color(0xFF16284A)
    val Glow = Color(0xFF4B87FF)
    val BrandLight = Color(0xFF2457D6)
    val BrandDark = Color(0xFF5A8BFF)
    val WarningAmber = Color(0xFFFFB547)
    val HiVis = Color(0xFFFFD43B)
    val HiVisInk = Color(0xFF14171C)
    val DangerLight = Color(0xFFD93A3F)
    val DangerDark = Color(0xFFFF6369)

    /**
     * The app's tint on the system's own bar (the back chevron of a page with no navy): iOS `.tint(Color.theme.primary)`
     * (ContentView.swift:386), whose default is #0D67ED (`Theme.swift:55`, the `AccentColor` asset), the same in both modes.
     * An icon: 4.6:1 on the light page, 4.2:1 on black (3:1 needed).
     */
    val Tint = Color(0xFF0D67ED)

    /** iOS `PPColor.brand`: `ppDynamic(light: 0x2457D6, dark: 0x5A8BFF)`. */
    val Brand: Color get() = ppDynamic(BrandLight, BrandDark)

    /** iOS `PPColor.danger`: `ppDynamic(light: 0xD93A3F, dark: 0xFF6369)`. */
    val Danger: Color get() = ppDynamic(DangerLight, DangerDark)

    /** Text and fills on the navy header (iOS `PPColor.onNavy*`). */
    val OnNavySecondary = Color.White.copy(alpha = 0.62f)
    /**
     * Muted words on a card drawn with `ppNavyBackdrop()` at bleed 0 (Settings' Organisation card, the leave team hero,
     * the fixed-date Daily Overview), where the glow shows: [OnNavySecondary] there falls to 3.5:1 at the glow's centre,
     * so these cards use 85 % white (5.0:1 there; known issue #23). iOS keeps `onNavySecondary` (known issue #140).
     */
    val OnGlowSecondary = Color.White.copy(alpha = 0.85f)
    val OnNavyCaption = Color.White.copy(alpha = 0.66f)
    val OnNavyFill = Color.White.copy(alpha = 0.10f)
    val OnNavyStroke = Color.White.copy(alpha = 0.18f)
}

/** Icon tile families (iOS `PPFamily`): a top-to-bottom gradient per kind of thing. The same in both modes. UI only. */
enum class PPFamily(val top: Color, val bottom: Color) {
    Plan(Color(0xFF4B87FF), Color(0xFF2257D9)),
    Sites(Color(0xFF25B894), Color(0xFF0A8A6B)),
    People(Color(0xFF7A73F0), Color(0xFF4A43C6)),
    Trade(Color(0xFFF4A640), Color(0xFFD2760B)),
    System(Color(0xFF8F96A6), Color(0xFF5C6374)),
    Alert(Color(0xFFF2676B), Color(0xFFD12F35));

    val gradient: Brush get() = Brush.verticalGradient(listOf(top, bottom))
}

/**
 * iOS's light system colours, the twin of [DarkColors]. Material's own light defaults are lavender (#FEF7FF surface,
 * #F3EDF7 / #ECE6F0 / #E6E0E9 containers, #6750A4 accents), which showed on dialogs, menus, sheets, date pickers and
 * switches. Every slot is set to an iOS colour instead: `systemGroupedBackground` (#F2F2F7),
 * `secondarySystemGroupedBackground` (white; dialogs, menus and sheets, as iOS's light alerts and menus), `systemGray5`
 * (#E5E5EA; the switch's off track, as iOS's off switch), `systemGray4` (#D1D1D6), `.separator` (#3C3C43 at 29 %) and
 * `systemGray` (#8E8E93) for outlines (3.3:1 on white, the 3:1 an input's edge needs). Secondary words are the app's
 * Ink2, not iOS's `.secondaryLabel`, which is under 4.5:1. Accents are iOS `PPColor.brand`. `InkContrastTest` checks no Material default is left and the words on each.
 */
internal val LightColors = lightColorScheme(
    primary = PPColor.BrandLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5E5EA),
    onPrimaryContainer = Color.Black,
    inversePrimary = PPColor.BrandDark,
    secondary = PPColor.Navy,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1D1D6),
    onSecondaryContainer = Color.Black,
    tertiary = PPColor.BrandLight,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE5E5EA),
    onTertiaryContainer = Color.Black,
    background = Color(0xFFF2F2F7),
    onBackground = Color.Black,
    surface = Color.White,
    onSurface = Color.Black,
    surfaceVariant = Color(0xFFE5E5EA),
    // Not iOS `.secondaryLabel` (#3C3C43 at 60 %, 3.4:1 on white): Material draws small words in this slot (field
    // labels, menu and date picker captions), so it is the app's own secondary text, PPInk.Ink2 (known issue #23).
    onSurfaceVariant = Color(0xFF46556B),
    surfaceTint = Color.White,
    inverseSurface = Color(0xFF1C1C1E),
    inverseOnSurface = Color.White,
    error = PPColor.DangerLight,
    onError = Color.White,
    errorContainer = Color(0xFFFDE8E8),
    onErrorContainer = Color(0xFFB3262B),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0x4A3C3C43),
    scrim = Color.Black,
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFF2F2F7),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE5E5EA),
)

/**
 * iOS's dark system colours: label white, secondary label, grouped backgrounds, separator. Material's own dark
 * defaults are purple; every slot a Material part draws with (the tab bar and its indicator, dialogs, date and time
 * pickers, menus, sheets, text field borders) is set to an iOS grey instead: `systemGroupedBackground` (black),
 * `secondarySystemGroupedBackground` (#1C1C1E), `tertiarySystemGroupedBackground` / `systemGray5` (#2C2C2E),
 * `systemGray4` (#3A3A3C) and `.separator` (#545458).
 */
internal val DarkColors = darkColorScheme(
    primary = PPColor.BrandDark,
    onPrimary = Color.Black,
    inversePrimary = PPColor.BrandLight,
    tertiary = PPColor.BrandDark,
    onTertiary = Color.Black,
    errorContainer = Color(0xFF3D1717),
    onErrorContainer = PPColor.DangerDark,
    scrim = Color.Black,
    secondary = PPColor.NavyRaised,
    onSecondary = Color.White,
    error = PPColor.DangerDark,
    onError = Color.Black,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF1C1C1E),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0x99EBEBF5),
    outlineVariant = Color(0x99545458),
    outline = Color(0xFF545458),
    secondaryContainer = Color(0xFF3A3A3C),
    onSecondaryContainer = Color.White,
    primaryContainer = Color(0xFF2C2C2E),
    onPrimaryContainer = Color.White,
    tertiaryContainer = Color(0xFF2C2C2E),
    onTertiaryContainer = Color.White,
    surfaceTint = Color(0xFF1C1C1E),
    surfaceDim = Color.Black,
    surfaceBright = Color(0xFF2C2C2E),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF1C1C1E),
    surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF2C2C2E),
    surfaceContainerHighest = Color(0xFF3A3A3C),
    inverseSurface = Color.White,
    inverseOnSurface = Color.Black,
)

/**
 * iOS's text styles at its default text size (Apple's Dynamic Type "Large" table), so a page drawn with a theme style
 * has the iPhone's size and line height: `.body` 17 on 22, `.subheadline` 15 on 20, `.footnote` 13 on 18 and so on, with
 * no extra space between letters. They grow with the phone's text size, as Dynamic Type. [Typography.displaySmall] keeps
 * Material's 36: iOS draws those big counts at fixed sizes of its own (known issue #471).
 */
internal val PPTypography: Typography = Typography().run {
    fun TextStyle.ios(size: Int, line: Int, weight: FontWeight? = fontWeight) =
        copy(fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.sp, fontWeight = weight)
    copy(
        headlineLarge = headlineLarge.ios(34, 41), // .largeTitle
        headlineMedium = headlineMedium.ios(28, 34), // .title
        headlineSmall = headlineSmall.ios(22, 28), // .title2
        titleLarge = titleLarge.ios(20, 25), // .title3
        titleMedium = titleMedium.ios(17, 22, FontWeight.SemiBold), // .headline
        titleSmall = titleSmall.ios(15, 20), // .subheadline
        bodyLarge = bodyLarge.ios(17, 22), // .body
        bodyMedium = bodyMedium.ios(15, 20), // .subheadline
        bodySmall = bodySmall.ios(13, 18), // .footnote
        labelLarge = labelLarge.ios(15, 20), // .subheadline
        labelMedium = labelMedium.ios(12, 16), // .caption
        labelSmall = labelSmall.ios(11, 13), // .caption2
    )
}

/**
 * The app's Material theme in the mode [PPAppearance] says (Settings → Appearance). Text with no colour of its own
 * outside a Material surface (most pages are plain columns on the page colour) takes iOS `.label`: black in light mode
 * (as before), white in dark mode.
 */
@Composable
fun ProjectPlannerTheme(content: @Composable () -> Unit) {
    val dark = PPAppearance.isDark
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = PPTypography) {
        CompositionLocalProvider(LocalContentColor provides if (dark) Color.White else Color.Black, content = content)
    }
}
