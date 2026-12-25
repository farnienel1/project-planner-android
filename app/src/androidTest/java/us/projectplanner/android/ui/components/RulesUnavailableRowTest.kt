package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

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
}
