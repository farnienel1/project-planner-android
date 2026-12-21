package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Removing an issued toolbox talk or RAMS (parity A54, iOS `removeIssue` → `saveHealthSafetyData`) with a stand-in
 * engine. The canned answers copy web lib/canonical recordsDocuments.ts (`healthSafetyDocumentWriteFields` with
 * `removedIds`, `healthSafetySignatureRemovalWrites`, `normalizeDocumentId`) for these inputs; core/rulebook
 * HealthSafetySignatureRulesTest runs the real pack on the emulator.
 */
class ToolboxIssueRemoveTest {
    private val documentCalls = mutableListOf<JsonArray>()

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "healthSafetyDocumentIds" to { _ -> JsonArray(listOf(JsonPrimitive("healthSafety_projects_p1"))) },
        "normalizeDocumentId" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) },
        // As the pack: an empty list is written only when every stored row is named in `removedIds`.
        "healthSafetyDocumentWriteFields" to { a ->
            documentCalls += a
            val next = a[1].jsonObject["issues"]!!.jsonArray
            val named = (a.getOrNull(2) as? JsonObject)?.get("removedIds")?.jsonObject?.get("issues")?.jsonArray.orEmpty()
            val set = if (next.isEmpty() && named.isEmpty()) JsonObject(emptyMap()) else JsonObject(mapOf("issues" to next))
            JsonObject(mapOf("set" to set, "remove" to JsonArray(emptyList())))
        },
        // As the pack for these inputs: the issue's entry key and the array without its rows.
        "healthSafetySignatureRemovalWrites" to { a ->
            val stored = a[0].jsonObject
            val issue = a[1].jsonArray[0].jsonObject["issueId"]!!.jsonPrimitive.content.lowercase()
            val records = (stored["signatureRecords"] as? JsonObject).orEmpty().keys.filter { it.startsWith("${issue}__") }
            val rows = (stored["signatures"] as? JsonArray).orEmpty()
            val kept = rows.filter { it.jsonObject["issueId"]!!.jsonPrimitive.content.lowercase() != issue }
            if (records.isEmpty() && kept.size == rows.size) JsonNull
            else JsonObject(mapOf(
                "removeFieldPaths" to JsonArray(records.map { JsonArray(listOf(JsonPrimitive("signatureRecords"), JsonPrimitive(it))) }),
                "signatures" to if (kept.size == rows.size) JsonNull else JsonArray(kept),
            ))
        },
    )
    private val sink = FakeSink()
    private val session = Session("u1", "sam@test.example", "o1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val path = "organizations/o1/settings/healthSafety_projects_p1"

    private fun row(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
    private fun text(value: String) = JsonPrimitive(value)
    private val issuedAt = row("seconds" to JsonPrimitive(1_797_811_200L), "nanoseconds" to JsonPrimitive(0))

    private val stored = row(
        "issues" to JsonArray(listOf(
            row("id" to text("I1"), "title" to text("Ladders"), "status" to text("awaiting")),
            row("id" to text("I2"), "title" to text("Hot works"), "status" to text("awaiting"), "issuedAt" to issuedAt),
        )),
        "signatures" to JsonArray(listOf(
            row("issueId" to text("I1"), "userId" to text("u1"), "status" to text("pending")),
            row("issueId" to text("I2"), "userId" to text("u2"), "status" to text("signed")),
        )),
        "signatureRecords" to row(
            "i1__u1" to row("issueId" to text("I1"), "userId" to text("u1")),
            "i2__u2" to row("issueId" to text("I2"), "userId" to text("u2")),
        ),
    )

    private fun TestScope.signer(engine: CannedEngine = CannedEngine(rules)) =
        ToolboxSigner(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), MutableStateFlow(true), backgroundScope)

    @Test fun theIssueAndItsSignaturesGoInOneUpdate() = runTest {
        sink.docs[path] = stored
        assertEquals(IssueRemoveOutcome.Saved, signer().removeIssue(session, "p1", false, "I1"))
        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        @Suppress("UNCHECKED_CAST")
        val issues = fields["issues"] as List<Map<String, Any?>>
        assertEquals(listOf("I2"), issues.map { it["id"] })
        // The other issue is written back as read, its Timestamp to the second.
        assertEquals("Hot works", issues.single()["title"])
        assertEquals("TIMESTAMP(1797811200000)", issues.single()["issuedAt"])
        @Suppress("UNCHECKED_CAST")
        val signatures = fields["signatures"] as List<Map<String, Any?>>
        assertEquals(listOf("I2"), signatures.map { it["issueId"] })
        assertEquals("DELETE", fields["signatureRecords.i1__u1"])
        assertTrue("signatureRecords.i2__u2" !in fields)
        assertEquals("u1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
    }

    @Test fun theLastIssueIsNamedSoTheEmptyListIsWritten() = runTest {
        sink.docs[path] = row("issues" to JsonArray(listOf(row("id" to text("I1"), "status" to text("awaiting")))))
        assertEquals(IssueRemoveOutcome.Saved, signer().removeIssue(session, "p1", false, "i1"))
        assertEquals(JsonArray(listOf(text("i1"))), documentCalls.single()[2].jsonObject["removedIds"]!!.jsonObject["issues"])
        assertEquals(emptyList<Any?>(), sink.committedUpdates.single().second["issues"])
    }

    @Test fun anIssueAlreadyGoneWritesNothing() = runTest {
        sink.docs[path] = stored
        assertEquals(IssueRemoveOutcome.NothingToRemove, signer().removeIssue(session, "p1", false, "I9"))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun noRulesNoWrite() = runTest {
        sink.docs[path] = stored
        val bare = CannedEngine(cannedWriteRules + mapOf("healthSafetyDocumentIds" to rules.getValue("healthSafetyDocumentIds")))
        assertEquals(IssueRemoveOutcome.RulesUnavailable, signer(bare).removeIssue(session, "p1", false, "I1"))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aRefusalIsShown() = runTest {
        sink.docs[path] = stored
        sink.transactionErrors.addLast(Refusal("permission-denied"))
        val outcome = signer().removeIssue(session, "p1", false, "I1")
        assertTrue(outcome.toString(), outcome is IssueRemoveOutcome.Failed)
    }
}
