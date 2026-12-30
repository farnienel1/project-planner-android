package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsOtherView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.rulebook.HealthSafetySearchWords
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The search box on a job's RAMS and Other tabs (parity A54; iOS `managerRams`, `managerOtherDocs`, `HSSearchField`). The
 * answers are given here by text; [HealthSafetySearch] asks the rulebook for them (`HealthSafetySearchTest`).
 */
@RunWith(AndroidJUnit4::class)
class HealthSafetySearchContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val roof = HsRamsView("R1", "Roof RAMS", "Roofing", "1", "live", null, null, "roof.pdf", null, active = true)
    private val weld = HsRamsView("R2", "Hot works", "Plumbing", "1", "live", null, null, "weld.pdf", null, active = true)
    private val permit = HsOtherView("O1", "Permit", "Electrical", "trade", null, null, null, null)
    private val page = HealthSafetyPage(SiteJob("p1", "projects", "P1", "High Street"), false, emptyList(), listOf(roof, weld), listOf(permit))
    private val message = "Try a different title, trade, or file name."
    private val ramsWords = HealthSafetySearchWords("Search RAMS…", "No matching RAMS", message)
    private val otherWords = HealthSafetySearchWords("Search other documents…", "No matching documents", message)

    private var text by mutableStateOf("")

    @Composable
    private fun Searched(tab: String, page: HealthSafetyPage = this.page, answers: Map<String, PageState<List<HsRamsView>>> = emptyMap(), onDocument: (String) -> Unit = {}) {
        val rams = answers[text] ?: PageState.Ready(if (text.isEmpty()) page.rams else emptyList())
        val others = PageState.Ready(if (text.isEmpty()) page.others else emptyList())
        HealthSafetyContent(
            PageState.Ready(page), "projects", tab, onTab = {}, onBack = {}, onOpenFile = {}, onDocument = onDocument,
            ramsSearch = HsSearchTab(text, HsSearchAnswer(ramsWords, rams)) { text = it },
            otherSearch = HsSearchTab(text, HsSearchAnswer(otherWords, others)) { text = it },
        )
    }

    private fun reach(tag: String) = rule.onNodeWithTag(tag).also { rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag(tag)) }

    @Test fun typingFindsTheDocumentAndTheCrossBringsAllBack() {
        val opened = mutableListOf<String>()
        rule.setContentWithoutKeyboard { Searched("rams", answers = mapOf("weld" to PageState.Ready(listOf(weld))), onDocument = { opened += it }) }
        rule.onNodeWithText("Search RAMS…", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.rams.search.clear", useUnmergedTree = true).assertDoesNotExist()
        reach("healthSafety.rams.R1").assertExists()
        reach("healthSafety.rams.search").performTextInput("weld")
        rule.onNodeWithTag("healthSafety.rams.R1").assertDoesNotExist()
        reach("healthSafety.rams.R2").performClick()
        assertEquals("a found row opens its own page", listOf("rams:R2"), opened)
        reach("healthSafety.rams.search")
        rule.onNodeWithContentDescription("Clear search").performClick()
        assertEquals("", text)
        reach("healthSafety.rams.R1").assertExists()
    }

    /** iOS `HSSearchField`: the keyboard's key says Search; it closes the keyboard and keeps what was typed (#983). */
    @Test fun theKeyboardsKeySaysSearchAndClosesIt() {
        rule.setContent { Searched("rams", answers = mapOf("weld" to PageState.Ready(listOf(weld)))) }
        reach("healthSafety.rams.search").performTextInput("weld")
        rule.onNodeWithTag("healthSafety.rams.search").assert(hasImeAction(ImeAction.Search)).assertIsFocused().performImeAction()
        rule.onNodeWithTag("healthSafety.rams.search").assertIsNotFocused().assertTextContains("weld")
        reach("healthSafety.rams.R2").assertExists()
    }

    /** iOS: no match has the words and no button; the list's own "Upload RAMS" stays where it was. */
    @Test fun noMatchSaysSoInTheRulebooksWords() {
        rule.setContentWithoutKeyboard { Searched("rams") }
        rule.onNodeWithTag("healthSafety.rams.search").performTextInput("zzz")
        reach("healthSafety.rams.noMatch").assertIsDisplayed()
        rule.onNodeWithText("No matching RAMS").assertIsDisplayed()
        rule.onNodeWithText(message).assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.rams.noMatch.action").assertDoesNotExist()
        reach("healthSafety.rams.upload").assertExists()
    }

    @Test fun anOperativeSearchesTheOtherDocuments() {
        rule.setContentWithoutKeyboard { Searched("other", page.copy(operativeMode = true)) }
        rule.onNodeWithText("Search other documents…", useUnmergedTree = true).assertIsDisplayed()
        reach("healthSafety.other.O1").assertExists()
        reach("healthSafety.other.search").performTextInput("zzz")
        reach("healthSafety.other.noMatch").assertIsDisplayed()
        rule.onNodeWithText("No matching documents").assertIsDisplayed()
    }

    /** A job with no RAMS says that, whatever is typed (iOS asks the whole list first). */
    @Test fun aJobWithNoRamsSaysSoWhateverIsTyped() {
        rule.setContentWithoutKeyboard { Searched("rams", page.copy(rams = emptyList())) }
        rule.onNodeWithTag("healthSafety.rams.search").performTextInput("roof")
        reach("healthSafety.rams.empty").assertExists()
        rule.onNodeWithTag("healthSafety.rams.noMatch").assertDoesNotExist()
    }

    @Test fun noAnswerFromTheRulesIsSaidAndTheBoxStays() {
        rule.setContentWithoutKeyboard { Searched("rams", answers = mapOf("roof" to PageState.RulesUnavailable)) }
        rule.onNodeWithTag("healthSafety.rams.search").performTextInput("roof")
        reach("healthSafety.rams.search.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.rams.R1").assertDoesNotExist()
        reach("healthSafety.rams.search").assertIsDisplayed()
    }

    @Test fun theSearchStaysUsableUnderEachCondition() {
        text = "zzz"
        rule.showUnderEachCondition(content = { Searched("other") }) { _ ->
            reach("healthSafety.other.search").assertUsable()
            rule.onNodeWithTag("healthSafety.other.search.clear", useUnmergedTree = true).assertUsable()
            reach("healthSafety.other.noMatch").assertIsDisplayed()
            rule.assertTextsNotCut("healthSafety.other.noMatch")
        }
    }
}
