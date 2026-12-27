package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** [rememberTypedText] in a field: the page's own words show, and in the end the field never says anything else than the page. */
@RunWith(AndroidJUnit4::class)
class TypedTextFieldTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Composable
    private fun Field(value: String) {
        val typed = rememberTypedText(value)
        BasicTextField(value = typed.text, onValueChange = typed::type, modifier = Modifier.testTag("field"))
    }

    @Test fun aFormEmptiedOrAnotherPersonsShowsAtOnce() {
        var page by mutableStateOf("Ann")
        rule.setContent { Field(page) }
        rule.onNodeWithTag("field").performTextReplacement("Anna")
        rule.runOnIdle { page = "Anna" }
        rule.onNodeWithTag("field").assertTextEquals("Anna")
        rule.runOnIdle { page = "" }
        rule.onNodeWithTag("field").assertTextEquals("")
        rule.runOnIdle { page = "Bob" }
        rule.onNodeWithTag("field").assertTextEquals("Bob")
    }

    /** The page put the words back as they were, so its value never changed: the field follows once nothing is typed. */
    @Test fun wordsThePageDidNotTakeGiveWayToThePages() {
        rule.setContent { Field("SW1A") }
        rule.onNodeWithTag("field").performTextReplacement("SW1a")
        rule.onNodeWithTag("field").assertTextEquals("SW1a")
        rule.mainClock.advanceTimeBy(TYPED_TEXT_NO_ANSWER_MS + 500)
        rule.onNodeWithTag("field").assertTextEquals("SW1A")
    }

    /** "J" typed, deleted and typed again fast: a slow page answers once. What it skipped never holds back its own next word. */
    @Test fun theLettersASlowPageSkippedAreNotWaitedForAnyMore() {
        var page by mutableStateOf("")
        rule.setContent { Field(page) }
        for (typed in listOf("J", "", "J")) rule.onNodeWithTag("field").performTextReplacement(typed)
        rule.runOnIdle { page = "J" }
        rule.onNodeWithTag("field").assertTextEquals("J")
        rule.mainClock.advanceTimeBy(TYPED_TEXT_NO_ANSWER_MS + 500)
        rule.onNodeWithTag("field").assertTextEquals("J")
        rule.runOnIdle { page = "" }
        rule.onNodeWithTag("field").assertTextEquals("")
    }

    /** The page takes long over the letters: they are not taken away meanwhile. */
    @Test fun aPageThatAnswersVeryLateLosesNoLetter() {
        var page by mutableStateOf("Ann")
        rule.setContent { Field(page) }
        rule.onNodeWithTag("field").performTextReplacement("Anna")
        rule.onNodeWithTag("field").assertTextEquals("Anna")
        rule.mainClock.advanceTimeBy(TYPED_TEXT_NO_ANSWER_MS - 3_000)
        rule.onNodeWithTag("field").assertTextEquals("Anna")
        rule.runOnIdle { page = "Anna" }
        rule.mainClock.advanceTimeBy(TYPED_TEXT_NO_ANSWER_MS + 500)
        rule.onNodeWithTag("field").assertTextEquals("Anna")
    }

    /** The first letter is answered and the page is slow over the next. Failed before: 5 seconds on, "Jo" was "J" again. */
    @Test fun anAnswerToAnEarlierLetterTakesNoLaterOneAway() {
        var page by mutableStateOf("")
        rule.setContent { Field(page) }
        for (typed in listOf("J", "Jo")) rule.onNodeWithTag("field").performTextReplacement(typed)
        rule.runOnIdle { page = "J" }
        rule.onNodeWithTag("field").assertTextEquals("Jo")
        rule.mainClock.advanceTimeBy(TYPED_TEXT_NO_ANSWER_MS - 3_000)
        rule.onNodeWithTag("field").assertTextEquals("Jo")
        rule.runOnIdle { page = "Jo" }
        rule.mainClock.advanceTimeBy(TYPED_TEXT_NO_ANSWER_MS + 500)
        rule.onNodeWithTag("field").assertTextEquals("Jo")
    }

    /** Its own word that looks like a late answer is held back, but only until no answer can still be on its way. */
    @Test fun thePagesOwnWordThatLooksLateShowsInTheEnd() {
        var page by mutableStateOf("Ri")
        rule.setContent { Field(page) }
        for (typed in listOf("Rig", "Ri")) rule.onNodeWithTag("field").performTextReplacement(typed)
        rule.runOnIdle { page = "Rig" }
        rule.onNodeWithTag("field").assertTextEquals("Ri")
        rule.mainClock.advanceTimeBy(TYPED_TEXT_NO_ANSWER_MS + 500)
        rule.onNodeWithTag("field").assertTextEquals("Rig")
    }

    /** Typed back to what it had while a colleague saved another: theirs shows once nothing is typed, though the box is not left. */
    @Test fun aBoxTypedBackShowsWhatAColleagueSaved() {
        var page by mutableStateOf("20")
        rule.setContent {
            val typed = rememberFollowingText(page, enabled = true)
            BasicTextField(value = typed.text, onValueChange = typed::type, modifier = Modifier.onFocusChanged { typed.focused(it.isFocused) }.testTag("field"))
        }
        rule.onNodeWithTag("field").requestFocus()
        for (typed in listOf("2", "20")) rule.onNodeWithTag("field").performTextReplacement(typed)
        rule.runOnIdle { page = "25" }
        rule.onNodeWithTag("field").assertTextEquals("20")
        rule.mainClock.advanceTimeBy(TYPED_TEXT_NO_ANSWER_MS + 500)
        rule.onNodeWithTag("field").assertTextEquals("25")
    }
}
