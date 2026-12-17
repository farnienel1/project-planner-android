package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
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
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * A manager's leave decisions (parity A62, A63) against canned rulebook answers. The canned rules only echo what they
 * are given (which record is waiting, which fields a decision writes), so these tests check that the decider writes
 * exactly the rulebook's answer, where it says, after reading the record again, and nothing when it may not. The real
 * rules are tested on the emulator (`LeaveDecisionRulesTest`).
 */
class LeaveDeciderTest {
    private val session = Session(
        uid = "boss", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val basis = LeaveDecisionBasis(
        viewer = JsonObject(mapOf("id" to JsonPrimitive("boss"), "role" to JsonObject(emptyMap()))),
        roster = listOf(JsonObject(mapOf("id" to JsonPrimitive("u1")))),
    )
    private val path = "organizations/org1/holidayBookings/h1"

    /** The decision fields as the rulebook builds them (canned): what the decider must write, unchanged. */
    private fun decisionFields(input: JsonObject): JsonElement {
        val status = input["status"]!!.jsonPrimitive.content
        val note = (input["decisionNote"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null }
        return JsonObject(mapOf(
            "status" to JsonPrimitive(status),
            "approvedByUserId" to input["approverUid"]!!,
            "decisionNote" to (note?.let(::JsonPrimitive) ?: JsonNull),
        ))
    }

    private fun engine(
        availability: String = "onlineOnly",
        waiting: Boolean = true,
        silent: Set<String> = emptySet(),
        unreadable: Boolean = false,
    ) = CannedEngine(
        (cannedWriteRules + mapOf<String, (JsonArray) -> JsonElement>(
            "offlineAvailability" to { _: JsonArray -> JsonPrimitive(availability) },
            "OFFLINE_ONLINE_ONLY_MESSAGE" to { _: JsonArray -> JsonPrimitive("Connect to the internet to change this") },
            // The reader: the stored document's own fields with its id.
            "parseHolidayDocuments" to { a: JsonArray ->
                if (unreadable) JsonArray(emptyList()) else JsonArray(a[0].jsonArray.map { doc ->
                    val d = doc.jsonObject
                    JsonObject(d["data"]!!.jsonObject + ("id" to d["id"]!!))
                })
            },
            // The queue (canned): every record it is given waits, or none. Who and which are its answer, not the decider's.
            "leaveDecisionQueue" to { a: JsonArray -> if (waiting) a[1] else JsonArray(emptyList()) },
            "holidayDecisionWriteFields" to { a: JsonArray -> decisionFields(a[0].jsonObject) },
        )).filterKeys { it !in silent },
    )

    private fun sink(cancellation: Boolean = false, requested: Boolean = cancellation) = FakeSink().apply {
        docs[path] = JsonObject(
            mapOf(
                "userId" to JsonPrimitive("u1"),
                "status" to JsonPrimitive(if (cancellation) "approved" else "pending"),
            ) + if (requested) mapOf("cancellationRequestedByUserId" to JsonPrimitive("u1")) else emptyMap(),
        )
    }

    private fun decider(engine: CannedEngine, sink: FakeSink, online: Boolean = true) =
        LeaveDecider(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), MutableStateFlow(online))

    @Test fun approveWritesTheRulebooksFieldsWithTheServerTimeAndMetadata() = runTest {
        val engine = engine()
        val sink = sink()
        assertEquals(LeaveDecisionResult.Saved, decider(engine, sink).decide(session, basis, "h1", LeaveDecision.Approve))
        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(
            mapOf(
                "status" to "approved", "approvedByUserId" to "boss", "decisionNote" to null, "approvedAt" to "SERVER_TIME",
                "updatedBy" to "boss", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    @Test fun declineCarriesTheReasonAsTheRulebookTrimsIt() = runTest {
        val sink = sink()
        assertEquals(LeaveDecisionResult.Saved, decider(engine(), sink).decide(session, basis, "h1", LeaveDecision.Decline("  Busy week ")))
        val fields = sink.committedUpdates.single().second
        assertEquals("rejected", fields["status"])
        assertEquals("Busy week", fields["decisionNote"])
    }

    @Test fun approvingACancellationRemovesTheRecord() = runTest {
        val sink = sink(cancellation = true)
        assertEquals(LeaveDecisionResult.Saved, decider(engine(), sink).decide(session, basis, "h1", LeaveDecision.ApproveCancellation))
        assertEquals(listOf(listOf(path to null)), sink.committed)
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun approvedLeaveWithNoCancellationRequestIsNeverDeleted() = runTest {
        // The (canned) queue keeps it and the reader says approved, but the reader's record names no cancellation request.
        val sink = sink(cancellation = true, requested = false)
        assertEquals(LeaveDecisionResult.NoLongerWaiting, decider(engine(), sink).decide(session, basis, "h1", LeaveDecision.ApproveCancellation))
        assertTrue(sink.committed.all { it.isEmpty() })
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aRecordTheReaderCannotReadIsNoLongerWaiting() = runTest {
        // The reader answers, but with no record (an unreadable document): left alone, not "Couldn't load the rules".
        val engine = engine(unreadable = true)
        val sink = sink()
        assertEquals(LeaveDecisionResult.NoLongerWaiting, decider(engine, sink).decide(session, basis, "h1", LeaveDecision.Approve))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aRecordThatChangedKindIsLeftAlone() = runTest {
        // A request that became a cancellation request (or the other way round) since the card was drawn.
        val toCancellation = sink(cancellation = true)
        assertEquals(LeaveDecisionResult.NoLongerWaiting, decider(engine(), toCancellation).decide(session, basis, "h1", LeaveDecision.Approve))
        val toPending = sink()
        assertEquals(LeaveDecisionResult.NoLongerWaiting, decider(engine(), toPending).decide(session, basis, "h1", LeaveDecision.ApproveCancellation))
        assertTrue(toCancellation.committedUpdates.isEmpty() && toPending.committed.all { it.isEmpty() })
    }

    @Test fun aRecordNoLongerWaitingOrGoneIsLeftAlone() = runTest {
        val decided = sink()
        assertEquals(LeaveDecisionResult.NoLongerWaiting, decider(engine(waiting = false), decided).decide(session, basis, "h1", LeaveDecision.Approve))
        assertTrue(decided.committedUpdates.isEmpty())
        val gone = FakeSink()
        assertEquals(LeaveDecisionResult.NoLongerWaiting, decider(engine(), gone).decide(session, basis, "h1", LeaveDecision.Approve))
        assertTrue(gone.committedUpdates.isEmpty())
    }

    @Test fun offlineNothingIsWritten() = runTest {
        val sink = sink()
        val result = decider(engine(), sink, online = false).decide(session, basis, "h1", LeaveDecision.Approve)
        assertEquals(LeaveDecisionResult.OnlineOnly("Connect to the internet to change this"), result)
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun theRulebookDecidesWhetherOfflineIsAllowed() = runTest {
        // Not hard-coded: if the rulebook ever allowed it offline, the decider would not refuse it here.
        assertEquals(null, decider(engine(availability = "allowedOffline"), sink(), online = false).blocked())
    }

    @Test fun withoutARulebookAnswerNothingIsWritten() = runTest {
        for (silent in listOf("offlineAvailability", "parseHolidayDocuments", "leaveDecisionQueue", "holidayDecisionWriteFields")) {
            val sink = sink()
            assertEquals(silent, LeaveDecisionResult.RulesUnavailable, decider(engine(silent = setOf(silent)), sink).decide(session, basis, "h1", LeaveDecision.Approve))
            assertTrue(silent, sink.committedUpdates.isEmpty())
        }
    }

    private fun record(status: String) = JsonObject(mapOf("id" to JsonPrimitive("h1"), "userId" to JsonPrimitive("u1"), "status" to JsonPrimitive(status)))

    @Test fun theQueueAndTheReadersStatusSayWhichDecisionsARecordOffers() = runTest {
        val d = decider(engine(), sink())
        // Kept by the queue: pending is a request; approved (kept only with a cancellation request) is a cancellation.
        assertEquals(Answered(LeaveDecisionKind.REQUEST), d.offers(basis, record("pending")))
        assertEquals(Answered(LeaveDecisionKind.CANCELLATION), d.offers(basis, record("approved")))
        // Any other status the queue might keep offers nothing; nor does a record it leaves out.
        assertEquals(Answered<LeaveDecisionKind>(null), d.offers(basis, record("rejected")))
        assertEquals(Answered<LeaveDecisionKind>(null), decider(engine(waiting = false), sink()).offers(basis, record("pending")))
        // No answer: no buttons, never a guess.
        assertEquals(null, decider(engine(silent = setOf("leaveDecisionQueue")), sink()).offers(basis, record("pending")))
    }
}
