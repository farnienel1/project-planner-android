package us.projectplanner.android.data.write

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.QualificationLibraryWrite

/**
 * Filling a company's ready-made qualifications (RULEBOOK §1: "seeding a starter library that is missing … creates only
 * documents that do not exist"): no trigger is asked, and nothing but a missing document of that one collection is written.
 */
class FirestoreWriterStarterLibraryTest {
    private val rules = cannedWriteRules + mapOf("isPushTokenPlaceholderUserId" to { _: JsonArray -> JsonPrimitive(false) })
    private val folder = "organizations/org1/qualifications"

    private fun writer(sink: FakeSink, engine: CannedEngine = CannedEngine(rules), signedIn: String? = "u1") =
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, authUid = { signedIn })

    private fun row(id: String, vararg more: Pair<String, JsonPrimitive>) = QualificationLibraryWrite(
        id, JsonObject(mapOf("name" to JsonPrimitive("Name of $id"), "createdAt" to JsonPrimitive(1_000), "updatedAt" to JsonPrimitive(1_000)) + more), listOf("createdAt", "updatedAt"),
    )

    private fun FakeSink.nothingWritten() = docs.isEmpty() && committed.flatten().isEmpty() && committedMerges.isEmpty() && committedUpdates.isEmpty() && written.isEmpty()

    @Test fun aMissingEntryIsMadeAndAStoredOneIsLeftAsItIs() = runTest {
        val sink = FakeSink()
        val renamed = JsonObject(mapOf("name" to JsonPrimitive("Our own name")))
        sink.docs["$folder/A"] = renamed
        val engine = CannedEngine(rules)
        assertEquals(TransactionResult.Committed(Unit), writer(sink, engine).createMissingQualifications("u1", "org1", listOf(row("A"), row("B"))))
        assertEquals(renamed, sink.docs["$folder/A"])
        // Whole, with its times as Timestamps, and no write metadata: the rulebook asks for none.
        assertEquals(
            listOf("$folder/B" to mapOf("name" to "Name of B", "createdAt" to "TIMESTAMP(1000)", "updatedAt" to "TIMESTAMP(1000)")),
            sink.committed.flatten(),
        )
        assertTrue("no trigger is asked", "syncWriteAllowed" !in engine.calls)
        assertTrue("the organisation itself is not written", sink.docs.keys.all { it.startsWith("$folder/") })
        assertTrue(sink.written.isEmpty() && sink.committedMerges.isEmpty() && sink.committedUpdates.isEmpty())
    }

    /**
     * Another phone made the entry after the page read the list: the transaction's own read finds it, and it is left. Two
     * phones at the very same moment: `QualificationsRulesEmulatorTest`.
     */
    @Test fun anEntryThatTurnsUpInBetweenIsLeftAlone() = runTest {
        val sink = FakeSink()
        val theirs = JsonObject(mapOf("name" to JsonPrimitive("Made by another phone")))
        sink.beforeTransaction = { sink.docs["$folder/A"] = theirs }
        assertEquals(TransactionResult.Committed(Unit), writer(sink).createMissingQualifications("u1", "org1", listOf(row("A"))))
        assertEquals(theirs, sink.docs["$folder/A"])
        assertTrue(sink.committed.flatten().isEmpty())
    }

    @Test fun anyOtherPlaceWritesNothing() = runTest {
        for ((org, id) in listOf("org1" to "A/private/x", "org1" to " ", "org1/projects/p1" to "A", "" to "A")) {
            val sink = FakeSink()
            assertEquals("$org, $id", TransactionResult.NotAllowed, writer(sink).createMissingQualifications("u1", org, listOf(row("B"), row(id))))
            assertTrue("$org, $id", sink.transactionRuns == 0 && sink.nothingWritten())
        }
        val dotted = FakeSink()
        assertEquals(TransactionResult.NotAllowed, writer(dotted).createMissingQualifications("u1", "org1", listOf(row("A"), row("B", "a.b" to JsonPrimitive(1)))))
        assertTrue(dotted.nothingWritten())
    }

    @Test fun moreThanABatchHoldsWritesNothing() = runTest {
        val sink = FakeSink()
        val rows = List(FirestoreWriter.MAX_BATCH_OPERATIONS + 1) { row("R$it") }
        assertEquals(TransactionResult.NotAllowed, writer(sink).createMissingQualifications("u1", "org1", rows))
        assertTrue(sink.nothingWritten())
    }

    @Test fun anotherAccountOrNoRuleWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(TransactionResult.NotAllowed, writer(sink, signedIn = "u2").createMissingQualifications("u1", "org1", listOf(row("A"))))
        assertEquals(TransactionResult.NotAllowed, writer(sink, signedIn = null).createMissingQualifications("u1", "org1", listOf(row("A"))))
        assertEquals(TransactionResult.RulesUnavailable, writer(sink, CannedEngine(cannedWriteRules)).createMissingQualifications("u1", "org1", listOf(row("A"))))
        // A time that is no moment is never stored as a number.
        val odd = QualificationLibraryWrite("B", JsonObject(mapOf("name" to JsonPrimitive("B"), "createdAt" to JsonPrimitive("soon"))), listOf("createdAt"))
        assertEquals(TransactionResult.RulesUnavailable, writer(sink).createMissingQualifications("u1", "org1", listOf(row("A"), odd)))
        assertTrue(sink.nothingWritten())
    }
}
