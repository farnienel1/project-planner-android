package us.projectplanner.android.ui.applock

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile

/**
 * True while the app lock's screen or privacy cover is over the app ([AppLockOverlay.Locked] or [AppLockOverlay.Privacy]), and
 * while "Couldn't load the rules — try again" is (`AppUnderTheRulesPage`), which lies over the open app in the same way.
 *
 * iOS draws the lock in its own window at alert + 1, so nothing the app opens can sit above it. Android stacks windows
 * in the order they are added, so a dialog or sheet window added after the lock's would be drawn over the lock screen.
 * So every dialog or sheet that can open by itself (a notification tap, a sync result, a save's answer) checks this
 * and waits while it is true: its state stays where it is, and it opens once the app is unlocked.
 *
 * Two more things keep the rest under the lock. A dialog a tap opened comes back by itself when Android makes the screen
 * again (the app was closed behind the camera, the phone was turned), so nothing of the signed-in app is drawn before the
 * first unlock ([HeldUntilFirstUnlock]). And the lock's window is added again whenever it locks, and when a window of the
 * app went up over it all the same ([AppLockWindow]).
 */
val LocalAppLockCovering = compositionLocalOf { false }

/**
 * Hands [ready] (a file for the phone's share sheet or another of its apps, or a link for its browser) to [share], once the
 * app lock is not over the app: each is a screen of the phone's own, so it would open over the lock ([LocalAppLockCovering]).
 * Until then [ready] stays where it is, and [share] takes it away there, so the next unlock shares nothing again. Locked while
 * [share] still draws the file: it stops, and starts again after the unlock.
 */
@Composable
fun <T : Any> ShareOnceUnlocked(ready: T?, share: suspend (T) -> Unit) {
    val covering = LocalAppLockCovering.current
    LaunchedEffect(ready, covering) { if (ready != null && !covering) share(ready) }
}

/**
 * The app's own window while [covering], and the file viewer's, which is a window over it: an opaque sheet in the lock's
 * own page colour over [content] that takes every touch and hides it from accessibility, so the app never shows through,
 * whatever the timing of the lock's own window (it is replaced by a new one each time the overlay changes, and for a frame
 * neither may be drawn). [content] stays composed, so nothing on screen loses its state.
 */
@Composable
fun AppLockMainWindowCover(covering: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (covering) Modifier.clearAndSetSemantics {} else Modifier)) { content() }
        if (covering) {
            DarkStatusBarIconsWhile(true)
            Box(
                Modifier.fillMaxSize().background(RevampColors.Canvas)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                    .clearAndSetSemantics { testTag = "appLock.mainWindowCover" },
            )
        }
    }
}

/**
 * [content] (the signed-in app and its gates) is not drawn at all until the lock is off once: a page opened again by
 * Android would open its sheet or question above the lock's window. What the pages kept (an open sheet, a form behind the
 * camera, a picked file, a tapped notification) stays kept and is taken up after the unlock. Once drawn it stays drawn
 * under a later lock, so nothing on screen is lost. Plain [remember]: a screen made again (the phone turned while locked)
 * waits again.
 *
 * [lockIsTheirs]: the lock is watching for the person signed in ([AppLockState.uid]). It lets go as they sign out, before
 * the session has ended: [signingOut] is drawn for that moment, so "Sign out" on the lock never shows what was under it.
 */
@Composable
fun HeldUntilFirstUnlock(lockIsTheirs: Boolean = true, signingOut: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    if (!lockIsTheirs) {
        signingOut()
        return
    }
    // The window is covered meanwhile ([AppLockMainWindowCover]), so there is nothing to draw in its place.
    if (!shown && LocalAppLockCovering.current) return
    SideEffect { shown = true }
    content()
}
