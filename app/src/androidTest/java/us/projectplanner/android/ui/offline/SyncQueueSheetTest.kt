package us.projectplanner.android.ui.offline

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.PendingSyncBadge as BookingPendingSyncBadge
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.theme.PPSystem

/**
 * "Changes to sync" (iOS `OfflineSyncQueueSheet`) opened on its own, and the two "Pending sync" chips (iOS
 * `PendingSyncBadge`). `OfflineSyncScreensTest` opens the sheet from the banner and covers Retry / Discard / Undo on a
 * row; this covers the sheet's own states (empty, offline, sending, no rulebook words, "Not synced") and its bar.
 */
@RunWith(AndroidJUnit4::class)
class SyncQueueSheetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private fun show(ui: OfflineSyncUi, label: String? = "Pending sync") = rule.setContent {
        SyncQueueSheet(
            ui = ui,
            pendingSyncLabel = label,
            onRetryNow = { calls += "retryNow" },
            onRetry = { calls += "retry:$it" },
            onDiscard = { calls += "discard:$it" },
            onDismiss = { calls += "dismiss" },
            onUndo = { calls += "undo:$it" },
            onOpenNotSynced = { calls += "notSynced" },
        )
    }

    private fun change(id: String, stuck: Boolean = false) = QueuedChange(id, "profile.own_fields", if (stuck) "unavailable" else null, stuck)

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test fun anEmptyListOnlineSaysNothingIsWaiting() {
        show(OfflineSyncUi())
        rule.onNodeWithText("Changes to sync").assertIsDisplayed()
        rule.onNodeWithTag("offlineSyncQueue.status").assertTextEquals("Online")
        rule.onNodeWithTag("offlineSyncQueue.empty").assertTextEquals("Nothing waiting to sync.")
        rule.onNodeWithText("Waiting to sync").assertDoesNotExist()
        rule.onNodeWithTag("offlineSyncQueue.notSynced").assertDoesNotExist()
    }

    /** iOS `SmartCacheService.pendingSyncCount` counts a submitted site audit beside the queued changes. */
    @Test fun aSiteAuditStillToUploadIsCountedAndSaid() {
        val ui = OfflineSyncUi(siteAudits = 1)
        assertEquals(1, ui.pendingCount)
        assertEquals(2, ui.copy(changes = listOf(change("a"))).pendingCount)
        show(ui)
        rule.onNodeWithTag("offlineSyncQueue.siteAudits").assertTextEquals("1 site audit is waiting to upload. Open it from Site audits.")
        rule.onNodeWithTag("offlineSyncQueue.empty").assertDoesNotExist()
    }

    @Test fun doneAndRetryNowAreNamedButtonsThatCallTheirActions() {
        show(OfflineSyncUi())
        rule.onNodeWithTag("offlineSyncQueue.retryNow").assert(hasRole(Role.Button)).assertTextEquals("Retry now").assertIsEnabled().performClick()
        rule.onNodeWithTag("offlineSyncQueue.done").assert(hasRole(Role.Button)).assertTextEquals("Done").performClick()
        assertEquals(listOf("retryNow", "dismiss"), calls)
    }

    @Test fun offlineEachChangeShowsTheRulebooksPendingSync() {
        show(OfflineSyncUi(online = false, changes = listOf(change("a"), change("b"))))
        rule.onNodeWithTag("offlineSyncQueue.status").assertTextEquals("Offline")
        rule.onNodeWithText("Waiting to sync").assertIsDisplayed()
        rule.onNodeWithTag("offlineSyncQueue.row.a").assertIsDisplayed()
        rule.onNodeWithTag("offlineSyncQueue.row.b").assertIsDisplayed()
        assertEquals(2, rule.onAllNodesWithTagCount("pendingSyncBadge"))
        rule.onNodeWithTag("offlineSyncQueue.empty").assertDoesNotExist()
        // A change still trying has no Retry / Discard yet.
        rule.onNodeWithTag("offlineSyncQueue.retryEntry").assertDoesNotExist()
    }

    /** iOS `displayDetail`: when it was queued, or why the last try failed; without the rulebook's words, neither. */
    @Test fun aWaitingChangeSaysWhenItWasQueuedOrWhyItFailed() {
        show(OfflineSyncUi(changes = listOf(change("a").copy(queuedText = "21 Dec 2026, 14:05"), change("b", stuck = true).copy(queuedText = "21 Dec 2026, 14:05"), change("c"))))
        rule.onNodeWithTag("offlineSyncQueue.row.a.detail").assertTextEquals("21 Dec 2026, 14:05")
        rule.onNodeWithTag("offlineSyncQueue.row.b.detail").assertTextEquals("unavailable")
        rule.onNodeWithTag("offlineSyncQueue.row.c.detail").assertDoesNotExist()
    }

    /** Known issue #53: a booking change names its booking, in the rulebook's words; without them, no line. */
    @Test fun aBookingChangeNamesItsBooking() {
        show(OfflineSyncUi(changes = listOf(change("a").copy(bookingText = "Mon 24 Nov · J-1042 · Station Road · 07:00–16:00"), change("b"))))
        rule.onNodeWithTag("offlineSyncQueue.row.a.booking").assertTextEquals("Mon 24 Nov · J-1042 · Station Road · 07:00–16:00")
        rule.onNodeWithTag("offlineSyncQueue.row.b.booking").assertDoesNotExist()
    }

    /** iOS `.borderless`: "Retry" starts where the row's own words start. */
    @Test fun aShortButtonStartsAtTheRowsTextEdge() {
        show(OfflineSyncUi(changes = listOf(change("a", stuck = true))))
        val words = rule.onNodeWithTag("offlineSyncQueue.row.a.detail").getUnclippedBoundsInRoot().left
        val retry = rule.onNode(hasText("Retry") and hasAnyAncestor(hasTestTag("offlineSyncQueue.retryEntry")), useUnmergedTree = true).getUnclippedBoundsInRoot().left
        assertEquals(words.value, retry.value, 1f)
    }

    @Test fun withoutTheRulebooksWordsThereIsNoChip() {
        show(OfflineSyncUi(changes = listOf(change("a"))), label = null)
        rule.onNodeWithTag("offlineSyncQueue.row.a").assertIsDisplayed()
        rule.onNodeWithTag("pendingSyncBadge").assertDoesNotExist()
    }

    @Test fun whileAPassSendsRetryNowAndTheRowButtonsAreOff() {
        show(OfflineSyncUi(syncing = true, changes = listOf(change("a", stuck = true))))
        rule.onNodeWithTag("offlineSyncQueue.retryNow").assertIsNotEnabled().performClick()
        rule.onNodeWithTag("offlineSyncQueue.retryEntry").assertIsNotEnabled().performClick()
        rule.onNodeWithTag("offlineSyncQueue.discardEntry").assertIsNotEnabled()
        assertTrue(calls.isEmpty())
    }

    @Test fun notSyncedShowsTheRulebooksTitleWithTheCountAndOpensThePage() {
        show(OfflineSyncUi(notSyncedCount = 3, notSyncedTitle = "Not synced"))
        rule.onNodeWithTag("offlineSyncQueue.notSynced").assert(hasRole(Role.Button)).assertTextEquals("Not synced (3)").performClick()
        assertEquals(listOf("notSynced"), calls)
    }

    @Test fun withoutTheRulebooksTitleThereIsNoNotSyncedRow() {
        show(OfflineSyncUi(notSyncedCount = 3, notSyncedTitle = null))
        rule.onNodeWithTag("offlineSyncQueue.notSynced").assertDoesNotExist()
    }

    /** iOS's sections: the status (with "Nothing waiting to sync."), "Not synced (N)", then the waiting changes. */
    @Test fun theSectionsAreInTheIphonesOrder() {
        var ui by mutableStateOf(OfflineSyncUi(notSyncedCount = 1, notSyncedTitle = "Not synced"))
        rule.setContent { SyncQueueSheet(ui, "Pending sync", {}, {}, {}, {}) }
        fun top(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().top
        assertTrue(top("offlineSyncQueue.status") < top("offlineSyncQueue.empty"))
        assertTrue(top("offlineSyncQueue.empty") < top("offlineSyncQueue.notSynced"))
        rule.runOnIdle { ui = ui.copy(changes = listOf(change("a"))) }
        assertTrue(top("offlineSyncQueue.status") < top("offlineSyncQueue.notSynced"))
        assertTrue(top("offlineSyncQueue.notSynced") < top("offlineSyncQueue.section"))
        assertTrue(top("offlineSyncQueue.section") < top("offlineSyncQueue.row.a"))
    }

    // MARK: - The phone conditions (launch checklist 6.7)

    @Test fun theListUnderEachCondition() {
        val delete = QueuedChange(
            "d", "booking.delete", "The server did not answer.", stuck = true,
            operation = OutboxOperation.BOOKING_DELETE, collection = BookingCollection.MANAGER_SCHEDULE,
        )
        val ui = OfflineSyncUi(online = false, changes = listOf(delete, change("a").copy(queuedText = "21 Dec 2026, 14:05", bookingText = "Mon 24 Nov · J-1042 · Station Road · 07:00–16:00")), notSyncedCount = 12, notSyncedTitle = "Not synced")
        rule.showUnderEachCondition(content = {
            // The sheet's own colour behind it.
            Box(Modifier.fillMaxSize().background(PPSystem.GroupedBackground)) { SyncQueueContent(ui, "Pending sync", {}, {}, {}, {}, {}, {}) }
        }) { condition ->
            rule.assertTextsNotCut("offlineSyncQueue.title")
            for (tag in listOf("offlineSyncQueue.done", "offlineSyncQueue.retryNow")) {
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            for (tag in listOf("offlineSyncQueue.status", "offlineSyncQueue.notSynced", "offlineSyncQueue.section")) {
                rule.onNodeWithTag("offlineSyncQueue.list").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
            for (tag in listOf("offlineSyncQueue.undoDelete", "offlineSyncQueue.retryEntry", "offlineSyncQueue.discardEntry")) {
                rule.onNodeWithTag(tag).assertUsable()
            }
            rule.assertTextsNotCut("offlineSyncQueue.row.d")
            rule.assertTextsNotCut("offlineSyncQueue.row.a")
        }
    }

    @Test fun theEmptyListUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            Box(Modifier.fillMaxSize().background(PPSystem.GroupedBackground)) { SyncQueueContent(OfflineSyncUi(), "Pending sync", {}, {}, {}, {}, {}, {}) }
        }) { condition ->
            rule.onNodeWithTag("offlineSyncQueue.empty").assertUsable()
            rule.assertTextsNotCut("offlineSyncQueue.empty")
            if (condition.dark) rule.textOf("offlineSyncQueue.empty").assertStandsOutInDark()
        }
    }

    // MARK: - The chips

    @Test fun bothChipsShowOnlyTheRulebooksWordsAndFitAtTwiceTheFontSize() {
        rule.setContent {
            SmallPhoneLargeFont {
                Column {
                    PendingSyncBadge("Pending sync")
                    BookingPendingSyncBadge("Pending sync", tag = "booking.pendingSync")
                }
            }
        }
        rule.onNodeWithTag("pendingSyncBadge").assertIsDisplayed()
        rule.onNodeWithTag("booking.pendingSync").assertIsDisplayed()
        // The cloud is decoration: TalkBack reads the words only.
        rule.onNodeWithTag("pendingSyncBadge").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        assertEquals(2, rule.onAllNodesWithTextCount("Pending sync"))
    }

    private fun ComposeTestRule.onAllNodesWithTagCount(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeTestRule.onAllNodesWithTextCount(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size
}
