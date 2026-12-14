package us.projectplanner.android.ui.dates

import android.app.Dialog
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * The phone's Back and real taps for a test's dialog window. Device only, no rule.
 *
 * Back goes to the open dialog's own `OnBackPressedDispatcher` (Compose's dialog is a `ComponentDialog`; the system's
 * Back reaches the same dispatcher), not the activity's (`pressBack` in `SystemBack.kt` says why that one can't reach
 * a dialog). Taps are injected into the phone's input as a finger would make them (down, then up), at a point of the
 * dialog's window, so they go wherever the phone would send them.
 */

/** The root view of the one open dialog window (its Back owner is a `Dialog`; the activity's is the activity). */
private fun ComposeTestRule.dialogRoot(): View {
    var roots: List<View> = emptyList()
    runOnUiThread {
        roots = WindowInspector.getGlobalWindowViews().filter { it.isAttachedToWindow && it.findViewTreeOnBackPressedDispatcherOwner() is Dialog }
    }
    assertEquals("open dialog windows", 1, roots.size)
    return roots.single()
}

/** The phone's Back, sent to the open dialog. */
fun ComposeTestRule.pressBackInDialog() {
    waitForIdle()
    val root = dialogRoot()
    runOnUiThread { root.findViewTreeOnBackPressedDispatcherOwner()!!.onBackPressedDispatcher.onBackPressed() }
    waitForIdle()
}

/** A finger's tap at ([x], [y]) px of the open dialog's window. */
private fun ComposeTestRule.tapInDialogWindow(x: Float, y: Float) {
    waitForIdle()
    val root = dialogRoot()
    val origin = IntArray(2)
    runOnUiThread { root.getLocationOnScreen(origin) }
    val screenX = origin[0] + x
    val screenY = origin[1] + y
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    val down = SystemClock.uptimeMillis()
    listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 50).forEach { (action, time) ->
        val event = MotionEvent.obtain(down, time, action, screenX, screenY, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        assertTrue("the tap at ($screenX, $screenY) was not delivered", automation.injectInputEvent(event, true))
        event.recycle()
    }
    waitForIdle()
}

/**
 * A tap 8 dp to the left of the node tagged [tag] (a calendar as wide as its card), halfway down it: beside the card,
 * in the margin the card leaves on the phone.
 */
fun ComposeTestRule.tapBesideDialogCard(tag: String) {
    val node = onNodeWithTag(tag).fetchSemanticsNode()
    val bounds = node.boundsInWindow
    val gap = 8f * node.layoutInfo.density.density
    assertTrue("no room beside the card: it starts at ${bounds.left} px", bounds.left - gap > 0f)
    tapInDialogWindow(bounds.left - gap, bounds.center.y)
}

/** A tap on the card where nothing can be pressed: 4 dp into the top of the node tagged [tag], halfway across. */
fun ComposeTestRule.tapOnDialogCard(tag: String) {
    val node = onNodeWithTag(tag).fetchSemanticsNode()
    val bounds = node.boundsInWindow
    tapInDialogWindow(bounds.center.x, bounds.top + 4f * node.layoutInfo.density.density)
}
