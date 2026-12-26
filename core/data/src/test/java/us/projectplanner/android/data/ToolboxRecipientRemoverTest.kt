package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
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
 * Taking one person off a talk still waiting for its time (known issue #580, iOS `removeRecipient`) with a stand-in
 * engine whose answers copy web lib/canonical recordsDocuments.ts for these inputs; the real ones run in core/rulebook
 * `HealthSafetyUploadRulesTest` and, against the security rules, in `HealthSafetyUploadRulesEmulatorTest`.
 */
class ToolboxRecipientRemoverTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun JsonElement.key() = jsonPrimitive.content.trim().lowercase()

    /** The issues and signatures `healthSafetyIssueStatus` was asked about. */
    private val asked = mutableListOf<JsonArray>()
    private var status = "scheduled"

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedTakeBack + mapOf(
        "healthSafetyDocumentIds" to { _ -> JsonArray(listOf(JsonPrimitive("healthSafety_projects_p1"))) },
        "normalizeDocumentId" to { a -> JsonPrimitive(a[0].key()) },
        "parseHealthSafetyDocument" to { a ->
            JsonObject(a[0].jsonObject + ("issues" to JsonArray((a[0].jsonObject["issues"] as? JsonArray).orEmpty().map { row ->
                val publishAt = row.jsonObject["publishAt"]?.jsonObject?.get("seconds")?.jsonPrimitive?.content?.toLong()
                JsonObject(row.jsonObject + ("publishAtMs" to JsonPrimitive(publishAt?.let { it * 1_000 })))
            })))
        },
        "healthSafetyIssueStatus" to { a ->
            asked += a
            // recordsDocuments.ts: this issue's rows only, ids compared without case; complete when everybody has signed.
            val issue = a[0].jsonObject
            val own = a[1].jsonArray.map { it.jsonObject }.filter { it["issueId"]!!.key() == issue["id"]!!.key() }
            val signed = own.filter { it["status"]!!.key() == "signed" }.map { it["userId"]!!.key() }.toSet()
            val wanted = (issue["recipientUserIds"]!!.jsonArray.map { it.key() } + own.map { it["userId"]!!.key() }).toSet()
            JsonPrimitive(if (wanted.isNotEmpty() && signed.containsAll(wanted)) "complete" else status)
        },
        "healthSafetyDocumentWriteFields" to { a -> JsonObject(mapOf("set" to a[1], "remove" to JsonArray(emptyList()))) },
        "healthSafetySignatureRemovalWrites" to { a ->
            val wanted = a[1].jsonArray.single().jsonObject
            fun matches(row: JsonElement) = row.jsonObject["issueId"]!!.key() == wanted["issueId"]!!.key() && row.jsonObject["userId"]!!.key() == wanted["userId"]!!.key()
            val stored = a[0].jsonObject
            val records = (stored["signatureRecords"] as? JsonObject).orEmpty().filterValues(::matches).keys
            val rows = (stored["signatures"] as? JsonArray).orEmpty()
            val kept = rows.filterNot(::matches)
            val pictures = rows.filter(::matches).mapNotNull { it.jsonObject["signatureImageId"]?.jsonPrimitive?.content }
            if (records.isEmpty() && kept.size == rows.size) JsonNull
            else JsonObject(mapOf(
                "removeFieldPaths" to JsonArray(records.map { JsonArray(listOf(JsonPrimitive("signatureRecords"), JsonPrimitive(it))) }),
                "signatures" to if (kept.size == rows.size) JsonNull else JsonArray(kept),
                "deletePaths" to JsonArray(pictures.map { JsonPrimitive("settings/$it") }),
            ))
        },
    )
    private val sink = FakeSink()
    private val session = Session("u1", "sam@test.example", "o1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val path = "organizations/o1/settings/healthSafety_projects_p1"

    private val stored = json(
        """{
          "issues":[
            {"id":"I0","title":"Hot works","status":"awaiting","recipientUserIds":["Uma"],"issuedAt":{"seconds":1797811200,"nanoseconds":0}},
            {"id":"I1","title":"Ladders","status":"scheduled","recipientUserIds":["Uma","Vic"],"publishAt":{"seconds":1797900000,"nanoseconds":0},"webOnly":1}
          ],
          "signatures":[
            {"id":"S0","issueId":"I0","userId":"Uma","status":"pending"},
            {"id":"S1","issueId":"I1","userId":"Uma","status":"pending"},
            {"id":"S2","issueId":"I1","userId":"Vic","status":"pending"}
          ],
          "signatureRecords":{"i1__uma":{"issueId":"I1","userId":"Uma"},"i1__vic":{"issueId":"I1","userId":"Vic"}}
        }""",
    )

    private fun remover(answers: Map<String, (JsonArray) -> JsonElement> = rules): ToolboxRecipientRemover {
        val engine = CannedEngine(answers)
        return ToolboxRecipientRemover(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), nowMs = { 1_797_850_000_000 })
    }

    @Suppress("UNCHECKED_CAST")
    private fun rows(fields: Map<String, Any?>, name: String) = fields[name] as List<Map<String, Any?>>

    @Test fun thePersonAndTheirSignatureLeaveThatTalkOnly() = runTest {
        sink.docs[path] = stored
        assertEquals(IssueRemoveOutcome.Saved, remover().remove(session, "p1", false, "i1", "uma"))
        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(setOf("issues", "signatures", "signatureRecords.i1__uma", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("DELETE", fields["signatureRecords.i1__uma"])
        assertEquals("the other talk and their signature on it stay", listOf("S0", "S2"), rows(fields, "signatures").map { it["id"] })
        assertEquals(
            listOf(
                mapOf("id" to "I0", "title" to "Hot works", "status" to "awaiting", "recipientUserIds" to listOf("Uma"), "issuedAt" to "TIMESTAMP(1797811200000)"),
                mapOf("id" to "I1", "title" to "Ladders", "status" to "scheduled", "recipientUserIds" to listOf("Vic"), "publishAt" to "TIMESTAMP(1797900000000)", "webOnly" to 1L),
            ),
            rows(fields, "issues"),
        )
        assertEquals("android", fields["updatedFrom"])
        // The status is asked of the issue as it will be, with the signatures that are left.
        val (issue, signatures) = asked.last()
        assertEquals(listOf("Vic"), issue.jsonObject["recipientUserIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("S0", "S2"), signatures.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    @Test fun theStatusIsTheRulebooks() = runTest {
        status = "awaiting"
        sink.docs[path] = stored
        remover().remove(session, "p1", false, "I1", "Uma")
        assertEquals("awaiting", rows(sink.committedUpdates.single().second, "issues")[1]["status"])
    }

    @Test fun someoneNotOnTheTalkOrATalkThatIsGoneWritesNothing() = runTest {
        assertEquals("no document", IssueRemoveOutcome.NothingToRemove, remover().remove(session, "p1", false, "I1", "Uma"))
        sink.docs[path] = stored
        for ((issue, person) in listOf("I1" to "Zoe", "I9" to "Uma", "" to "Uma", "I1" to "")) {
            assertEquals("$issue/$person", IssueRemoveOutcome.NothingToRemove, remover().remove(session, "p1", false, issue, person))
        }
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aTalkThatHasGoneOutKeepsItsPeople() = runTest {
        sink.docs[path] = stored
        assertEquals(IssueRemoveOutcome.Refused("SENT"), remover().remove(session, "p1", false, "I0", "Uma"))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    /** The picture of what they signed before the talk was put back goes in the same save, in the open company. */
    @Test fun theirPictureGoesWithThem() = runTest {
        val picture = "healthSafety_projects_p1_signature_i1__uma"
        sink.docs[path] = JsonObject(stored + ("signatures" to JsonArray(stored["signatures"]!!.jsonArray.map { row ->
            if (row.jsonObject["id"]!!.key() == "s1") JsonObject(row.jsonObject + ("signatureImageId" to JsonPrimitive(picture))) else row
        })))
        assertEquals(IssueRemoveOutcome.Saved, remover().remove(session, "p1", false, "I1", "Uma"))
        assertEquals(listOf("organizations/o1/settings/$picture" to null), sink.committed.single())
    }

    /** Rulebook 1.198.0 (§39): once somebody has signed it the record stays whole, so nobody else comes off it either. */
    @Test fun nobodyComesOffATalkSomebodyHasSigned() = runTest {
        val signatures = stored["signatures"]!!.jsonArray.map { row ->
            if (row.jsonObject["id"]!!.key() == "s1") JsonObject(row.jsonObject + ("status" to JsonPrimitive("signed"))) else row
        }
        sink.docs[path] = JsonObject(stored + ("signatures" to JsonArray(signatures)))
        for (person in listOf("uma", "Vic")) assertEquals(person, IssueRemoveOutcome.Refused("SIGNED"), remover().remove(session, "p1", false, "I1", person))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun noRulesNoWriteAndARefusalSaysWhy() = runTest {
        sink.docs[path] = stored
        for (silent in listOf("healthSafetyDocumentIds", "healthSafetySignatureRemovalWrites", "healthSafetyIssueStatus", "toolboxTalkTakeBackRefusal", "TOOLBOX_TAKE_BACK_COPY", "healthSafetyDocumentWriteFields")) {
            assertEquals(silent, IssueRemoveOutcome.RulesUnavailable, remover(rules - silent).remove(session, "p1", false, "I1", "Uma"))
        }
        assertTrue(sink.committedUpdates.isEmpty())
        sink.transactionErrors += Refusal("permission-denied")
        assertEquals(IssueRemoveOutcome.Failed("refused: permission-denied"), remover().remove(session, "p1", false, "I1", "Uma"))
    }
}
