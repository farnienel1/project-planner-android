package us.projectplanner.android.ui.nav

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.settings.UnsavedLeaveGuard
import us.projectplanner.android.ui.hideKeyboard
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.pressBack

/**
 * Known issue #48 on screen: a page whose "Unsaved changes" guard is dirty makes a tab switch ask "Discard unsaved
 * changes?" first (iOS `ContentView`'s alert, `SettingsUnsavedDrafts`); Keep editing stays, Discard goes on. A push
 * tap that opens a page opens it on top of the draft instead (Q134).
 */
@RunWith(AndroidJUnit4::class)
class PageHostDraftsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val tabs = mutableListOf<String>()

    private fun show(dirty: Boolean) = rule.setContent {
        PageHost(
            selectTab = { tabs += it },
            tabs = {
                val nav = LocalNavigator.current
                TextButton(onClick = { nav.open(Routes.MY_PROFILE) }, modifier = Modifier.testTag("open")) { Text("Open") }
            },
            page = {
                val nav = LocalNavigator.current
                UnsavedLeaveGuard(dirty = dirty, onLeave = nav::back) {
                    TextButton(onClick = { nav.showTab("Home") }, modifier = Modifier.testTag("toTab")) { Text("Home") }
                }
            },
        )
    }

    @Test fun aDraftAsksAndKeepEditingStays() {
        show(dirty = true)
        rule.onNodeWithTag("open").performClick()
        rule.onNodeWithTag("toTab").performClick()
        rule.onNodeWithText("Discard unsaved changes?").assertIsDisplayed()
        rule.onNodeWithTag("mainTab.discard.keep").performClick()
        rule.onNodeWithTag("mainTab.discard").assertDoesNotExist()
        rule.onNodeWithTag("toTab").assertIsDisplayed()
        assertEquals(emptyList<String>(), tabs)
    }

    @Test fun discardShowsTheTab() {
        show(dirty = true)
        rule.onNodeWithTag("open").performClick()
        rule.onNodeWithTag("toTab").performClick()
        rule.onNodeWithTag("mainTab.discard.confirm").performClick()
        rule.onNodeWithTag("open").assertIsDisplayed()
        assertEquals(listOf("Home"), tabs)
    }

    /**
     * Review B1's proof: after the Activity is recreated (rotation, theme change, resize), only the top page composes
     * again, so a draft on the page below it is known only from saved state. A tab must still ask first. Fails if
     * `PageHost` keeps its `UnsavedDrafts` with a plain `remember`.
     */
    @Test fun aDraftBelowTheTopSurvivesRecreation() {
        val restore = StateRestorationTester(rule)
        restore.setContent {
            PageHost(
                selectTab = { tabs += it },
                tabs = {
                    val nav = LocalNavigator.current
                    TextButton(onClick = { nav.open(Routes.MY_PROFILE) }, modifier = Modifier.testTag("open")) { Text("Open") }
                },
                page = { page ->
                    val nav = LocalNavigator.current
                    if (page.route == Routes.MY_PROFILE) {
                        UnsavedLeaveGuard(dirty = true, onLeave = nav::back) {
                            TextButton(onClick = { nav.open(Routes.SETTINGS) }, modifier = Modifier.testTag("gear")) { Text("Gear") }
                        }
                    } else {
                        TextButton(onClick = { nav.showTab("Home") }, modifier = Modifier.testTag("toTab")) { Text("Home") }
                    }
                },
            )
        }
        rule.onNodeWithTag("open").performClick()
        rule.onNodeWithTag("gear").performClick()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("toTab").performClick()
        rule.onNodeWithTag("mainTab.discard").assertIsDisplayed()
        assertEquals(emptyList<String>(), tabs)
    }

    @Test fun noDraftNoQuestion() {
        show(dirty = false)
        rule.onNodeWithTag("open").performClick()
        rule.onNodeWithTag("toTab").performClick()
        rule.onNodeWithTag("mainTab.discard").assertDoesNotExist()
        assertEquals(listOf("Home"), tabs)
    }

    /** The draft page can take a push tap (Q134) or ask for a tab; any other page is the push's page. */
    @Composable
    private fun DraftOrPushPage(page: Page) {
        val nav = LocalNavigator.current
        if (page.route == Routes.MY_PROFILE) {
            UnsavedLeaveGuard(dirty = true, onLeave = nav::back) {
                Column {
                    // The draft itself, kept in the page's saved state (as the Settings pages keep theirs).
                    var text by rememberSaveable { mutableStateOf("") }
                    TextField(value = text, onValueChange = { text = it }, modifier = Modifier.testTag("draftField"))
                    TextButton(onClick = { nav.openPush(Page(Routes.WARNINGS)) }, modifier = Modifier.testTag("push")) { Text("Push") }
                    TextButton(onClick = { nav.showTab("Projects") }, modifier = Modifier.testTag("pushTab")) { Text("Projects") }
                }
            }
        } else {
            Text("Pushed page", modifier = Modifier.testTag("pushed"))
        }
    }

    /**
     * Q134 (recommended answer, owner to confirm): a push tap over an unsaved draft opens its page on top with no
     * question, and Back returns to the draft page with its typed text still there.
     */
    @Test fun aPushOverADraftOpensOnTopAndBackReturnsToIt() {
        rule.setContentWithoutKeyboard {
            PageHost(
                selectTab = { tabs += it },
                tabs = {
                    val nav = LocalNavigator.current
                    TextButton(onClick = { nav.open(Routes.MY_PROFILE) }, modifier = Modifier.testTag("open")) { Text("Open") }
                },
                page = { DraftOrPushPage(it) },
            )
        }
        rule.onNodeWithTag("open").performClick()
        rule.onNodeWithTag("draftField").performTextInput("Unsaved name")
        rule.hideKeyboard()
        rule.onNodeWithTag("push").performClick()
        rule.onNodeWithTag("pushed").assertIsDisplayed()
        rule.onNodeWithTag("mainTab.discard").assertDoesNotExist()
        assertEquals(emptyList<String>(), tabs)
        rule.pressBack()
        rule.onNodeWithTag("push").assertIsDisplayed()
        rule.onNodeWithTag("draftField").assertTextContains("Unsaved name")
        rule.onNodeWithTag("mainTab.discard").assertDoesNotExist()
        assertEquals(emptyList<String>(), tabs)
    }

    /** Q134's rotation half: "Discard unsaved changes?" and the tab behind it survive the Activity being recreated. */
    @Test fun theQuestionAndItsTabSurviveRecreation() {
        val restore = StateRestorationTester(rule)
        restore.setContent {
            PageHost(
                selectTab = { tabs += it },
                tabs = {
                    val nav = LocalNavigator.current
                    TextButton(onClick = { nav.open(Routes.MY_PROFILE) }, modifier = Modifier.testTag("open")) { Text("Open") }
                },
                page = { DraftOrPushPage(it) },
            )
        }
        rule.onNodeWithTag("open").performClick()
        rule.onNodeWithTag("pushTab").performClick()
        rule.onNodeWithTag("mainTab.discard").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("mainTab.discard").assertIsDisplayed()
        rule.onNodeWithTag("mainTab.discard.confirm").performClick()
        rule.onNodeWithTag("open").assertIsDisplayed()
        assertEquals(listOf("Projects"), tabs)
    }
}
