package us.projectplanner.android.ui.booklabour

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackHaptic
import us.projectplanner.android.ui.feedback.FeedbackPlaying
import us.projectplanner.android.data.BookLabourCandidate
import us.projectplanner.android.data.BookLabourDraftSet
import us.projectplanner.android.data.BookLabourLeaveCover
import us.projectplanner.android.data.BookLabourLocation
import us.projectplanner.android.data.BookLabourPlace
import us.projectplanner.android.data.BookLabourSnapshot
import us.projectplanner.android.data.BookLabourSource
import us.projectplanner.android.data.BookLabourState
import us.projectplanner.android.data.BookingRequestResult
import us.projectplanner.android.data.BookingSaveExisting
import us.projectplanner.android.data.BookingSaveInput
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.data.BookingSaveRequest
import us.projectplanner.android.data.BookingSaving
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookLabourDraft
import us.projectplanner.android.rulebook.BookLabourQuickSlot
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.BookingSavePlanRow
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.MultiPersonBookingBlock
import us.projectplanner.android.rulebook.PersonDayHours
import us.projectplanner.android.rulebook.PersonDayHoursLine
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Book labour without Android (S7; iOS `BookLabourFlowView`): the list's states, single and multi-select, Other's gate,
 * the job checks, the slot, "Check these days" and what each save does. The rulebook is a canned engine (the words the
 * model asks for by name) and the source and saver are scripted: BookLabourData and BookingSaver are covered against
 * the real rulebook on a phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookLabourModelTest {
    /** Answers by function or constant name; anything else answers nothing, as a broken engine would. */
    private class Canned(
        /** `secondBookingPrompt`'s answer (Book yourself in asks it on a one-day save); null: no answer. */
        val prompt: JsonElement? = ASK_NOTHING,
    ) : RulebookEngine {
        /** The clock page: `customHoursTimesError`'s refusal for (start, end) and `customHoursBreakWarning`'s words (null: none). */
        var timesError: String? = null
        var timesErrorFor: (String, String) -> String? = { _, _ -> timesError }
        var breakWarning: String? = null
        val breakAsked = mutableListOf<JsonObject>()
        val promptInputs = mutableListOf<JsonObject>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private val values: Map<String, JsonElement> = mapOf(
            "MULTI_PERSON_ALREADY_BOOKED_REMOVE_LABEL" to JsonPrimitive("Remove"),
            "BOOKING_CONFLICTS_HEADING" to JsonPrimitive("Check these days"),
            "BOOKING_REPLACE_LABEL" to JsonPrimitive("Replace"),
            "BOOKING_REPLACE_HELP" to JsonPrimitive("Replace help"),
            "BOOKING_REPLACE_CHOSEN_TEXT" to JsonPrimitive("Will replace"),
            "BOOKING_ALREADY_BOOKED_LABEL" to JsonPrimitive("Already booked"),
            "BOOKING_TIME_SLOTS" to JsonArray(listOf("FULL DAY", "AM", "PM", "CUSTOM HOURS").map(::JsonPrimitive)),
            "offlineAvailability" to JsonPrimitive("onlineOnly"),
            "timesheetChangeDayLabel" to JsonPrimitive("Wed 16 Dec"),
            "WEEKEND_WEEKDAY_MIX_MESSAGE" to JsonPrimitive(MIX),
            "SECOND_BOOKING_ADD_LABEL" to JsonPrimitive("Add booking"),
            "SECOND_BOOKING_CANCEL_LABEL" to JsonPrimitive("Cancel"),
            "bookingClashRowText" to JsonObject(mapOf(
                "lines" to JsonArray(listOf(JsonPrimitive("AM · C1 One"))),
                "detail" to JsonPrimitive("Already booked · AM · C1 One"),
            )),
        )
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when (function) {
            "secondBookingPrompt" -> {
                promptInputs += args.first() as JsonObject
                prompt?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(function)
            }
            "namedSlotKind" -> RuleAnswer.Value(JsonPrimitive(if ((args.firstOrNull() as? JsonPrimitive)?.content == "CUSTOM HOURS") "CUSTOM" else "NAMED"))
            "customHoursTimesError" -> RuleAnswer.Value(
                timesErrorFor((args[0] as JsonPrimitive).content, (args[1] as JsonPrimitive).content)?.let(::JsonPrimitive) ?: JsonNull,
            )
            "customHoursBreakWarning" -> {
                breakAsked += args[2] as JsonObject
                RuleAnswer.Value(breakWarning?.let(::JsonPrimitive) ?: JsonNull)
            }
            "bookingHoursBreakdownDays" -> RuleAnswer.Value(JsonNull)
            // The wheels stand where the times are (nothing between quarter hours here), but 24:00 is 23:45 and
            // `midnightFinish` (1.166.0; core:rulebook BookingWizardHoursRulesTest asks the real engine).
            "bookingWheelTimes" -> {
                val midnight = args[1] == JsonPrimitive("24:00")
                RuleAnswer.Value(JsonObject(mapOf(
                    "start" to args[0], "end" to if (midnight) JsonPrimitive("23:45") else args[1],
                    "startMoved" to JsonPrimitive(false), "endMoved" to JsonPrimitive(midnight), "midnightFinish" to JsonPrimitive(midnight),
                )))
            }
            else -> values[function]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(function)
        }
        override suspend fun batch(calls: List<RuleCall>) = calls.map { c -> values[c.function]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(c.function) }
    }

    private val session = Session("u1", "sam@x.test", "o1", "Acme", "Europe/London", "admin", obj("id" to "u1"), obj())

    private val ann = BookLabourCandidate("U-ANN", "Ann Ay", listOf("Operative"), "Joiner", labour = true, labourPersonId = "OP-1", personIds = listOf("U-ANN", "OP-1"))
    private val max = BookLabourCandidate("U-MAX", "Max Mo", listOf("Manager"), null, labour = false, labourPersonId = null, personIds = listOf("U-MAX"))
    private val job = obj("id" to "job-1", "jobNumber" to "C1", "siteName" to "One")
    private val office = BookLabourLocation("office", "Office", "office", null)

    private fun snapshot(candidates: List<BookLabourCandidate> = listOf(ann, max)) = BookLabourSnapshot(
        dayKey = DAY,
        dayLine = "Wednesday 16 Dec",
        now = 0L,
        organization = obj(),
        settings = obj("payrollPolicy" to obj(), "payrollPolicyState" to obj()),
        candidates = candidates,
        locations = listOf(office),
        projects = listOf(job),
        smallWorks = emptyList(),
        viewer = obj(),
        users = emptyList(),
        operatives = emptyList(),
        managers = emptyList(),
        jobs = listOf(job),
        labour = Live.Rows(emptyList(), fromCache = false, failedSources = 0),
        schedule = Live.Rows(emptyList(), fromCache = false, failedSources = 0),
        leave = emptyList(),
        storedUsers = emptyList(),
        storedOperatives = emptyList(),
    )

    private class Source(snapshot: BookLabourSnapshot) : BookLabourSource {
        val state = MutableStateFlow<BookLabourState>(BookLabourState.Ready(snapshot))
        var other: Boolean? = true
        var blocks: (List<BookLabourCandidate>) -> List<MultiPersonBookingBlock>? = { emptyList() }
        var coverage: Boolean? = true
        /** `allowedTimeSlotsOnDay` over every day (the data layer keeps the slots every day offers). */
        var offered: List<String>? = listOf("FULL DAY", "AM", "PM", "CUSTOM")
        var mixed: Boolean? = false
        val inputs = mutableListOf<Triple<BookLabourPlace, ScheduleHoursChoice, Map<String, String>>>()
        /** What the clock page asked `bookLabourOperativeDraft` for (person, hours set); [draftAnswers] false: no answer. */
        val draftAsks = mutableListOf<Pair<String, BookLabourDraftSet?>>()
        var draftAnswers = true
        /** The hours the rulebook opens the clock page on. */
        var opens = BookLabourDraftSet("07:30", "16:00", breakRemoved = false)
        /** How long the rulebook takes to answer the draft (virtual time): a slow phone. */
        var draftDelayMs = 0L
        override fun state(): Flow<BookLabourState> = state
        override suspend fun operativeDraft(snapshot: BookLabourSnapshot, person: BookLabourCandidate, set: BookLabourDraftSet?): BookLabourDraft? {
            draftAsks += person.userId to set
            if (draftDelayMs > 0) delay(draftDelayMs)
            if (!draftAnswers) return null
            return Drafts.draft(set ?: opens)
        }
        override suspend fun otherAllowed(snapshot: BookLabourSnapshot, userIds: List<String>) = other
        override suspend fun slots(snapshot: BookLabourSnapshot) = offered
        override suspend fun daysMixed(snapshot: BookLabourSnapshot) = mixed
        override suspend fun weekendNotes(snapshot: BookLabourSnapshot) = emptyList<String>()
        override suspend fun prefill(snapshot: BookLabourSnapshot) = "07:30" to "16:00"
        override suspend fun covered(snapshot: BookLabourSnapshot) = coverage
        override suspend fun blocks(snapshot: BookLabourSnapshot, people: List<BookLabourCandidate>) = if (people.size < 2) emptyList() else blocks(people)
        override suspend fun search(jobs: List<JsonObject>, query: String) = jobs.filter { (it["siteName"] as JsonPrimitive).content.contains(query, ignoreCase = true) }
        override suspend fun locality(job: JsonObject) = "Leeds"
        override suspend fun input(
            snapshot: BookLabourSnapshot,
            session: Session,
            people: List<BookLabourCandidate>,
            place: BookLabourPlace,
            hours: ScheduleHoursChoice,
            decisions: Map<String, String>,
            saver: BookingSaving,
        ): BookingSaveInput {
            inputs += Triple(place, hours, decisions)
            return BookingSaveInput(
                // One request per person and day, as BookLabourData builds them (Book yourself in's several days).
                requests = snapshot.dayKeys.flatMap { day -> people.map { p -> day to p } }.map { (day, p) ->
                    BookingSaveRequest(
                        BookLabourModel.requestId(p.userId, day), if (p.labour && place.job != null) "bookings" else "managerSiteBookings",
                        p.labourPersonId ?: p.userId, p.personIds, p.name, day, hours.timeSlot,
                        workStartTime = hours.start, workEndTime = hours.end, isBreakRemoved = hours.breakRemoved,
                        locationType = place.locationType, locationId = place.job?.let { (it["id"] as JsonPrimitive).content },
                    )
                },
                existing = listOf(BookingSaveExisting("B-9", "bookings", "OP-1", DAY, "AM", null, null, locationId = "job-1", mayDelete = true)),
                decisions = decisions,
                booker = session.user,
            )
        }
    }

    /** The rulebook's draft for [set] as the fixtures word it: one "Full day" button, the break toggle, the three lines. */
    private object Drafts {
        fun draft(set: BookLabourDraftSet) = BookLabourDraft(
            choice = JsonObject(mapOf(
                "timeSlot" to JsonPrimitive("CUSTOM_HOURS"),
                "workStartTime" to JsonPrimitive(set.start),
                "workEndTime" to JsonPrimitive(set.end),
                "isBreakRemoved" to JsonPrimitive(set.breakRemoved),
                "otMultiplierOverride" to JsonNull,
            )),
            start = set.start,
            end = set.end,
            isBreakRemoved = set.breakRemoved,
            quickSlots = listOf(BookLabourQuickSlot("full_day", "Full day", "07:30", "16:00")),
            showBreakToggle = true,
            hours = PersonDayHours(
                existingHours = 0.0,
                newHours = 8.0,
                totalHours = 8.0,
                lines = listOf(
                    PersonDayHoursLine("existing", "Existing booked", "0h"),
                    PersonDayHoursLine("new", "New booking", "8h"),
                    PersonDayHoursLine("total", "Total booked", "8h"),
                ),
                shortfall = if (set.end == "16:00") null else JsonObject(mapOf("label" to JsonPrimitive("Short of a full Wednesday (07:30–16:00)"), "value" to JsonPrimitive("1h"))),
            ),
        )
    }

    private class Saver(var plan: (BookingSaveInput) -> BookingSavePlan?, var report: (BookingSaveInput) -> BookingSaveReport) : BookingSaving {
        val saved = mutableListOf<BookingSaveInput>()
        override suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String?) = plan(input)
        override suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String): Answered<BookingSaveExisting>? = null
        override suspend fun save(session: Session, input: BookingSaveInput): BookingSaveReport {
            saved += input
            return report(input)
        }
    }

    private fun plan(rows: List<BookingSavePlanRow> = emptyList(), blocks: List<MultiPersonBookingBlock> = emptyList()) = BookingSavePlan(
        canBook = rows.all { it.resolved } && blocks.isEmpty(),
        rows = rows,
        unresolvedRequestIds = rows.filter { !it.resolved }.map { it.requestId },
        blocks = blocks,
        create = emptyList(),
        skipSame = emptyList(),
        droppedDays = emptyList(),
        replace = emptyList(),
        bookedBy = "Sam",
        bookingGroupId = null,
        everyClashingDayDropped = false,
    )

    /** Ann's clash with B-9, decided as [input] says. */
    private fun clash(input: BookingSaveInput): BookingSavePlanRow {
        val id = BookLabourModel.requestId(ann.userId, DAY)
        val decision = input.decisions[id]
        return BookingSavePlanRow(id, "OP-1", DAY, listOf("B-9"), emptyList(), replaceOffered = false, replaceRefs = emptyList(), decision = decision, resolved = decision != null)
    }

    private fun noClash() = Saver(plan = { plan() }, report = { BookingSaveReport(CONFIRMED) })

    private class Harness(val model: BookLabourModel, val closed: MutableList<Boolean>)

    private fun CoroutineScope.harness(source: Source, saver: Saver): Harness {
        val closed = mutableListOf<Boolean>()
        val model = BookLabourModel(Canned(), source, saver, session, MutableStateFlow(true), this) { closed += it }
        model.start()
        return Harness(model, closed)
    }

    private suspend fun BookLabourModel.ready(): BookLabourUi.Ready = ui.first { it is BookLabourUi.Ready } as BookLabourUi.Ready

    // MARK: - Step 1

    @Test
    fun listsTheDaysPeopleWithTheirChips() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(snapshot()), noClash())
        val ui = h.model.ready()
        assertEquals(BookLabourList.LIST, ui.list)
        assertEquals(BookLabourStep.People, ui.step)
        assertEquals(listOf("Ann Ay", "Max Mo"), ui.people.map { it.name })
        // The rulebook's chips (`personRoleChips`), as given.
        assertEquals(listOf(listOf("Operative"), listOf("Manager")), ui.people.map { it.roleChips })
        assertEquals("Wednesday 16 Dec", ui.dayLine)
        assertFalse(ui.multiSelect)
    }

    @Test
    fun nobodySaysEveryoneIsBooked() = runTest(UnconfinedTestDispatcher()) {
        val empty = Source(snapshot(candidates = emptyList()))
        assertEquals(BookLabourList.EMPTY, backgroundScope.harness(empty, noClash()).model.ready().list)
    }

    @Test
    fun theGateAndNoAnswerAreTheirOwnStates() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        source.state.value = BookLabourState.NotAllowed
        val h = backgroundScope.harness(source, noClash())
        advanceUntilIdle()
        assertEquals(BookLabourUi.NotAllowed, h.model.ui.value)
        source.state.value = BookLabourState.RulesUnavailable
        advanceUntilIdle()
        assertEquals(BookLabourUi.RulesUnavailable, h.model.ui.value)
        // A viewer whose warning scope cannot list unbooked labour (`warningScopeListsUnbookedLabour` false).
        source.state.value = BookLabourState.NoAccess
        advanceUntilIdle()
        assertEquals(BookLabourUi.NoAccess, h.model.ui.value)
    }

    @Test
    fun aTapBooksThatPersonAndBackReturns() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(snapshot()), noClash())
        h.model.ready()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        var ui = h.model.ready()
        assertEquals(BookLabourStep.Destination, ui.step)
        assertEquals(listOf("Ann Ay"), ui.party.map { it.name })
        assertTrue(ui.otherEnabled)
        h.model.back()
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals(BookLabourStep.People, ui.step)
        h.model.back()
        assertEquals(listOf(false), h.closed)
    }

    @Test
    fun multiSelectTicksSelectsAllAndClears() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(snapshot()), noClash())
        h.model.ready()
        h.model.toggleMultiSelect()
        advanceUntilIdle()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        var ui = h.model.ready()
        assertEquals(BookLabourStep.People, ui.step)
        assertEquals(1, ui.selectedCount)
        assertTrue(ui.continueEnabled)
        h.model.selectAll()
        advanceUntilIdle()
        ui = h.model.ready()
        assertTrue(ui.allSelected)
        h.model.selectAll()
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals(0, ui.selectedCount)
        assertFalse(ui.continueEnabled)
        // Turning multi-select off clears the ticks.
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        h.model.toggleMultiSelect()
        advanceUntilIdle()
        assertEquals(0, h.model.ready().selectedCount)
    }

    @Test
    fun continueWaitsWhileSomeoneTickedIsAlreadyBookedOrTheCheckHasNoAnswer() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        source.blocks = { listOf(MultiPersonBookingBlock(max.userId, max.name, listOf(DAY), "Already booked that day")) }
        val h = backgroundScope.harness(source, noClash())
        h.model.ready()
        h.model.toggleMultiSelect()
        advanceUntilIdle()
        h.model.selectAll()
        advanceUntilIdle()
        var ui = h.model.ready()
        assertEquals(listOf("Max Mo"), ui.continueBlocks?.map { it.name })
        assertFalse(ui.continueEnabled)
        h.model.continueWithSelected()
        advanceUntilIdle()
        assertEquals(BookLabourStep.People, h.model.ready().step)
        h.model.untick(max.userId)
        advanceUntilIdle()
        ui = h.model.ready()
        assertTrue(ui.continueEnabled)
        source.blocks = { null }
        h.model.tapPerson(max.userId)
        advanceUntilIdle()
        ui = h.model.ready()
        assertNull(ui.continueBlocks)
        assertFalse(ui.continueEnabled)
    }

    // MARK: - Where

    @Test
    fun otherIsOffWhenTheRulebookSaysNo() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        source.other = false
        val h = backgroundScope.harness(source, noClash())
        h.model.ready()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        val ui = h.model.ready()
        assertFalse(ui.otherEnabled)
        assertEquals(OtherNote.NOT_ALLOWED, ui.otherNote)
        h.model.openOther()
        advanceUntilIdle()
        assertEquals(BookLabourStep.Destination, h.model.ready().step)
    }

    @Test
    fun theJobListSearchesThroughTheRulebook() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(snapshot()), noClash())
        h.model.ready()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        var ui = h.model.ready()
        assertEquals(listOf("C1"), ui.jobs.map { it.jobNumber })
        assertEquals("Leeds", ui.jobs.single().locality)
        h.model.search("zzz")
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals(emptyList<BookLabourJobUi>(), ui.jobs)
        assertEquals(1, ui.jobsTotal)
    }

    @Test
    fun aLabourPersonWithNoCatalogueRowCannotBeBookedOntoAJob() = runTest(UnconfinedTestDispatcher()) {
        val noRow = ann.copy(labourPersonId = null)
        val h = backgroundScope.harness(Source(snapshot(candidates = listOf(noRow, max))), noClash())
        h.model.ready()
        h.model.tapPerson(noRow.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        assertEquals(BookLabourAlert.NoOperative(one = true), h.model.alert.value)
        assertTrue(h.model.ready().step is BookLabourStep.Jobs)
    }

    // MARK: - Save

    @Test
    fun aSlotBooksThePartyAndClosesTheScreen() = runTest(UnconfinedTestDispatcher()) {
        // Someone not booked as labour, onto a job: the slot buttons (iOS `pickSlotManager`).
        val source = Source(snapshot())
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        h.model.ready()
        h.model.tapPerson(max.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        val ui = h.model.ready()
        assertTrue(ui.step is BookLabourStep.Slot)
        assertEquals(listOf("FULL DAY", "AM", "PM"), ui.slots.map { it.value })
        assertEquals("C1 One", ui.placeTitle)
        assertTrue(source.draftAsks.isEmpty())
        h.model.pickSlot("AM")
        advanceUntilIdle()
        assertEquals(1, saver.saved.size)
        val (place, hours, _) = source.inputs.last()
        assertEquals("project", place.locationType)
        assertEquals("projects", place.jobCollection)
        assertEquals(ScheduleHoursChoice("AM"), hours)
        assertEquals("managerSiteBookings", saver.saved.single().requests.single().collection)
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun severalPeopleOntoAJobGetTheSlotButtons() = runTest(UnconfinedTestDispatcher()) {
        // iOS: "Multiple people use the same Full Day / AM / PM / Custom buttons for everyone."
        val source = Source(snapshot())
        val h = backgroundScope.harness(source, noClash())
        h.model.ready()
        h.model.toggleMultiSelect()
        advanceUntilIdle()
        h.model.selectAll()
        advanceUntilIdle()
        h.model.continueWithSelected()
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        assertTrue(h.model.ready().step is BookLabourStep.Slot)
        assertTrue(source.draftAsks.isEmpty())
    }

    @Test
    fun anOtherPlaceBooksAManagerScheduleBooking() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        h.model.ready()
        h.model.tapPerson(max.userId)
        advanceUntilIdle()
        h.model.openOther()
        advanceUntilIdle()
        assertEquals(listOf(office), h.model.ready().locations)
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        val request = saver.saved.single().requests.single()
        assertEquals("managerSiteBookings", request.collection)
        assertEquals("office", request.locationType)
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun aClashOpensCheckTheseDaysAndBooksOnceDecided() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val saver = Saver(plan = { plan(listOf(clash(it))) }, report = { BookingSaveReport(CONFIRMED) })
        val h = backgroundScope.harness(source, saver)
        h.model.ready()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        // One operative: the clock page; its Save books the draft's hours.
        assertTrue(h.model.ready().step is BookLabourStep.Clock)
        h.model.clockSave()
        advanceUntilIdle()
        var check = h.model.check.value
        assertNotNull(check)
        check!!
        assertEquals(listOf("Ann Ay"), check.rows.map { it.personName })
        assertEquals("Already booked · AM · C1 One", check.rows.single().clashDetail)
        assertFalse(check.canBook)
        // Replace is online only in this canned rulebook, and the phone is online.
        assertTrue(check.replaceEnabled)
        assertTrue(saver.saved.isEmpty())
        val id = BookLabourModel.requestId(ann.userId, DAY)
        h.model.decide(id, BookingConflictDecision.CONFIRM)
        advanceUntilIdle()
        check = h.model.check.value!!
        assertTrue(check.canBook)
        h.model.bookChecked()
        advanceUntilIdle()
        assertNull(h.model.check.value)
        assertEquals(mapOf(id to BookingConflictDecision.CONFIRM), saver.saved.single().decisions)
        assertEquals(listOf(true), h.closed)
    }

    /** The feedback played while [run] runs. */
    private suspend fun played(run: suspend () -> Unit): List<FeedbackEvent> {
        val events = mutableListOf<FeedbackEvent>()
        val before = Feedback.player
        Feedback.player = object : FeedbackPlaying {
            override fun play(event: FeedbackEvent) { events += event }
            override fun playHaptic(haptic: FeedbackHaptic) = Unit
            override fun soundsEnabled() = true
        }
        try { run() } finally { Feedback.player = before }
        return events
    }

    /** iOS `BookingConflictGate.runChoices`: the list that stops a save plays `warningShown`, once a save. */
    @Test
    fun checkTheseDaysPlaysTheWarningOnce() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { plan(listOf(clash(it))) }, report = { BookingSaveReport(CONFIRMED) })
        val h = backgroundScope.harness(Source(snapshot()), saver)
        val events = played {
            annOnTheJob(h)
            h.model.clockSave()
            advanceUntilIdle()
            assertNotNull(h.model.check.value)
            h.model.decide(BookLabourModel.requestId(ann.userId, DAY), BookingConflictDecision.CONFIRM)
            advanceUntilIdle()
        }
        assertEquals(1, events.count { it == FeedbackEvent.WARNING_SHOWN })
    }

    /** iOS `confirmingBreakWarning`: the clock page's unpaid-break prompt plays it; "Check these days" of that save does not. */
    @Test
    fun theClockPagesBreakPromptPlaysTheWarningOnceForTheSave() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned().apply { breakWarning = "These hours cover the unpaid break." }
        val saver = Saver(plan = { plan(listOf(clash(it))) }, report = { BookingSaveReport(CONFIRMED) })
        val model = BookLabourModel(engine, Source(snapshot()), saver, session, MutableStateFlow(true), backgroundScope) { }
        model.start()
        val events = played {
            annOnTheJob(Harness(model, mutableListOf()))
            model.clockSave()
            advanceUntilIdle()
            assertNotNull(model.breakAsk.value)
            model.confirmBreak()
            advanceUntilIdle()
            assertNotNull(model.check.value)
        }
        assertEquals(1, events.count { it == FeedbackEvent.WARNING_SHOWN })
    }

    @Test
    fun cancellingCheckTheseDaysSavesNothing() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { plan(listOf(clash(it))) }, report = { BookingSaveReport(CONFIRMED) })
        val h = backgroundScope.harness(Source(snapshot()), saver)
        h.model.ready()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        h.model.clockSave()
        advanceUntilIdle()
        h.model.cancelCheck()
        advanceUntilIdle()
        assertNull(h.model.check.value)
        assertTrue(saver.saved.isEmpty())
        assertTrue(h.model.ready().step is BookLabourStep.Clock)
        assertEquals(emptyList<Boolean>(), h.closed)
    }

    @Test
    fun thePartyIsCheckedAgainAtSave() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        h.model.ready()
        h.model.toggleMultiSelect()
        advanceUntilIdle()
        h.model.selectAll()
        advanceUntilIdle()
        h.model.continueWithSelected()
        advanceUntilIdle()
        h.model.openOther()
        advanceUntilIdle()
        h.model.pickLocation("office")
        advanceUntilIdle()
        // A booking arrives after Continue.
        source.blocks = { listOf(MultiPersonBookingBlock(max.userId, max.name, listOf(DAY), "Already booked that day")) }
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals(BookLabourAlert.Blocked(listOf("Max Mo"), "Already booked that day"), h.model.alert.value)
        assertTrue(saver.saved.isEmpty())
        assertFalse(h.model.ready().saving)
    }

    @Test
    fun nothingIsPlannedWhileTheDaysBookingsAreStillLoading() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        source.coverage = false
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        h.model.ready()
        h.model.tapPerson(max.userId)
        advanceUntilIdle()
        h.model.openOther()
        advanceUntilIdle()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.pickSlot("AM")
        advanceUntilIdle()
        assertEquals(BookLabourAlert.StillLoading, h.model.alert.value)
        assertTrue(source.inputs.isEmpty())
        assertTrue(saver.saved.isEmpty())
    }

    @Test
    fun pendingSyncShowsItsWordsAndItsOkCloses() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.PENDING_SYNC, "Booking saved — Pending sync", "Saved on this phone. Pending sync — the server has not confirmed it yet."), mapOf(BookLabourModel.requestId(max.userId, DAY) to BookingRequestResult.Pending(null))) })
        val h = backgroundScope.harness(Source(snapshot()), saver)
        bookMaxToTheOffice(h)
        val alert = h.model.alert.value as BookLabourAlert.Outcome
        assertEquals(BookingSaveOutcomeText.PENDING_SYNC, alert.report.outcome.kind)
        assertEquals(emptyList<Boolean>(), h.closed)
        h.model.alertDone(closes = alert.report.outcome.closesScreen)
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun aRefusedBookingShowsTheOutcomeAndItsOkCloses() = runTest(UnconfinedTestDispatcher()) {
        val refused = BookingRequestResult.NotSaved("Max is on leave")
        val problem = outcome(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Some bookings not saved", "Max is on leave")
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(problem, mapOf(BookLabourModel.requestId(max.userId, DAY) to refused)) })
        val h = backgroundScope.harness(Source(snapshot()), saver)
        bookMaxToTheOffice(h)
        val alert = h.model.alert.value as BookLabourAlert.Outcome
        assertEquals(problem, alert.report.outcome)
        assertEquals(emptyList<Boolean>(), h.closed)
        h.model.alertDone(closes = alert.report.outcome.closesScreen)
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun nothingToSaveKeepsItsMessage() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.NOTHING_TO_SAVE, "Nothing to save", "Nothing new to save. These people are already booked at these times.")) })
        val h = backgroundScope.harness(Source(snapshot()), saver)
        bookMaxToTheOffice(h)
        assertTrue(h.model.alert.value is BookLabourAlert.Outcome)
        assertEquals(emptyList<Boolean>(), h.closed)
    }

    private suspend fun TestScope.bookMaxToTheOffice(h: Harness) {
        h.model.ready()
        h.model.tapPerson(max.userId)
        advanceUntilIdle()
        h.model.openOther()
        advanceUntilIdle()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.pickSlot("AM")
        advanceUntilIdle()
    }

    @Test
    fun aSharedHalfDayGapOpensCustomHoursOnIt() = runTest(UnconfinedTestDispatcher()) {
        val covered = ann.copy(leaveCover = BookLabourLeaveCover("AM annual leave · book the PM 13:00–16:00", "13:00", "16:00"))
        val h = backgroundScope.harness(Source(snapshot(candidates = listOf(covered))), noClash())
        h.model.ready()
        h.model.tapPerson(covered.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        val sheet = h.model.sheet.value
        assertNotNull(sheet)
        assertEquals(ScheduleHoursChoice("CUSTOM HOURS", "13:00", "16:00"), sheet!!.input.initial)
        // Cancel shows the clock page (iOS `pickCustomOperative` goes back to `pickSlotOperative`).
        sheet.cancel()
        advanceUntilIdle()
        assertNull(h.model.sheet.value)
        assertTrue(h.model.ready().step is BookLabourStep.Clock)
    }

    @Test
    fun aPartySharingAGapOpensCustomHoursOverTheSlots() = runTest(UnconfinedTestDispatcher()) {
        val cover = BookLabourLeaveCover("AM annual leave · book the PM 13:00–16:00", "13:00", "16:00")
        val two = listOf(ann.copy(leaveCover = cover), max.copy(leaveCover = cover))
        val h = backgroundScope.harness(Source(snapshot(candidates = two)), noClash())
        h.model.ready()
        h.model.toggleMultiSelect()
        advanceUntilIdle()
        h.model.selectAll()
        advanceUntilIdle()
        h.model.continueWithSelected()
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        assertEquals(ScheduleHoursChoice("CUSTOM HOURS", "13:00", "16:00"), h.model.sheet.value!!.input.initial)
        h.model.sheet.value!!.cancel()
        advanceUntilIdle()
        assertTrue(h.model.ready().step is BookLabourStep.Slot)
    }

    // MARK: - The clock page (one operative on a job; iOS `pickSlotOperativeView`, P215)

    private suspend fun TestScope.annOnTheJob(h: Harness): BookLabourUi.Ready {
        h.model.ready()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        return h.model.ready()
    }

    @Test
    fun oneOperativeOntoAJobOpensTheClockPageOnTheRulebooksDraft() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val h = backgroundScope.harness(source, noClash())
        val ui = annOnTheJob(h)
        assertTrue(ui.step is BookLabourStep.Clock)
        assertNull(h.model.sheet.value)
        assertEquals(listOf("U-ANN" to null), source.draftAsks)
        val clock = ui.clock!!
        assertEquals("C1", clock.jobNumber)
        assertEquals("One", clock.siteName)
        assertEquals("C1 One", ui.placeTitle)
        assertEquals(listOf("Full day"), clock.quickSlots.map { it.label })
        assertEquals("07:30" to "16:00", clock.start to clock.end)
        assertEquals(7 * 60 + 30 to 16 * 60, clock.startMinutes to clock.endMinutes)
        assertTrue(clock.showBreakToggle)
        assertFalse(clock.breakRemoved)
        assertEquals(listOf("Existing booked: 0h", "New booking: 8h", "Total booked: 8h"), clock.lines.map { "${it.label}: ${it.value}" })
        assertNull(clock.shortfall)
        assertTrue(clock.saveEnabled)
    }

    @Test
    fun changingTheHoursAsksTheRulebookAgain() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val h = backgroundScope.harness(source, noClash())
        annOnTheJob(h)
        h.model.clockField(TimeField.END)
        advanceUntilIdle()
        assertEquals(TimeField.END, h.model.ready().clock!!.openField)
        h.model.clockEnd(15 * 60)
        advanceUntilIdle()
        assertEquals(BookLabourDraftSet("07:30", "15:00", breakRemoved = false), source.draftAsks.last().second)
        var clock = h.model.ready().clock!!
        assertEquals("15:00", clock.end)
        assertEquals("Short of a full Wednesday (07:30–16:00): 1h", clock.shortfall)
        h.model.clockBreak(true)
        advanceUntilIdle()
        assertEquals(BookLabourDraftSet("07:30", "15:00", breakRemoved = true), source.draftAsks.last().second)
        // "Full day" puts the rulebook's times back and keeps the break as set.
        h.model.clockQuick("full_day")
        advanceUntilIdle()
        assertEquals(BookLabourDraftSet("07:30", "16:00", breakRemoved = true), source.draftAsks.last().second)
        clock = h.model.ready().clock!!
        assertTrue(clock.breakRemoved)
        assertNull(clock.shortfall)
    }

    /** 24:00 is offered only while it is the finish (1.166.0, owner 24 Dec): a new booking's wheel ends at 23:45. */
    @Test
    fun theEndWheelOffersMidnightOnlyWhenItIsTheFinish() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val h = backgroundScope.harness(source, noClash())
        assertFalse(annOnTheJob(h).clock!!.midnightFinish)
        h.model.clockEnd(23 * 60 + 45)
        advanceUntilIdle()
        assertFalse(h.model.ready().clock!!.midnightFinish)
        h.model.clockEnd(24 * 60)
        advanceUntilIdle()
        val clock = h.model.ready().clock!!
        assertEquals(Triple("24:00", 24 * 60, true), Triple(clock.end, clock.endMinutes, clock.midnightFinish))
        h.model.clockSave()
        advanceUntilIdle()
        assertEquals("24:00", source.inputs.single().second.end)
    }

    /** A page that opened on 24:00 keeps offering it after another finish is picked, also when it is opened again. */
    @Test
    fun aPageThatOpenedOnMidnightKeepsOfferingIt() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot()).apply { opens = BookLabourDraftSet("16:00", "24:00", breakRemoved = false) }
        val h = backgroundScope.harness(source, noClash())
        assertEquals(24 * 60, annOnTheJob(h).clock!!.endMinutes)
        h.model.clockEnd(23 * 60)
        advanceUntilIdle()
        assertEquals(23 * 60 to true, h.model.ready().clock!!.let { it.endMinutes to it.midnightFinish })
        h.model.back()
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        assertEquals(23 * 60 to true, h.model.ready().clock!!.let { it.endMinutes to it.midnightFinish })
        h.model.clockEnd(24 * 60)
        advanceUntilIdle()
        assertEquals("24:00", h.model.ready().clock!!.end)
    }

    @Test
    fun saveBookingBooksTheDraftAsTheRulebookGivesIt() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        annOnTheJob(h)
        h.model.clockEnd(15 * 60)
        advanceUntilIdle()
        h.model.clockSave()
        advanceUntilIdle()
        val (place, hours, _) = source.inputs.single()
        assertEquals("job-1", place.job?.let { (it["id"] as JsonPrimitive).content })
        assertEquals(ScheduleHoursChoice("CUSTOM_HOURS", "07:30", "15:00", breakRemoved = false, rate = null), hours)
        assertEquals("bookings", saver.saved.single().requests.single().collection)
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun theUnpaidBreakWarningAsksBeforeSaving() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned().apply { breakWarning = "These hours cover the unpaid break." }
        val source = Source(snapshot())
        val saver = noClash()
        val closed = mutableListOf<Boolean>()
        val model = BookLabourModel(engine, source, saver, session, MutableStateFlow(true), backgroundScope) { closed += it }
        model.start()
        val h = Harness(model, closed)
        annOnTheJob(h)
        model.clockSave()
        advanceUntilIdle()
        assertEquals("These hours cover the unpaid break.", model.breakAsk.value)
        assertEquals("CUSTOM_HOURS", (engine.breakAsked.single()["timeSlot"] as JsonPrimitive).content)
        assertTrue(saver.saved.isEmpty())
        // "Go back": nothing is saved.
        model.cancelBreak()
        advanceUntilIdle()
        assertNull(model.breakAsk.value)
        assertTrue(saver.saved.isEmpty())
        // "Save anyway": booked once.
        model.clockSave()
        advanceUntilIdle()
        model.confirmBreak()
        advanceUntilIdle()
        model.confirmBreak()
        advanceUntilIdle()
        assertEquals(1, saver.saved.size)
        assertEquals(listOf(true), closed)
    }

    @Test
    fun timesTheRulebookRefusesCannotBeSaved() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned().apply { timesError = "End time must be after start time" }
        val source = Source(snapshot())
        val saver = noClash()
        val model = BookLabourModel(engine, source, saver, session, MutableStateFlow(true), backgroundScope) { }
        model.start()
        val ui = annOnTheJob(Harness(model, mutableListOf()))
        assertFalse(ui.clock!!.saveEnabled)
        model.clockSave()
        advanceUntilIdle()
        assertTrue(source.inputs.isEmpty())
        assertTrue(saver.saved.isEmpty())
    }

    @Test
    fun noDraftAnswerSaysTheRulesCouldNotLoad() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot()).apply { draftAnswers = false }
        val h = backgroundScope.harness(source, noClash())
        h.model.ready()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        assertEquals(BookLabourUi.RulesUnavailable, h.model.ui.value)
    }

    @Test
    fun theAdvancedEditorOpensTheHoursSheetOnTheClockPagesHours() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        annOnTheJob(h)
        h.model.clockBreak(true)
        advanceUntilIdle()
        h.model.clockAdvanced()
        advanceUntilIdle()
        val sheet = h.model.sheet.value!!
        assertEquals(ScheduleHoursChoice("CUSTOM HOURS", "07:30", "16:00", breakRemoved = true), sheet.input.initial)
        assertEquals("Ann Ay", sheet.input.personName)
        sheet.cancel()
        advanceUntilIdle()
        assertTrue(h.model.ready().step is BookLabourStep.Clock)
        assertTrue(saver.saved.isEmpty())
    }

    @Test
    fun backFromTheClockPageKeepsTheHoursForThatJob() = runTest(UnconfinedTestDispatcher()) {
        // iOS keeps a draft per job (`operativeDraftByProjectId`) while Book labour is open.
        val source = Source(snapshot())
        val h = backgroundScope.harness(source, noClash())
        annOnTheJob(h)
        h.model.clockEnd(15 * 60)
        advanceUntilIdle()
        h.model.back()
        advanceUntilIdle()
        assertTrue(h.model.ready().step is BookLabourStep.Jobs)
        h.model.pickJob("job-1")
        advanceUntilIdle()
        assertEquals(BookLabourDraftSet("07:30", "15:00", breakRemoved = false), source.draftAsks.last().second)
        assertEquals("15:00", h.model.ready().clock!!.end)
    }

    // MARK: - The clock page on a slow phone (taps before the page has redrawn)

    /** Moves the clock past [Source.draftDelayMs]: `advanceUntilIdle` does not wait for delayed work in `backgroundScope`, where the model runs. */
    private fun TestScope.slowPhoneAnswers() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    @Test
    fun saveRightAfterAChangeBooksTheNewHours() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        annOnTheJob(h)
        source.draftDelayMs = 1_000
        h.model.clockEnd(15 * 60)
        // Save before the page has redrawn on 15:00.
        h.model.clockSave()
        slowPhoneAnswers()
        assertEquals(ScheduleHoursChoice("CUSTOM_HOURS", "07:30", "15:00", breakRemoved = false, rate = null), source.inputs.single().second)
        assertEquals(1, saver.saved.size)
    }

    @Test
    fun twoQuickChangesKeepBoth() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val h = backgroundScope.harness(source, noClash())
        annOnTheJob(h)
        source.draftDelayMs = 1_000
        h.model.clockEnd(15 * 60)
        h.model.clockStart(8 * 60)
        slowPhoneAnswers()
        assertEquals(BookLabourDraftSet("08:00", "15:00", breakRemoved = false), source.draftAsks.last().second)
        assertEquals("08:00" to "15:00", h.model.ready().clock!!.let { it.start to it.end })
    }

    @Test
    fun refusedTimesAreNeverBookedEvenBeforeThePageRedraws() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned().apply { timesErrorFor = { start, end -> if (end <= start) "End time must be after start time" else null } }
        val source = Source(snapshot())
        val saver = noClash()
        val model = BookLabourModel(engine, source, saver, session, MutableStateFlow(true), backgroundScope) { }
        model.start()
        annOnTheJob(Harness(model, mutableListOf()))
        source.draftDelayMs = 1_000
        // 07:30 to 07:00: the page still shows the 16:00 it opened on, with Save booking on.
        model.clockEnd(7 * 60)
        model.clockSave()
        slowPhoneAnswers()
        assertTrue(source.inputs.isEmpty())
        assertTrue(saver.saved.isEmpty())
        assertFalse((model.ui.value as BookLabourUi.Ready).clock!!.saveEnabled)
    }

    @Test
    fun aSecondSaveTapBooksOnce() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        annOnTheJob(h)
        source.draftDelayMs = 1_000
        h.model.clockSave()
        h.model.clockSave()
        slowPhoneAnswers()
        assertEquals(1, saver.saved.size)
    }

    @Test
    fun aPersonBookedMeanwhileStaysOnTheirPage() = runTest(UnconfinedTestDispatcher()) {
        // The booking reached the phone's own listener: the list no longer has Ann, but the page she is booked on stays.
        val source = Source(snapshot())
        val saver = noClash()
        val h = backgroundScope.harness(source, saver)
        annOnTheJob(h)
        source.state.value = BookLabourState.Ready(snapshot(candidates = listOf(max)))
        advanceUntilIdle()
        val ui = h.model.ready()
        assertTrue(ui.step is BookLabourStep.Clock)
        assertEquals(listOf("Ann Ay"), ui.party.map { it.name })
        assertNotNull(ui.clock)
        h.model.clockSave()
        advanceUntilIdle()
        assertEquals("OP-1", saver.saved.single().requests.single().personId)
    }

    // MARK: - Book yourself in (My Schedule; iOS `ManagerSelfBookingLocationPickerSheet`)

    private val me = BookLabourCandidate("u1", "Sam Self", emptyList(), null, labour = false, labourPersonId = null, personIds = listOf("u1", "M-1"))

    private fun selfSnapshot(managed: Set<String> = setOf("job-1")) = snapshot(candidates = listOf(me)).copy(managedJobIds = managed)

    private fun CoroutineScope.selfHarness(source: Source, saver: Saver, engine: Canned = Canned()): Harness {
        val closed = mutableListOf<Boolean>()
        val model = BookLabourModel(engine, source, saver, session, MutableStateFlow(true), this, selfBooking = true) { closed += it }
        model.start()
        return Harness(model, closed)
    }

    @Test
    fun bookYourselfOpensOnWhereWithTheViewerAsTheParty() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.selfHarness(Source(selfSnapshot()), noClash())
        val ui = h.model.ready()
        assertTrue(ui.selfBooking)
        assertEquals(BookLabourStep.Destination, ui.step)
        assertEquals(listOf("Sam Self"), ui.party.map { it.name })
        assertEquals(listOf(office), ui.locations)
        assertEquals(listOf(BookYourselfJobUi("job-1", "C1 One", null, smallWorks = false)), ui.managedJobs)
        assertEquals(1, ui.projectsCount)
        assertEquals(0, ui.smallWorksCount)
        // Back on the first page closes it (nothing booked).
        h.model.back()
        assertEquals(listOf(false), h.closed)
    }

    @Test
    fun bookYourselfHidesCompanyLocationsWhenTheRuleSaysNo() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(selfSnapshot(managed = emptySet()))
        source.other = false
        val ui = backgroundScope.selfHarness(source, noClash()).model.ready()
        assertTrue(ui.locations.isEmpty())
        assertTrue(ui.managedJobs.isEmpty())
    }

    @Test
    fun bookYourselfOnOneOfMyJobsSavesAManagerScheduleBookingForTheViewer() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(selfSnapshot())
        val saver = noClash()
        val h = backgroundScope.selfHarness(source, saver)
        h.model.ready()
        h.model.pickManagedJob("job-1")
        advanceUntilIdle()
        val step = h.model.ready().step as BookLabourStep.Slot
        assertEquals("C1 One", step.place.title)
        assertEquals("project", step.place.locationType)
        assertEquals(BookLabourStep.Destination, step.back)
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        val request = saver.saved.single().requests.single()
        assertEquals("managerSiteBookings", request.collection)
        assertEquals("u1", request.personId)
        assertEquals("job-1", request.locationId)
        assertEquals("FULL DAY", request.timeSlot)
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun bookYourselfAtAPlaceReturnsToTheFirstPageOnBack() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.selfHarness(Source(selfSnapshot()), noClash())
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        assertTrue(h.model.ready().step is BookLabourStep.Slot)
        h.model.back()
        advanceUntilIdle()
        assertEquals(BookLabourStep.Destination, h.model.ready().step)
        assertTrue(h.closed.isEmpty())
    }

    @Test
    fun bookLabourIgnoresMyJobsAndKeepsItsOwnSteps() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(selfSnapshot()), noClash())
        val ui = h.model.ready()
        assertFalse(ui.selfBooking)
        assertEquals(BookLabourStep.People, ui.step)
        assertTrue(ui.managedJobs.isEmpty())
        h.model.pickManagedJob("job-1")
        advanceUntilIdle()
        assertEquals(BookLabourStep.People, h.model.ready().step)
    }

    // MARK: - Book yourself in on several days (My Schedule's "Book more than one day")

    private fun severalDays(settingsFor: List<String> = listOf(DAY, NEXT_DAY)) = selfSnapshot().copy(
        dayKeys = listOf(DAY, NEXT_DAY),
        daySettings = settingsFor.associateWith { obj("payrollPolicy" to obj("day" to it), "payrollPolicyState" to obj()) },
    )

    @Test
    fun customHoursOnSeveralDaysOpenOverEveryDayWithItsOwnWorkingHours() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.selfHarness(Source(severalDays()), noClash())
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.openCustom()
        advanceUntilIdle()
        val sheet = h.model.sheet.value
        assertNotNull(sheet)
        assertEquals(listOf(DAY, NEXT_DAY), sheet!!.input.dayKeys)
        assertEquals(obj("day" to NEXT_DAY), sheet.input.policies[NEXT_DAY])
        assertEquals(obj("day" to DAY), sheet.input.policies[DAY])
    }

    @Test
    fun aDayWithNoWorkingHoursAnswerOpensNoHoursSheet() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.selfHarness(Source(severalDays(settingsFor = listOf(DAY))), noClash())
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.openCustom()
        advanceUntilIdle()
        assertNull(h.model.sheet.value)
        assertEquals(BookLabourAlert.RulesUnavailable, h.model.alert.value)
    }

    /** Review of PR #303: days that mix weekdays and weekend days are refused with the rulebook's words at save. */
    @Test
    fun daysThatMixWeekdaysAndWeekendAreRefusedAtSave() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(severalDays())
        val saver = noClash()
        val h = backgroundScope.selfHarness(source, saver)
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        source.mixed = true
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals(BookLabourAlert.DaysRefused(MIX), h.model.alert.value)
        assertTrue(saver.saved.isEmpty())
        assertTrue(source.inputs.isEmpty())
    }

    /** Review of PR #303: a slot one of the days does not offer (asked again at save) saves nothing. */
    @Test
    fun aSlotOneDayDoesNotOfferSavesNothing() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(severalDays())
        val saver = noClash()
        val h = backgroundScope.selfHarness(source, saver)
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        // The page offered FULL DAY; asked again over every day, one of them offers custom hours only.
        source.offered = listOf("CUSTOM")
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals(BookLabourAlert.RulesUnavailable, h.model.alert.value)
        assertTrue(saver.saved.isEmpty())
    }

    @Test
    fun noAnswerOnWhetherTheDaysMixSavesNothing() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(severalDays())
        val saver = noClash()
        val h = backgroundScope.selfHarness(source, saver)
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        source.mixed = null
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals(BookLabourAlert.RulesUnavailable, h.model.alert.value)
        assertTrue(saver.saved.isEmpty())
    }

    // MARK: - Another booking this day (iOS `MyScheduleView` `secondBookingDialog`, RULEBOOK 1.137.0 P370)

    @Test
    fun aOneDaySelfBookingAsksTheRulebookWithTheSaveAndTheJobs() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned()
        val saver = noClash()
        val h = backgroundScope.selfHarness(Source(selfSnapshot()), saver, engine)
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.pickSlot("PM")
        advanceUntilIdle()
        val input = engine.promptInputs.single()
        val request = input["request"] as JsonObject
        assertEquals(JsonPrimitive("PM"), request["timeSlot"])
        assertEquals(JsonPrimitive("u1"), request["personId"])
        assertEquals(JsonPrimitive(DAY), request["dayKey"])
        assertEquals(JsonArray(listOf(job)), input["places"])
        assertEquals(JsonPrimitive("B-9"), ((input["existing"] as JsonArray).single() as JsonObject)["id"])
        // The rulebook said no: no question, the booking is saved.
        assertNull(h.model.secondBooking.value)
        assertEquals(1, saver.saved.size)
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun anotherBookingThisDayAsksFirstAndAddBookingSaves() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = backgroundScope.selfHarness(Source(selfSnapshot()), saver, Canned(prompt = ASK))
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.pickSlot("PM")
        advanceUntilIdle()
        assertEquals(SecondBookingAskUi(TITLE, MESSAGE, "Add booking", "Cancel"), h.model.secondBooking.value)
        assertTrue("nothing saved before the answer", saver.saved.isEmpty())
        assertFalse(h.model.ready().saving)
        h.model.confirmSecondBooking()
        advanceUntilIdle()
        assertNull(h.model.secondBooking.value)
        assertEquals("PM", saver.saved.single().requests.single().timeSlot)
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun cancelOnAnotherBookingThisDaySavesNothingAndKeepsTheSlots() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = backgroundScope.selfHarness(Source(selfSnapshot()), saver, Canned(prompt = ASK))
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.pickSlot("AM")
        advanceUntilIdle()
        h.model.cancelSecondBooking()
        advanceUntilIdle()
        assertNull(h.model.secondBooking.value)
        assertTrue(saver.saved.isEmpty())
        assertTrue(h.closed.isEmpty())
        assertTrue(h.model.ready().step is BookLabourStep.Slot)
        // A late tap on the closed question does nothing.
        h.model.confirmSecondBooking()
        advanceUntilIdle()
        assertTrue(saver.saved.isEmpty())
    }

    @Test
    fun addBookingOnADayWithLeaveRowsOpensCheckTheseDays() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { plan(rows = listOf(clash(it))) }, report = { BookingSaveReport(CONFIRMED) })
        val h = backgroundScope.selfHarness(Source(selfSnapshot()), saver, Canned(prompt = ASK))
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.pickSlot("PM")
        advanceUntilIdle()
        // Asked before the rows, as iOS asks before its leave gate.
        assertNotNull(h.model.secondBooking.value)
        assertNull(h.model.check.value)
        h.model.confirmSecondBooking()
        advanceUntilIdle()
        assertNotNull(h.model.check.value)
        assertTrue(saver.saved.isEmpty())
    }

    @Test
    fun noAnswerOnTheSecondBookingQuestionSavesNothing() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = backgroundScope.selfHarness(Source(selfSnapshot()), saver, Canned(prompt = null))
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.pickSlot("PM")
        advanceUntilIdle()
        assertEquals(BookLabourAlert.RulesUnavailable, h.model.alert.value)
        assertNull(h.model.secondBooking.value)
        assertTrue(saver.saved.isEmpty())
    }

    @Test
    fun severalDaysAndBookLabourAreNeverAsked() = runTest(UnconfinedTestDispatcher()) {
        val several = Canned(prompt = ASK)
        val h = backgroundScope.selfHarness(Source(severalDays()), noClash(), several)
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        assertTrue(several.promptInputs.isEmpty())
        assertNull(h.model.secondBooking.value)

        val labour = Canned(prompt = ASK)
        val saver = noClash()
        val closed = mutableListOf<Boolean>()
        val model = BookLabourModel(labour, Source(snapshot()), saver, session, MutableStateFlow(true), backgroundScope) { closed += it }
        model.start()
        model.ready()
        model.tapPerson(max.userId)
        advanceUntilIdle()
        model.openOther()
        advanceUntilIdle()
        model.pickLocation("office")
        advanceUntilIdle()
        model.pickSlot("PM")
        advanceUntilIdle()
        assertTrue(labour.promptInputs.isEmpty())
        assertEquals(1, saver.saved.size)
    }

    private companion object {
        const val DAY = "2026-12-16"
        const val NEXT_DAY = "2026-12-17"
        const val MIX = "Weekends cannot be booked alongside Weekdays. Make your weekday booking first then weekend separately."

        /**
         * A finished save as `bookingSaveOutcome` words it (1.125.0, P187): every kind but `notSaved` clears the choices
         * and closes the screen.
         */
        fun outcome(kind: String, title: String, message: String) = BookingSaveOutcome.Finished(
            BookingSaveOutcomeText(kind, title, message, clearsSelection = kind != BookingSaveOutcomeText.NOT_SAVED, closesScreen = kind != BookingSaveOutcomeText.NOT_SAVED),
        )

        const val TITLE = "Another booking this day"
        const val MESSAGE = "You already have:\n• AM — C1 One\n\nAdd: PM?"

        val ASK_NOTHING: JsonElement = JsonObject(mapOf("ask" to JsonPrimitive(false), "title" to JsonPrimitive(TITLE), "message" to JsonPrimitive("")))
        val ASK: JsonElement = JsonObject(mapOf("ask" to JsonPrimitive(true), "title" to JsonPrimitive(TITLE), "message" to JsonPrimitive(MESSAGE)))

        val CONFIRMED = outcome(BookingSaveOutcomeText.CONFIRMED, "Booking Confirmed", "Operatives have been successfully booked.")

        fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) ->
            k to when (v) {
                null -> kotlinx.serialization.json.JsonNull
                is JsonElement -> v
                is String -> JsonPrimitive(v)
                is Number -> JsonPrimitive(v)
                is Boolean -> JsonPrimitive(v)
                else -> error("unsupported $v")
            }
        })
    }
}
