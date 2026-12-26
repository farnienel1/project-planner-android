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
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingLeaveCheck
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.OvertimeRateChoice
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
    private inner class Canned(private val silent: Set<String> = emptySet(), private val pauseOn: String? = null) : RulebookEngine {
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

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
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

    /** A save of custom hours [start]–[end] (what the editor hands over: only the changed fields, and the summary after). */
    private fun save(start: String, end: String) = BookingEditRequest.Save(
        next = JsonObject(mapOf(
            "timeSlot" to JsonPrimitive("CUSTOM_HOURS"),
            "workStartTime" to JsonPrimitive(start),
            "workEndTime" to JsonPrimitive(end),
        )),
        rate = null,
        summary = SyncSummaryBooking(dayKey = DAY, place = "J100 High St", startTime = start, endTime = end, timeSlot = "CUSTOM_HOURS"),
    )

    /** A save to the named slot [slot]: the editor clears the times (`null`), the summary has none. */
    private fun saveSlot(slot: String) = BookingEditRequest.Save(
        next = JsonObject(mapOf("timeSlot" to JsonPrimitive(slot), "workStartTime" to JsonNull, "workEndTime" to JsonNull)),
        rate = null,
        summary = SyncSummaryBooking(dayKey = DAY, place = "J100 High St", startTime = null, endTime = null, timeSlot = slot),
    )

    private class Outcome {
        var saved = 0
        var rulesUnavailable = 0
    }

    private suspend fun runGate(gate: BookingLeaveGate, engine: RulebookEngine, target: BookingEditTarget, request: BookingEditRequest.Save, people: LeavePeople? = this.people): Outcome {
        val out = Outcome()
        gate.runSingle(BookingLeaveCheck(engine), target, request, people, ZONE, rulesUnavailable = { out.rulesUnavailable++ }) { out.saved++ }
        return out
    }

    // MARK: - When the gate runs

    @Test fun aSaveThatDoesNotChangeTheSlotOrTimesIsNotChecked() = runTest {
        val engine = Canned()
        val gate = BookingLeaveGate()
        val breakOnly = BookingEditRequest.Save(
            JsonObject(mapOf("isBreakRemoved" to JsonPrimitive(true))),
            null,
            SyncSummaryBooking(dayKey = DAY, place = "", startTime = null, endTime = null, timeSlot = "FULL DAY"),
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
        val times = JsonObject(mapOf("workStartTime" to JsonPrimitive("08:00")))
        val slot = JsonObject(mapOf("timeSlot" to JsonPrimitive("FULL DAY")))
        val breakOnly = JsonObject(mapOf("isBreakRemoved" to JsonPrimitive(false)))
        val firm = target(BookingCollection.SUBCONTRACTOR, "s-1", "managerDoc", "Acme")
        assertTrue(BookingEditRouting.leaveGateRuns(labour, changed(times)))
        assertTrue(BookingEditRouting.leaveGateRuns(manager, changed(slot)))
        assertFalse(BookingEditRouting.leaveGateRuns(labour, changed(breakOnly)))
        assertFalse(BookingEditRouting.leaveGateRuns(firm, changed(times)))
    }

    private fun changed(next: JsonObject, rate: OvertimeRateChoice? = null) =
        BookingEditRequest.Save(next, rate, SyncSummaryBooking(dayKey = DAY, place = "", startTime = null, endTime = null, timeSlot = "FULL DAY"))

    /**
     * My Schedule has no slot chips: a Full day kept as it is still asks about leave when the break or the rate changes
     * (iOS `ScheduleBookingEditSave.asksAboutLeave`, `slotsOnWheels: true`); nothing changed, or custom hours kept, asks nothing.
     */
    @Test fun myScheduleAsksAboutLeaveForAnyChangeToANamedSlot() {
        val breakOnly = JsonObject(mapOf("isBreakRemoved" to JsonPrimitive(true)))
        fun onMySchedule(slot: String, rate: Double? = null) = labour.copy(
            booking = EditableBooking(
                BookingCollection.LABOUR, "b-1",
                JsonObject(buildMap {
                    put("timeSlot", JsonPrimitive(slot))
                    rate?.let { put("otMultiplierOverride", JsonPrimitive(it)) }
                }),
            ),
            options = BookingEditOptions(showsSlotChips = false),
        )
        val nothing = JsonObject(emptyMap())
        assertTrue(BookingEditRouting.leaveGateRuns(onMySchedule("FULL DAY"), changed(breakOnly)))
        assertTrue(BookingEditRouting.leaveGateRuns(onMySchedule("FULL DAY"), changed(nothing, OvertimeRateChoice(2.0))))
        assertTrue(BookingEditRouting.leaveGateRuns(onMySchedule("AM", rate = 2.0), changed(nothing, OvertimeRateChoice(null))))
        assertFalse(BookingEditRouting.leaveGateRuns(onMySchedule("FULL DAY", rate = 2.0), changed(nothing, OvertimeRateChoice(2.0))))
        assertFalse(BookingEditRouting.leaveGateRuns(onMySchedule("FULL DAY"), changed(nothing)))
        assertFalse(BookingEditRouting.leaveGateRuns(onMySchedule("CUSTOM_HOURS"), changed(breakOnly)))
        // With the chips (Daily Overview, the job grid) the slot is kept in words: the break alone asks nothing.
        assertFalse(BookingEditRouting.leaveGateRuns(onMySchedule("FULL DAY").copy(options = BookingEditOptions()), changed(breakOnly)))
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
        assertFalse("a booking opens again", gate.isOpen)
        // A save of the new visit is asked about as ever.
        gate.hold()
        runGate(gate, Canned(), labour, save("08:00", "11:00"))
        assertEquals("op-1|$DAY|annual_leave", gate.ui.value!!.rows.single().id)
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
