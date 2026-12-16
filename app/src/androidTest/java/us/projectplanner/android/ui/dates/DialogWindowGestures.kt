package us.projectplanner.android.ui.dates

import android.app.Dialog
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/**
 * The phone's Back and real taps for a test's dialog window. Device only, no rule.
 *
 * Back goes to the open dialog's own `OnBackPressedDispatcher` (Compose's dialog is a `ComponentDialog`; the system's
 * Back reaches the same dispatcher), not the activity's (`pressBack` in `SystemBack.kt` says why that one can't reach
 * a dialog). Taps are injected into the phone's input as a finger would make them (down, then up), at a point of the
 * dialog's window, so they go wherever the phone would send them.
 *
 * A real tap goes to the window on top, which is only the test's dialog when that window has the focus. On the CI
 * emulator a system "Application Not Responding" dialog (System UI's) sometimes sits on top and keeps the focus for the
 * rest of the run (known issue #134); every injected tap then went to it, the test's dialog saw none, and the outside-tap
 * tests failed with "expected [dismiss] but was []" (the tap on the card "passed" only because nothing happened). So a
 * tap first waits for the dialog's window to have the focus, and fails saying which window holds it if it never does.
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

/** The phone's focused window, as `dumpsys window` names it (`mCurrentFocus=…`), for a failure message. */
private fun focusedWindowOnThePhone(): String {
    val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys window")
    val text = ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
    return text.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("mCurrentFocus=") } ?: "unknown"
}

/** Waits until the open dialog's window has the focus, so a real tap reaches it and not a window above it. */
private fun ComposeTestRule.waitForDialogWindowFocus(root: View) {
    fun focused(): Boolean {
        var hasFocus = false
        runOnUiThread { hasFocus = root.hasWindowFocus() }
        return hasFocus
    }
    try {
        waitUntil(FOCUS_TIMEOUT_MS) { focused() }
    } catch (e: ComposeTimeoutException) {
        fail("the dialog's window never got the focus in $FOCUS_TIMEOUT_MS ms, so a tap would not reach it; the phone's focus: ${focusedWindowOnThePhone()}")
    }
}

private const val FOCUS_TIMEOUT_MS = 10_000L

/** A finger's tap at ([x], [y]) px of the open dialog's window, once that window has the focus. */
private fun ComposeTestRule.tapInDialogWindow(x: Float, y: Float) {
    waitForIdle()
    val root = dialogRoot()
    waitForDialogWindowFocus(root)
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
