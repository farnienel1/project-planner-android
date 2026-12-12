package us.projectplanner.android.ui.nav

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.settings.UnsavedLeaveGuard

/**
 * Known issue #48 on screen: a page whose "Unsaved changes" guard is dirty makes a tab switch ask "Discard unsaved
 * changes?" first (iOS `ContentView`'s alert, `SettingsUnsavedDrafts`); Keep editing stays, Discard goes on.
 */
@RunWith(AndroidJUnit4::class)
class PageHostDraftsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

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
}
