package us.projectplanner.android.ui.applock

import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The lock's window goes back on top when another window of the app opens over it: a save sent before the lock can answer
 * after it, and not every alert in the app knows about the lock ([LocalAppLockCovering]).
 */
@RunWith(AndroidJUnit4::class)
class AppLockWindowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val state = mutableStateOf(AppLockState(uid = "alice", enabled = true, locked = true, biometry = Biometry.Fingerprint))
    private val answered = mutableStateOf(false)
    private var asked = 0

    private fun show() {
        rule.setContent {
            if (answered.value) AlertDialog(onDismissRequest = {}, confirmButton = {}, text = { Text("£410.00") }, modifier = Modifier.testTag("late.alert"))
            AppLockWindow(state.value, onUnlock = { asked++ }, onSignOut = {})
        }
        rule.waitForIdle()
    }

    /** The app's windows drawn over the one that holds [tag]. */
    private fun over(tag: String): Int {
        val root: RootForTest = rule.onNodeWithTag(tag).fetchSemanticsNode().root!!
        return rule.runOnIdle { windowsOver((root as ViewRootForTest).view) }
    }

    private fun answer() {
        rule.runOnIdle { answered.value = true }
        rule.waitForIdle()
        rule.onNodeWithTag("late.alert").assertExists()
    }

    @Test fun aLateAnswersAlertGoesUnderTheLock() {
        show()
        answer()
        rule.waitUntil(10_000) { over("appLock.title") == 0 }
        assertEquals("the phone is asked once for one lock", 1, asked)
        // The alert is still there, for after the unlock.
        rule.runOnIdle { state.value = state.value.copy(locked = false) }
        rule.waitForIdle()
        rule.onNodeWithTag("appLock.title").assertDoesNotExist()
        rule.onNodeWithTag("late.alert").assertIsDisplayed()
    }

    /** The lock's own question sits over it and stays: it is not mistaken for the app's. */
    @Test fun theSignOutQuestionStaysOverTheLock() {
        show()
        rule.onNodeWithTag("appLock.signOut").performClick()
        rule.onNodeWithTag("appLock.signOutQuestion").assertIsDisplayed()
        val windows = rule.runOnIdle { WindowInspector.getGlobalWindowViews().toList() }
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals("no window was replaced", windows, rule.runOnIdle { WindowInspector.getGlobalWindowViews().toList() })
        // An alert over the question: both go back over it, the question still open.
        answer()
        rule.waitUntil(10_000) { over("appLock.signOutQuestion") == 0 }
        assertEquals(1, over("appLock.title"))
        assertEquals(1, asked)
    }

    /** The app locked behind a sign-out that still waits for a signal: a fingerprint asked for now would open nothing. */
    @Test fun whileSigningOutThePhoneIsNotAsked() {
        rule.setContent { AppLockWindow(state.value, onUnlock = { asked++ }, onSignOut = {}, signingOut = true) }
        rule.onNodeWithTag("appLock.signingOut").assertIsDisplayed()
        rule.runOnIdle { assertEquals(0, asked) }
    }

    /** While the phone asks, its own prompt has the focus; a new window of ours could end it. */
    @Test fun nothingIsReplacedWhileThePhoneAsks() {
        state.value = state.value.copy(authenticating = true)
        show()
        answer()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(1, over("appLock.title"))
        rule.runOnIdle { state.value = state.value.copy(authenticating = false) }
        rule.waitUntil(10_000) { over("appLock.title") == 0 }
    }
}
