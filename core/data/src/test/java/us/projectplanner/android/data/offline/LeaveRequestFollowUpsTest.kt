package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal

/**
 * The replay tells [OutboxFollowUps] when a queued leave request settles (iOS `.offlineOutboxEntrySynced` /
 * `.offlineOutboxEntryRefused`, which release or drop the held approver notices): confirmed at once, confirmed later
 * for a write Firestore held, refused (at once or later), discarded, and never while it is still queued.
 */
class LeaveRequestFollowUpsTest {
    private val engine = CannedEngine(cannedWaitingRules + cannedBookingRules)
    private val sink = FakeSink()
    private val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val told = mutableListOf<Pair<String, Boolean>>()
    private val forgotten = mutableListOf<String>()
    private val followUps = object : OutboxFollowUps {
        override fun settled(entry: OutboxEntry, confirmed: Boolean) {
            told += entry.entityId to confirmed
        }
        override suspend fun forgotten(userId: String) {
            // Takes a moment, as clearing a file does: the sign-out must still wait for it.
            kotlinx.coroutines.delay(10)
            forgotten += userId
        }
    }

    private fun TestScope.replayer() = OutboxReplayer(
        store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
        followUps = followUps, waiting = WaitingChanges(engine, { "o1" }, now = { 42L }),
    ) { 42L }

    private fun leaveEntry(id: String = "l1") = OutboxEntry(
        id = id,
        actionId = "annual_leave.request",
        operation = OutboxOperation.LEAVE_CREATE,
        organizationId = "o1",
        userId = "u1",
        entityId = "H-1",
        payload = Json.encodeToJsonElement(
            DocumentCreatePayload.serializer(),
            DocumentCreatePayload(
                "organizations/o1/holidayBookings/H-1",
                JsonObject(mapOf("id" to JsonPrimitive("H-1"), "startDate" to JsonPrimitive(1_797_811_200_000L))),
                withMetadata = true,
                serverTimeFields = listOf("createdAt", "updatedAt"),
                timestampFields = listOf("startDate"),
                builder = "holidayRequestCreateDocument",
            ),
        ) as JsonObject,
        createdAtMs = 10L,
    )

    @Test fun aRequestTheServerConfirmsReleasesItsNotices() = runTest {
        store.enqueue(leaveEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf("H-1" to true), told)
    }

    @Test fun aRequestFirestoreHoldsIsToldOnlyWhenTheServerConfirmsIt() = runTest {
        sink.answerAtOnce = null
        store.enqueue(leaveEntry())
        replayer().replay("u1")
        assertTrue("still on its way: nothing yet", told.isEmpty())
        sink.finish!!(null)
        testScheduler.runCurrent()
        assertEquals(listOf("H-1" to true), told)
    }

    @Test fun aRefusedRequestDropsItsNotices() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        store.enqueue(leaveEntry())
        assertEquals(ReplayReport(0, 0, 1), replayer().replay("u1"))
        assertEquals(listOf("H-1" to false), told)
    }

    @Test fun aLateRefusalDropsItsNotices() = runTest {
        sink.answerAtOnce = null
        store.enqueue(leaveEntry())
        replayer().replay("u1")
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals(listOf("H-1" to false), told)
    }

    @Test fun aRequestStillQueuedTellsNothing() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        // A create's refusal is final in the canned rule; a passing failure is the rulebook's `false`.
        val passing = CannedEngine(cannedBookingRules + ("replayRefusedIsFinal" to { _ -> JsonPrimitive(false) }))
        store.enqueue(leaveEntry())
        val r = OutboxReplayer(store, FirestoreWriter(passing, sink, PendingWrites(), waitMillis = 1_000), passing, backgroundScope, followUps = followUps) { 42L }
        assertEquals(ReplayReport(0, 1, 0), r.replay("u1"))
        assertTrue(told.isEmpty())
        assertEquals(1, store.entries.value.single().attemptCount)
    }

    @Test fun aDiscardedRequestDropsItsNotices() = runTest {
        store.enqueue(leaveEntry(id = "l9"))
        replayer().discard("l9")
        assertTrue(store.entries.value.isEmpty())
        assertEquals(listOf("H-1" to false), told)
    }

    @Test fun signingOutForgetsThemBeforeItReturns() = runTest {
        store.enqueue(leaveEntry())
        val r = replayer()
        r.signedIn("u1")
        r.signedOutByPerson()
        // Awaited: done before the next account can sign in, so it never wipes that account's held notices.
        assertEquals(listOf("u1"), forgotten)
        assertTrue(told.isEmpty())
    }

    @Test fun aLateConfirmationAfterSignOutTellsNothing() = runTest {
        sink.answerAtOnce = null
        store.enqueue(leaveEntry())
        val r = replayer()
        r.replay("u1")
        r.signedOutByPerson()
        sink.finish!!(null)
        testScheduler.runCurrent()
        assertTrue("nothing is done for the old account", told.isEmpty())
    }

    @Test fun aLateConfirmationForAnotherAccountTellsNothing() = runTest {
        sink.answerAtOnce = null
        store.enqueue(leaveEntry())
        val r = replayer()
        r.replay("u1")
        r.signedIn("u2")
        sink.finish!!(null)
        testScheduler.runCurrent()
        assertTrue(told.isEmpty())
    }

    @Test fun aFollowUpThatFailsNeverStopsThePass() = runTest {
        val throwing = object : OutboxFollowUps {
            override fun settled(entry: OutboxEntry, confirmed: Boolean) = throw IllegalStateException("boom")
        }
        store.enqueue(leaveEntry())
        val r = OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope, followUps = throwing) { 42L }
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
    }
}
