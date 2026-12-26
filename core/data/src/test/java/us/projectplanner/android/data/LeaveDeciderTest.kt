package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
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
        timeZone = "Europe/London", permissionLevel = "manager", user = JsonObject(mapOf("firstName" to JsonPrimitive("Lee"))), userDocument = JsonObject(emptyMap()),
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
        /** The refusal answer's `withWriteMetadata`; null leaves it out. */
        refusalMetadata: JsonElement? = JsonPrimitive(true),
        /** The requester's other line managers (`leaveDecisionPeerNotices` writes one row for each). */
        peers: List<String> = emptyList(),
        /** Whether the requester is told themself (`holidayDecisionRecipients`). */
        requesterHasAccount: Boolean = true,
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
            // The actions (canned, as leaveDecisions.ts for the records here): pending → approve / decline; approved with a
            // cancellation asked → approveCancellation / keepBooking; or none when this viewer may not decide.
            "leaveDecisionActions" to { a: JsonArray ->
                val r = a[1].jsonObject
                val status = (r["status"] as? JsonPrimitive)?.content
                val asked = (r["cancellationRequestedByUserId"] as? JsonPrimitive)?.takeIf { it.isString } != null
                JsonArray(
                    when {
                        !waiting -> emptyList()
                        status == "pending" -> listOf("approve", "decline")
                        status == "approved" && asked -> listOf("approveCancellation", "keepBooking")
                        else -> emptyList()
                    }.map(::JsonPrimitive),
                )
            },
            // Whether the record still waits (canned, as leaveDecisions.ts for the records here): other days, somebody else's
            // answer or a record that is gone close it; this person's own answer, sent before, is made.
            "leaveDecisionState" to { a: JsonArray ->
                val i = a[0].jsonObject
                states += i
                val stored = i["stored"] as? JsonObject
                fun JsonObject.word(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val asked = stored?.word("cancellationRequestedByUserId") != null
                val offered = when (stored?.word("status")) {
                    "pending" -> listOf("approve", "decline")
                    "approved" -> if (asked) listOf("approveCancellation", "keepBooking") else emptyList()
                    else -> emptyList()
                }
                val action = i.word("action")
                val sentBefore = i["sentBefore"] == JsonPrimitive(true)
                val seen = i["seen"] as? JsonObject
                JsonPrimitive(
                    when {
                        action in offered -> if (seen?.word("endDayKey") != null && seen.word("endDayKey") != stored?.word("endDayKey")) "closed" else "open"
                        action == "approveCancellation" -> if (stored == null && sentBefore) "made" else "closed"
                        stored?.word("approvedByUserId") == i.word("approverUid") -> "made"
                        else -> "closed"
                    },
                )
            },
            "LEAVE_DECISION_CLOSED_MESSAGE" to { _: JsonArray -> JsonPrimitive(closedWords) },
            "holidayDecisionWriteFields" to { a: JsonArray -> decisionFields(a[0].jsonObject) },
            "HOLIDAY_DECISION_SERVER_TIME_FIELDS" to { _: JsonArray -> JsonArray(listOf(JsonPrimitive("approvedAt"))) },
            "holidayCancellationRefusalWriteFields" to { _: JsonArray ->
                JsonObject(
                    mapOf("set" to JsonObject(mapOf("cancellationRequestedAt" to JsonNull, "cancellationRequestedByUserId" to JsonNull))) +
                        (refusalMetadata?.let { mapOf("withWriteMetadata" to it) } ?: emptyMap()),
                )
            },
            // The notice's rules (canned): the record's person, told unless they decided it; the words name the record passed.
            "leaveDecisionRequester" to { a: JsonArray -> JsonObject(mapOf("id" to a[0].jsonObject["userId"]!!)) },
            "holidayDecisionRecipients" to { a: JsonArray ->
                val requester = a[0].jsonObject["id"]!!.jsonPrimitive.content
                JsonArray(if (!requesterHasAccount || requester == a[1].jsonObject["id"]!!.jsonPrimitive.content) emptyList() else listOf(JsonPrimitive(requester)))
            },
            "personSignatureName" to { a: JsonArray -> JsonPrimitive("Name of ${a[0].jsonObject["id"]?.jsonPrimitive?.content ?: "nobody"}") },
            // The other line managers' rows (canned): one for each of [peers], echoing what the decider passed.
            "leaveDecisionPeerNotices" to { a: JsonArray ->
                val i = a[0].jsonObject
                askedAt += "peers" to i["cancellationRequestedAtMs"]
                JsonArray(peers.map { peer ->
                    JsonObject(mapOf(
                        "id" to JsonPrimitive("P-${i["kind"]!!.jsonPrimitive.content}-$peer"),
                        "type" to JsonPrimitive("line_manager_peer_update"),
                        "title" to JsonPrimitive("Line manager update"),
                        "message" to JsonPrimitive(
                            listOf("decidedByName", "kind", "subjectName", "startDayKey", "endDayKey", "timeSlot").joinToString("|") { i[it]!!.jsonPrimitive.content } +
                                "|${i["subject"]!!.jsonObject["id"]!!.jsonPrimitive.content}|${i["decider"]!!.jsonObject["id"]!!.jsonPrimitive.content}|${i["roster"]!!.jsonArray.size}",
                        ),
                        "userId" to JsonPrimitive(peer),
                        "relatedId" to i["holidayId"]!!,
                    ))
                })
            },
            "holidayDecisionNotice" to { a: JsonArray ->
                val i = a[0].jsonObject
                askedAt += "requester" to i["cancellationRequestedAtMs"]
                JsonObject(mapOf(
                    "id" to JsonPrimitive("N-${i["kind"]!!.jsonPrimitive.content}-${i["holidayId"]!!.jsonPrimitive.content}"),
                    "type" to JsonPrimitive("holiday_request_approved"),
                    "title" to JsonPrimitive("Annual Leave Approved"),
                    "message" to JsonPrimitive("${i["decidedBy"]!!.jsonObject["firstName"]?.jsonPrimitive?.content}: ${(i["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "-"}"),
                    "userId" to i["recipientUserId"]!!,
                    "relatedId" to i["holidayId"]!!,
                ))
            },
        )).filterKeys { it !in silent },
    )

    private val closedWords = "Already decided by somebody else."

    /** What `leaveDecisionState` was asked. */
    private val states = mutableListOf<JsonObject>()

    /** The tests that are not about what the screen showed: nothing shown is known. */
    private suspend fun LeaveDecider.decide(session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision) =
        decide(session, basis, recordId, decision, seen = null)

    /** Which request the two notices were asked about (`cancellationRequestedAtMs`). */
    private val askedAt = mutableListOf<Pair<String, JsonElement?>>()

    private fun sink(cancellation: Boolean = false, requested: Boolean = cancellation) = FakeSink().apply {
        docs[path] = JsonObject(
            mapOf(
                "userId" to JsonPrimitive("u1"),
                "status" to JsonPrimitive(if (cancellation) "approved" else "pending"),
            ) + if (requested) mapOf("cancellationRequestedByUserId" to JsonPrimitive("u1")) else emptyMap(),
        )
    }

    /** The notice rows handed on, with the actor (a fake [BookingLeaveNotices.companyActivity]). */
    private val told = mutableListOf<Pair<List<JsonObject>, String>>()
    private var noticeFails = false
    private var noticeTimesOut = false
    private var noticesTried = 0
    /** Who is signed in on the phone as the notices go out. */
    private var signedIn: String? = "boss"
    /** Set: the decider signs out while this notice (counted from 1) is on its way. */
    private var signsOutDuring: Int? = null
    /** Set: the inbox answers only when this completes (a slow signal). */
    private var inboxAnswers: CompletableDeferred<Unit>? = null
    private val notices = CompanyActivityNotices { rows, actor ->
        noticesTried++
        if (noticesTried == signsOutDuring) signedIn = null
        inboxAnswers?.await()
        if (noticeFails) throw IllegalStateException("inbox down")
        if (noticeTimesOut) withTimeout(0) {}
        told += rows to actor
        NoticeReport(written = rows.size)
    }

    private fun decider(engine: CannedEngine, sink: FakeSink, online: Boolean = true) =
        LeaveDecider(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), MutableStateFlow(online), signedInUid = { signedIn }, notices,
            // The notices are sent in the call, so the tests see them.
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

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
        assertEquals(LeaveDecisionResult.Closed(closedWords), decider(engine(), sink).decide(session, basis, "h1", LeaveDecision.ApproveCancellation))
        assertTrue(sink.committed.all { it.isEmpty() })
        assertTrue(sink.committedUpdates.isEmpty())
    }

    /** Point 34: the days on the screen are the ones decided on. Changed meanwhile: closed, and nothing is written. */
    @Test fun otherDaysThanTheScreenShowedAreNotDecidedOn() = runTest {
        val seen = JsonObject(mapOf("endDayKey" to JsonPrimitive("2026-12-08")))
        val sink = sink().apply { docs[path] = JsonObject(docs.getValue(path) + ("endDayKey" to JsonPrimitive("2026-12-11"))) }
        assertEquals(LeaveDecisionResult.Closed(closedWords), decider(engine(), sink).decide(session, basis, "h1", LeaveDecision.Approve, seen))
        assertTrue(sink.committedUpdates.isEmpty())
        assertEquals("what the screen showed is what is asked", seen, states.single()["seen"])
        sink.docs[path] = JsonObject(sink.docs.getValue(path) + seen)
        assertEquals(LeaveDecisionResult.Saved, decider(engine(), sink).decide(session, basis, "h1", LeaveDecision.Approve, seen))
    }

    /** The server stored it and its answer was lost, so Firestore runs the transaction again: saved, written once, told once. */
    @Test fun aDecisionWhoseAnswerWasLostIsSavedOnce() = runTest {
        for (decision in listOf(LeaveDecision.Approve, LeaveDecision.ApproveCancellation)) {
            told.clear()
            val sink = sink(cancellation = decision == LeaveDecision.ApproveCancellation).apply { lostReplies.addLast(null) }
            assertEquals("$decision", LeaveDecisionResult.Saved, decider(engine(), sink).decide(session, basis, "h1", decision))
            assertEquals(2, sink.transactionRuns)
            assertEquals("$decision", 1, if (decision == LeaveDecision.Approve) sink.committedUpdates.size else sink.committed.count { it.isNotEmpty() })
            assertEquals("the requester is told, once", 1, told.size)
            assertEquals(JsonPrimitive(true), states.last()["sentBefore"])
        }
    }

    @Test fun aRecordTheReaderCannotReadIsNoLongerWaiting() = runTest {
        // The reader answers, but with no record (an unreadable document): left alone, not "Couldn't load the rules".
        val engine = engine(unreadable = true)
        val sink = sink()
        assertEquals(LeaveDecisionResult.Closed(closedWords), decider(engine, sink).decide(session, basis, "h1", LeaveDecision.Approve))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aRecordThatChangedKindIsLeftAlone() = runTest {
        // A request that became a cancellation request (or the other way round) since the card was drawn.
        val toCancellation = sink(cancellation = true)
        assertEquals(LeaveDecisionResult.Closed(closedWords), decider(engine(), toCancellation).decide(session, basis, "h1", LeaveDecision.Approve))
        val toPending = sink()
        assertEquals(LeaveDecisionResult.Closed(closedWords), decider(engine(), toPending).decide(session, basis, "h1", LeaveDecision.ApproveCancellation))
        assertTrue(toCancellation.committedUpdates.isEmpty() && toPending.committed.all { it.isEmpty() })
    }

    @Test fun aRecordNoLongerWaitingOrGoneIsLeftAlone() = runTest {
        val decided = sink()
        assertEquals(LeaveDecisionResult.Closed(closedWords), decider(engine(waiting = false), decided).decide(session, basis, "h1", LeaveDecision.Approve))
        assertTrue(decided.committedUpdates.isEmpty())
        val gone = FakeSink()
        assertEquals(LeaveDecisionResult.Closed(closedWords), decider(engine(), gone).decide(session, basis, "h1", LeaveDecision.Approve))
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
        for (silent in listOf("offlineAvailability", "parseHolidayDocuments", "leaveDecisionActions", "leaveDecisionState", "LEAVE_DECISION_CLOSED_MESSAGE", "holidayDecisionWriteFields", "HOLIDAY_DECISION_SERVER_TIME_FIELDS")) {
            val sink = sink()
            assertEquals(silent, LeaveDecisionResult.RulesUnavailable, decider(engine(silent = setOf(silent)), sink).decide(session, basis, "h1", LeaveDecision.Approve))
            assertTrue(silent, sink.committedUpdates.isEmpty())
        }
    }

    private fun record(status: String) = JsonObject(mapOf("id" to JsonPrimitive("h1"), "userId" to JsonPrimitive("u1"), "status" to JsonPrimitive(status)))

    @Test fun theRulebooksActionsSayWhichDecisionsARecordOffers() = runTest {
        val d = decider(engine(), sink())
        val asked = JsonObject(record("approved") + ("cancellationRequestedByUserId" to JsonPrimitive("u1")))
        assertEquals(Answered(LeaveDecisionKind.REQUEST), d.offers(basis, record("pending")))
        assertEquals(Answered(LeaveDecisionKind.CANCELLATION), d.offers(basis, asked))
        // Approved with nothing asked, or another status, or not this viewer's to decide: nothing.
        assertEquals(Answered<LeaveDecisionKind>(null), d.offers(basis, record("approved")))
        assertEquals(Answered<LeaveDecisionKind>(null), d.offers(basis, record("rejected")))
        assertEquals(Answered<LeaveDecisionKind>(null), decider(engine(waiting = false), sink()).offers(basis, record("pending")))
        // No answer: no buttons, never a guess.
        assertEquals(null, decider(engine(silent = setOf("leaveDecisionActions")), sink()).offers(basis, record("pending")))
    }

    // MARK: - Keep Booking (P275)

    @Test fun keepBookingWritesTheRulebooksRefusalOnly() = runTest {
        val sink = sink(cancellation = true)
        assertEquals(LeaveDecisionResult.Saved, decider(engine(), sink).decide(session, basis, "h1", LeaveDecision.KeepBooking))
        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(
            mapOf(
                "cancellationRequestedAt" to null, "cancellationRequestedByUserId" to null,
                "updatedBy" to "boss", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    @Test fun keepBookingNeedsACancellationRequest() = runTest {
        val pending = sink()
        assertEquals(LeaveDecisionResult.Closed(closedWords), decider(engine(), pending).decide(session, basis, "h1", LeaveDecision.KeepBooking))
        val notAsked = sink(cancellation = true, requested = false)
        assertEquals(LeaveDecisionResult.Closed(closedWords), decider(engine(), notAsked).decide(session, basis, "h1", LeaveDecision.KeepBooking))
        assertTrue(pending.committedUpdates.isEmpty() && notAsked.committedUpdates.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun keepBookingWithoutTheRulebooksWriteWritesNothing() = runTest {
        val sink = sink(cancellation = true)
        val result = decider(engine(silent = setOf("holidayCancellationRefusalWriteFields")), sink).decide(session, basis, "h1", LeaveDecision.KeepBooking)
        assertEquals(LeaveDecisionResult.RulesUnavailable, result)
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun keepBookingWithoutABooleanWriteMetadataIsNoAnswer() = runTest {
        // Missing, a string or null: no answer, never "false" (review #270 Low 1).
        for (metadata in listOf(null, JsonPrimitive("true"), JsonNull)) {
            val sink = sink(cancellation = true)
            val result = decider(engine(refusalMetadata = metadata), sink).decide(session, basis, "h1", LeaveDecision.KeepBooking)
            assertEquals("withWriteMetadata = $metadata", LeaveDecisionResult.RulesUnavailable, result)
            assertTrue(sink.committedUpdates.isEmpty())
        }
    }

    // MARK: - The requester's notice (P274)

    @Test fun eachDecisionTellsTheRequesterInTheRulebooksWords() = runTest {
        decider(engine(), sink()).decide(session, basis, "h1", LeaveDecision.Decline(" Busy "))
        val (rows, actor) = told.single()
        assertEquals("boss", actor)
        val row = rows.single()
        assertEquals("N-declined-h1", row["id"]!!.jsonPrimitive.content)
        assertEquals("u1", row["userId"]!!.jsonPrimitive.content)
        assertEquals("Lee:  Busy ", row["message"]!!.jsonPrimitive.content)
        assertEquals("org1", row["organizationId"]!!.jsonPrimitive.content)
        assertEquals("boss", row["actorUserId"]!!.jsonPrimitive.content)
        told.clear()
        decider(engine(), sink(cancellation = true)).decide(session, basis, "h1", LeaveDecision.KeepBooking)
        assertEquals("N-cancellationDeclined-h1", told.single().first.single()["id"]!!.jsonPrimitive.content)
        told.clear()
        decider(engine(), sink(cancellation = true)).decide(session, basis, "h1", LeaveDecision.ApproveCancellation)
        assertEquals("N-cancellationApproved-h1", told.single().first.single()["id"]!!.jsonPrimitive.content)
        told.clear()
        decider(engine(), sink()).decide(session, basis, "h1", LeaveDecision.Approve)
        assertEquals("N-approved-h1", told.single().first.single()["id"]!!.jsonPrimitive.content)
    }

    /** The rulebook names the decider from their own record (P500): their roster row (ids without case), else the signed-in account. */
    @Test fun theRequestersNoticeNamesTheDecidersOwnRecord() = runTest {
        decider(engine(), sink()).decide(session, basis, "h1", LeaveDecision.Approve)
        assertEquals("not on the roster: the account", "Lee: -", rowsTold().single()["message"]!!.jsonPrimitive.content)
        told.clear()
        val onRoster = basis.copy(roster = basis.roster + JsonObject(mapOf("id" to JsonPrimitive("BOSS"), "firstName" to JsonPrimitive("Leah"))))
        decider(engine(), sink()).decide(session, onRoster, "h1", LeaveDecision.Approve)
        assertEquals("Leah: -", rowsTold().single()["message"]!!.jsonPrimitive.content)
    }

    // MARK: - The other line managers' notice (P664)

    private fun rowsTold() = told.flatMap { it.first }
    private fun ids() = rowsTold().map { it["id"]!!.jsonPrimitive.content }
    private fun datedSink(cancellation: Boolean = false) = sink(cancellation).apply {
        docs[path] = JsonObject(docs[path]!! + mapOf("startDayKey" to JsonPrimitive("2026-12-21"), "endDayKey" to JsonPrimitive("2026-12-22"), "timeSlot" to JsonPrimitive("AM")))
    }

    /** iOS `notifyPeerLineManagers`: after each decision, the rulebook's rows as they are, in this organisation, by the decider. */
    @Test fun eachDecisionTellsTheOtherLineManagers() = runTest {
        val decisions = listOf(
            Triple(LeaveDecision.Approve, false, "approved"), Triple(LeaveDecision.Decline(" Busy "), false, "declined"),
            Triple(LeaveDecision.ApproveCancellation, true, "cancellationApproved"), Triple(LeaveDecision.KeepBooking, true, "cancellationDeclined"),
        )
        for ((decision, cancellation, kind) in decisions) {
            told.clear()
            assertEquals(kind, LeaveDecisionResult.Saved, decider(engine(peers = listOf("kim", "pat")), datedSink(cancellation)).decide(session, basis, "h1", decision))
            assertEquals(kind, listOf("N-$kind-h1", "P-$kind-kim", "P-$kind-pat"), ids())
            assertEquals(kind, listOf("boss"), told.map { it.second }.distinct())
            val row = rowsTold()[1]
            // The decider, the kind, the person, the days and half day, who both are, and the whole roster. Never the reason.
            assertEquals("Name of nobody|$kind|Name of u1|2026-12-21|2026-12-22|AM|u1|boss|1", row["message"]!!.jsonPrimitive.content)
            assertEquals(listOf("line_manager_peer_update", "Line manager update", "kim", "h1", "org1", "boss"), listOf("type", "title", "userId", "relatedId", "organizationId", "actorUserId").map { row[it]!!.jsonPrimitive.content })
        }
    }

    /** 1.188.0, point 80: each answer to a request to cancel is told, so both notices name the request by its own moment. */
    @Test fun theAnswerToARequestToCancelNamesThatRequest() = runTest {
        val sink = datedSink(cancellation = true).apply { docs[path] = JsonObject(docs[path]!! + ("cancellationRequestedAt" to JsonPrimitive(1_797_811_200_000))) }
        decider(engine(peers = listOf("kim")), sink).decide(session, basis, "h1", LeaveDecision.KeepBooking)
        assertEquals(listOf("requester", "peers").map { it to JsonPrimitive(1_797_811_200_000) }, askedAt.distinct())
        askedAt.clear()
        decider(engine(peers = listOf("kim")), datedSink()).decide(session, basis, "h1", LeaveDecision.Approve)
        assertEquals("a request for leave", listOf("requester", "peers").map { it to JsonNull }, askedAt.distinct())
    }

    /** The decider's name is their own roster row's (ids compare without case), else the signed-in account's. */
    @Test fun theDeciderIsNamedFromTheRoster() = runTest {
        val onRoster = basis.copy(roster = basis.roster + JsonObject(mapOf("id" to JsonPrimitive("BOSS"))))
        decider(engine(peers = listOf("kim")), datedSink()).decide(session, onRoster, "h1", LeaveDecision.Approve)
        assertEquals("Name of BOSS", rowsTold().last()["message"]!!.jsonPrimitive.content.substringBefore('|'))
    }

    @Test fun aRequesterWithNoAccountStillTellsTheLineManagers() = runTest {
        decider(engine(peers = listOf("kim"), requesterHasAccount = false), sink()).decide(session, basis, "h1", LeaveDecision.Approve)
        assertEquals(listOf("P-approved-kim"), ids())
    }

    @Test fun noAnswerForOneNoticeStillSendsTheOther() = runTest {
        for (missing in listOf("holidayDecisionNotice", "holidayDecisionRecipients")) {
            told.clear()
            decider(engine(peers = listOf("kim"), silent = setOf(missing)), sink()).decide(session, basis, "h1", LeaveDecision.Approve)
            assertEquals(missing, listOf("P-approved-kim"), ids())
        }
        // Without either name no row for them is made up.
        for (missing in listOf("leaveDecisionPeerNotices", "personSignatureName")) {
            told.clear()
            decider(engine(peers = listOf("kim"), silent = setOf(missing)), sink()).decide(session, basis, "h1", LeaveDecision.Approve)
            assertEquals(missing, listOf("N-approved-h1"), ids())
        }
    }

    /** The inbox refusing the first notice does not keep the second from being sent, and the decision stands. */
    @Test fun aPeerNoticeThatFailsNeverUndoesTheDecision() = runTest {
        noticeFails = true
        assertEquals(LeaveDecisionResult.Saved, decider(engine(peers = listOf("kim")), sink()).decide(session, basis, "h1", LeaveDecision.Approve))
        assertEquals("both were tried", 2, noticesTried)
    }

    /** A notice that runs out of time is one that failed: it does not stop the other line managers' notice. */
    @Test fun aNoticeThatTimesOutStillSendsTheOther() = runTest {
        noticeTimesOut = true
        assertEquals(LeaveDecisionResult.Saved, decider(engine(peers = listOf("kim")), sink()).decide(session, basis, "h1", LeaveDecision.Approve))
        assertEquals("both were tried", 2, noticesTried)
    }

    /** Known issue #203 (f): as the iPhone, "saved" never waits for the notices, which are still written. */
    @Test fun savedIsSaidBeforeTheNoticesAreWritten() = runTest {
        val slow = CompletableDeferred<Unit>().also { inboxAnswers = it }
        assertEquals(LeaveDecisionResult.Saved, decider(engine(peers = listOf("kim")), sink()).decide(session, basis, "h1", LeaveDecision.Approve))
        assertTrue("the inbox has not answered yet", told.isEmpty())
        slow.complete(Unit)
        assertEquals(listOf("N-approved-h1", "P-approved-kim"), ids())
    }

    /** The decider signs out while the first notice is on its way: the next is not sent, under nobody's name or anybody else's. */
    @Test fun noNoticeFollowsOnceTheDeciderHasSignedOut() = runTest {
        for (now in listOf(null, "kim")) {
            told.clear()
            signedIn = "boss"
            val slow = CompletableDeferred<Unit>().also { inboxAnswers = it }
            assertEquals(LeaveDecisionResult.Saved, decider(engine(peers = listOf("kim")), sink()).decide(session, basis, "h1", LeaveDecision.Approve))
            signedIn = now
            slow.complete(Unit)
            assertEquals("signed in: $now", listOf("N-approved-h1"), ids())
        }
        assertEquals("the second notice was never tried", 2, noticesTried)
    }

    /** The same between two other line managers: the notice on its way as the decider signs out is the last. */
    @Test fun theNextLineManagerIsNotToldOnceTheDeciderHasSignedOut() = runTest {
        signsOutDuring = 2
        assertEquals(LeaveDecisionResult.Saved, decider(engine(peers = listOf("kim", "pat")), sink()).decide(session, basis, "h1", LeaveDecision.Approve))
        assertEquals(listOf("N-approved-h1", "P-approved-kim"), ids())
        assertEquals("the last notice was never tried", 2, noticesTried)
    }

    @Test fun nobodyIsToldUnderSomebodyElsesAccount() = runTest {
        signedIn = "kim"
        val sink = sink()
        assertEquals(LeaveDecisionResult.Saved, decider(engine(peers = listOf("kim")), sink).decide(session, basis, "h1", LeaveDecision.Approve))
        assertEquals("the decision is saved", 1, sink.committedUpdates.size)
        assertEquals(0, noticesTried)
    }

    @Test fun nothingWrittenTellsNobody() = runTest {
        decider(engine(waiting = false), sink()).decide(session, basis, "h1", LeaveDecision.Approve)
        assertTrue(told.isEmpty())
    }

    @Test fun aNoticeThatFailsOrHasNoAnswerNeverUndoesTheDecision() = runTest {
        noticeFails = true
        assertEquals(LeaveDecisionResult.Saved, decider(engine(), sink()).decide(session, basis, "h1", LeaveDecision.Approve))
        noticeFails = false
        assertEquals(LeaveDecisionResult.Saved, decider(engine(silent = setOf("holidayDecisionNotice")), sink()).decide(session, basis, "h1", LeaveDecision.Approve))
        assertTrue(told.isEmpty())
    }
}
