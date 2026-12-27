package us.projectplanner.android.ui.overview

import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.BookingMoveJobs
import us.projectplanner.android.data.BookingPersonPay
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.MyScheduleState
import us.projectplanner.android.data.MyScheduleWeeks
import us.projectplanner.android.data.PersonTimesheetReads
import us.projectplanner.android.data.PricedBooking
import us.projectplanner.android.data.ScheduleDay
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.ui.endsWithTheTest
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.EditSlotAnswers
import us.projectplanner.android.ui.booking.LeaveDecision
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.dates.PickedDay
import us.projectplanner.android.ui.schedule.MyScheduleViewModel

/**
 * A booking moved to another job from Daily Overview, through the page's own view model: the jobs reach the editor, the person's
 * other bookings are asked about, and the move is saved on a job the person may book on. With no signal, so what is written is
 * what waits in the queue. The figures of the editor are `booking-editor-canned.json`'s; the other answers stand in for the
 * rulebook's (the emulator's `BookingMoveJobsTest` and `BookingLeaveCheckTest` ask the real one).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MoveBookingViewModelTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val canned = json(javaClass.getResource("/booking-editor-canned.json")!!.readText())
    private val firms = json(javaClass.getResource("/booking-firm-people-canned.json")!!.readText())

    private inner class Engine : RulebookEngine {
        val unanswered = mutableSetOf<String>()

        /** Nobody may change a booking any more: an access taken away while its editor was open. */
        var refuses = false

        /** A booking on no job is the person's own. */
        var officeIsMine = false
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answer(function, args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(function).also { unanswered += function }

        private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun on(section: String, key: String): JsonElement = canned[section]!!.jsonObject[key]!!

        private fun answer(function: String, a: JsonArray): JsonElement? = when (function) {
            // The editor's own.
            "isWeekendDayKey" -> on("weekendDay", DAY)
            "unpaidBreakAppliesOnDay" -> on("breakApplies", DAY)
            "bookingBreakText" -> on("breakText", DAY)
            "payrollBreakOnDay" -> on("dayBreak", DAY)
            "weekendBookingNotes" -> on("notes", DAY)
            "bookingWheelTimes" -> on("wheel", "${a[0].jsonPrimitive.content}|${a[1].jsonPrimitive.content}")
            "editSlotChoices", "editSlotSave", "editSlotBreakWarningHours" -> EditSlotAnswers.answer(function, a)
            "bookingOnSiteHours" -> on("onSite", "${a[0].jsonPrimitive.content}|${a[1].jsonPrimitive.content}")
            "payrollHoursResult" -> canned["result"]
            "payrollMultipliedHours" -> canned["multiplied"]
            "bookingHoursCountText" -> canned["count"]
            "saveHoursLabel" -> canned["save"]
            "bookingHoursTiles" -> canned["tiles"]
            "bookingBreakDeductionText" -> canned["deduction"]
            "bookingHoursBreakdownDays" -> canned["breakdown"]
            "formatOverviewHours" -> canned["overviewHours"]!!.jsonObject.entries.first { it.key.toDouble() == a[0].jsonPrimitive.content.toDouble() }.value
            "customHoursBreakWarning" -> JsonNull
            "overtimeRateCreateControl" -> canned["createControl"]
            // payeOvertime.ts, for rates other than the organisation's.
            "overtimeMultiplierMoveFields" -> a[0].jsonObject.let { if (it["stored"] == it["chosen"]) canned["moveKeep"] else JsonObject(mapOf("otMultiplierOverride" to it.getValue("chosen"))) }
            "overtimeMultiplierValidationError" -> JsonNull
            "overtimeMultiplierWriteFields" -> json(if (a[1] == JsonNull && a[0] != JsonNull) """{"set":{},"remove":["otMultiplierOverride"]}""" else """{"set":{},"remove":[]}""")
            // Who may, and what is stored.
            "parseBookingDocument" -> json("""{"ok":true}""").let { JsonObject(it + ("booking" to row(a[0].jsonPrimitive.content, a[1].jsonObject))) }
            "canWriteBooking", "bookingRemoveAction" -> {
                val may = !refuses && (officeIsMine && a[1].jsonObject["projectId"] == null && a[2] == JsonNull || (a[2] as? JsonObject)?.get("managerIds")?.jsonArray.orEmpty().any { it == a[0].jsonObject["uid"] } &&
                    (a[2] as JsonObject)["id"] == a[1].jsonObject["projectId"])
                if (function == "canWriteBooking") JsonPrimitive(may) else JsonPrimitive(if (may) "delete" else "none")
            }
            "bookingJobId" -> a[0].jsonObject["projectId"] ?: JsonNull
            "taskViewerRole" -> json("""{"isOperativeMode":false}""")
            "canScheduleOperatives" -> JsonPrimitive(true)
            "bookingUpdateWriteFields" -> JsonObject(mapOf(
                "set" to JsonObject(a[1].jsonObject.filter { (key, value) -> value !is JsonNull && a[0].jsonObject[key] != value }), "remove" to JsonArray(emptyList()),
            ))
            "bookingDeleteFingerprint" -> JsonPrimitive("bookings|b1")
            "offlineAvailability" -> JsonPrimitive(OfflineAvailability.ALLOWED_OFFLINE)
            // The jobs.
            "worksListMembership" -> JsonArray(a[0].jsonArray.filter { it.jsonObject["collection"] == a[1] })
            "bookableJobs", "worksInTab" -> a[0]
            "worksTabCounts" -> json("""{"all":0,"active":0,"upcoming":0,"completed":0}""")
            "bookingJobCollectionFields" -> JsonObject(mapOf("jobCollection" to a[0].jsonObject["jobCollection"]!!))
            // The question before a move.
            "timesheetChangeDayLabel" -> JsonPrimitive("Wed 9 Dec")
            "rosterPeople" -> json("""{"people":[],"mergedIds":{}}""")
            "leaveCheckPersonForBooking" -> json("""{"id":"op1","userId":null,"operativeIds":["op1"],"email":null}""")
            "bookingLeaveConflicts" -> JsonArray(emptyList())
            "addCalendarDayKeys" -> JsonPrimitive(LocalDate.parse(a[0].jsonPrimitive.content).plusDays(a[1].jsonPrimitive.content.toLong()).toString())
            "organizationDayStartMs" -> JsonPrimitive(Instant.parse("${a[0].jsonPrimitive.content}T00:00:00Z").toEpochMilli())
            // A firm's booking (`booking-firm-people-canned.json`).
            "parseSubcontractorBookingDocument" -> JsonObject(firms["booking"]!!.jsonObject + ("id" to a[0]))
            "editHoursOnlySave" -> EditSlotAnswers.answer(function, a)
            "customHoursBookingFields" -> a[0].jsonObject.let { on("customFields", listOf("startTime", "endTime", "isBreakRemoved").joinToString("-") { key -> it[key]!!.jsonPrimitive.content }) }
            "subcontractorBookingPeopleWriteFields" -> firms["write"]!!.jsonObject[a[0].jsonArray.joinToString(",") { it.jsonPrimitive.content }]
            "subcontractorBookingWriteFields" -> JsonObject(mapOf("set" to a[1], "remove" to JsonArray(emptyList())))
            // Date Overview's calendar ends.
            "dateOverviewPickerRange" -> LocalDate.parse(a[0].jsonPrimitive.content).let { JsonObject(mapOf("first" to JsonPrimitive(it.minusYears(1).toString()), "last" to JsonPrimitive(it.plusYears(1).toString()))) }
            "dayKeyInOrganizationZone" -> JsonPrimitive(a[0].jsonPrimitive.content.take(10))
            "normalizeDocumentId" -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase())
            "bookingRequestClashIds" -> JsonArray(a[0].jsonObject["existing"]!!.jsonArray.map { it.jsonObject["id"]!! })
            "bookingClashRowText" -> json("""{"lines":[],"detail":"Already booked · 13:00–16:00 · J300 Old Rd"}""")
            "BOOKING_CONFLICTS_HEADING" -> JsonPrimitive("Some selected days clash.")
            "BOOKING_ALREADY_BOOKED_LABEL" -> JsonPrimitive("Already booked")
            else -> null
        }

        private fun row(id: String, stored: JsonObject) = JsonObject(stored + mapOf("id" to JsonPrimitive(id), "dateMs" to JsonPrimitive(DAY_MS)))
    }

    private object NoSink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun errorCode(error: Throwable): String? = null
    }

    private object NoFile : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private object NoReads : PersonTimesheetReads, DocumentReader {
        override suspend fun documents(organizationId: String, userIds: List<String>, prefix: String): List<StoredDocument> = emptyList()
        override suspend fun serverThenCache(path: String): DocumentRead = error("nothing is read here")
        override suspend fun serverOnly(path: String): DocumentRead = error("nothing is read here")
    }

    private val session = Session("m1", null, "o1", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private fun job(id: String, number: String, name: String) =
        json("""{"id":"$id","collection":"projects","jobNumber":"$number","siteName":"$name","managerIds":["m1"]}""")

    private val booked = json("""{"timeSlot":"AM","isBreakRemoved":false,"operativeId":"op1","projectId":"job-1","jobCollection":"projects","status":"Confirmed"}""")

    /** One morning on J100, and, [elsewhere], the same person on another job at the time. */
    private fun day(elsewhere: Boolean): DailyOverviewState.Ready {
        fun row(id: String) = JsonObject(booked + mapOf("id" to JsonPrimitive(id), "dateMs" to JsonPrimitive(DAY_MS)))
        return DailyOverviewState.Ready(
            DAY,
            json("""{"jobCards":[{"jobId":"job-1","jobNumber":"J100","siteName":"High St","people":[{"id":"op-b1","kind":"operative","bookingId":"b1","name":"Sam Lee"}]}]}"""),
            JsonObject(mapOf("payrollPolicy" to canned["policy"]!!)), emptyList(), emptyList(), emptyList(),
            bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0,
            labourDocuments = mapOf("b1" to booked),
            labourRows = listOfNotNull(row("b1"), if (elsewhere) row("b2") else null),
            jobs = listOf(job("job-1", "J100", "High St"), job("job-2", "J200", "Low Rd")),
            viewer = json("""{"uid":"m1"}"""), organization = JsonObject(mapOf("payrollTimePolicy" to JsonObject(emptyMap()))),
        )
    }

    private inner class Rig(elsewhere: Boolean = false) {
        val engine = Engine()
        val offline = object : Connectivity { override val isOnline = MutableStateFlow(false) }
        val outbox = OutboxStore(engine, NoFile, Dispatchers.Unconfined)
        val editor = BookingEditor(engine, FirestoreWriter(engine, NoSink, PendingWrites()), outbox, offline.isOnline)
        val model = DailyOverviewViewModel(
            engine, editor, OfflineGate(engine), offline, SignedTimesheetSheets(engine, NoReads), BookingPersonPay(engine, NoReads), outbox, PendingWrites(), LateRefusals(),
        ).also {
            it.shown = session to day(elsewhere)
            it.moveJobs = BookingMoveJobs(engine, session.organizationId, session.timeZone, { DAY_MS }) { null }
        }

        /** What waits in the queue for the booking: the job it is written on, and the place its "Pending sync" line names. */
        val waiting get() = outbox.entries.value.map { it.payload["set"]!!.jsonObject["projectId"]?.jsonPrimitive?.content to it.payload["summary"]!!.jsonObject["place"]?.jsonPrimitive?.content }
    }

    private fun TestScope.openEditor(rig: Rig) = run {
        rig.model.openEditor("op-b1", "Site survey")
        runCurrent()
        rig.model.editor.value ?: error("no editor: ${rig.model.notice.value}, not answered: ${rig.engine.unanswered}")
    }

    private fun TestScope.move(rig: Rig, to: String) {
        val editor = openEditor(rig)
        val jobs = (editor.ui.value.job?.jobs as? PageState.Ready)?.value?.projects?.jobs ?: error("no jobs: ${editor.ui.value.job}, not answered: ${rig.engine.unanswered}")
        editor.pickJob(jobs.first { it.id == to })
        editor.save()
        runCurrent()
    }

    @Test fun theJobsReachTheEditorAndTheMoveIsSaved() = runTest {
        val rig = Rig()
        assertEquals(listOf("job-1", "job-2"), (openEditorJobs(rig)).map { it.id })
        rig.model.editor.value!!.cancel()
        runCurrent()
        move(rig, "job-2")
        assertEquals("${rig.model.notice.value} ${rig.engine.unanswered}", listOf("job-2" to "J200 Low Rd"), rig.waiting)
    }

    private fun TestScope.openEditorJobs(rig: Rig): List<SiteAuditJob> =
        (openEditor(rig).ui.value.job?.jobs as? PageState.Ready)?.value?.projects?.jobs.orEmpty()

    /** The move waits; opened again the booking is on the new job, so the old one is a move back and not "no move". */
    @Test fun aMoveThatStillWaitsIsUndoneByPickingTheOldJob() = runTest {
        val rig = Rig()
        move(rig, "job-2")
        val again = openEditor(rig)
        assertEquals("J200 Low Rd", again.ui.value.job?.place)
        assertEquals("Wed 9 Dec · J200 Low Rd", again.ui.value.subtitle)
        // Only something else changed: the waiting change keeps naming the new job.
        again.cancel()
        runCurrent()
        move(rig, "job-1")
        assertEquals("${rig.model.notice.value} ${rig.engine.unanswered}", listOf("job-1" to "J100 High St"), rig.waiting)
    }

    /**
     * A colleague stores an overtime rate while the editor is open, and here the organisation's is picked: theirs is taken away.
     * Fails without the fix: compared with the booking as opened, which had none, there was nothing to save.
     */
    @Test fun aRateIsComparedWithTheOneAColleagueStoredMeanwhile() = runTest {
        val rig = Rig()
        val editor = openEditor(rig)
        rig.model.shown = session to day(elsewhere = false).let { it.copy(labourDocuments = mapOf("b1" to JsonObject(booked + ("otMultiplierOverride" to JsonPrimitive(2.0))))) }
        runCurrent()
        editor.pickRate(null)
        editor.save()
        runCurrent()
        assertEquals("${rig.model.notice.value} ${rig.engine.unanswered}", listOf(json("""{"r":["otMultiplierOverride"]}""")["r"]), rig.outbox.entries.value.map { it.payload["remove"] })
    }

    /** A booking in the Office, and as a colleague moved it to J100, which this person manages, with an overtime rate. */
    private val inOffice = JsonObject(booked - "projectId")
    private val movedToJob = JsonObject(booked + ("otMultiplierOverride" to JsonPrimitive(2.0)))

    /** A manager's own booking moved onto a job of theirs meanwhile is saved. Fails without the fix: refused, as an Office booking's job was asked about. */
    @Test fun aBookingMovedMeanwhileIsSavedAsTheJobItIsOnNow() = runTest {
        val rig = Rig()
        rig.engine.officeIsMine = true
        rig.model.shown = session to day(elsewhere = false).copy(labourDocuments = mapOf("b1" to inOffice))
        val editor = openEditor(rig)
        rig.model.shown = session to day(elsewhere = false).copy(labourDocuments = mapOf("b1" to movedToJob))
        runCurrent()
        editor.pickRate(null)
        editor.save()
        runCurrent()
        assertEquals("${rig.model.notice.value} ${rig.engine.unanswered}", 1, rig.outbox.entries.value.size)
    }

    /** The same from My Schedule. */
    @Test fun aBookingMovedMeanwhileIsSavedFromMyScheduleToo() = runTest {
        val rig = Rig()
        rig.engine.officeIsMine = true
        val priced = PricedBooking(JsonObject(mapOf("id" to JsonPrimitive("b1"))), DAY, JsonObject(emptyMap()), "8h", null, "07:30", "16:00")
        fun week(stored: JsonObject) = MyScheduleState.Ready(
            DAY, DAY, DAY, listOf(ScheduleDay(DAY, isToday = true, leave = null, attendance = emptyList(), onSite = listOf(priced))), emptyMap(), emptyMap(), fromCache = false, failedSources = 0,
            labourDocuments = mapOf("b1" to stored), viewer = json("""{"uid":"m1"}"""), organization = JsonObject(mapOf("payrollTimePolicy" to JsonObject(emptyMap()))),
            policies = mapOf(DAY to canned["policy"]!!.jsonObject), jobs = listOf(job("job-1", "J100", "High St")),
        )
        val shown = MutableStateFlow<MyScheduleState>(week(inOffice))
        val weeks = object : MyScheduleWeeks {
            override fun week(dayKey: String, online: Flow<Boolean>): Flow<MyScheduleState> = shown
            override suspend fun personName(state: MyScheduleState.Ready, booking: JsonObject, labour: Boolean): Maybe<String> = Maybe("Sam Lee")
            override fun retryDownload() = Unit
        }
        val model = MyScheduleViewModel(rig.engine, rig.editor, SignedTimesheetSheets(rig.engine, NoReads), rig.outbox, { name, _ -> File(name) }, rig.offline, LateRefusals())
        endsWithTheTest(model)
        backgroundScope.launch { model.ui.collect {} }
        model.open(session, "visit-1", DAY, need = {}) { weeks }
        runCurrent()
        model.openEditor("b1", labour = true)
        runCurrent()
        val editor = model.editor.value ?: error("no editor: ${model.ui.value} ${model.notice.value} ${rig.engine.unanswered}")
        shown.value = week(movedToJob)
        runCurrent()
        editor.pickRate(null)
        editor.save()
        runCurrent()
        assertEquals("${model.notice.value} ${rig.engine.unanswered}", 1, rig.outbox.entries.value.size)
    }

    /** The person's other booking at that time is asked about before anything is kept. */
    @Test fun anotherBookingAtThatTimeIsAskedAboutFirst() = runTest {
        val rig = Rig(elsewhere = true)
        move(rig, "job-2")
        assertTrue(rig.waiting.isEmpty())
        val asked = rig.model.leaveGate.ui.value ?: error("not asked: ${rig.model.notice.value} ${rig.engine.unanswered}")
        assertEquals("Already booked · 13:00–16:00 · J300 Old Rd", asked.rows.single().label)
        rig.model.leaveGate.decide(asked.id, asked.rows.single().id, LeaveDecision.CONFIRM)
        rig.model.leaveGate.book(asked.id)
        runCurrent()
        assertNull(rig.model.leaveGate.ui.value)
        assertEquals(listOf("job-2" to "J200 Low Rd"), rig.waiting)
    }

    /** Known issue #1548: open overnight, the page shows the new day within a minute of the phone being used again. */
    @Test fun aPageLeftOpenOvernightShowsTheNewDay() = runTest {
        val model = Rig().model
        var slept = 0L
        backgroundScope.launch { model.followMidnight(session) { DAY_MS + 22 * HOUR_MS + testScheduler.currentTime + slept } }
        advanceTimeBy(5 * 60_000L)
        assertEquals(DAY, model.selectedDay.value)
        // `delay` stands still while the phone sleeps: nine hours of the clock, none of them waited for.
        slept = 9 * HOUR_MS
        advanceTimeBy(61_000L)
        assertEquals("2026-12-10", model.selectedDay.value)
    }

    /** Date Overview left open on today moves on as well; a day picked there, and one picked on the page, stay. */
    @Test fun dateOverviewLeftOpenOvernightShowsTheNewDay() = runTest {
        for (picked in listOf(null, "2026-12-11")) {
            val model = Rig().model
            backgroundScope.launch { model.followMidnight(session, nearMidnight()) }
            advanceTimeBy(61_000L)
            assertTrue(model.dateDays.open("${DAY}T23:50:00Z", session.timeZone))
            picked?.let { assertTrue(model.dateDays.pick(PickedDay.utcMillis(it)!!)) }
            advanceTimeBy(20 * 60_000L)
            assertEquals("2026-12-10", model.selectedDay.value)
            assertEquals(picked ?: "2026-12-10", model.historicDay.value)
            assertEquals("the calendar's today", "2026-12-10", model.dateOverview.value?.todayKey)
        }
    }

    /** The clock from ten to midnight, UTC. */
    private fun TestScope.nearMidnight(): () -> Long {
        val opened = testScheduler.currentTime
        return { DAY_MS + 23 * HOUR_MS + 50 * 60_000L + testScheduler.currentTime - opened }
    }

    /** One day of J100 with a firm booked on it, with three people. */
    private fun firmsDay() = day(elsewhere = false).copy(
        day = json("""{"jobCards":[{"jobId":"job-1","jobNumber":"J100","siteName":"High St","people":[{"id":"sub-s1","kind":"subcontractor","name":"Acme Sparks"}]}]}"""),
        subcontractorDocuments = mapOf("s1" to JsonObject(firms["bookingDoc"]!!.jsonObject + ("jobCollection" to JsonPrimitive("projects")))),
        subcontractors = listOf(JsonObject(firms["firm"]!!.jsonObject + ("id" to JsonPrimitive("firm-1")))),
    )

    /**
     * A firm's booking that may not be saved (the access went while it was open): the editor stays, says why, and keeps the time
     * typed and the person ticked; saved after all, it closes. Fails without the fix: the editor closed as Save was pressed.
     */
    @Test fun aFirmsBookingNotSavedKeepsWhatWasTyped() = runTest {
        val rig = Rig()
        rig.model.shown = session to firmsDay()
        rig.model.openEditor("sub-s1", "Site survey")
        runCurrent()
        val editor = rig.model.editor.value ?: error("no editor: ${rig.model.notice.value}, not answered: ${rig.engine.unanswered}")
        editor.setEnd(17 * 60)
        editor.togglePerson("c2")
        rig.engine.refuses = true
        editor.save()
        runCurrent()
        assertSame(editor, rig.model.editor.value)
        assertEquals("${editor.ui.value.error} ${rig.engine.unanswered}", BookingEditRouting.MessageKind.NOT_ALLOWED, editor.ui.value.notSaved?.kind)
        editor.closeNotSaved()
        runCurrent()
        assertNull(editor.ui.value.notSaved)
        assertEquals("17:00", editor.ui.value.endText)
        assertEquals(listOf("Sam Steele", "Ann Steele"), editor.ui.value.onSite?.people?.filter { it.picked }?.map { it.name })
        assertTrue(rig.outbox.entries.value.isEmpty())

        rig.engine.refuses = false
        editor.save()
        runCurrent()
        assertNull("${editor.ui.value.notSaved} ${editor.ui.value.error} ${rig.engine.unanswered}", rig.model.editor.value)
        // No signal here: it waits on this phone, as before.
        assertEquals(JsonPrimitive("17:00"), rig.outbox.entries.value.single().payload["set"]!!.jsonObject["workEndTime"])
    }

    private companion object {
        const val DAY = "2026-12-09"
        const val HOUR_MS = 60 * 60_000L
        val DAY_MS = Instant.parse("${DAY}T00:00:00Z").toEpochMilli()
    }
}
