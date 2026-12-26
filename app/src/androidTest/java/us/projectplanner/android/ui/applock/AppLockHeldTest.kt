package us.projectplanner.android.ui.applock

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.SessionRepository.SwitchCheck
import us.projectplanner.android.ui.SignedInApp
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.notifications.InboxTarget
import us.projectplanner.android.ui.push.PushRoute
import us.projectplanner.android.ui.push.PushTapInbox
import us.projectplanner.android.ui.push.PushTapRouting
import us.projectplanner.android.ui.switchorg.UnreadSwitchRefusal
import us.projectplanner.android.ui.switchorg.UnreadSwitchRefusalViewModel

/**
 * Nothing of the signed-in app is drawn before the first unlock ([HeldUntilFirstUnlock]): Android opens the pages again as
 * they were left, and a sheet that comes back by itself would sit above the lock. What was kept is there after the unlock.
 */
@RunWith(AndroidJUnit4::class)
class AppLockHeldTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val covering = mutableStateOf(true)

    /** The signed-in app as `AppRoot` puts it under the lock. */
    @Composable
    private fun UnderTheLock(app: @Composable () -> Unit) {
        CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
            AppLockMainWindowCover(covering.value) { HeldUntilFirstUnlock(content = app) }
        }
    }

    private fun cover(on: Boolean) {
        rule.runOnIdle { covering.value = on }
        rule.waitForIdle()
    }

    /** A page with a question a tap opens, kept as every page keeps its own. */
    @Composable
    private fun PageWithAQuestion() {
        var asking by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { asking = true }, modifier = Modifier.testTag("page.ask")) { Text("Ask") }
        if (asking) AlertDialog(
            onDismissRequest = { asking = false },
            confirmButton = { TextButton(onClick = { asking = false }) { Text("OK") } },
            text = { Text("£410.00") },
            modifier = Modifier.testTag("page.question"),
        )
    }

    @Test fun nothingIsDrawnBeforeTheFirstUnlock() {
        var drawn = 0
        rule.setContent { UnderTheLock { drawn++; Text("Home", modifier = Modifier.testTag("page.home")) } }
        rule.waitForIdle()
        assertEquals("drawn under the lock", 0, drawn)
        cover(false)
        rule.onNodeWithTag("page.home").assertIsDisplayed()
    }

    /** Opened again by Android, then the phone turned while still locked: the question waits both times. */
    @Test fun aQuestionLeftOpenComesBackAfterTheUnlockNotAboveTheLock() {
        covering.value = false
        val tester = StateRestorationTester(rule)
        tester.setContent { UnderTheLock { PageWithAQuestion() } }
        rule.onNodeWithTag("page.ask").performClick()
        rule.onNodeWithTag("page.question").assertIsDisplayed()
        cover(true)
        repeat(2) { time ->
            tester.emulateSavedInstanceStateRestore()
            rule.waitForIdle()
            assertEquals("windows over the page, time ${time + 1}", 0, dialogs())
            rule.onNodeWithTag("page.question").assertDoesNotExist()
        }
        cover(false)
        rule.onNodeWithTag("page.question").assertIsDisplayed()
    }

    /** A lock after half an hour away: the page stays as it was under it. */
    @Test fun aLaterLockLeavesThePageAsItIs() {
        covering.value = false
        var closed = 0
        rule.setContent { UnderTheLock { DisposableEffect(Unit) { onDispose { closed++ } }; Text("Home", modifier = Modifier.testTag("page.home")) } }
        cover(true)
        cover(false)
        assertEquals("the page was closed", 0, closed)
        rule.onNodeWithTag("page.home").assertIsDisplayed()
    }

    /** Known issue #1191: a company that did not open, for somebody who had left the page they chose it on: said over the app's own frame, once it is unlocked. */
    @Test fun aCompanyThatDidNotOpenIsSaidOverWhateverIsOpen() {
        val unread = UnreadSwitchRefusal().apply { say("u1", SwitchCheck.Refused("This company is locked.")) }
        val refusals = UnreadSwitchRefusalViewModel(unread)
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                SignedInApp("u1", lockIsTheirs = true, signingOut = false, refusals) { Text("Home", modifier = Modifier.testTag("page.home")) }
            }
        }
        rule.onNodeWithTag("pushTap.notOpened").assertDoesNotExist()
        cover(false)
        rule.onNodeWithTag("page.home").assertExists()
        rule.onNodeWithTag("pushTap.notOpened").assertIsDisplayed()
        rule.onNodeWithTag("projectPlannerRoot.ok").performClick()
        rule.onNodeWithTag("pushTap.notOpened").assertDoesNotExist()
    }

    /** "Sign out" on the lock: the lock lets go before the session has ended, and what was under it is not shown. */
    @Test fun signingOutFromTheLockShowsNoPage() {
        val lockIsTheirs = mutableStateOf(true)
        var drawn = 0
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                HeldUntilFirstUnlock(lockIsTheirs.value, signingOut = { Text("Opening", modifier = Modifier.testTag("opening")) }) { drawn++; Text("Home") }
            }
        }
        rule.runOnIdle { lockIsTheirs.value = false; covering.value = false }
        rule.onNodeWithTag("opening").assertIsDisplayed()
        assertEquals("a page was drawn", 0, drawn)
    }

    /** A form kept behind the camera, with the app closed there and locked when it opens again (known issue 810). */
    @Test fun aFormKeptBehindTheCameraIsGivenBackAfterTheUnlock() {
        covering.value = false
        var form: String? = "typed"
        val given = mutableListOf<String>()
        val tester = StateRestorationTester(rule)
        tester.setContent {
            UnderTheLock {
                DisposableEffect(Unit) { onDispose { form = null } }
                KeepFilledForm(now = { form }, reopen = { form = it; given += it })
            }
        }
        rule.waitForIdle()
        cover(true)
        repeat(2) {
            tester.emulateSavedInstanceStateRestore()
            rule.waitForIdle()
        }
        assertEquals("given back under the lock", emptyList<String>(), given)
        cover(false)
        assertEquals(listOf("typed"), given)
        assertEquals("typed", form)
    }

    /** A tapped notification opened the app: it waits in the inbox and goes where it should once the app is unlocked. */
    @Test fun aTappedNotificationIsFollowedAfterTheUnlock() {
        val inbox = PushTapInbox()
        rule.runOnUiThread { inbox.offer(Bundle().apply { putString("warningId", "w1") }) }
        val tabs = mutableListOf<String>()
        rule.setContent {
            UnderTheLock {
                PageHost(
                    selectTab = { tabs += it },
                    tabs = { Text("Tabs", modifier = Modifier.testTag("tabs")) },
                    page = { page -> Column { Text("Page ${page.route} ${page.args}", modifier = Modifier.testTag("page.${page.route}")) } },
                    always = {
                        PushTapRouting("session-1", routes = {
                            inbox.taps.filterNotNull().map { raw ->
                                inbox.taken(raw)
                                PushRoute(InboxTarget.Open(Routes.WARNINGS, mapOf("id" to raw.getValue("warningId"))))
                            }
                        })
                    },
                )
            }
        }
        rule.waitForIdle()
        assertNotNull("the tap was lost under the lock", inbox.taps.value)
        assertEquals(emptyList<String>(), tabs)
        cover(false)
        assertEquals(listOf("Home"), tabs)
        rule.onNodeWithTag("page.${Routes.WARNINGS}").assertIsDisplayed()
        assertNull(inbox.taps.value)
    }

    private fun dialogs(): Int = rule.runOnIdle { windowsOver(rule.activity.window.decorView) }
}
