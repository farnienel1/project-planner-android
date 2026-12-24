package us.projectplanner.android.ui.schedulesub

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.ScheduleSubcontractorSnapshot
import us.projectplanner.android.data.ScheduleSubcontractorSource
import us.projectplanner.android.data.ScheduleSubcontractorState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorBookingDay
import us.projectplanner.android.data.SubcontractorBookingRequest
import us.projectplanner.android.data.SubcontractorBookingSaver
import us.projectplanner.android.data.SubcontractorBookingSaving
import us.projectplanner.android.data.SubcontractorSaveReport
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ScheduleQuickSelectOption
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import us.projectplanner.android.rulebook.bookingDaysMixWeekdayAndWeekend
import us.projectplanner.android.rulebook.scheduleQuickSelectDays
import us.projectplanner.android.rulebook.scheduleQuickSelectOptions
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.rulebook.weekendWeekdayMixMessage
import us.projectplanner.android.ui.dates.OrganizationCalendar
import us.projectplanner.android.ui.dates.PickerMonth
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.ui.schedulewizard.QuickChips
import us.projectplanner.android.ui.schedulewizard.WizardSlot
import us.projectplanner.android.ui.subcontractors.firmUi

/** One firm on the list (iOS `subcontractorRow`): its reader's id, name and trade, and how many people it lists. */
data class SubFirmUi(val id: String, val name: String, val trade: String, val initials: String, val people: Int, val selected: Boolean)

/** One of the picked firm's people (iOS `attendanceSection`'s rows): their id as stored, name and trade, and whether they are ticked. */
data class SubPersonUi(val id: String, val name: String, val trade: String?, val picked: Boolean)

/** One chosen day (iOS `selectedDatesSection`): its label, the slots the rulebook offers that day, and the one picked. */
data class SubDayUi(val dayKey: String, val label: String, val slots: List<String>, val slot: String)

/** Why "Confirm booking" is greyed out (iOS `bookingFooter`'s `missing`), plus the rulebook's online-only gate. */
sealed interface SubBlocked {
    data object Saving : SubBlocked
    data object NoFirm : SubBlocked
    data object NoDates : SubBlocked

    /** Offline: `offlineAvailability('booking.create_subcontractor')` keeps it online only (`OFFLINE_ONLINE_ONLY_MESSAGE`). */
    data class OnlineOnly(val message: String) : SubBlocked
}

/** The slots the chosen days take, for the bottom bar's chip (iOS `summaryLine`). */
enum class SubSlotSummary { NONE, FULL_DAY, CUSTOM, MIXED }

/** A one-off alert over the screen. */
sealed interface SubAlert {
    /** "Date selection": the rulebook's refusal ([message]). */
    data class DateSelection(val message: String) : SubAlert

    /** No rulebook answer before anything was saved: "Couldn't load the rules — try again" (null), or [message]. */
    data class NotSaved(val message: String?) : SubAlert

    /**
     * A save's outcome, in the shared booking save alert's words (`BookingSaveOutcomeAlert`, as Schedule booking). OK
     * closes the screen when [BookingSaveOutcome.closesScreen] (RULEBOOK §37 P187: not for a save that kept nothing).
     */
    data class Outcome(val outcome: BookingSaveOutcome) : SubAlert
}

sealed interface ScheduleSubcontractorUi {
    data object Loading : ScheduleSubcontractorUi
    data object RulesUnavailable : ScheduleSubcontractorUi
    data object NotFound : ScheduleSubcontractorUi

    data class Ready(
        val jobNumber: String,
        val siteName: String,
        /** The job's client (iOS `PPJobHeaderBlock` detail). */
        val clientName: String?,
        val address: String?,
        val smallWorks: Boolean,
        val search: String,
        /** The trade chips after "All trades", as the firms store them. */
        val trades: List<String>,
        /** The trade chip on (null: "All trades"). */
        val trade: String?,
        /** No firm at all ("No sub contractors available. Add one first."). */
        val noFirms: Boolean,
        val firms: List<SubFirmUi>,
        /** The firm picked (iOS shows "Who's attending" once one is). */
        val firmName: String?,
        /** The firm-wide "(General)" switch (iOS `useGeneralAttendance`): on until the booker turns it off. */
        val general: Boolean,
        /** The picked firm's people to tick, in the firm's order; empty while [general] is on, or when it lists nobody. */
        val people: List<SubPersonUi>,
        val todayKey: String,
        val month: PickerMonth?,
        val selectedDays: List<String>,
        val quickOptions: List<ScheduleQuickSelectOption>,
        val quickActive: Int?,
        val quickChips: QuickChips,
        val days: List<SubDayUi>,
        val slotSummary: SubSlotSummary,
        val blocked: SubBlocked?,
        val saving: Boolean,
        val offline: Boolean,
    ) : ScheduleSubcontractorUi
}

/**
 * Schedule subcontractor (slice S8; iOS `ScheduleSubcontractorView.swift`) without Android: the firm, who from it is
 * attending (the whole firm, or the people ticked: 1.144.0, P75 and P218), the days and each day's slot, and the save.
 * Every answer is the rulebook's: the days on offer and their slots (`allowedTimeSlotsOnDay`),
 * the weekday and weekend mix (`bookingDaysMixWeekdayAndWeekend`, `WEEKEND_WEEKDAY_MIX_MESSAGE`), the quick chips
 * (`SCHEDULE_QUICK_SELECT_OPTIONS`, `scheduleQuickSelectDays`), the day labels (`timesheetChangeDayLabel`), the
 * online-only gate (`offlineAvailability`), the save ([SubcontractorBookingSaver]) and what its outcome does
 * ([BookingSaveOutcome.closesScreen] / [BookingSaveOutcome.clearsSelection], RULEBOOK §37 P187). With no answer the screen says "Couldn't load the rules — try again".
 *
 * Where iOS decides in Swift and the rulebook says otherwise, the rulebook wins: the quick chips skip bank holidays,
 * Saturday and Sunday may be booked together (iOS's "Book Saturday and Sunday separately" refusal is not a rule,
 * RULEBOOK §36 P54), `bookedBy` is the booker's name, and a save that kept nothing keeps the screen and says why (iOS
 * dismisses after every save). As iOS, a Custom day is stored without times (web P220).
 *
 * Dates are organisation day keys (`YYYY-MM-DD`, [Session.timeZone]); never the phone's zone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleSubcontractorModel(
    private val engine: RulebookEngine,
    private val source: ScheduleSubcontractorSource,
    private val saver: SubcontractorBookingSaving,
    private val session: Session,
    private val calendar: OrganizationCalendar,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val gate: OfflineGate = OfflineGate(engine),
    /** The screen closes; [bookedDays] are the days kept (the job's week moves to the first), or empty. */
    private val onClose: (bookedDays: List<String>) -> Unit = {},
) {
    private data class Draft(
        val firmId: String? = null,
        /** iOS `useGeneralAttendance`. */
        val general: Boolean = true,
        /** The ids ticked, in the order they were ticked (iOS `selectedContactIds`). */
        val people: List<String> = emptyList(),
        val search: String = "",
        val trade: String? = null,
        /** Each chosen day's slot (iOS `dateTimeSlots`). */
        val days: Map<String, String> = emptyMap(),
        val month: String? = null,
        val quick: Int? = null,
        val saving: Boolean = false,
    )

    private val draft = MutableStateFlow(Draft())
    private val _ui = MutableStateFlow<ScheduleSubcontractorUi>(ScheduleSubcontractorUi.Loading)
    private val _alert = MutableStateFlow<SubAlert?>(null)

    val ui: StateFlow<ScheduleSubcontractorUi> = _ui.asStateFlow()
    val alert: StateFlow<SubAlert?> = _alert.asStateFlow()

    @Volatile private var snapshot: ScheduleSubcontractorSnapshot? = null
    private var started: Job? = null

    /** Starts reading; once per model. */
    fun start() {
        if (started != null) return
        started = combine(source.state(), draft, online) { state, d, on -> Triple(state, d, on) }
            .mapLatest { (state, d, on) -> present(state, d, on) }
            .onEach { _ui.value = it }
            .launchIn(scope)
    }

    private suspend fun present(state: ScheduleSubcontractorState, d: Draft, on: Boolean): ScheduleSubcontractorUi {
        val snap = when (state) {
            ScheduleSubcontractorState.Loading -> return ScheduleSubcontractorUi.Loading
            ScheduleSubcontractorState.RulesUnavailable -> return ScheduleSubcontractorUi.RulesUnavailable
            ScheduleSubcontractorState.NotFound -> return ScheduleSubcontractorUi.NotFound
            is ScheduleSubcontractorState.Ready -> state.snapshot
        }
        snapshot = snap
        val unavailable = ScheduleSubcontractorUi.RulesUnavailable
        val quick = engine.scheduleQuickSelectOptions() ?: return unavailable
        val month = calendar.month(d.month ?: d.days.keys.minOrNull() ?: snap.todayKey)
        val sorted = d.days.keys.sorted()
        val days = sorted.map { day ->
            SubDayUi(
                dayKey = day,
                label = engine.timesheetChangeDayLabel(day) ?: return unavailable,
                slots = engine.allowedTimeSlotsOnDay(day, session.timeZone) ?: return unavailable,
                slot = d.days.getValue(day),
            )
        }
        val gateAnswer = gate.gate(SubcontractorBookingSaver.CREATE_ACTION, on)
        if (gateAnswer == ActionGate.RulesUnavailable) return unavailable
        val firms = snap.firms.map(::firmOf)
        val trades = firms.map { it.trade }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        val picked = firms.firstOrNull { it.id == d.firmId }
        val query = d.search.trim()
        val shown = firms
            .filter { d.trade == null || it.trade == d.trade }
            .filter { query.isEmpty() || it.name.contains(query, ignoreCase = true) || it.trade.contains(query, ignoreCase = true) }
            .sortedBy { it.name }
            .map { it.copy(selected = it.id == d.firmId) }
        val slots = d.days.values.toSet()
        val job = snap.job
        return ScheduleSubcontractorUi.Ready(
            jobNumber = job.text("jobNumber").orEmpty(),
            siteName = job.text("siteName").orEmpty(),
            clientName = (job["client"] as? JsonObject)?.text("name")?.ifBlank { null },
            address = job.text("siteAddress")?.ifBlank { null },
            smallWorks = snap.jobCollection == SMALL_WORKS,
            search = d.search,
            trades = trades,
            trade = d.trade,
            noFirms = firms.isEmpty(),
            firms = shown,
            firmName = picked?.name,
            general = d.general,
            people = if (d.general) emptyList() else snap.firm(d.firmId)?.let(::firmUi)?.people.orEmpty()
                .map { SubPersonUi(it.id, it.name, it.trade, picked = it.id in d.people) },
            todayKey = snap.todayKey,
            month = month,
            selectedDays = sorted,
            quickOptions = quick,
            quickActive = d.quick,
            quickChips = when (snap.holidayStatus) {
                HolidayStatus.Loaded -> QuickChips.READY
                HolidayStatus.Loading -> QuickChips.LOADING
                else -> QuickChips.MISSING
            },
            days = days,
            slotSummary = when {
                slots.isEmpty() -> SubSlotSummary.NONE
                slots.size > 1 -> SubSlotSummary.MIXED
                slots.single() == WizardSlot.FULL_DAY -> SubSlotSummary.FULL_DAY
                else -> SubSlotSummary.CUSTOM
            },
            blocked = when {
                d.saving -> SubBlocked.Saving
                picked == null -> SubBlocked.NoFirm
                d.days.isEmpty() -> SubBlocked.NoDates
                gateAnswer is ActionGate.Disabled -> SubBlocked.OnlineOnly(gateAnswer.message)
                else -> null
            },
            saving = d.saving,
            offline = snap.failedSources > 0,
        )
    }

    /** The firm with this id, as its reader gave it. */
    private fun ScheduleSubcontractorSnapshot.firm(id: String?): JsonObject? = id?.let { wanted -> firms.firstOrNull { it.text("id") == wanted } }

    private fun firmOf(firm: JsonObject): SubFirmUi {
        val name = firm.text("name").orEmpty()
        return SubFirmUi(
            id = firm.text("id").orEmpty(),
            name = name,
            trade = firm.text("subcontractorType").orEmpty(),
            initials = initials(name),
            people = (firm["contacts"] as? JsonArray)?.size ?: 0,
            selected = false,
        )
    }

    // MARK: - Firm

    fun search(text: String) = draft.update { it.copy(search = text) }

    /** A trade chip; null is "All trades". */
    fun trade(trade: String?) = draft.update { it.copy(trade = trade) }

    /**
     * A firm tapped (iOS `selectSubcontractor`): the same firm again clears the firm and the days; another firm is
     * picked and the days become the organisation's today alone, with the first slot the rulebook offers that day.
     * Either way the "(General)" switch is on again and nobody is ticked.
     */
    fun selectFirm(id: String) {
        val d = draft.value
        if (d.saving) return
        if (d.firmId == id) {
            draft.update { it.copy(firmId = null, general = true, people = emptyList(), days = emptyMap(), quick = null) }
            return
        }
        val today = snapshot?.todayKey ?: return
        scope.launch {
            val slot = defaultSlot(today) ?: return@launch post(SubAlert.NotSaved(null))
            draft.update { it.copy(firmId = id, general = true, people = emptyList(), days = mapOf(today to slot), quick = null, month = today) }
        }
    }

    // MARK: - Who's attending

    /** The "(General)" switch (iOS `useGeneralAttendance`). The ticks are kept while it is on, as on the iPhone, but never saved with it on. */
    fun setGeneral(on: Boolean) {
        if (draft.value.saving) return
        draft.update { it.copy(general = on) }
    }

    /** One of the firm's people ticked or unticked. */
    fun togglePerson(id: String) {
        val ready = _ui.value as? ScheduleSubcontractorUi.Ready ?: return
        if (draft.value.saving || ready.people.none { it.id == id }) return
        draft.update { it.copy(people = if (id in it.people) it.people - id else it.people + id) }
    }

    // MARK: - Dates

    /** The month before ([delta] -1) or after (+1). */
    fun showMonth(delta: Int) {
        val ready = _ui.value as? ScheduleSubcontractorUi.Ready ?: return
        val month = ready.month ?: return
        draft.update { it.copy(month = if (delta < 0) month.previousMonthKey else month.nextMonthKey) }
    }

    /**
     * A day tapped (iOS `dayButton`): a chosen day is taken off; a new one is refused when the days would mix a weekday
     * and a weekend (`bookingDaysMixWeekdayAndWeekend`, the "Date selection" alert with `WEEKEND_WEEKDAY_MIX_MESSAGE`),
     * else added with the first slot the rulebook offers that day.
     */
    fun toggleDay(dayKey: String) {
        if (draft.value.saving) return
        scope.launch {
            val d = draft.value
            if (dayKey in d.days) {
                draft.update { it.copy(days = it.days - dayKey, quick = null) }
                return@launch
            }
            val next = (d.days.keys + dayKey).sorted()
            val mixed = engine.bookingDaysMixWeekdayAndWeekend(next, session.timeZone) ?: return@launch post(SubAlert.NotSaved(null))
            if (mixed) {
                post(engine.weekendWeekdayMixMessage()?.let { SubAlert.DateSelection(it) } ?: SubAlert.NotSaved(null))
                return@launch
            }
            val slot = defaultSlot(dayKey) ?: return@launch post(SubAlert.NotSaved(null))
            // The calendar stays on the month shown when a faded day of the next month is picked, as iOS's `currentMonth`.
            val month = d.month ?: (_ui.value as? ScheduleSubcontractorUi.Ready)?.month?.firstKey
            draft.update { it.copy(days = it.days + (dayKey to slot), month = month, quick = null) }
        }
    }

    /** ✕ on a chosen day. */
    fun removeDay(dayKey: String) {
        if (draft.value.saving) return
        draft.update { it.copy(days = it.days - dayKey) }
    }

    /** A quick-select chip (`scheduleQuickSelectDays`: working days from today, bank holidays skipped); each day's slot resets. */
    fun quickSelect(option: ScheduleQuickSelectOption) {
        val snap = snapshot ?: return
        if (draft.value.saving) return
        // The chips skip bank holidays: until both years are in, a chip could pick one (iOS has no such wait).
        if (snap.holidayStatus != HolidayStatus.Loaded) return
        scope.launch {
            val days = engine.scheduleQuickSelectDays(snap.todayKey, option.days, snap.bankHolidays.dayKeys)
                ?: return@launch post(SubAlert.NotSaved(null))
            val slots = days.associateWith { defaultSlot(it) ?: return@launch post(SubAlert.NotSaved(null)) }
            draft.update { it.copy(days = slots, quick = option.days, month = days.minOrNull()) }
        }
    }

    /** A day's slot picked on its segmented control (only a slot the rulebook offers that day). */
    fun selectSlot(dayKey: String, slot: String) {
        val ready = _ui.value as? ScheduleSubcontractorUi.Ready ?: return
        val day = ready.days.firstOrNull { it.dayKey == dayKey } ?: return
        if (slot !in day.slots || draft.value.saving) return
        draft.update { if (dayKey in it.days) it.copy(days = it.days + (dayKey to slot)) else it }
    }

    /** The first slot `allowedTimeSlotsOnDay` offers on [dayKey] (iOS `defaultPickerSlot`: Full day, else Custom). */
    private suspend fun defaultSlot(dayKey: String): String? = engine.allowedTimeSlotsOnDay(dayKey, session.timeZone)?.firstOrNull()

    // MARK: - Save

    /** "Confirm booking" (iOS `save`). */
    fun confirm() {
        val ready = _ui.value as? ScheduleSubcontractorUi.Ready ?: return
        if (ready.blocked != null) return
        val snap = snapshot ?: return
        val d = draft.value
        val firmId = d.firmId ?: return
        if (d.saving) return
        draft.update { it.copy(saving = true) }
        scope.launch {
            // As iOS: each day with its slot, no times (a Custom day's hours are not asked for here; web P220).
            val days = d.days.toSortedMap().map { (dayKey, slot) -> SubcontractorBookingDay(dayKey, slot) }
            val firm = snap.firm(firmId)
            // Only the people the firm still lists: what is ticked on the screen is what is saved.
            val listed = firm?.let(::firmUi)?.people.orEmpty().map { it.id }.toSet()
            val people = if (d.general) emptyList() else d.people.filter { it in listed }
            val request = SubcontractorBookingRequest(firmId, snap.job, snap.jobCollection, days, snap.viewer, snap.managers, people, firm)
            val report = saver.save(session, request)
            Feedback.play(FeedbackDecision.bookingSave(report.outcome))
            finished(report)
        }
    }

    /** Days kept by the last save, for [onClose] once its alert is closed. */
    private var bookedDays: List<String> = emptyList()

    /**
     * What a save's outcome does: the rulebook's `bookingSaveOutcome` (RULEBOOK §37, 1.125.0 P187) through
     * [BookingSaveOutcome.clearsSelection] / [BookingSaveOutcome.closesScreen]. Its `confirmed` kind closes at once
     * (iOS's sound only); any other outcome shows its alert first. A save that kept nothing (not saved, online only, no
     * rulebook answer) keeps the screen and the picks.
     */
    private fun finished(report: SubcontractorSaveReport) {
        val outcome = report.outcome
        if (!outcome.clearsSelection) {
            draft.update { it.copy(saving = false) }
            post(SubAlert.Outcome(outcome))
            return
        }
        bookedDays = report.keptDays
        draft.update { Draft() }
        if (outcome.kind == BookingSaveOutcomeText.CONFIRMED) onClose(bookedDays) else post(SubAlert.Outcome(outcome))
    }

    /** The alert was dismissed; a save outcome's OK closes the screen when [BookingSaveOutcome.closesScreen]. */
    fun alertDone() {
        val done = _alert.value
        _alert.value = null
        if (done is SubAlert.Outcome && done.outcome.closesScreen) onClose(bookedDays)
    }

    private fun post(alert: SubAlert) {
        _alert.value = alert
    }

    companion object {
        private const val SMALL_WORKS = "smallWorks"

        /** iOS initials: the first letters of the first two words, "SC" when none. Display only. */
        fun initials(name: String): String =
            name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().toString() }.ifEmpty { "SC" }
    }
}
