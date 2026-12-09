package us.projectplanner.android.ui.offline

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.ui.gates.SignOutButton

/** The banner, the sync list and the sign-out warning with fixed states (iOS `OfflineStatusBanner`, `SignOutConfirmation`). */
@RunWith(AndroidJUnit4::class)
class OfflineSyncScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val retried = mutableListOf<String>()
    private val discarded = mutableListOf<String>()
    private val acknowledged = mutableListOf<String>()

    private fun frame(ui: OfflineSyncUi) = rule.setContent {
        OfflineFrame(
            ui = ui,
            pendingSyncLabel = "Pending sync",
            onRetryNow = {},
            onRetry = { retried += it },
            onDiscard = { discarded += it },
            onAcknowledge = { acknowledged += it },
        ) {}
    }

    private fun change(id: String, stuck: Boolean) = QueuedChange(id, "profile.own_fields", null, stuck)

    @Test fun offlineWithChangesSaysHowManyWillSync() {
        frame(OfflineSyncUi(online = false, changes = listOf(change("a", false), change("b", false))))
        rule.onNodeWithText("You are working offline. 2 changes will sync when signal returns. Tap to see the queue.")
            .assertIsDisplayed()
    }

    @Test fun nothingShowsOnlineWithAnEmptyQueue() {
        frame(OfflineSyncUi())
        rule.onNodeWithTag("offlineBanner").assertDoesNotExist()
        rule.onNodeWithTag("offlineBanner.waiting").assertDoesNotExist()
    }

    @Test fun aStoppedChangeOffersRetryAndDiscardInTheSyncList() {
        frame(OfflineSyncUi(changes = listOf(change("a", true))))
        rule.onNodeWithText("1 change could not sync. Tap to review and retry.").performClick()
        rule.onNodeWithTag("offlineSyncQueue.row.a").assertIsDisplayed()
        rule.onNodeWithText("My profile").assertIsDisplayed()
        rule.onNodeWithText("Pending sync").assertIsDisplayed()
        rule.onNodeWithText("Couldn't sync after 5 tries.").assertIsDisplayed()
        rule.onNodeWithTag("offlineSyncQueue.retryEntry").performClick()
        rule.onNodeWithTag("offlineSyncQueue.discardEntry").performClick()
        assertEquals(listOf("a"), retried)
        assertEquals(listOf("a"), discarded)
    }

    @Test fun aRefusalIsToldOnce() {
        val entry = OutboxEntry("a", "profile.own_fields", "partialUpdate", "o", "u", "users/u", kotlinx.serialization.json.JsonObject(emptyMap()), 0L)
        frame(OfflineSyncUi(refused = listOf(RefusedReplay(entry, "This was deleted on another device.", 0L))))
        rule.onNodeWithText("Change not saved").assertIsDisplayed()
        rule.onNodeWithText("This was deleted on another device.").assertIsDisplayed()
        rule.onNodeWithTag("offlineBanner.refusedOK").performClick()
        assertEquals(listOf("a"), acknowledged)
    }

    private class FakeQueue(count: Int, val left: Int) : SignOutQueue {
        override val waiting: StateFlow<Int> = MutableStateFlow(count)
        var synced = false
        override suspend fun syncNow(): Int { synced = true; return left }
        override suspend fun waitUntilIdle() = Unit
    }

    private var signedOut = false

    private fun signOut(queue: SignOutQueue) = rule.setContent {
        CompositionLocalProvider(LocalSignOutQueue provides queue) { SignOutButton("settings", onSignOut = { signedOut = true }) }
    }

    @Test fun signOutWithChangesWaitingWarnsAndSyncsFirst() {
        val queue = FakeQueue(count = 2, left = 0)
        signOut(queue)
        rule.onNodeWithTag("settings.signOut").performClick()
        rule.onNodeWithText("You have 2 changes waiting to sync. Signing out will discard them.").assertIsDisplayed()
        rule.onNodeWithTag("settings.syncNow").performClick()
        rule.waitForIdle()
        assertTrue(queue.synced)
        assertTrue(signedOut)
    }

    @Test fun signOutAnywayDiscards() {
        signOut(FakeQueue(count = 1, left = 1))
        rule.onNodeWithTag("settings.signOut").performClick()
        rule.onNodeWithText("You have 1 change waiting to sync. Signing out will discard it.").assertIsDisplayed()
        rule.onNodeWithTag("settings.signOutAnyway").performClick()
        rule.waitForIdle()
        assertTrue(signedOut)
    }

    @Test fun signOutWithNothingWaitingAsksAsBefore() {
        signOut(NoSignOutQueue)
        rule.onNodeWithTag("settings.signOut").performClick()
        rule.onNodeWithText("Are you sure you want to sign out?").assertIsDisplayed()
        rule.onNodeWithTag("settings.signOutConfirm").performClick()
        assertTrue(signedOut)
    }
}
