package us.projectplanner.android.data.offline

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal

/**
 * Taking back a leave request that is still in this phone's queue (known issue #382), and a request whose reply was lost.
 * What is proved: a request that never left the phone is dropped and nothing is sent; one the server may hold is never
 * forgotten without looking; and a stored one is never written a second time over an approval.
 */
class QueuedLeaveTakeBackTest {
    private val engine = CannedEngine(cannedBookingRules)
    private val sink = FakeSink()
    private val file = MemoryOutboxFile()
    private val store = OutboxStore(engine, file, Dispatchers.Unconfined)
    private val told = mutableListOf<Pair<String, Boolean>>()
    private val followUps = object : OutboxFollowUps {
        override fun settled(entry: OutboxEntry, confirmed: Boolean) { told += entry.entityId to confirmed }
    }
    private val path = "organizations/o1/holidayBookings/H-1"
    private val pending = PendingWrites()

    private fun TestScope.replayer(queue: OutboxStore = store) = OutboxReplayer(
        queue, FirestoreWriter(engine, sink, pending, waitMillis = 1_000), engine, backgroundScope, followUps = followUps, takeBackWaitMillis = 5_000,
    )

    private fun leaveEntry() = OutboxEntry(
        id = "l1", actionId = "annual_leave.request", operation = OutboxOperation.LEAVE_CREATE, organizationId = "o1", userId = "u1", entityId = "H-1",
        payload = Json.encodeToJsonElement(
            DocumentCreatePayload.serializer(),
            DocumentCreatePayload(
                path, JsonObject(mapOf("id" to JsonPrimitive("H-1"), "startDate" to JsonPrimitive(1_797_811_200_000L))),
                serverTimeFields = listOf("createdAt", "updatedAt"), timestampFields = listOf("startDate"), builder = "holidayRequestCreateDocument",
            ),
        ) as JsonObject,
        createdAtMs = 10L,
    )

    private suspend fun OutboxReplayer.takeBack() = takeBack("o1", "u1", "h-1", path)

    @Test fun aRequestThatNeverLeftThePhoneIsDroppedAndNothingIsSent() = runTest {
        store.enqueue(leaveEntry())
        val r = replayer()
        assertEquals(QueuedLeaveAnswer.TAKEN_BACK, r.takeBack())
        assertTrue(store.entries.value.isEmpty())
        assertEquals("the approvers' held notice goes with it", listOf("H-1" to false), told)
        assertEquals("the server is not even asked", 0, sink.transactionRuns)
        r.replay("u1")
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anotherAccountsOrAnUnknownRequestIsNotTouched() = runTest {
        store.enqueue(leaveEntry())
        val r = replayer()
        assertEquals(QueuedLeaveAnswer.NOT_QUEUED, r.takeBack("o1", "u2", "H-1", path))
        assertEquals(QueuedLeaveAnswer.NOT_QUEUED, r.takeBack("o2", "u1", "H-1", path))
        assertEquals(QueuedLeaveAnswer.NOT_QUEUED, r.takeBack("o1", "u1", "H-2", path))
        assertEquals(1, store.entries.value.size)
    }

    @Test fun aRequestTheServerStoredWhoseReplyWasLostIsStillToBeDeletedThere() = runTest {
        // The app was closed while the request was being sent: it is still queued, marked as handed over, and stored.
        store.enqueue(leaveEntry())
        store.claim("l1")
        val reopened = OutboxStore(engine, MemoryOutboxFile(file.text), Dispatchers.Unconfined)
        sink.docs[path] = JsonObject(mapOf("status" to JsonPrimitive("approved")))
        assertEquals(QueuedLeaveAnswer.STORED, replayer(reopened).takeBack())
        assertTrue(reopened.entries.value.isEmpty())
    }

    @Test fun aRequestThatMayBeStoredStaysWhenTheServerCannotBeAsked() = runTest {
        store.enqueue(leaveEntry())
        store.claim("l1")
        store.release("l1")
        sink.transactionErrors += Refusal("unavailable")
        assertEquals(QueuedLeaveAnswer.CANNOT_TELL, replayer().takeBack())
        assertEquals("still queued, never forgotten", listOf("l1"), store.entries.value.map { it.id })
        assertTrue(told.isEmpty())
    }

    @Test fun aRequestHandedOverButNotStoredIsDropped() = runTest {
        store.enqueue(leaveEntry())
        store.claim("l1")
        store.release("l1")
        assertEquals(QueuedLeaveAnswer.TAKEN_BACK, replayer().takeBack())
        assertTrue(store.entries.value.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    /** A read the security rules refuse does not say the request is not there: it stays queued and nobody is told it went. */
    @Test fun aRequestWhoseReadIsRefusedIsNotTakenForNotStored() = runTest {
        store.enqueue(leaveEntry())
        store.claim("l1")
        store.release("l1")
        sink.refusesMissingRead = { it == path }
        assertEquals(QueuedLeaveAnswer.CANNOT_TELL, replayer().takeBack())
        assertEquals(listOf("l1"), store.entries.value.map { it.id })
        assertTrue(told.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRequestBeingSentIsWaitedForThenLeftToTheStoredDelete() = runTest {
        store.enqueue(leaveEntry())
        val sending = CompletableDeferred<Unit>()
        assertEquals("l1", store.claim("l1")?.id)
        launch { sending.await(); store.remove("l1"); store.release("l1") }
        val answer = async { replayer().takeBack() }
        runCurrent()
        assertFalse(answer.isCompleted)
        sending.complete(Unit)
        assertEquals("sent meanwhile: the stored one is deleted", QueuedLeaveAnswer.NOT_QUEUED, answer.await())
    }

    @Test fun aSendThatNeverEndsIsNotWaitedForForEver() = runTest {
        store.enqueue(leaveEntry())
        store.claim("l1")
        val answer = async { replayer().takeBack() }
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(QueuedLeaveAnswer.CANNOT_TELL, answer.await())
        assertEquals(1, store.entries.value.size)
    }

    @Test fun aRequestIsMarkedAsHandedOverInTheFileBeforeItIsSent() = runTest {
        store.enqueue(leaveEntry())
        assertFalse(store.entries.value.single().handedOver)
        var savedWhenSent = ""
        sink.onUpdate = { savedWhenSent = file.text.orEmpty() }
        replayer().replay("u1")
        assertTrue(savedWhenSent, "\"handedOver\":true" in savedWhenSent)
        assertTrue(store.entries.value.isEmpty())
    }

    // MARK: - The replay of a request whose reply was lost

    @Test fun aStoredRequestIsConfirmedAndNeverWrittenOverItsApproval() = runTest {
        store.enqueue(leaveEntry())
        val approved = JsonObject(mapOf("status" to JsonPrimitive("approved")))
        sink.docs[path] = approved
        val r = replayer()
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertEquals(approved, sink.docs[path])
        assertEquals("its approvers' held notice goes now", listOf("H-1" to true), told)
        assertTrue(r.refused.value.isEmpty())
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aRequestThatCannotBeCheckedWaits() = runTest {
        store.enqueue(leaveEntry())
        sink.transactionErrors += Refusal("unavailable")
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    // MARK: - A phone with no space left

    /** Told as removed, the request would come back after a restart and be sent: it stays, and the page says it could not be removed. */
    @Test fun onAFullPhoneARequestIsNotSaidToBeTakenBack() = runTest {
        store.enqueue(leaveEntry())
        file.full = true
        val r = replayer()
        assertEquals(QueuedLeaveAnswer.CANNOT_TELL, r.takeBack())
        assertEquals(listOf("l1"), store.entries.value.map { it.id })
        assertTrue(told.isEmpty())
        file.full = false
        assertEquals(QueuedLeaveAnswer.TAKEN_BACK, r.takeBack())
    }

    /** A request that cannot be marked as handed over waits; what is queued after it is still sent. */
    @Test fun onAFullPhoneARequestWaitsAndTheRestIsSent() = runTest {
        store.enqueue(leaveEntry())
        store.enqueue(partialEntry(id = "p1"))
        file.full = true
        val r = replayer()
        assertEquals("the request is counted as waiting", ReplayReport(1, 0, 0, waiting = 1), r.replay("u1"))
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
        assertEquals(listOf("l1" to false), store.entries.value.map { it.id to it.handedOver })
        file.full = false
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertEquals(listOf("H-1" to true), told)
    }
}
