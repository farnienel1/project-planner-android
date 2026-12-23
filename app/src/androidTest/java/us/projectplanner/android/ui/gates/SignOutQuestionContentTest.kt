package us.projectplanner.android.ui.gates

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.offline.LocalSignOutQueue
import us.projectplanner.android.ui.offline.SignOutQueue
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The sign-out question (parity A7) against iOS `SignOutConfirmation.swift`, with the real rulebook's words: "Finishing
 * sync…" and being asked again, Cancel, and the phone conditions. The counts' words are in `ReleaseReadinessScreensTest`,
 * Sync now / Sign out anyway and an engine with no answer in `OfflineSyncScreensTest`.
 */
@RunWith(AndroidJUnit4::class)
class SignOutQuestionContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** A queue whose Sync now shows "Finishing sync…" until the test ends it. */
    private class Queue(count: Int) : SignOutQueue {
        override val waiting = MutableStateFlow(count)
        override val finishing = MutableStateFlow(false)
        override val askAgain = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        override fun syncNow() { finishing.value = true }
        override fun signOutAnyway() { finishing.value = true }
    }

    private var signOuts = 0

    @Composable
    private fun Question(queue: SignOutQueue) {
        var asking by remember { mutableStateOf(true) }
        CompositionLocalProvider(LocalSignOutQueue provides queue) {
            SignOutQuestion("settings", asking, onAskingChange = { asking = it }, onSignOut = { signOuts++ })
        }
    }

    /** iOS: the screen is covered while it syncs; with changes left the alert opens again with the new count. */
    @Test fun syncNowShowsFinishingSyncThenAsksAgainWithTheNewCount() {
        val queue = Queue(count = 2)
        rule.setContent { Question(queue) }
        rule.waitForSignOutQuestion("settings")
        rule.onNodeWithTag("settings.syncNow").performClick()
        rule.waitForText("Finishing sync…")
        rule.onNodeWithTag("settings.finishingSync").assertIsDisplayed()
        rule.onNodeWithTag("settings.signOutQuestion").assertDoesNotExist()

        rule.runOnIdle {
            queue.waiting.value = 1
            assertTrue(queue.askAgain.tryEmit(Unit))
            queue.finishing.value = false
        }
        rule.waitForText("You have 1 change waiting to sync. Signing out will discard it.")
        rule.onNodeWithTag("settings.finishingSync").assertDoesNotExist()
        rule.onNodeWithTag("settings.syncNow").assertIsDisplayed()
        assertEquals(0, signOuts)
    }

    @Test fun cancelKeepsThePersonSignedIn() {
        rule.setContent { Question(Queue(count = 0)) }
        rule.waitForSignOutQuestion("settings")
        rule.onNodeWithText("Are you sure you want to sign out?").assertIsDisplayed()
        rule.onNodeWithTag("settings.cancel").performClick()
        rule.onNodeWithTag("settings.signOutQuestion").assertDoesNotExist()
        assertEquals(0, signOuts)
    }

    @Test fun nothingWaitingUnderEachCondition() {
        rule.showUnderEachCondition(content = { Question(Queue(count = 0)) }) {
            rule.waitForSignOutQuestion("settings")
            rule.assertTextsNotCut("settings.signOutQuestion")
            rule.onNodeWithTag("settings.cancel").assertUsable()
            rule.onNodeWithTag("settings.signOutConfirm").assertUsable()
        }
    }

    @Test fun changesWaitingAndFinishingUnderEachCondition() {
        val queue = Queue(count = 12)
        rule.showUnderEachCondition(content = { Question(queue) }) {
            rule.waitForSignOutQuestion("settings")
            rule.assertTextsNotCut("settings.signOutQuestion")
            rule.onNodeWithTag("settings.cancel").assertUsable()
            rule.onNodeWithTag("settings.signOutAnyway").assertUsable()
            rule.onNodeWithTag("settings.syncNow").assertUsable().performClick()
            rule.waitForText("Finishing sync…")
            rule.assertTextsNotCut("settings.finishingSync")
            rule.runOnIdle { queue.finishing.value = false }
        }
    }
}
