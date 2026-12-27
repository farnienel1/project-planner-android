package us.projectplanner.android.ui.schedulesub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BankHoliday
import us.projectplanner.android.data.BankHolidayYears
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.AskedBooking
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.ScheduleHoursPrefill
import us.projectplanner.android.data.SubcontractorDayTimes
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.ScheduleSubcontractorSnapshot
import us.projectplanner.android.data.ScheduleSubcontractorSource
import us.projectplanner.android.data.ScheduleSubcontractorState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorBookingDay
import us.projectplanner.android.data.SubcontractorBookingRequest
import us.projectplanner.android.data.SubcontractorBookingSaving
import us.projectplanner.android.data.SubcontractorSaveReport
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.dates.OrganizationCalendar
import us.projectplanner.android.ui.schedule.LateRulebook
import us.projectplanner.android.ui.schedulewizard.PlainCalendarRules
import us.projectplanner.android.ui.schedulewizard.QuickChips
import us.projectplanner.android.ui.schedulewizard.SCHEDULE_WIZARD_ANSWERS

/**
 * Schedule subcontractor without Android (slice S8; iOS `ScheduleSubcontractorView`): the firm, the days and their
 * slots, Confirm's gate and what each save outcome does. The rulebook's answers are the packed script's own
 * ([SCHEDULE_WIZARD_ANSWERS] and [SUB_ANSWERS], generated with node from rulebook 1.124.0); the save is a scripted
 * [SubcontractorBookingSaving] (SubcontractorBookingSaverTest covers it against the rulebook).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleSubcontractorModelTest {
    private class Canned(answers: Map<String, String>) : RulebookEngine {
        private val parsed = answers.mapValues { Json.parseToJsonElement(it.value) }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun answer(key: String): RuleAnswer = parsed[key]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(key)

        /** The firms list is asked with the firms themselves: its answer is by the chip and the search ([FIRM_LISTS]). */
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            fun firms() = (args[0] as JsonArray).map { it as JsonObject }
            return when (function) {
                "subcontractorTrades" -> RuleAnswer.Value(JsonArray(if (firms().isEmpty()) emptyList() else TRADES.map(::JsonPrimitive)))
                "subcontractorFirmList" -> {
                    val filter = args[1].toString()
                    val ids = FIRM_LISTS[filter] ?: return RuleAnswer.NoAnswer("$function $filter")
                    RuleAnswer.Value(JsonArray(ids.mapNotNull { id -> firms().firstOrNull { it["id"] == JsonPrimitive(id) } }))
                }
                // P206, P212: the times as asked; the wheels stand where the times are, 24:00 is `midnightFinish`.
                "customHoursTimesError" -> RuleAnswer.Value(if ("${text(args[0])}-${text(args[1])}" in REFUSED_TIMES) JsonPrimitive(ORDER_MESSAGE) else JsonNull)
                "bookingWheelTimes" -> {
                    val midnight = text(args[1]) == "24:00"
                    RuleAnswer.Value(JsonObject(mapOf(
                        "start" to args[0], "end" to if (midnight) JsonPrimitive("23:45") else args[1],
                        "startMoved" to JsonPrimitive(false), "endMoved" to JsonPrimitive(midnight), "midnightFinish" to JsonPrimitive(midnight),
                    )))
                }
                else -> answer("$function $args")
            }
        }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>) = calls.map { if (it.constant) answer("#${it.function} ${it.args}") else answer(it.function, it.args) }
    }

    private fun engine(): RulebookEngine = Canned(SCHEDULE_WIZARD_ANSWERS + SUB_ANSWERS)

    private val session = Session("u1", "sam@x.test", "o1", "Acme", ZONE, "admin", obj("id" to "u1", "firstName" to "Sam"), obj())

    private fun firm(id: String, name: String, trade: String, contacts: Int) = JsonObject(mapOf(
        "id" to JsonPrimitive(id),
        "name" to JsonPrimitive(name),
        "subcontractorType" to JsonPrimitive(trade),
        "contacts" to JsonArray(List(contacts) { obj("id" to "$id-c$it", "name" to "P$it", "tradeType" to if (it == 0) " " else "Fire alarms", "position" to "Installer") }),
    ))

    private val viewer = obj("uid" to "u1")

    private fun snapshot(firms: List<JsonObject> = listOf(firm("F2", "Volt Ltd", "Electrician", 2), firm("F1", "Acme Roofing", "Roofer", 1))) =
        ScheduleSubcontractorSnapshot(
            job = JsonObject(mapOf(
                "id" to JsonPrimitive("job-1"), "jobNumber" to JsonPrimitive("C1"), "siteName" to JsonPrimitive("One"),
                "siteAddress" to JsonPrimitive("1 High St, London sw1× 9hr"), "client" to obj("name" to "Bloggs"),
            )),
            jobCollection = "projects",
            todayKey = TODAY,
            now = 0L,
            organization = obj(),
            firms = firms,
            viewer = viewer,
            managers = emptyList(),
            bankHolidays = BankHolidayYears(loaded = mapOf(2026 to listOf(BankHoliday("2026-12-25", "Christmas Day"), BankHoliday("2026-12-28", "Boxing Day")), 2027 to emptyList())),
            holidayStatus = HolidayStatus.Loaded,
        )

    private inner class Source(firms: List<JsonObject>? = null) : ScheduleSubcontractorSource {
        val state = MutableStateFlow<ScheduleSubcontractorState>(ScheduleSubcontractorState.Ready(firms?.let { snapshot(it) } ?: snapshot()))
        override fun state(): Flow<ScheduleSubcontractorState> = state

        /** `customHoursPrefillForDays` by day. */
        var prefills: Map<String, Answered<ScheduleHoursPrefill>?> = mapOf(
            MONDAY to Answered(ScheduleHoursPrefill("weekday", "07:30", "16:00")),
            TUESDAY to Answered(ScheduleHoursPrefill("weekday", "07:30", "16:00")),
            SATURDAY to Answered(ScheduleHoursPrefill("weekend", "08:00", "13:00")),
        )
        override suspend fun prefill(snapshot: ScheduleSubcontractorSnapshot, dayKey: String) = prefills[dayKey]
    }

    private class Saver(var outcome: BookingSaveOutcome = CONFIRMED) : SubcontractorBookingSaving {
        val requests = mutableListOf<SubcontractorBookingRequest>()
        override suspend fun save(session: Session, request: SubcontractorBookingRequest): SubcontractorSaveReport {
            requests += request
            val kept = if (outcome.kind == BookingSaveOutcomeText.NOT_SAVED) emptyList() else request.days.map { it.dayKey }
            return SubcontractorSaveReport(outcome, kept)
        }
    }

    private class Harness(val model: ScheduleSubcontractorModel, val closed: MutableList<List<String>>)

    private fun CoroutineScope.harness(source: Source = Source(), saver: SubcontractorBookingSaving = Saver(), online: Boolean = true, rules: RulebookEngine = engine(), calendarRules: RulebookEngine = engine(), asked: Flow<Unit>? = null, pageOpen: () -> Boolean = { true }, refusedAfterLeaving: (LateReason) -> Unit = {}): Harness {
        val closed = mutableListOf<List<String>>()
        val model = ScheduleSubcontractorModel(
            engine = rules,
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

    private suspend fun ScheduleSubcontractorModel.ready(): ScheduleSubcontractorUi.Ready =
        ui.first { it is ScheduleSubcontractorUi.Ready } as ScheduleSubcontractorUi.Ready

    // MARK: - Opening

    @Test
    fun opensOnTheJobWithTheFirmsByNameAndNothingChosen() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        val ui = h.model.ready()
        assertEquals("C1", ui.jobNumber)
        assertEquals("One", ui.siteName)
        assertEquals("Bloggs", ui.clientName)
        // `tidyUkPostcodesInText`, as the job's own page shows it (iOS `displaySiteAddress`).
        assertEquals("1 High St, London SW1X 9HR", ui.address)
        assertEquals("December 2026", ui.month?.title)
        assertEquals(listOf("Acme Roofing", "Volt Ltd"), ui.firms.map { it.name })
        assertEquals(listOf("AR", "VL"), ui.firms.map { it.initials })
        assertEquals(listOf(1, 2), ui.firms.map { it.people })
        assertEquals(listOf("Electrician", "Roofer"), ui.trades)
        assertEquals(listOf("Today", "Next 3 working days", "Next 5 working days"), ui.quickOptions.map { it.label })
        assertEquals(QuickChips.READY, ui.quickChips)
        assertEquals(SubBlocked.NoFirm, ui.blocked)
        assertTrue(ui.selectedDays.isEmpty())
    }

    /** Known issue #1410. */
    @Test
    fun firmsThatWereNotReadAreToldToThePage() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        source.state.value = ScheduleSubcontractorState.Ready(snapshot(emptyList()).copy(firmsUnread = NotRead.WAITING))
        assertEquals(NotRead.WAITING, backgroundScope.harness(source).model.ready().firmsUnread)
    }

    @Test
    fun noFirmsSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(Source(firms = emptyList()))
        val ui = h.model.ready()
        assertTrue(ui.noFirms)
        assertTrue(ui.firms.isEmpty())
    }

    @Test
    fun searchAndTradeNarrowTheList() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        h.model.ready()
        h.model.search("volt")
        assertEquals(listOf("F2"), h.model.ready().firms.map { it.id })
        h.model.search("")
        h.model.trade("Roofer")
        assertEquals(listOf("F1"), h.model.ready().firms.map { it.id })
        h.model.trade(null)
        assertEquals(2, h.model.ready().firms.size)
        // The chip and the search go to the rulebook as typed; with no answer the page says so and guesses nothing.
        h.model.search("no answer")
        advanceUntilIdle()
        assertEquals(ScheduleSubcontractorUi.RulesUnavailable, h.model.ui.value)
    }

    // MARK: - Firm and days

    @Test
    fun aFirmPickedStartsOnTodayWithTheFirstSlotAndTappedAgainClears() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        var ui = h.model.ready()
        assertEquals("Acme Roofing", ui.firmName)
        assertTrue(ui.firms.single { it.id == "F1" }.selected)
        assertEquals(listOf(MONDAY), ui.selectedDays)
        assertEquals(listOf(SubDayUi(MONDAY, "Mon 14 Dec", listOf("FULL DAY", "CUSTOM"), "FULL DAY")), ui.days)
        assertEquals(SubSlotSummary.FULL_DAY, ui.slotSummary)
        assertNull(ui.blocked)
        h.model.selectFirm("F1")
        advanceUntilIdle()
        ui = h.model.ready()
        assertNull(ui.firmName)
        assertTrue(ui.selectedDays.isEmpty())
        assertEquals(SubBlocked.NoFirm, ui.blocked)
    }

    // MARK: - Quick taps, with a rulebook that answers late (known issue #1718)

    /** Each is allowed alone: the second must be asked about together with the first. */
    @Test
    fun aWeekdayAndAWeekendDayTappedQuicklyKeepOnlyTheFirst() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "bookingDaysMixWeekdayAndWeekend")
        val h = backgroundScope.harness(rules = rules)
        h.model.ready()
        h.model.selectFirm("F1")
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        assertEquals(emptyList<String>(), h.model.ready().selectedDays)
        rules.holds()
        h.model.toggleDay(MONDAY)
        h.model.toggleDay(SATURDAY)
        rules.answers()
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), h.model.ready().selectedDays)
        assertEquals(SubAlert.DateSelection("Weekends cannot be booked alongside Weekdays. Make your weekday booking first then weekend separately."), h.model.alert.value)
    }

    @Test
    fun aDayTakenOffWhileAQuickSelectIsAnsweredStaysOff() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "scheduleQuickSelectDays")
        val h = backgroundScope.harness(rules = rules)
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        rules.holds()
        h.model.quickSelect(h.model.ready().quickOptions.first { it.days == 1 })
        h.model.removeDay(MONDAY)
        rules.answers()
        advanceUntilIdle()
        assertEquals(emptyList<String>(), h.model.ready().selectedDays)
    }

    /** The second tap on a firm clears it, also when the first is still being answered. */
    @Test
    fun aFirmTappedTwiceQuicklyIsClearedAgain() = runTest(UnconfinedTestDispatcher()) {
        val rules = LateRulebook(engine(), "allowedTimeSlotsOnDay")
        val h = backgroundScope.harness(rules = rules)
        h.model.ready()
        rules.holds()
        h.model.selectFirm("F1")
        h.model.selectFirm("F1")
        rules.answers()
        advanceUntilIdle()
        assertNull(h.model.ready().firmName)
        assertEquals(emptyList<String>(), h.model.ready().selectedDays)
    }

    @Test
    fun confirmNeverBooksWithoutTheDayTappedJustBefore() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val rules = LateRulebook(engine(), "bookingDaysMixWeekdayAndWeekend")
        val h = backgroundScope.harness(saver = saver, rules = rules)
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        rules.holds()
        h.model.toggleDay(TUESDAY)
        h.model.confirm()
        rules.answers()
        advanceUntilIdle()
        assertTrue(saver.requests.isEmpty())
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(listOf(MONDAY, TUESDAY), saver.requests.single().days.map { it.dayKey })
    }

    /** Another firm starts on today alone. Until the page shows that, Confirm would book it for days nobody saw. */
    @Test
    fun confirmNeverBooksAFirmThePageDoesNotShowYet() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val rules = LateRulebook(engine(), "subcontractorFirmList")
        val h = backgroundScope.harness(saver = saver, rules = rules)
        h.model.ready()
        h.model.selectFirm("F1")
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        rules.holds()
        h.model.selectFirm("F2")
        assertEquals("Acme Roofing" to listOf(MONDAY, TUESDAY), h.model.ready().let { it.firmName to it.selectedDays })
        h.model.confirm()
        rules.answers()
        advanceUntilIdle()
        assertTrue(saver.requests.isEmpty())
        assertEquals("Volt Ltd" to listOf(MONDAY), h.model.ready().let { it.firmName to it.selectedDays })
        h.model.confirm()
        advanceUntilIdle()
        assertEquals("F2" to listOf(MONDAY), saver.requests.single().let { it.firmId to it.days.map { day -> day.dayKey } })
    }

    /** Two firms of one name, both on today alone: only their records tell which of them the page shows. */
    @Test
    fun confirmTellsTwoFirmsOfOneNameApart() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val rules = LateRulebook(engine(), "subcontractorFirmList")
        val source = Source()
        source.state.value = ScheduleSubcontractorState.Ready(snapshot(listOf(firm("F1", "Volt Ltd", "Electrician", 1), firm("F2", "Volt Ltd", "Electrician", 2))))
        val h = backgroundScope.harness(source = source, saver = saver, rules = rules)
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        rules.holds()
        h.model.selectFirm("F2")
        h.model.confirm()
        rules.answers()
        advanceUntilIdle()
        assertTrue(saver.requests.isEmpty())
        h.model.confirm()
        advanceUntilIdle()
        assertEquals("F2", saver.requests.single().firmId)
    }

    @Test
    fun twoQuickTapsOnTheMonthArrowMoveTwoMonths() = runTest(UnconfinedTestDispatcher()) {
        val months = LateRulebook(PlainCalendarRules, "clampMonthDayInZone")
        val h = backgroundScope.harness(calendarRules = months)
        assertEquals("December 2026", h.model.ready().month?.title)
        months.holds()
        h.model.showMonth(1)
        h.model.showMonth(1)
        months.answers()
        advanceUntilIdle()
        assertEquals("February 2027", h.model.ready().month?.title)
    }

    // MARK: - Who's attending

    @Test
    fun aFirmStartsFirmWideAndItsPeopleShowOnceThatIsTurnedOff() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        h.model.ready()
        h.model.selectFirm("F2")
        advanceUntilIdle()
        assertTrue(h.model.ready().general)
        assertTrue(h.model.ready().people.isEmpty())
        h.model.setGeneral(false)
        // iOS `displayTrade`: the person's trade, else their position.
        assertEquals(
            listOf(SubPersonUi("F2-c0", "P0", "Installer", picked = false), SubPersonUi("F2-c1", "P1", "Fire alarms", picked = false)),
            h.model.ready().people,
        )
        h.model.togglePerson("F2-c1")
        assertEquals(listOf(false, true), h.model.ready().people.map { it.picked })
        // Another firm's person is never ticked.
        h.model.togglePerson("F1-c0")
        // Another firm: firm-wide again, nobody ticked.
        h.model.selectFirm("F1")
        advanceUntilIdle()
        assertTrue(h.model.ready().general)
        h.model.setGeneral(false)
        assertEquals(listOf(SubPersonUi("F1-c0", "P0", "Installer", picked = false)), h.model.ready().people)
    }

    @Test
    fun confirmPassesThePeopleTickedAndTheFirm() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val h = backgroundScope.harness(saver = saver)
        h.model.ready()
        h.model.selectFirm("F2")
        advanceUntilIdle()
        h.model.setGeneral(false)
        h.model.togglePerson("F2-c1")
        h.model.togglePerson("F2-c0")
        h.model.confirm()
        advanceUntilIdle()
        val request = saver.requests.single()
        assertEquals(listOf("F2-c1", "F2-c0"), request.contactIds)
        assertEquals(firm("F2", "Volt Ltd", "Electrician", 2), request.firm)
    }

    /** iOS `useGeneralAttendance ? [] : selectedContactIds`: turned back on, nobody is named. */
    @Test
    fun generalTurnedBackOnSavesNobodyByName() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val h = backgroundScope.harness(saver = saver)
        h.model.ready()
        h.model.selectFirm("F2")
        advanceUntilIdle()
        h.model.setGeneral(false)
        h.model.togglePerson("F2-c1")
        h.model.setGeneral(true)
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(emptyList<String>(), saver.requests.single().contactIds)
    }

    /** Someone taken off the firm while the screen is open is no longer shown, so no longer saved. */
    @Test
    fun aPersonTheFirmNoLongerListsIsNotSaved() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val source = Source()
        val h = backgroundScope.harness(source = source, saver = saver)
        h.model.ready()
        h.model.selectFirm("F2")
        advanceUntilIdle()
        h.model.setGeneral(false)
        h.model.togglePerson("F2-c0")
        h.model.togglePerson("F2-c1")
        source.state.value = ScheduleSubcontractorState.Ready(snapshot(listOf(firm("F2", "Volt Ltd", "Electrician", 1))))
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(listOf("F2-c0"), saver.requests.single().contactIds)
    }

    @Test
    fun aSecondWeekdayIsAddedAndTheSlotsCanDiffer() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        h.model.ready()
        h.model.selectFirm("F1")
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        h.model.selectSlot(TUESDAY, "CUSTOM")
        val ui = h.model.ready()
        assertEquals(listOf(MONDAY, TUESDAY), ui.selectedDays)
        assertEquals("CUSTOM", ui.days.single { it.dayKey == TUESDAY }.slot)
        assertEquals(SubSlotSummary.MIXED, ui.slotSummary)
    }

    @Test
    fun aWeekendDayWithWeekdaysIsRefusedInTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        h.model.ready()
        h.model.selectFirm("F1")
        h.model.toggleDay(SATURDAY)
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), h.model.ready().selectedDays)
        val alert = h.model.alert.value as SubAlert.DateSelection
        assertEquals("Weekends cannot be booked alongside Weekdays. Make your weekday booking first then weekend separately.", alert.message)
        h.model.alertDone()
        assertNull(h.model.alert.value)
    }

    @Test
    fun aWeekendDayAloneOffersCustomOnly() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        h.model.removeDay(MONDAY)
        assertEquals(SubBlocked.NoDates, h.model.ready().blocked)
        h.model.toggleDay(SATURDAY)
        advanceUntilIdle()
        val ui = h.model.ready()
        assertEquals(listOf(SubDayUi(SATURDAY, "Sat 19 Dec", listOf("CUSTOM"), "CUSTOM", SubDayTimesUi("08:00", "13:00", 8 * 60, 13 * 60))), ui.days)
        assertEquals(SubSlotSummary.CUSTOM, ui.slotSummary)
        // A slot the rulebook does not offer that day is not taken.
        h.model.selectSlot(SATURDAY, "FULL DAY")
        assertEquals("CUSTOM", h.model.ready().days.single().slot)
    }

    @Test
    fun theTodayChipPicksTheRulebooksDays() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        val ui = h.model.ready()
        h.model.selectFirm("F1")
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        h.model.quickSelect(ui.quickOptions.first())
        advanceUntilIdle()
        val after = h.model.ready()
        assertEquals(listOf(MONDAY), after.selectedDays)
        assertEquals(1, after.quickActive)
    }

    // MARK: - A Custom day's start and finish (P220)

    private fun ScheduleSubcontractorUi.Ready.times(day: String) = days.single { it.dayKey == day }.times

    @Test
    fun aCustomDayOpensOnItsHoursAndSavesTheTimesPicked() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val h = backgroundScope.harness(saver = saver)
        h.model.ready()
        h.model.selectFirm("F1")
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        // A Full day has no times, and none can be set on it.
        assertNull(h.model.ready().times(MONDAY))
        h.model.setStart(MONDAY, 9 * 60)
        h.model.selectSlot(TUESDAY, "CUSTOM")
        assertEquals(SubDayTimesUi("07:30", "16:00", 7 * 60 + 30, 16 * 60), h.model.ready().times(TUESDAY))
        // A tile opens its wheel, the same tile closes it.
        h.model.timeField(TUESDAY, TimeField.START)
        assertEquals(TimeField.START, h.model.ready().times(TUESDAY)?.openField)
        h.model.setStart(TUESDAY, 9 * 60 + 15)
        h.model.timeField(TUESDAY, TimeField.END)
        h.model.setEnd(TUESDAY, 14 * 60)
        h.model.timeField(TUESDAY, TimeField.END)
        assertEquals(SubDayTimesUi("09:15", "14:00", 9 * 60 + 15, 14 * 60), h.model.ready().times(TUESDAY))
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(
            listOf(SubcontractorBookingDay(MONDAY, "FULL DAY"), SubcontractorBookingDay(TUESDAY, "CUSTOM", SubcontractorDayTimes("09:15", "14:00"))),
            saver.requests.single().days,
        )
    }

    @Test
    fun timesTheRulebookRefusesCannotBeConfirmed() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val h = backgroundScope.harness(saver = saver)
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        h.model.selectSlot(MONDAY, "CUSTOM")
        h.model.setStart(MONDAY, 16 * 60 + 15)
        val ui = h.model.ready()
        assertEquals(ORDER_MESSAGE, ui.times(MONDAY)?.error)
        assertEquals(SubBlocked.Times(ORDER_MESSAGE), ui.blocked)
        h.model.confirm()
        advanceUntilIdle()
        assertTrue(saver.requests.isEmpty())
        h.model.setEnd(MONDAY, 17 * 60)
        assertNull(h.model.ready().blocked)
    }

    /** As web: another slot, the day taken off or a quick chip, and the times picked are gone. */
    @Test
    fun theTimesPickedGoWithCustom() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness()
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        suspend fun pick() {
            h.model.selectSlot(MONDAY, "CUSTOM")
            h.model.timeField(MONDAY, TimeField.START)
            h.model.setStart(MONDAY, 9 * 60)
            assertEquals("09:00", h.model.ready().times(MONDAY)?.start)
            // Custom tapped again keeps them.
            h.model.selectSlot(MONDAY, "CUSTOM")
            assertEquals("09:00", h.model.ready().times(MONDAY)?.start)
        }
        val opened = SubDayTimesUi("07:30", "16:00", 7 * 60 + 30, 16 * 60)
        pick()
        h.model.selectSlot(MONDAY, "FULL DAY")
        assertNull(h.model.ready().times(MONDAY))
        h.model.selectSlot(MONDAY, "CUSTOM")
        assertEquals(opened, h.model.ready().times(MONDAY))
        pick()
        h.model.removeDay(MONDAY)
        h.model.toggleDay(MONDAY)
        advanceUntilIdle()
        h.model.selectSlot(MONDAY, "CUSTOM")
        assertEquals(opened, h.model.ready().times(MONDAY))
    }

    /** 24:00 is offered only on a day that opens on it, also after another finish is picked (1.166.0). */
    @Test
    fun midnightIsOfferedOnlyOnADayThatOpensOnIt() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { prefills = prefills + (MONDAY to Answered(ScheduleHoursPrefill("weekday", "16:00", "24:00"))) }
        val h = backgroundScope.harness(source = source)
        h.model.ready()
        h.model.selectFirm("F1")
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        h.model.selectSlot(MONDAY, "CUSTOM")
        h.model.selectSlot(TUESDAY, "CUSTOM")
        assertEquals(24 * 60 to true, h.model.ready().times(MONDAY)!!.let { it.endMinutes to it.midnightFinish })
        assertEquals(false, h.model.ready().times(TUESDAY)?.midnightFinish)
        h.model.setEnd(MONDAY, 23 * 60)
        assertEquals(23 * 60 to true, h.model.ready().times(MONDAY)!!.let { it.endMinutes to it.midnightFinish })
    }

    @Test
    fun noAnswerForADaysHoursSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { prefills = prefills + (MONDAY to null) }
        val h = backgroundScope.harness(source = source)
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        h.model.selectSlot(MONDAY, "CUSTOM")
        advanceUntilIdle()
        assertEquals(ScheduleSubcontractorUi.RulesUnavailable, h.model.ui.value)
    }

    // MARK: - Save

    @Test
    fun confirmSavesTheFirmAndDaysAndCloses() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val h = backgroundScope.harness(saver = saver)
        h.model.ready()
        h.model.selectFirm("F1")
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        h.model.selectSlot(TUESDAY, "CUSTOM")
        h.model.confirm()
        advanceUntilIdle()
        val request = saver.requests.single()
        assertEquals("F1", request.firmId)
        assertEquals("projects", request.jobCollection)
        assertEquals(viewer, request.viewer)
        // Each day with its slot; the Custom day with the times it opened on (P220).
        assertEquals(
            listOf(SubcontractorBookingDay(MONDAY, "FULL DAY"), SubcontractorBookingDay(TUESDAY, "CUSTOM", SubcontractorDayTimes("07:30", "16:00"))),
            request.days,
        )
        assertNull(h.model.alert.value)
        assertEquals(listOf(listOf(MONDAY, TUESDAY)), h.closed)
    }

    /** On a slow connection: Back while "Booking...", then "Book a sub" again. The new visit ends the old one's scope ([PageVisit]). */
    @Test
    fun aSaveOnItsWayKeepsEveryDayAndLeavesThePageOpenedSinceAlone() = runTest(UnconfinedTestDispatcher()) {
        val server = CompletableDeferred<Unit>()
        var kept = emptyList<String>()
        val slow = object : SubcontractorBookingSaving {
            override suspend fun save(session: Session, request: SubcontractorBookingRequest): SubcontractorSaveReport {
                server.await()
                kept = request.days.map { it.dayKey }
                return SubcontractorSaveReport(CONFIRMED, kept)
            }
        }
        val visit = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val h = visit.harness(saver = slow)
        h.model.ready()
        h.model.selectFirm("F1")
        h.model.toggleDay(TUESDAY)
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        visit.cancel()
        server.complete(Unit)
        advanceUntilIdle()
        assertEquals("every day is booked", listOf(MONDAY, TUESDAY), kept)
        assertTrue("the page opened since stays open", h.closed.isEmpty())
    }

    @Test
    fun aSaveRefusedAfterThePageWasLeftIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val refusals = mutableListOf<LateReason>()
        val refused = finished(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Missing or insufficient permissions.", clears = false)
        for (outcome in listOf(refused, CONFIRMED)) {
            val server = CompletableDeferred<Unit>()
            val visit = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
            val slow = SubcontractorBookingSaving { _, request ->
                server.await()
                SubcontractorSaveReport(outcome, if (outcome == refused) emptyList() else request.days.map { it.dayKey })
            }
            val h = visit.harness(saver = slow, refusedAfterLeaving = { refusals += it })
            h.model.ready()
            h.model.selectFirm("F1")
            advanceUntilIdle()
            h.model.confirm()
            advanceUntilIdle()
            visit.cancel()
            server.complete(Unit)
            advanceUntilIdle()
            assertNull(h.model.alert.value)
        }
        assertEquals("the refusal with its reason, not the booking made", listOf<LateReason>(LateReason.Words("Missing or insufficient permissions.")), refusals)
    }

    /** Back, and the page never opened again: the page being closed is what counts. While it is open it says it itself. */
    @Test
    fun aSaveRefusedOnceItsPageHasClosedIsSaidOverTheAppAndOnlyThen() = runTest(UnconfinedTestDispatcher()) {
        val refused = finished(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Missing or insufficient permissions.", clears = false)
        for (closes in listOf(true, false)) {
            val refusals = mutableListOf<LateReason>()
            var open = true
            val server = CompletableDeferred<Unit>()
            val slow = SubcontractorBookingSaving { _, _ ->
                server.await()
                SubcontractorSaveReport(refused, emptyList(), notSaved = listOf(AskedBooking("Acme Roofing", TODAY)))
            }
            val h = backgroundScope.harness(saver = slow, pageOpen = { open }, refusedAfterLeaving = { refusals += it })
            h.model.ready()
            h.model.selectFirm("F1")
            advanceUntilIdle()
            h.model.confirm()
            advanceUntilIdle()
            open = !closes
            server.complete(Unit)
            advanceUntilIdle()
            assertEquals("closed $closes", if (closes) listOf<LateReason>(LateReason.Words("Missing or insufficient permissions.", "Acme Roofing, Mon 14 Dec")) else emptyList(), refusals)
            assertEquals("closed $closes", !closes, h.model.alert.value != null)
        }
    }

    /** The firms can be read before the people are: Confirm would have said "This booking could not be saved." */
    @Test
    fun itLoadsUntilWhoIsBookingIsKnown() = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        source.state.value = ScheduleSubcontractorState.Ready(snapshot().copy(viewer = null))
        val h = backgroundScope.harness(source = source)
        advanceUntilIdle()
        assertEquals(ScheduleSubcontractorUi.Loading, h.model.ui.value)
        source.state.value = ScheduleSubcontractorState.Ready(snapshot())
        assertEquals("C1", h.model.ready().jobNumber)
    }

    @Test
    fun aRefusedSaveKeepsTheScreenAndSaysWhy() = runTest(UnconfinedTestDispatcher()) {
        // RULEBOOK §37 P187: a save that kept nothing neither closes the screen nor clears the picks (iOS closes).
        val refused = finished(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Missing or insufficient permissions.", clears = false)
        val h = backgroundScope.harness(saver = Saver(refused))
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(SubAlert.Outcome(refused), h.model.alert.value)
        h.model.alertDone()
        assertTrue(h.closed.isEmpty())
        val ui = h.model.ready()
        assertEquals("Acme Roofing", ui.firmName)
        assertEquals(listOf(MONDAY), ui.selectedDays)
        assertNull(ui.blocked)
    }

    /** RULEBOOK §37, 1.199.0: one day refused keeps the page and what was picked; the saver leaves the day it has saved out at the next press. */
    @Test
    fun aPartlyRefusedSaveKeepsThePageForTheRest() = runTest(UnconfinedTestDispatcher()) {
        val problem = finished(
            BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Some bookings not saved",
            "Acme Roofing — Tue 15 Dec: Missing or insufficient permissions. Already saved: Acme Roofing — Mon 14 Dec. The rest were not saved.", clears = false,
        )
        var saves = 0
        val h = backgroundScope.harness(saver = { _, request ->
            SubcontractorSaveReport(if (saves++ == 0) problem else CONFIRMED, request.days.map { it.dayKey })
        })
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(SubAlert.Outcome(problem), h.model.alert.value)
        h.model.alertDone()
        assertTrue(h.closed.isEmpty())
        assertEquals("Acme Roofing" to listOf(MONDAY), h.model.ready().let { it.firmName to it.selectedDays })
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(listOf(listOf(MONDAY)), h.closed)
    }

    /** What closes the page is the rulebook's answer: this page has no exception of its own for a partly saved booking (1.200.0). */
    @Test
    fun aPartlySavedBookingClosesOnlyWhenTheRulebookSaysSo() = runTest(UnconfinedTestDispatcher()) {
        for (does in listOf(true, false)) {
            val h = backgroundScope.harness(saver = { _, request ->
                SubcontractorSaveReport(finished(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "T", "M", clears = does), request.days.map { it.dayKey })
            })
            h.model.ready()
            h.model.selectFirm("F1")
            advanceUntilIdle()
            h.model.confirm()
            advanceUntilIdle()
            h.model.alertDone()
            assertEquals(if (does) listOf(listOf(MONDAY)) else emptyList<List<String>>(), h.closed)
        }
    }

    /** RULEBOOK §37, 1.192.0: "It is not known yet …, confirm it again": everything picked stays, and Confirm works again. */
    @Test
    fun aSaveNobodyKnowsAboutKeepsEverythingToConfirmAgain() = runTest(UnconfinedTestDispatcher()) {
        val pending = finished(BookingSaveOutcomeText.PENDING_SYNC, "Booking saved — Pending sync", "NOT KNOWN", clears = true)
        var saves = 0
        val h = backgroundScope.harness(saver = { _, request ->
            if (saves++ == 0) SubcontractorSaveReport(pending, request.days.map { it.dayKey }, notKnown = "NOT KNOWN")
            else SubcontractorSaveReport(CONFIRMED, request.days.map { it.dayKey })
        })
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(SubAlert.NotKnown("NOT KNOWN"), h.model.alert.value)
        h.model.alertDone()
        assertTrue(h.closed.isEmpty())
        assertEquals("Acme Roofing" to listOf(MONDAY), h.model.ready().let { it.firmName to it.selectedDays })
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(listOf(listOf(MONDAY)), h.closed)
    }

    /** Another day refused beside it: the outcome names both, so the refusal is said too, and everything picked stays. */
    @Test
    fun aRefusedDayIsSaidBesideOneNobodyKnowsAbout() = runTest(UnconfinedTestDispatcher()) {
        val both = finished(
            BookingSaveOutcomeText.NOT_SAVED, "Booking not saved",
            "Acme Roofing — Mon 14 Dec: NOT KNOWN Acme Roofing — Tue 15 Dec: The server refused it.", clears = false,
        )
        val h = backgroundScope.harness(saver = { _, request ->
            SubcontractorSaveReport(both, request.days.map { it.dayKey }, notKnown = "NOT KNOWN", notSaved = listOf(AskedBooking("Acme Roofing", "2026-12-15")))
        })
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(SubAlert.Outcome(both), h.model.alert.value)
        h.model.alertDone()
        assertTrue(h.closed.isEmpty())
        assertEquals("Acme Roofing" to listOf(MONDAY), h.model.ready().let { it.firmName to it.selectedDays })
    }

    @Test
    fun noRulebookAnswerKeepsTheScreenAndSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val h = backgroundScope.harness(saver = Saver(BookingSaveOutcome.RulesUnavailable))
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(SubAlert.Outcome(BookingSaveOutcome.RulesUnavailable), h.model.alert.value)
        h.model.alertDone()
        assertTrue(h.closed.isEmpty())
        val ui = h.model.ready()
        assertEquals(listOf(MONDAY), ui.selectedDays)
        assertNull(ui.blocked)
    }

    @Test
    fun aPendingSaveSaysSoThenCloses() = runTest(UnconfinedTestDispatcher()) {
        val pending = finished(BookingSaveOutcomeText.PENDING_SYNC, "Booking saved — Pending sync", "Saved on this phone. Pending sync — the server has not confirmed it yet.", clears = true)
        val h = backgroundScope.harness(saver = Saver(pending))
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        // The message is shown before the screen closes (as Schedule booking's outcome alert).
        assertEquals(SubAlert.Outcome(pending), h.model.alert.value)
        assertTrue(h.closed.isEmpty())
        h.model.alertDone()
        assertEquals(listOf(listOf(MONDAY)), h.closed)
    }

    /** The search field keeps its own words, so the list behind the alert is still the one searched for. */
    @Test
    fun theSearchStaysBehindASavesAlert() = runTest(UnconfinedTestDispatcher()) {
        val pending = finished(BookingSaveOutcomeText.PENDING_SYNC, "Booking saved — Pending sync", "Saved on this phone.", clears = true)
        val h = backgroundScope.harness(saver = Saver(pending))
        h.model.ready()
        h.model.search("volt")
        h.model.selectFirm("F2")
        advanceUntilIdle()
        h.model.confirm()
        advanceUntilIdle()
        assertEquals(SubAlert.Outcome(pending), h.model.alert.value)
        val ui = h.model.ready()
        assertNull("the firm booked is not kept", ui.firmName)
        assertEquals("volt", ui.search)
        assertEquals(listOf("F2"), ui.firms.map { it.id })
    }

    @Test
    fun offlineConfirmIsGreyedWithTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val saver = Saver()
        val h = backgroundScope.harness(saver = saver, online = false)
        h.model.ready()
        h.model.selectFirm("F1")
        advanceUntilIdle()
        assertEquals(SubBlocked.OnlineOnly("Connect to the internet to change this"), h.model.ready().blocked)
        h.model.confirm()
        advanceUntilIdle()
        assertTrue(saver.requests.isEmpty())
    }

    @Test
    fun theScreenSaysWhenTheRulesAreMissing() = runTest(UnconfinedTestDispatcher()) {
        val source = Source().apply { state.value = ScheduleSubcontractorState.RulesUnavailable }
        val h = backgroundScope.harness(source = source)
        assertEquals(ScheduleSubcontractorUi.RulesUnavailable, h.model.ui.first { it != ScheduleSubcontractorUi.Loading })
    }

    @Test
    fun initialsAreTheFirstLettersOfTwoWords() {
        assertEquals("AR", ScheduleSubcontractorModel.initials("Acme Roofing Ltd"))
        assertEquals("V", ScheduleSubcontractorModel.initials("Volt"))
        assertEquals("SC", ScheduleSubcontractorModel.initials("  "))
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val TODAY = "2026-12-14"
        const val MONDAY = "2026-12-14"
        const val TUESDAY = "2026-12-15"
        const val SATURDAY = "2026-12-19"
        const val ORDER_MESSAGE = "Choose an end time after the start time."
        val REFUSED_TIMES = setOf("16:15-16:00")

        fun text(value: JsonElement): String? = (value as? JsonPrimitive)?.takeIf { it.isString }?.content

        fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) ->
            k to when (v) {
                is JsonElement -> v
                is String -> JsonPrimitive(v)
                else -> JsonPrimitive(v?.toString())
            }
        })

        /**
         * The packed 1.124.0 rulebook's answers (node, 16 Dec) for the calls Schedule subcontractor adds to the
         * wizard's: its offline action, unlisted and so online only, and the words then shown.
         */
        val SUB_ANSWERS: Map<String, String> = mapOf(
            """offlineAvailability ["booking.create_subcontractor"]""" to """"onlineOnly"""",
            // The answer JobEditRulesTest gets from the packed script.
            """tidyUkPostcodesInText ["1 High St, London sw1× 9hr"]""" to """"1 High St, London SW1X 9HR"""",
            """#SUBCONTRACTOR_ALL_TRADES []""" to """"All"""",
            """#OFFLINE_ONLINE_ONLY_MESSAGE []""" to """"Connect to the internet to change this"""",
        )

        /**
         * `subcontractorTrades` and `subcontractorFirmList` for the two test firms, by the filter asked; the wrapper
         * is checked against the real engine in core:rulebook SubcontractorFormRulesTest.
         */
        val TRADES = listOf("Electrician", "Roofer")
        val FIRM_LISTS = mapOf(
            """{"trade":null,"query":""}""" to listOf("F1", "F2"),
            """{"trade":null,"query":"volt"}""" to listOf("F2"),
            """{"trade":"Roofer","query":""}""" to listOf("F1"),
        )

        /** `bookingSaveOutcome`'s answer (1.125.0 pack) as the saver hands it on. */
        fun finished(kind: String, title: String, message: String, clears: Boolean) =
            BookingSaveOutcome.Finished(BookingSaveOutcomeText(kind, title, message, clearsSelection = clears, closesScreen = clears))

        val CONFIRMED = finished(BookingSaveOutcomeText.CONFIRMED, "Booking Confirmed", "Operatives have been successfully booked.", clears = true)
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
        val h = backgroundScope.harness(calendarRules = rules, asked = retries.asked)
        assertNull(h.model.ready().month)
        rules.answers = true
        retries.askAndWait()
        runCurrent()
        assertEquals("December 2026", h.model.ready().month?.title)
    }
}
