package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BankHolidayYears
import us.projectplanner.android.data.BookingSaveExisting
import us.projectplanner.android.data.BookingSaveInput
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.data.BookingSaveRequest
import us.projectplanner.android.data.BookingSaving
import us.projectplanner.android.data.AskedBooking
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.QuickAddPerson
import us.projectplanner.android.data.SchedulablePerson
import us.projectplanner.android.data.ScheduleBookingSnapshot
import us.projectplanner.android.data.ScheduleBookingState
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.ScheduleHoursPrefill
import us.projectplanner.android.data.ScheduleQuickAddSource
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.BookingSavePlanRow
import us.projectplanner.android.rulebook.DroppedBookingDay
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PersonDayHours
import us.projectplanner.android.rulebook.PersonDayHoursLine
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ScheduleQuickAddTarget
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.ui.booking.ClashPlans

/**
 * Quick Add without Android (slice S6; iOS `ScheduleQuickAddSheet` and `ProjectDetailView.commitQuickAdd`): the chips
 * the day offers and their times, Custom's times and the rulebook's check of them, the Notes field, the hours lines,
 * the save plan's rows, what each save outcome does, and "Couldn't load the rules" when an answer is missing. The
 * rulebook answers each function as the packed 1.128.0 script does for these inputs (taken with node); the data and
 * the save are scripted (the save itself is BookingSaver's, tested on its own; the four new wrappers are tested against
 * the packed script in core/rulebook's ScheduleQuickAddRulesTest).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickAddControllerTest {
    /** The rulebook, answering by function ([answer] null: no answer, as a broken engine). */
    private class Rules(private val answer: (String, JsonArray) -> String?) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun of(function: String, args: JsonArray): RuleAnswer =
            answer(function, args)?.let { RuleAnswer.Value(Json.parseToJsonElement(it)) } ?: RuleAnswer.NoAnswer(function)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = of(function, args)
        override suspend fun batch(calls: List<RuleCall>) = calls.map { of(it.function, it.args) }
    }

    private fun JsonElement?.content(): String? = (this as? JsonPrimitive)?.takeUnless { this is JsonNull }?.content

    private fun minutes(text: String?): Int? = text?.split(":")?.takeIf { it.size == 2 }?.let { (h, m) -> h.toInt() * 60 + m.toInt() }

    /** The packed script's answers for the inputs these tests give (1.128.0, default working hours). */
    private fun rules(silent: Set<String> = emptySet(), weekdaySlots: String = """["FULL DAY","CUSTOM"]""") = Rules { function, args ->
        if (function in silent) return@Rules null
        val first = args.getOrNull(0).content()
        when (function) {
            "englishDayKeyText" -> if (first == SATURDAY) "\"Saturday 19 Dec\"" else "\"Wednesday 16 Dec\""
            "allowedTimeSlotsOnDay" -> if (first == SATURDAY) """["CUSTOM"]""" else weekdaySlots
            "namedSlotKind" -> when (first) {
                "FULL DAY" -> "\"FULL_DAY\""
                "CUSTOM", "CUSTOM_HOURS" -> "\"CUSTOM\""
                "AM" -> "\"AM\""
                "PM" -> "\"PM\""
                else -> "\"UNKNOWN\""
            }
            "halfDayWindows" -> """{"day":{"start":450,"end":960},"am":{"start":450,"end":720},"pm":{"start":750,"end":960},"pivot":"break","breakWindow":{"start":720,"end":750}}"""
            "BOOKING_TIME_STEP_MINUTES" -> "15"
            "formatClockMinutes" -> first?.toInt()?.let { "\"%02d:%02d\"".format(it / 60, it % 60) }
            "weekendBookingNotes" -> if ((args.getOrNull(1) as? JsonArray)?.firstOrNull().content() == SATURDAY) """["$SATURDAY_NOTE"]""" else "[]"
            "customHoursTimesError" -> {
                val start = minutes(first)
                val end = minutes(args.getOrNull(1).content())
                when {
                    start == null || end == null -> "\"Choose a start and an end time.\""
                    end <= start -> "\"Choose an end time after the start time.\""
                    else -> "null"
                }
            }
            "BOOKING_TIME_SLOTS" -> """["AM","PM","FULL DAY","Evening","Overtime","CUSTOM_HOURS"]"""
            "bookingHoursBreakdownDays" -> BREAKDOWN
            "BOOKING_CONFLICTS_HEADING" -> "\"$HEADING\""
            "BOOKING_REPLACE_LABEL" -> "\"Replace\""
            "BOOKING_REPLACE_HELP" -> "\"Replace the existing booking with this one\""
            "BOOKING_REPLACE_CHOSEN_TEXT" -> "\"replaces the existing booking\""
            "BOOKING_ALREADY_BOOKED_LABEL" -> "\"Already booked\""
            "offlineAvailability" -> "\"onlineOnly\""
            "bookingClashRowText" -> """{"lines":["08:00–12:00 · C2 Two"],"detail":"Already booked · 08:00–12:00 · C2 Two"}"""
            "timesheetChangeDayLabel" -> "\"Wed 16 Dec\""
            "normalizeDocumentId" -> "\"${first?.trim()?.lowercase()}\""
            else -> null
        }
    }

    private val session = Session("u1", null, "o1", "Acme", ZONE, "admin", JsonObject(mapOf("id" to JsonPrimitive("u1"))), JsonObject(emptyMap()))
    private val ann = SchedulablePerson("OP-1", "OP-1", listOf("OP-1", "U-1"), "Ann Ay", null, "Operative", null, onJob = true)
    private val labour = ScheduleQuickAddTarget("bookings", "OP-1", null, showNotes = true, accountId = "U-1")
    private val manager = ScheduleQuickAddTarget("managerSiteBookings", "U-2", "project", showNotes = false, accountId = "U-2")

    private fun snapshot() = ScheduleBookingSnapshot(
        job = JsonObject(mapOf("id" to JsonPrimitive("job-1"), "jobNumber" to JsonPrimitive("C1"), "siteName" to JsonPrimitive("One"))),
        jobCollection = "projects",
        todayKey = WEDNESDAY,
        now = 0L,
        organization = JsonObject(emptyMap()),
        users = emptyList(),
        operatives = emptyList(),
        managers = emptyList(),
        jobs = emptyList(),
        labour = Live.Rows(emptyList(), fromCache = false, failedSources = 0),
        schedule = Live.Rows(emptyList(), fromCache = false, failedSources = 0),
        leave = emptyList(),
        storedUsers = emptyList(),
        storedOperatives = emptyList(),
        viewer = null,
        bankHolidays = BankHolidayYears(),
        people = listOf(ann),
        fromCache = false,
        failedSources = 0,
    )

    /** Quick Add's reads, scripted: [target] is who the row books; [covered] whether the bookings reach the day. */
    private inner class Source : ScheduleQuickAddSource {
        val state = MutableStateFlow<ScheduleBookingState>(ScheduleBookingState.Ready(snapshot()))
        var target: ScheduleQuickAddTarget? = labour
        var covered: Boolean? = true
        val inputs = mutableListOf<Triple<ScheduleHoursChoice, String?, Map<String, BookingConflictAnswer>>>()
        /** The bookings a snapshot holds. */
        var storedIn: (ScheduleBookingSnapshot) -> List<BookingSaveExisting> = { listOf(b9) }
        /** The snapshot each of [inputs] was read from. */
        val inputSnapshots = mutableListOf<ScheduleBookingSnapshot>()
        val dayHoursAsked = mutableListOf<JsonObject?>()
        override fun state(): Flow<ScheduleBookingState> = state
        override suspend fun collections(snapshot: ScheduleBookingSnapshot, rows: Map<String, List<String>>) = emptyMap<String, String>()
        override suspend fun person(snapshot: ScheduleBookingSnapshot, session: Session, personIds: List<String>) =
            Answered(target?.let { QuickAddPerson(it, ann) })
        override suspend fun settings(snapshot: ScheduleBookingSnapshot, dayKey: String) =
            JsonObject(mapOf("payrollPolicy" to POLICY, "payrollPolicyState" to POLICY))
        override suspend fun prefill(snapshot: ScheduleBookingSnapshot, dayKey: String) = Answered(
            if (dayKey == SATURDAY) ScheduleHoursPrefill("weekend", "07:30", "13:00") else ScheduleHoursPrefill("weekday", "07:30", "16:00"),
        )
        override suspend fun covered(snapshot: ScheduleBookingSnapshot, dayKey: String) = covered
        override suspend fun dayHours(snapshot: ScheduleBookingSnapshot, person: QuickAddPerson, dayKey: String, newBooking: JsonObject?): PersonDayHours {
            dayHoursAsked += newBooking
            val new = if (newBooking == null) 0.0 else 8.0
            val text = if (newBooking == null) "0h" else "8h"
            return PersonDayHours(
                existingHours = 0.0,
                newHours = new,
                totalHours = new,
                lines = listOf(
                    PersonDayHoursLine("existing", "Existing booked", "0h"),
                    PersonDayHoursLine("new", "New booking", text),
                    PersonDayHoursLine("total", "Total booked", text),
                ),
                shortfall = null,
            )
        }
        override suspend fun input(
            snapshot: ScheduleBookingSnapshot,
            session: Session,
            person: QuickAddPerson,
            dayKey: String,
            hours: ScheduleHoursChoice,
            notes: String?,
            decisions: Map<String, BookingConflictAnswer>,
            saver: BookingSaving,
        ): BookingSaveInput {
            inputs += Triple(hours, notes, decisions)
            inputSnapshots += snapshot
            return BookingSaveInput(
                requests = listOf(BookingSaveRequest(
                    requestId = REQUEST,
                    collection = person.target.collection,
                    personId = person.target.personId,
                    dayKey = dayKey,
                    timeSlot = hours.timeSlot,
                    workStartTime = hours.start,
                    workEndTime = hours.end,
                    locationType = person.target.locationType,
                    notes = notes,
                )),
                existing = storedIn(snapshot),
                decisions = decisions,
                booker = session.user,
            )
        }
    }

    /** The save plan and the save, scripted. */
    private class Saver(
        var plan: (BookingSaveInput) -> BookingSavePlan?,
        var report: (BookingSaveInput) -> BookingSaveReport,
        /** While not completed, a save waits (still writing). */
        val gate: CompletableDeferred<Unit>? = null,
    ) : BookingSaving {
        val saved = mutableListOf<BookingSaveInput>()
        /** Another page's save still writing: when set, a save waits for it, and is then told what it kept. */
        var earlier: CompletableDeferred<Set<String>>? = null
        override suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String?) = plan(input)
        override suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String): Answered<BookingSaveExisting>? = null
        override suspend fun save(session: Session, read: suspend (kept: Set<String>) -> BookingSaveInput?): BookingSaveReport {
            val input = read(earlier?.await().orEmpty()) ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
            saved += input
            gate?.await()
            return report(input)
        }
    }

    private val b9 = BookingSaveExisting("B-9", "bookings", "OP-1", WEDNESDAY, "CUSTOM_HOURS", "08:00", "12:00", locationId = "job-2", mayDelete = true)

    private fun plan(rows: List<BookingSavePlanRow> = emptyList(), dropped: List<DroppedBookingDay> = emptyList()) = BookingSavePlan(
        canBook = rows.all { it.resolved },
        rows = rows,
        unresolvedRequestIds = rows.filter { !it.resolved }.map { it.requestId },
        blocks = emptyList(),
        create = emptyList(),
        skipSame = emptyList(),
        droppedDays = dropped,
        replace = emptyList(),
        bookedBy = "Sam",
        bookingGroupId = null,
        everyClashingDayDropped = false,
    )

    /** Ann's clash with B-9 that day, decided as [input] says. */
    private fun clash(input: BookingSaveInput): BookingSavePlanRow {
        val decision = input.decisions[REQUEST]?.value
        return BookingSavePlanRow(REQUEST, "OP-1", WEDNESDAY, listOf("B-9"), emptyList(), replaceOffered = true, replaceRefs = emptyList(), decision = decision, resolved = decision != null)
    }

    private fun outcome(kind: String, closes: Boolean) = BookingSaveOutcome.Finished(
        BookingSaveOutcomeText(kind, "Title $kind", "Message $kind", clearsSelection = closes, closesScreen = closes),
    )

    private class Harness(val controller: QuickAddController, val closed: MutableList<QuickAddClosed?>)

    private fun CoroutineScope.harness(
        source: Source = Source(),
        saver: Saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) }),
        day: String = WEDNESDAY,
        engine: RulebookEngine = rules(),
        pageOpen: () -> Boolean = { true },
        refusedAfterLeaving: (LateReason) -> Unit = {},
        asked: Flow<Unit>? = null,
    ): Harness {
        val closed = mutableListOf<QuickAddClosed?>()
        val controller = QuickAddController(
            engine, source, saver, session, "Ann Ay", listOf("U-1", "OP-1"), day, MutableStateFlow(true), this,
            asked = asked, refusedAfterLeaving = refusedAfterLeaving, pageOpen = pageOpen,
        ) { closed += it }
        return Harness(controller, closed)
    }

    /** A button of the sheet's row, as it passes it: with the bookings the row shows. */
    private fun QuickAddController.decide(requestId: String, value: String) =
        decide(requestId, BookingConflictAnswer(value, (ui.value as QuickAddUi.Ready).check!!.rows.first { it.requestId == requestId }.clashBookingIds))

    private suspend fun QuickAddController.ready(): QuickAddUi.Ready = ui.first { it is QuickAddUi.Ready } as QuickAddUi.Ready

    @Test
    fun aWeekdayOpensOnFullDayAndSavesALabourBookingWithItsNotes() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) })
        val h = backgroundScope.harness(source, saver)
        val r = h.controller.ready()
        assertEquals("Wednesday 16 Dec", r.dateText)
        assertEquals(listOf(QuickAddChip("FULL DAY", "FULL_DAY", "07:30" to "16:00", enabled = true)), r.firstRow)
        // Custom can be picked now (custom hours, 1.126.0 P206).
        assertEquals(listOf(QuickAddChip("CUSTOM", "CUSTOM", null, enabled = true)), r.secondRow)
        assertEquals("FULL DAY", r.selected)
        assertFalse(r.custom)
        assertTrue(r.showNotes)
        assertEquals(listOf("0h", "8h", "8h"), r.lines.map { it.value })
        assertEquals("Total paid hours, 8 hours", r.breakdown!!.rows.last().accessibilityLabel)
        assertNull(r.check)
        assertTrue(r.canSave)
        h.controller.notes("Bring ladder")
        h.controller.ready()
        h.controller.save()
        assertEquals(1, saver.saved.size)
        val request = saver.saved.single().requests.single()
        assertEquals("bookings", request.collection)
        assertEquals("OP-1", request.personId)
        // A named slot is booked by its word; the save fills its times (as the Schedule booking wizard books it).
        assertEquals("FULL DAY", request.timeSlot)
        assertNull(request.workStartTime)
        assertEquals("Bring ladder", request.notes)
        // Confirmed: the sheet closes with nothing to show (iOS buzzes only).
        assertEquals(listOf(QuickAddClosed(null)), h.closed)
    }

    /** Known issue #1724: each letter of the notes had the save plan, the breakdown and the day's hours worked out again. */
    @Test
    fun aLetterTypedInNotesAsksForNothing() = runTest(UnconfinedTestDispatcher()) {
        val asked = mutableListOf<String>()
        val rules = rules()
        val counting = object : RulebookEngine by rules {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = rules.call(function, args, memo).also { asked += function }
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
        }
        val source = Source()
        var plans = 0
        val saver = Saver(plan = { plans++; plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) })
        val h = backgroundScope.harness(source, saver, engine = counting)
        val opened = h.controller.ready()
        fun figures() = listOf(asked.size, asked.count { it == "bookingHoursBreakdownDays" }, plans, source.inputs.size, source.dayHoursAsked.size)
        val before = figures()
        assertEquals("the sheet itself was worked out once", listOf(1, 1, 1, 1), before.drop(1))
        for (text in listOf("L", "La", "Lad", "Ladder")) {
            h.controller.notes(text)
            assertEquals(opened.copy(notes = text), h.controller.ui.value)
        }
        assertEquals(before, figures())
        // Another slot is worked out, and the notes stay on it.
        h.controller.select("CUSTOM")
        assertEquals(2, plans)
        val custom = h.controller.ready()
        assertEquals("CUSTOM" to "Ladder", custom.selected to custom.notes)
    }

    /** Save straight after the last letter: the notes stored are the last typed, though the sheet was not worked out again for them. */
    @Test
    fun theNotesSavedAreTheLastTyped() = runTest {
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) })
        val h = backgroundScope.harness(saver = saver)
        runCurrent()
        h.controller.notes("Bring")
        runCurrent()
        h.controller.notes("Bring ladder")
        h.controller.save()
        runCurrent()
        assertEquals("Bring ladder", saver.saved.single().requests.single().notes)
        assertEquals(listOf(QuickAddClosed(null)), h.closed)
    }

    @Test
    fun aSecondTapOnSaveWhileSavingWritesNothingMore() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) }, gate = gate)
        val h = backgroundScope.harness(saver = saver)
        h.controller.ready()
        // Both taps land before the first save has finished.
        h.controller.save()
        h.controller.save()
        assertEquals(1, saver.saved.size)
        assertTrue(h.closed.isEmpty())
        gate.complete(Unit)
        assertEquals(1, saver.saved.size)
        assertEquals(listOf(QuickAddClosed(null)), h.closed)
    }

    /** On a slow phone Save can be tapped before the sheet is worked out again for the slot just tapped: it saved the slot before it. */
    @Test
    fun aSaveRightAfterAnotherSlotNeverBooksTheSlotBeforeIt() = runTest {
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) })
        val h = backgroundScope.harness(saver = saver, engine = rules(weekdaySlots = """["FULL DAY","AM","PM","CUSTOM"]"""))
        runCurrent()
        assertEquals("FULL DAY", h.controller.ready().selected)
        // Both taps land before the sheet is worked out for AM.
        h.controller.select("AM")
        h.controller.save()
        runCurrent()
        assertTrue(saver.saved.isEmpty())
        assertTrue(h.closed.isEmpty())
        val r = h.controller.ready()
        assertEquals("AM", r.selected)
        assertTrue(r.canSave)
        h.controller.save()
        runCurrent()
        assertEquals("AM", saver.saved.single().requests.single().timeSlot)
        assertEquals(listOf(QuickAddClosed(null)), h.closed)
    }

    /** A booking page left while it was saving may still be writing: this booking is planned on what that save wrote. */
    @Test
    fun aSaveWaitsForTheOneBeforeItAndReadsTheBookingsAgain() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val earlier = CompletableDeferred<Set<String>>()
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) })
        saver.earlier = earlier
        val h = backgroundScope.harness(source, saver)
        h.controller.ready()
        h.controller.save()
        runCurrent()
        assertTrue(saver.saved.isEmpty())
        // The earlier save ends; the phone's own list hears of its booking a moment later (`now` 1).
        earlier.complete(setOf("B-1"))
        runCurrent()
        assertTrue("it waits for its list", saver.saved.isEmpty())
        val heard = Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = listOf(StoredDocument("B-1", JsonObject(emptyMap()))))
        source.state.value = ScheduleBookingState.Ready(snapshot().copy(now = 1L, labour = heard))
        runCurrent()
        assertEquals(1, saver.saved.size)
        assertEquals("the save's own read, the last", 1L, source.inputSnapshots.last().now)
        assertEquals(listOf(QuickAddClosed(null)), h.closed)
    }

    /**
     * Refused once the sheet was cancelled (the grid still open), once the page was left, or once it was opened again: the
     * booking runs to its end and the reason is said over the app. An open sheet says it itself.
     */
    @Test
    fun aRefusalWithNoSheetToSayItOnIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        for (left in listOf("cancelled", "page closed", "opened again", "stays")) for (kind in listOf(BookingSaveOutcomeText.NOT_SAVED, BookingSaveOutcomeText.CONFIRMED)) {
            val case = "$left, $kind"
            val refusals = mutableListOf<LateReason>()
            var open = true
            val gate = CompletableDeferred<Unit>()
            val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(kind, closes = kind == BookingSaveOutcomeText.CONFIRMED), notSaved = listOf(AskedBooking("Max", "2026-12-16"))) }, gate = gate)
            val visit = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
            val h = visit.harness(saver = saver, pageOpen = { open }, refusedAfterLeaving = { refusals += it })
            h.controller.ready()
            h.controller.save()
            when (left) {
                "cancelled" -> h.controller.cancel()
                "page closed" -> open = false
                "opened again" -> visit.cancel()
            }
            gate.complete(Unit)
            runCurrent()
            assertEquals(case, 1, saver.saved.size)
            val said = left != "stays" && kind == BookingSaveOutcomeText.NOT_SAVED
            assertEquals(case, if (said) listOf<LateReason>(LateReason.Words("Message $kind", "Max, Wed 16 Dec")) else emptyList(), refusals)
            if (left == "stays" && kind == BookingSaveOutcomeText.NOT_SAVED) assertEquals(QuickAddMessage.Text("Message $kind"), h.controller.ready().message)
        }
    }

    /** "Cancel" on the question before a Replace on a signed timesheet, with no sheet to say that nothing was saved on: it is said over the app. */
    @Test
    fun aReplaceStoppedAtItsQuestionWithNoSheetToSayItOnIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        for (left in listOf("cancelled", "page closed", "opened again", "stays")) {
            val told = mutableListOf<LateReason>()
            var open = true
            val gate = CompletableDeferred<Unit>()
            val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.NOT_SAVED, closes = false)) }, gate = gate)
            val visit = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
            val h = visit.harness(saver = saver, pageOpen = { open }, refusedAfterLeaving = { told += it })
            h.controller.ready()
            h.controller.save()
            when (left) {
                "cancelled" -> h.controller.cancel()
                "page closed" -> open = false
                "opened again" -> visit.cancel()
            }
            gate.complete(Unit)
            runCurrent()
            val stays = left == "stays"
            assertEquals(left, if (stays) emptyList() else listOf<LateReason>(LateReason.Words("Message notSaved")), told)
            if (stays) assertEquals(QuickAddMessage.Text("Message notSaved"), h.controller.ready().message)
            assertEquals(left, stays, h.closed.isEmpty())
        }
    }

    @Test
    fun customTimesAreCheckedByTheRulebook() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val h = backgroundScope.harness(source)
        h.controller.ready()
        h.controller.select("CUSTOM")
        var r = h.controller.ready()
        assertTrue(r.custom)
        // Opened on `customHoursPrefillForDays`.
        assertEquals("07:30", r.start?.label)
        assertEquals("16:00", r.end?.label)
        // The rulebook's step, as the website: 07:15 can be chosen.
        assertEquals(96, r.times.size)
        assertEquals(listOf("00:00", "07:15", "23:45"), listOf(0, 29, 95).map { r.times[it].label })
        h.controller.pickStart(7 * 60 + 15)
        assertEquals("07:15", h.controller.ready().start?.label)
        h.controller.pickStart(7 * 60 + 30)
        r = h.controller.ready()
        assertNull(r.message)
        assertTrue(r.canSave)
        assertEquals(ScheduleHoursChoice("CUSTOM_HOURS", "07:30", "16:00"), source.inputs.last().first)
        h.controller.pickEnd(7 * 60)
        r = h.controller.ready()
        assertEquals(QuickAddMessage.Text("Choose an end time after the start time."), r.message)
        assertFalse(r.canSave)
        assertNull(r.breakdown)
        // Nothing to book: the hours lines carry no new booking.
        assertNull(source.dayHoursAsked.last())
        h.controller.save()
        assertTrue(h.closed.isEmpty())
    }

    @Test
    fun aSaturdayOffersCustomOnlyOpenedOnItsWindow() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(day = SATURDAY)
        val r = h.controller.ready()
        assertEquals("Saturday 19 Dec", r.dateText)
        assertTrue(r.firstRow.isEmpty())
        assertEquals("CUSTOM", r.selected)
        assertTrue(r.custom)
        assertEquals("07:30" to "13:00", r.start?.label to r.end?.label)
        assertEquals(listOf(SATURDAY_NOTE), r.weekendNotes)
        assertTrue(r.canSave)
    }

    @Test
    fun aManagerIsBookedOnTheJobWithNoNotes() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { target = manager }
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) })
        val h = backgroundScope.harness(source, saver)
        assertFalse(h.controller.ready().showNotes)
        h.controller.save()
        val request = saver.saved.single().requests.single()
        assertEquals("managerSiteBookings", request.collection)
        assertEquals("U-2", request.personId)
        assertEquals("project", request.locationType)
    }

    @Test
    fun anUndecidedRowStopsSaveWithTheRulebooksHeading() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { plan(listOf(clash(it))) }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) })
        val h = backgroundScope.harness(saver = saver)
        val r = h.controller.ready()
        val check = r.check!!
        assertEquals(HEADING, check.heading)
        assertEquals("Already booked · 08:00–12:00 · C2 Two", check.rows.single().clashDetail)
        assertTrue(check.rows.single().replaceOffered)
        h.controller.save()
        assertEquals(QuickAddMessage.Text(HEADING), h.controller.ready().message)
        assertTrue(saver.saved.isEmpty())
        h.controller.decide(REQUEST, BookingConflictDecision.CONFIRM)
        assertNull(h.controller.ready().message)
        h.controller.save()
        assertEquals(mapOf(REQUEST to BookingConflictAnswer(BookingConflictDecision.CONFIRM, listOf("B-9"))), saver.saved.single().decisions)
        assertEquals(1, h.closed.size)
    }

    // MARK: - An answer holds for the bookings it was given for (RULEBOOK §5, 1.200.1, P964)

    private fun later(yes: Boolean) = ScheduleBookingState.Ready(snapshot().copy(now = if (yes) 1L else 0L))

    /** The day holds B-9; [later], a colleague's B-10 has come in too. */
    private fun daySource() = Source().apply { storedIn = { if (it.now == 1L) listOf(ClashPlans.there(WEDNESDAY), ClashPlans.cameIn(WEDNESDAY)) else listOf(ClashPlans.there(WEDNESDAY)) } }

    /** The day planned as the rulebook plans it. [otherwise]: what a save with nothing left to answer comes to. */
    private fun ruled(otherwise: () -> BookingSaveReport = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) }) =
        Saver(plan = { ClashPlans.of(it, REQUEST) }, report = { ClashPlans.report(it, REQUEST, otherwise) })

    private suspend fun QuickAddController.row() = ready().check!!.rows.single()

    @Test
    fun aBookingThatComesInAfterAnAnswerIsAskedAbout() = runTest(UnconfinedTestDispatcher()) {
        for (value in listOf(BookingConflictDecision.CONFIRM, BookingConflictDecision.REPLACE)) {
            val source = daySource()
            val saver = ruled()
            val h = backgroundScope.harness(source, saver)
            h.controller.ready()
            h.controller.decide(REQUEST, value)
            assertEquals(value to true, h.controller.row().let { it.decision to it.resolved })
            source.state.value = later(true)
            assertEquals(null to false, h.controller.row().let { it.decision to it.resolved })
            // As with any row not answered, Save says the rulebook's heading and books nothing.
            h.controller.save()
            assertEquals(QuickAddMessage.Text(HEADING), h.controller.ready().message)
            assertTrue(saver.saved.isEmpty())
            h.controller.decide(REQUEST, value)
            h.controller.save()
            assertEquals(mapOf(REQUEST to BookingConflictAnswer(value, listOf("B-9", "B-10"))), saver.saved.single().decisions)
            assertEquals(1, h.closed.size)
        }
    }

    /** ✓ for two bookings holds when one of them goes again; ✕ whatever comes in. */
    @Test
    fun aBookingThatGoesAgainOrADroppedDayAsksNothing() = runTest(UnconfinedTestDispatcher()) {
        for ((value, before) in listOf(BookingConflictDecision.CONFIRM to true, BookingConflictDecision.DROP to false)) {
            val source = daySource().apply { state.value = later(before) }
            val h = backgroundScope.harness(source, ruled())
            h.controller.ready()
            h.controller.decide(REQUEST, value)
            source.state.value = later(!before)
            assertEquals(if (before) listOf("B-9") else listOf("B-9", "B-10"), h.controller.row().clashBookingIds)
            assertEquals(value to true, h.controller.row().let { it.decision to it.resolved })
        }
    }

    /** Save waits for another page's save, and the colleague's booking comes in meanwhile: nothing is saved, and the sheet asks. */
    @Test
    fun aBookingThatComesInAtThePressOfSaveIsAskedAbout() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource()
        val saver = ruled { error("booked over it") }.apply { earlier = CompletableDeferred() }
        val h = backgroundScope.harness(source, saver)
        h.controller.ready()
        h.controller.decide(REQUEST, BookingConflictDecision.REPLACE)
        h.controller.save()
        source.state.value = later(true)
        saver.earlier!!.complete(emptySet())
        runCurrent()
        val ui = h.controller.ready()
        assertEquals(listOf(null, false, null), listOf(ui.check!!.rows.single().decision, ui.saving, ui.message))
        assertTrue(h.closed.isEmpty())
    }

    /** ✓ on a day of annual leave was not for a booking: one that comes in is asked about. */
    @Test
    fun aClashThatComesInAfterLeaveWasAcceptedIsAskedAbout() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource().apply { storedIn = { if (it.now == 1L) listOf(ClashPlans.there(WEDNESDAY)) else emptyList() } }
        val h = backgroundScope.harness(source, ruled().apply { plan = { ClashPlans.of(it, REQUEST, leave = true) } })
        h.controller.ready()
        h.controller.decide(REQUEST, BookingConflictDecision.CONFIRM)
        assertEquals(BookingConflictDecision.CONFIRM, h.controller.row().decision)
        source.state.value = later(true)
        assertNull(h.controller.row().decision)
    }

    /** The very same booking made meanwhile leaves no row, and Save on to say so. */
    @Test
    fun theSameBookingMadeMeanwhileLeavesSaveToSaySo() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource().apply { storedIn = { listOf(ClashPlans.there(WEDNESDAY)) + if (it.now == 1L) listOf(ClashPlans.theSame(WEDNESDAY)) else emptyList() } }
        val h = backgroundScope.harness(source, ruled())
        h.controller.ready()
        h.controller.decide(REQUEST, BookingConflictDecision.REPLACE)
        source.state.value = later(true)
        assertEquals(null to true, h.controller.ready().let { it.check to it.canSave })
    }

    /** RULEBOOK §37: what was answered stays after a refusal, and only a booking that has come in since is asked about. */
    @Test
    fun aRefusedSaveKeepsTheAnswers() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource()
        val h = backgroundScope.harness(source, ruled { BookingSaveReport(outcome(BookingSaveOutcomeText.NOT_SAVED, closes = false)) })
        h.controller.ready()
        h.controller.decide(REQUEST, BookingConflictDecision.REPLACE)
        h.controller.save()
        assertEquals(QuickAddMessage.Text("Message notSaved") to BookingConflictDecision.REPLACE, h.controller.ready().let { it.message to it.check!!.rows.single().decision })
        source.state.value = later(true)
        assertNull(h.controller.row().decision)
    }

    @Test
    fun droppingTheOnlyDayClosesWithoutBooking() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(
            plan = { input ->
                val row = clash(input)
                plan(listOf(row), dropped = if (row.decision == BookingConflictDecision.DROP) listOf(DroppedBookingDay(REQUEST, "OP-1", WEDNESDAY)) else emptyList())
            },
            report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) },
        )
        val h = backgroundScope.harness(saver = saver)
        h.controller.ready()
        h.controller.decide(REQUEST, BookingConflictDecision.DROP)
        h.controller.ready()
        h.controller.save()
        assertTrue(saver.saved.isEmpty())
        assertEquals(listOf<QuickAddClosed?>(null), h.closed)
    }

    @Test
    fun aRefusedSaveStaysOpenWithTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.NOT_SAVED, closes = false)) })
        val h = backgroundScope.harness(saver = saver)
        h.controller.ready()
        h.controller.save()
        val r = h.controller.ready()
        assertEquals(QuickAddMessage.Text("Message notSaved"), r.message)
        assertFalse(r.saving)
        assertTrue(h.closed.isEmpty())
    }

    @Test
    fun aQueuedSaveClosesAndTellsTheGrid() = runTest(UnconfinedTestDispatcher()) {
        val queued = outcome(BookingSaveOutcomeText.PENDING_SYNC, closes = true)
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(queued) })
        val h = backgroundScope.harness(saver = saver)
        h.controller.ready()
        h.controller.save()
        assertEquals(listOf<QuickAddClosed?>(QuickAddClosed(queued.text)), h.closed)
    }

    @Test
    fun whileTheBookingsDownloadSaveWaits() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { covered = false }
        val h = backgroundScope.harness(source)
        val r = h.controller.ready()
        assertTrue(r.loadingBookings)
        assertFalse(r.canSave)
        assertTrue(source.inputs.isEmpty())
    }

    @Test
    fun aPersonTheRulebookNoLongerBooksSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source().apply { target = null })
        assertEquals(QuickAddUi.NotBookable, h.controller.ui.first { it != QuickAddUi.Loading })
    }

    @Test
    fun cancelClosesOnce() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        h.controller.ready()
        h.controller.cancel()
        h.controller.cancel()
        assertEquals(listOf<QuickAddClosed?>(null), h.closed)
    }

    @Test
    fun withoutAnAnswerTheSheetSaysSo() = runTest(UnconfinedTestDispatcher()) {
        for (function in listOf("englishDayKeyText", "allowedTimeSlotsOnDay", "namedSlotKind", "weekendBookingNotes", "bookingHoursBreakdownDays", "BOOKING_CONFLICTS_HEADING")) {
            val h = backgroundScope.harness(engine = rules(silent = setOf(function)))
            assertEquals(function, QuickAddUi.RulesUnavailable, h.controller.ui.first { it != QuickAddUi.Loading })
        }
        // Custom's check gives no answer: the sheet says so rather than book unchecked times.
        val h = backgroundScope.harness(engine = rules(silent = setOf("customHoursTimesError")))
        h.controller.ready()
        h.controller.select("CUSTOM")
        assertEquals(QuickAddUi.RulesUnavailable, h.controller.ui.first { it !is QuickAddUi.Ready })
    }

    /** "Couldn't load the rules — try again" on the sheet, or over a Save that is off: Try again asks again (it did nothing). */
    @Test
    fun tryAgainAsksAgainAndKeepsWhatWasTyped() = runTest {
        val tryAgain = MutableSharedFlow<Unit>()
        val silent = mutableSetOf("weekendBookingNotes")
        var planned: BookingSavePlan? = null
        val saver = Saver(plan = { planned }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.CONFIRMED, closes = true)) })
        val h = backgroundScope.harness(saver = saver, engine = rules(silent), asked = tryAgain)
        runCurrent()
        assertEquals(QuickAddUi.RulesUnavailable, h.controller.ui.value)
        silent.clear()
        tryAgain.emit(Unit)
        runCurrent()
        // The page is there; the clash check still has no answer, so Save is off and says why.
        var r = h.controller.ui.value as QuickAddUi.Ready
        assertEquals(listOf(true, false), listOf(r.planUnavailable, r.canSave))
        assertEquals(QuickAddMessage.RulesUnavailable, r.message)
        h.controller.notes("Bring ladder")
        runCurrent()
        planned = plan()
        tryAgain.emit(Unit)
        runCurrent()
        r = h.controller.ui.value as QuickAddUi.Ready
        assertEquals(listOf(false, true), listOf(r.planUnavailable, r.canSave))
        assertNull(r.message)
        assertEquals("Bring ladder", r.notes)
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val WEDNESDAY = "2026-12-16"
        const val SATURDAY = "2026-12-19"
        const val REQUEST = "OP-1|2026-12-16"
        const val HEADING = "Some selected days clash. Tick to confirm, or ✕ to drop that day."
        const val SATURDAY_NOTE = "Saturday is paid on the hours you enter: 07:30–13:00 counts as 8h, hours outside it at 2×. Change it in Working hours."

        val POLICY: JsonObject = Json.parseToJsonElement(
            """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5}""",
        ) as JsonObject

        /** `bookingHoursBreakdownDays` for Full day on Wednesday 16 Dec under the default working hours (1.128.0). */
        const val BREAKDOWN = """{"groups":[{"dayKey":"2026-12-16","headerDetail":"Wednesday, full day","rows":[{"kind":"normal","label":"Normal hours","details":["07:30–16:00, less 30 min break"],"value":"8h","hours":8,"accessibilityLabel":"Normal hours, 07:30 to 16:00, less 30 min break, 8 hours"},{"kind":"total","label":"Total paid hours","details":[],"value":"8h","hours":8,"accessibilityLabel":"Total paid hours, 8 hours"}]}]}"""
    }
}
