package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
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
 * "Cancel changes" (A67, [ReviewerChangesUndo]) with canned rulebook answers: what is written, in which commits, and what a
 * booking that cannot be put back says. The real plan and the security rules are tested on the emulator
 * (`TimesheetMakeChangesRulesTest`, `ReviewerChangesUndoRulesEmulatorTest`).
 */
class ReviewerChangesUndoTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val docId = "timesheet_u1_1794787200"
    private val org = "organizations/org1"
    private val sheetPath = "$org/settings/$docId"
    private val session = Session("m1", null, "org1", "Acme", "Europe/London", "manager", json("""{"id":"m1"}"""), JsonObject(emptyMap()))
    private val inputs = OwnLabourInputs(
        person = json("""{"id":"u1"}"""), payProfile = null, aliasUserIds = null, roster = emptyList(), bookings = emptyList(), managerSiteBookings = emptyList(),
        operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = JsonObject(emptyMap()),
        bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
    )
    private val request = ManagerSheetRequest(docId, "u1", listOf("u1"), "2026-11-16", "2026-11-30", inputs, SheetReviewer(reviewer = true, subjectSelfSigned = false), shown = JsonObject(emptyMap()))

    private val day = """{"seconds":1795392000,"nanoseconds":5000000}"""
    private val edits = json(
        """{"bookings__b1":{"bookingId":"b1","collection":"bookings","deleted":false,"editedAt":$day},
            "bookings__b2":{"bookingId":"b2","collection":"bookings","deleted":true,"editedAt":$day},
            "review__extra__e1":{"entryId":"e1"}}""",
    )
    private val expenses = json(
        """{"rows":[{"id":"e0","amount":7,"date":$day,"managerDecision":"approved","managerRevisedAmount":null},
            {"id":"e1","amount":12.5,"date":$day,"evidence":[{"path":"r.jpg"}],"managerDecision":"declined","managerRevisedAmount":null}]}""",
    ).getValue("rows")
    private val sheet = JsonObject(mapOf("managerSignedAt" to json(day), "reviewerBookingEdits" to edits, "expenseEntries" to expenses))
    private val restore = """{"kind":"restore","key":"bookings__b1","collection":"bookings","bookingId":"b1","set":{"workStartTime":"07:30"},"remove":["otMultiplierOverride"]}"""
    private val recreate = """{"kind":"recreate","key":"bookings__b2","collection":"bookings","oldBookingId":"b2","data":{"operativeId":"u1","date":$day,"restoredFrom":"b2"}}"""
    private fun refuse(key: String, id: String) = """{"kind":"refuse","key":"$key","collection":"bookings","bookingId":"$id","message":"$id was changed again."}"""

    private val asked = mutableListOf<JsonObject>()

    /** The plan as the rule gives it for the bookings it was asked about; [actions] by booking id. */
    private fun rules(actions: Map<String, String> = mapOf("b1" to restore, "b2" to recreate), vararg changes: Pair<String, JsonElement>): Map<String, (JsonArray) -> JsonElement> =
        cannedWriteRules + mapOf<String, (JsonArray) -> JsonElement>(
            "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
            "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
            "TIMESHEET_REVIEWER_CANCEL_CHANGES_DONE_MESSAGE" to { _ -> JsonPrimitive("Changes cancelled.") },
            "TIMESHEET_REVIEWER_UNDO_NOT_ALLOWED_MESSAGE" to { _ -> JsonPrimitive("You can't book this job.") },
            "TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE" to { _ -> JsonPrimitive("You can't change this booking.") },
            "bookingTombstonePath" to { a -> JsonPrimitive("$org/deletedBookings/${(a[1] as JsonPrimitive).content}") },
            "timesheetReviewerSessionRecords" to { a ->
                JsonArray((a[0].jsonObject["reviewerBookingEdits"] as? JsonObject).orEmpty().map { (key, value) ->
                    JsonObject(mapOf("key" to JsonPrimitive(key), "kind" to JsonPrimitive(if (key.startsWith("review__")) "review" else "booking"), "value" to value))
                })
            },
            "timesheetReviewerUndoPlan" to { a ->
                val input = a[0].jsonObject
                asked += input
                val ids = input["bookings"]!!.jsonArray.map { (it.jsonObject["bookingId"] as JsonPrimitive).content }
                // With no booking read, every booking left is refused, as the real rule does.
                val left = (input["sheet"]!!.jsonObject["reviewerBookingEdits"] as? JsonObject).orEmpty().filterKeys { it.startsWith("bookings__") }
                val plan = if (ids.isEmpty()) left.map { (key, value) -> refuse(key, (value.jsonObject["bookingId"] as JsonPrimitive).content) } else ids.mapNotNull(actions::get)
                json("""{"actions":[${plan.joinToString()}],"reviews":{"set":{"extraEntryReviews.e1":{"decision":"approved","reviewedAt":$day}},"remove":["extraEntryReviews.e2"]},
                    "entries":[{"list":"expenseEntries","index":1,"id":"e1","set":{"managerDecision":"approved","managerRevisedAmount":null}}],
                    "removeRecordKeys":["review__extra__e1"],"changeCount":3,"refusedCount":${plan.count { "refuse" in it }}}""")
            },
            "timesheetReviewerRestoredRecords" to { a ->
                val i = a[0].jsonObject
                json("""{"old":{"key":"bookings__b2","value":{"bookingId":"b2","editedAt":$day,"restoredAs":${i["newBookingId"]}}},"created":{"key":"bookings__new","value":{"bookingId":"new","restoredFrom":"b2"}}}""")
            },
        ) + mapOf(*changes).mapValues { (_, answer) -> { _: JsonArray -> answer } }

    private fun rig(rules: Map<String, (JsonArray) -> JsonElement> = rules(), online: Boolean = true): Pair<ReviewerChangesUndo, FakeSink> {
        asked.clear()
        val engine = CannedEngine(rules)
        val sink = FakeSink()
        sink.docs[sheetPath] = sheet
        sink.docs["$org/bookings/b1"] = json("""{"workStartTime":"06:00"}""")
        sink.docs["$org/deletedBookings/b2"] = json("""{"bookingId":"b2"}""")
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return ReviewerChangesUndo(engine, writer, OfflineGate(engine), MutableStateFlow(online), CoroutineScope(Dispatchers.Unconfined), newId = { "new" }) to sink
    }

    private val by = mapOf("updatedBy" to "m1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")

    @Test fun everyChangeGoesBackEachBookingWithItsRecord() = runTest {
        val (undo, sink) = rig()
        assertEquals(ManagerSaveOutcome.BookingChanged("Changes cancelled."), undo.cancel(session, request))

        val (hours, record, restored, decisions) = sink.committedUpdates
        assertEquals("$org/bookings/b1" to mapOf("workStartTime" to "07:30", "otMultiplierOverride" to "DELETE") + by, hours)
        assertEquals(sheetPath to mapOf("reviewerBookingEdits.bookings__b1" to "DELETE") + by, record)

        val (path, booking) = sink.committed.flatten().single()
        assertEquals("under a new id: the old one stays deleted", "$org/bookings/new", path)
        assertEquals(
            mapOf("operativeId" to "u1", "date" to "TIMESTAMP(1795392000005)", "restoredFrom" to "b2", "id" to "new", "createdAt" to "SERVER_TIME") + by, booking,
        )
        assertEquals(sheetPath, restored.first)
        assertEquals(mapOf("bookingId" to "b2", "editedAt" to "TIMESTAMP(1795392000005)", "restoredAs" to "new"), restored.second["reviewerBookingEdits.bookings__b2"])
        assertEquals(mapOf("bookingId" to "new", "restoredFrom" to "b2", "editedAt" to "SERVER_TIME"), restored.second["reviewerBookingEdits.bookings__new"])

        assertEquals(sheetPath, decisions.first)
        assertEquals(mapOf("decision" to "approved", "reviewedAt" to "TIMESTAMP(1795392000005)"), decisions.second["extraEntryReviews.e1"])
        assertEquals(setOf("extraEntryReviews.e1", "extraEntryReviews.e2", "expenseEntries", "reviewerBookingEdits.review__extra__e1") + by.keys, decisions.second.keys)

        // Each booking is asked about by itself, as the server has it now.
        assertEquals(json("""{"collection":"bookings","bookingId":"b1","data":{"workStartTime":"06:00"},"tombstoned":false}"""), asked[0]["bookings"]!!.jsonArray.single())
        assertEquals(listOf(JsonNull, JsonPrimitive(true)), asked[1]["bookings"]!!.jsonArray.single().jsonObject.run { listOf(get("data"), get("tombstoned")) })
    }

    @Test fun aBookingThatCannotGoBackKeepsItsRecordAndSaysWhy() = runTest {
        val (undo, sink) = rig(rules(mapOf("b1" to refuse("bookings__b1", "b1"), "b2" to recreate)))
        assertEquals(ManagerSaveOutcome.BookingChanged("Changes cancelled. b1 was changed again.", complete = false), undo.cancel(session, request))
        assertTrue(sink.committedUpdates.none { it.first == "$org/bookings/b1" || "reviewerBookingEdits.bookings__b1" in it.second })

        // The security rules refuse it: in the rulebook's words, and the rest still goes back.
        val (refused, theirs) = rig()
        theirs.transactionErrors += listOf(null, Refusal("permission-denied"), Refusal("permission-denied"))
        assertEquals(ReviewerUndoOutcome.Done(listOf("You can't change this booking.", "You can't book this job.")), refused.undo(session, request))
        assertTrue(theirs.committed.flatten().isEmpty())
        assertEquals(1, theirs.committedUpdates.size)
    }

    /** Put back on another device, or signed off again since: nothing is written twice. */
    @Test fun whatIsNotInThePlanAnyMoreIsLeftAlone() = runTest {
        val (undo, sink) = rig(rules(emptyMap()))
        assertEquals(ReviewerUndoOutcome.Done(emptyList()), undo.undo(session, request))
        assertTrue(sink.committed.flatten().isEmpty())
        assertEquals("only the decisions", listOf(sheetPath), sink.committedUpdates.map { it.first })
    }

    /**
     * RULEBOOK §8 1.173.0 (P785, known issue #840): the entry keeps the decision too, and its own lower one wins. Failed before: only
     * the review went back, so the £12.50 stayed at £0.
     */
    @Test fun theEntryItselfGetsItsDecisionBackInTheSameCommit() = runTest {
        val (undo, sink) = rig(rules(emptyMap()))
        assertEquals(ReviewerUndoOutcome.Done(emptyList()), undo.undo(session, request))
        val (path, fields) = sink.committedUpdates.single()
        assertEquals("with the review and its record", sheetPath to "DELETE", path to fields["reviewerBookingEdits.review__extra__e1"])
        assertEquals("approved", (fields["extraEntryReviews.e1"] as Map<*, *>)["decision"])
        // The stored list, only the two values of that entry replaced: its day is a time again, its file is still there.
        assertEquals(
            listOf(
                mapOf("id" to "e0", "amount" to 7L, "date" to "TIMESTAMP(1795392000005)", "managerDecision" to "approved", "managerRevisedAmount" to null),
                mapOf(
                    "id" to "e1", "amount" to 12.5, "date" to "TIMESTAMP(1795392000005)", "evidence" to listOf(mapOf("path" to "r.jpg")),
                    "managerDecision" to "approved", "managerRevisedAmount" to null,
                ),
            ),
            fields["expenseEntries"],
        )
        assertTrue("a list nothing goes back in is not written", "priceWorkEntries" !in fields)
    }

    /** The sheet had no reviews before the changes: the plan names the whole map, and two lists may be written at once. */
    @Test fun aSheetWithoutReviewsHasNoneAfterwards() = runTest {
        val plan = json(
            """{"actions":[],"reviews":{"set":{},"remove":["extraEntryReviews"]},"entries":[
                {"list":"expenseEntries","index":1,"id":"e1","set":{"managerDecision":"edited","managerRevisedAmount":20}},
                {"list":"priceWorkEntries","index":0,"id":"p1","set":{"managerDecision":null,"managerRevisedAmount":null}}],
                "removeRecordKeys":["review__extra__e1"],"changeCount":1,"refusedCount":0}""",
        )
        val (undo, sink) = rig(rules(emptyMap(), "timesheetReviewerUndoPlan" to plan))
        sink.docs[sheetPath] = JsonObject(sheet + ("priceWorkEntries" to JsonArray(listOf(json("""{"id":"p1","amount":100,"managerDecision":"edited","managerRevisedAmount":5}""")))))
        assertEquals(ReviewerUndoOutcome.Done(emptyList()), undo.undo(session, request))
        val fields = sink.committedUpdates.single().second
        assertEquals("DELETE", fields["extraEntryReviews"])
        assertEquals(setOf("extraEntryReviews", "expenseEntries", "priceWorkEntries", "reviewerBookingEdits.review__extra__e1") + by.keys, fields.keys)
        assertEquals(listOf("edited", 20L), (fields["expenseEntries"] as List<*>).map { it as Map<*, *> }[1].run { listOf(get("managerDecision"), get("managerRevisedAmount")) })
        assertEquals(listOf(mapOf("id" to "p1", "amount" to 100L, "managerDecision" to null, "managerRevisedAmount" to null)), fields["priceWorkEntries"])
    }

    /** Never half a plan: an answer without the entries, or one that names an entry the sheet does not have, writes no decision at all. */
    @Test fun aPlanWithoutItsEntriesWritesNothing() = runTest {
        fun plan(entries: String) = json("""{"actions":[],"reviews":{"set":{"extraEntryReviews.e1":{"decision":"approved"}},"remove":[]},$entries"removeRecordKeys":["review__extra__e1"],"changeCount":1,"refusedCount":0}""")
        fun entry(list: String, index: String) = """"entries":[{"list":"$list","index":$index,"id":"e1","set":{"managerDecision":"approved","managerRevisedAmount":null}}],"""
        for (wrong in listOf("", entry("expenseEntries", "2"), entry("expenseEntries", "-1"), entry("expenseEntries", "\"1\""), entry("priceWorkEntries", "0"))) {
            val (undo, sink) = rig(rules(emptyMap(), "timesheetReviewerUndoPlan" to plan(wrong)))
            assertEquals(wrong, ReviewerUndoOutcome.Stopped(ManagerSaveOutcome.RulesUnavailable), undo.undo(session, request))
            assertTrue(wrong, sink.committedUpdates.isEmpty() && sink.committed.flatten().isEmpty())
        }
    }

    @Test fun noDecisionToPutBackWritesNothingMoreToTheSheet() = runTest {
        val plan = json("""{"actions":[],"reviews":{"set":{},"remove":[]},"entries":[],"removeRecordKeys":[],"changeCount":0,"refusedCount":0}""")
        val (undo, sink) = rig(rules(emptyMap(), "timesheetReviewerUndoPlan" to plan))
        assertEquals(ReviewerUndoOutcome.Done(emptyList()), undo.undo(session, request))
        assertTrue(sink.committedUpdates.isEmpty() && sink.committed.flatten().isEmpty())
    }

    @Test fun nothingIsWrittenOfflineWithoutTheRulesOrByAnybodyElse() = runTest {
        val (offline, none) = rig(online = false)
        assertEquals(ManagerSaveOutcome.Offline("Connect to the internet to change this"), offline.cancel(session, request))
        val (person, theirs) = rig()
        assertEquals(ManagerSaveOutcome.NotNow, person.cancel(session, request.copy(who = SheetReviewer(reviewer = false, subjectSelfSigned = false))))
        val sinks = listOf("timesheetReviewerSessionRecords", "timesheetReviewerUndoPlan", "TIMESHEET_REVIEWER_UNDO_NOT_ALLOWED_MESSAGE").map { rule ->
            val (undo, sink) = rig(rules() - rule)
            assertEquals(rule, ManagerSaveOutcome.RulesUnavailable, undo.cancel(session, request))
            sink
        } + none + theirs
        for (sink in sinks) {
            assertTrue(sink.committed.flatten().isEmpty())
            assertTrue(sink.committedUpdates.isEmpty())
        }
        val (gone, missing) = rig()
        missing.docs.remove(sheetPath)
        assertEquals(ManagerSaveOutcome.Gone("This was deleted on another device."), gone.cancel(session, request))
        val (dropped, lost) = rig()
        lost.transactionErrors += Refusal("unavailable")
        assertEquals(ManagerSaveOutcome.Offline("Connect to the internet to change this"), dropped.cancel(session, request))
        val (contended, busy) = rig()
        busy.transactionErrors += Refusal("aborted")
        assertEquals(ManagerSaveOutcome.Failed("The changes could not be cancelled. Try again."), contended.cancel(session, request))
    }
}
