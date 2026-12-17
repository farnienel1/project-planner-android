package us.projectplanner.android.data.write

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The device-owned entry points (RULEBOOK §1: "writes of a field the device itself owns (… this device's push token)"):
 * no trigger is asked, only `users/{uid}`'s push token fields are written, always with the write metadata.
 */
class FirestoreWriterDeviceOwnedTest {
    private fun writer(sink: FakeSink, engine: CannedEngine = CannedEngine(cannedWriteRules)) =
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)

    private val tokens = JsonObject(mapOf("pushTokens" to JsonArray(listOf(JsonPrimitive("t1")))))

    @Test fun aTransactionMergesThePushTokenFieldsWithMetadataWithoutAskingATrigger() = runTest {
        val sink = FakeSink()
        val engine = CannedEngine(cannedWriteRules)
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
        assertEquals(TransactionResult.NotAllowed, writer(sink).deviceOwnedTransaction("u1/private/x") { true })
        assertEquals(TransactionResult.NotAllowed, writer(sink).deviceOwnedTransaction(" ") { true })
        assertEquals(0, sink.transactionRuns)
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
