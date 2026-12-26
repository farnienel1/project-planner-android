package us.projectplanner.android.ui.site

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import us.projectplanner.android.ui.feedback.AndroidHaptics

/** What plays a tick ([AndroidHaptics.TAP] or [AndroidHaptics.SELECT]); null: the phone, through the page's own view. Tests put theirs here. */
internal val LocalHsTick = staticCompositionLocalOf<((Int) -> Unit)?> { null }

/** iOS `HSHaptic.tap()` on a Health & Safety button: a small tick, then what the button does. */
@Composable
internal fun hsTap(onClick: () -> Unit): () -> Unit = ticking(AndroidHaptics.TAP, onClick)

/** iOS `HSHaptic.select()`: the lighter tick of a tab, a chip, a person or a tick box. */
@Composable
internal fun hsSelect(onClick: () -> Unit): () -> Unit = ticking(AndroidHaptics.SELECT, onClick)

/**
 * The phone's own "Touch feedback" setting decides whether it is felt, as iOS's "System Haptics" does; like the iPhone's
 * ticks it is not under the app's Haptics switch, which is for what a save came to.
 */
@Composable
private fun ticking(kind: Int, onClick: () -> Unit): () -> Unit {
    val view = LocalView.current
    val own = LocalHsTick.current
    return {
        if (own != null) own(kind) else view.performHapticFeedback(kind)
        onClick()
    }
}
