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
 * A reviewer's ✓ / ✕ on a timesheet entry (A67, [TimesheetEntryReviewer]) with canned rulebook answers in the shape
 * `timesheetSavePlan` gives them (RULEBOOK §8 1.171.0); the real answers are tested on the emulator (`TimesheetReviewRulesTest`,
 * `ManagerTimesheetRulesEmulatorTest`).
 */
class TimesheetEntryReviewerTest {
    private val docId = "timesheet_op1_1764460800"
    private val path = "organizations/org1/settings/$docId"
    private val derivedId = "8B921D55-91C2-86E3-847D-432BA0DEB265"
    private val now = 1765627200000L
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

    /** `timesheetLoadedSheet` of [sheet] (the fields the reviewer reads): a row stored without an id has the rulebook's. */
    private fun loaded(expenses: String = """[{"id":"exp-1","title":"Parking","amount":12.5,"managerDecision":"declined","managerRevisedAmount":7}]""") = json(
        """{"operativeSignedAt":"2025-12-12T12:00:00.000Z","managerNote":"Thanks","expenseEntries":$expenses,
            "priceWorkEntries":[{"id":"$derivedId","title":"Extra wall","amount":100,"managerDecision":"approved","managerRevisedAmount":null}]}""",
    )

    private var managerSigned = false
    private var readNow = loaded()
    private var planInput: JsonObject? = null

    /** `timesheetSavePlan` for ✓ on exp-1: its review, and the list with the decision in it, the row's date as it is stored. */
    private val planAnswer = json(
        """{"action":"update","update":{"extraEntryReviews.exp-1":{"decision":"approved","revisedAmount":null,"reviewedByUserId":"mgr1","reviewedAtMs":$now},
              "expenseEntries":[{"id":"exp-1","title":"Parking","details":"NCP","jobNumber":"J-1","amount":12.5,"date":{"seconds":1764936000,"nanoseconds":500000000},
                "evidence":[{"path":"organizations/org1/claims/op1/r.jpg","name":"r.jpg","kind":"photo"}],"managerDecision":"approved","managerRevisedAmount":null}]},
            "deleteKeys":[],"timestampFields":["expenseEntries.0.date"],"serverTimestampFields":["updatedAt"],"withWriteMetadata":true,"refusal":null,"entryReviews":{}}""",
    )
    private var plan: JsonElement = planAnswer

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
        "timesheetLoadedSheet" to { _ -> readNow },
        "timesheetSavePlan" to { a -> planInput = a[0].jsonObject; plan },
    )

    private class Rig(val reviewer: TimesheetEntryReviewer, val sink: FakeSink, val engine: CannedEngine)

    private fun rig(online: Boolean = true, stored: JsonObject? = sheet, without: String? = null): Rig {
        val engine = CannedEngine(without?.let { answers() - it } ?: answers())
        val sink = FakeSink()
        stored?.let { sink.docs[path] = it }
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return Rig(TimesheetEntryReviewer(engine, writer, OfflineGate(engine), MutableStateFlow(online), nowMs = { now }), sink, engine)
    }

    private val request = EntryReviewRequest(docId, "op1", listOf("op1", "op1-old"), "2025-12-01", "2025-12-14", reviewer, shown = loaded())

    private suspend fun Rig.approve(entryId: String = "exp-1", request: EntryReviewRequest = this@TimesheetEntryReviewerTest.request) =
        reviewer.decide(session, request, TimesheetEntryKinds.EXPENSE, entryId, TimesheetEntryDecisions.APPROVED)

    /** RULEBOOK §8 1.171.0: failed before, when the whole stored list went back as this phone had read it. */
    @Test
    fun aDecisionGoesThroughTheSavePlan() = runTest {
        val r = rig()
        assertEquals(EntryReviewOutcome.Saved, r.approve())
        val asked = planInput!!
        assertEquals("the sheet as it is stored, and as the page showed it", listOf(sheet, loaded()), listOf(asked["stored"], asked["loaded"]))
        assertEquals(
            "the page's sheet, and one decision with no amount of its own",
            JsonObject(loaded() + ("expenseEntries" to JsonArray(listOf(json("""{"id":"exp-1","title":"Parking","amount":12.5,"managerDecision":"approved","managerRevisedAmount":null}"""))))),
            asked["next"],
        )
        assertEquals(
            json("""{"writerUserId":"mgr1","writerIsReviewer":true,"subjectHasLineManager":true,"organizationId":"org1","userId":"op1","documentId":"$docId",
                "ownerUserIds":["op1","op1-old"],"timeZone":"Europe/London","period":{"startDayKey":"2025-12-01","endDayKey":"2025-12-14"},"nowMs":$now,"makingChanges":false}"""),
            JsonObject(asked - setOf("stored", "loaded", "next")),
        )
        // Written as the plan says, and nothing else: its reviews, and the list with the kept row's date as it was stored.
        val (written, fields) = r.sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(setOf("extraEntryReviews.exp-1", "expenseEntries", "updatedAt", "updatedBy", "updatedFrom"), fields.keys)
        assertEquals("approved", (fields["extraEntryReviews.exp-1"] as Map<*, *>)["decision"])
        @Suppress("UNCHECKED_CAST")
        val row = (fields["expenseEntries"] as List<Map<String, Any?>>).single()
        assertEquals("approved", row["managerDecision"])
        assertEquals("TIMESTAMP(1764936000500)", row["date"])
        assertEquals(listOf(mapOf("path" to "organizations/org1/claims/op1/r.jpg", "name" to "r.jpg", "kind" to "photo")), row["evidence"])
        assertEquals(listOf("mgr1", "android", "SERVER_TIME"), listOf("updatedBy", "updatedFrom", "updatedAt").map(fields::get))
    }

    @Test
    fun decliningPriceWorkWithoutAStoredIdFindsItByTheRulebooksId() = runTest {
        val r = rig()
        assertEquals(EntryReviewOutcome.Saved, r.reviewer.decide(session, request, TimesheetEntryKinds.PRICE_WORK, derivedId, TimesheetEntryDecisions.DECLINED))
        val next = planInput!!["next"]!!.jsonObject
        assertEquals(json("""{"id":"$derivedId","title":"Extra wall","amount":100,"managerDecision":"declined","managerRevisedAmount":null}"""), (next["priceWorkEntries"] as JsonArray).single())
        assertEquals("the expense keeps its own decision", loaded()["expenseEntries"], next["expenseEntries"])
    }

    /** The person changed the expense after this page was drawn: the plan is told both, and its words are shown. */
    @Test
    fun anOlderPageIsRefusedInTheRulesWords() = runTest {
        plan = JsonObject(planAnswer + mapOf("action" to JsonPrimitive("refused"), "refusal" to JsonPrimitive("This timesheet changed after you opened it.")))
        val changed = json(sheet.toString().replace("12.5", "80"))
        readNow = loaded("""[{"id":"exp-1","title":"Parking","amount":80,"managerDecision":"pending","managerRevisedAmount":null},{"id":"exp-2","amount":9}]""")
        val r = rig(stored = changed)
        assertEquals(EntryReviewOutcome.Changed("This timesheet changed after you opened it."), r.approve())
        assertEquals(changed to loaded(), planInput!!["stored"] to planInput!!["loaded"])
        assertEquals("nothing the page never showed is in the save", 1, (planInput!!["next"]!!.jsonObject["expenseEntries"] as JsonArray).size)
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun offlineNothingIsWrittenAndTheRulebooksWordsAreGiven() = runTest {
        val r = rig(online = false)
        assertEquals(EntryReviewOutcome.Offline("Connect to the internet to change this"), r.approve())
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test
    fun aSheetSignedOffMeanwhileIsNotChanged() = runTest {
        managerSigned = true
        val r = rig()
        assertEquals(EntryReviewOutcome.NoLongerDecidable, r.approve())
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun aMissingSheetOrEntryIsGone() = runTest {
        val gone = EntryReviewOutcome.Gone("This was deleted on another device.")
        val noSheet = rig(stored = null)
        assertEquals(gone, noSheet.approve())
        // Deleted by its person since the page was drawn.
        readNow = loaded("[]")
        val noEntry = rig()
        assertEquals(gone, noEntry.approve())
        assertTrue(noSheet.sink.committedUpdates.isEmpty())
        assertTrue(noEntry.sink.committedUpdates.isEmpty())
    }

    @Test
    fun nothingIsWrittenWhenNothingChanges() = runTest {
        plan = JsonObject(planAnswer + mapOf("action" to JsonPrimitive("none"), "update" to JsonObject(emptyMap()), "timestampFields" to JsonArray(emptyList())))
        val r = rig()
        assertEquals("the page has nothing new to wait for", EntryReviewOutcome.AlreadySaved, r.approve())
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    /** Never "The server refused it." alone: what was not saved comes first. */
    @Test
    fun aRefusedSaveSaysWhatWasNotSavedAndWhy() = runTest {
        for ((code, words) in listOf("permission-denied" to "Could not save the timesheet. The server refused it.", "aborted" to "Could not save the timesheet. Try again.")) {
            val r = rig()
            r.sink.transactionErrors.addLast(Refusal(code))
            assertEquals(EntryReviewOutcome.Failed(words), r.approve())
        }
    }

    @Test
    fun aServerOutOfReachMidSaveGivesTheRulebooksOfflineWords() = runTest {
        val r = rig()
        r.sink.transactionErrors.addLast(Refusal("unavailable"))
        assertEquals(EntryReviewOutcome.Offline("Connect to the internet to change this"), r.approve())
    }

    @Test
    fun aSheetWithASignedBookingsRecordIsHeldBackUntilP232() = runTest {
        val withRecord = JsonObject(sheet + ("operativeSignedBookings" to Json.parseToJsonElement("""[{"bookingId":"b1","collection":"bookings"}]""")))
        val r = rig(stored = withRecord)
        assertEquals(false, r.engine.timesheetEntriesDecidable(withRecord, reviewer))
        assertEquals(true, r.engine.timesheetEntriesOpenToReview(withRecord, reviewer))
        assertEquals(EntryReviewOutcome.NoLongerDecidable, r.approve())
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun noRulebookAnswerWritesNothing() = runTest {
        for (rule in listOf("offlineAvailability", "EDIT_OF_MISSING_DOCUMENT_MESSAGE", "parseTimesheetStatusFields", "timesheetLoadedSheet", "timesheetSavePlan")) {
            val r = rig(without = rule)
            assertEquals(rule, EntryReviewOutcome.RulesUnavailable, r.approve())
            assertTrue(rule, r.sink.committedUpdates.isEmpty())
        }
        // An answer of the wrong shape, a refusal without its words, a new sheet, or an instant that is not where it says.
        for (wrong in listOf(
            JsonPrimitive("not a plan"), JsonObject(planAnswer + ("action" to JsonPrimitive("refused"))), JsonObject(planAnswer + ("action" to JsonPrimitive("create"))),
            JsonObject(planAnswer + ("timestampFields" to JsonArray(listOf(JsonPrimitive("expenseEntries.3.date"))))),
        )) {
            plan = wrong
            val r = rig()
            assertEquals("$wrong", EntryReviewOutcome.RulesUnavailable, r.approve())
            assertTrue(r.sink.committedUpdates.isEmpty())
        }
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
