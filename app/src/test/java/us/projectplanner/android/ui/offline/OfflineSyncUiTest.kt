package us.projectplanner.android.ui.offline

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** The counts are iOS `OfflineOutboxStore.pendingCount` (every entry) and `failedCount` (a last error is set). */
class OfflineSyncUiTest {
    private fun change(id: String, error: String? = null, stuck: Boolean = false) =
        QueuedChange(id, "profile.own_fields", error, stuck)

    @Test fun everyQueuedChangeIsWaitingAndThoseWithAnErrorFailed() {
        val ui = OfflineSyncUi(changes = listOf(change("a"), change("b", "unavailable", stuck = true), change("c", "x")))
        assertEquals(3, ui.pendingCount)
        assertEquals(2, ui.failedCount)
    }

    @Test fun theBannerShowsOfflineSendingOrWithSomethingQueued() {
        assertFalse(OfflineSyncUi().showsBanner)
        assertTrue(OfflineSyncUi(online = false).showsBanner)
        assertTrue(OfflineSyncUi(syncing = true).showsBanner)
        assertTrue(OfflineSyncUi(changes = listOf(change("a"))).showsBanner)
    }

    /** iOS: Undo delete on a queued booking delete, Undo replace on a queued Replace, nothing else. */
    @Test fun onlyABookingDeleteOrReplaceCanBeUndone() {
        assertTrue(QueuedChange("d", "booking.delete", null, false, OutboxOperation.BOOKING_DELETE, "bookings").undoable)
        assertTrue(QueuedChange("r", "booking.replace", null, false, OutboxOperation.BOOKING_REPLACE, "bookings").undoable)
        assertFalse(QueuedChange("e", "booking.edit", null, false, OutboxOperation.BOOKING_SAVE, "bookings").undoable)
        assertFalse(change("p").undoable)
    }

    /** The "Not synced" banner is its own row: it never turns the offline row on. */
    @Test fun theNotSyncedBannerIsSeparate() {
        assertFalse(OfflineSyncUi(notSyncedCount = 1, notSyncedBanner = "Some changes were not synced.").showsBanner)
    }

    // MARK: - When each change was queued (iOS `displayDetail`)

    /** Answers `claimEvidencePhotoStampText` as the real rulebook does for this instant (fixture "London, winter"). */
    private class StampEngine(private val answers: Boolean = true) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return if (answers) RuleAnswer.Value(JsonPrimitive("21 Dec 2026, 14:05")) else RuleAnswer.NoAnswer("no engine")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private val queuedAt = 1_797_861_900_000L // 21 Dec 2026, 14:05 UTC

    @Test fun aWaitingChangeSaysWhenItWasQueuedInTheOrganisationsZone() = runTest {
        val engine = StampEngine()
        val changes = engine.withQueuedTexts(listOf(change("a").copy(queuedAtMs = queuedAt)), "Europe/London")
        assertEquals("21 Dec 2026, 14:05", changes.single().detail)
        assertEquals("claimEvidencePhotoStampText" to JsonArray(listOf(JsonPrimitive(queuedAt), JsonPrimitive("Europe/London"))), engine.asked.single())
    }

    @Test fun aChangeThatFailedSaysWhyInstead() = runTest {
        val engine = StampEngine()
        val changes = engine.withQueuedTexts(
            listOf(change("f", "The server did not answer.").copy(queuedAtMs = queuedAt), change("a").copy(queuedAtMs = queuedAt)),
            "Europe/London",
        )
        assertEquals(listOf("The server did not answer.", "21 Dec 2026, 14:05"), changes.map { it.detail })
        assertEquals("only the change without an error is asked for", 1, engine.asked.size)
    }

    @Test fun withoutAnAnswerOrAnAccountThereIsNoLine() = runTest {
        val waiting = listOf(change("a").copy(queuedAtMs = queuedAt))
        assertNull(StampEngine(answers = false).withQueuedTexts(waiting, "Europe/London").single().detail)
        val engine = StampEngine()
        assertNull(engine.withQueuedTexts(waiting, null).single().detail)
        assertTrue("never the phone's zone", engine.asked.isEmpty())
    }
}
