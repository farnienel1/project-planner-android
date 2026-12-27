package us.projectplanner.android.ui.startup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.ui.applock.AppLockMainWindowCover
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.applock.StayOnTop
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.WholePageDialog
import us.projectplanner.android.ui.components.clearOfTheSides
import us.projectplanner.android.ui.gates.ForcedUpdateScreen
import us.projectplanner.android.ui.session.ForcedUpdate

/**
 * The rules engine as the app's root shows it. [appOpen]: the rules have been there since this app was opened, so its pages are
 * drawn. From then on what the root says about the rules lies over those pages ([AppUnderTheRulesPage]) and never takes their
 * place: with them went every page's view model, and a half-filled form with it (known issue #1761). Before that, at a cold
 * start, there is nothing to lie over.
 */
data class AppRules(val engine: EngineState, val appOpen: Boolean) {
    /** What is shown once the engine is [now]. */
    fun after(now: EngineState) = AppRules(now, appOpen || now is EngineState.Ready)

    companion object {
        fun of(engine: EngineState) = AppRules(engine, appOpen = engine is EngineState.Ready)
    }
}

/** What the root says while the rules cannot be asked: starting, "Couldn't load the rules — try again", or a phone too old for them. */
@Composable
internal fun RulesPage(engine: EngineState, onRetry: () -> Unit) = when (engine) {
    EngineState.Starting, is EngineState.Ready -> StartingScreen()
    is EngineState.Unsupported -> UnsupportedPhoneScreen(onRetry)
    is EngineState.Failed -> EngineFailedScreen(onRetry)
}

/**
 * True while [RulesPage] lies over the open app. What asks the rules by itself and only once (a tapped notification's page, the
 * reminders, the number on the icon, the forced update) is stopped meanwhile and starts again after, as when that page stood in
 * the app's place: a notification tapped now would else be taken off with nothing opened.
 */
val LocalRulesAway = compositionLocalOf { false }

/**
 * [app], open, and while the rules cannot be asked their page over it. [app] stays as it is under it, with what was typed: covered
 * as under the app lock ([AppLockMainWindowCover]), so no tap and no screen reader reaches it, and whatever opens by itself (an
 * answer's alert) waits. The page is in a window of its own, over any sheet or question that is open too; that window has the
 * keyboard and Back, and neither does anything there. The app lock ([lockCovering]) stands over it all: the page waits for the unlock.
 */
@Composable
internal fun AppUnderTheRulesPage(engine: EngineState, lockCovering: Boolean, onRetry: () -> Unit, app: @Composable () -> Unit) {
    val away = engine !is EngineState.Ready
    CompositionLocalProvider(LocalAppLockCovering provides (lockCovering || away), LocalRulesAway provides away) {
        AppLockMainWindowCover(lockCovering || away, app)
    }
    if (away && !lockCovering) OverTheApp { RulesPage(engine, onRetry) }
}

/**
 * "Update required" while [update] is: over every page, sheet and question of the app, signed in or out, in the same window (known
 * issue #1825), and Back does nothing there. It waits while the app lock or the rules' page covers the app ([LocalAppLockCovering]),
 * so none of the three ever puts itself over another.
 */
@Composable
internal fun UpdateOverTheApp(update: ForcedUpdate?) {
    if (update == null || LocalAppLockCovering.current) return
    OverTheApp {
        // As the app's own window has its pages: the phone's camera and Android's three buttons stand beside them.
        Box(Modifier.fillMaxSize().background(PPInk.Page).clearOfTheSides()) { ForcedUpdateScreen(update.words) }
    }
}

@Composable
private fun OverTheApp(page: @Composable () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(keyboard) { keyboard?.hide() }
    val inFront = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    var addedAgain by remember { mutableIntStateOf(0) }
    key(addedAgain) {
        WholePageDialog(onDismissRequest = {}, dismissOnBackPress = false, dismissOnClickOutside = false) {
            // Not everything that opens by itself knows to wait, and a turned phone opens its sheets again.
            StayOnTop(watching = inFront, ownWindows = 0, onCovered = { addedAgain++ })
            page()
        }
    }
}
