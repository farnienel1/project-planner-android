package us.projectplanner.android.ui.nav

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.data.DeletionStart
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.clients.ClientEditorContent
import us.projectplanner.android.ui.clients.ClientEditorUi
import us.projectplanner.android.ui.clients.PageGate
import us.projectplanner.android.ui.components.AboveTheKeyboard
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.SaidUnderThePage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.deadlines.DeadlineFormContent
import us.projectplanner.android.ui.deadlines.DeadlineSample
import us.projectplanner.android.ui.qualifications.LibraryUi
import us.projectplanner.android.ui.qualifications.QualificationPickerContent
import us.projectplanner.android.ui.qualifications.QualificationPickerUi
import us.projectplanner.android.ui.settings.DeleteAccountForm
import us.projectplanner.android.ui.settings.DeleteMyAccountContent
import us.projectplanner.android.ui.settings.StickySaveBar
import us.projectplanner.android.ui.settings.WithSaveBar
import us.projectplanner.android.ui.site.AddVariationBar
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.tabs.MainTabs

/**
 * The keyboard never covers what is being typed in, nor Save, as on the iPhone. The app draws edge to edge, so Android
 * leaves that room to the app; the shell ([PageHost], [MainTabs]) makes it for every page. The keyboard here is only the
 * space Android says it takes: [KEYBOARD], the phone's own navigation bar ([NAVIGATION]) included. Nor does that bar cover
 * the end of a page, also not as three buttons ([THREE_BUTTONS]).
 */
@RunWith(AndroidJUnit4::class)
class KeyboardRoomTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun showWithTheKeyboardUp(phone: Modifier = Modifier.fillMaxSize(), content: @Composable (phoneHeight: Dp) -> Unit) = show(phone = phone, content = content)

    /** [content] on a phone whose own bar takes [navigation] and its keyboard [keyboard]; 0: it is down. */
    private fun show(navigation: Dp = NAVIGATION, keyboard: Dp = KEYBOARD, phone: Modifier = Modifier.fillMaxSize(), content: @Composable (phoneHeight: Dp) -> Unit) = rule.setContent {
        val insets = with(LocalDensity.current) {
            WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navigation.roundToPx()))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard.roundToPx()))
                .setVisible(WindowInsetsCompat.Type.ime(), keyboard > 0.dp)
                .build()
        }
        DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
            BoxWithConstraints(phone.testTag("phone")) { content(maxHeight) }
        }
    }

    /** Opens [page] over the tabs, as a job, a form or My profile opens. */
    private fun openPage(navigation: Dp = NAVIGATION, keyboard: Dp = KEYBOARD, page: @Composable (phoneHeight: Dp) -> Unit) {
        show(navigation, keyboard) { height ->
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

    /** Each way [PPPage] draws a page, side by side, each longer than the phone. */
    @Composable
    private fun EveryPage() = Row(Modifier.fillMaxSize()) {
        PAGES.forEach { tag ->
            Box(Modifier.weight(1f)) {
                PPPage(title = "Edit", tag = tag, onBack = null, inlineTitle = true, contentSheet = tag == "sheet", systemBar = tag == "system", barStays = tag == "stays") {
                    item { Spacer(Modifier.height(2000.dp)) }
                    item { Text("Last", Modifier.testTag("$tag.last")) }
                }
            }
        }
    }

    /** What is left under each page's last row, down to the page's own end, once it is scrolled as far as it goes. */
    private fun spaceUnderTheLastRow(): Map<String, Int> = PAGES.associateWith { tag ->
        // The space itself: after the bar's row (empty for one that stays), the long row and the last one.
        rule.onNodeWithTag("$tag.page").performScrollToIndex(3)
        (bottomOf("$tag.page") - bottomOf("$tag.last")).value.roundToInt()
    }

    /** A page over the tabs runs on under Android's own bar. Fails without the fix: 16 of the last row stayed under three buttons. */
    @Test fun theLastRowStandsClearOfTheThreeButtons() {
        openPage(navigation = THREE_BUTTONS, keyboard = 0.dp) { EveryPage() }
        assertEquals(PAGES.associateWith { 48 }, spaceUnderTheLastRow())
    }

    /** The larger of the two, never both: a phone with gestures has the space it had. */
    @Test fun gesturesAddNothingToTheSpaceUnderTheLastRow() {
        openPage(keyboard = 0.dp) { EveryPage() }
        assertEquals(PAGES.associateWith { 32 }, spaceUnderTheLastRow())
        // iOS's 44 for a bar that stays, with 6 above and 6 under it.
        assertEquals(56f, rule.onNodeWithTag("stays.page").getUnclippedBoundsInRoot().top.value, 1f)
    }

    /** The page's own 32 under Delete and the 8 it has itself. Failed before: a form had 24 more, a foot of its own over the page's. */
    @Test fun aFormHasOneFoot() {
        show(keyboard = 0.dp, phone = Modifier.height(320.dp)) {
            ClientEditorContent(ClientEditorUi("c1", JsonObject(emptyMap()), ClientInput("Acme Homes")), deleteGate = PageGate.Open)
        }
        rule.onNodeWithTag("clientEditor.page").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.onNodeWithTag("clientEditor.delete").assertIsDisplayed()
        assertEquals(40, (bottomOf("clientEditor.page") - bottomOf("clientEditor.delete")).value.roundToInt())
    }

    /** Failed before: "Add variation" stood under the phone's own bar, and half behind three buttons. */
    @Test fun addVariationStandsClearOfTheThreeButtons() {
        openPage(navigation = THREE_BUTTONS, keyboard = 0.dp) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f))
                AddVariationBar(enabled = true, onAdd = {})
            }
        }
        // iOS's 12 under the button, and then the phone's buttons.
        assertEquals((bottomOf("phone") - THREE_BUTTONS - 12.dp).value, bottomOf("variations.add").value, 1f)
    }

    /** The tab bar stands on the three buttons, so the page above it makes no room for them. */
    @Test fun aPageInsideATabMakesNoRoomForTheThreeButtons() {
        show(navigation = THREE_BUTTONS, keyboard = 0.dp) { Tabs(insidePage = { EveryPage() }) }
        assertEquals(PAGES.associateWith { 32 }, spaceUnderTheLastRow())
    }

    /** The keyboard comes over the three buttons, and the page already ends where it starts. */
    @Test fun aPageAboveTheKeyboardMakesNoRoomForTheThreeButtons() {
        openPage(navigation = THREE_BUTTONS) { EveryPage() }
        assertEquals(PAGES.associateWith { 32 }, spaceUnderTheLastRow())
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

    /** The deadline form holds Save at its foot and makes the room itself, inside the shell that makes it too: once, not twice. */
    @Test fun aDeadlinesSaveStandsOnTheKeyboardAndItsBoxesAboveSave() {
        openPage(navigation = THREE_BUTTONS) { DeadlineFormContent(DeadlineSample.form(), onClose = {}, onChange = {}, onStart = {}, onRefresh = {}, onSave = {}) }
        // The 10 under the button, and 4 of its touch area (48 round a button of 40).
        assertEquals((keyboardTop - 14.dp).value, bottomOf("deadlineForm.save").value, 1f)
        theBoxesOfADeadlineComeAboveSave()
    }

    @Test fun aDeadlinesBoxesComeAboveSaveInTheLargestTextOnASmallPhone() {
        showWithTheKeyboardUp(Modifier.size(SmallPhoneSize)) {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                DeadlineFormContent(DeadlineSample.form(hold = DeadlineSave.Refused("Choose a due date.")), onClose = {}, onChange = {}, onStart = {}, onRefresh = {}, onSave = {})
            }
        }
        assertTrue("Save ends at ${bottomOf("deadlineForm.save")}, the keyboard starts at $keyboardTop", bottomOf("deadlineForm.save") <= keyboardTop + 1.dp)
        theBoxesOfADeadlineComeAboveSave()
    }

    private fun theBoxesOfADeadlineComeAboveSave() = listOf("name", "detail", "searchPeople").forEach { name ->
        val tag = "deadlineForm.$name"
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag(tag))
        rule.onNodeWithTag(tag).performScrollTo()
        val (box, page) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot() to rule.onNodeWithTag("deadlineForm.page").getUnclippedBoundsInRoot()
        assertTrue("$name stands at ${box.top}–${box.bottom}, the page at ${page.top}–${page.bottom}", box.top >= page.top - 1.dp && box.bottom <= page.bottom + 1.dp)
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
                        bar = { StickySaveBar(dirty = true, saving = false, onSave = {}, tag = "bar.save", blockedMessage = "Connect to the internet to change this") },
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

    /** Why a save was refused, at its longest and with the largest text on a small phone, still leaves room to put it right. */
    @Test fun aRefusalLeavesThePageItsRoomAboveTheKeyboard() {
        showWithTheKeyboardUp(Modifier.size(SmallPhoneSize)) {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                AboveTheKeyboard {
                    SaidUnderThePage({ Text("This could not be saved. ".repeat(12), Modifier.testTag("said")) }) { Box(Modifier.fillMaxSize().testTag("said.page")) }
                }
            }
        }
        rule.onNodeWithTag("said").assertIsDisplayed()
        val room = rule.onNodeWithTag("said.room")
        assertEquals(64f, room.getUnclippedBoundsInRoot().height.value, 1f)
        // The rest is read by scrolling: the words are longer than their room.
        assertTrue(room.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0f)
        val page = rule.onNodeWithTag("said.page").getUnclippedBoundsInRoot()
        assertTrue("the page keeps ${page.bottom - page.top}", page.bottom - page.top >= 180.dp)
    }

    /** A claim, an insurance document and a personal site audit are windows of their own ([FormWindow]): this is what makes the room in them. */
    @Test fun aFormInItsOwnWindowEndsWhereTheKeyboardStarts() {
        showWithTheKeyboardUp { AboveTheKeyboard { Box(Modifier.fillMaxSize().testTag("window.form")) } }
        assertEquals(keyboardTop.value, bottomOf("window.form").value, 1f)
    }

    /** "Saving…" stays on the button while the keyboard is open. */
    @Test fun theSaveBarStillSaysSavingAboveTheKeyboard() {
        showWithTheKeyboardUp { StickySaveBar(dirty = true, saving = true, onSave = {}, tag = "bar.save") }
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
        val THREE_BUTTONS = 48.dp
        val KEYBOARD = 280.dp
        val PAGES = listOf("plain", "sheet", "system", "stays")
    }
}
