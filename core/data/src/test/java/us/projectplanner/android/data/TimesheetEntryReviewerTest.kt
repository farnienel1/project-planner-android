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
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * A reviewer's ✓ / ✕ on a timesheet entry (A67, [TimesheetEntryReviewer]) with canned rulebook answers copied from node
 * (the packed `canonical-business.js`, 1.124.0); the real answers are tested on the emulator (`TimesheetReviewRulesTest`).
 */
class TimesheetEntryReviewerTest {
    private val docId = "timesheet_op1_1764460800"
    private val path = "organizations/org1/settings/$docId"
    private val derivedId = "8B921D55-91C2-86E3-847D-432BA0DEB265"
    private val session = Session("mgr1", "mia@example.test", "org1", "Acme", "Europe/London", "manager", JsonObject(mapOf("id" to JsonPrimitive("mgr1"))), JsonObject(emptyMap()))
    private val reviewer = SheetReviewer(reviewer = true, subjectSelfSigned = false)

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** The stored sheet as a transaction reads it ([FirestoreJson]: a Timestamp is `{seconds, nanoseconds}`). */
    private val sheet = json(
        """{"userId":"op1","operativeSignedAt":{"seconds":1765540800,"nanoseconds":0},"managerNote":"Thanks",
            "expenseEntries":[{"id":"exp-1","title":"Parking","details":"NCP","jobNumber":"J-1","amount":12.5,"date":{"seconds":1764936000,"nanoseconds":500000000},
              "evidence":[{"path":"organizations/org1/claims/op1/r.jpg","name":"r.jpg","kind":"photo"}],"managerDecision":"declined"}],
            "priceWorkEntries":[{"title":"Extra wall","details":"","jobNumber":"J-2","amount":100,"startDate":{"seconds":1764849600,"nanoseconds":0},"agreedManagerName":"Mia"}]}""",
    )

    /** `parseTimesheetEntries` for [sheet], as node answered (the fields the reviewer reads). */
    private val parsedEntries = json(
        """{"expenseEntries":[{"id":"exp-1","amount":12.5,"managerDecision":"declined","managerRevisedAmount":null,"reviewFingerprint":"fp-exp"}],
            "priceWorkEntries":[{"id":"$derivedId","amount":100,"managerDecision":"approved","managerRevisedAmount":null,"reviewFingerprint":"fp-pw"}]}""",
    )

    private var managerSigned = false
    private var writeFieldsAnswer = true
    /** The rulebook found nothing to change (an answer of `{}`). */
    private var writeFieldsEmpty = false
    private var writeInput: JsonObject? = null

    private fun answers(): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "parseTimesheetStatusFields" to { _ ->
            json("""{"operativeSignedAtMs":1765540800000,"managerSignedAtMs":${if (managerSigned) "1765627200000" else "null"},"exportedAtMs":null}""")
        },
        "isTimesheetExported" to { _ -> JsonPrimitive(false) },
        "timesheetLineReviewActionsAllowed" to { _ -> JsonPrimitive(true) },
        "isTimesheetManagerSigned" to { a -> JsonPrimitive(a[0].jsonObject["managerSignedAtMs"] !is JsonNull) },
        "isTimesheetFullySigned" to { _ -> JsonPrimitive(true) },
        "isTimesheetAwaitingSignOff" to { _ -> JsonPrimitive(true) },
        "parseTimesheetEntries" to { _ -> parsedEntries },
        "parseTimesheetEntryReviews" to { _ -> JsonNull },
        // As node: a stored id, or the id derived from the row's place and fields.
        "timesheetEntryId" to { a -> a[3].jsonObject["id"] ?: JsonPrimitive(if (a[1].jsonPrimitive.content == "priceWork") derivedId else "other") },
        // Echoes each entry's decision under its dotted key, so the test sees which decision went in.
        "timesheetEntryReviewWriteFields" to { a ->
            writeInput = a[0].jsonObject
            if (!writeFieldsAnswer) JsonPrimitive("not an object")
            else if (writeFieldsEmpty) JsonObject(emptyMap())
            else JsonObject(
                (a[0].jsonObject["entries"] as JsonArray).associate { e ->
                    "extraEntryReviews.${e.jsonObject["id"]!!.jsonPrimitive.content}" to JsonObject(mapOf("decision" to e.jsonObject["managerDecision"]!!))
                },
            )
        },
    )

    private class Rig(val reviewer: TimesheetEntryReviewer, val sink: FakeSink, val engine: CannedEngine)

    private fun rig(online: Boolean = true, stored: JsonObject? = sheet): Rig {
        val engine = CannedEngine(answers())
        val sink = FakeSink()
        stored?.let { sink.docs[path] = it }
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return Rig(TimesheetEntryReviewer(engine, writer, OfflineGate(engine), MutableStateFlow(online), nowMs = { 1765627200000L }), sink, engine)
    }

    @Test
    fun approvingAnExpenseWritesTheRulebooksReviewFieldsAndThatEntrysInlineDecision() = runTest {
        val r = rig()
        val outcome = r.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-1", TimesheetEntryDecisions.APPROVED)
        assertEquals(EntryReviewOutcome.Saved, outcome)
        val (written, fields) = r.sink.committedUpdates.single()
        assertEquals(path, written)
        // Every entry went to the rulebook, the chosen one with the new decision and no revised amount.
        val input = writeInput!!
        assertEquals(JsonPrimitive("mgr1"), input["reviewedByUserId"])
        assertEquals(JsonPrimitive(1765627200000L), input["reviewedAtMs"])
        assertEquals(JsonPrimitive(false), input["exported"])
        assertEquals(JsonPrimitive(docId), input["sheetDocId"])
        assertEquals(JsonNull, input["stored"])
        assertEquals(mapOf("decision" to "approved"), fields["extraEntryReviews.exp-1"])
        assertEquals(mapOf("decision" to "approved"), fields["extraEntryReviews.$derivedId"])
        // The stored expense array, with only that entry's two fields changed; its Timestamp written back as one.
        @Suppress("UNCHECKED_CAST")
        val row = (fields["expenseEntries"] as List<Map<String, Any?>>).single()
        assertEquals("approved", row["managerDecision"])
        assertEquals("exp-1", row["id"])
        assertEquals("TIMESTAMP(1764936000500)", row["date"])
        assertEquals("Parking", row["title"])
        assertEquals(12.5, row["amount"])
        assertEquals(listOf(mapOf("path" to "organizations/org1/claims/op1/r.jpg", "name" to "r.jpg", "kind" to "photo")), row["evidence"])
        // The price work array is not rewritten, and the metadata is the rulebook's.
        assertTrue("priceWorkEntries" !in fields)
        assertEquals("mgr1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
    }

    @Test
    fun decliningPriceWorkWithoutAStoredIdFindsItByTheRulebooksId() = runTest {
        val r = rig()
        val outcome = r.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.PRICE_WORK, derivedId, TimesheetEntryDecisions.DECLINED)
        assertEquals(EntryReviewOutcome.Saved, outcome)
        val fields = r.sink.committedUpdates.single().second
        assertEquals(mapOf("decision" to "declined"), fields["extraEntryReviews.$derivedId"])
        // The expense keeps its own decision.
        assertEquals(mapOf("decision" to "declined"), fields["extraEntryReviews.exp-1"])
        @Suppress("UNCHECKED_CAST")
        val row = (fields["priceWorkEntries"] as List<Map<String, Any?>>).single()
        assertEquals("declined", row["managerDecision"])
        // The row stored without an id gets the rulebook's id (RULEBOOK §8).
        assertEquals(derivedId, row["id"])
        assertEquals("TIMESTAMP(1764849600000)", row["startDate"])
        assertTrue("expenseEntries" !in fields)
    }

    @Test
    fun offlineNothingIsWrittenAndTheRulebooksWordsAreGiven() = runTest {
        val r = rig(online = false)
        val outcome = r.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-1", TimesheetEntryDecisions.APPROVED)
        assertEquals(EntryReviewOutcome.Offline("Connect to the internet to change this"), outcome)
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test
    fun aSheetSignedOffMeanwhileIsNotChanged() = runTest {
        managerSigned = true
        val r = rig()
        val outcome = r.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-1", TimesheetEntryDecisions.APPROVED)
        assertEquals(EntryReviewOutcome.NoLongerDecidable, outcome)
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun aMissingSheetOrEntryIsGone() = runTest {
        val gone = EntryReviewOutcome.Gone("This was deleted on another device.")
        val noSheet = rig(stored = null)
        assertEquals(gone, noSheet.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-1", TimesheetEntryDecisions.APPROVED))
        val noEntry = rig()
        assertEquals(gone, noEntry.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-9", TimesheetEntryDecisions.APPROVED))
        assertTrue(noSheet.sink.committedUpdates.isEmpty())
        assertTrue(noEntry.sink.committedUpdates.isEmpty())
    }

    @Test
    fun nothingIsWrittenWhenNothingChanges() = runTest {
        writeFieldsEmpty = true
        val alreadyApproved = json(sheet.toString().replace("\"managerDecision\":\"declined\"", "\"managerDecision\":\"approved\""))
        val r = rig(stored = alreadyApproved)
        val outcome = r.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-1", TimesheetEntryDecisions.APPROVED)
        assertEquals(EntryReviewOutcome.Saved, outcome)
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun onlyTheReviewFieldsAreWrittenWhenTheInlineDecisionAlreadySaysSo() = runTest {
        val alreadyApproved = json(sheet.toString().replace("\"managerDecision\":\"declined\"", "\"managerDecision\":\"approved\""))
        val r = rig(stored = alreadyApproved)
        assertEquals(EntryReviewOutcome.Saved, r.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-1", TimesheetEntryDecisions.APPROVED))
        val fields = r.sink.committedUpdates.single().second
        assertEquals(mapOf("decision" to "approved"), fields["extraEntryReviews.exp-1"])
        assertTrue("expenseEntries" !in fields)
    }

    @Test
    fun aServerOutOfReachMidSaveGivesTheRulebooksOfflineWords() = runTest {
        val r = rig()
        r.sink.transactionErrors.addLast(Refusal("unavailable"))
        val outcome = r.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-1", TimesheetEntryDecisions.APPROVED)
        assertEquals(EntryReviewOutcome.Offline("Connect to the internet to change this"), outcome)
    }

    @Test
    fun aSheetWithASignedBookingsRecordIsHeldBackUntilP232() = runTest {
        val withRecord = JsonObject(sheet + ("operativeSignedBookings" to Json.parseToJsonElement("""[{"bookingId":"b1","collection":"bookings"}]""")))
        val r = rig(stored = withRecord)
        assertEquals(false, r.engine.timesheetEntriesDecidable(withRecord, reviewer))
        assertEquals(true, r.engine.timesheetEntriesOpenToReview(withRecord, reviewer))
        val outcome = r.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-1", TimesheetEntryDecisions.APPROVED)
        assertEquals(EntryReviewOutcome.NoLongerDecidable, outcome)
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun noRulebookAnswerWritesNothing() = runTest {
        writeFieldsAnswer = false
        val r = rig()
        val outcome = r.reviewer.decide(session, docId, reviewer, TimesheetEntryKinds.EXPENSE, "exp-1", TimesheetEntryDecisions.APPROVED)
        assertEquals(EntryReviewOutcome.RulesUnavailable, outcome)
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun onlyAReviewerOfACounterSignedSheetMayDecide() = runTest {
        val r = rig()
        assertEquals(true, r.engine.timesheetEntriesDecidable(sheet, reviewer))
        assertEquals(false, r.engine.timesheetEntriesDecidable(sheet, SheetReviewer(reviewer = false, subjectSelfSigned = false)))
        assertEquals(false, r.engine.timesheetEntriesDecidable(sheet, SheetReviewer(reviewer = true, subjectSelfSigned = true)))
        managerSigned = true
        assertEquals(false, r.engine.timesheetEntriesDecidable(sheet, reviewer))
    }
}
