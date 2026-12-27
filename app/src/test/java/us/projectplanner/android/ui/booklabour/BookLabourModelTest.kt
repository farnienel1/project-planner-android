package us.projectplanner.android.ui.booklabour

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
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
import us.projectplanner.android.data.AskedBooking
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.booking.BreakWarning
import us.projectplanner.android.ui.booking.ClashPlans
import us.projectplanner.android.ui.booking.NOTHING_TO_SAVE
import us.projectplanner.android.ui.booking.Segment
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.booking.Timeline
import us.projectplanner.android.ui.schedule.ScheduleHoursPiece
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackHaptic
import us.projectplanner.android.ui.feedback.FeedbackPlaying
import us.projectplanner.android.data.BookLabourCandidate
import us.projectplanner.android.data.BookLabourDraftSet
import us.projectplanner.android.data.BookLabourLeaveCover
import us.projectplanner.android.data.BookLabourLocation
import us.projectplanner.android.data.BookLabourPlace
import us.projectplanner.android.data.BookLabourPlaceSearch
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
import us.projectplanner.android.data.ManagedJob
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.SavedHere
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookLabourDraft
import us.projectplanner.android.rulebook.BookLabourQuickSlot
import us.projectplanner.android.rulebook.BookingConflictAnswer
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
import us.projectplanner.android.rulebook.StoredDocument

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
        /** The day and the working hours each `customHoursBreakWarning` was asked under. */
        val breakAskedOn = mutableListOf<Pair<String, JsonElement>>()
        /** The days, and the booking, `bookingHoursBreakdownDays` was last asked for. */
        var breakdownAsked: Pair<List<String>, JsonObject>? = null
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
            "bookingSaveOutcome" to Json.parseToJsonElement(NOTHING_TO_SAVE),
            "WEEKEND_WEEKDAY_MIX_MESSAGE" to JsonPrimitive(MIX),
            "SECOND_BOOKING_ADD_LABEL" to JsonPrimitive("Add booking"),
            "SECOND_BOOKING_CANCEL_LABEL" to JsonPrimitive("Cancel"),
            "SELF_BOOKING_SEARCH_PLACEHOLDER" to JsonPrimitive("Search office, project, small works..."),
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
                breakAskedOn += (args[1] as JsonPrimitive).content to args[0]
                RuleAnswer.Value(breakWarning?.let(::JsonPrimitive) ?: JsonNull)
            }
            "bookingHoursBreakdownDays" -> {
                breakdownAsked = (args[1] as JsonArray).map { (it as JsonPrimitive).content } to args[2] as JsonObject
                RuleAnswer.Value(JsonNull)
            }
            // Book yourself in's hours page, on a 07:30–16:00 day with an unpaid 12:00–12:30 break and time and a half.
            "bookingStandardDayOn" -> RuleAnswer.Value(args[0])
            "slotInterval" -> when (((args[0] as JsonObject)["timeSlot"] as JsonPrimitive).content) {
                "AM" -> RuleAnswer.Value(obj("start" to JsonPrimitive(450), "end" to JsonPrimitive(720)))
                "PM" -> RuleAnswer.Value(obj("start" to JsonPrimitive(720), "end" to JsonPrimitive(960)))
                else -> RuleAnswer.Value(obj("start" to JsonPrimitive(450), "end" to JsonPrimitive(960)))
            }
            "formatClockMinutes" -> RuleAnswer.Value(JsonPrimitive((args[0] as JsonPrimitive).content.toDouble().toInt().let { "%02d:%02d".format(it / 60, it % 60) }))
            "formatOverviewHours" -> RuleAnswer.Value(JsonPrimitive((args[0] as JsonPrimitive).content.removeSuffix(".0")))
            "payrollHoursResult" -> {
                val booking = (args[0] as JsonObject)["booking"] as JsonObject
                RuleAnswer.Value(obj(
                    "segments" to JsonArray(listOf(obj(
                        "kind" to JsonPrimitive("standardWindow"),
                        "clockStart" to (booking["workStartTime"] ?: JsonPrimitive("07:30")), "clockEnd" to (booking["workEndTime"] ?: JsonPrimitive("16:00")),
                    ))),
                    "totalPaidHours" to JsonPrimitive(if (booking["isBreakRemoved"] == JsonPrimitive(true)) 8.5 else 8.0),
                ))
            }
            "unpaidBreakAppliesOnDay" -> RuleAnswer.Value(JsonPrimitive(true))
            "payrollBreakOnDay" -> RuleAnswer.Value(obj("start" to JsonPrimitive(720), "end" to JsonPrimitive(750), "minutes" to JsonPrimitive(30), "paid" to JsonPrimitive(false)))
            "overtimeRateCreateControl" -> RuleAnswer.Value(obj(
                "organizationMultiplier" to JsonPrimitive(1.5),
                "prefill" to JsonPrimitive(1.5),
                "options" to JsonArray(listOf(1.0 to "×1", 1.5 to "×1.5 (organisation rate)", 2.0 to "×2").map { (value, label) -> obj("value" to JsonPrimitive(value), "label" to JsonPrimitive(label)) }),
            ))
            "overtimeMultiplierCreateFields" -> (args[0] as JsonObject).let { asked ->
                RuleAnswer.Value(if (asked["chosen"] == asked["organizationMultiplier"]) JsonObject(emptyMap()) else obj("otMultiplierOverride" to asked.getValue("chosen")))
            }
            "customHoursBookingFields" -> {
                val asked = args[0] as JsonObject
                val refusal = timesErrorFor((asked["startTime"] as JsonPrimitive).content, (asked["endTime"] as JsonPrimitive).content)
                RuleAnswer.Value(
                    if (refusal != null) obj("ok" to JsonPrimitive(false), "message" to JsonPrimitive(refusal))
                    else obj("ok" to JsonPrimitive(true), "fields" to JsonObject(buildMap {
                        put("timeSlot", JsonPrimitive("CUSTOM_HOURS"))
                        put("workStartTime", asked.getValue("startTime"))
                        put("workEndTime", asked.getValue("endTime"))
                        put("isBreakRemoved", asked.getValue("isBreakRemoved"))
                        asked.getValue("chosenMultiplier").takeUnless { it is JsonNull || it == asked["organizationMultiplier"] }?.let { put("otMultiplierOverride", it) }
                    })),
                )
            }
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
        override suspend fun batch(calls: List<RuleCall>) = calls.map { c -> call(c.function, c.args, memo = false) }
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
        val inputs = mutableListOf<Triple<BookLabourPlace, ScheduleHoursChoice, Map<String, BookingConflictAnswer>>>()
        /** The bookings a snapshot holds. */
        var storedIn: (BookLabourSnapshot) -> List<BookingSaveExisting> = {
            listOf(BookingSaveExisting("B-9", "bookings", "OP-1", DAY, "AM", null, null, locationId = "job-1", mayDelete = true))
        }
        /** The snapshot each of [inputs] was read from. */
        val inputSnapshots = mutableListOf<BookLabourSnapshot>()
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
        /** What `selfBookingPlaceSearch` was asked: with the company's places or not, and the words typed; [placesAnswer] false: no answer. */
        val placeAsks = mutableListOf<Pair<Boolean, String>>()
        var placesAnswer = true
        override suspend fun placeSearch(snapshot: BookLabourSnapshot, places: Boolean, query: String): BookLabourPlaceSearch? {
            placeAsks += places to query
            if (!placesAnswer) return null
            fun JsonObject.has(field: String, text: String) = (getValue(field) as JsonPrimitive).content.contains(text, ignoreCase = true)
            // The job number or the site name here (the real rule's own tests are BookLabourRulesTest): never the client.
            fun kept(jobs: List<JsonObject>) = jobs.filter { it.has("siteName", query) || it.has("jobNumber", query) }
            fun mine(collection: String, jobs: List<JsonObject>) = kept(jobs).filter { ManagedJob(collection, (it.getValue("id") as JsonPrimitive).content) in snapshot.managedJobs }
            val own = mine("projects", snapshot.projects) to mine("smallWorks", snapshot.smallWorks)
            return BookLabourPlaceSearch(
                locations = if (places) snapshot.locations.filter { it.title.contains(query, ignoreCase = true) } else emptyList(),
                ownProjects = own.first,
                ownSmallWorks = own.second,
                ownJobsMessage = if (own.first.isEmpty() && own.second.isEmpty()) NO_OWN_JOBS else null,
                projects = kept(snapshot.projects),
                smallWorks = kept(snapshot.smallWorks),
                projectsCountText = "${kept(snapshot.projects).size} active",
                smallWorksCountText = "${kept(snapshot.smallWorks).size} active",
            )
        }
        /** The jobs each trip asked the place line of, by id; [placeless]: those without an answer. */
        val placeLineAsks = mutableListOf<List<String>>()
        var placeless = emptySet<String>()
        override suspend fun localities(jobs: List<JsonObject>): List<String?> {
            val ids = jobs.map { (it.getValue("id") as JsonPrimitive).content }
            placeLineAsks += ids
            return ids.map { id -> "Leeds".takeIf { id !in placeless } }
        }
        override suspend fun input(
            snapshot: BookLabourSnapshot,
            session: Session,
            people: List<BookLabourCandidate>,
            place: BookLabourPlace,
            hours: ScheduleHoursChoice,
            decisions: Map<String, BookingConflictAnswer>,
            saver: BookingSaving,
        ): BookingSaveInput {
            inputs += Triple(place, hours, decisions)
            inputSnapshots += snapshot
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
                existing = storedIn(snapshot),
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
        /** How long the rulebook takes to answer a plan (virtual time): a slow phone. */
        var planTakes = 0L
        override suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String?): BookingSavePlan? {
            if (planTakes > 0) delay(planTakes)
            return plan(input)
        }
        override suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String): Answered<BookingSaveExisting>? = null
        override suspend fun save(session: Session, read: suspend (kept: Set<String>) -> BookingSaveInput?): BookingSaveReport = oneSave.withLock {
            val input = read(kept) ?: return@withLock BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
            hold?.await()
            saved += input
            report(input)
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
        val decision = input.decisions[id]?.value
        return BookingSavePlanRow(id, "OP-1", DAY, listOf("B-9"), emptyList(), replaceOffered = false, replaceRefs = emptyList(), decision = decision, resolved = decision != null)
    }

    private fun noClash() = Saver(plan = { plan() }, report = { BookingSaveReport(CONFIRMED) })

    private class Harness(val model: BookLabourModel, val closed: MutableList<Boolean>)

    private fun CoroutineScope.harness(source: Source, saver: Saver, pageOpen: () -> Boolean = { true }, refusedAfterLeaving: (LateReason) -> Unit = {}): Harness {
        val closed = mutableListOf<Boolean>()
        val model = BookLabourModel(Canned(), source, saver, session, MutableStateFlow(true), this, refusedAfterLeaving = refusedAfterLeaving, pageOpen = pageOpen) { closed += it }
        model.start()
        return Harness(model, closed)
    }

    /** A button of a row of "Check these days", as the page passes it: with the bookings the row shows. */
    private fun BookLabourModel.decide(requestId: String, value: String) =
        decide(requestId, BookingConflictAnswer(value, check.value!!.rows.first { it.requestId == requestId }.clashBookingIds))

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

    /** Known issue #1410: a people list this phone never read said "Everyone is booked", unread jobs "No live projects". */
    @Test
    fun peopleAndJobsThatWereNotReadAreToldToThePage() = runTest(UnconfinedTestDispatcher()) {
        val unread = snapshot(candidates = emptyList()).copy(peopleUnread = NotRead.WAITING, jobsUnread = NotRead.FAILED)
        val ui = backgroundScope.harness(Source(unread), noClash()).model.ready()
        assertEquals(NotRead.WAITING, ui.unread)
        assertEquals(NotRead.FAILED, ui.jobsUnread)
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

    /** Known issue #1720. Failed before: each job was asked about by itself, and all of them again at each letter. */
    @Test
    fun theJobsPlacesAreAskedForOnce() = runTest(UnconfinedTestDispatcher()) {
        val jobs = listOf("Mill Lane", "Mill Road", "High Street").mapIndexed { i, name -> obj("id" to "job-$i", "jobNumber" to "C$i", "siteName" to name) }
        val source = Source(snapshot().copy(projects = jobs, jobs = jobs))
        source.placeless = setOf("job-1")
        val h = backgroundScope.harness(source, noClash())
        h.model.ready()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        assertEquals(listOf(listOf("job-0", "job-1", "job-2")), source.placeLineAsks)
        assertEquals("the one without an answer has no line", listOf("Leeds", null, "Leeds"), h.model.ready().jobs.map { it.locality })
        source.placeless = emptySet()
        h.model.search("Mill")
        advanceUntilIdle()
        assertEquals("asked about again, by itself", listOf(listOf("job-1")), source.placeLineAsks.drop(1))
        assertEquals(listOf("Mill Lane" to "Leeds", "Mill Road" to "Leeds"), h.model.ready().jobs.map { it.siteName to it.locality })
        h.model.search("Mill L")
        advanceUntilIdle()
        assertEquals(2, source.placeLineAsks.size)
        // The jobs read anew may have moved.
        source.state.value = BookLabourState.Ready(snapshot().copy(now = 1L, projects = jobs.toList(), jobs = jobs))
        advanceUntilIdle()
        assertEquals(listOf(listOf("job-0")), source.placeLineAsks.drop(2))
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
        assertEquals(mapOf(id to BookingConflictAnswer(BookingConflictDecision.CONFIRM, listOf("B-9"))), saver.saved.single().decisions)
        assertEquals(listOf(true), h.closed)
    }

    /** "Check these days" open on Ann's clash ([rows]), with a rulebook that now takes a second to answer. */
    private suspend fun TestScope.slowCheck(rows: (BookingSaveInput) -> List<BookingSavePlanRow> = { listOf(clash(it)) }): Harness {
        val saver = Saver(plan = { plan(rows(it)) }, report = { BookingSaveReport(CONFIRMED) })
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
        assertNotNull(h.model.check.value)
        saver.planTakes = 1_000
        return h
    }

    @Test
    fun twoQuickAnswersOnCheckTheseDaysAreBothKept() = runTest(UnconfinedTestDispatcher()) {
        val h = slowCheck { input -> clash(input).let { row -> listOf(row, input.decisions["another-row"]?.value.let { row.copy(requestId = "another-row", decision = it, resolved = it != null) }) } }
        val id = BookLabourModel.requestId(ann.userId, DAY)
        h.model.decide(id, BookingConflictDecision.CONFIRM)
        h.model.decide("another-row", BookingConflictDecision.CONFIRM)
        advanceTimeBy(2_000)
        runCurrent()
        val check = h.model.check.value
        assertNotNull(check)
        assertEquals(mapOf(id to BookingConflictDecision.CONFIRM, "another-row" to BookingConflictDecision.CONFIRM), check!!.rows.associate { it.requestId to it.decision })
        assertTrue(check.canBook)
    }

    @Test
    fun cancelRightAfterAnAnswerKeepsCheckTheseDaysClosed() = runTest(UnconfinedTestDispatcher()) {
        val h = slowCheck()
        h.model.decide(BookLabourModel.requestId(ann.userId, DAY), BookingConflictDecision.CONFIRM)
        h.model.cancelCheck()
        advanceTimeBy(2_000)
        runCurrent()
        assertNull(h.model.check.value)
    }

    // MARK: - An answer holds for the bookings it was given for (RULEBOOK §5, 1.200.1, P964)

    private val annsRow = BookLabourModel.requestId(ann.userId, DAY)

    /** The day as it opens (B-9); [later]: a colleague's B-10 has come in too, and Ann is off the list of the unbooked. */
    private fun day(later: Boolean, people: List<BookLabourCandidate> = if (later) listOf(max) else listOf(ann, max)) =
        BookLabourState.Ready(snapshot(people).copy(now = if (later) 1L else 0L, jobs = listOf(job, two)))

    private fun daySource() = Source(snapshot().copy(jobs = listOf(job, two))).apply { storedIn = { if (it.now == 1L) listOf(ClashPlans.there(DAY), ClashPlans.cameIn(DAY)) else listOf(ClashPlans.there(DAY)) } }

    /** Ann's day planned as the rulebook plans it; Max's is free. [otherwise]: what a save with nothing left to answer comes to. */
    private fun ruled(otherwise: () -> BookingSaveReport = { BookingSaveReport(CONFIRMED) }): Saver {
        fun annIn(input: BookingSaveInput) = input.requests.any { it.requestId == annsRow }
        return Saver(
            plan = { if (annIn(it)) ClashPlans.of(it, annsRow) else plan() },
            report = { if (annIn(it)) ClashPlans.report(it, annsRow, otherwise) else BookingSaveReport(CONFIRMED) },
        )
    }

    private fun BookLabourModel.row() = check.value!!.rows.single()

    @Test
    fun aBookingThatComesInAfterAnAnswerIsAskedAbout() = runTest(UnconfinedTestDispatcher()) {
        for (value in listOf(BookingConflictDecision.CONFIRM, BookingConflictDecision.REPLACE)) {
            val source = daySource()
            val saver = ruled()
            val h = backgroundScope.harness(source, saver)
            bookAnnOnTheJob(h)
            h.model.decide(annsRow, value)
            advanceUntilIdle()
            assertEquals(value to true, h.model.row().decision to h.model.check.value!!.canBook)
            source.state.value = day(later = true)
            advanceUntilIdle()
            assertEquals("asked again, for the same person", listOf(ann.name, null, false), h.model.row().let { listOf(it.personName, it.decision, it.resolved) })
            assertFalse(h.model.check.value!!.canBook)
            h.model.bookChecked()
            advanceUntilIdle()
            assertTrue(saver.saved.isEmpty())
            h.model.decide(annsRow, value)
            advanceUntilIdle()
            assertEquals(value to true, h.model.row().decision to h.model.check.value!!.canBook)
            h.model.bookChecked()
            advanceUntilIdle()
            assertEquals(mapOf(annsRow to BookingConflictAnswer(value, listOf("B-9", "B-10"))), saver.saved.single().decisions)
            assertEquals(listOf(true), h.closed)
        }
    }

    /** ✓ for two bookings holds when one of them goes again; ✕ whatever comes in. */
    @Test
    fun aBookingThatGoesAgainOrADroppedDayAsksNothing() = runTest(UnconfinedTestDispatcher()) {
        for ((value, before) in listOf(BookingConflictDecision.CONFIRM to true, BookingConflictDecision.DROP to false)) {
            val source = daySource().apply { state.value = day(later = before, people = listOf(ann, max)) }
            val h = backgroundScope.harness(source, ruled())
            bookAnnOnTheJob(h)
            h.model.decide(annsRow, value)
            advanceUntilIdle()
            source.state.value = day(later = !before)
            advanceUntilIdle()
            assertEquals(if (before) listOf("B-9") else listOf("B-9", "B-10"), h.model.row().clashBookingIds)
            assertEquals(value to true, h.model.row().decision to h.model.row().resolved)
        }
    }

    /** "Book" waits for another page's save, and the colleague's booking comes in meanwhile: nothing is saved, and the list asks. */
    @Test
    fun aBookingThatComesInAtThePressOfBookIsAskedAbout() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource()
        val saver = ruled()
        val h = backgroundScope.harness(source, saver)
        bookAnnOnTheJob(h)
        h.model.decide(annsRow, BookingConflictDecision.REPLACE)
        advanceUntilIdle()
        saver.hold = CompletableDeferred()
        bookMaxToTheOffice(backgroundScope.harness(Source(snapshot()), saver))
        h.model.bookChecked()
        advanceUntilIdle()
        assertNull(h.model.check.value)
        source.state.value = day(later = true)
        saver.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("B-9", "B-10") to null, h.model.row().let { it.clashBookingIds to it.decision })
        assertFalse(h.model.check.value!!.canBook)
        assertFalse(h.model.ready().saving)
        assertNull(h.model.alert.value)
        assertEquals(emptyList<Boolean>(), h.closed)
    }

    /** RULEBOOK §37: what was answered stays after a refusal, and only a booking that has come in since is asked about. */
    @Test
    fun aRefusedSaveKeepsTheAnswers() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource()
        val saver = ruled { BookingSaveReport(outcome(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Refused")) }
        val h = backgroundScope.harness(source, saver)
        suspend fun pressSave() { h.model.clockSave(); advanceUntilIdle() }
        bookAnnOnTheJob(h)
        h.model.decide(annsRow, BookingConflictDecision.REPLACE)
        advanceUntilIdle()
        h.model.bookChecked()
        advanceUntilIdle()
        h.model.alertDone()
        pressSave()
        assertNull("not asked again", h.model.check.value)
        assertEquals(listOf("B-9"), saver.saved.last().decisions.getValue(annsRow).bookingIds)
        assertEquals(2, saver.saved.size)
        h.model.alertDone()

        source.state.value = day(later = true)
        advanceUntilIdle()
        pressSave()
        assertEquals("the new one is", null, h.model.row().decision)
        assertEquals(2, saver.saved.size)
        // Cancel forgets: the next press asks from the start.
        source.state.value = day(later = false)
        advanceUntilIdle()
        assertEquals(BookingConflictDecision.REPLACE, h.model.row().decision)
        h.model.cancelCheck()
        pressSave()
        assertEquals(null, h.model.row().decision)
        assertEquals(2, saver.saved.size)
    }

    /** Other hours are another booking: what was answered for the first is not taken for it. */
    @Test
    fun otherHoursAfterARefusalAreAskedAboutAfresh() = runTest(UnconfinedTestDispatcher()) {
        val saver = ruled { BookingSaveReport(outcome(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Refused")) }
        val h = backgroundScope.harness(daySource(), saver)
        bookAnnOnTheJob(h)
        h.model.decide(annsRow, BookingConflictDecision.CONFIRM)
        advanceUntilIdle()
        h.model.bookChecked()
        advanceUntilIdle()
        h.model.alertDone()
        h.model.clockEnd(15 * 60)
        advanceUntilIdle()
        h.model.clockSave()
        advanceUntilIdle()
        assertEquals(null, h.model.row().decision)
        assertEquals(1, saver.saved.size)
    }

    /** ✕ was for Ann beside Max. Ann alone is another booking: she is asked about, not dropped unseen. */
    @Test
    fun otherPeopleAfterARefusalAreAskedAboutAfresh() = runTest(UnconfinedTestDispatcher()) {
        fun rows(input: BookingSaveInput) = if (input.requests.any { it.requestId == annsRow }) listOf(clash(input)) else emptyList()
        val saver = Saver(plan = { plan(rows(it)) }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Refused")) })
        val h = backgroundScope.harness(Source(snapshot()), saver)
        suspend fun office() {
            h.model.openOther()
            advanceUntilIdle()
            h.model.pickLocation("office")
            advanceUntilIdle()
            h.model.pickSlot("AM")
            advanceUntilIdle()
        }
        suspend fun people() {
            while (h.model.ready().step != BookLabourStep.People) { h.model.back(); advanceUntilIdle() }
        }
        suspend fun both() {
            h.model.selectAll()
            advanceUntilIdle()
            h.model.continueWithSelected()
            advanceUntilIdle()
            office()
        }
        h.model.ready()
        h.model.toggleMultiSelect()
        advanceUntilIdle()
        both()
        h.model.decide(annsRow, BookingConflictDecision.DROP)
        advanceUntilIdle()
        h.model.bookChecked()
        advanceUntilIdle()
        h.model.alertDone()
        assertEquals(1, saver.saved.size)

        people()
        h.model.toggleMultiSelect()
        advanceUntilIdle()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        office()
        assertEquals("Ann alone is asked about", null, h.model.row().decision)
        assertEquals(1, saver.saved.size)
    }

    /** A colleague makes the very same booking while the list is open: the rulebook's words for it, as at the press, and nothing is saved. */
    @Test
    fun theSameBookingMadeMeanwhileClosesTheListWithTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        for (answered in listOf(false, true)) {
            val source = daySource().apply { storedIn = { listOf(ClashPlans.there(DAY)) + if (it.now == 1L) listOf(ClashPlans.theSame(DAY)) else emptyList() } }
            val saver = ruled()
            val h = backgroundScope.harness(source, saver)
            bookAnnOnTheJob(h)
            if (answered) h.model.decide(annsRow, BookingConflictDecision.REPLACE)
            advanceUntilIdle()
            source.state.value = day(later = true)
            advanceUntilIdle()
            assertNull(h.model.check.value)
            val said = ((h.model.alert.value as BookLabourAlert.Outcome).report.outcome as BookingSaveOutcome.Finished).text
            assertEquals(BookingSaveOutcomeText.NOTHING_TO_SAVE to "Nothing new to save. These people are already booked at these times.", said.kind to said.message)
            assertTrue(saver.saved.isEmpty() && h.closed.isEmpty())
            h.model.alertDone(closes = said.closesScreen)
            advanceUntilIdle()
            assertEquals(listOf(true), h.closed)
        }
    }

    /** The clashing booking goes again before it is answered: the booking waits for "Book", it is not made by itself. */
    @Test
    fun aClashThatGoesBeforeItIsAnsweredWaitsForBook() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource().apply { storedIn = { if (it.now == 1L) emptyList() else listOf(ClashPlans.there(DAY)) } }
        val saver = ruled()
        val h = backgroundScope.harness(source, saver)
        bookAnnOnTheJob(h)
        source.state.value = day(later = true)
        advanceUntilIdle()
        assertEquals(0 to true, h.model.check.value!!.let { it.rows.size to it.canBook })
        assertTrue(saver.saved.isEmpty())
        h.model.bookChecked()
        advanceUntilIdle()
        assertEquals(1 to listOf(true), saver.saved.size to h.closed)
    }

    /** ✓ on a day of annual leave was not for a booking: one that comes in is asked about. */
    @Test
    fun aClashThatComesInAfterLeaveWasAcceptedIsAskedAbout() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource().apply { storedIn = { if (it.now == 1L) listOf(ClashPlans.there(DAY)) else emptyList() } }
        val saver = Saver(plan = { ClashPlans.of(it, annsRow, leave = true) }, report = { BookingSaveReport(CONFIRMED) })
        val h = backgroundScope.harness(source, saver)
        bookAnnOnTheJob(h)
        assertNotNull(h.model.row().leave)
        h.model.decide(annsRow, BookingConflictDecision.CONFIRM)
        advanceUntilIdle()
        assertEquals(BookingConflictDecision.CONFIRM to true, h.model.row().decision to h.model.check.value!!.canBook)
        source.state.value = day(later = true)
        advanceUntilIdle()
        assertEquals(listOf(null, "Already booked · AM · C1 One", false), listOf(h.model.row().decision, h.model.row().clashDetail, h.model.check.value!!.canBook))
        h.model.decide(annsRow, BookingConflictDecision.CONFIRM)
        advanceUntilIdle()
        assertTrue(h.model.check.value!!.canBook)
    }

    /** Several people, and one of them is booked by a colleague while the list is open: said as Save says it, for the list has no row for it. */
    @Test
    fun somebodyOfSeveralBookedMeanwhileClosesTheListWithTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val source = daySource()
        val h = backgroundScope.harness(source, Saver(
            plan = { input ->
                if (input.existing.size == 1) plan(listOf(clash(input)))
                else plan(blocks = listOf(MultiPersonBookingBlock(max.userId, max.name, listOf(DAY), "Already booked that day")))
            },
            report = { error("nothing is saved") },
        ))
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
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        assertNotNull(h.model.check.value)
        source.state.value = day(later = true)
        advanceUntilIdle()
        assertNull(h.model.check.value)
        assertEquals(BookLabourAlert.Blocked(listOf("Max Mo"), "Already booked that day"), h.model.alert.value)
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

    /**
     * RULEBOOK §37, 1.199.0: Ann is saved and Max refused. The page stays as it was, and the next press books the rest: the save
     * is told who the page has saved, and nobody is asked about them again.
     */
    @Test
    fun aPartlyRefusedPartyKeepsThePageAndTheNextPressBooksTheRest() = runTest(UnconfinedTestDispatcher()) {
        val problem = outcome(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Some bookings not saved", "Max Mo: On leave. Already saved: Ann Ay. The rest were not saved.")
        val source = Source(snapshot())
        val planned = mutableListOf<SavedHere?>()
        val saver = Saver(plan = { planned += it.savedHere; plan() }, report = { BookingSaveReport(CONFIRMED) })
        saver.report = { input ->
            val savedHere = SavedHere(listOf(SavedHere.Booking(input.requests.first { it.requestId == BookLabourModel.requestId(ann.userId, DAY) }, "B-1")), setOf("OP-1"), null)
            BookingSaveReport(problem, savedHere = savedHere)
        }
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
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        val alert = h.model.alert.value as BookLabourAlert.Outcome
        assertEquals(problem, alert.report.outcome)
        h.model.alertDone(closes = alert.report.outcome.closesScreen)
        advanceUntilIdle()
        assertEquals("the page stays open", emptyList<Boolean>(), h.closed)
        val ui = h.model.ready()
        assertTrue("on the same step, with the same people", ui.step is BookLabourStep.Slot)
        assertEquals(listOf("Ann Ay", "Max Mo"), ui.party.map { it.name })
        assertFalse(ui.saving)

        // Ann's booking has reached the list, so she is booked that day.
        source.blocks = { listOf(MultiPersonBookingBlock(ann.userId, ann.name, listOf(DAY), "Already booked that day")) }
        saver.report = { BookingSaveReport(CONFIRMED) }
        h.model.pickSlot("FULL DAY")
        advanceUntilIdle()
        assertNull(h.model.alert.value)
        assertEquals("the plan knows them", listOf(null, listOf("B-1")), planned.map { it?.bookings?.map { b -> b.documentId } })
        assertEquals("and the save", listOf("B-1"), saver.saved.last().savedHere?.bookings?.map { it.documentId })
        assertEquals(listOf(true), h.closed)
    }

    /** What closes the page is the rulebook's answer: this page has no exception of its own for a partly saved party (1.200.0). */
    @Test
    fun aPartlySavedPartyClosesOnlyWhenTheRulebookSaysSo() = runTest(UnconfinedTestDispatcher()) {
        for (does in listOf(true, false)) {
            val problem = BookingSaveOutcome.Finished(BookingSaveOutcomeText(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "T", "M", clearsSelection = does, closesScreen = does))
            val h = backgroundScope.harness(Source(snapshot()), Saver(plan = { plan() }, report = { BookingSaveReport(problem) }))
            bookMaxToTheOffice(h)
            h.model.alertDone(closes = (h.model.alert.value as BookLabourAlert.Outcome).report.outcome.closesScreen)
            assertEquals(if (does) listOf(true) else emptyList<Boolean>(), h.closed)
        }
    }

    /** Back after a partly refused save: the page below is told something was booked. */
    @Test
    fun backAfterAPartlyRefusedSaveSaysSomethingWasBooked() = runTest(UnconfinedTestDispatcher()) {
        val problem = outcome(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Some bookings not saved", "Refused")
        for (kept in listOf(true, false)) {
            val saver = Saver(plan = { plan() }, report = { input ->
                BookingSaveReport(problem, savedHere = if (kept) SavedHere(listOf(SavedHere.Booking(input.requests.first(), "B-1")), setOf("M"), null) else null)
            })
            val h = onHoursPage(saver = saver)
            h.model.hoursSave()
            advanceUntilIdle()
            h.model.alertDone(closes = problem.closesScreen)
            repeat(4) { if (h.closed.isEmpty()) h.model.back(); advanceUntilIdle() }
            assertEquals(listOf(kept), h.closed)
        }
    }

    @Test
    fun nothingToSaveKeepsItsMessage() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.NOTHING_TO_SAVE, "Nothing to save", "Nothing new to save. These people are already booked at these times.")) })
        val h = backgroundScope.harness(Source(snapshot()), saver)
        bookMaxToTheOffice(h)
        assertTrue(h.model.alert.value is BookLabourAlert.Outcome)
        assertEquals(emptyList<Boolean>(), h.closed)
    }

    /** On a slow connection: Back while saving, then Book labour again. The new visit ends the old one's scope (`PageVisit`). */
    @Test
    fun aSaveOnItsWayIsFinishedAndLeavesThePageOpenedSinceOpen() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash().apply { hold = CompletableDeferred() }
        val visit = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val h = visit.harness(Source(snapshot()), saver)
        bookMaxToTheOffice(h)
        visit.cancel()
        saver.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("the booking is made", 1, saver.saved.size)
        assertEquals("the page opened since stays open", emptyList<Boolean>(), h.closed)
    }

    /**
     * The page opened again while the save before is still writing: its own save is planned on what that one wrote, once the
     * page's list has heard of it, a moment after that save has ended.
     */
    @Test
    fun aBookingMadeWhileTheSaveBeforeItIsStillWritingPlansOnWhatItWrote() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val saver = noClash().apply { hold = CompletableDeferred() }
        saver.report = {
            saver.kept = setOf("B-1")
            BookingSaveReport(CONFIRMED)
        }
        val visit = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        bookMaxToTheOffice(visit.harness(source, saver))
        assertEquals(listOf(0L), source.inputSnapshots.map { it.now })
        visit.cancel()
        bookMaxToTheOffice(backgroundScope.harness(source, saver))
        assertEquals("the second has read nothing yet", 1, source.inputSnapshots.size)
        saver.hold!!.complete(Unit)
        advanceTimeBy(300)
        assertEquals("the first has ended, and the second waits for its list", listOf(0L), source.inputSnapshots.map { it.now })
        source.state.value = BookLabourState.Ready(snapshot().copy(now = 1L, schedule = heard("B-1")))
        runCurrent()
        assertEquals("read once, not again when it saves", listOf(0L, 1L), source.inputSnapshots.map { it.now })
        assertEquals(2, saver.saved.size)
    }

    /** A booking arrived between the plan and the save's turn: what is saved is read again, on the list as it is then. */
    @Test
    fun aSaveReadsTheBookingsAgainWhenTheyChangedWhileItWasPlanned() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(snapshot())
        val saver = noClash().apply { planTakes = 1_000 }
        bookMaxToTheOffice(backgroundScope.harness(source, saver))
        assertEquals(listOf(0L), source.inputSnapshots.map { it.now })
        source.state.value = BookLabourState.Ready(snapshot().copy(now = 1L))
        advanceTimeBy(1_001)
        assertEquals(listOf(0L, 1L), source.inputSnapshots.map { it.now })
        assertEquals(1, saver.saved.size)
    }

    /** Save, then the page left and opened again before anything is written: nothing is saved, and the app says so (as Schedule booking). */
    @Test
    fun aSaveLeftBeforeItWritesSavesNothingAndSaysSo() = runTest(UnconfinedTestDispatcher()) {
        // While the rulebook works out its plan; and while an earlier save is still writing.
        for (saver in listOf(noClash().apply { planTakes = 1_000 }, noClash().apply { hold = CompletableDeferred() })) {
            var refusals = 0
            val earlier = saver.hold
            if (earlier != null) bookMaxToTheOffice(backgroundScope.harness(Source(snapshot()), saver))
            val visit = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
            bookMaxToTheOffice(visit.harness(Source(snapshot()), saver) { refusals++ })
            assertEquals(0, refusals)
            visit.cancel()
            earlier?.complete(Unit)
            advanceTimeBy(1_001)
            assertEquals("said once", 1, refusals)
            assertEquals("only the earlier one", if (earlier == null) 0 else 1, saver.saved.size)
        }
    }

    @Test
    fun aSaveRefusedAfterThePageWasLeftIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val refusals = mutableListOf<LateReason>()
        val refused = outcome(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Max is on leave")
        for (result in listOf(refused, CONFIRMED)) {
            val saver = Saver(plan = { plan() }, report = { BookingSaveReport(result) }).apply { hold = CompletableDeferred() }
            val visit = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
            val h = visit.harness(Source(snapshot()), saver) { refusals += it }
            bookMaxToTheOffice(h)
            visit.cancel()
            saver.hold!!.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, saver.saved.size)
            assertNull(h.model.alert.value)
        }
        assertEquals("the refusal with its reason, not the booking made", listOf<LateReason>(LateReason.Words("Max is on leave")), refusals)
    }

    /** "Cancel" on the question before a Replace on a signed timesheet: that nothing was saved is said wherever the person is. */
    @Test
    fun aReplaceStoppedAtItsQuestionIsSaidOverTheAppOnceThePageHasClosed() = runTest(UnconfinedTestDispatcher()) {
        for (closes in listOf(true, false)) {
            val told = mutableListOf<LateReason>()
            var open = true
            val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Not replaced — nothing was saved.")) })
                .apply { hold = CompletableDeferred() }
            val h = backgroundScope.harness(Source(snapshot()), saver, pageOpen = { open }) { told += it }
            bookMaxToTheOffice(h)
            open = !closes
            saver.hold!!.complete(Unit)
            advanceUntilIdle()
            assertEquals("closed $closes", if (closes) listOf<LateReason>(LateReason.Words("Not replaced — nothing was saved.")) else emptyList(), told)
            assertEquals("closed $closes: the page says it itself while it is open", !closes, h.model.alert.value != null)
        }
    }

    /** Back, and the page never opened again: the page being closed is what counts. While it is open it says it itself. */
    @Test
    fun aSaveRefusedOnceItsPageHasClosedIsSaidOverTheAppAndOnlyThen() = runTest(UnconfinedTestDispatcher()) {
        for (closes in listOf(true, false)) {
            val refusals = mutableListOf<LateReason>()
            var open = true
            val saver = Saver(plan = { plan() }, report = { BookingSaveReport(outcome(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Max is on leave"), notSaved = listOf(AskedBooking("Max", "2026-12-16"))) })
                .apply { hold = CompletableDeferred() }
            val h = backgroundScope.harness(Source(snapshot()), saver, pageOpen = { open }) { refusals += it }
            bookMaxToTheOffice(h)
            open = !closes
            saver.hold!!.complete(Unit)
            advanceUntilIdle()
            assertEquals("closed $closes", if (closes) listOf<LateReason>(LateReason.Words("Max is on leave", "Max, Wed 16 Dec")) else emptyList(), refusals)
            assertEquals("closed $closes", !closes, h.model.alert.value != null)
        }
    }

    /** The page closed while Save was still getting ready: a refusal or a question nobody can see is said over the app, once. */
    @Test
    fun aBookingStoppedBeforeItsSaveOnceThePageHasClosedIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val block = MultiPersonBookingBlock(max.userId, max.name, listOf(DAY), "Already booked that day")
        for (closes in listOf(true, false)) for (question in listOf(true, false)) {
            val refusals = mutableListOf<LateReason>()
            var open = true
            val saver = Saver(
                plan = { open = !closes; if (question) plan(listOf(clash(it))) else plan(blocks = listOf(block)) },
                report = { BookingSaveReport(CONFIRMED) },
            )
            val h = backgroundScope.harness(Source(snapshot()), saver, pageOpen = { open }) { refusals += it }
            bookMaxToTheOffice(h)
            val case = "closed $closes, question $question"
            assertTrue(case, saver.saved.isEmpty())
            assertEquals(case, if (closes) listOf<LateReason>(LateReason.Booking) else emptyList(), refusals)
            assertEquals(case, !closes && !question, h.model.alert.value != null)
        }
    }

    /** "Another booking this day" asked once the page has closed: nobody can answer it. */
    @Test
    fun anotherBookingThisDayIsNotAskedOnceThePageHasClosed() = runTest(UnconfinedTestDispatcher()) {
        val refusals = mutableListOf<LateReason>()
        var open = true
        val saver = Saver(plan = { open = false; plan() }, report = { BookingSaveReport(CONFIRMED) })
        val model = BookLabourModel(
            Canned(prompt = ASK), Source(selfSnapshot()), saver, session, MutableStateFlow(true), backgroundScope, selfBooking = true,
            refusedAfterLeaving = { refusals += it }, pageOpen = { open },
        ) {}
        model.start()
        model.ready()
        model.pickLocation("office")
        advanceUntilIdle()
        model.bookSlot("PM")
        advanceUntilIdle()
        assertNull(model.secondBooking.value)
        assertTrue(saver.saved.isEmpty())
        assertEquals(listOf<LateReason>(LateReason.Booking), refusals)
    }

    /** Ann, whose day already holds a booking, on the clock page of the job, and Save tapped. */
    private suspend fun TestScope.bookAnnOnTheJob(h: Harness) {
        h.model.ready()
        h.model.tapPerson(ann.userId)
        advanceUntilIdle()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        h.model.pickJob("job-1")
        advanceUntilIdle()
        h.model.clockSave()
        advanceUntilIdle()
    }

    /** Back to the people list, and Max tapped. */
    private suspend fun TestScope.goBackAndTapMax(h: Harness) {
        while (h.model.ready().step != BookLabourStep.People) {
            h.model.back()
            advanceUntilIdle()
        }
        h.model.tapPerson(max.userId)
        advanceUntilIdle()
        assertEquals(BookLabourStep.Destination, h.model.ready().step)
    }

    /** Ann's day clashes; Max's does not. */
    private fun annClashes() = Saver(
        plan = { input -> if (input.requests.any { it.personName == ann.name }) plan(listOf(clash(input))) else plan() },
        report = { BookingSaveReport(CONFIRMED) },
    )

    private fun namesSaved(saver: Saver) = saver.saved.map { input -> input.requests.map { it.personName } }

    /**
     * "Book" on "Check these days" waits while an earlier save is still writing, and the page can be used meanwhile: whoever is
     * tapped then, the one booked is the one the list was for.
     */
    @Test
    fun theOneOnTheCheckIsBookedWhoeverIsTappedWhileItWaits() = runTest(UnconfinedTestDispatcher()) {
        val saver = annClashes()
        val h = backgroundScope.harness(Source(snapshot()), saver)
        bookAnnOnTheJob(h)
        val id = BookLabourModel.requestId(ann.userId, DAY)
        h.model.decide(id, BookingConflictDecision.CONFIRM)
        advanceUntilIdle()
        // Another page, left while it saves.
        saver.hold = CompletableDeferred()
        bookMaxToTheOffice(backgroundScope.harness(Source(snapshot()), saver))
        h.model.bookChecked()
        goBackAndTapMax(h)
        assertTrue("both wait", saver.saved.isEmpty())
        saver.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(listOf(max.name), listOf(ann.name)), namesSaved(saver))
        assertEquals("job-1", saver.saved.last().requests.single().locationId)
        assertEquals(mapOf(id to BookingConflictAnswer(BookingConflictDecision.CONFIRM, listOf("B-9"))), saver.saved.last().decisions)
    }

    /** The same when the list itself only opens once the earlier save has ended, with the page already on somebody else. */
    @Test
    fun aCheckOpenedAfterTheWaitIsStillForTheOneItLists() = runTest(UnconfinedTestDispatcher()) {
        val saver = annClashes().apply { hold = CompletableDeferred() }
        bookMaxToTheOffice(backgroundScope.harness(Source(snapshot()), saver))
        val h = backgroundScope.harness(Source(snapshot()), saver)
        bookAnnOnTheJob(h)
        assertNull("it waits", h.model.check.value)
        goBackAndTapMax(h)
        saver.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(ann.name), h.model.check.value!!.rows.map { it.personName })
        h.model.decide(BookLabourModel.requestId(ann.userId, DAY), BookingConflictDecision.CONFIRM)
        advanceUntilIdle()
        h.model.bookChecked()
        advanceUntilIdle()
        assertEquals(listOf(listOf(max.name), listOf(ann.name)), namesSaved(saver))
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

    /** Try again under "Couldn't load the rules" on the Hours sheet is the page's own (known issue #1894): the rulebook is asked once more. */
    @Test
    fun tryAgainReachesTheHoursSheet() = runTest(UnconfinedTestDispatcher()) {
        val asks = MutableSharedFlow<Unit>()
        var weekendAsked = 0
        val canned = Canned()
        val engine = object : RulebookEngine by canned {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
                if (function == "isWeekendDayKey") weekendAsked++
                return canned.call(function, args, memo)
            }
        }
        val model = BookLabourModel(engine, Source(snapshot()), noClash(), session, MutableStateFlow(true), backgroundScope, asked = asks) { }
        model.start()
        annOnTheJob(Harness(model, mutableListOf()))
        model.clockAdvanced()
        advanceUntilIdle()
        assertTrue(model.sheet.value!!.ui.value.rulesUnavailable)
        weekendAsked = 0
        asks.emit(Unit)
        advanceUntilIdle()
        assertEquals(1, weekendAsked)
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

    private fun selfSnapshot(managed: Set<ManagedJob> = setOf(ManagedJob("projects", "job-1"))) = snapshot(candidates = listOf(me)).copy(managedJobs = managed)

    private fun CoroutineScope.selfHarness(source: Source, saver: Saver, engine: Canned = Canned()): Harness {
        val closed = mutableListOf<Boolean>()
        val model = BookLabourModel(engine, source, saver, session, MutableStateFlow(true), this, selfBooking = true) { closed += it }
        model.start()
        return Harness(model, closed)
    }

    /** The slot chosen on the hours page, then Save booking. */
    private fun BookLabourModel.bookSlot(slot: String) {
        hoursSlot(slot)
        hoursSave()
    }

    private fun BookLabourModel.hours(): BookYourselfHoursUi = (ui.value as BookLabourUi.Ready).hours!!

    @Test
    fun bookYourselfOpensOnWhereWithTheViewerAsTheParty() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.selfHarness(Source(selfSnapshot()), noClash())
        val ui = h.model.ready()
        assertTrue(ui.selfBooking)
        assertEquals(BookLabourStep.Destination, ui.step)
        assertEquals(listOf("Sam Self"), ui.party.map { it.name })
        assertEquals(listOf(office), ui.locations)
        assertEquals(listOf(BookYourselfJobUi("job-1", "C1 One", null, smallWorks = false)), ui.managedJobs)
        assertEquals("1 active", ui.projectsCountText)
        assertEquals("0 active", ui.smallWorksCountText)
        assertEquals("", ui.placeSearch)
        assertEquals("Search office, project, small works...", ui.placeSearchPlaceholder)
        assertNull(ui.ownJobsMessage)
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
        assertEquals(NO_OWN_JOBS, ui.ownJobsMessage)
        // Somebody who may book jobs only: the search is given no places.
        assertEquals(listOf(false to ""), source.placeAsks.distinct())
    }

    // MARK: - The search on its first page (`selfBookingPlaceSearch`, 1.178.0, P774)

    private val two = obj("id" to "job-2", "jobNumber" to "C2", "siteName" to "Two", "client" to obj("name" to "Acme Homes"))
    private val small = obj("id" to "small-1", "jobNumber" to "S1", "siteName" to "Yard wall")
    private val yard = BookLabourLocation("custom:Yard", "Yard", "custom", "Yard")

    /** Office and Yard; projects One and Two and the small work Yard wall, of which One and Yard wall are mine. */
    private fun searchable() = Source(
        selfSnapshot(managed = setOf(ManagedJob("projects", "job-1"), ManagedJob("smallWorks", "small-1")))
            .copy(locations = listOf(office, yard), projects = listOf(job, two), smallWorks = listOf(small)),
    )

    @Test
    fun searchKeepsMatchingPlacesAndJobs() = runTest(UnconfinedTestDispatcher()) {
        val source = searchable()
        val h = backgroundScope.selfHarness(source, noClash())
        assertEquals(listOf(office, yard), h.model.ready().locations)
        assertEquals(listOf("job-1", "small-1"), h.model.ready().managedJobs.map { it.id })
        h.model.placeSearch("yard")
        advanceUntilIdle()
        val ui = h.model.ready()
        assertEquals("yard", ui.placeSearch)
        assertEquals(listOf(yard), ui.locations)
        assertEquals(listOf(BookYourselfJobUi("small-1", "S1 Yard wall", null, smallWorks = true)), ui.managedJobs)
        assertNull(ui.ownJobsMessage)
        // The words go to the rulebook as they were typed.
        h.model.placeSearch(" Yard ")
        advanceUntilIdle()
        assertEquals(true to " Yard ", source.placeAsks.last())
    }

    @Test
    fun theCountsAreTheMatches() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.selfHarness(searchable(), noClash())
        assertEquals("2 active" to "1 active", h.model.ready().let { it.projectsCountText to it.smallWorksCountText })
        h.model.placeSearch("two")
        advanceUntilIdle()
        assertEquals("1 active" to "0 active", h.model.ready().let { it.projectsCountText to it.smallWorksCountText })
    }

    /** iOS opens the list on `filteredProjects`; typing on the list itself searches every job, as before. */
    @Test
    fun theJobListOpensWithTheSameText() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.selfHarness(searchable(), noClash())
        h.model.ready()
        // A job number, which only the first page's search finds here: the list holds what the count said.
        h.model.placeSearch("c2")
        advanceUntilIdle()
        assertEquals("1 active", h.model.ready().projectsCountText)
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        var ui = h.model.ready()
        assertEquals("c2", ui.search)
        assertEquals(listOf("job-2"), ui.jobs.map { it.id })
        assertEquals(2, ui.jobsTotal)
        h.model.search("one")
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals("one" to listOf("job-1"), ui.search to ui.jobs.map { it.id })
        h.model.search("")
        advanceUntilIdle()
        assertEquals(listOf("job-1", "job-2"), h.model.ready().jobs.map { it.id })
    }

    @Test
    fun backFromAListKeepsTheText() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.selfHarness(searchable(), noClash())
        h.model.ready()
        h.model.placeSearch("two")
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        // To the hours page and back: the list is as it was left.
        h.model.pickJob("job-2")
        advanceUntilIdle()
        assertTrue(h.model.ready().step is BookLabourStep.Slot)
        h.model.back()
        advanceUntilIdle()
        var ui = h.model.ready()
        assertEquals("two" to listOf("job-2"), ui.search to ui.jobs.map { it.id })
        // What is typed on the list stays there; the first page has its own words.
        h.model.search("one")
        h.model.back()
        advanceUntilIdle()
        ui = h.model.ready()
        assertEquals(BookLabourStep.Destination, ui.step)
        assertEquals("two", ui.placeSearch)
        assertEquals("1 active", ui.projectsCountText)
    }

    /** Nothing found: the page stays with the rulebook's words, and the list behind it says "No matches", not "No live projects". */
    @Test
    fun noMatchIsNotNoJobs() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.selfHarness(searchable(), noClash())
        h.model.ready()
        h.model.placeSearch("acme homes")
        advanceUntilIdle()
        var ui = h.model.ready()
        assertTrue(ui.locations.isEmpty() && ui.managedJobs.isEmpty())
        assertEquals(NO_OWN_JOBS, ui.ownJobsMessage)
        assertEquals("0 active" to "0 active", ui.projectsCountText to ui.smallWorksCountText)
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        ui = h.model.ready()
        assertTrue(ui.jobs.isEmpty())
        assertEquals(2, ui.jobsTotal)
    }

    @Test
    fun noAnswerSaysTheRulesCouldNotBeLoaded() = runTest(UnconfinedTestDispatcher()) {
        val source = searchable()
        val h = backgroundScope.selfHarness(source, noClash())
        h.model.ready()
        source.placesAnswer = false
        h.model.placeSearch("two")
        advanceUntilIdle()
        assertEquals(BookLabourUi.RulesUnavailable, h.model.ui.value)
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        assertEquals("never every job", BookLabourUi.RulesUnavailable, h.model.ui.value)
    }

    /** iOS `ManagerSelfBookingJobListView`: the client's name under a job, not its place; none for a job with no client. */
    @Test
    fun bookYourselfsJobListNamesTheClient() = runTest(UnconfinedTestDispatcher()) {
        val withClient = obj("id" to "job-2", "jobNumber" to "C2", "siteName" to "Two", "client" to obj("name" to "Acme Homes"))
        val h = backgroundScope.selfHarness(Source(selfSnapshot().copy(projects = listOf(job, withClient))), noClash())
        h.model.ready()
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        assertEquals(listOf(null to null, null to "Acme Homes"), h.model.ready().jobs.map { it.locality to it.client })
    }

    @Test
    fun bookYourselfOnOneOfMyJobsSavesAManagerScheduleBookingForTheViewer() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(selfSnapshot())
        val saver = noClash()
        val h = backgroundScope.selfHarness(source, saver)
        h.model.ready()
        h.model.pickManagedJob("job-1", smallWorks = false)
        advanceUntilIdle()
        val step = h.model.ready().step as BookLabourStep.Slot
        assertEquals("C1 One", step.place.title)
        assertEquals("project", step.place.locationType)
        assertEquals(BookLabourStep.Destination, step.back)
        h.model.bookSlot("FULL DAY")
        advanceUntilIdle()
        val request = saver.saved.single().requests.single()
        assertEquals("managerSiteBookings", request.collection)
        assertEquals("u1", request.personId)
        assertEquals("job-1", request.locationId)
        assertEquals("FULL DAY", request.timeSlot)
        assertEquals(listOf(true), h.closed)
    }

    /** One id as a project and as a small work, and only the small work is mine: iOS `myManagedProjects` and `myManagedSmallWorks` are a list each. */
    @Test
    fun aJobStoredTwiceIsMineOnlyAsTheOneIManage() = runTest(UnconfinedTestDispatcher()) {
        val small = obj("id" to "job-1", "jobNumber" to "S1", "siteName" to "One, small")
        val saver = noClash()
        val h = backgroundScope.selfHarness(Source(selfSnapshot(managed = setOf(ManagedJob("smallWorks", "job-1"))).copy(smallWorks = listOf(small))), saver)
        assertEquals(listOf(BookYourselfJobUi("job-1", "S1 One, small", null, smallWorks = true)), h.model.ready().managedJobs)
        h.model.pickManagedJob("job-1", smallWorks = false)
        advanceUntilIdle()
        assertEquals("the project is not mine", BookLabourStep.Destination, h.model.ready().step)
        h.model.pickManagedJob("job-1", smallWorks = true)
        advanceUntilIdle()
        val step = h.model.ready().step as BookLabourStep.Slot
        assertEquals("S1 One, small", step.place.title)
        assertEquals("small_work", step.place.locationType)
        val both = selfSnapshot(managed = setOf(ManagedJob("projects", "job-1"), ManagedJob("smallWorks", "job-1"))).copy(smallWorks = listOf(small))
        assertEquals(listOf(false, true), backgroundScope.selfHarness(Source(both), noClash()).model.ready().managedJobs.map { it.smallWorks })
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
        val source = Source(selfSnapshot())
        val h = backgroundScope.harness(source, noClash())
        val ui = h.model.ready()
        assertFalse(ui.selfBooking)
        assertEquals(BookLabourStep.People, ui.step)
        assertTrue(ui.managedJobs.isEmpty())
        h.model.pickManagedJob("job-1", smallWorks = false)
        advanceUntilIdle()
        assertEquals(BookLabourStep.People, h.model.ready().step)
        h.model.tapPerson("u1")
        h.model.openJobs(smallWorks = false)
        advanceUntilIdle()
        assertEquals("", h.model.ready().search)
        assertTrue("the first page's search is Book yourself in's", source.placeAsks.isEmpty())
    }

    // MARK: - Book yourself in's hours page (iOS `ManagerSelfBookingEntryView`)

    private suspend fun TestScope.onHoursPage(source: Source = Source(selfSnapshot()), saver: Saver = noClash(), engine: Canned = Canned()): Harness {
        val h = backgroundScope.selfHarness(source, saver, engine)
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        return h
    }

    @Test
    fun theHoursPageOpensOnFullDayWithItsTimes() = runTest(UnconfinedTestDispatcher()) {
        val snapshot = selfSnapshot().copy(daySettings = mapOf(DAY to obj("payrollPolicy" to obj("standardDayStart" to "07:30", "standardDayEnd" to "16:00"))))
        val hours = onHoursPage(Source(snapshot)).model.hours()
        assertEquals("07:30" to "16:00", hours.standardDay)
        assertEquals(listOf(BookYourselfPreset("FULL DAY", "07:30", "16:00"), BookYourselfPreset("AM", "07:30", "12:00"), BookYourselfPreset("PM", "12:00", "16:00")), hours.presets)
        assertEquals("FULL DAY", hours.slot)
        assertEquals(listOf("07:30", "16:00"), listOf(hours.start, hours.end))
        assertEquals(listOf(ScheduleHoursPiece(450, 960, overtime = false)), hours.pieces)
        assertEquals(ScheduleHoursPiece(720, 750, overtime = false), hours.breakPiece)
        // As iOS: one day is not named, and the rate is custom hours' only.
        assertNull(hours.days)
        assertTrue(hours.rates.isEmpty())
        assertFalse(hours.midnightFinish)
    }

    /** iOS `init`: a weekend offers custom hours only, opened on `customHoursPrefill`. */
    @Test
    fun aWeekendOpensOnCustomHours() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(selfSnapshot()).apply { offered = listOf("CUSTOM") }
        val saver = noClash()
        val h = onHoursPage(source, saver)
        val hours = h.model.hours()
        assertNull(hours.slot)
        assertTrue(hours.presets.isEmpty())
        assertEquals(listOf("07:30", "16:00"), listOf(hours.start, hours.end))
        assertEquals("×1.5 (organisation rate)", hours.rates.single { it.selected }.label)
        h.model.hoursSave()
        advanceUntilIdle()
        val request = saver.saved.single().requests.single()
        assertEquals(listOf("CUSTOM HOURS", "07:30", "16:00"), listOf(request.timeSlot, request.workStartTime, request.workEndTime))
    }

    @Test
    fun aSlotShowsItsTimesAndIsSavedWithoutThem() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = onHoursPage(saver = saver)
        h.model.hoursField(TimeField.END)
        h.model.hoursSlot("PM")
        advanceUntilIdle()
        val hours = h.model.hours()
        assertEquals(listOf("PM", "12:00", "16:00"), listOf(hours.slot, hours.start, hours.end))
        assertNull("the wheel closes", hours.openField)
        assertTrue("nothing is booked by choosing a slot", saver.saved.isEmpty())
        h.model.hoursSave()
        advanceUntilIdle()
        val request = saver.saved.single().requests.single()
        assertEquals(listOf("PM", null, null), listOf(request.timeSlot, request.workStartTime, request.workEndTime))
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun changingATimeMakesItCustomHoursAndKeepsTheOtherOne() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val engine = Canned()
        val h = onHoursPage(saver = saver, engine = engine)
        // Two quick changes, before the page has redrawn between them: both are kept.
        h.model.hoursSlot("AM")
        h.model.hoursEnd(13 * 60 + 15)
        advanceUntilIdle()
        val hours = h.model.hours()
        assertNull(hours.slot)
        assertEquals(listOf("07:30", "13:15"), listOf(hours.start, hours.end))
        assertEquals(13 * 60 + 15, hours.endMinutes)
        assertEquals(listOf(ScheduleHoursPiece(450, 795, overtime = false)), hours.pieces)
        assertEquals(JsonPrimitive("13:15"), engine.breakdownAsked?.second?.get("workEndTime"))
        assertEquals(3, hours.rates.size)
        h.model.hoursSave()
        advanceUntilIdle()
        val request = saver.saved.single().requests.single()
        assertEquals(listOf("CUSTOM HOURS", "07:30", "13:15"), listOf(request.timeSlot, request.workStartTime, request.workEndTime))
        assertEquals(false, request.isBreakRemoved)
    }

    @Test
    fun timesTheRulebookRefusesSayWhyOnThePageAndSaveNothing() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned().apply { timesErrorFor = { start, end -> if (end <= start) "Choose an end time after the start time." else null } }
        val saver = noClash()
        val h = onHoursPage(saver = saver, engine = engine)
        h.model.hoursEnd(7 * 60)
        advanceUntilIdle()
        assertNull("nothing is said before Save, as iOS", h.model.hours().error)
        assertTrue("nothing to draw", h.model.hours().pieces.isEmpty())
        h.model.hoursSave()
        advanceUntilIdle()
        assertEquals("Choose an end time after the start time.", h.model.hours().error)
        assertTrue(saver.saved.isEmpty())
        h.model.hoursEnd(15 * 60)
        advanceUntilIdle()
        assertNull(h.model.hours().error)
        h.model.hoursSave()
        advanceUntilIdle()
        assertEquals("15:00", saver.saved.single().requests.single().workEndTime)
    }

    @Test
    fun aRateIsStoredOnlyWhenItIsNotTheOrganisationsAndNeverOnANamedSlot() = runTest(UnconfinedTestDispatcher()) {
        val source = Source(selfSnapshot())
        // "Another booking this day" holds each save, so the page stays open for the next.
        val h = onHoursPage(source, engine = Canned(prompt = ASK))
        h.model.hoursEnd(18 * 60)
        h.model.hoursRate(2.0)
        advanceUntilIdle()
        assertEquals("×2", h.model.hours().rates.single { it.selected }.label)
        h.model.hoursSave()
        advanceUntilIdle()
        h.model.cancelSecondBooking()
        h.model.hoursRate(1.5)
        advanceUntilIdle()
        assertEquals("×1.5 (organisation rate)", h.model.hours().rates.single { it.selected }.label)
        h.model.hoursSave()
        advanceUntilIdle()
        h.model.cancelSecondBooking()
        h.model.hoursRate(2.0)
        advanceUntilIdle()
        h.model.bookSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals(listOf(2.0, null, null), source.inputs.map { it.second.rate })
        assertEquals(listOf("CUSTOM HOURS", "CUSTOM HOURS", "FULL DAY"), source.inputs.map { it.second.timeSlot })
    }

    /** RULEBOOK §8: custom hours over the unpaid break ask first, with the three answers of the Hours sheet. */
    @Test
    fun theUnpaidBreakIsAskedAboutBeforeCustomHoursAreSaved() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned().apply { breakWarning = "These hours cover the unpaid lunch break." }
        val source = Source(selfSnapshot())
        val saver = noClash()
        val h = onHoursPage(source, saver, engine)
        h.model.hoursEnd(17 * 60)
        h.model.hoursSave()
        advanceUntilIdle()
        val ask = h.model.hoursAsk.value!!
        assertEquals(BreakWarning("These hours cover the unpaid lunch break.", deductedMinutes = 30, keepHours = "8", payHours = "8.5"), ask.warning)
        assertEquals(Timeline(listOf(Segment(450, 1020, overtime = false)), 720, 750), ask.timeline)
        assertTrue(saver.saved.isEmpty())
        h.model.hoursGoBack()
        advanceUntilIdle()
        assertNull(h.model.hoursAsk.value)
        assertTrue(saver.saved.isEmpty())
        // A late tap on the closed question books nothing.
        h.model.hoursKeepBreak()
        advanceUntilIdle()
        assertTrue(saver.saved.isEmpty())
        h.model.hoursSave()
        advanceUntilIdle()
        h.model.hoursPayFullDay()
        advanceUntilIdle()
        assertEquals(true, saver.saved.single().requests.single().isBreakRemoved)
        assertEquals(listOf(true), h.closed)
    }

    @Test
    fun keepTheBreakSavesTheHoursAsSet() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = onHoursPage(saver = saver, engine = Canned().apply { breakWarning = "Lunch" })
        h.model.hoursStart(8 * 60)
        h.model.hoursSave()
        advanceUntilIdle()
        h.model.hoursKeepBreak()
        advanceUntilIdle()
        val request = saver.saved.single().requests.single()
        assertEquals(false, request.isBreakRemoved)
        assertEquals("08:00", request.workStartTime)
    }

    @Test
    fun aSecondTapOnSaveBooksOnce() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = onHoursPage(saver = saver)
        h.model.hoursSave()
        h.model.hoursSave()
        advanceUntilIdle()
        assertEquals(1, saver.saved.size)
    }

    /** The page takes a moment to go after its message's OK: a tap on Save in that moment books nothing more. */
    @Test
    fun aTapOnSaveAfterItsMessageClosedThePageBooksNothingMore() = runTest(UnconfinedTestDispatcher()) {
        val reports = listOf(
            BookingSaveReport(outcome(BookingSaveOutcomeText.PENDING_SYNC, "Booking saved — Pending sync", "Saved on this phone.")),
            BookingSaveReport(outcome(BookingSaveOutcomeText.NOTHING_TO_SAVE, "Nothing to save", "Nothing new to save. These people are already booked at these times.")),
            BookingSaveReport(CONFIRMED),
        )
        for (report in reports) {
            val saver = Saver(plan = { plan() }, report = { report })
            val h = onHoursPage(saver = saver)
            h.model.hoursSave()
            advanceUntilIdle()
            while (h.model.alert.value != null) h.model.alertDone(closes = true)
            assertEquals(listOf(true), h.closed)
            h.model.hoursSave()
            advanceUntilIdle()
            assertEquals(report.outcome.kind, 1, saver.saved.size)
        }
    }

    @Test
    fun eachPlaceOpensTheHoursPageAfresh() = runTest(UnconfinedTestDispatcher()) {
        val h = onHoursPage()
        h.model.hoursEnd(17 * 60)
        h.model.hoursField(TimeField.END)
        advanceUntilIdle()
        assertNull(h.model.hours().slot)
        h.model.back()
        h.model.pickManagedJob("job-1", smallWorks = false)
        advanceUntilIdle()
        assertEquals("FULL DAY", h.model.hours().slot)
        assertNull(h.model.hours().openField)
    }

    /** The End wheel keeps 24:00 once the page has stood on it (as the clock page and Edit booking). */
    @Test
    fun aMidnightFinishStaysOffered() = runTest(UnconfinedTestDispatcher()) {
        val source = object : BookLabourSource by Source(selfSnapshot()).apply({ offered = listOf("CUSTOM") }) {
            override suspend fun prefill(snapshot: BookLabourSnapshot) = "18:00" to "24:00"
        }
        val h = Harness(BookLabourModel(Canned(), source, noClash(), session, MutableStateFlow(true), backgroundScope, selfBooking = true), mutableListOf())
        h.model.start()
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        assertTrue(h.model.hours().midnightFinish)
        assertEquals(24 * 60, h.model.hours().endMinutes)
        h.model.hoursEnd(23 * 60)
        advanceUntilIdle()
        assertTrue(h.model.hours().midnightFinish)
        h.model.hoursEnd(24 * 60)
        advanceUntilIdle()
        assertEquals("24:00", h.model.hours().end)
    }

    @Test
    fun noAnswerForThePageSaysTheRulesCouldNotLoad() = runTest(UnconfinedTestDispatcher()) {
        val h = onHoursPage(Source(selfSnapshot()).apply { offered = null })
        assertEquals(BookLabourUi.RulesUnavailable, h.model.ui.value)
    }

    // MARK: - Book yourself in on several days (My Schedule's "Book more than one day")

    private fun severalDays(settingsFor: List<String> = listOf(DAY, NEXT_DAY)) = selfSnapshot().copy(
        dayKeys = listOf(DAY, NEXT_DAY),
        daySettings = settingsFor.associateWith { obj("payrollPolicy" to obj("day" to it), "payrollPolicyState" to obj()) },
    )

    @Test
    fun customHoursOnSeveralDaysAreAskedForEveryDayWithItsOwnWorkingHours() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned()
        val saver = noClash()
        val h = backgroundScope.selfHarness(Source(severalDays()), saver, engine)
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        assertEquals("the days are named when there are several", "Wednesday 16 Dec", h.model.hours().days)
        h.model.hoursEnd(17 * 60)
        advanceUntilIdle()
        assertEquals(listOf(DAY, NEXT_DAY), engine.breakdownAsked?.first)
        h.model.hoursSave()
        advanceUntilIdle()
        assertEquals(listOf(DAY to obj("day" to DAY), NEXT_DAY to obj("day" to NEXT_DAY)), engine.breakAskedOn.toList())
        assertEquals(listOf(DAY, NEXT_DAY), saver.saved.single().requests.map { it.dayKey })
        assertEquals(listOf("17:00", "17:00"), saver.saved.single().requests.map { it.workEndTime })
    }

    @Test
    fun aDayWithNoWorkingHoursAnswerShowsNoHoursPage() = runTest(UnconfinedTestDispatcher()) {
        val saver = noClash()
        val h = backgroundScope.selfHarness(Source(severalDays(settingsFor = listOf(DAY))), saver)
        h.model.ready()
        h.model.pickLocation("office")
        advanceUntilIdle()
        assertEquals(BookLabourUi.RulesUnavailable, h.model.ui.value)
        h.model.hoursSave()
        advanceUntilIdle()
        assertTrue(saver.saved.isEmpty())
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
        h.model.bookSlot("FULL DAY")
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
        h.model.bookSlot("FULL DAY")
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
        h.model.bookSlot("FULL DAY")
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
        h.model.bookSlot("PM")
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
        h.model.bookSlot("PM")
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
        h.model.bookSlot("AM")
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
        h.model.bookSlot("PM")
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
        h.model.bookSlot("PM")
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
        h.model.bookSlot("FULL DAY")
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
        const val NO_OWN_JOBS = "No projects or small works assigned to you."
        const val MIX = "Weekends cannot be booked alongside Weekdays. Make your weekday booking first then weekend separately."

        /**
         * A finished save as `bookingSaveOutcome` answers it (1.200.0, §37): every kind but `notSaved` and `savedWithProblem`
         * clears the choices and closes the screen.
         */
        fun outcome(kind: String, title: String, message: String) =
            (kind != BookingSaveOutcomeText.NOT_SAVED && kind != BookingSaveOutcomeText.SAVED_WITH_PROBLEM).let { closes ->
                BookingSaveOutcome.Finished(BookingSaveOutcomeText(kind, title, message, clearsSelection = closes, closesScreen = closes))
            }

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
