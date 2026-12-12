package us.projectplanner.android.ui.push

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
    private val prefs get() = context.getSharedPreferences("push", Context.MODE_PRIVATE)

    private var asked = 0

    @Before fun forgetThePrompt() {
        prefs.edit().remove("notificationPromptAsked").commit()
    }

    @After fun forgetThePromptAgain() {
        prefs.edit().remove("notificationPromptAsked").commit()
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
        prefs.edit().putBoolean("notificationPromptAsked", true).commit()
        rule.setContent { NotificationPermissionPrompt(granted = { false }, request = { asked++ }) }
        rule.waitForIdle()
        assertEquals(0, asked)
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
}
