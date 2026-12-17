package us.projectplanner.android.data.write

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The device-owned entry points (RULEBOOK §1: "writes of a field the device itself owns (… this device's push token)"):
 * no trigger is asked, only `users/{uid}`'s push token fields are written, always with the write metadata.
 */
class FirestoreWriterDeviceOwnedTest {
    /** Canned `isPushTokenPlaceholderUserId` (web pushTokens.ts: a UUID-shaped id). */
    private val rules = cannedWriteRules + mapOf(
        "isPushTokenPlaceholderUserId" to { a: JsonArray ->
            JsonPrimitive(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
                .matches((a[0] as JsonPrimitive).content.trim()))
        },
    )

    private val pending = PendingWrites()

    /** A writer whose signed-in account is [signedIn]. */
    private fun writer(sink: FakeSink, engine: CannedEngine = CannedEngine(rules), signedIn: String? = "u1") =
        FirestoreWriter(engine, sink, pending, waitMillis = 1_000, authUid = { signedIn })

    private val tokens = JsonObject(mapOf("pushTokens" to JsonArray(listOf(JsonPrimitive("t1")))))

    @Test fun aTransactionMergesThePushTokenFieldsWithMetadataWithoutAskingATrigger() = runTest {
        val sink = FakeSink()
        val engine = CannedEngine(rules)
        val result = writer(sink, engine).deviceOwnedTransaction("u1") {
            assertEquals("users/u1", path)
            setMerge(tokens, timestampFields = mapOf("pushTokenUpdatedAt" to 1_000L))
            true
        }
        assertEquals(TransactionResult.Committed(true), result)
        assertTrue("no trigger is asked", "syncWriteAllowed" !in engine.calls)
        val (path, fields) = sink.committedMerges.single()
        assertEquals("users/u1", path)
        assertEquals(
            mapOf(
                "pushTokens" to listOf("t1"),
                "pushTokenUpdatedAt" to "TIMESTAMP(1000)",
                "updatedBy" to "u1",
                "updatedFrom" to "android",
                "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    @Test fun anyOtherFieldWritesNothing() = runTest {
        val sink = FakeSink()
        val result = writer(sink).deviceOwnedTransaction("u1") {
            setMerge(JsonObject(mapOf("role" to JsonPrimitive("admin"))))
        }
        assertEquals(TransactionResult.NotAllowed, result)
        assertTrue(sink.committedMerges.isEmpty())
    }

    @Test fun aBodyWithNoRulebookAnswerWritesNothing() = runTest {
        val sink = FakeSink()
        val result = writer(sink).deviceOwnedTransaction("u1") { noAnswer() }
        assertEquals(TransactionResult.RulesUnavailable, result)
        assertTrue(sink.committedMerges.isEmpty())
    }

    @Test fun noMetadataAnswerWritesNothing() = runTest {
        val sink = FakeSink()
        val result = writer(sink, CannedEngine(emptyMap())).deviceOwnedTransaction("u1") { setMerge(tokens); true }
        assertEquals(TransactionResult.RulesUnavailable, result)
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun aPathLikeUidIsRefused() = runTest {
        val sink = FakeSink()
        assertEquals(TransactionResult.NotAllowed, writer(sink, signedIn = "u1/private/x").deviceOwnedTransaction("u1/private/x") { true })
        assertEquals(TransactionResult.NotAllowed, writer(sink, signedIn = " ").deviceOwnedTransaction(" ") { true })
        assertEquals(0, sink.transactionRuns)
    }

    /** Only the account signed in now: never another uid, never with nobody signed in (M2 of the review). */
    @Test fun anotherAccountsDocumentIsRefused() = runTest {
        val sink = FakeSink()
        assertEquals(TransactionResult.NotAllowed, writer(sink).deviceOwnedTransaction("u2") { setMerge(tokens); true })
        assertEquals(TransactionResult.NotAllowed, writer(sink, signedIn = null).deviceOwnedTransaction("u1") { setMerge(tokens); true })
        assertEquals(WriteResult.NotAllowed, writer(sink).deviceOwnedArrayRemove("u2", "pushTokens", listOf("t1")))
        assertEquals(WriteResult.NotAllowed, writer(sink, signedIn = null).deviceOwnedArrayRemove("u1", "pushTokens", listOf("t1")))
        assertEquals(0, sink.transactionRuns)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aPlaceholderIdIsRefusedEvenWhenSignedIn() = runTest {
        val sink = FakeSink()
        val placeholder = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
        assertEquals(TransactionResult.NotAllowed, writer(sink, signedIn = placeholder).deviceOwnedTransaction(placeholder) { true })
        assertEquals(WriteResult.NotAllowed, writer(sink, signedIn = placeholder).deviceOwnedArrayRemove(placeholder, "pushTokens", listOf("t")))
        assertEquals(0, sink.transactionRuns)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noPlaceholderAnswerWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(TransactionResult.RulesUnavailable, writer(sink, CannedEngine(cannedWriteRules)).deviceOwnedTransaction("u1") { true })
        assertEquals(0, sink.transactionRuns)
    }

    /** A removal past its wait is left to Firestore without a Pending sync mark the next account could see (L3). */
    @Test fun aTimedOutRemovalMarksNothingPending() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val result = writer(sink).deviceOwnedArrayRemove("u1", "pushTokens", listOf("t1"), wait = 100)
        assertEquals(WriteResult.PendingSync, result)
        assertFalse(pending.isPending("users/u1"))
    }

    @Test fun pendingWritesAreAwaitedWithinTheLimit() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val w = writer(sink)
        w.deviceOwnedArrayRemove("u1", "pushTokens", listOf("t1"), wait = 100)
        assertEquals(false, w.awaitPendingWrites(500))
        sink.deliverHeld()
        assertEquals(true, w.awaitPendingWrites(500))
    }

    @Test fun anArrayRemoveIsAPartialUpdateWithMetadata() = runTest {
        val sink = FakeSink()
        val result = writer(sink).deviceOwnedArrayRemove("u1", "pushTokens", listOf("now", "before"))
        assertEquals(WriteResult.Saved, result)
        val (path, fields) = sink.written.single()
        assertEquals("users/u1", path)
        assertTrue(sink.sets.isEmpty())
        assertEquals(
            mapOf(
                "pushTokens" to ArrayRemoveMarker(listOf("now", "before")),
                "updatedBy" to "u1",
                "updatedFrom" to "android",
                "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    @Test fun anArrayRemoveOfAnotherFieldOrNothingWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(WriteResult.NotAllowed, writer(sink).deviceOwnedArrayRemove("u1", "permissions", listOf("x")))
        assertEquals(WriteResult.NothingToWrite, writer(sink).deviceOwnedArrayRemove("u1", "pushTokens", emptyList()))
        assertTrue(sink.written.isEmpty())
    }
}
