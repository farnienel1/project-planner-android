package us.projectplanner.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import us.projectplanner.android.ui.theme.PPAppearance

/**
 * A page in a window of its own, over all of the screen, under the phone's clock and buttons too. The app's own window colours
 * those three buttons for the page below them (`MainActivity.windowColours`); a new window starts with white ones, which were lost
 * on a pale page, so this one asks for the same.
 */
@Composable
fun WholePageDialog(onDismissRequest: () -> Unit, dismissOnBackPress: Boolean = true, dismissOnClickOutside: Boolean = true, content: @Composable () -> Unit) =
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = dismissOnBackPress, dismissOnClickOutside = dismissOnClickOutside,
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        ),
    ) {
        val view = LocalView.current
        val dark = PPAppearance.isDark
        DisposableEffect(view, dark) {
            view.itsWindow()?.let { WindowCompat.getInsetsController(it, view).isAppearanceLightNavigationBars = !dark }
            onDispose {}
        }
        content()
    }
