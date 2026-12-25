package us.projectplanner.android.ui.nav

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.DeletionStart
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.qualifications.LibraryUi
import us.projectplanner.android.ui.qualifications.QualificationPickerContent
import us.projectplanner.android.ui.qualifications.QualificationPickerUi
import us.projectplanner.android.ui.settings.DeleteAccountForm
import us.projectplanner.android.ui.settings.DeleteMyAccountContent
import us.projectplanner.android.ui.settings.StickySaveBar
import us.projectplanner.android.ui.settings.WithSaveBar
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.tabs.MainTabs

/**
 * The keyboard never covers what is being typed in, nor Save, as on the iPhone. The app draws edge to edge, so Android
 * leaves that room to the app; the shell ([PageHost], [MainTabs]) makes it for every page. The keyboard here is only the
 * space Android says it takes: [KEYBOARD], the phone's own navigation bar ([NAVIGATION]) included.
 */
@RunWith(AndroidJUnit4::class)
class KeyboardRoomTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun showWithTheKeyboardUp(phone: Modifier = Modifier.fillMaxSize(), content: @Composable (phoneHeight: Dp) -> Unit) = rule.setContent {
        val insets = with(LocalDensity.current) {
            WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION.roundToPx()))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, KEYBOARD.roundToPx()))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
        }
        DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
            BoxWithConstraints(phone.testTag("phone")) { content(maxHeight) }
        }
    }

    /** Opens [page] over the tabs, as a job, a form or My profile opens. */
    private fun openPage(page: @Composable (phoneHeight: Dp) -> Unit) {
        showWithTheKeyboardUp { height ->
            PageHost(
                selectTab = {},
                tabs = {
                    val nav = LocalNavigator.current
                    TextButton(onClick = { nav.open(Page("form")) }, modifier = Modifier.testTag("tabs.open")) { Text("Open") }
                },
                page = { page(height) },
            )
        }
        rule.onNodeWithTag("tabs.open").performClick()
        rule.waitForIdle()
    }

    private fun bottomOf(tag: String): Dp = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().bottom

    private val keyboardTop: Dp get() = bottomOf("phone") - KEYBOARD

    @Test fun theLastBoxOfAFormCanBeBroughtAboveTheKeyboard() {
        openPage { height ->
            PPPage(title = "Edit", tag = "form", onBack = null) {
                // Low on the phone, where the keyboard comes up.
                item { Spacer(Modifier.height(height - 320.dp)) }
                item { OutlinedTextField("", {}, Modifier.fillMaxWidth().testTag("form.field")) }
            }
        }
        rule.onNodeWithTag("form.page").performScrollToNode(hasTestTag("form.field"))
        assertTrue("the box ends at ${bottomOf("form.field")}, the keyboard starts at $keyboardTop", bottomOf("form.field") <= keyboardTop + 1.dp)
    }

    @Test fun saveStandsOnTheKeyboard() {
        openPage {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f))
                Text("Save", Modifier.fillMaxWidth().navigationBarsPadding().testTag("form.save"))
            }
        }
        assertEquals(keyboardTop.value, bottomOf("form.save").value, 1f)
    }

    /** Settings' pages keep the tab bar, which goes under the keyboard: the page ends where the keyboard starts. */
    @Test fun aPageInsideATabEndsWhereTheKeyboardStarts() {
        showWithTheKeyboardUp { Tabs(insidePage = { Box(Modifier.fillMaxSize().testTag("inside")) }) }
        assertEquals(keyboardTop.value, bottomOf("inside").value, 1f)
    }

    /** A tab's own search (Projects, Team leave): its list can be scrolled to the end above the keyboard. */
    @Test fun aTabsOwnScreenEndsWhereTheKeyboardStarts() {
        showWithTheKeyboardUp { Tabs(insidePage = null) }
        assertEquals(keyboardTop.value, bottomOf("tab.screen").value, 1f)
    }

    /** Its own window over the page (`decorFitsSystemWindows = false`), so it makes the room itself. */
    @Test fun theQualificationPickerEndsWhereTheKeyboardStarts() {
        val ui = QualificationPickerUi(PageState.Ready(LibraryUi(0, emptyList(), "", false, emptyList())), emptySet(), "")
        showWithTheKeyboardUp { QualificationPickerContent(ui, onSearch = {}, onChip = {}, onToggle = {}, onDone = {}) }
        assertEquals(keyboardTop.value, bottomOf("qualificationPicker.page").value, 1f)
    }

    /**
     * A gate's Delete my account (no company, a lapsed or deactivated one, the terms) is drawn outside [PageHost], so it
     * makes the room itself: "Type DELETE", the password and the button all come above the keyboard on a small phone.
     */
    @Test fun aGatesDeleteMyAccountCanBeBroughtAboveTheKeyboard() {
        val form = DeleteAccountForm().withStart(DeletionStart.Delete)
        showWithTheKeyboardUp(Modifier.size(SmallPhoneSize)) { DeleteMyAccountContent(form, blocked = null, onBack = {}, closeButton = true) }
        listOf("confirmation", "password", "submit").forEach { name ->
            val tag = "deleteMyAccount.$name"
            rule.onNodeWithTag("deleteMyAccount.page").performScrollToNode(hasTestTag(tag))
            assertTrue("$name ends at ${bottomOf(tag)}, the keyboard starts at $keyboardTop", bottomOf(tag) <= keyboardTop + 1.dp)
        }
    }

    /**
     * Save's sentence steps aside while the keyboard is open: with the largest text on a small phone, offline, the page
     * being typed in keeps its room, and the offline line and Save stay whole above the keyboard.
     */
    @Test fun theSaveBarLeavesThePageItsRoomAboveTheKeyboard() {
        showWithTheKeyboardUp(Modifier.size(SmallPhoneSize)) {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                Box(Modifier.fillMaxSize().imePadding()) {
                    WithSaveBar(
                        bar = { StickySaveBar(dirty = true, saving = false, onSave = {}, tag = "bar.save", blockedMessage = "Connect to the internet to change this", tellsWhatSaveDoes = true) },
                    ) { Box(Modifier.fillMaxSize().testTag("bar.page")) }
                }
            }
        }
        rule.onNodeWithTag("bar.save.sentence").assertDoesNotExist()
        rule.onNodeWithTag("bar.save.offline").assertIsDisplayed().assertTextNotCut()
        assertTrue("Save ends at ${bottomOf("bar.save")}, the keyboard starts at $keyboardTop", bottomOf("bar.save") <= keyboardTop + 1.dp)
        val page = rule.onNodeWithTag("bar.page").getUnclippedBoundsInRoot()
        assertTrue("the page keeps ${page.bottom - page.top}", page.bottom - page.top >= 100.dp)
    }

    /** "Saving…" stays on the button while the keyboard is open. */
    @Test fun theSaveBarStillSaysSavingAboveTheKeyboard() {
        showWithTheKeyboardUp { StickySaveBar(dirty = true, saving = true, onSave = {}, tag = "bar.save", tellsWhatSaveDoes = true) }
        rule.onNodeWithTag("bar.save.sentence").assertDoesNotExist()
        rule.onNodeWithText("Saving…", useUnmergedTree = true).assertExists()
    }

    /** The same page from Settings is inside [PageHost]: the keyboard's room is made once, not twice. */
    @Test fun settingsDeleteMyAccountMakesTheRoomOnce() {
        openPage { DeleteMyAccountContent(DeleteAccountForm().withStart(DeletionStart.Delete), blocked = null, onBack = {}) }
        assertEquals(keyboardTop.value, bottomOf("deleteMyAccount.page").value, 1f)
    }

    @Composable
    private fun Tabs(insidePage: (@Composable () -> Unit)?) {
        MainTabs(
            selected = MainTab.Home, onSelect = {}, insidePage = insidePage,
            menu = MenuState.Ready(setOf("home", "projects"), operativeMode = false, pageWords = mapOf("home" to "Home", "projects" to "Projects")),
        ) { Box(Modifier.fillMaxSize().testTag("tab.screen")) }
    }

    private companion object {
        val NAVIGATION = 24.dp
        val KEYBOARD = 280.dp
    }
}
