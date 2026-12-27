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
import org.junit.Assert.assertNull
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
 * A reviewer's revision of an exported timesheet (A67, [TimesheetRevisions]) with canned rulebook answers: what is written,
 * who is told, and what is left alone. The real rules answer on the emulator (`TimesheetRevisionRulesTest`,
 * `ManagerTimesheetRulesEmulatorTest`).
 */
class TimesheetRevisionsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val org = "organizations/org1"
    private val exportedId = "timesheet_u1_1794787200"
    private val draftId = "${exportedId}_rev1"
    private val exportedPath = "$org/settings/$exportedId"
    private val draftPath = "$org/settings/$draftId"
    private val session = Session("m1", null, "org1", "Acme", "Europe/London", "manager", json("""{"id":"m1"}"""), JsonObject(emptyMap()))
    private val inputs = OwnLabourInputs(
        person = json("""{"id":"u1"}"""), payProfile = null, aliasUserIds = null, roster = listOf(json("""{"id":"u1"}""")), bookings = emptyList(), managerSiteBookings = emptyList(),
        operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = JsonObject(emptyMap()),
        bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
    )
    private val exported = ManagerSheetRequest(exportedId, "u1", listOf("u1"), "2026-11-16", "2026-11-30", inputs, SheetReviewer(reviewer = true, subjectSelfSigned = false), shown = JsonObject(emptyMap()))
    private val draft = exported.copy(documentId = draftId)

    private val monday = """{"seconds":1794787200,"nanoseconds":123456789}"""
    private val stored = json("""{"userId":"u1","weekStart":$monday,"exportedAt":$monday,"managerNote":"note"}""")
    private val storedDraft = json("""{"userId":"u1","revisionDraft":true,"previousVersionId":"$exportedId"}""")
    private val asked = mutableMapOf<String, MutableList<JsonArray>>()
    private val told = mutableListOf<RevisionToSign>()

    private fun rules(vararg changes: Pair<String, JsonElement>): Map<String, (JsonArray) -> JsonElement> = (
        cannedWriteRules + mapOf<String, (JsonArray) -> JsonElement>(
            "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
            "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
            "timesheetSnapshotReady" to { a ->
                if (a[0].jsonObject["bookingsLoaded"] == JsonPrimitive(true)) json("""{"ready":true,"failed":false,"message":null}""")
                else json("""{"ready":false,"failed":false,"message":"Loading bookings…"}""")
            },
            "parsePayrollTimePolicyState" to { _ -> JsonObject(emptyMap()) },
            "timesheetPayrollLines" to { _ -> json("""{"lines":[{"id":"op-b1-normal","bookingFingerprint":"f1","amount":255,"paidHours":8,"title":"x"}],"calculationFailed":false}""") },
            "timesheetRevisionCreateFields" to { a ->
                val previous = a[0].jsonObject["previous"]!!.jsonObject["data"]!!.jsonObject
                if (previous["exportedAt"] == null) JsonNull else json(
                    """{"documentId":"$draftId","revision":1,"fields":{"userId":"u1","weekStart":${previous["weekStart"]},"payrollLineReviews":null,"previousVersionId":"$exportedId","revisionDraft":true},
                        "timestampFields":["weekStart"],"serverTimestampFields":["revisionCreatedAt","updatedAt"]}""",
                )
            },
            "parseTimesheetRevisionDocId" to { _ -> json("""{"documentId":"$draftId","baseDocumentId":"$exportedId","revision":1}""") },
            "timesheetRevisionDraftSendWriteFields" to { a -> if (a[0].jsonObject["revisionDraft"] == JsonPrimitive(true)) json("""{"set":{},"remove":["revisionDraft"]}""") else JsonNull },
            "timesheetRevisionIsDraft" to { a -> JsonPrimitive(a[0].jsonObject["revisionDraft"] == JsonPrimitive(true)) },
            "timesheetRevisionCancelOutcome" to { a ->
                if (a[0].jsonObject["refusedCount"] == JsonPrimitive(0)) json("""{"deleteDraft":true,"message":"Revision cancelled."}""") else json("""{"deleteDraft":false,"message":"The revision was kept."}""")
            },
            "TIMESHEET_REVISION_DRAFT_SENT_MESSAGE" to { _ -> JsonPrimitive("Sent.") },
            // The reviewer changed nothing on the draft: a test that is about it says otherwise.
            "TIMESHEET_REVIEWER_UNDO_NOT_ALLOWED_MESSAGE" to { _ -> JsonPrimitive("You can't book this job.") },
            "TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE" to { _ -> JsonPrimitive("You can't change this booking.") },
            "timesheetReviewerSessionRecords" to { _ -> JsonArray(emptyList()) },
            "timesheetReviewerUndoPlan" to { _ -> json("""{"actions":[],"reviews":{"set":{},"remove":[]},"entries":[],"removeRecordKeys":[],"changeCount":0,"refusedCount":0}""") },
        ) + mapOf(*changes).mapValues { (_, answer) -> { _: JsonArray -> answer } }
    ).mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } }

    private fun rig(rules: Map<String, (JsonArray) -> JsonElement> = rules(), online: Boolean = true): Pair<TimesheetRevisions, FakeSink> {
        asked.clear()
        told.clear()
        val engine = CannedEngine(rules)
        val sink = FakeSink()
        sink.docs[exportedPath] = stored
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val gate = OfflineGate(engine)
        val undo = ReviewerChangesUndo(engine, writer, gate, MutableStateFlow(true), scope)
        return TimesheetRevisions(engine, writer, gate, MutableStateFlow(online), scope, undo) { _, revision -> told += revision } to sink
    }

    private fun nothingWritten(why: String, sink: FakeSink) {
        assertTrue(why, sink.committed.flatten().isEmpty() && sink.committedUpdates.isEmpty())
        assertTrue(why, told.isEmpty())
    }

    /** The security rules compare every copied field with the version it corrects: a time goes back to the nanosecond. */
    @Test fun aRevisionIsTheRulesDocumentWithItsTimesAsTheyAreStored() = runTest {
        val (revisions, sink) = rig()
        assertEquals(RevisionOutcome.Open(draftId), revisions.create(session, exported))
        val (path, fields) = sink.committed.flatten().single()
        assertEquals(draftPath, path)
        assertEquals(setOf("userId", "weekStart", "payrollLineReviews", "previousVersionId", "revisionDraft", "revisionCreatedAt", "updatedAt", "updatedBy", "updatedFrom"), fields!!.keys)
        assertEquals("TIMESTAMP(1794787200123)", fields["weekStart"])
        assertNull("a stored null is copied", fields["payrollLineReviews"])
        assertEquals(listOf(true, "SERVER_TIME", "m1", "android"), listOf("revisionDraft", "revisionCreatedAt", "updatedBy", "updatedFrom").map(fields::get))
        assertTrue("the exported version is never touched, and nobody is told", sink.committedUpdates.isEmpty() && told.isEmpty())
        val asked = asked.getValue("timesheetRevisionCreateFields").single()[0].jsonObject
        assertEquals(json("""{"documentId":"$exportedId","data":$stored}"""), asked["previous"])
        assertEquals(json("""{"id":"op-b1-normal","bookingFingerprint":"f1","amount":255,"paidHours":8}"""), asked["liveLines"]!!.jsonArray.single())
        assertEquals(listOf(JsonPrimitive("m1"), JsonPrimitive(false), JsonPrimitive(true)), listOf("writerUserId", "writerIsSubject", "draft").map(asked::get))
    }

    /**
     * RULEBOOK §8 1.189.0: a day of another company's person stays at what they signed, so a decision on it is compared with
     * that amount, as web's `payroll.lineItems`. Failed before: it was compared at today's rate.
     */
    @Test fun aDayOfAnotherCompanysPersonIsComparedAsTheySignedIt() = runTest {
        val loaded = json("""{"exportedAtStored":true,"userId":"u1"}""")
        val asSigned = Json.parseToJsonElement("""[{"id":"op-b1-normal","bookingFingerprint":"f1","amount":200,"paidHours":8,"title":"x"}]""")
        val answers = rules("timesheetLoadedSheet" to loaded, "timesheetLinesAsSigned" to asSigned)
        val visitor = exported.copy(inputs = inputs.copy(otherCompanyPerson = true))
        val (revisions, _) = rig(answers)
        assertEquals(RevisionOutcome.Open(draftId), revisions.create(session, visitor))
        assertEquals("the exported version, as it is stored", stored, asked.getValue("timesheetLoadedSheet").single()[0])
        val question = asked.getValue("timesheetLinesAsSigned").single()[0].jsonObject
        assertEquals(loaded, question["sheet"])
        assertEquals(JsonPrimitive(255), question.getValue("lines").jsonArray.single().jsonObject["amount"])
        fun compared() = asked.getValue("timesheetRevisionCreateFields").single()[0].jsonObject.getValue("liveLines").jsonArray.single().jsonObject["amount"]
        assertEquals(JsonPrimitive(200), compared())

        val (own, _) = rig(answers)
        own.create(session, exported)
        assertEquals("anybody else's at today's", JsonPrimitive(255), compared())
        assertNull(asked["timesheetLinesAsSigned"])

        val (silent, sink) = rig(answers - "timesheetLinesAsSigned")
        assertEquals(RevisionOutcome.Stopped(ManagerSaveOutcome.RulesUnavailable), silent.create(session, visitor))
        nothingWritten("no answer", sink)
    }

    @Test fun oneThatIsThereAlreadyIsOpenedAndNothingIsWritten() = runTest {
        val (revisions, sink) = rig()
        sink.docs[draftPath] = storedDraft
        assertEquals(RevisionOutcome.Open(draftId, alreadyOpen = true), revisions.create(session, exported))
        nothingWritten("made by another reviewer", sink)
    }

    @Test fun nothingIsCreatedBeforeTheBookingsAreInOrFromASheetThatIsNotExported() = runTest {
        val (loading, none) = rig()
        val waiting = exported.copy(inputs = inputs.copy(bookingsLoaded = false))
        assertEquals(RevisionOutcome.Stopped(ManagerSaveOutcome.NotLoaded("Loading bookings…")), loading.create(session, waiting))
        nothingWritten("bookings", none)
        val (open, sheet) = rig()
        sheet.docs[exportedPath] = JsonObject(stored - "exportedAt")
        assertEquals(RevisionOutcome.Stopped(ManagerSaveOutcome.NotNow), open.create(session, exported))
        nothingWritten("not exported", sheet)
        val (gone, missing) = rig()
        missing.docs.remove(exportedPath)
        assertEquals(RevisionOutcome.Stopped(ManagerSaveOutcome.Gone("This was deleted on another device.")), gone.create(session, exported))
        nothingWritten("gone", missing)
    }

    @Test fun sendingEndsTheDraftAndTellsThePerson() = runTest {
        val (revisions, sink) = rig()
        sink.docs[draftPath] = storedDraft
        assertEquals(RevisionOutcome.Told("Sent."), revisions.send(session, draft))
        assertEquals(listOf(draftPath to mapOf("revisionDraft" to "DELETE", "updatedBy" to "m1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")), sink.committedUpdates.toList())
        assertEquals("its number is in its id", JsonPrimitive(1), asked.getValue("timesheetRevisionDraftSendWriteFields").single()[0].jsonObject["revision"])
        assertEquals(listOf(RevisionToSign(inputs.person, draftId, "2026-11-16")), told)
    }

    @Test fun aRevisionThatIsNoLongerADraftIsNeitherSentNorCancelled() = runTest {
        val (revisions, sink) = rig()
        sink.docs[draftPath] = JsonObject(storedDraft - "revisionDraft")
        assertEquals(RevisionOutcome.Stopped(ManagerSaveOutcome.NotNow), revisions.send(session, draft))
        assertEquals(RevisionOutcome.Stopped(ManagerSaveOutcome.NotNow), revisions.cancel(session, draft, exportedId))
        nothingWritten("sent on another device", sink)
    }

    @Test fun cancellingDeletesTheDraftAndShowsTheExportedVersion() = runTest {
        val (revisions, sink) = rig()
        sink.docs[draftPath] = storedDraft
        assertEquals(RevisionOutcome.Open(exportedId, "Revision cancelled."), revisions.cancel(session, draft, exportedId))
        assertEquals("deleted", listOf(draftPath to null), sink.committed.flatten())
        assertTrue(sink.committedUpdates.isEmpty() && told.isEmpty())
    }

    /** RULEBOOK §8 1.98.0: a booking that cannot go back keeps the draft, and the reviewer reads why. */
    @Test fun aChangeThatCannotGoBackKeepsTheDraft() = runTest {
        val record = json("""{"key":"bookings__b1","kind":"booking","value":{"bookingId":"b1","collection":"bookings","deleted":false}}""")
        val plan = json(
            """{"actions":[{"kind":"refuse","key":"bookings__b1","collection":"bookings","bookingId":"b1","message":"It was changed again."}],
                "reviews":{"set":{},"remove":[]},"entries":[],"removeRecordKeys":[],"changeCount":1,"refusedCount":1}""",
        )
        val (revisions, sink) = rig(rules(
            "timesheetReviewerSessionRecords" to JsonArray(listOf(record)), "timesheetReviewerUndoPlan" to plan, "bookingTombstonePath" to JsonPrimitive("$org/deletedBookings/b1"),
        ))
        sink.docs[draftPath] = storedDraft
        assertEquals(RevisionOutcome.Told("The revision was kept. It was changed again.", kept = true), revisions.cancel(session, draft, exportedId))
        nothingWritten("kept", sink)
    }

    @Test fun nothingIsWrittenOfflineWithoutTheRulesOrByAnybodyElse() = runTest {
        suspend fun all(revisions: TimesheetRevisions, by: SheetReviewer = exported.who) = listOf(
            revisions.create(session, exported.copy(who = by)), revisions.send(session, draft.copy(who = by)), revisions.cancel(session, draft.copy(who = by), exportedId),
        )
        val (offline, none) = rig(online = false)
        assertEquals(List(3) { RevisionOutcome.Stopped(ManagerSaveOutcome.Offline("Connect to the internet to change this")) }, all(offline))
        nothingWritten("offline", none)
        val (person, theirs) = rig()
        assertEquals(List(3) { RevisionOutcome.Stopped(ManagerSaveOutcome.NotNow) }, all(person, SheetReviewer(reviewer = false, subjectSelfSigned = false)))
        nothingWritten("not a reviewer", theirs)
        val needs = listOf(
            "timesheetRevisionCreateFields" to 0, "timesheetPayrollLines" to 0, "timesheetRevisionDraftSendWriteFields" to 1, "TIMESHEET_REVISION_DRAFT_SENT_MESSAGE" to 1,
            "timesheetRevisionCancelOutcome" to 2, "timesheetRevisionIsDraft" to 2, "timesheetReviewerSessionRecords" to 2,
        )
        for ((rule, which) in needs) {
            val (revisions, sink) = rig(rules() - rule)
            sink.docs[draftPath] = storedDraft
            val outcome = when (which) {
                0 -> revisions.create(session, exported)
                1 -> revisions.send(session, draft)
                else -> revisions.cancel(session, draft, exportedId)
            }
            assertEquals(rule, RevisionOutcome.Stopped(ManagerSaveOutcome.RulesUnavailable), outcome)
            nothingWritten(rule, sink)
        }
    }

    @Test fun aRefusedOrDroppedSaveTellsNobody() = runTest {
        val (refused, sink) = rig()
        sink.docs[draftPath] = storedDraft
        sink.transactionErrors += Refusal("permission-denied")
        assertEquals(RevisionOutcome.Stopped(ManagerSaveOutcome.Failed("The revision could not be sent. The server refused it.")), refused.send(session, draft))
        sink.transactionErrors += Refusal("permission-denied")
        assertEquals(RevisionOutcome.Stopped(ManagerSaveOutcome.Failed("Failed to create the revision. The server refused it.")), refused.create(session, exported))
        nothingWritten("refused", sink)
        sink.transactionErrors += Refusal("unavailable")
        assertEquals(RevisionOutcome.Stopped(ManagerSaveOutcome.Offline("Connect to the internet to change this")), refused.send(session, draft))
        nothingWritten("dropped", sink)
    }
}
