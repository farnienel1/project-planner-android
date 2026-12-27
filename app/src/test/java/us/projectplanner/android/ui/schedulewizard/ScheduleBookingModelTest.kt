package us.projectplanner.android.ui.schedulewizard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BankHoliday
import us.projectplanner.android.data.BankHolidayYears
import us.projectplanner.android.data.BookingRequestResult
import us.projectplanner.android.data.BookingSaveExisting
import us.projectplanner.android.data.BookingSaveInput
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.AskedBooking
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.data.BookingSaveRequest
import us.projectplanner.android.data.BookingSaving
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ScheduleBookingSelection
import us.projectplanner.android.data.ScheduleBookingSnapshot
import us.projectplanner.android.data.ScheduleBookingSource
import us.projectplanner.android.data.ScheduleBookingState
import us.projectplanner.android.data.ScheduleDayHours
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.ScheduleHoursPrefill
import us.projectplanner.android.data.SavedHere
import us.projectplanner.android.data.SchedulablePerson
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.BookingSavePlanRow
import us.projectplanner.android.rulebook.DroppedBookingDay
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.MultiPersonBookingBlock
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.ui.booking.CLASH_ROW_ANSWERS
import us.projectplanner.android.ui.booking.ClashPlans
import us.projectplanner.android.ui.booking.EditorMessage
import us.projectplanner.android.ui.dates.OrganizationCalendar
import us.projectplanner.android.ui.schedule.LateRulebook

/**
 * The Schedule booking wizard without Android (S5; iOS `ScheduleOperativeView` / `SelectOperativesView`): picking days
 * and people, the input the save plan is asked about, Confirm's gate, and what each save outcome does. The rulebook's
 * answers are the packed script's own ([SCHEDULE_WIZARD_ANSWERS], generated with node from rulebook 1.124.0); the
 * save plan and the save are a scripted [BookingSaving] (BookingSaverTest covers them against the rulebook).
 */
@OptIn(ExperimentalCoroutinesApi::class)
open class ScheduleBookingModelTest {
    /** The rulebook: the packed script's recorded answers (a missing call answers nothing, as a broken engine would). */
    protected open fun engine(): RulebookEngine = Canned(SCHEDULE_WIZARD_ANSWERS + SCHEDULE_WIZARD_HOURS_ANSWERS)

    protected class Canned(answers: Map<String, String>) : RulebookEngine {
        private val parsed = answers.mapValues { Json.parseToJsonElement(it.value) }
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun answer(key: String): RuleAnswer = parsed[key]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(key).also { missed += key }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = answer("$function $args")
        override suspend fun batch(calls: List<RuleCall>) = calls.map { answer((if (it.constant) "#" else "") + "${it.function} ${it.args}") }
    }

    private val session = Session("u1", "sam@x.test", "o1", "Acme", ZONE, "admin", obj("id" to "u1", "firstName" to "Sam"), obj())
    private val ann = SchedulablePerson("ann@x.test", "OP-1", listOf("OP-1", "U-1"), "Ann Ay", "ann@x.test", "Operative", "Joiner", onJob = true)
    private val max = SchedulablePerson("max@x.test", "U-2", listOf("U-2"), "Max Mo", "max@x.test", "Manager", null, onJob = false)

    private fun snapshot() = ScheduleBookingSnapshot(
        job = obj("id" to "job-1", "jobNumber" to "C1", "siteName" to "One"),
        jobCollection = "projects",
        todayKey = TODAY,
        now = 0L,
        organization = obj(),
        users = emptyList(),
        operatives = emptyList(),
        managers = emptyList(),
        jobs = listOf(obj("id" to "job-2", "jobNumber" to "C2", "siteName" to "Two")),
        labour = Live.Rows(emptyList(), fromCache = false, failedSources = 0),
        schedule = Live.Rows(emptyList(), fromCache = false, failedSources = 0),
        leave = emptyList(),
        storedUsers = emptyList(),
        storedOperatives = emptyList(),
        viewer = null,
        bankHolidays = BankHolidayYears(loaded = mapOf(2026 to listOf(BankHoliday("2026-12-25", "Christmas Day"), BankHoliday("2026-12-28", "Boxing Day")), 2027 to emptyList())),
        people = listOf(ann, max),
        fromCache = false,
        failedSources = 0,
    )

    /**
     * The wizard's reads: the snapshot, 8 paid hours a day 07:30–16:30 for Full day and 9.25 for any custom hours (at their
     * own times), the organisation's default working hours (`parsePayrollPolicy(null)`) on every day, and the plan's
     * input built as the app builds it.
     */
    private inner class Source : ScheduleBookingSource {
        val state = MutableStateFlow<ScheduleBookingState>(ScheduleBookingState.Ready(snapshot()))
        val inputs = mutableListOf<Pair<ScheduleBookingSelection, Map<String, BookingConflictAnswer>>>()
        var existing: List<BookingSaveExisting> = emptyList()
        /** The bookings stored in a snapshot; [existing] in all of them unless a test tells them apart. */
        var storedIn: (ScheduleBookingSnapshot) -> List<BookingSaveExisting> = { existing }
        var answers = true
        /** Whether the bookings reach the days: true, ready; false, still downloading; null, no answer. */
        var coverage: Boolean? = true
        val coverageAsked = mutableListOf<List<String>>()
        /** The weekday prefill's start, scripted (07:30 unless a test gives one the wheels cannot hold). */
        var weekdayStart = "07:30"
        var weekdayEnd = "16:00"
        override fun state(): Flow<ScheduleBookingState> = state
        val priced = mutableListOf<ScheduleHoursChoice>()
        override suspend fun hours(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>, choice: ScheduleHoursChoice): List<ScheduleDayHours> {
            priced += choice
            return dayKeys.map {
                if (choice.start == null) ScheduleDayHours(it, 8.0, "8 hours", "07:30", "16:30", "30m unpaid break")
                else ScheduleDayHours(it, 9.25, "9.25 hours", choice.start, choice.end, null)
            }
        }
        override suspend fun settings(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Map<String, JsonObject> =
            dayKeys.associateWith { JsonObject(mapOf("payrollPolicy" to policy, "payrollPolicyState" to if (noStoredState) JsonNull else policy)) }

        /** The working hours on every day ([POLICY] unless a test stores others). */
        var policy: JsonObject = POLICY

        /** The organisation has no working-hours state stored (`dailyOverviewSettings` answers `payrollPolicyState: null`). */
        var noStoredState = false
        override suspend fun weekendNotes(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>) = emptyList<String>()
        /** `customHoursPrefillForDays`, scripted: the test's Saturday is the only weekend day (its window 07:30–13:00). */
        override suspend fun prefill(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Answered<ScheduleHoursPrefill>? = Answered(
            when {
                dayKeys.isEmpty() -> null
                dayKeys.all { it == SATURDAY } -> ScheduleHoursPrefill("weekend", "07:30", "13:00")
                dayKeys.none { it == SATURDAY } -> ScheduleHoursPrefill("weekday", weekdayStart, weekdayEnd)
                else -> ScheduleHoursPrefill("none", "07:30", "16:00")
            },
        )
        /** The page takes a while to be worked out: when set, it waits for this. */
        var slow: CompletableDeferred<Unit>? = null
        override suspend fun covered(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Boolean? {
            coverageAsked += dayKeys
            slow?.await()
            return coverage
        }
        /** The plan takes a while to be asked for: when set, it waits for this. */
        var planHeld: CompletableDeferred<Unit>? = null
        override suspend fun input(snapshot: ScheduleBookingSnapshot, session: Session, selection: ScheduleBookingSelection, decisions: Map<String, BookingConflictAnswer>, saver: BookingSaving): BookingSaveInput? {
            inputs += selection to decisions
            planHeld?.await()
            if (!answers) return null
            return BookingSaveInput(
                requests = selection.people.flatMap { p ->
                    selection.dayKeys.map { day ->
                        val hours = selection.hoursFor(p.key, day)
                        BookingSaveRequest(
                            ScheduleBookingModel.requestId(p.key, day), "bookings", p.personId, p.personIds, p.name, day, hours.timeSlot,
                            workStartTime = hours.start, workEndTime = hours.end, isBreakRemoved = hours.breakRemoved,
                            locationId = "job-1", otMultiplierOverride = hours.rate, jobCollection = "projects",
                        )
                    }
                },
                existing = storedIn(snapshot),
                decisions = decisions,
                booker = session.user,
            )
        }
    }

    /** The save plan and the save, scripted: [plan] answers each input, [report] each save. */
    /** A list of stored bookings that has heard of [ids]. */
    private fun heard(vararg ids: String) =
        Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = ids.map { StoredDocument(it, JsonObject(emptyMap())) })

    private class Saver(var plan: (BookingSaveInput) -> BookingSavePlan?, var report: (BookingSaveInput) -> BookingSaveReport) : BookingSaving {
        val saved = mutableListOf<BookingSaveInput>()
        /** A slow connection: when set, a save waits for it. */
        var hold: CompletableDeferred<Unit>? = null
        /** What the save before has just kept, as the next one is told it. */
        var kept = emptySet<String>()
        private val oneSave = Mutex()
        override suspend fun waitForEarlierSaves(session: Session) = oneSave.withLock { kept }
        override suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String?) = plan(input)
        override suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String): Answered<BookingSaveExisting>? = null
        override suspend fun save(session: Session, read: suspend (kept: Set<String>) -> BookingSaveInput?): BookingSaveReport = oneSave.withLock {
            val input = read(kept) ?: return@withLock BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
            hold?.await()
            saved += input
            report(input)
        }
    }

    private fun plan(input: BookingSaveInput, rows: List<BookingSavePlanRow> = emptyList(), blocks: List<MultiPersonBookingBlock> = emptyList(), dropped: List<DroppedBookingDay> = emptyList()) = BookingSavePlan(
        canBook = rows.all { it.resolved } && blocks.isEmpty(),
        rows = rows,
        unresolvedRequestIds = rows.filter { !it.resolved }.map { it.requestId },
        blocks = blocks,
        create = emptyList(),
        skipSame = emptyList(),
        droppedDays = dropped,
        replace = emptyList(),
        bookedBy = "Sam",
        bookingGroupId = null,
        everyClashingDayDropped = false,
    )

    /** Ann's clash on [day] with B-9 (C2 Two, 08:00–12:00), decided as [input]'s decisions say. */
    private fun clash(input: BookingSaveInput, day: String): BookingSavePlanRow {
        val id = ScheduleBookingModel.requestId(ann.key, day)
        val decision = input.decisions[id]?.value
        return BookingSavePlanRow(id, "OP-1", day, listOf("B-9"), emptyList(), replaceOffered = true, replaceRefs = emptyList(), decision = decision, resolved = decision != null)
    }

    private val b9 = BookingSaveExisting("B-9", "bookings", "OP-1", MONDAY, "CUSTOM_HOURS", "08:00", "12:00", locationId = "job-2", mayDelete = true)

    private class Harness(val model: ScheduleBookingModel, val closed: MutableList<List<String>>)

    private fun CoroutineScope.harness(source: Source, saver: Saver, online: Boolean = true, engine: RulebookEngine = engine(), calendarRules: RulebookEngine = engine(), asked: Flow<Unit>? = null, pageOpen: () -> Boolean = { true }, refusedAfterLeaving: (LateReason) -> Unit = {}): Harness {
        val closed = mutableListOf<List<String>>()
        val model = ScheduleBookingModel(
            engine = engine,
            source = source,
            saver = saver,
            session = session,
            calendar = OrganizationCalendar(calendarRules, ZONE) { "2026-12-14T10:00:00Z" },
            online = MutableStateFlow(online),
            scope = this,
            asked = asked,
            refusedAfterLeaving = refusedAfterLeaving,
            pageOpen = pageOpen,
            onClose = { closed += it },
        )
        model.start()
        return Harness(model, closed)
    }

    /** A button of a row on Select people, or on the page once that has closed, as each passes it: with the bookings the row shows. */
    private fun ScheduleBookingModel.decide(requestId: String, value: String) {
        val rows = picker.value?.rows?.flatMap { it.rows } ?: (ui.value as ScheduleBookingUi.Ready).people.flatMap { it.rows }
        decide(requestId, BookingConflictAnswer(value, rows.first { it.requestId == requestId }.clashBookingIds))
    }

    private suspend fun ScheduleBookingModel.ready(): ScheduleBookingUi.Ready = ui.first { it is ScheduleBookingUi.Ready } as ScheduleBookingUi.Ready

    private fun noClash() = Saver(plan = { plan(it) }, report = { BookingSaveReport(CONFIRMED) })

    // MARK: - Selection and days

    @Test
    fun startsOnTodaysMonthWithTheRulebooksChipsAndNothingChosen() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        val ui = h.model.ready()
        assertEquals("December 2026", ui.month?.title)
        assertEquals(listOf("Today", "Next 3 working days", "Next 5 working days"), ui.quickOptions.map { it.label })
        assertEquals(emptyList<String>(), ui.selectedDays)
        assertEquals(ConfirmBlocked.NO_DATES, ui.blocked)
        // Weekdays offer Full day and Custom (`allowedTimeSlotsOnDay`). With no day chosen `canBookStandardDayWindow`
        // answers false, so Full day is off until a day is tapped. Custom is always on: it opens the Hours sheet (iOS `isEnabled: true`).
        assertEquals(listOf(WizardSlotUi("FULL DAY", false), WizardSlotUi("CUSTOM", true)), ui.slots)
    }

    /** The job's address stands on top as its own page shows it (`tidyUkPostcodesInText`, iOS `displaySiteAddress`), never as stored; a blank one is left out. */
    @Test
    fun theJobsAddressHasItsPostcodeTidied() = runTest(UnconfinedTestDispatcher()) {
        val rules = SCHEDULE_WIZARD_ANSWERS + SCHEDULE_WIZARD_HOURS_ANSWERS
        // The answer JobEditRulesTest gets from the packed script.
        val tidy = """tidyUkPostcodesInText ["1 High St, London sw1× 9hr"]""" to """"1 High St, London SW1X 9HR""""
        suspend fun shown(address: String, answers: Map<String, String>): ScheduleBookingUi {
            val source = Source().apply { state.value = snapshot().let { ScheduleBookingState.Ready(it.copy(job = JsonObject(it.job + ("siteAddress" to JsonPrimitive(address))))) } }
            return backgroundScope.harness(source, noClash(), engine = Canned(answers)).model.ui.first { it != ScheduleBookingUi.Loading }
        }
        assertEquals("1 High St, London SW1X 9HR", (shown("1 High St, London sw1× 9hr", rules + tidy) as ScheduleBookingUi.Ready).address)
        assertNull((shown(" ", rules) as ScheduleBookingUi.Ready).address)
        assertEquals("no answer", ScheduleBookingUi.RulesUnavailable, shown("1 High St, London sw1× 9hr", rules))
    }

    /** RULEBOOK §21 `bookableJobs`, as web's form: a job made inactive takes no new booking, whatever is chosen. */
    @Test
    fun aJobThatMayNotBeBookedIsNotConfirmed() = runTest(UnconfinedTestDispatcher()) {
        for (bookable in listOf(false, true, null)) {
            val saver = noClash()
            val h = backgroundScope.harness(Source().apply { state.value = ScheduleBookingState.Ready(snapshot().copy(bookable = bookable)) }, saver)
            choose(h, listOf(MONDAY), listOf(ann))
            assertEquals("bookable $bookable", if (bookable == false) ConfirmBlocked.NOT_BOOKABLE else null, h.model.ready().blocked)
            h.model.confirm()
            advanceUntilIdle()
            assertEquals("bookable $bookable", if (bookable == false) 0 else 1, saver.saved.size)
        }
    }

    @Test
    fun withNoWorkingHoursStoredFullDayIsOnUnderTheOrganisationsPolicy() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { noStoredState = true }
        val h = backgroundScope.harness(source, noClash())
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        // `canBookStandardDayWindow` reads the day's `payrollPolicy` when no state is stored (iOS `payrollPolicy(for:)`).
        assertEquals(listOf(WizardSlotUi("FULL DAY", true), WizardSlotUi("CUSTOM", true)), h.model.ready().slots)
    }

    /**
     * Full day chosen on days `canBookStandardDayWindow` refuses (here a working day stored as finishing before it
     * starts; a weekday with a Saturday cannot be chosen at all, `bookingDaysMixWeekdayAndWeekend`): the segment is off
     * and the hours count as not chosen, so Confirm books nothing (P195).
     */
    @Test
    fun fullDayTheRulebookRefusesIsNotBooked() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { policy = JsonObject(POLICY + ("standardDayEnd" to JsonPrimitive("07:00"))) }
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann))
        val ui = h.model.ready()
        assertEquals(WizardSlot.FULL_DAY, ui.slot)
        assertEquals(WizardSlotUi("FULL DAY", false), ui.slots.first())
        assertEquals(ConfirmBlocked.NO_HOURS, ui.blocked)
        h.model.confirm()
        advanceUntilIdle()
        assertTrue(saver.saved.isEmpty())
    }

    /** On a slow connection: Back while "Booking...", then "Book people" again. The new visit ends the old one's scope (`PageVisit`). */
    @Test
    fun aSaveOnItsWayIsFinishedAndLeavesThePageOpenedSinceAlone() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash().apply { hold = CompletableDeferred() }
        val visit = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val h = visit.harness(Source(), saver)
        choose(h, listOf(MONDAY), listOf(ann))
        assertNull(h.model.ready().blocked)
        h.model.confirm()
        advanceUntilIdle()
        visit.cancel()
        saver.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("the booking is made", 1, saver.saved.size)
        assertNull("nothing is said to the page opened since", h.model.confirmed.value)
        assertTrue(h.closed.isEmpty())
    }

    /** One visit of the page: [cancel] it as opening the page again does (`PageVisit`). */
    private fun CoroutineScope.visit() = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))

    /** Confirm, Back while "Booking...", the page opened again and the same days confirmed: they are booked once. */
    @Test
    fun aConfirmWhileTheSaveBeforeItIsStillWritingPlansOnWhatItWrote() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        // The page's list hears of the first save's days only once that save has ended (`now` 1).
        source.storedIn = { snap ->
            if (snap.now == 0L) emptyList()
            else listOf(MONDAY, TUESDAY).map { BookingSaveExisting("B-$it", "bookings", "OP-1", it, "FULL DAY", null, null, locationId = "job-1", mayDelete = true) }
        }
        val saver = noClash().apply { hold = CompletableDeferred() }
        saver.report = {
            saver.kept = setOf("B-$MONDAY", "B-$TUESDAY")
            BookingSaveReport(CONFIRMED)
        }
        val left = backgroundScope.visit()
        val first = left.harness(source, saver)
        choose(first, listOf(MONDAY, TUESDAY), listOf(ann))
        assertNull(first.model.ready().blocked)
        first.model.confirm()
        advanceUntilIdle()
        left.cancel()
        val second = backgroundScope.harness(source, saver)
        choose(second, listOf(MONDAY, TUESDAY), listOf(ann))
        assertNull(second.model.ready().blocked)
        second.model.confirm()
        advanceUntilIdle()
        assertTrue("both wait for the server", saver.saved.isEmpty())
        saver.hold!!.complete(Unit)
        advanceTimeBy(300)
        assertEquals("the first has ended, and the second waits for its list", 1, saver.saved.size)
        source.state.value = ScheduleBookingState.Ready(snapshot().copy(now = 1L, labour = heard("B-$MONDAY"), schedule = heard("B-$TUESDAY")))
        runCurrent()
        assertEquals(2, saver.saved.size)
        // What each save writes: the days asked for that its plan does not find stored already.
        val written = saver.saved.flatMap { input -> input.requests.map { it.dayKey } - input.existing.map { it.dayKey }.toSet() }
        assertEquals("no day is booked twice", listOf(MONDAY, TUESDAY), written)
    }

    /** Left while it was still waiting its turn: its bookings are no longer kept up to date, so nothing is saved, and it is said. */
    @Test
    fun aConfirmLeftWhileItWaitsForTheSaveBeforeItSavesNothingAndSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val refusals = mutableListOf<LateReason>()
        val saver = noClash().apply { hold = CompletableDeferred() }
        val first = backgroundScope.harness(Source(), saver)
        choose(first, listOf(MONDAY), listOf(ann))
        first.model.ready()
        first.model.confirm()
        val left = backgroundScope.visit()
        val second = left.harness(Source(), saver, refusedAfterLeaving = { refusals += it })
        choose(second, listOf(MONDAY), listOf(ann))
        second.model.ready()
        second.model.confirm()
        advanceUntilIdle()
        left.cancel()
        assertTrue(refusals.isEmpty())
        saver.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("only the first is saved", 1, saver.saved.size)
        assertEquals(listOf<LateReason>(LateReason.Booking), refusals)
    }

    @Test
    fun aSaveRefusedAfterThePageWasLeftIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val refusals = mutableListOf<LateReason>()
        val refused = BookingSaveOutcome.Finished(
            BookingSaveOutcomeText(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "This booking could not be saved.", clearsSelection = false, closesScreen = false),
        )
        for (outcome in listOf(refused, CONFIRMED)) {
            val saver = Saver(plan = { plan(it) }, report = { BookingSaveReport(outcome) }).apply { hold = CompletableDeferred() }
            val left = backgroundScope.visit()
            val h = left.harness(Source(), saver, refusedAfterLeaving = { refusals += it })
            choose(h, listOf(MONDAY), listOf(ann))
            h.model.ready()
            h.model.confirm()
            advanceUntilIdle()
            left.cancel()
            saver.hold!!.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, saver.saved.size)
            assertNull(h.model.alert.value)
        }
        assertEquals("the refusal with its reason, not the booking made", listOf<LateReason>(LateReason.Words("This booking could not be saved.")), refusals)
    }

    /** Back, and the page never opened again: nothing stops its visit, so the page being closed is what counts. */
    @Test
    fun aSaveRefusedOnceItsPageHasClosedIsSaidOverTheAppAndOnlyThen() = runTest(UnconfinedTestDispatcher()) {
        val refused = BookingSaveOutcome.Finished(
            BookingSaveOutcomeText(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "This booking could not be saved.", clearsSelection = false, closesScreen = false),
        )
        for (closes in listOf(true, false)) for (outcome in listOf(refused, CONFIRMED)) {
            val case = "closed $closes, $outcome"
            val refusals = mutableListOf<LateReason>()
            var open = true
            val saver = Saver(plan = { plan(it) }, report = { BookingSaveReport(outcome, notSaved = listOf(AskedBooking("Ann Ay", MONDAY))) }).apply { hold = CompletableDeferred() }
            val h = backgroundScope.harness(Source(), saver, pageOpen = { open }, refusedAfterLeaving = { refusals += it })
            choose(h, listOf(MONDAY), listOf(ann))
            h.model.ready()
            h.model.confirm()
            advanceUntilIdle()
            open = !closes
            saver.hold!!.complete(Unit)
            advanceUntilIdle()
            assertEquals(case, 1, saver.saved.size)
            assertEquals(case, if (closes && outcome == refused) listOf<LateReason>(LateReason.Words("This booking could not be saved.", "Ann Ay, Mon 14 Dec")) else emptyList(), refusals)
            assertEquals("$case: the page says it itself while it is open", !closes && outcome == refused, h.model.alert.value != null)
        }
    }

    /** "Cancel" on the question before a Replace on a signed timesheet: that nothing was saved is said wherever the person is. */
    @Test
    fun aReplaceStoppedAtItsQuestionIsSaidOverTheAppOnceThePageHasClosed() = runTest(UnconfinedTestDispatcher()) {
        for (closes in listOf(true, false)) {
            val told = mutableListOf<LateReason>()
            var open = true
            val saver = Saver(plan = { plan(it) }, report = { BookingSaveReport(notReplaced) }).apply { hold = CompletableDeferred() }
            val h = backgroundScope.harness(Source(), saver, pageOpen = { open }, refusedAfterLeaving = { told += it })
            choose(h, listOf(MONDAY), listOf(ann))
            h.model.ready()
            h.model.confirm()
            advanceUntilIdle()
            open = !closes
            saver.hold!!.complete(Unit)
            advanceUntilIdle()
            assertEquals("closed $closes", if (closes) listOf<LateReason>(LateReason.Words("Not replaced — nothing was saved.")) else emptyList(), told)
            assertEquals("closed $closes: the page says it itself while it is open", !closes, h.model.alert.value != null)
        }
    }

    @Test
    fun aDayTappedIsChosenAndTappedAgainIsTakenOff() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        h.model.ready()
        h.model.toggleDay(MONDAY)
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        var ui = h.model.ready()
        assertEquals(listOf(MONDAY, TUESDAY), ui.selectedDays)
        assertEquals("Mon 14 Dec, Tue 15 Dec", ui.selectedDaysText)
        assertEquals(WizardRange("Mon 14 Dec", "Tue 15 Dec", 2, consecutive = true), ui.range)
        assertEquals(ConfirmBlocked.NO_PEOPLE, ui.blocked)
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals(listOf(TUESDAY), ui.selectedDays)
    }

    @Test
    fun aWeekendDayWithWeekdaysIsRefusedInTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        h.model.ready()
        h.model.toggleDay(MONDAY)
        h.model.toggleDay(SATURDAY)
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), h.model.ready().selectedDays)
        val alert = h.model.alert.value as ScheduleAlert.DateSelection
        assertEquals("Weekends cannot be booked alongside Weekdays. Make your weekday booking first then weekend separately.", alert.message)
    }

    @Test
    fun theFiveWorkingDaysChipSkipsTheRegionsBankHolidays() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        source.state.value = ScheduleBookingState.Ready(snapshot().copy(todayKey = "2026-12-24"))
        val h = backgroundScope.harness(source, noClash())
        val ui = h.model.ready()
        h.model.quickSelect(ui.quickOptions.first { it.days == 5 })
        advanceUntilIdle()
        val after = h.model.ready()
        assertEquals(listOf("2026-12-24", "2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01"), after.selectedDays)
        assertEquals(5, after.quickActive)
        assertEquals(WizardRange("Thu 24 Dec", "Fri 1 Jan", 5, consecutive = false), after.range)
    }

    @Test
    fun theChipsWaitForTheBankHolidaysTheySkip() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        source.state.value = ScheduleBookingState.Ready(snapshot().copy(holidayStatus = HolidayStatus.Loading))
        val h = backgroundScope.harness(source, noClash())
        var ui = h.model.ready()
        assertEquals(QuickChips.LOADING, ui.quickChips)
        h.model.quickSelect(ui.quickOptions.first { it.days == 3 })
        advanceUntilIdle()
        assertEquals(emptyList<String>(), h.model.ready().selectedDays)
        source.state.value = ScheduleBookingState.Ready(snapshot().copy(holidayStatus = HolidayStatus.Missing))
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals(QuickChips.MISSING, ui.quickChips)
        h.model.quickSelect(ui.quickOptions.first { it.days == 3 })
        advanceUntilIdle()
        assertEquals(emptyList<String>(), h.model.ready().selectedDays)
        source.state.value = ScheduleBookingState.Ready(snapshot())
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals(QuickChips.READY, ui.quickChips)
        h.model.quickSelect(ui.quickOptions.first { it.days == 1 })
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), h.model.ready().selectedDays)
    }

    @Test
    fun aSaturdayAloneTakesCustomHoursAtTheRulebooksWeekendTimesAndIsBooked() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        h.model.ready()
        h.model.toggleDay(SATURDAY)
        advanceUntilIdle()
        var ui = h.model.ready()
        // The rulebook offers Custom only at weekends (`allowedTimeSlotsOnDay`); the hours reset to the weekend's
        // custom hours (`customHoursPrefillForDays`: the Saturday window), as iOS `applyCustomHoursPrefillOnKindChange`.
        assertEquals(listOf(WizardSlotUi("CUSTOM", true)), ui.slots)
        assertEquals(WizardSlot.CUSTOM, ui.slot)
        assertEquals("07:30" to "13:00", ui.customTimes)
        assertEquals("07:30", ui.firstDay?.start)
        assertEquals("13:00", ui.firstDay?.end)
        choose(h, emptyList(), listOf(ann))
        ui = h.model.ready()
        assertNull(ui.blocked)
        h.model.confirm()
        advanceUntilIdle()
        val request = saver.saved.single().requests.single()
        // Stored as the rulebook's custom hours word (`BOOKING_TIME_SLOTS`, `namedSlotKind` "CUSTOM") with its times.
        assertEquals("CUSTOM_HOURS", request.timeSlot)
        assertEquals("07:30", request.workStartTime)
        assertEquals("13:00", request.workEndTime)
        assertFalse(request.isBreakRemoved)
        assertNull(request.otMultiplierOverride)
    }

    @Test
    fun aWeekdayAfterAnUntickedSaturdayGoesBackToFullDayAsTheIphoneDoes() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val h = backgroundScope.harness(source, noClash())
        h.model.ready()
        h.model.toggleDay(SATURDAY)
        advanceUntilIdle()
        assertEquals(WizardSlot.CUSTOM, h.model.ready().slot)
        // Untick the Saturday: the slot stays until other days are chosen (iOS resets only on a new kind of days).
        h.model.toggleDay(SATURDAY)
        advanceUntilIdle()
        // A Monday: the days are weekday-only now, so the slot resets to Full day (iOS `applyCustomHoursPrefillOnKindChange`).
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        val ui = h.model.ready()
        assertEquals(WizardSlot.FULL_DAY, ui.slot)
        assertEquals(ConfirmBlocked.NO_PEOPLE, ui.blocked)
        // Another weekday keeps the slot the person has.
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        assertEquals(WizardSlot.FULL_DAY, h.model.ready().slot)
    }

    /** Known issue #1410: Select people said "No matching people" of a list this phone never read. */
    @Test
    fun peopleThatWereNotReadAreToldToSelectPeople() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        source.state.value = ScheduleBookingState.Ready(snapshot().copy(people = emptyList(), peopleUnread = NotRead.WAITING))
        val h = backgroundScope.harness(source, noClash())
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        advanceUntilIdle()
        assertEquals(NotRead.WAITING, h.model.picker.value!!.unread)
    }

    @Test
    fun confirmWaitsWhileTheBookingsAreStillDownloadingBackToTheDays() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann))
        assertNull(h.model.ready().blocked)
        val asked = source.inputs.size
        source.coverage = false
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        var ui = h.model.ready()
        assertEquals(ConfirmBlocked.LOADING, ui.blocked)
        assertEquals(listOf(MONDAY, TUESDAY), source.coverageAsked.last())
        // No plan on bookings that do not reach the days.
        assertEquals(asked, source.inputs.size)
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(emptyList<BookingSaveInput>(), saver.saved)
        // Select people waits too: Save stays off while loading.
        h.model.openPicker()
        advanceUntilIdle()
        assertTrue(h.model.picker.value!!.loading)
        assertFalse(h.model.picker.value!!.canSave)
        h.model.closePicker()
        // No answer for where the download starts: "Couldn't load the rules — try again".
        source.coverage = null
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals(ConfirmBlocked.PLAN_UNAVAILABLE, ui.blocked)
        assertTrue(ui.planUnavailable)
        source.coverage = true
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        assertNull(h.model.ready().blocked)
    }

    // MARK: - People

    @Test
    fun addPeopleBeforeADayIsChosenSaysSelectDatesFirst() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        h.model.ready()
        h.model.openPicker()
        assertEquals(ScheduleAlert.SelectDatesFirst, h.model.alert.value)
        assertNull(h.model.picker.value)
    }

    /** Save and Back alike, as on the iPhone, where a tick is the booking's own at once. */
    @Test
    fun selectPeopleKeepsTheTickedPeopleOnSaveAndOnBack() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        advanceUntilIdle()
        assertEquals(listOf("Ann Ay", "Max Mo"), h.model.picker.value!!.rows.map { it.person.name })
        h.model.togglePicked(ann.key)
        h.model.closePicker()
        advanceUntilIdle()
        assertNull(h.model.picker.value)
        assertEquals(listOf("Ann Ay"), h.model.ready().people.map { it.name })

        h.model.openPicker()
        h.model.togglePicked(max.key)
        advanceUntilIdle()
        assertTrue(h.model.picker.value!!.canSave)
        h.model.savePicker()
        advanceUntilIdle()
        val ui = h.model.ready()
        assertNull(h.model.picker.value)
        assertEquals(listOf("Ann Ay", "Max Mo"), ui.people.map { it.name })
        assertEquals(listOf("8", "8"), ui.people.map { it.hours })
        assertEquals(2, ui.shifts)
        assertEquals("16 hours", ui.totalText)
        assertEquals("16", ui.totalHours)
        assertEquals("8", ui.perDay)
        assertNull(ui.blocked)
    }

    /**
     * No `bookingClashRowText` answer: Select people says the rules could not be loaded, lists nobody as available and
     * cannot save; it never shows a booked person as free.
     */
    @Test
    fun withoutTheClashWordsSelectPeopleShowsNobodyAsFree() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { existing = listOf(b9) }
        val saver = Saver(
            plan = { input -> plan(input, rows = input.requests.filter { it.personId == "OP-1" && it.dayKey == MONDAY }.map { clash(input, it.dayKey) }) },
            report = { BookingSaveReport(CONFIRMED) },
        )
        val h = backgroundScope.harness(source, saver, engine = Canned((SCHEDULE_WIZARD_ANSWERS + SCHEDULE_WIZARD_HOURS_ANSWERS).filterKeys { !it.startsWith("bookingClashRowText ") }))
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        h.model.togglePicked(ann.key)
        advanceUntilIdle()
        val picker = h.model.picker.value!!
        assertTrue(picker.planUnavailable)
        assertFalse(picker.canSave)
        h.model.filter(PeopleFilter.AVAILABLE)
        advanceUntilIdle()
        assertTrue(h.model.picker.value!!.rows.isEmpty())
    }

    @Test
    fun selectPeopleSearchesAndFilters() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        h.model.search("joiner")
        advanceUntilIdle()
        assertEquals(listOf("Ann Ay"), h.model.picker.value!!.rows.map { it.person.name })
        h.model.search("")
        h.model.filter(PeopleFilter.ON_JOB)
        advanceUntilIdle()
        assertEquals(listOf("Ann Ay"), h.model.picker.value!!.rows.map { it.person.name })
        h.model.filter(PeopleFilter.ANNUAL_LEAVE)
        advanceUntilIdle()
        assertTrue(h.model.picker.value!!.rows.isEmpty())
    }

    /** iOS `filteredPeople`: "Available" leaves out whoever is booked that day, but never somebody already ticked. */
    @Test
    fun availableKeepsWhoeverIsTicked() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { existing = listOf(b9) }
        val saver = Saver(
            plan = { input -> plan(input, rows = input.requests.filter { it.personId == "OP-1" && it.dayKey == MONDAY }.map { clash(input, it.dayKey) }) },
            report = { BookingSaveReport(CONFIRMED) },
        )
        val h = backgroundScope.harness(source, saver)
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        h.model.filter(PeopleFilter.AVAILABLE)
        advanceUntilIdle()
        assertEquals(listOf("Max Mo"), h.model.picker.value!!.rows.map { it.person.name })
        h.model.togglePicked(ann.key)
        advanceUntilIdle()
        assertEquals(listOf("Ann Ay", "Max Mo"), h.model.picker.value!!.rows.map { it.person.name })
    }

    /** iOS's Trade picker: the rulebook's trades, and the people whose trade holds the one picked. */
    @Test
    fun selectPeopleByTrade() = runTest(UnconfinedTestDispatcher()) {
        val trades = """[{"value":"Electrician","label":"Electrician"},{"value":"Joiner","label":"Joiner"}]"""
        val h = backgroundScope.harness(Source(), noClash(), engine = Canned(SCHEDULE_WIZARD_ANSWERS + SCHEDULE_WIZARD_HOURS_ANSWERS + ("#STAFF_TRADE_TYPES []" to trades)))
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        advanceUntilIdle()
        assertEquals(listOf("Electrician", "Joiner"), h.model.picker.value!!.trades.map { it.label })
        assertEquals(2, h.model.picker.value!!.rows.size)
        h.model.trade("Joiner")
        advanceUntilIdle()
        assertEquals(listOf("Ann Ay"), h.model.picker.value!!.rows.map { it.person.name })
        h.model.trade("Electrician")
        advanceUntilIdle()
        assertTrue(h.model.picker.value!!.rows.isEmpty())
        h.model.trade("")
        advanceUntilIdle()
        assertEquals(2, h.model.picker.value!!.rows.size)
    }

    // MARK: - The plan's input and Confirm's gate

    @Test
    fun thePlanIsAskedAboutEachPersonOnEachDayInTheLabourCollection() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val asked = mutableListOf<BookingSaveInput>()
        val saver = Saver(plan = { asked += it; plan(it) }, report = { BookingSaveReport(CONFIRMED) })
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY, TUESDAY), listOf(ann, max))
        val input = asked.last()
        assertEquals(
            listOf("ann@x.test|$MONDAY", "ann@x.test|$TUESDAY", "max@x.test|$MONDAY", "max@x.test|$TUESDAY"),
            input.requests.map { it.requestId },
        )
        assertTrue(input.requests.all { it.collection == "bookings" && it.timeSlot == "FULL DAY" && it.locationId == "job-1" })
        assertEquals(ScheduleBookingSelection(listOf(MONDAY, TUESDAY), listOf(ann, max), ScheduleHoursChoice("FULL DAY")), source.inputs.last().first)
    }

    /** The booking names its job in other capitals: the same job to the rulebook (`normalizeDocumentId`), so the row still names it. */
    @Test
    fun aClashOnAJobWrittenInOtherCapitalsStillNamesTheJob() = runTest(UnconfinedTestDispatcher()) {
        val ids = listOf("job-2", "JOB-2").associate { "normalizeDocumentId [\"$it\"]" to "\"job-2\"" }
        suspend fun picker(answers: Map<String, String>): PickerUi {
            val saver = Saver(
                plan = { input -> plan(input, rows = input.requests.filter { it.personId == "OP-1" }.map { clash(input, it.dayKey) }) },
                report = { BookingSaveReport(CONFIRMED) },
            )
            val h = backgroundScope.harness(Source().apply { existing = listOf(b9.copy(locationId = "JOB-2")) }, saver, engine = Canned(SCHEDULE_WIZARD_ANSWERS + SCHEDULE_WIZARD_HOURS_ANSWERS + answers))
            h.model.ready()
            h.model.toggleDay(MONDAY)
            advanceUntilIdle()
            h.model.openPicker()
            h.model.togglePicked(ann.key)
            advanceUntilIdle()
            return h.model.picker.value!!
        }
        fun PickerUi.clash() = rows.firstOrNull { it.person.key == ann.key }?.rows?.singleOrNull()
        val answered = picker(ids)
        assertEquals("Already booked · 08:00–12:00 · C2 Two", answered.clash()?.clashDetail)
        assertFalse(answered.planUnavailable)
        // No answer: no row is worded without its job (the words for one are there, as the rulebook gives them), and Select
        // people says the rules could not be loaded.
        val job = ""","job":{"jobNumber":"C2","siteName":"Two"}"""
        val jobless = SCHEDULE_WIZARD_ANSWERS.keys.single { job in it }.replace(job, "") to
            """{"lines":["08:00–12:00 · Another job"],"detail":"Already booked · 08:00–12:00 · Another job"}"""
        val silent = picker(mapOf(jobless))
        assertNull(silent.clash())
        assertTrue(silent.planUnavailable)
        assertFalse(silent.canSave)
    }

    @Test
    fun aClashIsAcknowledgedOnSelectPeopleBeforeSaveAndItsDecisionGoesToThePlan() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { existing = listOf(b9) }
        val saver = Saver(
            plan = { input -> plan(input, rows = input.requests.filter { it.personId == "OP-1" && it.dayKey == MONDAY }.map { clash(input, it.dayKey) }) },
            report = { BookingSaveReport(CONFIRMED) },
        )
        val h = backgroundScope.harness(source, saver)
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        h.model.togglePicked(ann.key)
        advanceUntilIdle()
        var picker = h.model.picker.value!!
        val row = picker.rows.first { it.person.key == ann.key }.rows.single()
        assertEquals("Mon 14 Dec", row.dayLabel)
        assertEquals("Already booked · 08:00–12:00 · C2 Two", row.clashDetail)
        assertTrue(row.replaceOffered)
        assertFalse(row.resolved)
        assertFalse(picker.canSave)
        h.model.decide(row.requestId, BookingConflictDecision.REPLACE)
        advanceUntilIdle()
        picker = h.model.picker.value!!
        assertTrue(picker.canSave)
        h.model.savePicker()
        advanceUntilIdle()
        var ui = h.model.ready()
        assertNull(ui.blocked)
        assertEquals(mapOf(row.requestId to BookingConflictAnswer("replace", listOf("B-9"))), source.inputs.last().second)
        // A change of days clears the decisions (iOS): the clash is to be acknowledged again on the screen.
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals(emptyMap<String, BookingConflictAnswer>(), source.inputs.last().second)
        assertEquals(ConfirmBlocked.ACKNOWLEDGE, ui.blocked)
        assertTrue(ui.unacknowledged)
        h.model.decide(row.requestId, BookingConflictDecision.CONFIRM)
        advanceUntilIdle()
        assertNull(h.model.ready().blocked)
    }

    /** Back keeps whoever is ticked, also with a clash that has no answer yet: the booking page asks, and books nothing until then. */
    @Test
    fun backWithAClashStillOpenIsAskedAboutBeforeConfirm() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(
            plan = { input -> plan(input, rows = input.requests.filter { it.personId == "OP-1" }.map { clash(input, it.dayKey) }) },
            report = { BookingSaveReport(CONFIRMED) },
        )
        val h = backgroundScope.harness(Source().apply { existing = listOf(b9) }, saver)
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        h.model.togglePicked(ann.key)
        advanceUntilIdle()
        assertFalse(h.model.picker.value!!.canSave)
        h.model.closePicker()
        advanceUntilIdle()
        assertEquals(listOf("Ann Ay"), h.model.ready().people.map { it.name })
        assertEquals(ConfirmBlocked.ACKNOWLEDGE, h.model.ready().blocked)
        h.model.confirm()
        advanceUntilIdle()
        assertTrue(saver.saved.isEmpty())
        h.model.decide(ScheduleBookingModel.requestId(ann.key, MONDAY), BookingConflictDecision.CONFIRM)
        advanceUntilIdle()
        assertNull(h.model.ready().blocked)
    }

    // MARK: - An answer holds for the bookings it was given for (RULEBOOK §5, 1.200.1, P964)

    private val annsRow = ScheduleBookingModel.requestId(ann.key, MONDAY)

    private fun later(yes: Boolean) = ScheduleBookingState.Ready(snapshot().copy(now = if (yes) 1L else 0L))

    /** Monday holds B-9; [later], a colleague's B-10 has come in too. */
    private fun daySource() = Source().apply { storedIn = { if (it.now == 1L) listOf(ClashPlans.there(MONDAY), ClashPlans.cameIn(MONDAY)) else listOf(ClashPlans.there(MONDAY)) } }

    /** Ann's Monday planned as the rulebook plans it. [otherwise]: what a save with nothing left to answer comes to. */
    private fun ruled(otherwise: () -> BookingSaveReport = { BookingSaveReport(CONFIRMED) }) = Saver(
        plan = { input -> if (input.requests.any { it.requestId == annsRow }) ClashPlans.of(input, annsRow) else plan(input) },
        report = { ClashPlans.report(it, annsRow, otherwise) },
    )

    private fun CoroutineScope.dayHarness(source: Source, saver: Saver) = harness(source, saver, engine = Canned(SCHEDULE_WIZARD_ANSWERS + SCHEDULE_WIZARD_HOURS_ANSWERS + CLASH_ROW_ANSWERS))

    private fun ScheduleBookingUi.Ready.row() = people.single().rows.single()

    @Test
    fun aBookingThatComesInAfterAnAnswerIsAskedAbout() = runTest(UnconfinedTestDispatcher()) {
        for (value in listOf(BookingConflictDecision.CONFIRM, BookingConflictDecision.REPLACE)) {
            val source = daySource()
            val saver = ruled()
            val h = backgroundScope.dayHarness(source, saver)
            choose(h, listOf(MONDAY), listOf(ann)) { h.model.decide(annsRow, value) }
            assertEquals(value to null, h.model.ready().let { it.row().decision to it.blocked })
            source.state.value = later(true)
            advanceUntilIdle()
            var ui = h.model.ready()
            assertEquals(listOf(null, false, "Already booked · 08:00–12:00 · C2 Two · 13:00–15:00 · C2 Two"), ui.row().let { listOf(it.decision, it.resolved, it.clashDetail) })
            assertEquals(ConfirmBlocked.ACKNOWLEDGE, ui.blocked)
            h.model.confirm()
            advanceUntilIdle()
            assertTrue(saver.saved.isEmpty())
            // Select people asks too.
            h.model.openPicker()
            advanceUntilIdle()
            assertFalse(h.model.picker.value!!.canSave)
            assertNull(h.model.picker.value!!.rows.first { it.person.key == ann.key }.rows.single().decision)
            h.model.closePicker()
            h.model.decide(annsRow, value)
            advanceUntilIdle()
            ui = h.model.ready()
            assertEquals(value to null, ui.row().decision to ui.blocked)
            h.model.confirm()
            advanceUntilIdle()
            assertEquals(mapOf(annsRow to BookingConflictAnswer(value, listOf("B-9", "B-10"))), saver.saved.single().decisions)
        }
    }

    /** ✓ for two bookings holds when one of them goes again; ✕ whatever comes in. */
    @Test
    fun aBookingThatGoesAgainOrADroppedDayAsksNothing() = runTest(UnconfinedTestDispatcher()) {
        for ((value, before) in listOf(BookingConflictDecision.CONFIRM to true, BookingConflictDecision.DROP to false)) {
            val source = daySource().apply { state.value = later(before) }
            val h = backgroundScope.dayHarness(source, ruled())
            choose(h, listOf(MONDAY, TUESDAY), listOf(ann)) { h.model.decide(annsRow, value) }
            source.state.value = later(!before)
            advanceUntilIdle()
            val row = h.model.ready().row()
            assertEquals(if (before) listOf("B-9") else listOf("B-9", "B-10"), row.clashBookingIds)
            assertEquals(value to true, row.decision to row.resolved)
        }
    }

    /** Confirm waits for another page's save, and the colleague's booking comes in meanwhile: nothing is saved, and the page asks. */
    @Test
    fun aBookingThatComesInAtThePressOfConfirmIsAskedAbout() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource()
        val saver = ruled()
        val h = backgroundScope.dayHarness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann)) { h.model.decide(annsRow, BookingConflictDecision.REPLACE) }
        saver.hold = CompletableDeferred()
        val first = backgroundScope.harness(Source(), saver)
        choose(first, listOf(MONDAY), listOf(max))
        first.model.confirm()
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertTrue("the first is on its way, this one waits its turn", saver.saved.isEmpty() && h.model.ready().saving)
        source.state.value = later(true)
        saver.report = { input -> if (input.requests.any { it.requestId == annsRow }) ClashPlans.report(input, annsRow) { error("booked over it") } else BookingSaveReport(CONFIRMED) }
        saver.hold!!.complete(Unit)
        advanceUntilIdle()
        val ui = h.model.ready()
        assertEquals(listOf(null, ConfirmBlocked.ACKNOWLEDGE, false), listOf(ui.row().decision, ui.blocked, ui.saving))
        assertNull(h.model.alert.value)
        assertTrue(h.closed.isEmpty())
    }

    /** ✓ on a day of annual leave was not for a booking: one that comes in is asked about. The very same booking leaves nothing to ask, and Confirm on. */
    @Test
    fun aClashThatComesInAfterLeaveWasAcceptedIsAskedAbout() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource().apply { storedIn = { if (it.now == 1L) listOf(ClashPlans.there(MONDAY)) else emptyList() } }
        val saver = ruled().apply { plan = { input -> if (input.requests.any { it.requestId == annsRow }) ClashPlans.of(input, annsRow, leave = true) else plan(input) } }
        val h = backgroundScope.dayHarness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann)) { h.model.decide(annsRow, BookingConflictDecision.CONFIRM) }
        assertEquals(BookingConflictDecision.CONFIRM to null, h.model.ready().let { it.row().decision to it.blocked })
        source.state.value = later(true)
        advanceUntilIdle()
        assertEquals(null to ConfirmBlocked.ACKNOWLEDGE, h.model.ready().let { it.row().decision to it.blocked })
    }

    @Test
    fun theSameBookingMadeMeanwhileLeavesConfirmToSaySo() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource().apply { storedIn = { listOf(ClashPlans.there(MONDAY)) + if (it.now == 1L) listOf(ClashPlans.theSame(MONDAY)) else emptyList() } }
        val h = backgroundScope.dayHarness(source, ruled())
        choose(h, listOf(MONDAY), listOf(ann)) { h.model.decide(annsRow, BookingConflictDecision.REPLACE) }
        source.state.value = later(true)
        advanceUntilIdle()
        assertEquals(true to null, h.model.ready().let { it.people.single().rows.isEmpty() to it.blocked })
    }

    /** RULEBOOK §37: what was answered stays after a refusal, and only a booking that has come in since is asked about. */
    @Test
    fun aRefusedSaveKeepsTheAnswers() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource()
        val saver = ruled { BookingSaveReport(notReplaced) }
        val h = backgroundScope.dayHarness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann)) { h.model.decide(annsRow, BookingConflictDecision.REPLACE) }
        h.model.confirm()
        advanceUntilIdle()
        h.model.alertDone()
        advanceUntilIdle()
        assertEquals(BookingConflictDecision.REPLACE to null, h.model.ready().let { it.row().decision to it.blocked })
        source.state.value = later(true)
        advanceUntilIdle()
        assertEquals(null to ConfirmBlocked.ACKNOWLEDGE, h.model.ready().let { it.row().decision to it.blocked })
        assertEquals(1, saver.saved.size)
    }

    /** The same for two people of whom one is already booked that day: they have to be taken off first. */
    @Test
    fun backWithSomeoneAlreadyBookedWaitsUntilTheyAreRemoved() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(
            plan = { input ->
                val both = input.requests.map { it.personId }.distinct().size > 1
                plan(input, blocks = if (both) listOf(MultiPersonBookingBlock(ann.key, "Ann Ay", listOf(MONDAY), "Already booked")) else emptyList())
            },
            report = { BookingSaveReport(CONFIRMED) },
        )
        val h = backgroundScope.harness(Source(), saver)
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        h.model.togglePicked(ann.key)
        h.model.togglePicked(max.key)
        advanceUntilIdle()
        assertFalse(h.model.picker.value!!.canSave)
        h.model.closePicker()
        advanceUntilIdle()
        assertEquals(ConfirmBlocked.REMOVE_BOOKED, h.model.ready().blocked)
        h.model.confirm()
        advanceUntilIdle()
        assertTrue(saver.saved.isEmpty())
        h.model.removePerson(ann.key)
        advanceUntilIdle()
        assertNull(h.model.ready().blocked)
    }

    /** Confirm tapped while the page still shows the booking as it was: whoever or whatever day it does not show yet is not booked unseen. */
    @Test
    fun confirmBooksOnlyWhoAndWhenThePageShows() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann))
        for (change in listOf(
            { h.model.openPicker(); h.model.togglePicked(max.key); h.model.closePicker() },
            { h.model.toggleDay(TUESDAY) },
        )) {
            val before = h.model.ready()
            assertNull(before.blocked)
            val slow = CompletableDeferred<Unit>()
            source.slow = slow
            change()
            advanceUntilIdle()
            assertEquals("the page has not followed yet", before, h.model.ready())
            h.model.confirm()
            advanceUntilIdle()
            assertTrue(saver.saved.isEmpty())
            slow.complete(Unit)
            advanceUntilIdle()
        }
        assertEquals(listOf("Ann Ay", "Max Mo"), h.model.ready().people.map { it.name })
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(listOf(MONDAY, TUESDAY), saver.saved.single().requests.map { it.dayKey }.distinct())
        assertEquals(listOf("OP-1", "U-2"), saver.saved.single().requests.map { it.personId }.distinct())
    }

    @Test
    fun aDroppedDayLeavesThatPersonsShiftOut() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(
            plan = { input ->
                val row = clash(input, MONDAY)
                val annIn = input.requests.any { it.personId == "OP-1" }
                plan(
                    input,
                    rows = if (annIn) listOf(row) else emptyList(),
                    dropped = if (annIn && row.decision == BookingConflictDecision.DROP) listOf(DroppedBookingDay(row.requestId, "OP-1", MONDAY)) else emptyList(),
                )
            },
            report = { BookingSaveReport(CONFIRMED) },
        )
        val h = backgroundScope.harness(Source(), saver)
        choose(h, listOf(MONDAY, TUESDAY), listOf(ann)) { h.model.decide(ScheduleBookingModel.requestId(ann.key, MONDAY), BookingConflictDecision.DROP) }
        val ui = h.model.ready()
        assertEquals(1, ui.people.single().effectiveDays)
        assertEquals(1, ui.shifts)
        assertEquals("8 hours", ui.totalText)
    }

    @Test
    fun someoneAlreadyBookedBlocksSaveUntilRemoved() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(
            plan = { input ->
                val annIn = input.requests.any { it.personId == "OP-1" }
                val people = input.requests.map { it.personId }.distinct().size
                plan(input, blocks = if (annIn && people > 1) listOf(MultiPersonBookingBlock(ann.key, "Ann Ay", listOf(MONDAY), "Already booked")) else emptyList())
            },
            report = { BookingSaveReport(CONFIRMED) },
        )
        val h = backgroundScope.harness(Source(), saver)
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        h.model.togglePicked(ann.key)
        h.model.togglePicked(max.key)
        advanceUntilIdle()
        var picker = h.model.picker.value!!
        assertEquals(listOf(WizardBlock(ann.key, "Ann Ay", listOf("Mon 14 Dec"), "Already booked")), picker.blocks)
        assertFalse(picker.canSave)
        h.model.removePerson(ann.key)
        advanceUntilIdle()
        picker = h.model.picker.value!!
        assertTrue(picker.canSave)
        h.model.savePicker()
        advanceUntilIdle()
        val ui = h.model.ready()
        assertEquals(listOf("Max Mo"), ui.people.map { it.name })
        assertNull(ui.blocked)
    }

    @Test
    fun noPlanAnswerSaysSoAndNothingCanBeConfirmed() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { null }, report = { error("never saved") })
        val h = backgroundScope.harness(Source(), saver)
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        h.model.togglePicked(ann.key)
        advanceUntilIdle()
        val picker = h.model.picker.value!!
        assertTrue(picker.planUnavailable)
        assertFalse(picker.canSave)
        // Back keeps Ann ticked. The booking page asks for itself: with an answer it can be confirmed, and when the next one
        // does not come, not any more.
        h.model.closePicker()
        saver.plan = { input -> plan(input) }
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        assertNull(h.model.ready().blocked)
        saver.plan = { null }
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        val ui = h.model.ready()
        assertTrue(ui.planUnavailable)
        assertEquals(ConfirmBlocked.PLAN_UNAVAILABLE, ui.blocked)
        h.model.confirm()
        advanceUntilIdle()
        assertNull(h.model.alert.value)
    }

    // MARK: - Outcomes

    @Test
    fun confirmedShowsBookingConfirmedAndItsCloseClosesOnTheBookedDays() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = backgroundScope.harness(Source(), saver)
        choose(h, listOf(MONDAY, TUESDAY), listOf(ann))
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(1, saver.saved.size)
        assertEquals(CONFIRMED.text, h.model.confirmed.value)
        assertEquals(emptyList<String>(), h.model.ready().selectedDays)
        h.model.confirmationClosed()
        assertEquals(listOf(listOf(MONDAY, TUESDAY)), h.closed)
    }

    @Test
    fun pendingSyncShowsTheAlertAndItsOkClosesTheScreen() = runTest(UnconfinedTestDispatcher()) {
        val report = BookingSaveReport(BookingSaveOutcome.Finished(BookingSaveOutcomeText(BookingSaveOutcomeText.PENDING_SYNC, "Booking saved — Pending sync", "Saved on this phone. Pending sync — the server has not confirmed it yet.", clearsSelection = true, closesScreen = true)), mapOf("r" to BookingRequestResult.Pending(null)))
        val h = backgroundScope.harness(Source(), Saver(plan = { plan(it) }, report = { report }))
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(ScheduleAlert.Outcome(report), h.model.alert.value)
        assertNull(h.model.confirmed.value)
        h.model.alertDone(closes = true)
        assertEquals(listOf(listOf(MONDAY)), h.closed)
    }

    /** Max is ticked, then leaves the people list: Ann is booked and the save is told of the refusal (iOS `noLongerListedMessage`). */
    @Test
    fun aTickedPersonWhoLeftTheListIsToldToTheSave() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val source = Source()
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann, max))
        source.state.value = ScheduleBookingState.Ready(snapshot().copy(people = listOf(ann)))
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertEquals("Someone you picked is no longer on the people list. Pick the people again.", saver.saved.single().notListed)
        assertEquals(listOf(ann), source.inputs.last().first.people)
    }

    /** `bookingSaveOutcome` of a partly refused save (1.200.0): the screen stays, and its words name who was refused and who is saved. */
    private val someRefused = BookingSaveOutcome.Finished(
        BookingSaveOutcomeText(
            BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Some bookings not saved",
            "Max Mo: Refused. Already saved: Ann Ay. The rest were not saved.", clearsSelection = false, closesScreen = false,
        ),
    )

    private fun savedHere(input: BookingSaveInput) = SavedHere(listOf(SavedHere.Booking(input.requests.first(), "B-1")), input.requests.map { it.personId }.toSet(), "G-1")

    /** RULEBOOK §37, 1.199.0: Ann is saved and Max refused. The page and its choices stay, and the next press is told who it has saved. */
    @Test
    fun aPartlyRefusedSaveKeepsThePageAndTheNextPressBooksTheRest() = runTest(UnconfinedTestDispatcher()) {
        val block = { input: BookingSaveInput -> listOf(MultiPersonBookingBlock(ann.key, ann.name, listOf(MONDAY), "Already booked")).takeIf { input.savedHere == null } }
        var landed = false
        val saver = Saver(plan = { plan(it, blocks = if (landed) block(it).orEmpty() else emptyList()) }, report = { BookingSaveReport(someRefused, savedHere = savedHere(it)) })
        val h = backgroundScope.harness(Source(), saver)
        choose(h, listOf(MONDAY), listOf(ann, max))
        landed = true
        h.model.confirm()
        advanceUntilIdle()
        val alert = h.model.alert.value as ScheduleAlert.Outcome
        h.model.alertDone(closes = alert.report.outcome.closesScreen)
        advanceUntilIdle()
        assertTrue("the page stays open", h.closed.isEmpty())
        val ui = h.model.ready()
        assertEquals(listOf(MONDAY) to listOf("Ann Ay", "Max Mo"), ui.selectedDays to ui.people.map { it.name })
        assertEquals("nobody has to be removed", null to emptyList<WizardBlock>(), ui.blocked to ui.blocks.orEmpty())

        saver.report = { BookingSaveReport(CONFIRMED) }
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(listOf(null, listOf("B-1")), saver.saved.map { it.savedHere?.bookings?.map { b -> b.documentId } })
        h.model.confirmationClosed()
        assertEquals(listOf(listOf(MONDAY)), h.closed)
    }

    /** What closes the page and clears it is the rulebook's answer: this page has no exception of its own for a partly saved booking. */
    @Test
    fun aPartlySavedBookingClosesOnlyWhenTheRulebookSaysSo() = runTest(UnconfinedTestDispatcher()) {
        for (does in listOf(true, false)) {
            val outcome = BookingSaveOutcome.Finished(someRefused.text.copy(clearsSelection = does, closesScreen = does))
            val h = backgroundScope.harness(Source(), Saver(plan = { plan(it) }, report = { BookingSaveReport(outcome) }))
            choose(h, listOf(MONDAY), listOf(ann, max))
            h.model.confirm()
            advanceUntilIdle()
            h.model.alertDone(closes = (h.model.alert.value as ScheduleAlert.Outcome).report.outcome.closesScreen)
            advanceUntilIdle()
            assertEquals(if (does) listOf(listOf(MONDAY)) else emptyList<List<String>>(), h.closed)
        }
    }

    /** Somebody ticked had left the people list while the others were saved: said once, and not again at the next press. */
    @Test
    fun aPersonWhoLeftTheListIsToldOfOnce() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { plan(it) }, report = { BookingSaveReport(someRefused, savedHere = savedHere(it)) })
        val source = Source()
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann, max))
        source.state.value = ScheduleBookingState.Ready(snapshot().copy(people = listOf(ann)))
        advanceUntilIdle()
        repeat(2) {
            h.model.confirm()
            advanceUntilIdle()
            h.model.alertDone(closes = someRefused.closesScreen)
            advanceUntilIdle()
        }
        assertEquals(listOf(true, false), saver.saved.map { it.notListed != null })
    }

    /** RULEBOOK §37, 1.199.0: midnight passes while the page is open, and Confirm is pressed the next day. */
    @Test
    fun midnightPassingKeepsTheDaysChosen() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val source = Source()
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann))
        source.state.value = ScheduleBookingState.Ready(snapshot().copy(todayKey = TUESDAY))
        advanceUntilIdle()
        assertEquals(TUESDAY to listOf(MONDAY), h.model.ready().let { it.todayKey to it.selectedDays })
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), saver.saved.single().requests.map { it.dayKey })
    }

    @Test
    fun notSavedKeepsTheChoicesAndItsOkLeavesTheScreenOpen() = runTest(UnconfinedTestDispatcher()) {
        val report = BookingSaveReport(BookingSaveOutcome.Finished(BookingSaveOutcomeText(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Refused", clearsSelection = false, closesScreen = false)))
        val h = backgroundScope.harness(Source(), Saver(plan = { plan(it) }, report = { report }))
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(ScheduleAlert.Outcome(report), h.model.alert.value)
        val ui = h.model.ready()
        assertEquals(listOf(MONDAY), ui.selectedDays)
        assertEquals(listOf("Ann Ay"), ui.people.map { it.name })
        assertFalse(ui.saving)
        h.model.alertDone(closes = false)
        assertTrue(h.closed.isEmpty())
        assertNull(h.model.alert.value)
    }

    @Test
    fun aReplaceStoppedAtItsQuestionKeepsThePageAsItWas() = runTest(UnconfinedTestDispatcher()) {
        val report = BookingSaveReport(notReplaced)
        val h = backgroundScope.harness(Source(), Saver(plan = { plan(it) }, report = { report }))
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(ScheduleAlert.Outcome(report), h.model.alert.value)
        h.model.alertDone()
        assertNull(h.model.alert.value)
        assertTrue(h.closed.isEmpty())
        assertEquals(listOf(MONDAY), h.model.ready().selectedDays)
        assertEquals(listOf("Ann Ay"), h.model.ready().people.map { it.name })
    }

    @Test
    fun noInputAnswerIsRulesUnavailableAndNothingIsSaved() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY), listOf(ann))
        source.answers = false
        h.model.confirm()
        advanceUntilIdle()
        assertTrue(saver.saved.isEmpty())
        assertEquals(ScheduleAlert.Outcome(BookingSaveReport(BookingSaveOutcome.RulesUnavailable)), h.model.alert.value)
    }

    @Test
    fun notReadyShowsTheRowsAgainWithNoAlert() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), Saver(plan = { plan(it) }, report = { BookingSaveReport(BookingSaveOutcome.NotReady(plan(it))) }))
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.confirm()
        advanceUntilIdle()
        assertNull(h.model.alert.value)
        assertFalse(h.model.ready().saving)
        assertEquals(listOf(MONDAY), h.model.ready().selectedDays)
    }

    // MARK: - Custom hours (iOS `ScheduleOperativeView` :366–413, `OperativeCustomHoursSheet`)

    /** The open Hours sheet, once its first figures are in. */
    private suspend fun ScheduleBookingModel.openSheet(): Pair<WizardHoursSheet, us.projectplanner.android.ui.booking.BookingEditorUi> {
        val sheet = this.sheet.first { it != null }!!
        return sheet to sheet.ui.first { !it.loading }
    }

    @Test
    fun customOpensTheHoursSheetForEveryoneAndItsSaveBooksThoseHoursForAll() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY, TUESDAY), listOf(ann, max))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        val (sheet, ui) = h.model.openSheet()
        // "Hours", for every selected person and date; it opens on `customHoursPrefillForDays`' times, break on.
        assertEquals(us.projectplanner.android.ui.booking.CreateHeading(null), ui.create)
        assertEquals("07:30", ui.startText)
        assertEquals("16:00", ui.endText)
        assertTrue(ui.perDay)
        assertEquals(true, ui.breakCard?.on)
        // Nothing changes until Save.
        assertEquals(WizardSlot.FULL_DAY, h.model.ready().slot)
        sheet.setStart(7 * 60)
        sheet.setBreak(false)
        sheet.save()
        advanceUntilIdle()
        assertNull(h.model.sheet.value)
        val after = h.model.ready()
        assertEquals(WizardSlot.CUSTOM, after.slot)
        assertEquals("07:00" to "16:00", after.customTimes)
        assertFalse(after.mixed)
        assertEquals("9.25", after.perDay)
        assertEquals("37 hours", after.totalText)
        h.model.confirm()
        advanceUntilIdle()
        val requests = saver.saved.single().requests
        assertEquals(4, requests.size)
        assertTrue(requests.all { it.timeSlot == "CUSTOM_HOURS" && it.workStartTime == "07:00" && it.workEndTime == "16:00" && it.isBreakRemoved })
    }

    @Test
    fun cancelLeavesTheHoursAsTheyWere() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        val (sheet, _) = h.model.openSheet()
        sheet.setStart(6 * 60)
        sheet.cancel()
        advanceUntilIdle()
        assertNull(h.model.sheet.value)
        assertEquals(WizardSlot.FULL_DAY, h.model.ready().slot)
        assertNull(h.model.ready().customTimes)
    }

    @Test
    fun anEndBeforeTheStartIsRefusedAtSaveInTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = backgroundScope.harness(Source(), saver)
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        val (sheet, _) = h.model.openSheet()
        sheet.setStart(16 * 60)
        sheet.setEnd(7 * 60)
        advanceUntilIdle()
        // The wheels keep any time; nothing is refused until Save.
        assertEquals("16:00", sheet.ui.value.startText)
        assertEquals("07:00", sheet.ui.value.endText)
        assertNull(sheet.ui.value.error)
        sheet.save()
        advanceUntilIdle()
        // `customHoursBookingFields` (1.125.0, P196): `CUSTOM_HOURS_ORDER_MESSAGE`; the sheet stays open, nothing is booked.
        assertEquals(EditorMessage.Text("Choose an end time after the start time."), sheet.ui.value.error)
        assertNotNull(h.model.sheet.value)
        assertEquals(WizardSlot.FULL_DAY, h.model.ready().slot)
        assertTrue(saver.saved.isEmpty())
    }

    @Test
    fun aTimeOffTheQuarterHourIsShownAsItIs() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { weekdayStart = "07:20" }
        val h = backgroundScope.harness(source, noClash())
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        val ui = h.model.sheet.value!!.ui.first { !it.loading }
        // `bookingWheelTimes` (1.127.0, P212) only draws the wheel, on 07:15: the company's 07:20 shows and is booked. The
        // figures for 07:20 are not canned here, so the sheet says it has no answer for them.
        assertEquals("07:20" to 7 * 60 + 15, ui.startText to ui.startMinutes)
        assertEquals("16:00", ui.endText)
    }

    /** Only the finish is moved: the start stays the company's 07:20, not the wheel's 07:15. */
    @Test
    fun anUntouchedStartOffTheQuarterHourIsBookedAsItIs() = runTest(UnconfinedTestDispatcher()) {
        // The packed script's answer.
        val fields = """customHoursBookingFields [{"startTime":"07:20","endTime":"16:30","isBreakRemoved":false,"chosenMultiplier":null,"organizationMultiplier":1.5}]""" to
            """{"ok":true,"fields":{"timeSlot":"CUSTOM_HOURS","workStartTime":"07:20","workEndTime":"16:30","isBreakRemoved":false}}"""
        val engine = Canned(SCHEDULE_WIZARD_ANSWERS + SCHEDULE_WIZARD_HOURS_ANSWERS + fields)
        val h = backgroundScope.harness(Source().apply { weekdayStart = "07:20" }, noClash(), engine = engine)
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        val chosen = mutableListOf<ScheduleHoursChoice?>()
        val sheet = WizardHoursSheet(engine, ZONE, backgroundScope, h.model.sheet.value!!.input) { chosen += it }
        sheet.ui.first { !it.loading }
        sheet.setEnd(16 * 60 + 30)
        advanceUntilIdle()
        assertEquals("07:20" to "16:30", sheet.ui.value.startText to sheet.ui.value.endText)
        sheet.keepBreak()
        advanceUntilIdle()
        assertEquals("07:20" to "16:30", chosen.single()?.let { it.start to it.end })
    }

    /** Hours that finish at 24:00 open the End wheel on it, not on 23:45 (`midnightFinish`, 1.166.0). */
    @Test
    fun aMidnightFinishOpensOnMidnight() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source().apply { weekdayEnd = "24:00" }, noClash())
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        // The figures for 07:30–24:00 are not canned here, as above.
        val ui = h.model.sheet.value!!.ui.first { !it.loading }
        assertEquals("24:00" to 24 * 60, ui.endText to ui.endMinutes)
    }

    @Test
    fun theSheetShowsTheRulebooksTimeOnSite() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        val (sheet, ui) = h.model.openSheet()
        // `bookingOnSiteHours` (1.127.0, P211; iOS `onSiteHours`): "8.5h on site" for 07:30–16:00.
        assertEquals("8.5h on site", ui.glance?.onSiteHours)
        sheet.setStart(7 * 60)
        advanceUntilIdle()
        assertEquals("9h on site", sheet.ui.value.glance?.onSiteHours)
    }

    /** Each person's line under their name is `bookingPersonHoursText` (1.127.0, P210; iOS `operativeHoursSubtitle`). */
    @Test
    fun eachPersonsHoursLineIsTheRulebooks() = runTest(UnconfinedTestDispatcher()) {
        val fullDay = ScheduleHoursChoice(WizardSlot.FULL_DAY).json()
        val input = JsonObject(mapOf(
            "days" to JsonArray(listOf(MONDAY, TUESDAY).map { JsonObject(mapOf("dayKey" to JsonPrimitive(it), "choice" to fullDay)) }),
            "policy" to POLICY,
            "timeZone" to JsonPrimitive(ZONE),
        ))
        // The packed script's answer for Full day on two weekdays of the default working hours (checked on the emulator by
        // core:rulebook `BookingWizardHoursRulesTest`).
        val line = "bookingPersonHoursText ${JsonArray(listOf(input))}" to "\"FULL DAY · 07:30–16:00\""
        val answered = backgroundScope.harness(Source(), noClash(), engine = Canned(SCHEDULE_WIZARD_ANSWERS + SCHEDULE_WIZARD_HOURS_ANSWERS + line))
        choose(answered, listOf(MONDAY, TUESDAY), listOf(ann, max))
        val ready = answered.model.ready()
        assertEquals(listOf("FULL DAY · 07:30–16:00", "FULL DAY · 07:30–16:00"), ready.people.map { it.hoursLine })
        // The green hours line's "9h on site" for Full day's 07:30–16:30 (`bookingOnSiteHours`, P211).
        assertEquals("9h on site", ready.firstDayOnSite)
    }

    /** No `bookingPersonHoursText` answer: no line is worked out here, and the row says the rules failed (AGENTS.md rule 3). */
    @Test
    fun noPersonLineAnswerLeavesTheRoleAlone() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        choose(h, listOf(MONDAY, TUESDAY), listOf(ann))
        assertEquals(listOf<String?>(null), h.model.ready().people.map { it.hoursLine })
        assertEquals(listOf(true), h.model.ready().people.map { it.hoursLineUnavailable })
    }

    @Test
    fun hoursCoveringTheUnpaidBreakAskFirstInTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        val (sheet, _) = h.model.openSheet()
        sheet.setStart(7 * 60)
        sheet.save()
        advanceUntilIdle()
        val warning = sheet.ui.value.breakWarning!!
        assertEquals("You are booking custom hours that cover the unpaid lunch break. Turn off Unpaid break to make sure they are paid for this time.", warning.message)
        // The minutes "Keep the break" takes off are the rulebook's (`payrollBreakOnDay`), not worked out here.
        assertEquals(30, warning.deductedMinutes)
        assertEquals(WizardSlot.FULL_DAY, h.model.ready().slot)
        sheet.keepBreak()
        advanceUntilIdle()
        assertNull(h.model.sheet.value)
        assertEquals("07:00" to "16:00", h.model.ready().customTimes)
    }

    @Test
    fun aRatePickedAtTheOrganisationsRateIsTheOrganisations() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = backgroundScope.harness(Source(), saver)
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        val (sheet, ui) = h.model.openSheet()
        // A create sheet always shows the rate (`overtimeRateCreateControl`), the organisation's chosen.
        assertTrue(ui.rateCard!!.chips.single { it.value == null }.selected)
        // `overtimeMultiplierCreateFields`: 1.5 is the organisation's rate, so nothing is stored for it.
        sheet.pickRate(1.5)
        advanceUntilIdle()
        assertTrue(sheet.ui.value.rateCard!!.chips.single { it.value == null }.selected)
        sheet.pickRate(2.0)
        advanceUntilIdle()
        assertTrue(sheet.ui.value.rateCard!!.chips.single { it.value == 2.0 }.selected)
        sheet.setBreak(false)
        sheet.save()
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(2.0, saver.saved.single().requests.single().otMultiplierOverride)
    }

    @Test
    fun onePersonsOwnHoursAreTheirsOnEveryChosenDayAndTheBookingIsMixed() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        choose(h, listOf(MONDAY, TUESDAY), listOf(ann, max))
        h.model.openHours(ann.key)
        advanceUntilIdle()
        val (sheet, ui) = h.model.openSheet()
        // "Edit booking" for Ann (iOS `operativeDisplaySubtitle`).
        assertEquals(us.projectplanner.android.ui.booking.CreateHeading("Ann Ay"), ui.create)
        sheet.setStart(6 * 60)
        sheet.setBreak(false)
        sheet.save()
        advanceUntilIdle()
        var after = h.model.ready()
        assertTrue(after.mixed)
        assertNull(after.perDay)
        assertEquals(WizardSlot.FULL_DAY, after.slot)
        // `scheduleBookingHoursTotals`: 06:00–16:00 with no break is 10.75 paid hours a day (06:00–07:30 at 1.5).
        assertEquals(listOf("21.5", "16"), after.people.map { it.hours })
        h.model.confirm()
        advanceUntilIdle()
        val requests = saver.saved.single().requests
        assertTrue(requests.filter { it.personId == ann.personId }.all { it.timeSlot == "CUSTOM_HOURS" && it.workStartTime == "06:00" })
        assertTrue(requests.filter { it.personId == max.personId }.all { it.timeSlot == "FULL DAY" && it.workStartTime == null })
    }

    @Test
    fun everyonesHoursOrANamedSlotClearThePeoplesOwnAndRemovingAPersonDropsTheirs() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(), noClash())
        choose(h, listOf(MONDAY), listOf(ann, max))
        h.model.openHours(ann.key)
        advanceUntilIdle()
        h.model.openSheet().first.apply { setBreak(false); save() }
        advanceUntilIdle()
        assertTrue(h.model.ready().mixed)
        // Full day for everyone: Ann's own hours go (iOS `applyBulkTimeSlot` → `operativeSlotOverrides.removeAll()`).
        h.model.selectSlot(WizardSlot.FULL_DAY)
        advanceUntilIdle()
        assertFalse(h.model.ready().mixed)
        h.model.openHours(ann.key)
        advanceUntilIdle()
        h.model.openSheet().first.apply { setBreak(false); save() }
        advanceUntilIdle()
        assertTrue(h.model.ready().mixed)
        h.model.removePerson(ann.key)
        advanceUntilIdle()
        assertFalse(h.model.ready().mixed)
    }

    /** Days tapped, then Select people: [people] ticked, [beforeSave] (decisions on its rows), Save. */
    private suspend fun kotlinx.coroutines.test.TestScope.choose(h: Harness, days: List<String>, people: List<SchedulablePerson>, beforeSave: () -> Unit = {}) {
        h.model.ready()
        for (day in days) h.model.toggleDay(day)
        advanceUntilIdle()
        h.model.openPicker()
        for (p in people) h.model.togglePicked(p.key)
        advanceUntilIdle()
        beforeSave()
        advanceUntilIdle()
        h.model.savePicker()
        advanceUntilIdle()
    }

    companion object {
        /** What the rulebook's `bookingSaveOutcome` words a booking with every request saved. */
        val CONFIRMED = BookingSaveOutcome.Finished(
            BookingSaveOutcomeText(BookingSaveOutcomeText.CONFIRMED, "Booking Confirmed", "Operatives have been successfully booked.", clearsSelection = true, closesScreen = true),
        )

        /** `bookingSaveOutcome` of a Replace stopped at its question (`bookingReplaceSignedTimesheetQuestion`'s `nothingSavedMessage`). */
        val notReplaced = BookingSaveOutcome.Finished(
            BookingSaveOutcomeText(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Not replaced — nothing was saved.", clearsSelection = false, closesScreen = false),
        )

        const val ZONE = "Europe/London"
        const val TODAY = "2026-12-14"
        const val MONDAY = "2026-12-14"
        const val TUESDAY = "2026-12-15"
        const val SATURDAY = "2026-12-19"

        /** The organisation's default working hours (`parsePayrollPolicy(null)` in rulebook 1.124.0). */
        val POLICY: JsonObject = Json.parseToJsonElement(
            """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}""",
        ) as JsonObject

        fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to json(v) })

        private fun json(v: Any?): JsonElement = when (v) {
            null -> kotlinx.serialization.json.JsonNull
            is String -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is JsonElement -> v
            else -> error("unsupported $v")
        }
    }

    // MARK: - Select people shows a tick and a letter at once (known issue #1719)

    /** Ann clashes on Monday; [asked] holds whom each plan was asked for. */
    private fun annClashes(asked: MutableList<List<String>>) = Saver(
        plan = { input ->
            asked += input.requests.map { it.personName!! }.distinct()
            plan(input, rows = if (input.requests.any { it.personId == "OP-1" }) listOf(clash(input, MONDAY)) else emptyList())
        },
        report = { BookingSaveReport(CONFIRMED) },
    )

    @Test
    fun ticksAndLettersDoNotPlanEverybodyAgain() = runTest(UnconfinedTestDispatcher()) {
        val asked = mutableListOf<List<String>>()
        val h = backgroundScope.harness(Source().apply { existing = listOf(b9) }, annClashes(asked))
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        advanceUntilIdle()
        val everybody = listOf(ann.name, max.name)
        assertEquals(listOf(everybody), asked)
        for (text in listOf("m", "ma", "max", "")) h.model.search(text)
        for (filter in PeopleFilter.entries) h.model.filter(filter)
        h.model.filter(PeopleFilter.ALL)
        h.model.trade("Joiner")
        h.model.trade("")
        advanceUntilIdle()
        assertEquals("no letter or filter asks for a plan", listOf(everybody), asked)
        h.model.togglePicked(max.key)
        h.model.search("x")
        h.model.search("")
        advanceUntilIdle()
        assertEquals("a tick asks for the ticked alone", listOf(everybody, listOf(max.name)), asked)
        assertTrue(h.model.picker.value!!.canSave)
        h.model.togglePicked(ann.key)
        advanceUntilIdle()
        assertEquals(listOf(everybody, listOf(max.name), everybody), asked)
        assertFalse(h.model.picker.value!!.canSave)
        // A row answered changes the plan itself: asked again, for everybody and for the ticked.
        h.model.decide(ScheduleBookingModel.requestId(ann.key, MONDAY), BookingConflictDecision.CONFIRM)
        advanceUntilIdle()
        assertEquals(5, asked.size)
        assertTrue(h.model.picker.value!!.canSave)
    }

    @Test
    fun aTickAndALetterShowWhileThePlanIsStillAsked() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { existing = listOf(b9) }
        val h = backgroundScope.harness(source, annClashes(mutableListOf()))
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        advanceUntilIdle()
        fun shown() = h.model.picker.value!!.rows.map { it.person.name to it.selected }
        assertEquals(listOf(ann.name to false, max.name to false), shown())
        source.planHeld = CompletableDeferred()
        h.model.togglePicked(ann.key)
        advanceUntilIdle()
        assertEquals(listOf(ann.name to true, max.name to false), shown())
        // Her row was there before the tick, and stays; Save follows once her own plan is there.
        assertEquals(1, h.model.picker.value!!.rows.first().rows.size)
        assertTrue(h.model.picker.value!!.canSave)
        h.model.search("ann")
        advanceUntilIdle()
        assertEquals(listOf(ann.name to true), shown())
        source.planHeld!!.complete(Unit)
        advanceUntilIdle()
        assertFalse(h.model.picker.value!!.canSave)
        assertEquals("ann", h.model.picker.value!!.search)
    }

    /** "Couldn't load the rules" is not kept: the next letter asks for the plan again. */
    @Test
    fun withNoAnswerTheNextLetterAsksForThePlanAgain() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { answers = false }
        val h = backgroundScope.harness(source, noClash())
        h.model.ready()
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.openPicker()
        advanceUntilIdle()
        assertTrue(h.model.picker.value!!.planUnavailable)
        source.answers = true
        h.model.search("a")
        advanceUntilIdle()
        assertFalse(h.model.picker.value!!.planUnavailable)
        assertTrue(h.model.picker.value!!.canSave)
    }

    /** Opened again: the page waits for its own answer, never showing the last opening's. */
    @Test
    fun selectPeopleOpenedAgainStartsAfresh() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { existing = listOf(b9) }
        val h = backgroundScope.harness(source, annClashes(mutableListOf()))
        choose(h, listOf(MONDAY), listOf(max))
        assertNull(h.model.picker.value)
        source.planHeld = CompletableDeferred()
        h.model.openPicker()
        advanceUntilIdle()
        assertNull(h.model.picker.value)
        source.planHeld!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(false, true), h.model.picker.value!!.rows.map { it.selected })
    }

    // MARK: - Quick taps, with a rulebook that answers late (known issue #1718)

    @Test
    fun twoDaysTappedQuicklyAreBothChosen() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "bookingDaysMixWeekdayAndWeekend")
        val h = backgroundScope.harness(Source(), noClash(), engine = rules)
        h.model.ready()
        rules.holds()
        h.model.toggleDay(MONDAY)
        h.model.toggleDay(TUESDAY)
        rules.answers()
        advanceUntilIdle()
        assertEquals(listOf(MONDAY, TUESDAY), h.model.ready().selectedDays)
    }

    /** Each is allowed alone: the second must be asked about together with the first. */
    @Test
    fun aWeekdayAndAWeekendDayTappedQuicklyKeepOnlyTheFirst() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "bookingDaysMixWeekdayAndWeekend")
        val h = backgroundScope.harness(Source(), noClash(), engine = rules)
        h.model.ready()
        rules.holds()
        h.model.toggleDay(MONDAY)
        h.model.toggleDay(SATURDAY)
        rules.answers()
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), h.model.ready().selectedDays)
        assertEquals(ScheduleAlert.DateSelection("Weekends cannot be booked alongside Weekdays. Make your weekday booking first then weekend separately."), h.model.alert.value)
    }

    @Test
    fun aDayTappedOffWhileAQuickSelectIsAnsweredStaysOff() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "scheduleQuickSelectDays")
        val h = backgroundScope.harness(Source(), noClash(), engine = rules)
        val today = h.model.ready().quickOptions.first { it.days == 1 }
        rules.holds()
        h.model.quickSelect(today)
        h.model.toggleDay(MONDAY)
        rules.answers()
        advanceUntilIdle()
        assertEquals(emptyList<String>(), h.model.ready().selectedDays)
    }

    @Test
    fun hoursPickedWhileADayIsAnsweredStay() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "bookingDaysMixWeekdayAndWeekend")
        val h = backgroundScope.harness(Source(), noClash(), engine = rules)
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        // Double time and no break: hours whose figures are recorded.
        h.model.openSheet().first.apply { pickRate(2.0); advanceUntilIdle(); setBreak(false); save() }
        advanceUntilIdle()
        assertEquals(WizardSlot.CUSTOM, h.model.ready().slot)
        rules.holds()
        h.model.toggleDay(TUESDAY)
        h.model.selectSlot(WizardSlot.FULL_DAY)
        rules.answers()
        advanceUntilIdle()
        assertEquals(listOf(MONDAY, TUESDAY), h.model.ready().selectedDays)
        assertEquals(WizardSlot.FULL_DAY, h.model.ready().slot)
    }

    /** "Full day" is on for the Monday still drawn, but not offered on the Saturday tapped since: Saturday keeps its own hours. */
    @Test
    fun aSlotNotOfferedOnTheDaysTappedSinceLeavesTheirHours() = runTest(UnconfinedTestDispatcher()) {
        // Only the page is drawn from this one: while it is held, the page stays as it was.
        val rules = LateRulebook(engine(), "SCHEDULE_QUICK_SELECT_OPTIONS")
        val h = backgroundScope.harness(Source(), noClash(), engine = rules)
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.selectSlot(WizardSlot.CUSTOM)
        advanceUntilIdle()
        // Double time and no break: hours whose figures are recorded.
        h.model.openSheet().first.apply { pickRate(2.0); advanceUntilIdle(); setBreak(false); save() }
        advanceUntilIdle()
        val drawn = h.model.ready()
        assertTrue(WizardSlotUi(WizardSlot.FULL_DAY, true) in drawn.slots)
        rules.holds()
        h.model.toggleDay(MONDAY)
        h.model.toggleDay(SATURDAY)
        advanceUntilIdle()
        assertEquals("the page has not followed yet", drawn, h.model.ready())
        h.model.selectSlot(WizardSlot.FULL_DAY)
        rules.answers()
        advanceUntilIdle()
        val ui = h.model.ready()
        assertEquals(listOf(SATURDAY), ui.selectedDays)
        assertEquals(WizardSlot.CUSTOM, ui.slot)
        assertEquals("07:30" to "13:00", ui.customTimes)
        assertNull(ui.blocked)
    }

    /** The Hours sheet is for the days tapped before it, and two quick taps open one. */
    @Test
    fun theHoursSheetOpensWithTheDayTappedJustBefore() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "bookingDaysMixWeekdayAndWeekend")
        val h = backgroundScope.harness(Source(), noClash(), engine = rules)
        choose(h, listOf(MONDAY), listOf(ann))
        rules.holds()
        h.model.toggleDay(TUESDAY)
        h.model.openHours()
        assertNull(h.model.sheet.value)
        rules.answers()
        advanceUntilIdle()
        val sheet = h.model.sheet.value
        assertEquals(listOf(MONDAY, TUESDAY), h.model.ready().selectedDays)
        assertTrue(h.model.openSheet().second.perDay)
        h.model.openHours()
        advanceUntilIdle()
        assertTrue(sheet === h.model.sheet.value)
    }

    /** "Add people" right after the first day: not "Select dates first". */
    @Test
    fun addPeopleRightAfterADayWaitsForIt() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "bookingDaysMixWeekdayAndWeekend")
        val h = backgroundScope.harness(Source(), noClash(), engine = rules)
        h.model.ready()
        rules.holds()
        h.model.toggleDay(MONDAY)
        h.model.openPicker()
        rules.answers()
        advanceUntilIdle()
        assertNull(h.model.alert.value)
        assertNotNull(h.model.picker.value)
    }

    @Test
    fun confirmNeverBooksWithoutTheDayTappedJustBefore() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val rules = LateRulebook(engine(), "bookingDaysMixWeekdayAndWeekend")
        val h = backgroundScope.harness(Source(), saver, engine = rules)
        choose(h, listOf(MONDAY), listOf(ann))
        rules.holds()
        h.model.toggleDay(TUESDAY)
        h.model.confirm()
        rules.answers()
        advanceUntilIdle()
        assertTrue(saver.saved.isEmpty())
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(listOf(MONDAY, TUESDAY), saver.saved.single().requests.map { it.dayKey })
    }

    /** A day tapped while the booking is being saved, and answered after it: the days the save cleared do not come back. */
    @Test
    fun aDayAnsweredAfterTheSaveBringsNoneOfTheSavedDaysBack() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "bookingDaysMixWeekdayAndWeekend")
        val saver = noClash().apply { hold = CompletableDeferred() }
        val h = backgroundScope.harness(Source(), saver, engine = rules)
        choose(h, listOf(MONDAY), listOf(ann))
        h.model.confirm()
        rules.holds()
        h.model.toggleDay(TUESDAY)
        saver.hold!!.complete(Unit)
        advanceUntilIdle()
        rules.answers()
        advanceUntilIdle()
        assertEquals(emptyList<String>(), h.model.ready().selectedDays)
    }

    @Test
    fun twoQuickTapsOnTheMonthArrowMoveTwoMonths() = runTest(UnconfinedTestDispatcher()) {
        val months = LateRulebook(PlainCalendarRules, "clampMonthDayInZone")
        val h = backgroundScope.harness(Source(), noClash(), calendarRules = months)
        assertEquals("December 2026", h.model.ready().month?.title)
        months.holds()
        h.model.showMonth(1)
        h.model.showMonth(1)
        months.answers()
        advanceUntilIdle()
        assertEquals("February 2027", h.model.ready().month?.title)
    }

    /** The calendar's rulebook, with no answer while [answers] is false. */
    private class Quiet(private val rules: RulebookEngine) : RulebookEngine by rules {
        var answers = false
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            if (answers) rules.call(function, args, memo) else RuleAnswer.NoAnswer(function)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
            if (answers) rules.batch(calls) else calls.map { RuleAnswer.NoAnswer(it.function) }
    }

    /** Known issue #792: Try again on the calendar card draws the month. */
    @Test
    fun tryAgainDrawsTheMonth() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        val rules = Quiet(engine())
        val h = backgroundScope.harness(Source(), noClash(), calendarRules = rules, asked = retries.asked)
        assertNull(h.model.ready().month)
        rules.answers = true
        retries.askAndWait()
        runCurrent()
        assertEquals("December 2026", h.model.ready().month?.title)
    }
}
