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
import us.projectplanner.android.data.offline.OpenSessionReads
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.ReviewedBooking

/**
 * ✕ and ⚙ on a labour line under review (A67, [ManagerBookingEditor]) with canned rulebook answers: what is asked, what is written
 * and in one commit, and who is told. The real answers and the security rules are tested on the emulator
 * (`TimesheetReviewBookingRulesTest`, `ManagerTimesheetRulesEmulatorTest`).
 */
class ManagerBookingEditorTest {
    private val docId = "timesheet_u1_1794787200"
    private val sheetPath = "organizations/org1/settings/$docId"
    private val bookingPath = "organizations/org1/bookings/b9"
    private val tombstonePath = "organizations/org1/deletedBookings/b9"
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val pat = json("""{"id":"m1","firstName":"Pat","surname":"Lee"}""")
    private val session = Session("m1", null, "org1", "Acme", "Europe/London", "manager", pat, JsonObject(emptyMap()))
    private val inputs = OwnLabourInputs(
        person = json("""{"id":"u1"}"""), payProfile = null, aliasUserIds = null, roster = listOf(json("""{"id":"u1"}""")), bookings = emptyList(),
        managerSiteBookings = emptyList(), operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = json("""{"name":"Acme"}"""),
        bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
    )
    private val request = ManagerSheetRequest(docId, "u1", listOf("u1"), "2026-11-16", "2026-11-30", inputs, SheetReviewer(reviewer = true, subjectSelfSigned = false), shown = JsonObject(emptyMap()))
    private fun line(id: String) = ManagerLabourLine(id, "2026-11-23", "J-1 · Station Rd", "07:00–19:00", "", false, false, "", "£255.00", null, canApprove = true, canRemoveBooking = true, canEditBooking = true)
    private val standard = line("op-b9-normal")
    private val overtime = line("op-b9-ot")

    private val sheet = json("""{"operativeSignedAt":"2026-12-01T09:00:00.000Z","reviewerBookingEdits":{"bookings__b9":{"before":{"workEndTime":"18:00"}}}}""")
    private val booking = json("""{"operativeId":"u1","projectId":"p1","date":{"seconds":1795392000,"nanoseconds":5000000},"workStartTime":"07:00","workEndTime":"19:00"}""")
    private val record = json(
        """{"key":"bookings__b9","value":{"bookingId":"b9","collection":"bookings","deleted":true,"forSignedAtMs":1796115600000,
            "before":{"operativeId":"u1","date":{"seconds":1795392000,"nanoseconds":5000000}}}}""",
    )
    private val deleteWarning = """"title":"Remove this booking?","message":"This deletes the booking.","undoNote":"This cannot be undone.","confirmLabel":"Remove booking","cancelLabel":"Go back""""

    private val asked = mutableMapOf<String, MutableList<JsonArray>>()
    private fun input(name: String) = asked.getValue(name).last()[0].jsonObject

    private fun answers(vararg changes: Pair<String, JsonElement>): Map<String, (JsonArray) -> JsonElement> {
        val stand = mapOf<String, (JsonArray) -> JsonElement>(
            "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
            "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
            "TIMESHEET_REVIEW_BOOKING_MISSING_MESSAGE" to { _ -> JsonPrimitive("This booking was deleted on another device.") },
            "TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE" to { _ -> JsonPrimitive("You can't change this booking from the timesheet.") },
            "TIMESHEET_REVIEW_BOOKING_UPDATED_MESSAGE" to { _ -> JsonPrimitive("Booking updated.") },
            "TIMESHEET_REVIEW_BOOKING_NOT_RECORDED_MESSAGE" to { _ -> JsonPrimitive("It has gone back to the person.") },
            "timesheetSnapshotReady" to { _ -> json("""{"ready":true,"failed":false,"message":null}""") },
            "parsePayrollTimePolicyState" to { _ -> json("{}") },
            "timesheetPayrollLines" to { _ -> json("""{"lines":[{"id":"op-b9-normal","bookingId":"op-b9"},{"id":"op-b9-ot","bookingId":"op-b9","isOvertimeLine":true}],"calculationFailed":false}""") },
            "signedTimesheetLineBooking" to { _ -> json("""{"collection":"bookings","bookingId":"b9"}""") },
            "englishDayKeyText" to { _ -> JsonPrimitive("Mon 23 Nov") },
            "timesheetReviewOvertimeStrike" to { a ->
                json("""{"kind":"trim","set":{"workEndTime":"16:00"},"remove":[],"title":"Remove the overtime from this booking?","summary":"${(a[0].jsonObject["summary"] as JsonPrimitive).content} · New times 07:00–16:00",
                    "message":"The standard hours stay.","confirmLabel":"Remove overtime","cancelLabel":"Go back"}""")
            },
            "timesheetReviewDeleteBookingWarning" to { a ->
                val i = a[0].jsonObject
                val over = if (i["overtimeLine"] == JsonPrimitive(true)) "\"All overtime.\"" else "null"
                val rebook = if (i["viewerCanRebook"] == JsonPrimitive(false)) "\"Only a manager can bring it back.\"" else "null"
                json("""{$deleteWarning,"summary":"${(i["summary"] as JsonPrimitive).content}","overtimeNote":$over,"rebookNote":$rebook}""")
            },
            "parseBookingDocument" to { a -> JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to a[1])) },
            "bookingJobId" to { a -> a[0].jsonObject["projectId"] ?: JsonNull },
            "canWriteBooking" to { a -> JsonPrimitive(a[2] !is JsonNull) },
            "timesheetLoadedSheet" to { a -> JsonObject(mapOf("exportedAtStored" to JsonPrimitive(false)) + a[0].jsonObject) },
            "signedTimesheetChangeForPeriod" to { _ -> JsonNull },
            "signedTimesheetActions" to { _ -> json("""{"personMaySignAgain":false,"lineManagerMayCounterSign":true,"mayExport":true,"mayGenerateInvoice":true,"rebuildSnapshot":false}""") },
            "parseTimesheetStatusFields" to { a -> a[0] },
            "isTimesheetExported" to { _ -> JsonPrimitive(false) },
            "isTimesheetManagerSigned" to { a -> JsonPrimitive("managerSignedAt" in a[0].jsonObject) },
            // As the rule: from the line manager's signature until the export, unless the person must sign again first.
            "timesheetLateExtrasDecidable" to { a ->
                val o = a[1].jsonObject
                JsonPrimitive(o["viewerIsReviewer"] == JsonPrimitive(true) && "managerSignedAt" in a[0].jsonObject && o["waitingFor"] != JsonPrimitive("person"))
            },
            "isTimesheetFullySigned" to { a -> JsonPrimitive("managerSignedAt" in a[0].jsonObject) },
            "isTimesheetAwaitingSignOff" to { a -> JsonPrimitive("managerSignedAt" !in a[0].jsonObject) },
            "timesheetLineReviewActionsAllowed" to { _ -> JsonPrimitive(true) },
            "timesheetLabourLineReviewActions" to { _ -> json("""{"approve":true,"removeBooking":true,"editBooking":true}""") },
            "timesheetReviewBookingDocument" to { _ -> json("""{"bookingId":"b9","workEndTime":"19:00"}""") },
            "TIMESHEET_REVIEW_EDIT_BOOKING_NOTE" to { _ -> JsonPrimitive("This changes the booking itself.") },
            "BOOKING_TIME_SLOTS" to { _ -> Json.parseToJsonElement("""["FULL DAY","CUSTOM_HOURS"]""") },
            "namedSlotKind" to { a -> JsonPrimitive(if (a[0] == JsonPrimitive("CUSTOM_HOURS")) "CUSTOM" else "FULL DAY") },
            "resolveOrganizationCurrency" to { _ -> JsonPrimitive("GBP") },
            "payrollTimePolicyForDayFromState" to { _ -> json("""{"of":"the day"}""") },
            "editSlotChoices" to { a ->
                val stored = a[0].jsonObject
                json("""{"chips":[],"selected":"CUSTOM","storedSlotKnown":true,"openedTimes":{"start":${stored["workStartTime"]},"end":${stored["workEndTime"]}},"customTimes":{"start":"07:00","end":"19:00"}}""")
            },
            "overtimeRateCreateControl" to { _ -> json("""{"organizationMultiplier":1.5}""") },
            "timesheetReviewBookingEditWrites" to { _ -> json("""{"ok":true,"changed":true,"set":{"workEndTime":"18:00"},"remove":["otMultiplierOverride"]}""") },
            "timesheetTotals" to { a -> json("""{"labour":${a[0].jsonObject["payrollLines"]!!.jsonArray.size * 100}}""") },
            "formatMoney" to { a -> JsonPrimitive("£" + (a[0] as JsonPrimitive).content) },
            "timesheetReviewBookingAfterEdit" to { _ -> json("""{"bookingId":"b9","workEndTime":"16:00"}""") },
            "timesheetReviewerEditBefore" to { a -> a[0].jsonObject.getValue("data") },
            "timesheetReviewerBookingEditKey" to { _ -> JsonPrimitive("bookings__b9") },
            "timesheetReviewerBookingEditRecord" to { _ -> record },
            "timesheetReviewBookingDelete" to { a ->
                json("""{"collection":"bookings","bookingId":"b9","tombstone":{"bookingId":"b9","collection":"bookings","deletedBy":${a[0].jsonObject["deletedBy"]},"deletedFrom":${a[0].jsonObject["platform"]}}}""")
            },
            "bookingTombstonePath" to { _ -> JsonPrimitive(tombstonePath) },
        ) + mapOf(*changes).mapValues { (_, answer) -> { _: JsonArray -> answer } }
        return cannedWriteRules + cannedMakeChangesRules + stand.mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } }
    }

    private class Rig(val remover: ManagerBookingEditor, val sink: FakeSink, val told: List<CancelledBooking>) {
        fun nothingHappened() {
            assertTrue(sink.committed.all { it.isEmpty() })
            assertTrue(sink.committedUpdates.isEmpty())
            assertTrue(told.isEmpty())
        }
    }

    private fun rig(
        rules: Map<String, (JsonArray) -> JsonElement> = answers(), stored: JsonObject? = booking, online: Boolean = true, jobs: List<JsonObject>? = listOf(json("""{"id":"P1"}""")),
        twins: List<JsonObject> = emptyList(),
    ): Rig {
        asked.clear()
        val engine = CannedEngine(rules)
        val sink = FakeSink()
        sink.docs[sheetPath] = sheet
        stored?.let { sink.docs[bookingPath] = it }
        val told = mutableListOf<CancelledBooking>()
        val context = ReplaySessionContext()
        jobs?.let { loaded ->
            context.opened(object : OpenSessionReads {
                override val session = this@ManagerBookingEditorTest.session
                override suspend fun bookingAccess() = ReplayBookingAccess(pat, loaded, emptyList(), twins)
                override suspend fun linkedRowInputs(): LinkedRowInputs? = null
            })
        }
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return Rig(ManagerBookingEditor(engine, writer, OfflineGate(engine), MutableStateFlow(online), context, CoroutineScope(Dispatchers.Unconfined), { told += it }), sink, told)
    }

    private suspend fun Rig.asks(line: ManagerLabourLine) = (remover.ask(session, request, line) as BookingRemovalAsked.Ask).removal
    private suspend fun Rig.refuses(line: ManagerLabourLine) = (remover.ask(session, request, line) as BookingRemovalAsked.No).outcome

    @Test fun removingAStandardLineAsksThenDeletesTheBookingAndRecordsItOnTheSheetInOneCommit() = runTest {
        val r = rig()
        val removal = r.asks(standard)
        assertEquals(listOf("Remove this booking?", "Mon 23 Nov · J-1 · Station Rd · 07:00–19:00", "This deletes the booking.", "Remove booking", "Go back"),
            removal.warning.run { listOf(title, summary, message, confirmLabel, cancelLabel) })
        assertEquals("they may book it again: only the undo note", listOf("This cannot be undone."), removal.warning.notes)
        assertEquals(ReviewedBooking("bookings", "b9"), removal.booking)
        r.nothingHappened()

        assertEquals(ManagerSaveOutcome.BookingChanged("Booking updated."), r.remover.remove(session, request, removal))
        assertEquals("the delete and its tombstone together", listOf(
            bookingPath to null,
            tombstonePath to mapOf("bookingId" to "b9", "collection" to "bookings", "deletedBy" to "m1", "deletedFrom" to "android", "deletedAt" to "SERVER_TIME"),
        ), r.sink.committed.last())
        val (path, fields) = r.sink.committedUpdates.single()
        assertEquals(sheetPath, path)
        assertEquals(setOf("reviewerBookingEdits.bookings__b9", "updatedAt", "updatedBy", "updatedFrom"), fields.keys)
        val edit = fields["reviewerBookingEdits.bookings__b9"] as Map<*, *>
        assertEquals("SERVER_TIME", edit["editedAt"])
        assertEquals(true, edit["deleted"])
        assertEquals("the booking's own day is a time again, to the nanosecond", "TIMESTAMP(1795392000005)", (edit["before"] as Map<*, *>)["date"])

        val given = input("timesheetReviewerBookingEditRecord")
        assertEquals(sheet, given["sheet"])
        assertEquals(json("""{"collection":"bookings","bookingId":"b9"}"""), given["booking"])
        assertEquals(listOf(JsonNull, JsonPrimitive(true), JsonPrimitive("m1"), booking, json("""{"before":{"workEndTime":"18:00"}}""")), listOf("after", "deleted", "editedBy", "before", "existing").map(given::get))
        assertEquals(listOf(CancelledBooking("org1", "m1", "bookings", "b9", booking, "Europe/London")), r.told)
    }

    @Test fun removingAnOvertimeLineTrimsTheBookingAndTellsNobody() = runTest {
        val r = rig()
        val removal = r.asks(overtime)
        assertEquals("Mon 23 Nov · J-1 · Station Rd · 07:00–19:00 · New times 07:00–16:00", removal.warning.summary)
        assertTrue(removal.warning.notes.isEmpty())
        val struck = input("timesheetReviewOvertimeStrike")
        assertEquals(JsonObject(booking + json("""{"id":"b9","collection":"bookings","dayKey":"2026-11-23"}""")), struck["booking"])
        assertEquals(inputs.organization, struck["organization"])

        assertEquals(ManagerSaveOutcome.BookingChanged("Booking updated."), r.remover.remove(session, request, removal))
        assertTrue("nothing is deleted", r.sink.committed.last().isEmpty())
        assertEquals(listOf(bookingPath, sheetPath), r.sink.committedUpdates.map { it.first })
        assertEquals(mapOf("workEndTime" to "16:00", "updatedBy" to "m1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), r.sink.committedUpdates[0].second)
        assertEquals(json("""{"bookingId":"b9","workEndTime":"16:00"}"""), input("timesheetReviewerBookingEditRecord")["after"])
        assertTrue(r.told.isEmpty())
    }

    /** A booking that is all overtime has nothing to keep; a reviewer who does not manage the job is told who can bring it back. */
    @Test fun theWarningSaysWhatElseGoesAndWhoCanBookItAgain() = runTest {
        val r = rig(answers("timesheetReviewOvertimeStrike" to json("""{"kind":"delete"}""")), jobs = emptyList())
        val removal = r.asks(overtime)
        assertEquals(null, removal.trim)
        assertEquals(listOf("All overtime.", "This cannot be undone.", "Only a manager can bring it back."), removal.warning.notes)
        // Not known: no note is shown on a guess.
        assertEquals(listOf("This cannot be undone."), rig(jobs = null).asks(standard).warning.notes)
        assertEquals(JsonNull, input("timesheetReviewDeleteBookingWarning")["viewerCanRebook"])
    }

    /** A booking on a small work whose id a project has too: who may bring it back is asked about the small work. */
    @Test fun whoCanBookItAgainIsAskedAboutTheBookingsOwnJob() = runTest {
        val project = json("""{"id":"P1","collection":"projects"}""")
        val small = json("""{"id":"P1","collection":"smallWorks"}""")
        suspend fun asked(collection: String?): JsonElement {
            val stored = if (collection == null) booking else JsonObject(booking + ("jobCollection" to JsonPrimitive(collection)))
            rig(stored = stored, jobs = listOf(project), twins = listOf(small)).asks(standard)
            return this@ManagerBookingEditorTest.asked.getValue("canWriteBooking").last()[2]
        }
        assertEquals(small, asked("smallWorks"))
        assertEquals(project, asked("projects"))
        assertEquals(project, asked(null))
    }

    @Test fun whatCannotBeRemovedSaysWhyAndWritesNothing() = runTest {
        assertEquals(ManagerSaveOutcome.Offline("Connect to the internet to change this"), rig(online = false).refuses(standard))
        assertEquals(ManagerSaveOutcome.Refused("This booking was deleted on another device."), rig(stored = null).refuses(standard))
        assertEquals(ManagerSaveOutcome.NotNow, rig().refuses(line("op-gone-normal")))
        assertEquals("a line that names no booking", ManagerSaveOutcome.NotNow, rig(answers("signedTimesheetLineBooking" to JsonNull)).refuses(standard))
        assertEquals(ManagerSaveOutcome.Refused("Bad times."), rig(answers("timesheetReviewOvertimeStrike" to json("""{"kind":"refused","error":"Bad times."}"""))).refuses(overtime))

        // Changed, deleted, or no longer theirs to review since they were asked.
        val changed = rig()
        val removal = changed.asks(standard)
        changed.sink.docs[bookingPath] = JsonObject(booking + ("workEndTime" to JsonPrimitive("20:00")))
        assertEquals(ManagerSaveOutcome.NotNow, changed.remover.remove(session, request, removal))
        changed.sink.docs.remove(bookingPath)
        assertEquals(ManagerSaveOutcome.Refused("This booking was deleted on another device."), changed.remover.remove(session, request, removal))
        changed.nothingHappened()
        val signedOff = rig()
        signedOff.sink.docs[sheetPath] = JsonObject(sheet + ("managerSignedAt" to JsonPrimitive(1)))
        assertEquals(ManagerSaveOutcome.NotNow, signedOff.remover.remove(session, request, removal))
        signedOff.nothingHappened()
        val notOffered = rig(answers("timesheetLabourLineReviewActions" to json("""{"approve":false,"removeBooking":false,"editBooking":false}""")))
        assertEquals(ManagerSaveOutcome.NotNow, notOffered.remover.remove(session, request, removal))
        notOffered.nothingHappened()
        val noRules = rig(answers() - "timesheetReviewerBookingEditRecord")
        assertEquals(ManagerSaveOutcome.RulesUnavailable, noRules.remover.remove(session, request, removal))
        noRules.nothingHappened()
        val refused = rig()
        refused.sink.transactionErrors += Refusal("permission-denied")
        assertEquals(ManagerSaveOutcome.Refused("You can't change this booking from the timesheet."), refused.remover.remove(session, request, removal))
        refused.nothingHappened()
        val failed = rig()
        failed.sink.transactionErrors += Refusal("aborted")
        assertEquals(ManagerSaveOutcome.Failed("Could not change the booking. Try again."), failed.remover.remove(session, request, removal))
        failed.nothingHappened()
    }

    /** The sheet cannot hold the change (web and iOS write the booking alone): the reviewer is told it goes back to the person. */
    @Test fun aChangeTheSheetCannotHoldIsWrittenAloneAndSaysSo() = runTest {
        val r = rig(answers("timesheetReviewerBookingEditRecord" to JsonNull))
        assertEquals(ManagerSaveOutcome.BookingChanged("It has gone back to the person."), r.remover.remove(session, request, r.asks(standard)))
        assertTrue(r.sink.committedUpdates.isEmpty())
        assertEquals(listOf(bookingPath, tombstonePath), r.sink.committed.last().map { it.first })
    }

    private suspend fun Rig.opens(line: ManagerLabourLine) = (remover.hours(session, request, line) as BookingHoursAsked.Open).hours
    private suspend fun Rig.opensNot(line: ManagerLabourLine, request: ManagerSheetRequest = this@ManagerBookingEditorTest.request) =
        (remover.hours(session, request, line) as BookingHoursAsked.No).outcome

    /** RULEBOOK §8 1.72.0: ⚙ opens on the booking as the server has it, and changes that booking and the sheet's record together. */
    @Test fun changingTheHoursWritesTheBookingAndItsRecordInOneCommit() = runTest {
        val r = rig(stored = JsonObject(booking + ("isBreakRemoved" to JsonPrimitive(true))))
        val hours = r.opens(standard)
        assertEquals(
            listOf("Mon 23 Nov · J-1 · Station Rd", false, "07:00", "19:00", true, null, 1.5, "CUSTOM_HOURS", "This changes the booking itself.", "GBP"),
            hours.run { listOf(subtitle, overtimeLine, start, end, breakRemoved, rate, organizationRate, customSlot, note, currency) },
        )
        assertEquals(json("""{"of":"the day"}"""), hours.policy)
        r.nothingHappened()

        assertEquals(ManagerSaveOutcome.BookingChanged("Booking updated."), r.remover.saveHours(session, request, hours, HoursTyped("07:00", "18:00", breakRemoved = false, rate = 2.0)))
        val given = input("timesheetReviewBookingEditWrites")
        assertEquals(
            listOf(JsonPrimitive("07:00"), JsonPrimitive("18:00"), JsonPrimitive(false), JsonNull, json("""{"start":"07:00","end":"19:00"}""")),
            listOf("startTime", "endTime", "isBreakRemoved", "overtimeRate", "slotWindow").map(given::get),
        )
        assertEquals("the booking as stored, with its id", listOf(JsonPrimitive("b9"), booking["date"]), given["booking"]!!.jsonObject.run { listOf(get("id"), get("date")) })
        assertEquals(listOf(bookingPath, sheetPath), r.sink.committedUpdates.map { it.first })
        assertEquals(
            mapOf("workEndTime" to "18:00", "otMultiplierOverride" to "DELETE", "updatedBy" to "m1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            r.sink.committedUpdates[0].second,
        )
        assertEquals(setOf("reviewerBookingEdits.bookings__b9", "updatedAt", "updatedBy", "updatedFrom"), r.sink.committedUpdates[1].second.keys)
        assertTrue("a changed booking is not a cancelled one", r.told.isEmpty())
    }

    /** An overtime line shows no break: the booking keeps its own. Its rate is given only from here. */
    @Test fun anOvertimeLineChangesTheRateAndKeepsTheBookingsBreak() = runTest {
        val r = rig(stored = JsonObject(booking + mapOf("isBreakRemoved" to JsonPrimitive(true), "otMultiplierOverride" to JsonPrimitive(2))))
        val hours = r.opens(overtime)
        assertEquals(listOf(true, 2.0), listOf(hours.overtimeLine, hours.rate))
        r.remover.saveHours(session, request, hours, HoursTyped("07:00", "19:00", breakRemoved = false, rate = null))
        val given = input("timesheetReviewBookingEditWrites")
        assertEquals(JsonPrimitive(true), given["isBreakRemoved"])
        assertEquals("no rate of its own: the organisation's", json("""{"typed":1.5,"opened":2.0,"organizationMultiplier":1.5}"""), given["overtimeRate"])
    }

    @Test fun theRevisedAmountIsTheBookingAloneAtTheNewHours() = runTest {
        val r = rig()
        val hours = r.opens(standard)
        val typed = HoursTyped("07:00", "18:00", breakRemoved = false, rate = null)
        val revised = r.remover.preview(session, hours, typed)!!.value!!
        assertEquals("£200.0", revised.amount)
        val alone = input("timesheetPayrollLines")["bookings"]!!.jsonArray.single().jsonObject
        assertEquals("the hours as they would be saved", JsonPrimitive("18:00"), alone["workEndTime"])
        assertEquals("the sheet's figures are for the same hours", listOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved").associateWith { alone[it] ?: JsonNull }, revised.hours)
        assertEquals("the lines' own amounts, before any decision", JsonPrimitive("raw"), input("timesheetTotals")["extrasMode"])
        r.nothingHappened()
        val refused = rig(answers("timesheetReviewBookingEditWrites" to json("""{"ok":false,"error":"Choose times that differ."}""")))
        assertEquals("nothing to show for hours that cannot be saved", null, refused.remover.preview(session, refused.opens(standard), typed)!!.value)
        val none = rig()
        val open = none.opens(standard)
        val noRules = rig(answers() - "timesheetTotals")
        assertEquals(null, noRules.remover.preview(session, open, typed))
    }

    /** A Morning nobody changed is counted as a Morning, with the times on the sheet; an Evening without times as it is stored. */
    @Test fun aSlotKeptWithoutTimesIsCountedByItsSlot() = runTest {
        suspend fun hours(slot: String, known: Boolean): JsonObject {
            val stored = JsonObject(booking - "workStartTime" - "workEndTime" + ("timeSlot" to JsonPrimitive(slot)))
            val r = rig(answers(
                "editSlotChoices" to json("""{"chips":[],"selected":"AM","storedSlotKnown":$known,"openedTimes":{"start":"07:30","end":"12:00"}}"""),
                "timesheetReviewBookingEditWrites" to json("""{"ok":true,"changed":false,"set":{},"remove":[]}"""),
            ), stored = stored)
            return r.remover.preview(session, r.opens(standard), HoursTyped("07:30", "12:00", breakRemoved = false, rate = null))!!.value!!.hours
        }
        assertEquals(json("""{"timeSlot":"AM","workStartTime":"07:30","workEndTime":"12:00","isBreakRemoved":null}"""), hours("AM", known = true))
        assertEquals(json("""{"timeSlot":"Evening","workStartTime":null,"workEndTime":null,"isBreakRemoved":null}"""), hours("Evening", known = false))
    }

    @Test fun hoursThatCannotBeChangedSayWhyAndWriteNothing() = runTest {
        assertEquals(ManagerSaveOutcome.Offline("Connect to the internet to change this"), rig(online = false).opensNot(standard))
        assertEquals(ManagerSaveOutcome.Refused("This booking was deleted on another device."), rig(stored = null).opensNot(standard))
        assertEquals(ManagerSaveOutcome.NotNow, rig().opensNot(line("op-gone-normal")))
        assertEquals(ManagerSaveOutcome.NotNow, rig().opensNot(standard, request.copy(who = SheetReviewer(reviewer = false, subjectSelfSigned = false))))
        assertEquals(ManagerSaveOutcome.RulesUnavailable, rig(answers() - "editSlotChoices").opensNot(standard))

        val typed = HoursTyped("07:00", "18:00", breakRemoved = false, rate = null)
        val refused = rig(answers("timesheetReviewBookingEditWrites" to json("""{"ok":false,"error":"Choose times that differ."}""")))
        val hours = refused.opens(standard)
        assertEquals(ManagerSaveOutcome.Refused("Choose times that differ."), refused.remover.saveHours(session, request, hours, typed))
        refused.nothingHappened()
        val same = rig(answers("timesheetReviewBookingEditWrites" to json("""{"ok":true,"changed":false,"set":{},"remove":[]}""")))
        assertEquals("the same hours write nothing", ManagerSaveOutcome.Saved, same.remover.saveHours(session, request, hours, typed))
        same.nothingHappened()
        // Changed since it was opened, or not offered any more.
        val changed = rig()
        changed.sink.docs[bookingPath] = JsonObject(booking + ("workEndTime" to JsonPrimitive("20:00")))
        assertEquals(ManagerSaveOutcome.NotNow, changed.remover.saveHours(session, request, hours, typed))
        changed.nothingHappened()
        val notOffered = rig(answers("timesheetLabourLineReviewActions" to json("""{"approve":true,"removeBooking":true,"editBooking":false}""")))
        assertEquals(ManagerSaveOutcome.NotNow, notOffered.remover.saveHours(session, request, hours, typed))
        notOffered.nothingHappened()
    }

    /** RULEBOOK §8 1.76.0: on a signed-off sheet only while making changes, and on a revision its person has not signed yet. */
    @Test fun aSignedOffSheetsBookingsOpenOnlyWhileMakingChanges() = runTest {
        val at = "2026-12-02T10:00:00.000Z"
        val signedOff = JsonObject(sheet + ("managerSignedAt" to JsonPrimitive(at)))
        val making = request.copy(makingChangesOn = at)
        val typed = HoursTyped("07:00", "18:00", breakRemoved = false, rate = null)
        val updated = ManagerSaveOutcome.BookingChanged("Booking updated.")
        val rules = answers("timesheetMakeChangesAction" to JsonPrimitive("reopenReview"))
        // A sign-off since the press (a colleague's) is not the one they are changing.
        val signedSince = request.copy(makingChangesOn = "2026-12-01T10:00:00.000Z")
        for ((asked, outcome) in listOf(making to updated, request to ManagerSaveOutcome.NotNow, signedSince to ManagerSaveOutcome.NotNow)) {
            val r = rig(rules)
            r.sink.docs[sheetPath] = signedOff
            assertEquals(outcome, r.remover.saveHours(session, asked, r.opens(standard), typed))
            assertEquals(outcome, rig(rules).also { it.sink.docs[sheetPath] = signedOff }.run { remover.remove(session, asked, asks(standard)) })
        }
        val gone = rig()
        gone.sink.docs[sheetPath] = signedOff
        assertEquals("exported since", ManagerSaveOutcome.NotNow, gone.remover.saveHours(session, making, gone.opens(standard), typed))
        gone.nothingHappened()
        // Not signed by anybody: a revision.
        val unsigned = JsonObject(sheet - "operativeSignedAt")
        for ((open, outcome) in listOf(true to updated, false to ManagerSaveOutcome.NotNow)) {
            val r = rig(answers("timesheetRevisionReviewerMayEditBookings" to JsonPrimitive(open), "isTimesheetAwaitingSignOff" to JsonPrimitive(false), "timesheetReviewerBookingEditRecord" to JsonNull))
            r.sink.docs[sheetPath] = unsigned
            assertEquals("nothing goes back to a person who has not signed", outcome, r.remover.saveHours(session, request, r.opens(standard), typed))
        }
    }

    /** The server saved it but its answer was lost, and Firestore ran the transaction again. */
    @Test fun aRemovalWhoseReplyWasLostIsDoneOnceAndToldOnce() = runTest {
        for (line in listOf(standard, overtime)) {
            val r = rig()
            val removal = r.asks(line)
            r.sink.lostReplies += null
            assertEquals(ManagerSaveOutcome.BookingChanged("Booking updated."), r.remover.remove(session, request, removal))
            assertEquals("the sheet is written once", 1, r.sink.committedUpdates.count { it.first == sheetPath })
            assertEquals(if (line === standard) 1 else 0, r.told.size)
        }
        // Sent, and nothing more was heard.
        val silent = rig()
        val removal = silent.asks(standard)
        silent.sink.lostReplies += Refusal("deadline-exceeded")
        assertEquals(ManagerSaveOutcome.Unconfirmed, silent.remover.remove(session, request, removal))
        assertTrue(silent.told.isEmpty())
    }
}
