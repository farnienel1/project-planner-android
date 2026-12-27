package us.projectplanner.android.ui.components

import android.app.Activity
import android.view.View
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

/** The test tag of the strip of [BelowStatusBarPage]. */
const val STATUS_BAR_PAGE = "statusBar.page"

/**
 * The navy behind the phone's clock while a page scrolls under it: iOS `.ppNavyNavigationBar()` keeps the bar navy and its icons
 * white at every scroll position. Here the header scrolls away with the list, so without this the white icons stood on the pale
 * page. A page whose navy header scrolls starts under it ([BelowStatusBarNavy]). Nothing where something above the page has
 * taken the status bar (an offline banner).
 */
@Composable
fun StatusBarNavy(modifier: Modifier = Modifier) =
    Spacer(modifier.fillMaxWidth().testTag(STATUS_BAR_NAVY).background(PPColor.Navy).statusBarsPadding())

/**
 * [StatusBarNavy] and under it a page that scrolls. The page starts below the navy, never behind it, so a row that is scrolled
 * to (a search, TalkBack, the keyboard) is always in sight. The page's header then leaves no room for the clock itself.
 */
@Composable
fun BelowStatusBarNavy(modifier: Modifier = Modifier, page: @Composable BoxScope.() -> Unit) = BelowStatusBar({ StatusBarNavy() }, modifier, page)

/**
 * As [BelowStatusBarNavy] for a page with no navy: its own [colour] stays behind the phone's clock. The iPhone's bar stays there;
 * here it scrolls away with the page, and without this the page's words ran through the clock.
 */
@Composable
fun BelowStatusBarPage(colour: Color, modifier: Modifier = Modifier, page: @Composable BoxScope.() -> Unit) =
    BelowStatusBar({ Spacer(Modifier.fillMaxWidth().testTag(STATUS_BAR_PAGE).background(colour).statusBarsPadding()) }, modifier, page)

@Composable
private fun BelowStatusBar(strip: @Composable () -> Unit, modifier: Modifier, page: @Composable BoxScope.() -> Unit) = Column(modifier) {
    strip()
    Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.statusBars), content = page)
}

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

/**
 * Whether what is drawn in [window] wants dark status bar icons now ([DarkStatusBarIconsWhile]), for a window that lies over it
 * and lets its icons be ([ModalBottomSheet]). Read while composing: it is followed.
 */
internal fun wantsDarkStatusBarIcons(window: Window): Boolean = !PPAppearance.isDark && StatusBarRequests.asked(window)

/** How many [DarkStatusBarIconsWhile] callers want dark icons now, by window. Main thread only (composition and its effects). */
private object StatusBarRequests {
    private val counts = WeakHashMap<Window, MutableIntState>()

    private fun of(window: Window) = counts.getOrPut(window) { mutableIntStateOf(0) }

    fun add(window: Window, by: Int) {
        val count = of(window)
        count.intValue = (count.intValue + by).coerceAtLeast(0)
    }

    fun asked(window: Window): Boolean = of(window).intValue > 0
}
