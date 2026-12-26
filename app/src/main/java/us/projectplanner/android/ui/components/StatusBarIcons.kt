package us.projectplanner.android.ui.components

import android.app.Activity
import android.view.View
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import java.util.WeakHashMap
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.PPColor

/** The test tag of [StatusBarNavy]. */
const val STATUS_BAR_NAVY = "statusBar.navy"

/**
 * The navy behind the phone's clock while a page scrolls under it: iOS `.ppNavyNavigationBar()` keeps the bar navy and its icons
 * white at every scroll position. Here the header scrolls away with the list, so without this the white icons stood on the pale
 * page. Drawn last, over the list, at the top of a page whose navy header scrolls. Nothing where something above the page has
 * taken the status bar (an offline banner).
 */
@Composable
fun StatusBarNavy(modifier: Modifier = Modifier) =
    Spacer(modifier.fillMaxWidth().testTag(STATUS_BAR_NAVY).background(PPColor.Navy).statusBarsPadding())

/**
 * The app's status bar icons are white for the navy headers (`MainActivity`, `SystemBarStyle.dark`). While [active] and
 * something pale is under the status bar in light mode (the system's bar on a page whose iOS twin has no navy, the
 * legal terms page, an offline banner), they turn dark, as iOS's status bar adapts; in dark mode they stay white.
 *
 * Several callers can ask at once (a banner over a pale page): the icons stay dark until the last one lets go, so one
 * leaving never turns them white over a pale bar. Each window has icons of its own: a page in a dialog asks for the dialog's.
 */
@Composable
fun DarkStatusBarIconsWhile(active: Boolean) {
    val view = LocalView.current
    val dark = PPAppearance.isDark
    val active = active && !LocalUnderAnotherPage.current
    DisposableEffect(view, active, dark) {
        val window = view.itsWindow() ?: return@DisposableEffect onDispose {}
        val controller = WindowCompat.getInsetsController(window, view)
        val asks = active && !dark
        if (asks) StatusBarRequests.add(window, 1)
        controller.isAppearanceLightStatusBars = !dark && StatusBarRequests.asked(window)
        onDispose {
            if (asks) StatusBarRequests.add(window, -1)
            controller.isAppearanceLightStatusBars = !PPAppearance.isDark && StatusBarRequests.asked(window)
        }
    }
}

/** Whether another page lies over this one in the same window: that page is then under the status bar ([UnderAnotherPage]). */
private val LocalUnderAnotherPage = compositionLocalOf { false }

/**
 * [page], which stays drawn while another page, such as Edit booking, lies over it ([covered]): TalkBack then finds nothing of it,
 * and a pale one no longer asks for dark status bar icons ([DarkStatusBarIconsWhile]), which would stand on the navy above it.
 */
@Composable
fun UnderAnotherPage(covered: Boolean, page: @Composable () -> Unit) =
    Box(if (covered) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalUnderAnotherPage provides covered, page)
    }

/** The dialog's window for what is drawn in one, else the activity's. */
internal fun View.itsWindow(): Window? = (parent as? DialogWindowProvider)?.window ?: (context as? Activity)?.window

/** How many [DarkStatusBarIconsWhile] callers want dark icons now, by window. Main thread only (composition and its effects). */
private object StatusBarRequests {
    private val counts = WeakHashMap<Window, Int>()

    fun add(window: Window, by: Int) {
        counts[window] = ((counts[window] ?: 0) + by).coerceAtLeast(0)
    }

    fun asked(window: Window): Boolean = (counts[window] ?: 0) > 0
}
