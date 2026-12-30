package us.projectplanner.android.ui

import android.view.WindowManager
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertTrue

/**
 * The phone's Back, handed to the activity's `OnBackPressedDispatcher`: where every `BackHandler` in the app
 * (`PageHost`, `MainTabs`, `UnsavedLeaveGuard`, …) is registered, and where the system's Back ends up too (targetSdk 37
 * on API 36: the back callback `ComponentActivity` registers forwards to this dispatcher).
 *
 * Not `Espresso.pressBack()`: that first waits up to 10 s for the activity's window to have window focus, and on the
 * CI emulator some runs never give it focus (known issue #134), so it failed with `RootViewWithoutFocusException`
 * while every Compose step around it passed. This needs no focus. It checks that an app handler is listening, so
 * Back can't quietly fall through to closing the activity.
 *
 * Back sent through the activity's dispatcher doesn't reach a dialog window (e.g. the More sheet's `ModalBottomSheet`,
 * `MainTabs.kt:444`, or `DiscardDraftsAlert`): a test that presses Back with a dialog open must not use this helper.
 */
fun AndroidComposeTestRule<*, *>.pressBack() {
    // As Espresso did: let the screen settle first, so a BackHandler a tap just enabled is registered.
    waitForIdle()
    runOnUiThread {
        val back = activity.onBackPressedDispatcher
        assertTrue("No BackHandler is listening, so Back would close the activity", back.hasEnabledCallbacks())
        back.onBackPressed()
    }
    waitForIdle()
}

/**
 * Hides the on-screen keyboard through the window's insets controller (what `Espresso.closeSoftKeyboard()` did, but
 * without waiting for window focus; known issue #134). Nothing happens when no keyboard is up.
 */
fun AndroidComposeTestRule<*, *>.hideKeyboard() {
    waitForIdle()
    runOnUiThread {
        val window = activity.window
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
    }
    waitForIdle()
}

/**
 * No on-screen keyboard in this test: the window asks for none (`FLAG_ALT_FOCUSABLE_IM`), while typing works as before.
 * For a page that makes room for the keyboard (`imePadding`): it slides in and out while the test goes on, so a tap could
 * land beside its button (seen on GitHub, 24 Dec 2026). `SignInContentTest` and `KeyboardRoomTest` check the page with one.
 * Not enough where something is typed: one still opened half a second later on GitHub (30 Dec 2026), and the tap was lost. Such a
 * test opens its page with [setContentWithoutKeyboard].
 */
fun AndroidComposeTestRule<*, *>.keepKeyboardDown() {
    runOnUiThread { activity.window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM) }
}
