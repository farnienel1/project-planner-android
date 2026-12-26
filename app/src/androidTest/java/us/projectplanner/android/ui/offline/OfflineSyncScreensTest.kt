package us.projectplanner.android.ui.offline

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.ui.gates.waitForSignOutQuestion
import us.projectplanner.android.ui.gates.LocalSignOutEngine
import us.projectplanner.android.ui.gates.NO_RULES
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import kotlinx.serialization.json.JsonArray
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.rulebook.OfflineSyncResultRow
import us.projectplanner.android.rulebook.OfflineSyncResultTexts
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.ui.gates.SignOutButton
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** The banner, the sync list and the sign-out warning with fixed states (iOS `OfflineStatusBanner`, `SignOutConfirmation`). */
@RunWith(AndroidJUnit4::class)
class OfflineSyncScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val retried = mutableListOf<String>()
    private val discarded = mutableListOf<String>()
    private val acknowledged = mutableListOf<String>()
    private val undone = mutableListOf<String>()
    private var notSyncedOpened = 0

    private fun frame(ui: OfflineSyncUi) = rule.setContent {
        OfflineFrame(
            ui = ui,
            pendingSyncLabel = "Pending sync",
            onRetryNow = {},
            onRetry = { retried += it },
            onDiscard = { discarded += it },
            onAcknowledge = { acknowledged += it },
            onUndo = { undone += it },
            onOpenNotSynced = { notSyncedOpened++ },
        ) {}
    }

    private fun change(id: String, stuck: Boolean) =
        QueuedChange(id, "profile.own_fields", if (stuck) "unavailable" else null, stuck)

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
        // iOS order: a queued change reads "waiting" even when its tries failed.
        rule.onNodeWithText("1 change waiting to sync. Tap to see the queue.").performClick()
        rule.onNodeWithTag("offlineSyncQueue.row.a").assertIsDisplayed()
        rule.onNodeWithText("My profile").assertIsDisplayed()
        rule.onNodeWithText("Pending sync").assertIsDisplayed()
        rule.onNodeWithText("unavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't sync after 5 tries.").assertIsDisplayed()
        rule.onNodeWithTag("offlineSyncQueue.retryEntry").performClick()
        rule.onNodeWithTag("offlineSyncQueue.discardEntry").performClick()
        assertEquals(listOf("a"), retried)
        assertEquals(listOf("a"), discarded)
    }

    @Test fun aRefusalIsToldOnce() {
        val entry = OutboxEntry("a", "profile.own_fields", "partialUpdate", "o", "u", "users/u", kotlinx.serialization.json.JsonObject(emptyMap()), 0L)
        frame(OfflineSyncUi(refused = listOf(RefusedReplay(entry, "This was deleted on another device.", 0L)), refusedTitle = "Change not saved"))
        rule.onNodeWithText("Change not saved").assertIsDisplayed()
        rule.onNodeWithText("This was deleted on another device.").assertIsDisplayed()
        rule.onNodeWithTag("offlineBanner.refusedOK").performClick()
        assertEquals(listOf("a"), acknowledged)
    }

    /** No title from the rulebook (`LATE_REFUSAL_TITLE`): the reason is still told, under the usual line and not words of the app's own. */
    @Test fun aRefusalWithoutTheRulebooksTitleIsStillTold() {
        val entry = OutboxEntry("a", "profile.own_fields", "partialUpdate", "o", "u", "users/u", kotlinx.serialization.json.JsonObject(emptyMap()), 0L)
        frame(OfflineSyncUi(refused = listOf(RefusedReplay(entry, "This was deleted on another device.", 0L))))
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithText("This was deleted on another device.").assertIsDisplayed()
    }

    /** The title is still on its way: no alert yet, and never "Couldn't load the rules" first. */
    @Test fun aRefusalWaitsForItsTitle() {
        val entry = OutboxEntry("a", "profile.own_fields", "partialUpdate", "o", "u", "users/u", kotlinx.serialization.json.JsonObject(emptyMap()), 0L)
        val asked = OfflineSyncUi(refused = listOf(RefusedReplay(entry, "This was deleted on another device.", 0L)), refusedTitleAwaited = true)
        var ui by mutableStateOf(asked)
        rule.setContent { OfflineFrame(ui = ui, pendingSyncLabel = "Pending sync", onRetryNow = {}, onRetry = {}, onDiscard = {}, onAcknowledge = {}) {} }
        rule.onNodeWithText("Couldn't load the rules — try again").assertDoesNotExist()
        rule.onNodeWithTag("offlineBanner.refusedOK").assertDoesNotExist()
        ui = asked.copy(refusedTitle = "Change not saved", refusedTitleAwaited = false)
        rule.onNodeWithText("Change not saved").assertIsDisplayed()
        rule.onNodeWithText("This was deleted on another device.").assertIsDisplayed()
    }

    // MARK: - Bookings (wave 3 slice 2)

    private fun booking(id: String, operation: String, collection: String = "bookings") =
        QueuedChange(id, "booking.x", null, false, operation, collection)

    @Test fun aQueuedDeleteOffersUndoDelete() {
        frame(OfflineSyncUi(changes = listOf(booking("d1", OutboxOperation.BOOKING_DELETE, "managerSiteBookings"))))
        rule.onNodeWithTag("offlineBanner.waiting").performClick()
        rule.onNodeWithText("Delete schedule booking").assertIsDisplayed()
        rule.onNodeWithTag("offlineSyncQueue.undoReplace").assertDoesNotExist()
        rule.onNodeWithTag("offlineSyncQueue.undoDelete").performClick()
        assertEquals(listOf("d1"), undone)
    }

    @Test fun aQueuedReplaceOffersUndoReplace() {
        frame(OfflineSyncUi(changes = listOf(booking("r1", OutboxOperation.BOOKING_REPLACE))))
        rule.onNodeWithTag("offlineBanner.waiting").performClick()
        rule.onNodeWithText("Replace booking").assertIsDisplayed()
        rule.onNodeWithTag("offlineSyncQueue.undoReplace").performClick()
        assertEquals(listOf("r1"), undone)
    }

    @Test fun anEditHasNoUndo() {
        frame(OfflineSyncUi(changes = listOf(booking("e1", OutboxOperation.BOOKING_SAVE))))
        rule.onNodeWithTag("offlineBanner.waiting").performClick()
        rule.onNodeWithText("Labour booking").assertIsDisplayed()
        rule.onNodeWithTag("offlineSyncQueue.undoDelete").assertDoesNotExist()
        rule.onNodeWithTag("offlineSyncQueue.undoReplace").assertDoesNotExist()
    }

    /** iOS: the red row first, with the rulebook's words; a tap opens "Not synced". */
    @Test fun theNotSyncedBannerOpensThePage() {
        frame(OfflineSyncUi(notSyncedCount = 2, notSyncedTitle = "Not synced", notSyncedBanner = "Some changes from this phone were not synced. Tap to see what happened."))
        rule.onNodeWithTag("offlineBanner.notSynced").assertIsDisplayed()
        rule.onNodeWithText("Some changes from this phone were not synced. Tap to see what happened.").performClick()
        assertEquals(1, notSyncedOpened)
    }

    @Test fun theSyncListOpensNotSynced() {
        frame(OfflineSyncUi(changes = listOf(change("a", false)), notSyncedCount = 2, notSyncedTitle = "Not synced"))
        rule.onNodeWithTag("offlineBanner.notSynced").assertDoesNotExist()
        rule.onNodeWithTag("offlineBanner.waiting").performClick()
        rule.onNodeWithText("Not synced (2)").performClick()
        assertEquals(1, notSyncedOpened)
    }

    private val row = OfflineSyncResultRow(
        id = "x1",
        title = "Delete: Tue 24 Nov · FULL DAY",
        detail = "Changed on another device — not deleted",
        whenText = "Today 09:14",
        dayKey = "2026-11-24",
        openDayLabel = "Open day",
        dismissLabel = "Got it",
    )
    private val texts = OfflineSyncResultTexts("Not synced", "banner", "Everything on this phone has synced.")

    @Test fun notSyncedShowsTheRulebooksRows() {
        val opened = mutableListOf<String>()
        val gotIt = mutableListOf<String>()
        var done = false
        rule.setContent {
            NotSyncedPage(NotSyncedUi.Ready(texts, listOf(row)), onOpenDay = { opened += it }, onGotIt = { gotIt += it }, onDone = { done = true })
        }
        rule.onNodeWithTag("notSynced.title").assertIsDisplayed()
        rule.onNodeWithText("Delete: Tue 24 Nov · FULL DAY").assertIsDisplayed()
        rule.onNodeWithText("Changed on another device — not deleted").assertIsDisplayed()
        rule.onNodeWithText("Today 09:14").assertIsDisplayed()
        rule.onNodeWithTag("notSynced.x1.openDay").performClick()
        rule.onNodeWithTag("notSynced.x1.gotIt").performClick()
        rule.onNodeWithTag("notSynced.done").performClick()
        assertEquals(listOf("2026-11-24"), opened)
        assertEquals(listOf("x1"), gotIt)
        assertTrue(done)
    }

    /** 1.198.0 (P953): a new booking refused in a company that is not open: its real reason, "Got it" and no "Open day". */
    @Test fun aRefusedNewBookingOfAnotherCompanySaysWhy() {
        val gotIt = mutableListOf<String>()
        val refused = row.copy(id = "c1", title = "You tried to book Mon 14 Dec · C1 Yard · 08:00–16:30", detail = "You are no longer in that company", dayKey = null)
        rule.setContent { NotSyncedPage(NotSyncedUi.Ready(texts, listOf(refused, row)), {}, { gotIt += it }, {}) }
        rule.onNodeWithText("You tried to book Mon 14 Dec · C1 Yard · 08:00–16:30").assertIsDisplayed()
        rule.onNodeWithText("You are no longer in that company").assertIsDisplayed()
        rule.onNodeWithTag("notSynced.c1.openDay").assertDoesNotExist()
        rule.onNodeWithTag("notSynced.x1.openDay").assertIsDisplayed()
        rule.onNodeWithTag("notSynced.c1.gotIt").performClick()
        assertEquals(listOf("c1"), gotIt)
    }

    @Test fun aRowWithoutADayHasNoOpenDay() {
        rule.setContent { NotSyncedPage(NotSyncedUi.Ready(texts, listOf(row.copy(dayKey = null))), {}, {}, {}) }
        rule.onNodeWithTag("notSynced.x1.openDay").assertDoesNotExist()
        rule.onNodeWithTag("notSynced.x1.gotIt").assertIsDisplayed()
    }

    @Test fun notSyncedEmptyAndNoRules() {
        rule.setContent { NotSyncedPage(NotSyncedUi.Ready(texts, emptyList()), {}, {}, {}) }
        rule.onNodeWithText("Everything on this phone has synced.").assertIsDisplayed()
    }

    @Test fun notSyncedWithoutTheRulesSaysSo() {
        rule.setContent { NotSyncedPage(NotSyncedUi.NoRules, {}, {}, {}) }
        rule.onNodeWithTag("notSynced.rulesUnavailable").assertIsDisplayed()
    }

    // MARK: - The phone conditions (launch checklist 6.7)

    /** The page behind the banner, in the app's page colour. */
    @Composable
    private fun OnPage(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().background(PPInk.Page)) { content() }

    @Test fun everyBannerRowUnderEachCondition() {
        val waiting = listOf(change("a", false), change("b", false))
        val rows = listOf(
            "offlineBanner" to OfflineSyncUi(online = false),
            "offlineBanner" to OfflineSyncUi(online = false, changes = waiting),
            "offlineBanner.syncing" to OfflineSyncUi(syncing = true, changes = waiting),
            "offlineBanner.waiting" to OfflineSyncUi(changes = waiting),
        )
        var shown by mutableStateOf(rows.first().second)
        rule.showUnderEachCondition(content = { OnPage { OfflineBanner(shown, onOpenQueue = {}) } }) { condition ->
            rows.forEach { (tag, ui) ->
                rule.runOnIdle { shown = ui }
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
        }
    }

    @Test fun theNotSyncedBannerUnderEachCondition() {
        val words = "Some changes from this phone were not synced. Tap to see what happened."
        rule.showUnderEachCondition(content = { OnPage { NotSyncedBanner(words, onOpen = {}) } }) { condition ->
            rule.onNodeWithTag("offlineBanner.notSynced").assertUsable()
            rule.assertTextsNotCut("offlineBanner.notSynced")
            if (condition.dark) rule.textOf("offlineBanner.notSynced").assertStandsOutInDark()
        }
    }

    @Test fun notSyncedUnderEachCondition() {
        val rows = listOf(row, row.copy(id = "x2", dayKey = null))
        rule.showUnderEachCondition(content = { NotSyncedPage(NotSyncedUi.Ready(texts, rows), {}, {}, {}) }) { condition ->
            rule.onNodeWithTag("notSynced.done").assertUsable()
            rule.assertTextsNotCut("notSynced.title")
            rule.assertTextsNotCut("notSynced.done")
            for (id in listOf("x1", "x2")) {
                rule.assertTextsNotCut("notSynced.$id")
                rule.onNodeWithTag("notSynced.$id.gotIt").assertUsable()
            }
            rule.onNodeWithTag("notSynced.x1.openDay").assertUsable()
            if (condition.dark) rule.textOf("notSynced.x1.openDay").assertStandsOutInDark()
        }
    }

    private class FakeQueue(count: Int) : SignOutQueue {
        override val waiting: StateFlow<Int> = MutableStateFlow(count)
        override val finishing: StateFlow<Boolean> = MutableStateFlow(false)
        override val askAgain: Flow<Unit> = emptyFlow()
        var synced = false
        var discarded = false
        override fun syncNow() { synced = true }
        override fun signOutAnyway() { discarded = true }
    }

    private var signedOut = false

    private fun signOut(queue: SignOutQueue) = rule.setContent {
        CompositionLocalProvider(LocalSignOutQueue provides queue) { SignOutButton("settings", onSignOut = { signedOut = true }) }
    }

    @Test fun signOutWithChangesWaitingWarnsAndSyncsFirst() {
        val queue = FakeQueue(count = 2)
        signOut(queue)
        rule.onNodeWithTag("settings.signOut").performClick()
        rule.waitForSignOutQuestion("settings")
        rule.onNodeWithText("You have 2 changes waiting to sync. Signing out will discard them.").assertIsDisplayed()
        rule.onNodeWithTag("settings.syncNow").performClick()
        rule.waitUntil(5_000) { queue.synced }
    }

    @Test fun signOutAnywayDiscards() {
        val queue = FakeQueue(count = 1)
        signOut(queue)
        rule.onNodeWithTag("settings.signOut").performClick()
        rule.waitForSignOutQuestion("settings")
        rule.onNodeWithText("You have 1 change waiting to sync. Signing out will discard it.").assertIsDisplayed()
        rule.onNodeWithTag("settings.signOutAnyway").performClick()
        rule.waitUntil(5_000) { queue.discarded }
    }

    /** An engine that never answers (iOS has no such state; Android's engine can fail or be unsupported). */
    private object NoRulesEngine : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Failed("test: no rules"))
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("test: no rules")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { RuleAnswer.NoAnswer("test: no rules") }
    }

    private fun signOutWithoutRules(queue: SignOutQueue) = rule.setContent {
        CompositionLocalProvider(LocalSignOutQueue provides queue, LocalSignOutEngine provides NoRulesEngine) {
            SignOutButton("settings", onSignOut = { signedOut = true })
        }
    }

    /**
     * Review of PR #243: with no rulebook answer and changes waiting, the question still opens ("Couldn't load the rules
     * — try again") and keeps Sync now and Sign out anyway (Android's fallback labels): a sign-out is never blocked.
     */
    @Test fun withoutTheRulesChangesWaitingCanStillBeDiscarded() {
        val queue = FakeQueue(count = 2)
        signOutWithoutRules(queue)
        rule.onNodeWithTag("settings.signOut").performClick()
        rule.onNodeWithText(NO_RULES).assertIsDisplayed()
        rule.onNodeWithTag("settings.syncNow").assertIsDisplayed()
        rule.onNodeWithText("Sign out anyway").assertIsDisplayed()
        rule.onNodeWithTag("settings.signOutAnyway").performClick()
        rule.waitUntil(5_000) { queue.discarded }
    }

    @Test fun withoutTheRulesNothingWaitingCanStillSignOut() {
        signOutWithoutRules(NoSignOutQueue)
        rule.onNodeWithTag("settings.signOut").performClick()
        rule.onNodeWithText(NO_RULES).assertIsDisplayed()
        rule.onNodeWithTag("settings.signOutConfirm").performClick()
        assertTrue(signedOut)
    }

    @Test fun signOutWithNothingWaitingAsksAsBefore() {
        signOut(NoSignOutQueue)
        rule.onNodeWithTag("settings.signOut").performClick()
        rule.waitForSignOutQuestion("settings")
        rule.onNodeWithText("Are you sure you want to sign out?").assertIsDisplayed()
        rule.onNodeWithTag("settings.signOutConfirm").performClick()
        assertTrue(signedOut)
    }
}
