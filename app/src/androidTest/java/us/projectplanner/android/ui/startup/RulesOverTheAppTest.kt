package us.projectplanner.android.ui.startup

import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookStamp
import us.projectplanner.android.ui.applock.AppLockState
import us.projectplanner.android.ui.applock.AppLockWindow
import us.projectplanner.android.ui.applock.Biometry
import us.projectplanner.android.ui.applock.HeldUntilFirstUnlock
import us.projectplanner.android.ui.applock.windowsOver
import us.projectplanner.android.ui.components.AlertDialog
import us.projectplanner.android.ui.components.ModalBottomSheet
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.session.ForcedUpdate
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

/**
 * "Couldn't load the rules — try again" over the open app (known issue #1761): the page under it is the same one after Try
 * again, with what was typed, and nothing reaches it meanwhile.
 */
@RunWith(AndroidJUnit4::class)
class RulesOverTheAppTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ready = EngineState.Ready(RulebookStamp("1.0.0", "x"), 5)
    private val failed = EngineState.Failed("recovery failed")
    private val engine = mutableStateOf<EngineState>(ready)
    private val lock = mutableStateOf(AppLockState(uid = "alice", enabled = true, biometry = Biometry.Fingerprint))
    private val update = mutableStateOf<ForcedUpdate?>(null)
    private val sheet = mutableStateOf(false)
    private val question = mutableStateOf(false)
    private var retries = 0
    private var saved = 0
    private var backs = 0
    private var closed = 0
    private var keyboardClosed = 0

    private val keyboard = object : SoftwareKeyboardController {
        override fun show() = Unit
        override fun hide() {
            keyboardClosed++
        }
    }

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    /** A half-filled form, whose own part from the rules has no answer while they are away, as a page's. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Form() {
        var typed by rememberSaveable { mutableStateOf("") }
        BackHandler { backs++ }
        DisposableEffect(Unit) { onDispose { closed++ } }
        Column(Modifier.systemBarsPadding()) {
            TextField(typed, { typed = it }, Modifier.testTag("form.name"))
            Button(onClick = { saved++ }, modifier = Modifier.testTag("form.save")) { Text("Save") }
            if (LocalRulesAway.current) RulesUnavailableRow("form", onRetry = {})
        }
        // A save's answer that does not know to wait.
        if (sheet.value) ModalBottomSheet(onDismissRequest = { sheet.value = false }) { Text("Pick one", Modifier.testTag("form.sheet")) }
        if (question.value) AlertDialog(onDismissRequest = {}, confirmButton = {}, text = { Text("Not saved") }, modifier = Modifier.testTag("late.alert"))
    }

    @Composable
    private fun App() = ProjectPlannerTheme {
        CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
            AppUnderTheRulesPage(engine.value, lockCovering = lock.value.covering, onRetry = { retries++ }) {
                HeldUntilFirstUnlock { Form() }
                UpdateOverTheApp(update.value)
            }
            AppLockWindow(lock.value, onUnlock = {}, onSignOut = {})
        }
    }

    private fun now(state: EngineState) {
        rule.runOnIdle { engine.value = state }
        rule.waitForIdle()
    }

    private fun type() {
        rule.onNodeWithTag("form.name").performTextInput("Half a form")
        rule.onNodeWithTag("form.name").assertTextContains("Half a form")
    }

    private fun lock(on: Boolean) {
        rule.runOnIdle { lock.value = lock.value.copy(locked = on) }
        rule.waitForIdle()
    }

    /** The window that holds the [words]: the rules' page unless told otherwise. */
    private fun page(words: SemanticsNodeInteraction = rule.onNodeWithText(RULES)): View {
        val root: RootForTest = words.fetchSemanticsNode().root!!
        return (root as ViewRootForTest).view
    }

    private fun windowsOverThePage(words: SemanticsNodeInteraction = rule.onNodeWithText(RULES)): Int {
        val page = page(words)
        return rule.runOnIdle { windowsOver(page) }
    }

    private fun back(window: View) {
        rule.runOnUiThread { for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) window.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_BACK)) }
        rule.waitForIdle()
    }

    @Test fun whatWasTypedIsThereAfterTryAgainAndNothingReachesThePageMeanwhile() {
        rule.setContent { App() }
        type()
        val save = rule.onNodeWithTag("form.save").fetchSemanticsNode().boundsInRoot.center
        rule.onNodeWithTag("form.save").performClick()
        assertEquals("there it is", 1, saved)

        now(failed)
        // One such line: the page's own under it is not read out.
        rule.onNodeWithText(RULES).assertIsDisplayed()
        rule.onNodeWithTag("form.name").assertDoesNotExist()
        assertEquals("the keyboard is closed", 1, keyboardClosed)
        rule.onNodeWithTag("appLock.mainWindowCover").performTouchInput { click(save) }
        rule.waitForIdle()
        assertEquals("a tap reached the page", 1, saved)
        val window = page().rootView
        assertTrue("in the app's own window", window !== rule.activity.window.decorView)
        back(window)
        assertEquals("Back reached the page", 0, backs)
        rule.onNodeWithText(RULES).assertIsDisplayed()

        rule.onNodeWithText("Try again").performClick()
        assertEquals(1, retries)
        now(EngineState.Starting)
        rule.onNodeWithTag("starting").assertIsDisplayed()
        rule.onNodeWithTag("form.name").assertDoesNotExist()
        now(ready.copy(startupMillis = 7))
        rule.onNodeWithTag("form.name").assertIsDisplayed().assertTextContains("Half a form")
        rule.onNodeWithText(RULES).assertDoesNotExist()
        assertEquals("the page was closed", 0, closed)
        rule.onNodeWithTag("form.save").performClick()
        assertEquals("and works again", 2, saved)
    }

    /** A question that opens by itself while the page stands goes under it, and is there afterwards. */
    @Test fun aLateAnswersQuestionGoesUnderThePage() {
        rule.setContent { App() }
        type()
        now(failed)
        rule.runOnIdle { question.value = true }
        rule.waitForIdle()
        rule.waitUntil(10_000) { windowsOverThePage() == 0 }
        now(ready)
        rule.onNodeWithTag("late.alert").assertIsDisplayed()
        rule.runOnIdle { question.value = false }
        rule.onNodeWithTag("form.name").assertTextContains("Half a form")
    }

    /** The app's lock stands over it, whichever came first: the page waits for the unlock, and then says so again. */
    @Test fun theAppLockStandsOverIt() {
        rule.setContent { App() }
        type()
        now(failed)
        lock(true)
        val locked = rule.onNodeWithTag("appLock.title").assertIsDisplayed()
        rule.onNodeWithText(RULES).assertDoesNotExist()
        rule.onNodeWithTag("form.name").assertDoesNotExist()
        now(EngineState.Starting)
        now(failed)
        rule.onNodeWithText(RULES).assertDoesNotExist()
        assertEquals("nothing went up over the lock", 0, windowsOverThePage(locked))
        lock(false)
        rule.onNodeWithTag("appLock.title").assertDoesNotExist()
        rule.onNodeWithText(RULES).assertIsDisplayed()
        now(ready)
        rule.onNodeWithTag("form.name").assertTextContains("Half a form")
    }

    /**
     * Known issue #1825: an update required while a sheet is open. Before, its page went under the sheet, in the app's own window.
     * Now it is over it, Back does nothing there, and it waits for the lock and for the rules' page.
     */
    @Test fun theUpdatePageStandsOverAnOpenSheet() {
        rule.setContent { App() }
        rule.runOnIdle { sheet.value = true }
        rule.onNodeWithTag("form.sheet").assertIsDisplayed()
        rule.runOnIdle { update.value = ForcedUpdate(null) }
        val title = rule.onNodeWithTag("forcedUpdate.title").assertIsDisplayed()
        rule.waitUntil(10_000) { windowsOverThePage(title) == 0 }
        val (sheetIn, updateIn) = page(rule.onNodeWithTag("form.sheet")) to page(title)
        assertTrue("under the sheet", rule.runOnIdle { windowsOver(sheetIn) > windowsOver(updateIn) })
        back(page(title).rootView)
        title.assertIsDisplayed()
        assertTrue("Back closed the sheet under it", sheet.value)

        lock(true)
        rule.onNodeWithTag("appLock.title").assertIsDisplayed()
        title.assertDoesNotExist()
        lock(false)
        title.assertIsDisplayed()
        now(failed)
        rule.onNodeWithText(RULES).assertIsDisplayed()
        title.assertDoesNotExist()
        now(ready)
        title.assertIsDisplayed()
        rule.runOnIdle { update.value = null }
        title.assertDoesNotExist()
        rule.onNodeWithTag("form.sheet").assertIsDisplayed()
    }

    /** The phone turned while the page stands: the form comes back from what was kept. */
    @Test fun aTurnedPhoneKeepsWhatWasTyped() {
        val tester = StateRestorationTester(rule)
        tester.setContent { App() }
        type()
        now(failed)
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText(RULES).assertIsDisplayed()
        now(ready)
        rule.onNodeWithTag("form.name").assertTextContains("Half a form")
    }

    private companion object {
        const val RULES = "Couldn't load the rules — try again"
    }
}
