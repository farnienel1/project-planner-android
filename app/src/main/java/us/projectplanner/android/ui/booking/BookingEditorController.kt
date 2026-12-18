package us.projectplanner.android.ui.booking

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.OvertimeRateChoice
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.CustomHoursFields
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import us.projectplanner.android.rulebook.bookingBreakDeductionText
import us.projectplanner.android.rulebook.customHoursBookingFields
import us.projectplanner.android.rulebook.bookingBreakText
import us.projectplanner.android.rulebook.bookingHoursBreakdownDays
import us.projectplanner.android.rulebook.bookingHoursCountText
import us.projectplanner.android.rulebook.bookingHoursTiles
import us.projectplanner.android.rulebook.bookingOnSiteHours
import us.projectplanner.android.rulebook.bookingWheelTimes
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.customHoursBreakWarning
import us.projectplanner.android.rulebook.customHoursPrefillForDays
import us.projectplanner.android.rulebook.formatClockMinutes
import us.projectplanner.android.rulebook.formatOverviewHoursEach
import us.projectplanner.android.rulebook.halfDayWindows
import us.projectplanner.android.rulebook.isWeekendDayKey
import us.projectplanner.android.rulebook.namedSlotKind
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
)

/** What the editor asks its screen to write once it has closed. */
sealed interface BookingEditRequest {
    data class Save(val next: JsonObject, val rate: OvertimeRateChoice?, val summary: SyncSummaryBooking) : BookingEditRequest
    data object Delete : BookingEditRequest
}

/** A message on the editor itself: the rulebook's [Text], or "Couldn't load the rules — try again". */
sealed interface EditorMessage {
    data object RulesUnavailable : EditorMessage
    data class Text(val text: String) : EditorMessage
}

/**
 * Edit booking for one labour, manager schedule or subcontractor booking (iOS `OperativeCustomHoursSheet` opened from
 * `DailyOverviewView.dailyOverviewEditSheet`, the job grid's `projectDetailBookingEditSheet`, and inside
 * `SubcontractorBookingEditSheet`, without its "Operatives on site" until P75; which parts show is
 * [BookingEditOptions]): holds what is on the wheels, asks the rulebook for every figure and label,
 * and on Save builds `next` with [BookingEditRouting]. It never writes: [onDone] hands the request to the screen, which
 * closes the editor and calls [us.projectplanner.android.data.BookingEditor] (iOS closes the sheet, then saves).
 *
 * Rulebook calls (each the iOS sheet's): `parseBookings` / `parseManagerSiteBookings` / `parseSubcontractorBookings`,
 * `namedSlotKind`,
 * `allowedTimeSlotsOnDay` (the chips: exactly its named slots plus Custom; iOS's Swift `slotOffered` also adds the stored
 * slot, known issue #58, proposal P74), `halfDayWindows` + `formatClockMinutes` (`namedSlotTimes`),
 * `customHoursPrefillForDays` (`openingHoursAndMinutes`), `isWeekendDayKey`, `unpaidBreakAppliesOnDay`,
 * `bookingBreakText`, `payrollBreakOnDay`, `weekendBookingNotes`, `payrollHoursResult` (`PayrollHoursEngine.compute`,
 * per rate for the chips), `payrollMultipliedHours`, `bookingHoursCountText`, `saveHoursLabel`, `bookingHoursTiles`,
 * `bookingBreakDeductionText`, `bookingHoursBreakdownDays`, `overtimeRateControl`, `customHoursBreakWarning`,
 * `overtimeMultiplierValidationError`, `overtimeRateCreateControl` + `overtimeMultiplierMoveFields`
 * (`savedOtMultiplierOverride`), and the slot words `BOOKING_TIME_SLOTS` / `MANAGER_TIME_SLOTS`. Each build asks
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
    private val onDone: (BookingEditRequest?) -> Unit,
) {
    private val manager = target.booking.collection == BookingCollection.MANAGER_SCHEDULE
    private val options = target.options

    private sealed interface Load {
        data object Loading : Load
        data object Failed : Load
        data class Ready(val fixed: Fixed) : Load
    }

    /** The wheels' opening minutes, and the time an untouched wheel saves when the rulebook moved it (else null). */
    private data class Wheels(val start: Int, val end: Int, val keepStart: String?, val keepEnd: String?) {
        val minutes: Pair<Int, Int> get() = start to end
    }

    /** What does not change while the editor is open. */
    private data class Fixed(
        val stored: BookingEditRouting.Stored,
        val chips: List<String>,
        val wordOf: Map<String, String>,
        val namedTimes: Map<String, Pair<Int, Int>>,
        /** Where the wheels open, and the time each keeps when it opened moved and is not touched. */
        val openWheels: Wheels,
        /** What the editor opened with: `next` holds only what changed since ([BookingEditRouting.next]). */
        val opened: BookingEditRouting.Opened,
        val weekend: Boolean,
        val breakApplies: Boolean,
        val breakText: JsonObject?,
        val dayBreak: JsonObject?,
        val weekendNotes: List<String>,
    )

    private data class Inputs(
        val slot: String = CUSTOM,
        val start: Int = 0,
        val end: Int = 0,
        /** The start wheel (or a chip) moved it since the editor opened. */
        val startTouched: Boolean = false,
        val endTouched: Boolean = false,
        val breakOn: Boolean = true,
        val rate: Double? = null,
        val openField: TimeField? = null,
        val error: EditorMessage? = null,
        val rateSheetOpen: Boolean = false,
        val rateSheetPick: Double? = null,
        val warning: BreakWarning? = null,
        val confirmDelete: Boolean = false,
        val busy: Boolean = false,
    )

    private val load = MutableStateFlow<Load>(Load.Loading)
    private val inputs = MutableStateFlow(Inputs())

    /** The screen's offline state for this booking's delete (see [setDeleteDisabledReason]). */
    private val deleteBlocked = MutableStateFlow<String?>(null)

    private val base = BookingEditorUi(
        personName = target.personName,
        initials = target.initials,
        subtitle = target.subtitle,
        canDelete = target.canDelete,
        loading = true,
    )

    val ui: StateFlow<BookingEditorUi> = combine(load, inputs, deleteBlocked) { l, i, d -> Triple(l, i, d) }
        .mapLatest { (l, i, d) ->
            when (l) {
                Load.Loading -> base
                Load.Failed -> base.copy(loading = false, rulesUnavailable = true)
                is Load.Ready -> build(l.fixed, i)?.copy(deleteDisabledReason = d) ?: base.copy(
                    loading = false,
                    startText = clock(i.start),
                    endText = clock(i.end),
                    startMinutes = i.start,
                    endMinutes = i.end,
                    error = i.error,
                    rulesUnavailable = true,
                    confirmDelete = i.confirmDelete,
                )
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, base)

    init {
        scope.launch {
            val fixed = loadFixed()
            if (fixed == null) {
                load.value = Load.Failed
                return@launch
            }
            val opened = fixed.opened
            inputs.value = Inputs(
                slot = opened.slot,
                start = fixed.openWheels.start,
                end = fixed.openWheels.end,
                // iOS `initialBreakIncluded`: the booking's own stored break.
                breakOn = !opened.breakRemoved,
                rate = fixed.stored.rate,
            )
            load.value = Load.Ready(fixed)
        }
    }

    // MARK: - Opening

    private suspend fun loadFixed(): Fixed? {
        val booking = target.booking
        val docs = listOf(StoredDocument(booking.id, booking.stored))
        val row = when (booking.collection) {
            BookingCollection.LABOUR -> engine.parseBookings(docs, timeZone)
            BookingCollection.MANAGER_SCHEDULE -> engine.parseManagerSiteBookings(docs, timeZone)
            BookingCollection.SUBCONTRACTOR -> engine.parseSubcontractorBookings(docs, timeZone)
            else -> null
        }?.firstOrNull() ?: return null
        val timeSlot = row.text("timeSlot")
        val kind = engine.namedSlotKind(timeSlot) ?: return null
        val stored = BookingEditRouting.Stored(
            slotKind = kind,
            timeSlot = timeSlot,
            start = row.text("workStartTime")?.trim()?.ifEmpty { null },
            end = row.text("workEndTime")?.trim()?.ifEmpty { null },
            breakRemoved = row.bool("isBreakRemoved") ?: false,
            rate = row.dbl("otMultiplierOverride"),
        )
        val day = target.dayKey
        val policy = target.policy
        val weekend = engine.isWeekendDayKey(day, timeZone) ?: return null
        // No break controls (a subcontractor booking): no switch, no lunch question, no break on the bar.
        val breakApplies = (engine.unpaidBreakAppliesOnDay(policy, day, timeZone) ?: return null) && options.showsBreakControls
        val breakText = engine.bookingBreakText(policy, day, timeZone) ?: return null
        val dayBreak = engine.payrollBreakOnDay(policy, day, timeZone) ?: return null
        val notes = engine.weekendBookingNotes(policy, listOf(day), timeZone) ?: return null

        // The chips: exactly the named slots `allowedTimeSlotsOnDay` offers that day, then Custom (the free-times
        // editor, always shown). A stored slot the rulebook does not offer opens as Custom on its own times (known issue
        // #58: iOS's Swift `slotOffered` also offers the stored slot; proposal P74).
        val allowed = engine.allowedTimeSlotsOnDay(day, timeZone) ?: return null
        val allowedKinds = allowed.map { engine.namedSlotKind(it) ?: return null }
        // No chips on this screen (iOS without `.withSlotChoice`): only Custom, the free times.
        val named = if (options.showsSlotChips) BookingEditRouting.CHIP_ORDER.filter { it in allowedKinds } else emptyList()
        val chips = named + CUSTOM

        // The words this collection stores for each slot.
        val words = engine.constantStrings(if (manager) "MANAGER_TIME_SLOTS" else "BOOKING_TIME_SLOTS") ?: return null
        val wordOf = LinkedHashMap<String, String>()
        for (word in words) {
            val k = engine.namedSlotKind(word) ?: return null
            if (k !in wordOf) wordOf[k] = word
        }
        if (CUSTOM !in wordOf) return null

        // iOS `namedSlotTimes`: a labour booking's own stored times for its stored slot; else `halfDayWindows`. Every
        // time opens the wheels where `bookingWheelTimes` says (1.127.0, P212: the nearest quarter hour).
        val windows = engine.halfDayWindows(policy) ?: return null
        suspend fun window(name: String): Wheels? {
            val w = windows[name] as? JsonObject ?: return null
            val start = engine.formatClockMinutes(w.int("start") ?: return null) ?: return null
            val end = engine.formatClockMinutes(w.int("end") ?: return null) ?: return null
            return wheels(start, end)
        }
        val storedTimes = if (stored.start != null && stored.end != null) (wheels(stored.start, stored.end) ?: return null) else null
        val dayWindow = window("day") ?: return null
        val namedTimes = LinkedHashMap<String, Pair<Int, Int>>()
        for (slot in named) {
            namedTimes[slot] = if (!manager && slot == kind && storedTimes != null) storedTimes.minutes
            else (window(
                when (slot) {
                    BookingEditRouting.AM -> "am"
                    BookingEditRouting.PM -> "pm"
                    else -> "day"
                },
            ) ?: return null).minutes
        }

        // iOS `openingHoursAndMinutes`: the booking's own times; a named slot with none opens on the rulebook's window for
        // that slot (`halfDayWindows`, the kind `namedSlotKind` gave); else `customHoursPrefillForDays`, else the day.
        val kindWindow = when (kind) {
            BookingEditRouting.AM -> window("am")
            BookingEditRouting.PM -> window("pm")
            BookingEditRouting.FULL_DAY -> dayWindow
            else -> null
        }
        val opening = when {
            storedTimes != null -> storedTimes
            kindWindow != null -> kindWindow
            manager -> dayWindow
            else -> {
                val prefill = engine.customHoursPrefillForDays(policy, listOf(day), timeZone) ?: return null
                val p = prefill.value?.takeIf { it.text("kind") != "none" }
                val start = p?.text("start")
                val end = p?.text("end")
                if (start != null && end != null) (wheels(start, end) ?: return null) else dayWindow
            }
        }
        // Opens on the stored slot's chip when the rulebook offers it, else on Custom.
        val openSlot = if (kind in named) kind else CUSTOM
        val openWheels = when {
            // The stored slot's own stored times (they keep the stored time, as Custom's do).
            openSlot != CUSTOM && openSlot == kind && !manager && storedTimes != null -> storedTimes
            else -> namedTimes[openSlot]?.let { (start, end) -> Wheels(start, end, null, null) } ?: opening
        }
        // No break controls: iOS opens the switch off (`isBreakRemoved: true`), and nothing can move it, so it is never sent.
        val openedBreakRemoved = if (options.showsBreakControls) stored.breakRemoved else true
        // "What it opened with" is the time each untouched wheel saves: the stored time where the wheel moved off it.
        val opened = BookingEditRouting.Opened(
            openSlot,
            openWheels.keepStart ?: clock(openWheels.start),
            openWheels.keepEnd ?: clock(openWheels.end),
            openedBreakRemoved,
        )
        return Fixed(
            stored = stored,
            chips = chips,
            wordOf = wordOf,
            namedTimes = namedTimes,
            openWheels = openWheels,
            opened = opened,
            weekend = weekend,
            breakApplies = breakApplies,
            breakText = breakText.value,
            dayBreak = dayBreak.value,
            weekendNotes = notes,
        )
    }

    /**
     * `bookingWheelTimes(start, end)` (1.127.0, P212) as the wheels' minutes, with the time each wheel keeps when it is
     * not touched ([start] / [end] as given, where the rulebook moved it off them). Null: no answer, or an answer the
     * wheels cannot show.
     */
    private suspend fun wheels(start: String, end: String): Wheels? {
        val w = engine.bookingWheelTimes(start, end) ?: return null
        return Wheels(
            start = minutesOf(w.start) ?: return null,
            end = minutesOf(w.end) ?: return null,
            keepStart = if (w.startMoved) start.trim() else null,
            keepEnd = if (w.endMoved) end.trim() else null,
        )
    }

    // MARK: - Figures

    private fun probe(i: Inputs, rate: Double? = i.rate, breakRemoved: Boolean = !i.breakOn) = JsonObject(mapOf(
        "timeSlot" to JsonPrimitive(CUSTOM_HOURS),
        "workStartTime" to JsonPrimitive(clock(i.start)),
        "workEndTime" to JsonPrimitive(clock(i.end)),
        "isBreakRemoved" to JsonPrimitive(breakRemoved),
        "otMultiplierOverride" to (rate?.let(::JsonPrimitive) ?: JsonNull),
    ))

    /** `OvertimeBookingInput` as the iOS sheet passes it (`overtimeRateControl`). */
    private fun rateInput(i: Inputs) = JsonObject(mapOf(
        "id" to JsonPrimitive("edit"),
        "collection" to JsonPrimitive(BookingCollection.LABOUR),
        "personId" to JsonPrimitive(""),
        "dayKey" to JsonPrimitive(target.dayKey),
        "timeSlot" to JsonPrimitive(CUSTOM_HOURS),
        "workStartTime" to JsonPrimitive(clock(i.start)),
        "workEndTime" to JsonPrimitive(clock(i.end)),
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
        val probe = probe(i)
        val valid = i.end > i.start
        val showsGlance = options.showsBreakdown && !f.weekend && valid

        // The rate control first: its steps say which rates get figures, so every figure is asked in one trip.
        val control = if (options.showsRate) engine.overtimeRateControl(rateInput(i), target.organization, timeZone) else null
        val choices: List<Double>? = control?.takeIf { it.bool("show") == true || i.rate != null }?.let { c ->
            val steps = (c["steps"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }
            val list = steps.toMutableList()
            f.stored.rate?.let { stored -> if (list.none { kotlin.math.abs(it - stored) < 0.0001 }) list.add(stored) }
            list
        }
        // The booking as on the wheels, then (for the chips) once per rate: `payrollHoursResult` and
        // `payrollMultipliedHours` each in one batch, the same JSON per booking as the single calls.
        val rates: List<Double?> = if (choices != null && valid) listOf<Double?>(null) + choices else emptyList()
        val results = engine.payrollHoursResultEach(listOf(probe) + rates.map { probe(i, rate = it) }, day, policy, timeZone)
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
            // "9h on site" (`bookingOnSiteHours`, 1.127.0 P211): finish minus start of the wheels; none, no line.
            val onSite = engine.bookingOnSiteHours(clock(i.start), clock(i.end)) ?: return null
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
                val pick = i.rateSheetPick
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
            startText = clock(i.start),
            endText = clock(i.end),
            startMinutes = i.start,
            endMinutes = i.end,
            glance = glance,
            dayBreakLabel = if (f.breakApplies && i.breakOn) f.breakText?.text("label") else null,
            timeline = timeline,
            legendShowsBreak = f.breakApplies && i.breakOn && !options.solidTimeline,
            weekendNotes = f.weekendNotes,
            // Only Custom (a weekend), or an editor opened without a slot choice (My Schedule): no chip row, as iOS.
            slotChips = if (!options.showsSlotChips || f.chips == listOf(CUSTOM)) emptyList() else f.chips,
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
            inlineWheels = options.inlineWheels,
            solidTimeline = options.solidTimeline,
            payeNote = !options.showsBreakControls,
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

    fun selectSlot(slot: String) {
        val f = ready() ?: return
        if (!options.showsSlotChips || slot !in f.chips) return
        val times = f.namedTimes[slot]
        inputs.update { i ->
            if (times == null) i.copy(slot = slot)
            else i.copy(slot = slot, start = times.first, end = times.second, startTouched = true, endTouched = true)
        }
    }

    fun toggleField(field: TimeField) = inputs.update { it.copy(openField = if (it.openField == field) null else field) }

    /**
     * The start wheel moved. Any time is kept: whether a finish is after the start is the rulebook's question at Save
     * (`customHoursBookingFields`, 1.125.0 P196), so the iPhone's Swift guard (`applyStartChange`) is not copied.
     */
    fun setStart(minutes: Int) = inputs.update { synced(it.copy(start = minutes, startTouched = true)) }

    /** The end wheel moved; as [setStart] (iOS `applyEndChange`'s guard is not copied). */
    fun setEnd(minutes: Int) = inputs.update { synced(it.copy(end = minutes, endTouched = true)) }

    /** iOS `syncSlotWithTimes`: wheels moved off a named slot's times make it custom hours. */
    private fun synced(i: Inputs): Inputs {
        val f = ready() ?: return i
        if (i.slot == CUSTOM) return i
        val times = f.namedTimes[i.slot] ?: return i
        return if (times.first != i.start || times.second != i.end) i.copy(slot = CUSTOM) else i
    }


    fun setBreak(on: Boolean) = inputs.update { it.copy(breakOn = on) }

    /** A rate chip: kept as picked (iOS `pickedRate` changes a pick only on a create sheet). */
    fun pickRate(rate: Double?) {
        if (options.showsRate) inputs.update { it.copy(rate = rate) }
    }

    fun openRateSheet() {
        if (options.showsRate) inputs.update { it.copy(rateSheetOpen = true, rateSheetPick = it.rate) }
    }

    fun pickInRateSheet(rate: Double?) = inputs.update { it.copy(rateSheetPick = rate) }

    fun useRateSheetPick() = inputs.update { it.copy(rate = it.rateSheetPick, rateSheetOpen = false) }

    fun closeRateSheet() = inputs.update { it.copy(rateSheetOpen = false) }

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
                // Refused: the editor stays open; the refusal sound has played (iOS `Feedback.play(.actionRefused)`).
                else -> Unit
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
            if (request != null) finish(request)
        }
    }

    private fun fail(message: EditorMessage): BookingEditRequest? {
        inputs.update { it.copy(error = message) }
        return null
    }

    private suspend fun saveRequest(breakWarningConfirmed: Boolean): BookingEditRequest? {
        val f = ready() ?: return fail(EditorMessage.RulesUnavailable)
        val i = inputs.value
        val stored = f.stored
        // A named slot saves as that slot, without the custom-hours break warning.
        if (i.slot != CUSTOM) {
            val rate = rateToSave(f, i) ?: return null
            val word = f.wordOf[i.slot] ?: return fail(EditorMessage.RulesUnavailable)
            val next = withHiddenBreak(BookingEditRouting.next(stored, f.opened, i.slot, clock(i.start), clock(i.end), !i.breakOn, word), stored)
            return BookingEditRequest.Save(next, rate.choice, summary(word, null, null))
        }
        // `bookingWheelTimes` (1.127.0, P212): a wheel that opened moved off the stored time and was not touched keeps it.
        val start = if (!i.startTouched) f.openWheels.keepStart ?: clock(i.start) else clock(i.start)
        val end = if (!i.endTouched) f.openWheels.keepEnd ?: clock(i.end) else clock(i.end)
        // RULEBOOK §37 `customHoursBookingFields` (1.125.0, P196): a time missing or a finish not after the start is refused
        // in the rulebook's words (`CUSTOM_HOURS_MISSING_MESSAGE`, `CUSTOM_HOURS_ORDER_MESSAGE`). The rate is not passed:
        // Edit booking keeps, sets or removes it with `overtimeMultiplierMoveFields` below.
        when (val fields = engine.customHoursBookingFields(start, end, !i.breakOn, null, null)) {
            null -> return fail(EditorMessage.RulesUnavailable)
            is CustomHoursFields.Refused -> return fail(EditorMessage.Text(fields.message))
            is CustomHoursFields.Ok -> Unit
        }
        val customWord = f.wordOf[CUSTOM] ?: return fail(EditorMessage.RulesUnavailable)
        val next = withHiddenBreak(BookingEditRouting.next(stored, f.opened, CUSTOM, start, end, !i.breakOn, customWord), stored)
        // Nothing changed: no lunch question for an untouched booking (the save is then NothingToSave).
        val untouched = next.isEmpty() && i.rate == stored.rate
        // RULEBOOK §8 `customHoursBreakWarning`: confirm before saving custom hours that cover the unpaid break.
        if (f.breakApplies && !breakWarningConfirmed && !untouched) {
            val custom = JsonObject(mapOf(
                "timeSlot" to JsonPrimitive(CUSTOM_HOURS),
                "workStartTime" to JsonPrimitive(start),
                "workEndTime" to JsonPrimitive(end),
                "isBreakRemoved" to JsonPrimitive(!i.breakOn),
            ))
            val warning = engine.customHoursBreakWarning(target.policy, target.dayKey, custom, timeZone)
                ?: return fail(EditorMessage.RulesUnavailable)
            val message = warning.value
            if (message != null) {
                val shown = breakWarning(f, i, message) ?: return fail(EditorMessage.RulesUnavailable)
                inputs.update { it.copy(warning = shown) }
                return null
            }
        }
        val rate = rateToSave(f, i) ?: return null
        val slotAfter = (next["timeSlot"] as? JsonPrimitive)?.content ?: stored.timeSlot
        val timesAfter = if (next.containsKey("timeSlot") || next.containsKey("workStartTime") || next.containsKey("workEndTime")) start to end
        else stored.start to stored.end
        return BookingEditRequest.Save(next, rate.choice, summary(slotAfter, timesAfter.first, timesAfter.second))
    }

    private data class RateResult(val choice: OvertimeRateChoice?)

    /**
     * No break controls (a subcontractor booking): iOS's hidden switch is "removed", so every iOS save of the times writes
     * `isBreakRemoved: true` (`SubcontractorBookingEditSheet`). This sends the hidden switch's state with the times, only
     * when the stored booking does not already say so. Not a rule: the input iOS passes the same builder.
     */
    private fun withHiddenBreak(next: JsonObject, stored: BookingEditRouting.Stored): JsonObject {
        if (options.showsBreakControls || stored.breakRemoved || "isBreakRemoved" in next) return next
        if (SLOT_GROUP.none { it in next }) return next
        return JsonObject(next + ("isBreakRemoved" to JsonPrimitive(true)))
    }

    /**
     * The rate Save passes (iOS `validatedOtMultiplier` then `savedOtMultiplierOverride`): a changed rate the rulebook
     * calls invalid stops the save with its message; otherwise `overtimeMultiplierMoveFields` against the day's
     * organisation rate says keep, set or remove. Null when the save stops.
     */
    private suspend fun rateToSave(f: Fixed, i: Inputs): RateResult? {
        // No rate on this screen (manager grid, subcontractor): none is passed, the stored one stays.
        if (!options.showsRate) return RateResult(null)
        if (i.rate != f.stored.rate) {
            val invalid = engine.overtimeMultiplierValidationError(i.rate) ?: return rateFails(EditorMessage.RulesUnavailable)
            invalid.value?.let { return rateFails(EditorMessage.Text(it)) }
        }
        val create = engine.overtimeRateCreateControl(target.organization, target.dayKey, timeZone)
        val orgMultiplier = create?.dbl("organizationMultiplier") ?: return rateFails(EditorMessage.RulesUnavailable)
        val move = engine.overtimeMultiplierMoveFields(f.stored.rate, i.rate, rateShown = true, organizationMultiplier = orgMultiplier, newDocument = false)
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
            listOf(probe(i), probe(i, breakRemoved = true)), target.dayKey, target.policy, timeZone,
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

    private fun summary(slot: String?, start: String?, end: String?) =
        SyncSummaryBooking(dayKey = target.dayKey, place = target.place, startTime = start, endTime = end, timeSlot = slot)

    companion object {
        /** The custom hours word the iOS sheet's probes use (`TimeSlot.customHours`). */
        private const val CUSTOM_HOURS = "CUSTOM_HOURS"
        val QUARTERS = listOf(0, 15, 30, 45)

        /** The slot fields `next` can carry (`BookingEditRouting.next`): any of them means the times are being saved. */
        private val SLOT_GROUP = listOf("timeSlot", "workStartTime", "workEndTime")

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
