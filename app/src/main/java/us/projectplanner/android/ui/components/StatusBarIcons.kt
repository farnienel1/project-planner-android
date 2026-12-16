package us.projectplanner.android.ui.components

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import us.projectplanner.android.ui.theme.PPAppearance

/**
 * The app's status bar icons are white for the navy headers (`MainActivity`, `SystemBarStyle.dark`). While [active] and
 * something pale is under the status bar in light mode (the system's bar on a page whose iOS twin has no navy, the
 * legal terms page, an offline banner), they turn dark, as iOS's status bar adapts; in dark mode they stay white.
 *
 * Several callers can ask at once (a banner over a pale page): the icons stay dark until the last one lets go, so one
 * leaving never turns them white over a pale bar.
 */
@Composable
fun DarkStatusBarIconsWhile(active: Boolean) {
    val view = LocalView.current
    val dark = PPAppearance.isDark
    DisposableEffect(view, active, dark) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val asks = active && !dark
        if (asks) StatusBarRequests.count++
        controller?.isAppearanceLightStatusBars = !dark && StatusBarRequests.count > 0
        onDispose {
            if (asks) StatusBarRequests.count = (StatusBarRequests.count - 1).coerceAtLeast(0)
            controller?.isAppearanceLightStatusBars = !PPAppearance.isDark && StatusBarRequests.count > 0
        }
    }
}

/** How many [DarkStatusBarIconsWhile] callers want dark icons now. Main thread only (composition and its effects). */
internal object StatusBarRequests {
    var count = 0
}
