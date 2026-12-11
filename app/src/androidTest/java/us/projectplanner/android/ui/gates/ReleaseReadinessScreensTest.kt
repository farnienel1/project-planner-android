package us.projectplanner.android.ui.gates

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.ui.offline.LocalSignOutQueue
import us.projectplanner.android.ui.offline.SignOutQueue

/**
 * The screen half of iOS `ReleaseReadinessTests` (parity A82): the sign-out warning counts the queued changes in
 * iOS `SignOutConfirmation`'s words, the lapsed-subscription gate has no link, and the forced-update cover takes every
 * tap. The rulebook half is `ReleaseReadinessRulesTest` (core:rulebook).
 */
@RunWith(AndroidJUnit4::class)
class ReleaseReadinessScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    // MARK: - Sign-out (iOS `testSignOutWarningCountsTheQueuedChanges`)

    private class Waiting(count: Int) : SignOutQueue {
        override val waiting: StateFlow<Int> = MutableStateFlow(count)
        override val finishing: StateFlow<Boolean> = MutableStateFlow(false)
        override val askAgain: Flow<Unit> = emptyFlow()
        override fun syncNow() = Unit
        override fun signOutAnyway() = Unit
    }

    /** iOS `PendingSyncCount.message`, word for word. */
    private val ios = mapOf(
        1 to "You have 1 change waiting to sync. Signing out will discard it.",
        3 to "You have 3 changes waiting to sync. Signing out will discard them.",
    )

    @Test fun theStringsAreTheIphonesWords() {
        for ((count, words) in ios) {
            assertEquals(words, rule.activity.resources.getQuantityString(R.plurals.sign_out_waiting_message, count, count))
        }
    }

    private fun askToSignOut(count: Int) {
        rule.setContent {
            CompositionLocalProvider(LocalSignOutQueue provides Waiting(count)) { SignOutButton("settings", onSignOut = {}) }
        }
        rule.onNodeWithTag("settings.signOut").performClick()
    }

    @Test fun oneChangeWaitingIsDiscardedAsIt() {
        askToSignOut(1)
        rule.onNodeWithText(ios.getValue(1)).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.sign_out_waiting_title)).assertIsDisplayed()
        rule.onNodeWithTag("settings.syncNow").assertIsDisplayed()
        rule.onNodeWithTag("settings.signOutAnyway").assertIsDisplayed()
        rule.onNodeWithTag("settings.cancel").assertIsDisplayed()
    }

    @Test fun threeChangesWaitingAreDiscardedAsThem() {
        askToSignOut(3)
        rule.onNodeWithText(ios.getValue(3)).assertIsDisplayed()
        rule.onNodeWithTag("settings.syncNow").assertIsDisplayed()
        rule.onNodeWithTag("settings.signOutAnyway").assertIsDisplayed()
    }

    // MARK: - Lapsed subscription (iOS `testNoPriceRenewalOrWebLinkIsShown`)

    /** `SUBSCRIPTION_LAPSED_MESSAGE` as the rulebook has it; `ReleaseReadinessRulesTest` checks the live constant. */
    private val lapsed =
        "The organisation's Project Planner subscription has lapsed. Please contact your system administrator and ask them to renew."

    @Test fun theLapsedGateHasNoLinkPriceOrBillingNote() {
        rule.setContent { SubscriptionLapsedGate(lapsed, onSwitch = {}, onSignOut = {}, onDelete = {}) }
        rule.onNodeWithTag("subscriptionLapsed.headline").assertIsDisplayed()
        // Nothing on the gate names a link, the website, a price or billing (iOS `SubscriptionLapsedCopy.detail` is nil
        // for admins too, so the gate takes no admin flag).
        for (banned in listOf("http", "www", "web", "£", "billing", "renew the subscription in")) {
            rule.onAllNodes(hasText(banned, substring = true, ignoreCase = true), useUnmergedTree = true).assertCountEquals(0)
        }
        // The only things that can be tapped are the three account actions: no link anywhere.
        val tappable = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
            .map { it.config.getOrNull(SemanticsProperties.TestTag) }
            .toSet()
        assertEquals(
            setOf("subscriptionLapsed.switchOrganisation", "subscriptionLapsed.signOut", "subscriptionLapsed.deleteMyAccount"),
            tappable,
        )
    }

    // MARK: - Forced update (iOS `ForcedUpdateView` covers everything)

    @Test fun theForcedUpdateCoverTakesEveryTap() {
        var taps = 0
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                for ((tag, where) in listOf("underneath.top" to Alignment.TopStart, "underneath.middle" to Alignment.Center, "underneath.bottom" to Alignment.BottomEnd)) {
                    Button(onClick = { taps++ }, modifier = Modifier.align(where).testTag(tag)) { Text(tag) }
                }
                ForcedUpdateScreen()
            }
        }
        rule.onNodeWithTag("forcedUpdate.title").assertIsDisplayed()
        for (tag in listOf("underneath.top", "underneath.middle", "underneath.bottom")) {
            rule.onNodeWithTag(tag).performClick()
        }
        rule.waitForIdle()
        assertEquals("a tap reached the screen under the forced update", 0, taps)
        rule.onNodeWithTag("forcedUpdate.playStore").assertIsDisplayed()
    }
}
