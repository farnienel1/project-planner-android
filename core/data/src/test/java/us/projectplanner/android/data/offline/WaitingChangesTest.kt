package us.projectplanner.android.data.offline

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
import us.projectplanner.android.rulebook.OfflineSyncResultReason

/**
 * RULEBOOK §2 "Signed out by the app" (1.190.0, point 46): what happens to changes waiting on a phone that several people sign
 * in to. One account's change is never shown to, sent as or removed by another, and none goes without a word. The rules' real
 * answers are asked in core/rulebook KeepingWorkRulesTest.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WaitingChangesTest {
    private val engine = CannedEngine(cannedWaitingRules + cannedBookingRules)
    private val sink = FakeSink()
    private val file = MemoryOutboxFile()
    private val store = OutboxStore(engine, file, Dispatchers.Unconfined)
    private val results = OfflineSyncResultStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private var openCompany: String? = "o1"
    private var companies: List<String>? = null
    private var now = 1_000L

    private fun TestScope.replayer(rules: CannedEngine = engine) = OutboxReplayer(
        store, FirestoreWriter(rules, sink, PendingWrites(), waitMillis = 1_000), rules, backgroundScope, results = results,
        waiting = WaitingChanges(rules, { openCompany }, { companies }, now = { now }),
    ) { now }

    private fun name(value: String) = JsonObject(mapOf("firstName" to JsonPrimitive(value)))

    /** Ann's name typed without a signal, over "Old". */
    private fun mine(id: String = "a", path: String = "users/u1", company: String = "o1") = partialEntry(path = path, id = id, organizationId = company, before = mapOf("firstName" to "Old"))

    private fun reasons() = results.records.value.map { it.id to it.reason }

    @Test fun anothersChangeIsNeverShownCountedSentOrRemoved() = runTest {
        val r = replayer()
        store.enqueue(mine())
        r.signedIn("u1")
        assertEquals(1, r.keepForLater())
        r.signedIn("u2")
        assertTrue(store.entries.value.isEmpty())
        store.enqueue(partialEntry(id = "b", path = "users/u2", userId = "u2"))
        assertEquals("only their own", listOf("b"), store.entries.value.map { it.id })
        assertEquals(1, r.replay("u2").synced)
        assertEquals(listOf("users/u2"), sink.written.map { it.first })
        store.enqueue(partialEntry(id = "c", path = "users/u2", userId = "u2"))
        r.signedOutByPerson()
        assertEquals("only what they made goes", listOf("a"), store.everyEntry.value.map { it.id })
        assertEquals(1_000L, store.everyEntry.value.single().keptSinceMs)
    }

    /** Saved again to the same account on another start of the app: the file says when it was put aside, and by whose sign-out. */
    @Test fun whatIsKeptSurvivesTheAppClosing() = runTest {
        val r = replayer()
        store.enqueue(mine())
        r.putAside("u1", null)
        now = 5_000L
        r.putAside(null, null)
        val again = OutboxStore(engine, file, Dispatchers.Unconfined).also { it.showOnly("u1"); it.load() }
        assertEquals(listOf(1_000L to true), again.entries.value.map { it.keptSinceMs to it.kept })
    }

    @Test fun backInTimeItIsSentOverWhatThePhoneHadShown() = runTest {
        sink.docs["users/u1"] = name("Old")
        val r = replayer()
        store.enqueue(mine())
        r.putAside("u1", null)
        now += KEPT_DAYS_MS
        assertEquals(1, r.replay("u1").synced)
        assertEquals("Ann", sink.written.single().second["firstName"])
        assertTrue(store.everyEntry.value.isEmpty() && results.records.value.isEmpty())
    }

    @Test fun oneThatWaitedTooLongIsToldAndNotSent() = runTest {
        sink.docs["users/u1"] = name("Old")
        val r = replayer()
        store.enqueue(mine())
        r.putAside("u1", null)
        now += KEPT_DAYS_MS + 1
        assertEquals(1, r.replay("u1").refused)
        assertEquals(listOf("a" to OfflineSyncResultReason.WAITED_TOO_LONG), reasons())
        assertTrue(sink.written.isEmpty() && store.everyEntry.value.isEmpty())
    }

    @Test fun oneForACompanyTheyLeftIsToldAndOneForAnotherOfTheirsWaits() = runTest {
        companies = listOf("o1", "o2")
        val r = replayer()
        store.enqueue(mine(id = "left", path = "users/x", company = "gone"))
        store.enqueue(mine(id = "later", path = "users/y", company = "o2"))
        r.replay("u1")
        assertEquals(listOf("left" to OfflineSyncResultReason.LEFT_COMPANY), reasons())
        assertEquals(listOf("later"), store.everyEntry.value.map { it.id })
        // Which companies are theirs could not be read: nobody is told that they left one.
        companies = null
        store.enqueue(mine(id = "unknown", path = "users/z", company = "gone"))
        r.replay("u1")
        assertEquals(listOf("later", "unknown"), store.everyEntry.value.map { it.id })
        assertTrue(sink.written.isEmpty())
    }

    /** Somebody else changed or deleted it meanwhile: their work stays, and the person is told. */
    @Test fun oneThatWasOvertakenIsNeverWritten() = runTest {
        for ((server, reason) in listOf(name("Theirs") to OfflineSyncResultReason.CHANGED, null to OfflineSyncResultReason.MISSING)) {
            results.records.value.forEach { results.dismiss(it.id) }
            if (server == null) sink.docs.remove("users/u1") else sink.docs["users/u1"] = server
            val r = replayer()
            store.enqueue(mine())
            r.putAside("u1", null)
            assertEquals(reason, 1, r.replay("u1").refused)
            assertEquals(listOf("a" to reason), reasons())
            assertTrue(store.everyEntry.value.isEmpty())
        }
        // Saved already, by the send whose answer the sign-out cut off: nothing more to write or to say.
        sink.docs["users/u1"] = name("Ann")
        val r = replayer()
        store.enqueue(mine(id = "done"))
        r.putAside("u1", null)
        assertEquals(1, r.replay("u1").synced)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aNewBookingDeletedMeanwhileIsNotMadeAgain() = runTest {
        val r = replayer()
        store.enqueue(saveEntry(savePayload(isCreate = true), id = "new"))
        sink.docs["organizations/o1/deletedBookings/b1"] = JsonObject(mapOf("bookingId" to JsonPrimitive("b1")))
        r.putAside("u1", null)
        assertEquals(1, r.replay("u1").refused)
        assertEquals(listOf("new" to OfflineSyncResultReason.MISSING), reasons())
        assertTrue(sink.written.isEmpty() && sink.batches.isEmpty())
    }

    @Test fun withoutAnAnswerNothingIsSentAndNothingIsLost() = runTest {
        for (silent in listOf("waitingChangesPlan", "keptChangeDecision")) {
            sink.docs["users/u1"] = name("Old")
            val r = replayer(CannedEngine(cannedWaitingRules + cannedBookingRules - silent))
            store.enqueue(mine(id = silent))
            r.signedIn("u1")
            r.keepForLater()
            r.replay("u1")
            assertEquals(silent, listOf(silent), store.everyEntry.value.map { it.id })
            if (silent == "waitingChangesPlan") {
                // Even a sign-out they chose: they were told how many would go, and the rulebook could not say which.
                r.signedOutByPerson()
                assertEquals(silent, listOf(silent), store.everyEntry.value.map { it.id })
            }
            store.removeAll(listOf(silent))
        }
        assertTrue(sink.written.isEmpty())
    }

    /** The server refuses what a signed-out account sends: the change is kept for them, not refused for good. */
    @Test fun oneRefusedWhileTheyAreBeingSignedOutIsKept() = runTest {
        val r = replayer()
        store.enqueue(partialEntry(id = "a"))
        r.signedIn("u1")
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val out = CompletableDeferred<Unit>()
        sink.onUpdate = { r.signedIn(null); out.complete(Unit) }
        val pass = async { r.replay("u1") }
        runCurrent()
        assertTrue(out.isCompleted)
        assertEquals(0, pass.await().refused)
        assertEquals(listOf("a"), store.everyEntry.value.map { it.id })
        assertTrue(results.records.value.isEmpty() && r.refused.value.isEmpty())
    }
}
