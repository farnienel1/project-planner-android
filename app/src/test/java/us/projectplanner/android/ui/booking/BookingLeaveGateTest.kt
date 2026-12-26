package us.projectplanner.android.ui.booking

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BookedAlready
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingLeaveCheck
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.LeaveClashRow
import us.projectplanner.android.data.LeavePeople
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Edit booking's leave clash gate (known issue #56; iOS `BookingConflictGate.runSingle`, `BookingLeaveConflictItems`)
 * against canned rulebook answers. `booking-leave-canned.json` was produced by running the packed
 * `canonical-business.js` 1.122.2 with node: each entry of `calls` is a function, the exact arguments Android must pass
 * and the rulebook's answer. The fake engine answers only a call whose arguments match exactly, so these tests also check
 * the inputs Android builds (the person resolved by `leaveCheckPersonForBooking`, 1.133.0 P76, the leave as the
 * reader gave it, the roster, the day's working hours and the slot and times after the save). Nothing here works a
 * clash out. The real engine is tested on the emulator (`BookingLeaveRulesTest`, `BookingLeaveCheckTest`).
 *
 * Wednesday 2026-12-09, working day 07:30–16:00 (leave halves 07:30–11:45 / 11:45–16:00). Ollie's labour booking is
 * filed under his Operatives row `op-1`; his approved AM leave under his account `u-1` (same email). Mia (`u-2`, a
 * manager schedule booking) has pending full-day leave. A rejected PM leave of Ollie's never clashes.
 */
class BookingLeaveGateTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/booking-leave-canned.json")!!.readText()).jsonObject

    private fun objects(name: String) = canned[name]!!.jsonArray.map { it.jsonObject }

    /** [pauseOn]: that function's answer waits for [resume] (an engine still working). */
    private inner class Canned(
        private val silent: Set<String> = emptySet(),
        private val pauseOn: String? = null,
        private val more: Map<String, (JsonArray) -> JsonElement> = emptyMap(),
    ) : RulebookEngine {
        val asked = mutableListOf<String>()
        val resume = CompletableDeferred<Unit>()
        var waiting = false
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (function == pauseOn) {
                waiting = true
                resume.await()
            }
            return answer(function, args)
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

        private fun answer(function: String, given: JsonArray): RuleAnswer {
            asked += function
            // The fold was recorded before every person was sent with the roster's marks (26 Dec), which decide nothing between
            // these people: each must say both, and the recorded call is found without them.
            val args = if (function != "rosterPeople") given else JsonArray(given.map { users ->
                JsonArray(users.jsonArray.map { it.jsonObject }.onEach { check("admin" in it && "listed" in it) { "$it" } }.map { JsonObject(it - "admin" - "listed") })
            })
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            more[function]?.let { return RuleAnswer.Value(it(args)) }
            val hit = objects("calls").firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private val people = LeavePeople(leave = objects("leave"), users = objects("users"), operatives = objects("operatives"))
    private val policy: JsonElement = canned["policy"]!!

    private fun target(collection: String, id: String, doc: String, name: String) = BookingEditTarget(
        booking = EditableBooking(collection, id, canned[doc]!!.jsonObject),
        access = BookingAccess(JsonObject(emptyMap()), null, emptyList()),
        dayKey = DAY,
        personName = name,
        initials = "",
        subtitle = "Wed 9 Dec",
        place = "J100 High St",
        policy = policy.jsonObject,
        organization = JsonObject(emptyMap()),
        canDelete = false,
    )

    private val labour = target(BookingCollection.LABOUR, "b-1", "labourDoc", "Ollie Op")
    private val manager = target(BookingCollection.MANAGER_SCHEDULE, "m-1", "managerDoc", "Mia Manager")

    /** A save of custom hours [start]–[end] (what the editor hands over: the hours together, and the summary after). */
    private fun save(start: String, end: String) = BookingEditRequest.Save(
        next = JsonObject(mapOf(
            "timeSlot" to JsonPrimitive("CUSTOM_HOURS"),
            "workStartTime" to JsonPrimitive(start),
            "workEndTime" to JsonPrimitive(end),
        )),
        rate = null,
        summary = SyncSummaryBooking(dayKey = DAY, place = "J100 High St", startTime = start, endTime = end, timeSlot = "CUSTOM_HOURS"),
        timesChanged = true,
    )

    /** A save to the named slot [slot]: the editor clears the times (`null`), the summary has none. */
    private fun saveSlot(slot: String) = BookingEditRequest.Save(
        next = JsonObject(mapOf("timeSlot" to JsonPrimitive(slot), "workStartTime" to JsonNull, "workEndTime" to JsonNull)),
        rate = null,
        summary = SyncSummaryBooking(dayKey = DAY, place = "J100 High St", startTime = null, endTime = null, timeSlot = slot),
        timesChanged = true,
    )

    private class Outcome {
        var saved = 0
        var rulesUnavailable = 0
        var notAsked = 0
    }

    private suspend fun runGate(
        gate: BookingLeaveGate, engine: RulebookEngine, target: BookingEditTarget, request: BookingEditRequest.Save, people: LeavePeople? = this.people, mayAsk: Boolean = true,
    ): Outcome {
        val out = Outcome()
        gate.runSingle(BookingLeaveCheck(engine), target, request, people, ZONE, rulesUnavailable = { out.rulesUnavailable++ }, mayAsk = { mayAsk }, notAsked = { out.notAsked++ }) { out.saved++ }
        return out
    }

    // MARK: - When the gate runs

    @Test fun aSaveThatDoesNotChangeTheSlotOrTimesIsNotChecked() = runTest {
        val engine = Canned()
        val gate = BookingLeaveGate()
        val breakOnly = BookingEditRequest.Save(
            JsonObject(mapOf("timeSlot" to JsonPrimitive("FULL DAY"), "workStartTime" to JsonNull, "workEndTime" to JsonNull, "isBreakRemoved" to JsonPrimitive(true))),
            null,
            SyncSummaryBooking(dayKey = DAY, place = "", startTime = null, endTime = null, timeSlot = "FULL DAY"),
            timesChanged = false,
        )
        val out = runGate(gate, engine, labour, breakOnly)
        assertEquals(1, out.saved)
        assertEquals(emptyList<String>(), engine.asked)
        assertNull(gate.ui.value)
    }

    /** iOS has no leave gate on a firm's booking (`SubcontractorBookingEditSheet`). */
    @Test fun aSubcontractorBookingIsNeverChecked() = runTest {
        val engine = Canned()
        val firm = target(BookingCollection.SUBCONTRACTOR, "s-1", "managerDoc", "Acme")
        val out = runGate(BookingLeaveGate(), engine, firm, save("08:00", "11:00"), people = null)
        assertEquals(1, out.saved)
        assertEquals(emptyList<String>(), engine.asked)
    }

    @Test fun routingSaysWhenTheGateRuns() {
        val times = true
        val breakOnly = false
        assertTrue(BookingEditRouting.leaveGateRuns(BookingCollection.LABOUR, changed(times)))
        assertTrue(BookingEditRouting.leaveGateRuns(BookingCollection.MANAGER_SCHEDULE, changed(times)))
        assertFalse(BookingEditRouting.leaveGateRuns(BookingCollection.LABOUR, changed(breakOnly)))
        assertTrue(BookingEditRouting.leaveGateRuns(BookingCollection.LABOUR, changed(breakOnly).copy(asksLeave = true)))
        assertFalse(BookingEditRouting.leaveGateRuns(BookingCollection.SUBCONTRACTOR, changed(times).copy(asksLeave = true)))
    }

    /** The four hours fields go together, so the gate asks whether the slot or the times did change ([timesChanged]). */
    private fun changed(timesChanged: Boolean) = BookingEditRequest.Save(
        JsonObject(mapOf("timeSlot" to JsonPrimitive("FULL DAY"), "workStartTime" to JsonNull, "workEndTime" to JsonNull, "isBreakRemoved" to JsonPrimitive(false))),
        null, SyncSummaryBooking(dayKey = DAY, place = "", startTime = null, endTime = null, timeSlot = "FULL DAY"), timesChanged,
    )

    // MARK: - A booking moved to another job

    private fun words(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    /** The answers a move's double-booking check needs, as the rulebook gives them for [bookedAlready] (the emulator's `BookingLeaveCheckTest` asks the real one). */
    private val moveRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "addCalendarDayKeys" to { a -> JsonPrimitive(if (a[1].jsonPrimitive.content == "-1") "2026-12-08" else "2026-12-11") },
        "organizationDayStartMs" to { a -> JsonPrimitive(java.time.Instant.parse("${a[0].jsonPrimitive.content}T00:00:00Z").toEpochMilli()) },
        "bookingPersonInputFromRoster" to { _ -> JsonObject(emptyMap()) },
        "bookingIdsForPerson" to { a -> JsonArray(listOf(a[0])) },
        "normalizeDocumentId" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.lowercase()) },
        "dayKeyInOrganizationZone" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.take(10)) },
        "bookingRequestClashIds" to { a -> JsonArray(a[0].jsonObject["existing"]!!.jsonArray.map { it.jsonObject["id"]!! }) },
        "bookingJobId" to { _ -> JsonNull },
        "bookingClashRowText" to { _ -> JsonObject(mapOf("lines" to JsonArray(emptyList()), "detail" to JsonPrimitive("Already booked · 07:30–16:00 · Office"))) },
    )
    private val wednesday = JsonPrimitive(java.time.Instant.parse("2026-12-09T00:00:00Z").toEpochMilli())
    private fun bookedAlready(vararg labourRows: JsonObject) =
        people.copy(booked = BookedAlready(labourRows.toList(), emptyList(), emptyList(), emptyList(), policy))
    private val itself = JsonObject(words("id" to "B-1", "operativeId" to "op-1", "timeSlot" to "FULL DAY") + ("dateMs" to wednesday))
    private val another = JsonObject(words("id" to "b-2", "operativeId" to "OP-1", "timeSlot" to "FULL DAY") + ("dateMs" to wednesday))
    private fun moved(request: BookingEditRequest.Save) = request.copy(movedTo = words("id" to "p2"))

    /** The person is booked elsewhere at the time: nothing is saved until the orange row is ticked. */
    @Test fun aMoveOntoATakenTimeIsAskedAbout() = runTest {
        val gate = BookingLeaveGate()
        val out = runGate(gate, Canned(more = moveRules), labour, moved(save("12:00", "15:00")), bookedAlready(itself, another))
        assertEquals(0, out.saved)
        val ui = gate.ui.value!!
        assertEquals(
            listOf(LeaveClashRow("op-1|$DAY|double_booking", "Ollie Op", "Wed 9 Dec", "Already booked · 07:30–16:00 · Office", "", pending = false, booked = true)),
            ui.rows,
        )
        gate.decide(ui.id, ui.rows.single().id, LeaveDecision.CONFIRM)
        gate.book(ui.id)
        assertEquals(1, out.saved)
    }

    /** The booking itself is no clash, and a change that moves nothing never asks about other bookings (iOS). */
    @Test fun onlyAnotherBookingAndOnlyAMoveIsAsked() = runTest {
        assertEquals(1, runGate(BookingLeaveGate(), Canned(more = moveRules), labour, moved(save("12:00", "15:00")), bookedAlready(itself)).saved)
        val engine = Canned(more = moveRules)
        assertEquals(1, runGate(BookingLeaveGate(), engine, labour, save("12:00", "15:00"), bookedAlready(itself, another)).saved)
        assertFalse("bookingRequestClashIds" in engine.asked)
    }

    /** A move is checked with the times unchanged, and with no answer, or nothing to check it against, saves nothing. */
    @Test fun aMoveIsNeverSavedUnchecked() = runTest {
        assertTrue(BookingEditRouting.leaveGateRuns(BookingCollection.LABOUR, moved(changed(timesChanged = false))))
        for (silent in listOf("bookingRequestClashIds", "bookingClashRowText", "bookingIdsForPerson", "normalizeDocumentId")) {
            val out = runGate(BookingLeaveGate(), Canned(setOf(silent), more = moveRules), labour, moved(save("12:00", "15:00")), bookedAlready(itself, another))
            assertEquals(silent, 0 to 1, out.saved to out.rulesUnavailable)
        }
        val unread = runGate(BookingLeaveGate(), Canned(more = moveRules), labour, moved(save("12:00", "15:00")))
        assertEquals(0 to 1, unread.saved to unread.rulesUnavailable)
    }

    // MARK: - What the rulebook answers

    @Test fun leaveUnderTheAccountClashesWithABookingUnderTheOperativesRow() = runTest {
        val gate = BookingLeaveGate()
        val out = runGate(gate, Canned(), labour, save("08:00", "11:00"))
        assertEquals(0, out.saved)
        val ui = gate.ui.value!!
        assertEquals("Some selected days clash. Tick to confirm, or ✕ to drop that day.", ui.heading)
        // The legend's "Already booked" is the rulebook's `BOOKING_ALREADY_BOOKED_LABEL` (1.125.0 P186).
        assertEquals("Already booked", ui.bookedLabel)
        assertEquals(
            listOf(LeaveClashRow("op-1|$DAY|annual_leave", "Ollie Op", "Wed 9 Dec", "Annual leave booked", "AM", pending = false)),
            ui.rows,
        )
        assertFalse(ui.canBook)
    }

    /** No row: the AM leave does not reach 12:00–15:00, and the rejected PM leave never counts. */
    @Test fun noClashSavesAtOnce() = runTest {
        val gate = BookingLeaveGate()
        val out = runGate(gate, Canned(), labour, save("12:00", "15:00"))
        assertEquals(1, out.saved)
        assertNull(gate.ui.value)
    }

    @Test fun aManagersPendingLeaveIsAskedSofter() = runTest {
        val gate = BookingLeaveGate()
        runGate(gate, Canned(), manager, save("09:00", "12:00"))
        val row = gate.ui.value!!.rows.single()
        assertEquals(LeaveClashRow("u-2|$DAY|annual_leave", "Mia Manager", "Wed 9 Dec", "Annual leave requested", "FULL DAY", pending = true), row)
    }

    @Test fun noRulebookAnswerSavesNothing() = runTest {
        for (silent in listOf("bookingLeaveConflicts", "rosterPeople", "leaveCheckPersonForBooking", "BOOKING_CONFLICTS_HEADING", "BOOKING_ALREADY_BOOKED_LABEL", "timesheetChangeDayLabel", "parseBookingDocument")) {
            val gate = BookingLeaveGate()
            val out = runGate(gate, Canned(silent = setOf(silent)), labour, save("08:00", "11:00"))
            assertEquals(silent, 0, out.saved)
            assertEquals(silent, 1, out.rulesUnavailable)
            assertNull(silent, gate.ui.value)
        }
    }

    /** The booking stored FULL DAY moves to AM: Ollie's approved AM leave clashes (the slot, no times). */
    @Test fun aNamedSlotChangeIsChecked() = runTest {
        val gate = BookingLeaveGate()
        val out = runGate(gate, Canned(), labour, saveSlot("AM"))
        assertEquals(0, out.saved)
        assertEquals("AM", gate.ui.value!!.rows.single().leaveSlot)
    }

    /** To PM: only the rejected PM leave is there, so nothing is asked. */
    @Test fun aNamedSlotWithNoLeaveSavesAtOnce() = runTest {
        val gate = BookingLeaveGate()
        val out = runGate(gate, Canned(), labour, saveSlot("PM"))
        assertEquals(1, out.saved)
        assertNull(gate.ui.value)
    }

    /** Only the times changed (no `timeSlot` in `next`): still checked, with the slot the booking will have. */
    @Test fun aTimesOnlyChangeIsChecked() = runTest {
        fun timesOnly(start: String, end: String) = save(start, end).let {
            it.copy(next = JsonObject(it.next.filterKeys { key -> key != "timeSlot" }))
        }
        val gate = BookingLeaveGate()
        assertEquals(0, runGate(gate, Canned(), labour, timesOnly("08:00", "11:00")).saved)
        assertEquals("op-1|$DAY|annual_leave", gate.ui.value!!.rows.single().id)
        val clear = BookingLeaveGate()
        assertEquals(1, runGate(clear, Canned(), labour, timesOnly("12:00", "15:00")).saved)
    }

    @Test fun noLeaveLoadedSavesNothing() = runTest {
        val out = runGate(BookingLeaveGate(), Canned(), labour, save("08:00", "11:00"), people = null)
        assertEquals(0, out.saved)
        assertEquals(1, out.rulesUnavailable)
    }

    // MARK: - The question (iOS BookingConflictSheet)

    private suspend fun asked(): Pair<BookingLeaveGate, Outcome> {
        val gate = BookingLeaveGate()
        val out = runGate(gate, Canned(), labour, save("08:00", "11:00"))
        return gate to out
    }

    @Test fun tickingTheRowAndBookingSavesOnce() = runTest {
        val (gate, out) = asked()
        val ui = gate.ui.value!!
        gate.book(ui.id)
        assertEquals("Book is disabled until the row is answered", 0, out.saved)
        gate.decide(ui.id, ui.rows.single().id, LeaveDecision.CONFIRM)
        assertTrue(gate.ui.value!!.canBook)
        gate.book(ui.id)
        gate.book(ui.id)
        assertEquals(1, out.saved)
        assertNull(gate.ui.value)
    }

    @Test fun droppingTheDaySavesNothing() = runTest {
        val (gate, out) = asked()
        val ui = gate.ui.value!!
        gate.decide(ui.id, ui.rows.single().id, LeaveDecision.DROP)
        assertTrue(gate.ui.value!!.canBook)
        gate.book(ui.id)
        assertEquals(0, out.saved)
        assertNull(gate.ui.value)
    }

    @Test fun cancelSavesNothing() = runTest {
        val (gate, out) = asked()
        val ui = gate.ui.value!!
        gate.decide(ui.id, ui.rows.single().id, LeaveDecision.CONFIRM)
        gate.cancel(ui.id)
        gate.book(ui.id)
        assertEquals(0, out.saved)
        assertNull(gate.ui.value)
    }

    @Test fun aChoiceCanBeChangedBeforeBooking() = runTest {
        val (gate, out) = asked()
        val ui = gate.ui.value!!
        val row = ui.rows.single().id
        gate.decide(ui.id, row, LeaveDecision.DROP)
        gate.decide(ui.id, row, LeaveDecision.CONFIRM)
        gate.book(ui.id)
        assertEquals(1, out.saved)
    }

    @Test fun anAnswerToAnEarlierQuestionDoesNothing() = runTest {
        val (gate, out) = asked()
        val first = gate.ui.value!!
        gate.cancel(first.id)
        runGate(gate, Canned(), labour, save("08:00", "11:00"))
        val second = gate.ui.value!!
        gate.decide(first.id, first.rows.single().id, LeaveDecision.CONFIRM)
        assertEquals(emptyMap<String, LeaveDecision>(), gate.ui.value!!.decisions)
        gate.book(first.id)
        assertEquals(0, out.saved)
        assertEquals(second, gate.ui.value)
    }

    // MARK: - One save at a time (the editor is closed while the check runs)

    /**
     * The check suspends on the engine with the editor closed and no question up yet. The gate is busy the whole time,
     * so the hosts' open guards (`openEditor`, `tapTile`: `leaveGate.isOpen`) refuse a second editor until it is done.
     */
    @Test fun aSecondOpenIsRefusedWhileTheCheckIsInFlight() = runTest {
        val engine = Canned(pauseOn = "bookingLeaveConflicts")
        val gate = BookingLeaveGate()
        assertFalse(gate.isOpen)
        gate.hold() // the host, before it launches the check
        assertTrue("busy before the check starts", gate.isOpen)
        var out: Outcome? = null
        launch { out = runGate(gate, engine, labour, save("08:00", "11:00")) }
        runCurrent()
        assertTrue("the check is waiting on the engine", engine.waiting)
        assertNull("no question yet", gate.ui.value)
        assertTrue("a second editor is refused while the check is in flight", gate.isOpen)
        engine.resume.complete(Unit)
        advanceUntilIdle()
        assertTrue("then the question keeps it busy", gate.isOpen)
        val ui = gate.ui.value!!
        gate.decide(ui.id, ui.rows.single().id, LeaveDecision.CONFIRM)
        gate.book(ui.id)
        assertEquals(1, out!!.saved)
        assertFalse(gate.isOpen)
    }

    /** Known issue 1314: the page was closed and opened again before the check had ended. Its question belongs to the visit before. */
    @Test fun aCheckOfAnEarlierVisitAsksNothingInTheNextOne() = runTest {
        val engine = Canned(pauseOn = "bookingLeaveConflicts")
        val gate = BookingLeaveGate()
        gate.hold()
        var out: Outcome? = null
        launch { out = runGate(gate, engine, labour, save("08:00", "11:00")) }
        runCurrent()
        assertTrue("the check is waiting on the engine", engine.waiting)
        gate.closeForNewVisit()
        engine.resume.complete(Unit)
        advanceUntilIdle()
        assertNull("nothing is asked in the new visit", gate.ui.value)
        assertEquals("and nothing is saved unasked", 0 to 0, out!!.let { it.saved to it.rulesUnavailable })
        assertEquals("which is told", 1, out!!.notAsked)
        assertFalse("a booking opens again", gate.isOpen)
        // A save of the new visit is asked about as ever.
        gate.hold()
        runGate(gate, Canned(), labour, save("08:00", "11:00"))
        assertEquals("op-1|$DAY|annual_leave", gate.ui.value!!.rows.single().id)
    }

    /** Known issue 1341: the page closed before the check had ended. Nobody is there to answer, so nothing is saved, and that is told. */
    @Test fun aPageThatIsLeftIsAskedNothingAndIsToldThatNothingWasSaved() = runTest {
        val gate = BookingLeaveGate()
        val clash = runGate(gate, Canned(), labour, save("08:00", "11:00"), mayAsk = false)
        assertNull(gate.ui.value)
        assertEquals(Triple(0, 0, 1), Triple(clash.saved, clash.rulesUnavailable, clash.notAsked))
        assertFalse(gate.isOpen)
        val clear = runGate(gate, Canned(), labour, save("12:00", "15:00"), mayAsk = false)
        assertEquals("nothing to ask: saved all the same", Triple(1, 0, 0), Triple(clear.saved, clear.rulesUnavailable, clear.notAsked))
    }

    /** With nothing to ask, the gate is free again once the check is done (and if the host's launch never ran). */
    @Test fun theGateIsFreeAfterAClearCheck() = runTest {
        val gate = BookingLeaveGate()
        gate.hold()
        assertEquals(1, runGate(gate, Canned(), labour, save("12:00", "15:00")).saved)
        assertFalse(gate.isOpen)
        gate.hold()
        gate.release()
        assertFalse(gate.isOpen)
    }

    @Test fun oneQuestionAtATime() {
        val gate = BookingLeaveGate()
        val row = LeaveClashRow("a|$DAY|annual_leave", "A", "Wed 9 Dec", "Annual leave booked", "AM", false)
        assertTrue(gate.ask("h", listOf(row), "Already booked") {})
        assertTrue(gate.isOpen)
        assertFalse(gate.ask("h", listOf(row), "Already booked") {})
    }

    /** A page closed by a notification with "Check these days" up: the next visit starts without it, and nothing is saved. */
    @Test fun aQuestionLeftUpGoesWithItsVisit() {
        val gate = BookingLeaveGate()
        val row = LeaveClashRow("a|$DAY|annual_leave", "A", "Wed 9 Dec", "Annual leave booked", "AM", false)
        var saved = 0
        gate.ask("h", listOf(row), "Already booked") { saved++ }
        val left = gate.ui.value!!.id
        gate.decide(left, row.id, LeaveDecision.CONFIRM)
        gate.closeForNewVisit()
        assertNull(gate.ui.value)
        assertFalse("a booking opens again", gate.isOpen)
        gate.book(left)
        assertEquals(0, saved)
        // None up: nothing happens.
        gate.closeForNewVisit()
        assertFalse(gate.isOpen)
    }

    @Test fun resolvedNeedsEveryRow() {
        val a = LeaveClashRow("a", "A", "d", "l", "AM", false)
        val b = LeaveClashRow("b", "B", "d", "l", "PM", true)
        assertFalse(BookingLeaveGate.resolved(listOf(a, b), mapOf("a" to LeaveDecision.CONFIRM)))
        assertTrue(BookingLeaveGate.resolved(listOf(a, b), mapOf("a" to LeaveDecision.CONFIRM, "b" to LeaveDecision.DROP)))
        assertTrue(BookingLeaveGate.dropsAny(listOf(a, b), mapOf("a" to LeaveDecision.CONFIRM, "b" to LeaveDecision.DROP)))
        assertFalse(BookingLeaveGate.dropsAny(listOf(a, b), mapOf("a" to LeaveDecision.CONFIRM, "b" to LeaveDecision.CONFIRM)))
    }

    private companion object {
        const val DAY = "2026-12-09"
        const val ZONE = "Europe/London"
    }
}
