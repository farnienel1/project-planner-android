package us.projectplanner.android.ui.push

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.applock.LocalAppLockCovering

/**
 * When the app shows the phone's notification prompt (iOS `ensureSystemNotificationAuthorizationIfNeeded`): once per
 * phone, never when already allowed, never under the app lock. The prompt itself is the system's, with no words of
 * ours, so it is not opened here: [NotificationPermissionPrompt]'s `request` is counted instead.
 */
@RunWith(AndroidJUnit4::class)
class NotificationPermissionPromptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs get() = context.getSharedPreferences(PROMPT_PREFS, Context.MODE_PRIVATE)

    private var asked = 0

    @Before fun forgetThePrompt() {
        prefs.edit().remove(PROMPT_ASKED).remove(PROMPT_PUT_AWAY).commit()
    }

    @After fun forgetThePromptAgain() {
        prefs.edit().remove(PROMPT_ASKED).remove(PROMPT_PUT_AWAY).commit()
    }

    @Test fun neverAskedAndNotAllowedItAsksOnceAndRemembersIt() {
        rule.setContent { NotificationPermissionPrompt(granted = { false }, request = { asked++ }) }
        rule.waitForIdle()
        assertEquals(1, asked)
        assertTrue(notificationPromptAsked(context))
    }

    @Test fun aRecompositionDoesNotAskTwice() {
        val tick = mutableIntStateOf(0)
        rule.setContent {
            tick.intValue
            NotificationPermissionPrompt(granted = { false }, request = { asked++ })
        }
        rule.waitForIdle()
        rule.runOnIdle { tick.intValue++ }
        rule.waitForIdle()
        assertEquals(1, asked)
    }

    @Test fun onceAskedItNeverAsksAgain() {
        prefs.edit().putBoolean(PROMPT_ASKED, true).commit()
        rule.setContent { NotificationPermissionPrompt(granted = { false }, request = { asked++ }) }
        rule.waitForIdle()
        assertEquals(0, asked)
    }

    /** Fails without the fix: Back on the phone's prompt, and this phone was never asked again. */
    @Test fun putAwayWithoutAnAnswerItAsksOnceMoreTheNextTime() {
        val opening = mutableIntStateOf(1)
        rule.setContent { key(opening.intValue) { NotificationPermissionPrompt(granted = { false }, request = { asked++ }) } }
        fun openedAgain(): Int {
            rule.runOnIdle { opening.intValue++ }
            return rule.runOnIdle { asked }
        }
        rule.waitForIdle()
        notificationPromptClosed(context, granted = false, refused = false)
        assertEquals("put away", 2, openedAgain())
        assertEquals("still open, or its answer not back yet", 2, openedAgain())
        notificationPromptClosed(context, granted = false, refused = true)
        assertEquals("\"Don't allow\"", 2, openedAgain())
    }

    @Test fun alreadyAllowedItDoesNotAskOrRecordAnAsk() {
        rule.setContent { NotificationPermissionPrompt(granted = { true }, request = { asked++ }) }
        rule.waitForIdle()
        assertEquals(0, asked)
        assertFalse(notificationPromptAsked(context))
    }

    @Test fun underTheAppLockItWaitsThenAsksOnceUnlocked() {
        val covering = mutableStateOf(true)
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                NotificationPermissionPrompt(granted = { false }, request = { asked++ })
            }
        }
        rule.waitForIdle()
        assertEquals(0, asked)
        assertFalse(notificationPromptAsked(context))
        rule.runOnIdle { covering.value = false }
        rule.waitForIdle()
        assertEquals(1, asked)
    }

    /**
     * Fails without the fix: the phone's prompt pauses the app, the app lock's privacy cover goes up and comes down around it,
     * and the prompt just put away with Back was there again, each time.
     */
    @Test fun withTheAppLockOnAPromptPutAwayDoesNotComeStraightBack() {
        val covering = mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                NotificationPermissionPrompt(granted = { false }, request = { asked++ })
            }
        }
        rule.waitForIdle()
        assertEquals(1, asked)
        repeat(2) {
            rule.runOnIdle { covering.value = true }
            rule.runOnIdle { notificationPromptClosed(context, granted = false, refused = false) }
            rule.runOnIdle { covering.value = false }
            rule.waitForIdle()
            assertEquals(1, asked)
        }
    }

    /** Fails without the fix: allowed in the phone's settings after Back, then turned off there, and the app asked again. */
    @Test fun allowedSinceAndTurnedOffLaterItDoesNotAskAgain() {
        prefs.edit().putBoolean(PROMPT_ASKED, true).putBoolean(PROMPT_PUT_AWAY, true).commit()
        val opening = mutableIntStateOf(1)
        var allowed = true
        rule.setContent { key(opening.intValue) { NotificationPermissionPrompt(granted = { allowed }, request = { asked++ }) } }
        rule.waitForIdle()
        rule.runOnIdle {
            allowed = false
            opening.intValue++
        }
        rule.waitForIdle()
        assertEquals(0, asked)
    }
}
