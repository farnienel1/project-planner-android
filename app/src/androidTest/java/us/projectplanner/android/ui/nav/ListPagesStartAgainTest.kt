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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.hideKeyboard
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.setContentWithoutKeyboard

/**
 * Known issue #815 on screen: a list with a search and an open sheet, closed and opened again. Real pages, a real view model
 * store and the real [OpenPages], the list found as [PageRegistry] finds it, under a stand-in list.
 */
@RunWith(AndroidJUnit4::class)
class ListPagesStartAgainTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    class SearchedList : ViewModel(), StartsAgain {
        var search by mutableStateOf("")
        var sheet by mutableStateOf(false)
        override fun startAgain() { search = ""; sheet = false }
    }

    private val open = OpenPages()
    private lateinit var nav: Navigator

    @Composable
    private fun Host() = PageHost(
        selectTab = {},
        onPages = { open.now(it()) },
        tabs = {
            nav = LocalNavigator.current
            TextButton(onClick = { nav.open(Routes.WHOLESALERS) }, modifier = Modifier.testTag("open")) { Text("Wholesalers") }
        },
        page = { page ->
            if (page.route != Routes.WHOLESALERS) Text(page.route, Modifier.testTag("over"))
            else {
                val list = viewModel<SearchedList>(key = page.encode()).startsAgainAfter(open) { it == page }
                var typedHere by rememberSaveable { mutableStateOf(false) }
                Column {
                    TextField(list.search, { list.search = it; typedHere = true }, Modifier.testTag("search"))
                    TextButton(onClick = { list.sheet = true }, modifier = Modifier.testTag("add")) { Text("Add") }
                    if (list.sheet) Text("Add Wholesaler", Modifier.testTag("sheet"))
                    if (typedHere) Text("typed", Modifier.testTag("typedHere"))
                }
            }
        },
    )

    private fun search(): String = rule.onNodeWithTag("search").fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun typeAndOpenTheSheet() {
        rule.onNodeWithTag("search").performTextInput("acme")
        rule.onNodeWithTag("add").performClick()
        rule.onNodeWithTag("sheet").assertExists()
        rule.hideKeyboard()
    }

    private fun assertAsNew() {
        assertEquals("", search())
        rule.onNodeWithTag("sheet").assertDoesNotExist()
        rule.onNodeWithTag("typedHere").assertDoesNotExist()
    }

    @Test fun leftByBackItOpensAsNew() {
        rule.setContentWithoutKeyboard { Host() }
        rule.onNodeWithTag("open").performClick()
        typeAndOpenTheSheet()
        rule.pressBack()
        rule.onNodeWithTag("open").performClick()
        assertAsNew()
    }

    @Test fun aPageOverItKeepsWhatWasTyped() {
        rule.setContentWithoutKeyboard { Host() }
        rule.onNodeWithTag("open").performClick()
        typeAndOpenTheSheet()
        rule.runOnUiThread { nav.open(Routes.WHOLESALER, "id" to "w1") }
        rule.onNodeWithTag("over").assertIsDisplayed()
        rule.pressBack()
        rule.onNodeWithTag("search").assertTextContains("acme")
        rule.onNodeWithTag("sheet").assertExists()
    }

    /** A notification tap closes the page with its sheet open; one that opens the same page does both in one step. */
    @Test fun aNotificationTapThatClosesItLeavesNothingOpenOnIt() {
        rule.setContentWithoutKeyboard { Host() }
        rule.onNodeWithTag("open").performClick()
        typeAndOpenTheSheet()
        rule.runOnUiThread { nav.openPush(Page(Routes.WHOLESALERS)) }
        rule.waitForIdle()
        assertAsNew()
        typeAndOpenTheSheet()
        rule.runOnUiThread { nav.openPush(Page(Routes.WARNINGS)) }
        rule.onNodeWithTag("over").assertIsDisplayed()
        rule.pressBack()
        rule.onNodeWithTag("open").performClick()
        assertAsNew()
    }
}
