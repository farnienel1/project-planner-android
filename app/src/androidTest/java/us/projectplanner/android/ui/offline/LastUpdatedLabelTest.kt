package us.projectplanner.android.ui.offline

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.components.LocalLastUpdated
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** `offlineLastUpdatedLabel`'s own words (rulebook contract; `OfflineRulesTest`). */
internal const val LAST_UPDATED = "Last updated 24 Oct 2026, 14:05"

/** [content] in the app's frame without a connection, its rows complete: the line [tag] says when they are from. Online it goes. */
internal fun ComposeContentTestRule.assertSaysLastUpdatedOffline(tag: String, content: @Composable () -> Unit) {
    var lastUpdated by mutableStateOf<String?>(LAST_UPDATED)
    setContent {
        OfflineFrame(
            ui = OfflineSyncUi(online = lastUpdated == null), pendingSyncLabel = null,
            onRetryNow = {}, onRetry = {}, onDiscard = {}, onAcknowledge = {}, lastUpdated = lastUpdated, content = content,
        )
    }
    onNodeWithTag(tag).assertIsDisplayed().assertTextEquals(LAST_UPDATED)
    runOnIdle { lastUpdated = null }
    onNodeWithTag(tag).assertDoesNotExist()
}

/**
 * "Last updated …" (RULEBOOK §2, known issue #970). Daily Overview, Warnings, Weekly report and My Schedule have a test of
 * their own beside their other ones ([assertSaysLastUpdatedOffline]).
 */
@RunWith(AndroidJUnit4::class)
class LastUpdatedLabelTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** [readOnly]: as one of the four pages that are read only offline. */
    private fun page(offline: Boolean, readOnly: Boolean = false): @Composable () -> Unit =
        { LazyColumn { stateItems(PageState.Ready(Unit, offline), "page", readOnlyOffline = readOnly) {} } }

    /** Any other page: only when its own rows may be old, and never with the time of the bookings, which may not be theirs. */
    @Test fun anotherPageSaysItWhenItsRowsMayBeOld() {
        var stale by mutableStateOf(false)
        rule.setContent { CompositionLocalProvider(LocalLastUpdated provides LAST_UPDATED) { page(stale)() } }
        rule.onNodeWithTag("page.lastUpdated").assertDoesNotExist()
        rule.runOnIdle { stale = true }
        rule.onNodeWithTag("page.lastUpdated").assertIsDisplayed().assertTextEquals("Last updated")
    }

    /** A read failed with the phone online, or no moment was ever kept: no time is made up. */
    @Test fun withoutAMomentThereIsNoTime() {
        rule.setContent { page(offline = true, readOnly = true)() }
        rule.onNodeWithTag("page.lastUpdated").assertIsDisplayed().assertTextEquals("Last updated")
    }

    @Test fun theLineIsWholeUnderEachCondition() {
        rule.showUnderEachCondition(content = { CompositionLocalProvider(LocalLastUpdated provides LAST_UPDATED) { page(offline = true, readOnly = true)() } }) {
            rule.textOf("page.lastUpdated").assertTextNotCut()
        }
    }
}
