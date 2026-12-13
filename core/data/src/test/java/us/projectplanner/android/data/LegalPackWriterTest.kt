package us.projectplanner.android.data

import com.google.firebase.Timestamp
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.LEGAL_PACK_ACCEPTED_AT_TOKEN

/** The legal pack write through [FirestoreWriter]: the same fields as before the move (plumbing only). */
class LegalPackWriterTest {
    /** The shape web `legalPackAcceptanceWriteFields` answers (lib/canonical/legalPack.ts). */
    private val rules = cannedWriteRules + ("legalPackAcceptanceWriteFields" to { a ->
        val input = a[0].jsonObject
        JsonObject(mapOf(
            "policyAccepted" to JsonPrimitive(true),
            "policyAcceptedAt" to input.getValue("acceptedAt"),
            "legalPackVersion" to input.getValue("version"),
            "legalPackAcceptedAt" to input.getValue("acceptedAt"),
            "updatedBy" to input.getValue("userId"),
            "updatedFrom" to input.getValue("platform"),
        ))
    })

    private fun legal(sink: FakeSink, engine: CannedEngine = CannedEngine(rules)) =
        LegalPackWriter(engine, FirestoreWriter(engine, sink, PendingWrites()))

    private suspend fun LegalPackWriter.acceptNow() = accept("u1", "a@b.test", "Acme", "2026-11", authorisedToBind = true)

    /** Known issue #128: no answer in 20 s keeps the gate with "waiting for the server", then the late answer. */
    @Test fun anAcceptanceTheServerDoesNotAnswerWaitsForItsLateAnswer() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val waiting = legal(sink).acceptNow() as LegalPackWriter.Result.WaitingForServer
        assertEquals(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS, testScheduler.currentTime)
        sink.finish!!(null)
        assertEquals(LegalPackWriter.Result.Saved, waiting.confirmation.outcome())
        val refused = legal(sink).acceptNow() as LegalPackWriter.Result.WaitingForServer
        sink.finish!!(Refusal("permission-denied"))
        assertTrue(refused.confirmation.outcome() is LegalPackWriter.Result.Failed)
    }

    @Test fun itWritesTheBuildersFieldsTheTicksAndTheServerTime() = runTest {
        val sink = FakeSink()
        assertEquals(LegalPackWriter.Result.Saved, legal(sink).acceptNow())
        val (path, fields) = sink.written.single()
        assertEquals("users/u1", path)
        assertEquals(true, fields["policyAccepted"])
        assertTrue(fields["policyAcceptedAt"] is Timestamp)
        assertTrue(fields["legalPackAcceptedAt"] is Timestamp)
        assertEquals("2026-11", fields["legalPackVersion"])
        assertEquals("u1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        assertEquals(
            mapOf(
                "saas" to true, "dpa" to true, "aup" to true, "privacy" to true, "authorisedToBind" to true,
                "organizationName" to "Acme", "email" to "a@b.test", "userId" to "u1",
            ),
            fields["legalAcceptances"],
        )
        assertTrue(fields.values.none { it == LEGAL_PACK_ACCEPTED_AT_TOKEN })
    }

    @Test fun noRulebookAnswerIsRulesUnavailable() = runTest {
        val sink = FakeSink()
        assertEquals(LegalPackWriter.Result.RulesUnavailable, legal(sink, CannedEngine(cannedWriteRules)).acceptNow())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRefusalIsShown() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        assertEquals(LegalPackWriter.Result.Failed("refused: permission-denied"), legal(sink).acceptNow())
    }
}
