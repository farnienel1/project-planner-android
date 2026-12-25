package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.theme.PPColor

/** Known issue #792: "Couldn't load the rules — try again" has something to tap on every page. */
@RunWith(AndroidJUnit4::class)
class RulesUnavailableRowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var asks = 0
    private val noRules: PageState<String> = PageState.RulesUnavailable

    /** Failed before: the shared page state had the words alone. */
    @Test fun aPageWithNoRulesAnswerHasATryAgain() {
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) {
                LazyColumn { stateItems(noRules, "page") { value -> item { Text(value) } } }
            }
        }
        rule.onNodeWithTag("page.rulesUnavailable").assertIsDisplayed().assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("page.retry").assertIsDisplayed().performClick()
        assertEquals(1, asks)
        rule.onNodeWithText("Try again").assertIsDisplayed()
    }

    /** Nobody is there to ask, or it can't be used now: no button that does nothing. */
    @Test fun withoutSomebodyToAskThereIsNoButton() {
        rule.setContent {
            LazyColumn {
                stateItems(noRules, "page") { value -> item { Text(value) } }
                item { CompositionLocalProvider(LocalAskAgain provides { asks++ }) { RulesUnavailableRow("held", onRetry = null) } }
            }
        }
        rule.onNodeWithTag("page.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("page.retry").assertDoesNotExist()
        rule.onNodeWithTag("held.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("held.retry").assertDoesNotExist()
    }

    /** The words, the button and the reason in place: whole, readable and tappable at the largest text, in dark mode and on a small phone. */
    @Test fun theRowsAreUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    RulesUnavailableRow("part")
                    Column(Modifier.background(PPColor.Navy)) { RulesUnavailableRow("navy", onNavy = true) }
                    ReasonOrRetry(stringResource(R.string.engine_failed), "held")
                    ReasonOrRetry("Connect to the internet to change this", "offline")
                }
            }
        }) {
            for (words in listOf("part.rulesUnavailable", "navy.rulesUnavailable", "held", "offline")) rule.textOf(words).performScrollTo().assertTextNotCut()
            for (button in listOf("part.retry", "navy.retry", "held.retry")) {
                val before = asks
                rule.onNodeWithTag(button).assertUsable().performClick()
                rule.runOnIdle { assertEquals(button, before + 1, asks) }
            }
            rule.onNodeWithTag("offline.retry").assertDoesNotExist()
        }
    }

    /** A tap while the last one is being answered would be dropped, so the button is grey until then. */
    @Test fun theButtonIsGreyWhileItAsks() {
        val asking = MutableStateFlow(true)
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }, LocalAskingAgain provides asking) { RulesUnavailableRow("part") }
        }
        rule.onNodeWithTag("part.retry").assertIsNotEnabled()
        asking.value = false
        rule.waitForIdle()
        rule.onNodeWithTag("part.retry").assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(1, asks) }
    }
}
