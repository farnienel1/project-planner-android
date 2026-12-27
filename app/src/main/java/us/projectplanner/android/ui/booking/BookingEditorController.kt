package us.projectplanner.android.ui.booking

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.BookingMove
import us.projectplanner.android.data.BookingMoveChoices
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.OvertimeRateChoice
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingWheelTimes
import us.projectplanner.android.rulebook.CustomHoursFields
import us.projectplanner.android.rulebook.EditSlotChip
import us.projectplanner.android.rulebook.EditSlotFields
import us.projectplanner.android.rulebook.EditSlotSave
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.bookingBreakDeductionText
import us.projectplanner.android.rulebook.customHoursBookingFields
import us.projectplanner.android.rulebook.bookingBreakText
import us.projectplanner.android.rulebook.bookingHoursBreakdownDays
import us.projectplanner.android.rulebook.bookingHoursCountText
import us.projectplanner.android.rulebook.bookingHoursTiles
import us.projectplanner.android.rulebook.bookingOnSiteHours
import us.projectplanner.android.rulebook.bookingWheelTimes
import us.projectplanner.android.rulebook.customHoursBreakWarning
import us.projectplanner.android.rulebook.formatOverviewHoursEach
import us.projectplanner.android.rulebook.editSlotBreakWarningHours
import us.projectplanner.android.rulebook.editSlotChoices
import us.projectplanner.android.rulebook.editHoursOnlySave
import us.projectplanner.android.rulebook.editSlotSave
import us.projectplanner.android.rulebook.isWeekendDayKey
import us.projectplanner.android.rulebook.overtimeMultiplierMoveFields
import us.projectplanner.android.rulebook.overtimeMultiplierValidationError
import us.projectplanner.android.rulebook.overtimeRateControl
import us.projectplanner.android.rulebook.overtimeRateCreateControl
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parseSubcontractorBookings
import us.projectplanner.android.rulebook.payrollBreakOnDay
import us.projectplanner.android.rulebook.payrollHoursResultEach
import us.projectplanner.android.rulebook.payrollMultipliedHoursEach
import us.projectplanner.android.rulebook.saveHoursLabel
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.unpaidBreakAppliesOnDay
import us.projectplanner.android.rulebook.weekendBookingNotes
import us.projectplanner.android.ui.booking.BookingEditRouting.CUSTOM
import us.projectplanner.android.ui.components.PageState
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** What opens Edit booking: a Daily Overview or My Schedule row's stored booking and what the screen already knows about it. */
data class BookingEditTarget(
    val booking: EditableBooking,
    val access: BookingAccess,
    /** The booking's organisation day (the Daily Overview day it was opened from). */
    val dayKey: String,
    val personName: String,
    val initials: String,
    /** "Wed 9 Dec · J100 High St" (`timesheetChangeDayLabel` and the row's place). */
    val subtitle: String,
    /** The place for "Not synced" ("J100 High St", "Site survey"). */
    val place: String,
    /** The working hours in effect on [dayKey] (`dailyOverviewSettings.payrollPolicy`, `effectivePayrollTimePolicy`). */
    val policy: JsonObject,
    /** The organisation document (`overtimeRateControl`, `overtimeRateCreateControl`). */
    val organization: JsonObject,
    /** `bookingRemoveAction` said `delete`. */
    val canDelete: Boolean,
    /** Which parts the screen shows (iOS's sheet arguments); Daily Overview's by default. */
    val options: BookingEditOptions = BookingEditOptions(),
    /**
     * A firm's booking: the firm as its reader gives it, for "Operatives on site"; null when it is not loaded (iOS shows
     * no section then) or for any other booking.
     */
    val firm: JsonObject? = null,
    /** Opened from inside a group on the job's day list: the saved edit also leaves the group (`BookingEditor.saveEdit`). */
    val leaveGroup: Boolean = false,
    /** "Wed 9 Dec" (`timesheetChangeDayLabel`), for "Booking not saved". */
    val dayLabel: String = "",
) {
    /** Whose booking and which day ("Sam Lee, Wed 9 Dec"), for "Booking not saved" and what the app says once the page has closed. */
    val about: String get() = listOf(personName, dayLabel).filter { it.isNotBlank() }.joinToString(", ")
}

/**
 * The editor's job picker: its lists, and the job picked from them (null: the booking's own). Null lists: this editor offers no
 * job.
 */
private data class JobPick(val jobs: PageState<BookingMoveChoices>? = null, val picked: BookingMove? = null)

/** What the editor asks its screen to write once it has closed. */
sealed interface BookingEditRequest {
    /**
     * [timesChanged]: the slot or the times are not the stored ones any more ([BookingEditRouting.timesChanged]; [next] has
     * them with a change of the break too). [asksLeave]: leave on that day is asked about though the slot and the times stay
     * (iOS `ScheduleBookingEditSave.asksAboutLeave`).
     */
    data class Save(
        val next: JsonObject,
        val rate: OvertimeRateChoice?,
        val summary: SyncSummaryBooking,
        val timesChanged: Boolean,
        val asksLeave: Boolean = false,
        /** The job it moves to ([BookingAccess.movedToJob]); null: it stays where it is. */
        val movedTo: JsonObject? = null,
        /** The booking as it was stored when Save was pressed, which [rate] was decided on; null: as the editor opened on it. */
        val booking: EditableBooking? = null,
    ) : BookingEditRequest
    data object Delete : BookingEditRequest
}

/** A message on the editor itself: the rulebook's [Text], or "Couldn't load the rules — try again". */
sealed interface EditorMessage {
    data object RulesUnavailable : EditorMessage
    data class Text(val text: String) : EditorMessage

    /** A firm's booking the app or the server would not delete: [why], where it says so. */
    data class NotDeleted(val why: String?) : EditorMessage
}

/**
 * Edit booking for one labour, manager schedule or subcontractor booking (iOS `OperativeCustomHoursSheet` opened from
 * `DailyOverviewView.dailyOverviewEditSheet`, the job grid's `projectDetailBookingEditSheet`, and inside
 * `SubcontractorBookingEditSheet`, with its "Operatives on site" ([FirmPeoplePicks]); which parts show is
 * [BookingEditOptions]): holds what is on the wheels, asks the rulebook for every figure and label,
 * and on Save builds `next` with [BookingEditRouting]. It never writes: [onDone] hands the request to the screen, which
 * closes the editor and calls [us.projectplanner.android.data.BookingEditor] (iOS closes the sheet, then saves).
 *
 * Rulebook calls (each the iOS sheet's): `parseBookings` / `parseManagerSiteBookings` / `parseSubcontractorBookings`;
 * `editSlotChoices` (1.144.0 §4.3, P74: the chips and their words, the one selected, the times to open on, and each
 * named chip's times) and `editSlotSave` (what a labour or manager schedule save stores for the slot), where iOS still
 * decides in Swift (`slotOffered`, `validateAndSave`); `isWeekendDayKey`, `unpaidBreakAppliesOnDay`,
 * `bookingBreakText`, `payrollBreakOnDay`, `weekendBookingNotes`, `payrollHoursResult` (`PayrollHoursEngine.compute`,
 * per rate for the chips), `payrollMultipliedHours`, `bookingHoursCountText`, `saveHoursLabel`, `bookingHoursTiles`,
 * `bookingBreakDeductionText`, `bookingHoursBreakdownDays`, `overtimeRateControl`, `customHoursBreakWarning`,
 * `customHoursBookingFields`, `overtimeMultiplierValidationError`, `overtimeRateCreateControl` +
 * `overtimeMultiplierMoveFields` (`savedOtMultiplierOverride`). Each build asks
 * `payrollHoursResult`, `payrollMultipliedHours` and `formatOverviewHours` through their `…Each` wrappers: the first two
 * in trips of 250 (`batchInTrips`, known issue #125), `formatOverviewHours` in one trip (a sheet's few figures); the same
 * JSON per figure as the single calls (iOS calls them one by one).
 *
 * What the quarter-hour wheels open on is `bookingWheelTimes` (1.127.0, P212; iOS `clampToQuarterHour`): the nearest
 * quarter hour, and a wheel that opened moved off a stored time and is not touched saves the stored time. The
 * "Xh on site" line is `bookingOnSiteHours` (1.127.0, P211; iOS `onSiteHours`, "owner decision 2"). Display only: the
 * wheels' quarter-hour steps and the timeline's positions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookingEditorController(
    private val engine: RulebookEngine,
    val target: BookingEditTarget,
    private val timeZone: String,
    private val scope: CoroutineScope,
    /**
     * Set for a firm's booking (iOS `SubcontractorBookingEditSheet.deleteBooking`, `SubcontractorBookingEditSheet.swift:150–166`):
     * Delete runs while the editor stays open; once the booking is gone the editor closes, and a refused delete keeps it
     * open with the refusal sound only (the call plays its own feedback). Null: Delete closes the editor first and the
     * screen deletes (iOS's labour and manager sheets).
     */
    private val deleteInPlace: (suspend () -> BookingEditResult)? = null,
    /**
     * Set for a firm's booking (iOS `SubcontractorBookingEditSheet.saveBooking`): Save runs while the editor stays open, which
     * closes once the booking is saved or waits on this phone; a refused save says why ([BookingEditorUi.notSaved]) with the
     * times and the people as they were picked. Null: Save closes the editor first and the screen saves.
     */
    private val saveInPlace: (suspend (BookingEditRequest.Save) -> BookingEditResult)? = null,
    /** Somebody pressed Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]). */
    private val asked: Flow<Unit>? = null,
    /** The booking each time the page behind has read it again while the editor is open, made as [BookingEditTarget.booking] ([follow]). */
    private val stored: Flow<EditableBooking>? = null,
    private val onDone: (BookingEditRequest?) -> Unit,
) {
    private val firm = target.booking.collection == BookingCollection.SUBCONTRACTOR
    private val options = target.options

    private sealed interface Load {
        data object Loading : Load
        data object Failed : Load
        data class Ready(val fixed: Fixed) : Load
    }

    /** Where the wheels stand, and the time behind each that the rulebook moved it off (else null). */
    private data class Wheels(
        val start: Int,
        val end: Int,
        val keepStart: String?,
        val keepEnd: String?,
        /** `midnightFinish` (1.166.0): the finish given is 24:00, so the finish wheel offers it. */
        val midnight: Boolean,
    )

    /** What does not change while the editor is open. */
    private data class Fixed(
        /** The slot group as stored. */
        val stored: EditSlotFields,
        /** The overtime rate stored when the editor opened (`otMultiplierOverride`); now it is [Inputs.storedRate]. */
        val rate: Double?,
        /** `editSlotChoices`' chips. */
        val chips: List<EditSlotChip>,
        /** False for a stored Evening or Overtime, which no chip stands for. */
        val slotKnown: Boolean,
        /** The times each named chip shows, by its value (none for Custom: the person's own times). */
        val namedTimes: Map<String, Wheels>,
        /** The opened named slot's own times that day, shown once times were typed: its stored ones then go (§4.3). */
        val dayTimes: Wheels?,
        /** What the wheels open on. */
        val openWheels: Wheels,
        /** What the editor opened with: `next` holds nothing when nothing changed since ([BookingEditRouting.next]). */
        val opened: BookingEditRouting.Opened,
        val weekend: Boolean,
        val breakApplies: Boolean,
        val breakText: JsonObject?,
        val dayBreak: JsonObject?,
        val weekendNotes: List<String>,
        /** A firm's booking whose firm lists people; null: no "Operatives on site". */
        val people: FirmPeoplePicks?,
        /** [BookingEditorUi.bookingNote]. */
        val bookingNote: String?,
    )

    /** The wheels as the person left Custom hours for a named slot: minutes, and the time behind each. */
    private data class CustomWheels(val start: Int, val end: Int, val startExact: String?, val endExact: String?)

    private data class Inputs(
        val slot: String = CUSTOM,
        val start: Int = 0,
        val end: Int = 0,
        /** The time behind the wheel ("07:40") while nobody moved it: the wheel itself can only stand on the nearest quarter hour. */
        val startExact: String? = null,
        val endExact: String? = null,
        /** The person's own times, kept behind a named slot picked after them. */
        val customKept: CustomWheels? = null,
        /** The times typed on the wheels, other than those the editor opened on; a chip never sets or clears them. */
        val typed: Pair<String, String>? = null,
        val breakOn: Boolean = true,
        val rate: Double? = null,
        /** A rate was picked here: it stays, whatever is stored meanwhile. */
        val ratePicked: Boolean = false,
        /** The booking as it is stored now ([follow]), and its overtime rate. */
        val booking: EditableBooking? = null,
        val storedRate: Double? = null,
        val openField: TimeField? = null,
        val error: EditorMessage? = null,
        val rateSheetOpen: Boolean = false,
        /** The rate tapped in "More rates", once one was ([rateSheetPicked]); until then the sheet shows [rate]. */
        val rateSheetPick: Double? = null,
        val rateSheetPicked: Boolean = false,
        val warning: BreakWarning? = null,
        val confirmDelete: Boolean = false,
        val busy: Boolean = false,
        /** [saveInPlace] is on its way. */
        val saving: Boolean = false,
        /** Why [saveInPlace] was refused, until its OK. */
        val notSaved: BookingEditRouting.Outcome.Message? = null,
        /** The people ticked, as ids to save (iOS `selectedContactIds`). */
        val people: List<String> = emptyList(),
    ) {
        /** The times shown, counted and saved: `bookingWheelTimes` only draws the wheels (§37, P212). */
        val startTime: String get() = startExact ?: clock(start)
        val endTime: String get() = endExact ?: clock(end)
        val endsAfterStart: Boolean get() = (minutesOf(endTime) ?: end) > (minutesOf(startTime) ?: start)
    }

    private val load = MutableStateFlow<Load>(Load.Loading)
    private val inputs = MutableStateFlow(Inputs())

    /** The screen's offline state for this booking's delete (see [setDeleteDisabledReason]). */
    private val deleteBlocked = MutableStateFlow<String?>(null)

    /** `BOOKING_PERSON_PAYE_NOTE` while it shows (see [setPayeNote]). */
    private val payeNote = MutableStateFlow<String?>(null)

    /** The job picker ([offerJobs]) and what was picked. */
    private val job = MutableStateFlow(JobPick())

    private val base = BookingEditorUi(
        personName = target.personName,
        initials = target.initials,
        subtitle = target.subtitle,
        canDelete = target.canDelete,
        loading = true,
    )

    val ui: StateFlow<BookingEditorUi> = combine(load, inputs, deleteBlocked, payeNote, job) { l, i, d, p, j -> Triple(l, i, Triple(d, p, j)) }
        .mapLatest { (l, i, notes) ->
            val (d, paye, move) = notes
            when (l) {
                Load.Loading -> base
                Load.Failed -> base.copy(loading = false, rulesUnavailable = true)
                is Load.Ready -> build(l.fixed, i)?.copy(deleteDisabledReason = d, payeNote = paye, onSite = l.fixed.people?.shown(i.people))?.withJob(move) ?: base.copy(
                    loading = false,
                    startText = i.startTime,
                    endText = i.endTime,
                    startMinutes = i.start,
                    endMinutes = i.end,
                    error = i.error,
                    rulesUnavailable = true,
                    confirmDelete = i.confirmDelete,
                )
            }
        }
        .startedAgain(asked) { it.rulesUnavailable }
        .stateIn(scope, SharingStarted.Eagerly, base)

    init {
        scope.launch {
            val fixed = fixedOnceAnswered() ?: return@launch
            val opened = fixed.opened
            inputs.value = Inputs(
                slot = opened.slot,
                start = fixed.openWheels.start,
                end = fixed.openWheels.end,
                startExact = fixed.openWheels.keepStart,
                endExact = fixed.openWheels.keepEnd,
                // iOS `initialBreakIncluded`: the booking's own stored break.
                breakOn = !opened.breakRemoved,
                rate = fixed.rate,
                booking = target.booking,
                storedRate = fixed.rate,
                people = fixed.people?.opened.orEmpty(),
            )
            load.value = Load.Ready(fixed)
            stored?.collectLatest(::follow)
        }
    }

    /** The booking's job as it will be saved, over the header and on the row that opens the picker. */
    private fun BookingEditorUi.withJob(move: JobPick): BookingEditorUi {
        val jobs = move.jobs ?: return this
        val picked = move.picked ?: return copy(job = EditorJob(target.place, jobs))
        return copy(job = EditorJob(picked.place, jobs, movedFrom = target.place.ifBlank { null }), subtitle = listOf(target.dayLabel, picked.place).filter { it.isNotEmpty() }.joinToString(" · "))
    }

    /** The jobs this booking may be moved to ([followMoveJobs]); null: none is offered. */
    fun offerJobs(jobs: PageState<BookingMoveChoices>?) = job.update { it.copy(jobs = jobs) }

    /** A job picked. The booking's own again is no move. */
    fun pickJob(row: SiteAuditJob) = job.update { now ->
        val move = (now.jobs as? PageState.Ready)?.value?.move(row) ?: return@update now
        now.copy(picked = move.takeUnless { it.job.isSameJobAs(target.access.job) })
    }

    /** The same document of the same collection, whatever has changed in it since the editor opened. */
    private fun JsonObject.isSameJobAs(other: JsonObject?) = other != null && text("id") == other.text("id") && text("collection") == other.text("collection")

    /** The PAYE line's words (the rulebook's), or null for none. */
    fun setPayeNote(words: String?) {
        payeNote.value = words
    }

    // MARK: - Opening

    /** [loadFixed], put to the rulebook again on each Try again until it answers; null: no answer, and nobody will ask. */
    private suspend fun fixedOnceAnswered(): Fixed? {
        while (true) {
            loadFixed()?.let { return it }
            load.value = Load.Failed
            (asked ?: return null).first()
        }
    }

    /** [booking] through its reader; null: no answer, or it does not read. */
    private suspend fun read(booking: EditableBooking): JsonObject? {
        val docs = listOf(StoredDocument(booking.id, booking.stored))
        return when (booking.collection) {
            BookingCollection.LABOUR -> engine.parseBookings(docs, timeZone)
            BookingCollection.MANAGER_SCHEDULE -> engine.parseManagerSiteBookings(docs, timeZone)
            BookingCollection.SUBCONTRACTOR -> engine.parseSubcontractorBookings(docs, timeZone)
            else -> null
        }?.firstOrNull()
    }

    /**
     * Somebody saved the booking while the editor is open: the overtime rate on screen, and the hours with it, is the one
     * stored now until one is picked here (web `rateOnScreen`), as every save says what the rate is. The iPhone's sheet keeps
     * the rate it opened with. The times, the break and the people stay as the editor opened on them. No answer: read again
     * on Try again.
     */
    private suspend fun follow(booking: EditableBooking) {
        while (booking != inputs.value.booking) {
            read(booking)?.let { row ->
                val rate = row.dbl("otMultiplierOverride")
                return inputs.update { it.copy(booking = booking, storedRate = rate, rate = if (it.ratePicked) it.rate else rate) }
            }
            (asked ?: return).first()
        }
    }

    private suspend fun loadFixed(): Fixed? {
        val row = read(target.booking) ?: return null
        val people = target.firm?.let { loaded ->
            (FirmPeoplePicks.open(engine, loaded, row) ?: return null).takeIf { it.contacts.isNotEmpty() }
        }
        val stored = EditSlotFields(
            timeSlot = row.text("timeSlot"),
            workStartTime = row.text("workStartTime")?.trim()?.ifEmpty { null },
            workEndTime = row.text("workEndTime")?.trim()?.ifEmpty { null },
            isBreakRemoved = row.bool("isBreakRemoved") ?: false,
        )
        val day = target.dayKey
        val policy = target.policy
        val weekend = engine.isWeekendDayKey(day, timeZone) ?: return null
        // No break controls (a subcontractor booking): no switch, no lunch question, no break on the bar.
        val breakApplies = (engine.unpaidBreakAppliesOnDay(policy, day, timeZone) ?: return null) && options.showsBreakControls
        val breakText = engine.bookingBreakText(policy, day, timeZone) ?: return null
        val dayBreak = engine.payrollBreakOnDay(policy, day, timeZone) ?: return null
        val notes = engine.weekendBookingNotes(policy, listOf(day), timeZone) ?: return null

        // Rulebook 1.144.0 §4.3 (P74): the chips (the day's own slots plus the one the booking stores), the one selected,
        // and the times to open on: the booking's own, else the named slot's that day, else the day's custom hours. Every
        // time opens the wheels where `bookingWheelTimes` says (1.127.0, P212: the nearest quarter hour).
        val choices = engine.editSlotChoices(stored.timeSlot, stored.workStartTime, stored.workEndTime, day, timeZone, policy) ?: return null
        val openWheels = wheels(choices.openedStart ?: return null, choices.openedEnd ?: return null) ?: return null
        // `editSlotSave` is for labour and manager schedule bookings: a firm's booking is its times only (iOS
        // `SubcontractorBookingEditSheet` always saves custom hours), so it has no named slot to pick or keep.
        val openSlot = if (firm) CUSTOM else choices.selected
        val namedTimes = LinkedHashMap<String, Wheels>()
        if (openSlot != CUSTOM) namedTimes[openSlot] = openWheels
        if (options.showsSlotChips) for (chip in choices.chips) {
            if (chip.value == CUSTOM || chip.value in namedTimes) continue
            // A chip the booking does not store: that slot's own times that day (the same rule, asked for a booking
            // that stores the chip with no clock times).
            val times = engine.editSlotChoices(chip.value, null, null, day, timeZone, policy) ?: return null
            namedTimes[chip.value] = wheels(times.openedStart ?: return null, times.openedEnd ?: return null) ?: return null
        }
        // The same for a stored named slot with times of its own.
        val dayTimes = if (options.showsSlotChips && openSlot != CUSTOM && (stored.workStartTime != null || stored.workEndTime != null)) {
            val times = engine.editSlotChoices(openSlot, null, null, day, timeZone, policy) ?: return null
            wheels(times.openedStart ?: return null, times.openedEnd ?: return null) ?: return null
        } else null
        // No break controls: iOS opens the switch off (`isBreakRemoved: true`), and nothing can move it, so it is never sent.
        val openedBreakRemoved = if (options.showsBreakControls) stored.isBreakRemoved else true
        // "What it opened with" is the time behind each wheel: the stored time where the wheel stands off it.
        val opened = BookingEditRouting.Opened(
            openSlot,
            openWheels.keepStart ?: clock(openWheels.start),
            openWheels.keepEnd ?: clock(openWheels.end),
            openedBreakRemoved,
        )
        return Fixed(
            stored = stored,
            rate = row.dbl("otMultiplierOverride"),
            chips = choices.chips,
            slotKnown = choices.storedSlotKnown,
            namedTimes = namedTimes,
            dayTimes = dayTimes,
            openWheels = openWheels,
            opened = opened,
            weekend = weekend,
            breakApplies = breakApplies,
            breakText = breakText.value,
            dayBreak = dayBreak.value,
            weekendNotes = notes,
            people = people,
            // `parseBookingDocument.notes`. The readers of manager and firms' bookings give none (only a labour booking stores
            // notes, `scheduleQuickAddTarget.showNotes`), and the stored document is never read around its reader.
            bookingNote = row.text("notes")?.ifBlank { null },
        )
    }

    /**
     * `bookingWheelTimes(start, end)` (1.127.0, P212) as the wheels' minutes, with the time behind each wheel ([start] /
     * [end] as given, where the rulebook moved it off them). Null: no answer, or an answer the wheels cannot show.
     */
    private suspend fun wheels(start: String, end: String): Wheels? {
        val w = engine.bookingWheelTimes(start, end) ?: return null
        return Wheels(
            start = minutesOf(w.start) ?: return null,
            end = finishMinutes(w) ?: return null,
            keepStart = if (w.startMoved) start.trim() else null,
            keepEnd = if (w.endMoved) end.trim() else null,
            midnight = w.midnightFinish,
        )
    }

    // MARK: - Figures

    /** The times on screen as custom hours. */
    private fun custom(i: Inputs, breakRemoved: Boolean = !i.breakOn) = EditSlotFields(CUSTOM_HOURS, i.startTime, i.endTime, breakRemoved)

    /**
     * The hours the figures are for: what this save would leave on the booking, so a Morning or an Afternoon is paid by its slot
     * (4h, where 07:30 to 12:00 as custom hours is 4.5h). A slot saved without times is asked for with its own times that day,
     * the ones on screen; an Evening or Overtime without times shows the Full day's, so it is asked for as it is stored.
     */
    private suspend fun hours(f: Fixed, i: Inputs): EditSlotFields? {
        if (i.slot == CUSTOM) return custom(i)
        val saved = saved(f, i)?.fields ?: return null
        val shown = saved.workStartTime == null && saved.workEndTime == null && (f.slotKnown || saved.timeSlot != f.stored.timeSlot)
        return if (shown) saved.copy(workStartTime = i.startTime, workEndTime = i.endTime) else saved
    }

    private fun probe(hours: EditSlotFields, rate: Double?) = JsonObject(mapOf(
        "timeSlot" to str(hours.timeSlot),
        "workStartTime" to str(hours.workStartTime),
        "workEndTime" to str(hours.workEndTime),
        "isBreakRemoved" to JsonPrimitive(hours.isBreakRemoved),
        "otMultiplierOverride" to (rate?.let(::JsonPrimitive) ?: JsonNull),
    ))

    private fun str(value: String?) = value?.let(::JsonPrimitive) ?: JsonNull

    /** `OvertimeBookingInput` as the iOS sheet passes it (`overtimeRateControl`). */
    private fun rateInput(i: Inputs) = JsonObject(mapOf(
        "id" to JsonPrimitive("edit"),
        "collection" to JsonPrimitive(BookingCollection.LABOUR),
        "personId" to JsonPrimitive(""),
        "dayKey" to JsonPrimitive(target.dayKey),
        "timeSlot" to JsonPrimitive(CUSTOM_HOURS),
        "workStartTime" to JsonPrimitive(i.startTime),
        "workEndTime" to JsonPrimitive(i.endTime),
        "isBreakRemoved" to JsonPrimitive(!i.breakOn),
        "otMultiplierOverride" to (i.rate?.let(::JsonPrimitive) ?: JsonNull),
        "status" to JsonNull,
        "jobId" to JsonNull,
        "jobNumber" to JsonNull,
        "jobName" to JsonNull,
    ))

    private data class RateFigure(val clockHours: Double?, val paidHours: Double?, val total: Double)

    /** Everything on screen for these inputs; null when a rule had no answer. */
    private suspend fun build(f: Fixed, i: Inputs): BookingEditorUi? {
        val day = target.dayKey
        val policy = target.policy
        val hours = hours(f, i) ?: return null
        val probe = probe(hours, i.rate)
        val valid = i.endsAfterStart
        val showsGlance = options.showsBreakdown && !f.weekend && valid

        // The rate control first: its steps say which rates get figures, so every figure is asked in one trip.
        val control = if (options.showsRate) engine.overtimeRateControl(rateInput(i), target.organization, timeZone) else null
        val choices: List<Double>? = control?.takeIf { it.bool("show") == true || i.rate != null }?.let { c ->
            val steps = (c["steps"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }
            val list = steps.toMutableList()
            // The rate stored now, and those chosen while another one was: each keeps its hours.
            for (rate in listOfNotNull(i.storedRate, i.rate, i.rateSheetPick.takeIf { i.rateSheetPicked })) if (list.none { kotlin.math.abs(it - rate) < 0.0001 }) list.add(rate)
            list
        }
        // The booking as on the wheels, then (for the chips) once per rate: `payrollHoursResult` and
        // `payrollMultipliedHours` each in one batch, the same JSON per booking as the single calls.
        val rates: List<Double?> = if (choices != null && valid) listOf<Double?>(null) + choices else emptyList()
        val results = engine.payrollHoursResultEach(listOf(probe) + rates.map { probe(hours, rate = it) }, day, policy, timeZone)
            ?: return null
        val result = results[0]
        val total = result.dbl("totalPaidHours") ?: return null
        val multipliedEach = engine.payrollMultipliedHoursEach(results) ?: return null
        val multiplied = multipliedEach[0]
        val figures = LinkedHashMap<Double?, RateFigure>()
        rates.forEachIndexed { n, rate ->
            val r = results[n + 1]
            val m = multipliedEach[n + 1]
            figures[rate] = RateFigure(m.value?.dbl("clockHours"), m.value?.dbl("paidHours"), r.dbl("totalPaidHours") ?: return null)
        }
        val orgMultiplier = control?.dbl("organizationMultiplier")
        val clockNow = if (choices != null && i.rateSheetOpen) multiplied.value?.dbl("clockHours")?.takeIf { it > 0.005 } else null

        // Every hour figure on screen as the rulebook writes it (`formatOverviewHours`; iOS `ScheduleCoverageFormat.hours`),
        // in one trip: the rate titles, each rate's paid and overtime hours, the sheet's overtime hours.
        val titleValues: List<Double?> = if (choices != null) listOf<Double?>(null) + choices + listOfNotNull(i.rate) else emptyList()
        val hoursAsked = buildList<Double> {
            titleValues.forEach { v -> (v ?: orgMultiplier)?.let { add(it) } }
            figures.values.forEach { fig ->
                fig.paidHours?.let { add(it) }
                fig.clockHours?.takeIf { it > 0.005 }?.let { add(it) }
            }
            clockNow?.let { add(it) }
        }.distinct()
        val hoursTexts = hoursAsked.zip(engine.formatOverviewHoursEach(hoursAsked) ?: return null).toMap()
        fun hours(value: Double): String = hoursTexts.getValue(value)

        val glance = if (showsGlance) {
            val count = engine.bookingHoursCountText(total) ?: return null
            val tiles = engine.bookingHoursTiles(policy, day, probe, timeZone) ?: return null
            // "9h on site" (`bookingOnSiteHours`, 1.127.0 P211): finish minus start; none, no line.
            val onSite = engine.bookingOnSiteHours(i.startTime, i.endTime) ?: return null
            Glance(
                primary = count,
                onSiteHours = onSite.value?.text,
                tiles = tiles.map { t ->
                    val overtime = t.text("kind") == "overtime"
                    Tile(t.text("value").orEmpty(), t.text("label").orEmpty(), if (overtime) multiplied.value?.text("text") else null, overtime)
                },
            )
        } else null
        val saveLabel = if (showsGlance) engine.saveHoursLabel(total) ?: return null else null

        val timeline = if (valid) {
            val segments = (result["segments"] as? JsonArray).orEmpty().mapNotNull { s ->
                val seg = s as? JsonObject ?: return@mapNotNull null
                val start = minutesOf(seg.text("clockStart")) ?: return@mapNotNull null
                val end = minutesOf(seg.text("clockEnd")) ?: return@mapNotNull null
                Segment(start, end, overtime = !options.solidTimeline && seg.text("kind") != "standardWindow")
            }
            val showsBreak = f.breakApplies && i.breakOn
            Timeline(segments, if (showsBreak) f.dayBreak?.int("start") else null, if (showsBreak) f.dayBreak?.int("end") else null)
        } else null

        val breakCard = if (f.breakApplies) {
            val caption = if (i.breakOn) {
                val deduction = engine.bookingBreakDeductionText(policy, day, probe, timeZone) ?: return null
                deduction.value ?: f.breakText?.text("label")
            } else null
            BreakCard(on = i.breakOn, caption = caption.orEmpty(), removedNote = !i.breakOn)
        } else null

        var rateCard: RateCard? = null
        var rateSheet: RateSheet? = null
        if (control != null && choices != null) {
            val titles = HashMap<Double?, String>()
            for (v in titleValues) titles[v] = (v ?: orgMultiplier)?.let(::hours).orEmpty()
            val paidTexts = HashMap<Double?, String?>()
            val clockTexts = HashMap<Double?, String?>()
            for ((v, fig) in figures) {
                paidTexts[v] = fig.paidHours?.let(::hours)
                clockTexts[v] = fig.clockHours?.takeIf { it > 0.005 }?.let(::hours)
            }
            fun title(value: Double?) = titles[value].orEmpty()
            fun offered(v: Double) = choices.any { kotlin.math.abs(it - v) < 0.0001 }
            fun same(a: Double?, b: Double?) = if (a == null || b == null) a == b else kotlin.math.abs(a - b) < 0.0001
            val quick = mutableListOf<Double?>()
            if (offered(1.0)) quick.add(1.0)
            quick.add(null)
            if (offered(2.0)) quick.add(2.0)
            if (offered(3.0)) quick.add(3.0)
            i.rate?.let { current -> if (quick.none { it != null && same(it, current) }) quick.add(current) }
            rateCard = RateCard(quick.map { v ->
                RateChip(v, title(v), paidTexts[v], selected = same(v, i.rate))
            })
            if (i.rateSheetOpen) {
                fun option(v: Double?): RateOption {
                    val clockText = clockTexts[v]
                    return RateOption(v, title(v), clockText, if (clockText != null) paidTexts[v] else null)
                }
                val spans = if (clockNow == null) emptyList() else (result["segments"] as? JsonArray).orEmpty().mapNotNull { s ->
                    val seg = s as? JsonObject ?: return@mapNotNull null
                    if (seg.text("kind") == "standardWindow") return@mapNotNull null
                    val a = seg.text("clockStart") ?: return@mapNotNull null
                    val b = seg.text("clockEnd") ?: return@mapNotNull null
                    a to b
                }
                val pick = if (i.rateSheetPicked) i.rateSheetPick else i.rate
                val pickedKey = choices.firstOrNull { same(it, pick) }.takeIf { pick != null }
                val pickedTotal = figures[pickedKey]?.total
                rateSheet = RateSheet(
                    organizationLabel = control.text("organizationLabel"),
                    overtimeClockHours = clockNow?.let(::hours),
                    overtimeSpans = spans,
                    organization = option(null),
                    custom = choices.map(::option),
                    picked = pickedKey,
                    useTotal = pickedTotal?.let { engine.bookingHoursCountText(it) ?: return null },
                    useTitle = title(pickedKey),
                )
            }
        } else if (i.rateSheetOpen && options.showsRate) {
            // iOS: "Overtime rates are not available for this booking."
            rateSheet = RateSheet(null, null, emptyList(), null, emptyList(), null, null, "")
        }

        val breakdown = if (valid && options.showsBreakdown) {
            val answer = engine.bookingHoursBreakdownDays(policy, listOf(day), probe, timeZone) ?: return null
            breakdownOf((answer.value?.get("groups") as? JsonArray)?.firstOrNull())
        } else null

        return BookingEditorUi(
            personName = target.personName,
            initials = target.initials,
            subtitle = target.subtitle,
            canDelete = target.canDelete,
            startText = i.startTime,
            endText = i.endTime,
            startMinutes = i.start,
            endMinutes = i.end,
            // The booking's own finish, or the named slot's shown now: both are the rulebook's answer for those times.
            midnightFinish = f.openWheels.midnight || i.end == MIDNIGHT,
            glance = glance,
            dayBreakLabel = if (f.breakApplies && i.breakOn) f.breakText?.text("label") else null,
            timeline = timeline,
            legendShowsBreak = f.breakApplies && i.breakOn && !options.solidTimeline,
            weekendNotes = f.weekendNotes,
            bookingNote = f.bookingNote,
            // Only one chip (Custom on a weekend: nothing to choose), or an editor opened without a slot choice:
            // no chip row, as iOS.
            slotChips = if (!options.showsSlotChips || f.chips.size < 2) emptyList() else f.chips,
            selectedSlot = i.slot,
            openField = i.openField,
            breakCard = breakCard,
            rateCard = rateCard,
            rateSheet = rateSheet,
            breakdown = breakdown,
            saveLabel = saveLabel,
            breakWarning = i.warning,
            confirmDelete = i.confirmDelete,
            error = i.error,
            saving = i.saving,
            notSaved = i.notSaved,
            inlineWheels = options.inlineWheels,
            solidTimeline = options.solidTimeline,
        )
    }

    // MARK: - Actions

    private fun ready(): Fixed? = (load.value as? Load.Ready)?.fixed

    private val finished = AtomicBoolean(false)

    /** Hands the editor's answer over once: a second tap on Delete, Save or Cancel after the first does nothing. */
    private fun finish(request: BookingEditRequest?) {
        if (finished.compareAndSet(false, true)) onDone(request)
    }

    fun cancel() = finish(null)

    /**
     * A chip picked: a named slot's times show, or Custom's own again. RULEBOOK §4.3 (1.160.0): "picking a chip
     * must never alter the times or break kept behind it", so a named slot picked and then Custom again is no change.
     * Times typed "still count after going back to a named slot": the slot the booking stores then shows that slot's own
     * times that day, which is what the save leaves it with (its stored times go).
     */
    fun selectSlot(slot: String) {
        val f = ready() ?: return
        if (!options.showsSlotChips || f.chips.none { it.value == slot }) return
        inputs.update { i ->
            val times = f.timesOf(slot, i)
            when {
                slot == i.slot -> i
                times != null -> i.copy(
                    slot = slot, start = times.start, end = times.end, startExact = times.keepStart, endExact = times.keepEnd,
                    customKept = if (i.slot == CUSTOM) CustomWheels(i.start, i.end, i.startExact, i.endExact) else i.customKept,
                )
                // Custom with no times of the person's own yet starts from the slot's on the wheels.
                else -> i.customKept?.let { i.copy(slot = slot, start = it.start, end = it.end, startExact = it.startExact, endExact = it.endExact) }
                    ?: i.copy(slot = slot)
            }
        }
    }

    /** The times the named [slot] shows; null for Custom. */
    private fun Fixed.timesOf(slot: String, i: Inputs): Wheels? =
        if (i.typed != null && slot == opened.slot) dayTimes ?: namedTimes[slot] else namedTimes[slot]

    fun toggleField(field: TimeField) = inputs.update { it.copy(openField = if (it.openField == field) null else field) }

    /**
     * The start wheel moved. Any time is kept: whether a finish is after the start is the rulebook's question at Save
     * (`customHoursBookingFields`, 1.125.0 P196), so the iPhone's Swift guard (`applyStartChange`) is not copied.
     */
    fun setStart(minutes: Int) = inputs.update { if (it.showsNamed(it.startTime, minutes)) it else synced(it.copy(start = minutes, startExact = null)) }

    /** The end wheel moved; as [setStart] (iOS `applyEndChange`'s guard is not copied). */
    fun setEnd(minutes: Int) = inputs.update { if (it.showsNamed(it.endTime, minutes)) it else synced(it.copy(end = minutes, endExact = null)) }

    /**
     * A tap on the time a named slot already shows: nothing moved, so the slot and its stored time stay. A stored 07:20 shows as
     * 07:20 with its wheel on 07:15, so a tap there is another time, 07:15 (before, it did nothing: known issue #1707).
     */
    private fun Inputs.showsNamed(shown: String, tapped: Int) = slot != CUSTOM && shown == clock(tapped)

    /**
     * iOS `syncSlotWithTimes`: a wheel moved on a named slot makes it custom hours. With no chip row
     * nothing on screen names the slot, so wheels moved back to the times a named slot opened on are that slot again, untouched:
     * nobody changed the hours (RULEBOOK §4.3, 1.160.0). With the row, the Custom chip stays picked, as on the iPhone.
     * "Back where it opened" is asked of the times shown: a wheel cannot go back to 07:20, only to 07:15, which is another start.
     */
    private fun synced(i: Inputs): Inputs {
        val f = ready() ?: return i
        val opened = i.startTime == f.opened.start && i.endTime == f.opened.end
        val moved = i.copy(slot = CUSTOM, typed = (i.startTime to i.endTime).takeUnless { opened })
        val back = !options.showsSlotChips && f.opened.slot != CUSTOM && opened
        return if (back) moved.copy(slot = f.opened.slot, startExact = f.openWheels.keepStart, endExact = f.openWheels.keepEnd) else moved
    }

    fun setBreak(on: Boolean) = inputs.update { it.copy(breakOn = on) }

    /** A rate chip: kept as picked (iOS `pickedRate` changes a pick only on a create sheet). */
    fun pickRate(rate: Double?) {
        if (options.showsRate) inputs.update { it.copy(rate = rate, ratePicked = true) }
    }

    fun openRateSheet() {
        if (options.showsRate) inputs.update { it.copy(rateSheetOpen = true, rateSheetPicked = false) }
    }

    fun pickInRateSheet(rate: Double?) = inputs.update { it.copy(rateSheetPick = rate, rateSheetPicked = true) }

    /** Nothing tapped in the sheet: nothing was picked, and the rate goes on as it was. */
    fun useRateSheetPick() {
        if (inputs.value.rateSheetPicked) pickRate(inputs.value.rateSheetPick)
        closeRateSheet()
    }

    fun closeRateSheet() = inputs.update { it.copy(rateSheetOpen = false, rateSheetPicked = false) }

    /** One of the firm's people ticked or unticked ("Operatives on site"). */
    fun togglePerson(contactId: String) {
        val people = ready()?.people ?: return
        if (inputs.value.busy) return
        inputs.update { it.copy(people = people.toggle(it.people, contactId)) }
    }

    fun requestDelete() {
        if (target.canDelete && deleteBlocked.value == null) inputs.update { it.copy(confirmDelete = true) }
    }

    /**
     * The screen's answer for this delete now (iOS `deleteDisabledReason`): the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`
     * when the delete is online only and the phone is offline (`OfflineGate`), null when it may be used.
     */
    fun setDeleteDisabledReason(reason: String?) {
        deleteBlocked.value = reason
        if (reason != null) inputs.update { it.copy(confirmDelete = false) }
    }

    fun keepBooking() = inputs.update { it.copy(confirmDelete = false) }

    fun confirmDelete() {
        inputs.update { it.copy(confirmDelete = false) }
        if (!target.canDelete || deleteBlocked.value != null) return
        val inPlace = deleteInPlace ?: return finish(BookingEditRequest.Delete)
        // iOS `if isSaving { return }`.
        if (inputs.value.busy || finished.get()) return
        inputs.update { it.copy(busy = true, error = null) }
        scope.launch {
            val result = try {
                inPlace()
            } finally {
                inputs.update { it.copy(busy = false) }
            }
            when (result) {
                // Gone (iOS: no longer in `subcontractorStore.bookings`): the editor closes.
                BookingEditResult.Confirmed, BookingEditResult.DroppedLocal, BookingEditResult.PendingSync,
                BookingEditResult.Queued, BookingEditResult.NothingToSave -> finish(null)
                // No rulebook answer: "Couldn't load the rules — try again" in the editor (AGENTS.md rule 3).
                BookingEditResult.RulesUnavailable -> inputs.update { it.copy(error = EditorMessage.RulesUnavailable) }
                // Nobody to tell: another account is signed in now.
                BookingEditResult.AccountChanged -> Unit
                // Refused: the editor stays open and says why. The iPhone only plays the refusal sound (`Feedback.play(.actionRefused)`).
                else -> inputs.update {
                    it.copy(error = EditorMessage.NotDeleted((BookingEditRouting.deleteOutcome(result, labour = true) as? BookingEditRouting.Outcome.NotDeleted)?.text))
                }
            }
        }
    }

    /** "Keep the break": the save again with the switch as it is. */
    fun keepBreak() {
        inputs.update { it.copy(warning = null) }
        save(breakWarningConfirmed = true)
    }

    /** "Pay the full day": the switch off, then the same save. */
    fun payFullDay() {
        inputs.update { it.copy(warning = null, breakOn = false) }
        save(breakWarningConfirmed = true)
    }

    /** "Go back and change the hours". */
    fun goBack() = inputs.update { it.copy(warning = null) }

    /** Save (iOS `validateAndSave`). */
    fun save(breakWarningConfirmed: Boolean = false) {
        if (inputs.value.busy || finished.get()) return
        inputs.update { it.copy(busy = true, error = null) }
        scope.launch {
            val request = try {
                saveRequest(breakWarningConfirmed)
            } finally {
                inputs.update { it.copy(busy = false) }
            }
            when {
                request == null -> Unit
                saveInPlace == null -> finish(request)
                else -> saveHere(request, saveInPlace)
            }
        }
    }

    /** [saveInPlace], with the editor open until the booking is saved. */
    private suspend fun saveHere(request: BookingEditRequest.Save, save: suspend (BookingEditRequest.Save) -> BookingEditResult) {
        inputs.update { it.copy(busy = true, saving = true) }
        val result = try {
            save(request)
        } finally {
            inputs.update { it.copy(busy = false, saving = false) }
        }
        when (result) {
            BookingEditResult.Confirmed, BookingEditResult.DroppedLocal, BookingEditResult.PendingSync,
            BookingEditResult.Queued, BookingEditResult.NothingToSave -> finish(null)
            // No rulebook answer: "Couldn't load the rules — try again" in the editor (AGENTS.md rule 3).
            BookingEditResult.RulesUnavailable -> inputs.update { it.copy(error = EditorMessage.RulesUnavailable) }
            // Nobody to tell: another account is signed in now.
            BookingEditResult.AccountChanged -> Unit
            else -> inputs.update { it.copy(notSaved = (BookingEditRouting.editOutcome(result, target) as? BookingEditRouting.Outcome.NotSaved)?.why) }
        }
    }

    /** OK on "Booking not saved": back to the hours as they were typed. */
    fun closeNotSaved() = inputs.update { it.copy(notSaved = null) }

    private fun fail(message: EditorMessage): BookingEditRequest.Save? {
        inputs.update { it.copy(error = message) }
        return null
    }

    private suspend fun saveRequest(breakWarningConfirmed: Boolean): BookingEditRequest.Save? {
        val f = ready() ?: return fail(EditorMessage.RulesUnavailable)
        val i = inputs.value
        val stored = f.stored
        val start = i.startTime
        val end = i.endTime
        // A named slot saves as that slot, without the custom-hours check or break warning.
        if (i.slot != CUSTOM) {
            val rate = rateToSave(i) ?: return null
            val saved = saved(f, i) ?: return fail(EditorMessage.RulesUnavailable)
            return request(f, i, saved, BookingEditRouting.next(stored, saved), rate)
        }
        // RULEBOOK §37 `customHoursBookingFields` (1.125.0, P196): a time missing or a finish not after the start is refused
        // in the rulebook's words (`CUSTOM_HOURS_MISSING_MESSAGE`, `CUSTOM_HOURS_ORDER_MESSAGE`). The rate is not passed:
        // Edit booking keeps, sets or removes it with `overtimeMultiplierMoveFields` below. Times nobody changed are not
        // asked: "A stored overnight booking whose times are not changed still saves" (§37).
        if (start != f.opened.start || end != f.opened.end) when (val fields = engine.customHoursBookingFields(start, end, !i.breakOn, null, null)) {
            null -> return fail(EditorMessage.RulesUnavailable)
            is CustomHoursFields.Refused -> return fail(EditorMessage.Text(fields.message))
            is CustomHoursFields.Ok -> Unit
        }
        val saved = saved(f, i) ?: return fail(EditorMessage.RulesUnavailable)
        val next = BookingEditRouting.next(stored, saved)
        // A firm's people: no fields when they are as stored.
        val people = f.people?.let { it.write(engine, i.people) ?: return fail(EditorMessage.RulesUnavailable) }.orEmpty()
        // Nothing changed: no lunch question for an untouched booking (the save is then NothingToSave).
        val untouched = job.value.picked == null && next.isEmpty() && people.isEmpty() && i.rate == i.storedRate
        // RULEBOOK §8 `customHoursBreakWarning`: confirm before saving custom hours that cover the unpaid break.
        if (f.breakApplies && !breakWarningConfirmed && !untouched) {
            // An Evening nobody changed never warns (`editSlotBreakWarningHours`).
            val asked = engine.editSlotBreakWarningHours(i.slot, saved) ?: return fail(EditorMessage.RulesUnavailable)
            val warning = engine.customHoursBreakWarning(target.policy, target.dayKey, asked, timeZone)
                ?: return fail(EditorMessage.RulesUnavailable)
            val message = warning.value
            if (message != null) {
                val shown = breakWarning(f, i, message) ?: return fail(EditorMessage.RulesUnavailable)
                inputs.update { it.copy(warning = shown) }
                return null
            }
        }
        val rate = rateToSave(i) ?: return null
        return request(f, i, saved, JsonObject(next + people), rate)
    }

    /**
     * What a save of the page as it stands stores. A firm's booking is a start and a finish only: no slot choice and no break
     * (1.160.0 §4.3). For a named slot the rule is told the times typed, whichever chip is picked now, else those the page
     * opened with: never the times a chip shows.
     */
    private suspend fun saved(f: Fixed, i: Inputs): EditSlotSave? = when {
        firm -> engine.editHoursOnlySave(i.startTime, i.endTime, f.opened.start, f.opened.end, f.stored)
        i.slot != CUSTOM -> slotFields(f, i, i.typed?.first ?: f.opened.start, i.typed?.second ?: f.opened.end)
        else -> slotFields(f, i, i.startTime, i.endTime)
    }

    /** What this save stores for the slot on screen, and whether that changes the hours: `editSlotSave` (§4.3, P74, 1.160.0). */
    private suspend fun slotFields(f: Fixed, i: Inputs, start: String, end: String): EditSlotSave? =
        engine.editSlotSave(
            chip = i.slot,
            collection = target.booking.collection,
            start = start,
            end = end,
            breakRemoved = !i.breakOn,
            // The "Unpaid break" switch is this screen's break choice, for a Full day too (iOS `validateAndSave`); a day
            // with no switch passes none.
            fullDayBreakRemoved = if (f.breakApplies) !i.breakOn else null,
            openedStart = f.opened.start,
            openedEnd = f.opened.end,
            stored = f.stored,
        )

    /** The save handed to the screen, with the booking as it will be for "Not synced". */
    private fun request(f: Fixed, i: Inputs, saved: EditSlotSave, next: JsonObject, rate: RateResult): BookingEditRequest.Save {
        val stored = f.stored
        val move = job.value.picked
        fun after(key: String, before: String?): String? = when (val v = next[key]) {
            null -> before
            else -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content
        }
        return BookingEditRequest.Save(
            if (move == null) next else JsonObject(next + move.fields),
            rate.choice,
            SyncSummaryBooking(
                dayKey = target.dayKey,
                place = move?.place ?: target.place,
                startTime = after("workStartTime", stored.workStartTime),
                endTime = after("workEndTime", stored.workEndTime),
                timeSlot = after("timeSlot", stored.timeSlot),
            ),
            timesChanged = BookingEditRouting.timesChanged(stored, saved),
            asksLeave = asksLeave(f, i, next, rate),
            movedTo = move?.job,
            booking = i.booking,
        )
    }

    /**
     * Whether a save that keeps the slot and the times still asks about leave that day, as the iPhone (24 Dec,
     * `ScheduleBookingEditSave.asksAboutLeave`): something else changed (the break, the rate) and the times shown are other
     * than the stored ones: with no chips, any named slot. Custom hours stored off the quarter hour show as they are stored.
     */
    private fun asksLeave(f: Fixed, i: Inputs, next: JsonObject, rate: RateResult): Boolean {
        val rateChanged = rate.choice != null && rate.choice.multiplier != i.storedRate
        if (next.isEmpty() && !rateChanged) return false
        if (f.opened.slot != CUSTOM) return !target.options.showsSlotChips
        return i.slot == CUSTOM && (i.startTime != f.stored.workStartTime || i.endTime != f.stored.workEndTime)
    }

    private data class RateResult(val choice: OvertimeRateChoice?)

    /**
     * The rate Save passes (iOS `validatedOtMultiplier` then `savedOtMultiplierOverride`): a changed rate the rulebook
     * calls invalid stops the save with its message; otherwise `overtimeMultiplierMoveFields`, with the rate stored now,
     * against the day's organisation rate says keep, set or remove. Null when the save stops.
     */
    private suspend fun rateToSave(i: Inputs): RateResult? {
        // No rate on this screen (manager grid, subcontractor): none is passed, the stored one stays.
        if (!options.showsRate) return RateResult(null)
        if (i.rate != i.storedRate) {
            val invalid = engine.overtimeMultiplierValidationError(i.rate) ?: return rateFails(EditorMessage.RulesUnavailable)
            invalid.value?.let { return rateFails(EditorMessage.Text(it)) }
        }
        val create = engine.overtimeRateCreateControl(target.organization, target.dayKey, timeZone)
        val orgMultiplier = create?.dbl("organizationMultiplier") ?: return rateFails(EditorMessage.RulesUnavailable)
        val move = engine.overtimeMultiplierMoveFields(i.storedRate, i.rate, rateShown = true, organizationMultiplier = orgMultiplier, newDocument = false)
            ?: return rateFails(EditorMessage.RulesUnavailable)
        return RateResult(BookingEditRouting.rateToSave(move))
    }

    private fun rateFails(message: EditorMessage): RateResult? {
        fail(message)
        return null
    }

    private suspend fun breakWarning(f: Fixed, i: Inputs, message: String): BreakWarning? {
        // Both totals in one `payrollHoursResult` trip, then both texts in one `formatOverviewHours` trip.
        val (keep, pay) = engine.payrollHoursResultEach(
            listOf(probe(custom(i), i.rate), probe(custom(i, breakRemoved = true), i.rate)), target.dayKey, target.policy, timeZone,
        ) ?: return null
        val deducted = ((keep.dbl("unpaidBreakHours") ?: 0.0) * 60).roundToInt()
        val totals = listOf(keep.dbl("totalPaidHours") ?: return null, pay.dbl("totalPaidHours") ?: return null)
        val (keepHours, payHours) = engine.formatOverviewHoursEach(totals) ?: return null
        return BreakWarning(
            message = message,
            deductedMinutes = if (deducted > 0) deducted else f.dayBreak?.int("minutes") ?: 0,
            keepHours = keepHours,
            payHours = payHours,
        )
    }

    companion object {
        /** The custom hours word the iOS sheet's probes use (`TimeSlot.customHours`). */
        private const val CUSTOM_HOURS = "CUSTOM_HOURS"
        val QUARTERS = listOf(0, 15, 30, 45)

        /** 24:00 as minutes: the one more choice of a finish wheel that [BookingWheelTimes.midnightFinish] allows it. */
        const val MIDNIGHT = 24 * 60

        /** Where the finish wheel opens: on 24:00 itself when that is the finish, else on `bookingWheelTimes`' quarter hour. */
        fun finishMinutes(wheels: BookingWheelTimes): Int? = if (wheels.midnightFinish) MIDNIGHT else minutesOf(wheels.end)

        /** "HH:mm" for minutes from midnight (the wheels' text). */
        fun clock(minutes: Int): String = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)

        /** "HH:mm" as minutes, for drawing the timeline (display only). */
        fun minutesOf(text: String?): Int? {
            val parts = text?.trim()?.split(":") ?: return null
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            return h * 60 + m
        }
    }
}

private fun JsonObject.dbl(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }
private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
