package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.StoredDocument

/*
 * Approve and un-approve (wave 4 slice 2), with a stand-in
 * engine and a fake sink. Every canned answer below is what the packed canonical-business.js answered for the same
 * input, run with node (scratch harness): `taskViewerRole` / `canViewStaffWarnings` per role, `offlineAvailability`,
 * `clashApprovalWrites`, `clashDocumentsToRemove` and `parseWarningResolutionDocument`. The real rulebook answers each wrapper on the emulator (core/rulebook
 * WarningActionRulesTest), and web's rules judge the writes on the Firestore emulator (core/data ClashApprovalsRulesEmulatorTest).
 */

private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
private fun JsonElement?.txt(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** The node answers, by input. */
private val nodeAnswers: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "taskViewerRole" to { a ->
        when (a[0].jsonObject["role"].txt()) {
            "admin" -> json("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false}""")
            "manager" -> json("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")
            else -> json("""{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true}""")
        }
    },
    "canViewStaffWarnings" to { a ->
        val r = a[0].jsonObject
        JsonPrimitive(r["isAdmin"]!!.jsonPrimitive.content == "true" || r["isManager"]!!.jsonPrimitive.content == "true")
    },
    "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
    "clashApprovalWrites" to { a ->
        val i = a[0].jsonObject
        when (i["bookingAId"].txt() to i["bookingBId"].txt()) {
            "b1" to "b2" -> json("""{"acceptedClash":{"documentId":"b1|b2","fields":{"bookingAId":"b1","bookingBId":"b2","acceptedByUserId":"u1"}},"resolution":{"documentId":"b1|b2","fields":{"resolutionKey":"b1|b2","status":"approved","resolvedByUserId":"u1"}}}""")
            "b2" to "b3" -> json("""{"acceptedClash":{"documentId":"b2|b3","fields":{"bookingAId":"b2","bookingBId":"b3","acceptedByUserId":"u1"}},"resolution":{"documentId":"b2|b3","fields":{"resolutionKey":"b2|b3","status":"approved","resolvedByUserId":"u1"}}}""")
            // A manager clash with its own key.
            "m1" to "o2" -> json("""{"acceptedClash":{"documentId":"m1|o2","fields":{"bookingAId":"m1","bookingBId":"o2","acceptedByUserId":"u1"}},"resolution":{"documentId":"mgr-clash-u9-2026-12-14-0","fields":{"resolutionKey":"mgr-clash-u9-2026-12-14-0","status":"approved","resolvedByUserId":"u1"}}}""")
            // The same booking twice: no accepted pair.
            else -> json("""{"acceptedClash":null,"resolution":{"documentId":"b1|b1","fields":{"resolutionKey":"b1|b1","status":"approved","resolvedByUserId":"u1"}}}""")
        }
    },
    "clashDocumentsToRemove" to { a ->
        val c = a[0].jsonObject
        when (Triple(c["bookingAId"].txt(), c["bookingBId"].txt(), c["resolutionKey"].txt())) {
            Triple("b1", "b2", null) -> json("""{"acceptedClash":["b1|b2"],"resolution":["b1|b2"]}""")
            Triple("b2", "b3", null) -> json("""{"acceptedClash":["b2|b3"],"resolution":["b2|b3"]}""")
            Triple("b1", "b2", "b1|b3") -> json("""{"acceptedClash":["b1|b2"],"resolution":["b1|b3"]}""")
            // A manager clash with a stored key in another case (node, resolutions [MGR-CLASH-u9-2026-12-14-0]).
            Triple("m1", "o2", "mgr-clash-u9-2026-12-14-0") -> json("""{"acceptedClash":["m1|o2"],"resolution":["mgr-clash-u9-2026-12-14-0","MGR-CLASH-u9-2026-12-14-0"]}""")
            else -> JsonNull
        }
    },
    "parseWarningResolutionDocument" to { a ->
        val id = a[0].jsonPrimitive.content
        json("""{"id":"$id","resolutionKey":"$id","storedKey":"$id","isLegacyKey":false,"status":"approved","resolvedByUserId":"u1","resolvedAtMs":null}""")
    },
)

class ClashApprovalsTest {
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)

    private fun approvals(answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + nodeAnswers) =
        ClashApprovals(CannedEngine(answers), FirestoreWriter(CannedEngine(answers), sink, PendingWrites()), online)

    private fun session(role: String) = Session(
        "u1", null, "orgA", "Acme", "Europe/London", role, JsonObject(emptyMap()),
        JsonObject(mapOf("role" to JsonPrimitive(role))),
    )

    /** An operative cluster of three bookings: b1 overlaps b2, b2 overlaps b3 (`operativeClashGroups` pairs). */
    private val cluster = ClashCard(
        "b1|b3", "operative", "2026-12-14", "Ollie Op", emptyList(),
        pairs = listOf(ClashPair("b1", "b2", "b1|b2"), ClashPair("b2", "b3", "b2|b3")),
    )
    private val managerClash = ClashCard(
        "mgr-clash-u9-2026-12-14-0", "manager", "2026-12-14", "Mia Manager", emptyList(),
        pairs = listOf(ClashPair("m1", "o2", null)), ownKey = "mgr-clash-u9-2026-12-14-0",
    )

    private val org = "organizations/orgA"
    private val metadata = mapOf("updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")

    @Test fun approveWritesEveryPairInOneBatch() = runTest {
        assertEquals(ClashApprovalResult.Saved, approvals().approve(session("manager"), cluster))
        val batch = sink.batches.single()
        assertEquals(listOf(
            SinkOp.SetDoc("$org/acceptedBookingClashes/b1|b2", mapOf("bookingAId" to "b1", "bookingBId" to "b2", "acceptedByUserId" to "u1") + metadata + ("acceptedAt" to "SERVER_TIME"), false),
            SinkOp.SetDoc("$org/warningResolutions/b1|b2", mapOf("resolutionKey" to "b1|b2", "status" to "approved", "resolvedByUserId" to "u1") + metadata + ("resolvedAt" to "SERVER_TIME"), false),
            SinkOp.SetDoc("$org/acceptedBookingClashes/b2|b3", mapOf("bookingAId" to "b2", "bookingBId" to "b3", "acceptedByUserId" to "u1") + metadata + ("acceptedAt" to "SERVER_TIME"), false),
            SinkOp.SetDoc("$org/warningResolutions/b2|b3", mapOf("resolutionKey" to "b2|b3", "status" to "approved", "resolvedByUserId" to "u1") + metadata + ("resolvedAt" to "SERVER_TIME"), false),
        ), batch)
    }

    /** Known issue #67 (4): said as sent before the server is asked, as the iPhone's approve; never when nothing may be written. */
    @Test fun anApprovalSaysItIsSentBeforeTheServerAnswers() = runTest {
        val seen = mutableListOf<Int>()
        approvals().approve(session("manager"), cluster) { seen += sink.batches.size }
        assertEquals(listOf(0), seen)
        approvals().approve(session("operative"), cluster) { seen += -1 }
        online.value = false
        approvals().approve(session("manager"), cluster) { seen += -2 }
        assertEquals(listOf(0), seen)
    }

    @Test fun aManagerClashIsApprovedUnderItsOwnKey() = runTest {
        assertEquals(ClashApprovalResult.Saved, approvals().approve(session("admin"), managerClash))
        assertEquals(
            listOf("$org/acceptedBookingClashes/m1|o2", "$org/warningResolutions/mgr-clash-u9-2026-12-14-0"),
            sink.batches.single().map { it.path },
        )
    }

    @Test fun theSameBookingTwiceWritesOnlyTheResolution() = runTest {
        val odd = cluster.copy(pairs = listOf(ClashPair("b1", "b1", "b1|b1")))
        approvals().approve(session("admin"), odd)
        assertEquals(listOf("$org/warningResolutions/b1|b1"), sink.batches.single().map { it.path })
    }

    @Test fun anOperativeMayNotApproveAndNothingIsWritten() = runTest {
        assertEquals(ClashApprovalResult.NotAllowed, approvals().approve(session("operative"), cluster))
        assertEquals(ClashApprovalResult.NotAllowed, approvals().unapprove(session("operative"), cluster, DecisionsState.Ready(JsonObject(emptyMap()))))
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun offlineIsOnlineOnly() = runTest {
        online.value = false
        assertEquals(ClashApprovalResult.OnlineOnly, approvals().approve(session("admin"), cluster))
        assertEquals(ClashApprovalResult.OnlineOnly, approvals().unapprove(session("admin"), cluster, DecisionsState.Ready(JsonObject(emptyMap()))))
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun noRulebookAnswerWritesNothing() = runTest {
        val missing = cannedWriteRules + nodeAnswers - "clashApprovalWrites"
        assertEquals(ClashApprovalResult.RulesUnavailable, approvals(missing).approve(session("admin"), cluster))
        assertEquals(ClashApprovalResult.RulesUnavailable, approvals(cannedWriteRules + nodeAnswers - "canViewStaffWarnings").approve(session("admin"), cluster))
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun aServerRefusalIsAFailure() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val result = approvals().approve(session("manager"), cluster)
        assertTrue("got $result", result is ClashApprovalResult.Failed)
    }

    @Test fun unapproveDeletesEveryStoredDocumentInOneBatch() = runTest {
        val decisions = DecisionsState.Ready(
            JsonObject(mapOf("acceptedClashes" to JsonArray(listOf(
                JsonObject(mapOf("id" to JsonPrimitive("b1|b2"), "bookingAId" to JsonPrimitive("b1"), "bookingBId" to JsonPrimitive("b2"))),
            )))),
            listOf(
                StoredDocument("b1|b2", JsonObject(mapOf("resolutionKey" to JsonPrimitive("b1|b2"), "status" to JsonPrimitive("approved")))),
                StoredDocument("b1|b3", JsonObject(mapOf("resolutionKey" to JsonPrimitive("b1|b3"), "status" to JsonPrimitive("approved")))),
            ),
        )
        // The page's own id for the card names no document.
        assertEquals(ClashApprovalResult.Saved, approvals().unapprove(session("manager"), cluster.copy(cardId = "b1|b2|b3"), decisions))
        assertEquals(listOf(
            SinkOp.DeleteDoc("$org/acceptedBookingClashes/b1|b2"),
            SinkOp.DeleteDoc("$org/acceptedBookingClashes/b2|b3"),
            SinkOp.DeleteDoc("$org/warningResolutions/b1|b2"),
            SinkOp.DeleteDoc("$org/warningResolutions/b2|b3"),
            // The cluster's own key, as iOS deletes it too.
            SinkOp.DeleteDoc("$org/warningResolutions/b1|b3"),
        ), sink.batches.single())
    }



    @Test fun aManagerClashIsUnapprovedUnderItsOwnKeyOnly() = runTest {
        val decisions = DecisionsState.Ready(
            JsonObject(emptyMap()),
            listOf(StoredDocument("MGR-CLASH-u9-2026-12-14-0", JsonObject(mapOf("resolutionKey" to JsonPrimitive("MGR-CLASH-u9-2026-12-14-0"))))),
        )
        assertEquals(ClashApprovalResult.Saved, approvals().unapprove(session("admin"), managerClash, decisions))
        assertEquals(listOf(
            SinkOp.DeleteDoc("$org/acceptedBookingClashes/m1|o2"),
            SinkOp.DeleteDoc("$org/warningResolutions/mgr-clash-u9-2026-12-14-0"),
            SinkOp.DeleteDoc("$org/warningResolutions/MGR-CLASH-u9-2026-12-14-0"),
        ), sink.batches.single())
    }
}
