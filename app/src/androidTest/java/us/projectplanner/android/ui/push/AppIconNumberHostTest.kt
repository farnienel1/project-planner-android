package us.projectplanner.android.ui.push

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The app-icon number's host on screen (iOS `NotificationService.setUnreadCount` and its foreground / background
 * observers), with no Hilt, Firebase or system UI: [AppIconNumber] is the real one, the rulebook's answers
 * (`unreadNotificationBadgeCount`, `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND`) are stand-ins, and the app's comings
 * and goings are a lifecycle the test drives. What it checks is the number the next notification would carry.
 * The host draws nothing, so there is nothing for TalkBack or large text here.
 */
@RunWith(AndroidJUnit4::class)
class AppIconNumberHostTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var cancelled = 0
    private val number = AppIconNumber(PostedNotifications { cancelled++ })
    private val unread = MutableStateFlow<Int?>(null)

    /** A lifecycle the test moves (created, so the app starts in the background). */
    private val app = object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.CREATED }
        override val lifecycle: Lifecycle get() = registry
    }

    private var shown by mutableStateOf(true)
    private var session by mutableStateOf("alice|org1")

    private fun show(clears: Boolean? = false) {
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides app) {
                if (shown) AppIconNumberHost(key = session, sessionKey = session, number = number, clearsOnForeground = { clears }, unread = { unread })
            }
        }
        rule.waitForIdle()
    }

    private fun moveTo(state: Lifecycle.State) {
        rule.runOnIdle { app.registry.currentState = state }
        rule.waitForIdle()
    }

    @Test fun theNumberIsTheRulebooksUnreadCountOnceItAnswers() {
        show()
        assertNull("no answer yet: no number", number.numberForPost())
        unread.value = 3
        rule.waitForIdle()
        assertEquals(3, number.numberForPost())
        unread.value = 0
        rule.waitForIdle()
        assertNull("a count of 0 is left unset", number.numberForPost())
    }

    @Test fun withNoAnswerForTheForegroundSwitchThereIsNoNumber() {
        show(clears = null)
        unread.value = 3
        rule.waitForIdle()
        assertNull(number.numberForPost())
    }

    /** `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND` true: no number while the app is in front, back when it leaves. */
    @Test fun aSwitchThatClearsInFrontFollowsTheAppComingAndGoing() {
        show(clears = true)
        unread.value = 4
        rule.waitForIdle()
        assertEquals(4, number.numberForPost())
        moveTo(Lifecycle.State.STARTED)
        assertNull(number.numberForPost())
        moveTo(Lifecycle.State.CREATED)
        assertEquals(4, number.numberForPost())
    }

    /** False today: the app in front changes nothing (the icon is the unread count, always). */
    @Test fun aSwitchThatDoesNotClearKeepsTheNumberInFront() {
        show(clears = false)
        unread.value = 2
        moveTo(Lifecycle.State.RESUMED)
        assertEquals(2, number.numberForPost())
    }

    /** The host leaving the screen (a switch, a gate, sign-out) takes its count with it. */
    @Test fun theCountGoesWhenTheHostLeaves() {
        show()
        unread.value = 5
        rule.waitForIdle()
        assertEquals(5, number.numberForPost())
        shown = false
        rule.waitForIdle()
        assertNull(number.numberForPost())
        assertEquals("leaving never removes posted notifications", 0, cancelled)
    }

    /** Another session (a switch of company) starts afresh: the previous company's count is never shown for it. */
    @Test fun aNewSessionDropsTheOldCountUntilItsOwnAnswers() {
        show()
        unread.value = 5
        rule.waitForIdle()
        assertEquals(5, number.numberForPost())
        rule.runOnIdle {
            unread.value = null
            session = "alice|org2"
        }
        rule.waitForIdle()
        assertNull(number.numberForPost())
        unread.value = 1
        rule.waitForIdle()
        assertEquals(1, number.numberForPost())
    }
}
