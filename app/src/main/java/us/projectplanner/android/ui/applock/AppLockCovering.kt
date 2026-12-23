package us.projectplanner.android.ui.applock

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import us.projectplanner.android.ui.booking.RevampColors

/**
 * True while the app lock's screen or privacy cover is over the app ([AppLockOverlay.Locked] or [AppLockOverlay.Privacy]).
 *
 * iOS draws the lock in its own window at alert + 1, so nothing the app opens can sit above it. Android stacks windows
 * in the order they are added, so a dialog or sheet window added after the lock's would be drawn over the lock screen.
 * So every dialog or sheet that can open by itself (a notification tap, a sync result, a save's answer) checks this
 * and waits while it is true: its state stays where it is, and it opens once the app is unlocked. Dialogs only a tap
 * can open were already on screen before the lock, and the lock's window is added again on top whenever it locks
 * ([AppLockOverlayHost]).
 */
val LocalAppLockCovering = compositionLocalOf { false }

/**
 * The app's own window while [covering]: an opaque sheet in the lock's own page colour over [content] that takes every
 * touch and hides it from accessibility, so the app never shows through, whatever the timing of the lock's own window
 * (it is replaced by a new one each time the overlay changes, and for a frame neither may be drawn). [content] stays
 * composed, so nothing on screen loses its state.
 */
@Composable
fun AppLockMainWindowCover(covering: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (covering) Modifier.clearAndSetSemantics {} else Modifier)) { content() }
        if (covering) {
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
