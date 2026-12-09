package us.projectplanner.android.ui.applock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/**
 * True while the app lock's screen or privacy cover is over the app ([AppLockOverlay.Locked] or [AppLockOverlay.Privacy]).
 *
 * iOS draws the lock in its own window at alert + 1, so nothing the app opens can sit above it. Android stacks windows
 * in the order they are added, so a dialog or sheet window added after the lock's would be drawn over the lock screen.
 * So every dialog or sheet that can open by itself (a notification tap, a sync result, a save's answer) waits while
 * this is true: [AppLockDeferred] leaves it out, its state stays where it is, and it opens once the app is unlocked.
 * Dialogs only a tap can open were already on screen before the lock, and the lock's window is added again on top
 * whenever it locks ([AppLockOverlayHost]).
 */
val LocalAppLockCovering = compositionLocalOf { false }

/** Shows [content] only while the app lock is not over the app (see [LocalAppLockCovering]); otherwise it waits. */
@Composable
fun AppLockDeferred(content: @Composable () -> Unit) {
    if (!LocalAppLockCovering.current) content()
}
