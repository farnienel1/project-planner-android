package us.projectplanner.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Colour tokens from iOS `PPDesign/PPTheme.swift` (`PPColor`), the visual parity target. UI only: no rules here.
 * Light/dark mode is a per-platform choice (rulebook §15); it follows the phone's setting.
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
}

private val LightColors = lightColorScheme(
    primary = PPColor.BrandLight,
    onPrimary = Color.White,
    secondary = PPColor.Navy,
    onSecondary = Color.White,
    error = PPColor.DangerLight,
    onError = Color.White,
    background = Color(0xFFF2F2F7),
    surface = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = PPColor.BrandDark,
    onPrimary = Color.Black,
    secondary = PPColor.NavyRaised,
    onSecondary = Color.White,
    error = PPColor.DangerDark,
    onError = Color.Black,
    background = Color.Black,
    surface = Color(0xFF1C1C1E),
)

@Composable
fun ProjectPlannerTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
