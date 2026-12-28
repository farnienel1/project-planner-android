package us.projectplanner.android.ui.schedulewizard

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.data.RevisedBooking
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingBreakDeductionText
import us.projectplanner.android.rulebook.bookingBreakText
import us.projectplanner.android.rulebook.bookingHoursBreakdownDays
import us.projectplanner.android.rulebook.bookingHoursCountText
import us.projectplanner.android.rulebook.bookingHoursTiles
import us.projectplanner.android.rulebook.bookingOnSiteHours
import us.projectplanner.android.rulebook.bookingWheelTimes
import us.projectplanner.android.rulebook.CustomHoursFields
import us.projectplanner.android.rulebook.customHoursBookingFields
import us.projectplanner.android.rulebook.customHoursBreakWarning
import us.projectplanner.android.rulebook.customHoursTimesError
import us.projectplanner.android.rulebook.formatOverviewHoursEach
import us.projectplanner.android.rulebook.isWeekendDayKey
import us.projectplanner.android.rulebook.overtimeMultiplierCreateFields
import us.projectplanner.android.rulebook.overtimeMultiplierValidationError
import us.projectplanner.android.rulebook.overtimeRateControl
import us.projectplanner.android.rulebook.overtimeRateCreateControl
import us.projectplanner.android.rulebook.payrollBreakOnDay
import us.projectplanner.android.rulebook.payrollHoursResultEach
import us.projectplanner.android.rulebook.payrollMultipliedHoursEach
import us.projectplanner.android.rulebook.saveHoursLabel
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.unpaidBreakAppliesOnDay
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.BookingEditorController.Companion.clock
import us.projectplanner.android.ui.booking.BookingEditorController.Companion.minutesOf
import us.projectplanner.android.ui.booking.BookingEditorUi
import us.projectplanner.android.ui.booking.BreakCard
import us.projectplanner.android.ui.booking.BreakWarning
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.booking.BreakdownRow
import us.projectplanner.android.ui.booking.CreateHeading
import us.projectplanner.android.ui.booking.EditorMessage
import us.projectplanner.android.ui.booking.Glance
import us.projectplanner.android.ui.booking.HoursReviewUi
import us.projectplanner.android.ui.booking.RateCard
import us.projectplanner.android.ui.booking.RateChip
import us.projectplanner.android.ui.booking.RateOption
import us.projectplanner.android.ui.booking.RateSheet
import us.projectplanner.android.ui.booking.Segment
import us.projectplanner.android.ui.booking.Tile
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.booking.Timeline
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import kotlin.math.abs

/**
 * What the wizard's Hours sheet opens with (iOS `ScheduleOperativeView.operativeCustomHoursSheet`).
 *
 * @property dayKeys every chosen day (iOS `noteDays`), in order; the first is the reference day.
 * @property policies the `OrgPayrollTimePolicy` in effect on each day (`dailyOverviewSettings.payrollPolicy`).
 * @property policyState the first day's working-hours state (`payrollPolicyState`), for the days' breakdown.
 * @property organization the organisation document (`overtimeRateControl`, `overtimeRateCreateControl`).
 * @property weekendNotes `weekendBookingNotes` for the days (the main screen's).
 * @property customWord the `BOOKING_TIME_SLOTS` word custom hours are stored as (`namedSlotKind` "CUSTOM").
 * @property opening `customHoursPrefillForDays`' times, opened on when [initial] has none.
 * @property initial the hours shown now (everyone's, or the person's on the first day), or null.
 * @property personName null: the hours for everyone ("Hours"); else that person's ("Edit booking").
 * @property review ⚙ on a timesheet's labour line, in place of a new booking.
 */
data class WizardHoursSheetInput(
    val dayKeys: List<String>,
    val policies: Map<String, JsonObject>,
    val policyState: JsonElement,
    val organization: JsonObject,
    val weekendNotes: List<String>,
    val customWord: String,
    val opening: Pair<String, String>,
    val initial: ScheduleHoursChoice?,
    val personName: String?,
    val review: HoursReview? = null,
)

/**
 * The sheet as ⚙ on a timesheet's labour line opens it (iOS `TimesheetPayrollLineEditHoursSheet`): one booking of one day,
 * which may end after midnight, saved to that booking.
 */
class HoursReview(
    val subtitle: String,
    /** `TIMESHEET_REVIEW_EDIT_BOOKING_NOTE`. */
    val note: String,
    /** An overtime line shows its rate and no break; a standard line the break and no rate. */
    val overtimeLine: Boolean,
    /** The booking with these hours and what it would pay; [Answered.value] null while they cannot be saved. Null: no rulebook answer. */
    val revised: suspend (ScheduleHoursChoice) -> Answered<RevisedBooking>?,
    /** Saves them to the booking: null once saved, else why not (the sheet stays open and says it). */
    val save: suspend (ScheduleHoursChoice) -> String?,
)

/**
 * The Schedule booking wizard's custom hours sheet (iOS `OperativeCustomHoursSheet` with `createsBooking: true`,
 * `allowsOtMultiplierOverride: true`, BookingHoursEditSheet.swift), drawn by the existing Edit booking screen
 * ([us.projectplanner.android.ui.booking.BookingHoursEditorContent]). It holds the wheels, the break switch and the rate,
 * asks the rulebook for every figure, label and warning, and on Save hands the chosen hours back ([onDone]); it never
 * writes.
 *
 * Rulebook calls, each the iOS sheet's: `isWeekendDayKey` (`selectionHasWeekend`), `unpaidBreakAppliesOnDay` (any day,
 * `breakApplies`), `bookingBreakText`, `payrollBreakOnDay`, `payrollHoursResult` (per rate for the chips),
 * `payrollMultipliedHours`, `formatOverviewHours`, `bookingHoursCountText`, `saveHoursLabel`, `bookingHoursTiles`,
 * `bookingBreakDeductionText`, `bookingHoursBreakdownDays` (every chosen day), `overtimeRateControl`,
 * `overtimeRateCreateControl` + `overtimeMultiplierCreateFields` (`pickedRate`: a pick equal to the organisation's rate
 * is the organisation's), `overtimeMultiplierValidationError` (`validatedOtMultiplier`), `customHoursBreakWarning`,
 * `customHoursBookingFields` (Save's end-after-start check), `bookingWheelTimes` (where the wheels open, 1.127.0 P212;
 * iOS `clampToQuarterHour`) and `bookingOnSiteHours` ("9h on site", 1.127.0 P211; iOS `onSiteHours`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WizardHoursSheet(
    private val engine: RulebookEngine,
    private val timeZone: String,
    private val scope: CoroutineScope,
    val input: WizardHoursSheetInput,
    /** Try again, tapped under "Couldn't load the rules": what had no answer is asked for once more. Null: this page cannot ask. */
    private val asked: Flow<Unit>? = null,
    /** Save (the hours chosen) or Cancel (null). Called once. */
    private val onDone: (ScheduleHoursChoice?) -> Unit,
) {
    private data class Fixed(
        val day: String,
        val policy: JsonObject,
        val weekend: Boolean,
        val breakApplies: Boolean,
        val breakText: JsonObject?,
        val dayBreak: JsonObject?,
        /** `overtimeRateCreateControl(day).organizationMultiplier`. */
        val organizationRate: Double,
    )

    private data class Inputs(
        val start: Int = 0,
        val end: Int = 0,
        /** The time behind the wheel ("07:20") while nobody moved it: the wheel itself can only stand on the nearest quarter hour. */
        val startExact: String? = null,
        val endExact: String? = null,
        /** `midnightFinish`: the sheet opened on a 24:00 finish, so its End wheel offers 24:00. */
        val midnight: Boolean = false,
        val breakOn: Boolean = true,
        val rate: Double? = null,
        val openField: TimeField? = null,
        val error: EditorMessage? = null,
        val rateSheetOpen: Boolean = false,
        val rateSheetPick: Double? = null,
        val warning: BreakWarning? = null,
        val busy: Boolean = false,
        /** Why the hours of a [HoursReview] were not saved. */
        val refusal: String? = null,
    ) {
        /** The times shown, counted and saved: `bookingWheelTimes` only draws the wheels (§37, P212). */
        val startTime: String get() = startExact ?: clock(start)
        val endTime: String get() = endExact ?: clock(end)
        val endsAfterStart: Boolean get() = (minutesOf(endTime) ?: end) > (minutesOf(startTime) ?: start)
    }

    private sealed interface Load {
        data object Loading : Load
        data object Failed : Load
        data class Ready(val fixed: Fixed) : Load
    }

    private val load = MutableStateFlow<Load>(Load.Loading)
    private val inputs = MutableStateFlow(Inputs())
    private val review = input.review
    private val heading = if (review == null) CreateHeading(input.personName) else null
    private val base = BookingEditorUi(
        personName = "", initials = "", subtitle = "", canDelete = false, loading = true, create = heading,
        review = review?.let { HoursReviewUi(it.subtitle, it.note) },
    )
    private var done = false

    /** The sheet's figures and its ear for [asked], until it closes ([finish]). A save on its way is [scope]'s, and goes on. */
    private val whileOpen = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext[Job]))

    val ui: StateFlow<BookingEditorUi> = combine(load, inputs) { l, i -> l to i }
        .mapLatest { (l, i) ->
            when (l) {
                Load.Loading -> base
                Load.Failed -> base.copy(loading = false, rulesUnavailable = true)
                is Load.Ready -> build(l.fixed, i) ?: base.copy(
                    loading = false,
                    rulesUnavailable = true,
                    startText = i.startTime,
                    endText = i.endTime,
                    startMinutes = i.start,
                    endMinutes = i.end,
                )
            }
        }
        .startedAgain(asked) { it.rulesUnavailable }
        .stateIn(whileOpen, SharingStarted.Eagerly, base)

    init {
        whileOpen.launch {
            open()
            asked?.collect { if (load.value == Load.Failed) open() }
        }
    }

    /** What the sheet opens with. No answer: it says so, until [asked]. */
    private suspend fun open() {
        val fixed = loadFixed()
        if (fixed == null) {
            load.value = Load.Failed
            return
        }
        val initial = input.initial
        val start = initial?.start?.trim()?.ifEmpty { null }
        val end = initial?.end?.trim()?.ifEmpty { null }
        // iOS `openingHoursAndMinutes`: the hours' own times, else `customHoursPrefillForDays`' as given. The wheels
        // open where `bookingWheelTimes` says (1.127.0, P212): the nearest quarter hour, 08:00 / 16:30 with no time.
        val times = if (start != null && end != null) start to end else input.opening
        val wheels = engine.bookingWheelTimes(times.first, times.second)
        val startMinutes = minutesOf(wheels?.start)
        val endMinutes = wheels?.let(BookingEditorController::finishMinutes)
        if (wheels == null || startMinutes == null || endMinutes == null) {
            load.value = Load.Failed
            return
        }
        inputs.value = Inputs(
            start = startMinutes,
            end = endMinutes,
            startExact = times.first.trim().takeIf { wheels.startMoved },
            endExact = times.second.trim().takeIf { wheels.endMoved },
            midnight = wheels.midnightFinish,
            // iOS `initialBreakIncluded`: on for new hours, else the hours' own switch.
            breakOn = !(initial?.breakRemoved ?: false),
            rate = initial?.rate,
        )
        load.value = Load.Ready(fixed)
    }

    private suspend fun loadFixed(): Fixed? {
        val day = input.dayKeys.firstOrNull() ?: return null
        val policy = input.policies[day] ?: return null
        var weekend = false
        var breakApplies = false
        for (d in input.dayKeys) {
            if (engine.isWeekendDayKey(d, timeZone) ?: return null) weekend = true
            val p = input.policies[d] ?: return null
            if (engine.unpaidBreakAppliesOnDay(p, d, timeZone) ?: return null) breakApplies = true
        }
        val breakText = engine.bookingBreakText(policy, day, timeZone) ?: return null
        val dayBreak = engine.payrollBreakOnDay(policy, day, timeZone) ?: return null
        val create = engine.overtimeRateCreateControl(input.organization, day, timeZone) ?: return null
        val organizationRate = create.dbl("organizationMultiplier") ?: return null
        return Fixed(day, policy, weekend, breakApplies, breakText.value, dayBreak.value, organizationRate)
    }

    // MARK: - Figures

    /** [hours] at [rate]. */
    private fun probe(hours: JsonObject, rate: Double?) = JsonObject(hours + ("otMultiplierOverride" to (rate?.let(::JsonPrimitive) ?: JsonNull)))

    /** The times on screen as custom hours. */
    private fun custom(i: Inputs, breakRemoved: Boolean = !i.breakOn) = JsonObject(mapOf(
        "timeSlot" to JsonPrimitive(input.customWord),
        "workStartTime" to JsonPrimitive(i.startTime),
        "workEndTime" to JsonPrimitive(i.endTime),
        "isBreakRemoved" to JsonPrimitive(breakRemoved),
    ))

    /** `OvertimeBookingInput` as the iOS sheet passes it (`overtimeRateControl`). */
    private fun rateInput(f: Fixed, i: Inputs) = JsonObject(mapOf(
        "id" to JsonPrimitive("edit"),
        "collection" to JsonPrimitive(BookingCollection.LABOUR),
        "personId" to JsonPrimitive(""),
        "dayKey" to JsonPrimitive(f.day),
    ) + custom(i) + mapOf(
        "otMultiplierOverride" to (i.rate?.let(::JsonPrimitive) ?: JsonNull),
        "status" to JsonNull,
        "jobId" to JsonNull,
        "jobNumber" to JsonNull,
        "jobName" to JsonNull,
    ))

    private data class RateFigure(val clockHours: Double?, val paidHours: Double?, val total: Double)

    /** Everything on screen for these inputs; null when a rule had no answer. */
    private suspend fun build(f: Fixed, i: Inputs): BookingEditorUi? {
        val day = f.day
        val policy = f.policy
        // ⚙ on a timesheet: the booking as the save would leave it, so a Morning or an Afternoon is counted by its slot (4h,
        // where 07:30 to 12:00 as custom hours is 4.5h) until its times are changed.
        val revised = if (review == null) null else review.revised(ScheduleHoursChoice(input.customWord, i.startTime, i.endTime, !i.breakOn, i.rate)) ?: return null
        val hours = revised?.value?.hours ?: custom(i)
        val probe = probe(hours, i.rate)
        // iOS `showsGlance`: a selection with a Saturday or Sunday keeps its figures in the per-day cards.
        val showsGlance = !f.weekend && (review == null || i.endsAfterStart)

        // The rate control (iOS `overtimeRateControl`); a create sheet always shows the card (`createRateControl`).
        val control = engine.overtimeRateControl(rateInput(f, i), input.organization, timeZone)
        val choices: List<Double>? = control?.let { c ->
            val list = (c["steps"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }.toMutableList()
            input.initial?.rate?.let { opened -> if (list.none { abs(it - opened) < 0.0001 }) list.add(opened) }
            list
        }
        val rates: List<Double?> = if (choices != null) listOf<Double?>(null) + choices else emptyList()
        val results = engine.payrollHoursResultEach(listOf(probe) + rates.map { probe(hours, rate = it) }, day, policy, timeZone) ?: return null
        val result = results[0]
        val total = result.dbl("totalPaidHours") ?: return null
        val multipliedEach = engine.payrollMultipliedHoursEach(results) ?: return null
        val multiplied = multipliedEach[0]
        val figures = LinkedHashMap<Double?, RateFigure>()
        rates.forEachIndexed { n, rate ->
            val m = multipliedEach[n + 1]
            figures[rate] = RateFigure(m.value?.dbl("clockHours"), m.value?.dbl("paidHours"), results[n + 1].dbl("totalPaidHours") ?: return null)
        }
        val orgMultiplier = control?.dbl("organizationMultiplier")
        val clockNow = if (choices != null && i.rateSheetOpen) multiplied.value?.dbl("clockHours")?.takeIf { it > 0.005 } else null

        // Every hour figure in one `formatOverviewHours` trip.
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
        fun hoursText(value: Double): String = hoursTexts.getValue(value)

        val glance = if (showsGlance) {
            val count = engine.bookingHoursCountText(total) ?: return null
            val tiles = engine.bookingHoursTiles(policy, day, probe, timeZone) ?: return null
            // "9h on site" (`bookingOnSiteHours`, 1.127.0 P211; iOS `onSiteHours`); none while the finish is not after the start.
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
        val saveLabel = if (showsGlance && review == null) engine.saveHoursLabel(total) ?: return null else null

        val segments = (result["segments"] as? JsonArray).orEmpty().mapNotNull { s ->
            val seg = s as? JsonObject ?: return@mapNotNull null
            val start = minutesOf(seg.text("clockStart")) ?: return@mapNotNull null
            val end = minutesOf(seg.text("clockEnd")) ?: return@mapNotNull null
            Segment(start, end, overtime = seg.text("kind") != "standardWindow")
        }
        val showsBreak = f.breakApplies && i.breakOn
        val timeline = Timeline(segments, if (showsBreak) f.dayBreak?.int("start") else null, if (showsBreak) f.dayBreak?.int("end") else null)

        val breakCard = if (f.breakApplies && review?.overtimeLine != true) {
            val caption = if (i.breakOn) {
                val deduction = engine.bookingBreakDeductionText(policy, day, probe, timeZone) ?: return null
                deduction.value ?: f.breakText?.text("label")
            } else null
            BreakCard(on = i.breakOn, caption = caption.orEmpty(), removedNote = !i.breakOn)
        } else null

        var rateCard: RateCard? = null
        var rateSheet: RateSheet? = null
        if (review?.overtimeLine != false && control != null && choices != null) {
            val titles = HashMap<Double?, String>()
            for (v in titleValues) titles[v] = (v ?: orgMultiplier)?.let(::hoursText).orEmpty()
            fun title(value: Double?) = titles[value].orEmpty()
            fun offered(v: Double) = choices.any { abs(it - v) < 0.0001 }
            fun same(a: Double?, b: Double?) = if (a == null || b == null) a == b else abs(a - b) < 0.0001
            fun paid(v: Double?) = figures[v]?.paidHours?.let(::hoursText)
            fun clockOf(v: Double?) = figures[v]?.clockHours?.takeIf { it > 0.005 }?.let(::hoursText)
            // ×1, Org, ×2, ×3 (owner decision 5), plus the rate on screen when it is none of those (iOS `quickRateOptions`).
            val quick = mutableListOf<Double?>()
            if (offered(1.0)) quick.add(1.0)
            quick.add(null)
            if (offered(2.0)) quick.add(2.0)
            if (offered(3.0)) quick.add(3.0)
            i.rate?.let { current -> if (quick.none { it != null && same(it, current) }) quick.add(current) }
            rateCard = RateCard(quick.map { v -> RateChip(v, title(v), paid(v), selected = same(v, i.rate)) })
            if (i.rateSheetOpen) {
                fun option(v: Double?): RateOption {
                    val clockText = clockOf(v)
                    return RateOption(v, title(v), clockText, if (clockText != null) paid(v) else null)
                }
                val spans = if (clockNow == null) emptyList() else (result["segments"] as? JsonArray).orEmpty().mapNotNull { s ->
                    val seg = s as? JsonObject ?: return@mapNotNull null
                    if (seg.text("kind") == "standardWindow") return@mapNotNull null
                    (seg.text("clockStart") ?: return@mapNotNull null) to (seg.text("clockEnd") ?: return@mapNotNull null)
                }
                val pick = i.rateSheetPick
                val pickedKey = choices.firstOrNull { same(it, pick) }.takeIf { pick != null }
                rateSheet = RateSheet(
                    organizationLabel = control.text("organizationLabel"),
                    overtimeClockHours = clockNow?.let(::hoursText),
                    overtimeSpans = spans,
                    organization = option(null),
                    custom = choices.map(::option),
                    picked = pickedKey,
                    useTotal = figures[pickedKey]?.total?.let { engine.bookingHoursCountText(it) ?: return null },
                    useTitle = title(pickedKey),
                )
            }
        } else if (i.rateSheetOpen) {
            // iOS: "Overtime rates are not available for this booking."
            rateSheet = RateSheet(null, null, emptyList(), null, emptyList(), null, null, "")
        }

        // "How the hours add up" for every chosen day (iOS `hoursBreakdown(on: noteDays…)`), one card per group.
        val answer = engine.bookingHoursBreakdownDays(input.policyState, input.dayKeys, probe, timeZone) ?: return null
        val breakdowns = (answer.value?.get("groups") as? JsonArray).orEmpty().mapNotNull { g ->
            val group = g as? JsonObject ?: return@mapNotNull null
            Breakdown(
                headerDetail = group.text("headerDetail").orEmpty(),
                rows = (group["rows"] as? JsonArray).orEmpty().mapNotNull { r ->
                    val row = r as? JsonObject ?: return@mapNotNull null
                    BreakdownRow(
                        kind = row.text("kind").orEmpty(),
                        label = row.text("label").orEmpty(),
                        details = (row["details"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
                        value = row.text("value").orEmpty(),
                    )
                },
            )
        }

        return BookingEditorUi(
            personName = "",
            initials = "",
            subtitle = "",
            canDelete = false,
            startText = i.startTime,
            endText = i.endTime,
            startMinutes = i.start,
            endMinutes = i.end,
            midnightFinish = i.midnight,
            glance = glance,
            dayBreakLabel = if (showsBreak) f.breakText?.text("label") else null,
            timeline = timeline,
            legendShowsBreak = showsBreak,
            weekendNotes = input.weekendNotes,
            openField = i.openField,
            breakCard = breakCard,
            rateCard = rateCard,
            rateSheet = rateSheet,
            breakdown = breakdowns.firstOrNull(),
            moreBreakdowns = breakdowns.drop(1),
            saveLabel = saveLabel,
            breakWarning = i.warning,
            error = i.error,
            create = heading,
            perDay = input.dayKeys.size > 1,
            review = review?.let { HoursReviewUi(it.subtitle, it.note, amount = revised?.value?.amount, saving = i.busy, refusal = i.refusal) },
        )
    }

    // MARK: - Actions

    private fun ready(): Fixed? = (load.value as? Load.Ready)?.fixed

    private fun finish(choice: ScheduleHoursChoice?) {
        if (done) return
        done = true
        whileOpen.cancel()
        onDone(choice)
    }

    fun cancel() = finish(null)

    /** Save was tapped and has no answer yet: known at once, [ui] only once its figures are worked out again. */
    val saving: Boolean get() = inputs.value.busy

    fun toggleField(field: TimeField) = inputs.update { it.copy(openField = if (it.openField == field) null else field) }

    /** The start wheel moved. Nothing is refused here: whether the finish is after the start is asked at Save (P196). */
    fun setStart(minutes: Int) = inputs.update { it.copy(start = minutes, startExact = null, error = null) }

    /** The end wheel moved. Nothing is refused here: whether the finish is after the start is asked at Save (P196). */
    fun setEnd(minutes: Int) = inputs.update { it.copy(end = minutes, endExact = null, error = null) }

    fun setBreak(on: Boolean) = inputs.update { it.copy(breakOn = on) }

    /** A rate chip (iOS `pickedRate`): `overtimeMultiplierCreateFields` against the day's organisation rate. */
    fun pickRate(rate: Double?) {
        scope.launch { picked(rate)?.let { kept -> inputs.update { it.copy(rate = kept.value) } } }
    }

    fun openRateSheet() = inputs.update { it.copy(rateSheetOpen = true, rateSheetPick = it.rate) }

    fun pickInRateSheet(rate: Double?) = inputs.update { it.copy(rateSheetPick = rate) }

    fun useRateSheetPick() {
        scope.launch {
            val kept = picked(inputs.value.rateSheetPick) ?: return@launch
            inputs.update { it.copy(rate = kept.value, rateSheetOpen = false) }
        }
    }

    fun closeRateSheet() = inputs.update { it.copy(rateSheetOpen = false) }

    /** The rate a pick leaves on screen, or null (with the message) when the rulebook did not answer. */
    private suspend fun picked(rate: Double?): Picked? {
        val f = ready() ?: return null
        if (rate == null) return Picked(null)
        val fields = engine.overtimeMultiplierCreateFields(rate, f.organizationRate)
        if (fields == null) {
            inputs.update { it.copy(error = EditorMessage.RulesUnavailable) }
            return null
        }
        return Picked(fields.dbl("otMultiplierOverride"))
    }

    private data class Picked(val value: Double?)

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

    /** The refusal of a [HoursReview]'s save was read. */
    fun closeRefusal() = inputs.update { it.copy(refusal = null) }

    /** "Go back and change the hours". */
    fun goBack() = inputs.update { it.copy(warning = null) }

    /**
     * The last Save was the unpaid-break prompt confirmed, which already played `warningShown`: the "Check these days"
     * of the same save stays silent (iOS `BookingConflictGate.skipsWarningHaptic`).
     */
    var warnedThisSave = false
        private set

    /** Save (iOS `validateAndSave`; its end-after-start check is the rulebook's `customHoursBookingFields`, P196). */
    fun save(breakWarningConfirmed: Boolean = false) {
        if (inputs.value.busy || done) return
        warnedThisSave = breakWarningConfirmed
        inputs.update { it.copy(busy = true, error = null) }
        scope.launch {
            val choice = try {
                val asked = if (review == null) saved(breakWarningConfirmed) else reviewed(breakWarningConfirmed)
                val refused = if (asked == null || review == null) null else review.save(asked)
                if (refused != null) inputs.update { it.copy(refusal = refused) }
                asked.takeIf { refused == null }
            } finally {
                inputs.update { it.copy(busy = false) }
            }
            if (choice != null) finish(choice)
        }
    }

    private fun fail(message: EditorMessage): ScheduleHoursChoice? {
        inputs.update { it.copy(error = message) }
        return null
    }

    private suspend fun saved(breakWarningConfirmed: Boolean): ScheduleHoursChoice? {
        val f = ready() ?: return fail(EditorMessage.RulesUnavailable)
        val i = inputs.value
        // RULEBOOK §37 `customHoursBookingFields` (1.125.0, P196): the booking's fields, or the rulebook's refusal (a time
        // missing, a finish not after the start, a rate of its own that cannot be booked), before anything else is asked.
        val fields = when (val answer = engine.customHoursBookingFields(i.startTime, i.endTime, !i.breakOn, i.rate, f.organizationRate)) {
            null -> return fail(EditorMessage.RulesUnavailable)
            is CustomHoursFields.Refused -> return fail(EditorMessage.Text(answer.message))
            is CustomHoursFields.Ok -> answer
        }
        val start = fields.workStartTime ?: return fail(EditorMessage.RulesUnavailable)
        val end = fields.workEndTime ?: return fail(EditorMessage.RulesUnavailable)
        if (!mayGoOn(f, i, start, end, breakWarningConfirmed)) return null
        return ScheduleHoursChoice(input.customWord, start, end, breakRemoved = fields.isBreakRemoved, rate = fields.otMultiplierOverride)
    }

    /** The hours of a [HoursReview]: the times may run past midnight (`customHoursTimesError`), and its booking keeps its rate when it is not changed. */
    private suspend fun reviewed(breakWarningConfirmed: Boolean): ScheduleHoursChoice? {
        val f = ready() ?: return fail(EditorMessage.RulesUnavailable)
        val i = inputs.value
        val start = i.startTime
        val end = i.endTime
        val refused = engine.customHoursTimesError(start, end, allowOvernight = true) ?: return fail(EditorMessage.RulesUnavailable)
        refused.value?.let { return fail(EditorMessage.Text(it)) }
        if (!mayGoOn(f, i, start, end, breakWarningConfirmed)) return null
        return ScheduleHoursChoice(input.customWord, start, end, breakRemoved = !i.breakOn, rate = i.rate)
    }

    /** False when the unpaid-break prompt or the rate stops this save: the sheet then says why. */
    private suspend fun mayGoOn(f: Fixed, i: Inputs, start: String, end: String, breakWarningConfirmed: Boolean): Boolean {
        fun stop(message: EditorMessage): Boolean {
            fail(message)
            return false
        }
        // RULEBOOK §8 `customHoursBreakWarning`: confirm before saving custom hours that cover the unpaid break.
        if (f.breakApplies && !breakWarningConfirmed && review?.overtimeLine != true) {
            val custom = JsonObject(mapOf(
                "timeSlot" to JsonPrimitive(input.customWord),
                "workStartTime" to JsonPrimitive(start),
                "workEndTime" to JsonPrimitive(end),
                "isBreakRemoved" to JsonPrimitive(!i.breakOn),
            ))
            val warning = engine.customHoursBreakWarning(f.policy, f.day, custom, timeZone) ?: return stop(EditorMessage.RulesUnavailable)
            val message = warning.value
            if (message != null) {
                val shown = breakWarning(f, i, message) ?: return stop(EditorMessage.RulesUnavailable)
                inputs.update { it.copy(warning = shown) }
                // Feedback guide §4 `warningShown`: the unpaid-break warning stops this save (iOS, haptic only).
                Feedback.play(FeedbackEvent.WARNING_SHOWN)
                return false
            }
        }
        // RULEBOOK §25 `overtimeMultiplierValidationError` (iOS `validatedOtMultiplier`): only a changed rate is checked.
        if (i.rate != input.initial?.rate) {
            val invalid = engine.overtimeMultiplierValidationError(i.rate) ?: return stop(EditorMessage.RulesUnavailable)
            invalid.value?.let { return stop(EditorMessage.Text(it)) }
        }
        return true
    }

    private suspend fun breakWarning(f: Fixed, i: Inputs, message: String): BreakWarning? {
        val (keep, pay) = engine.payrollHoursResultEach(listOf(probe(custom(i), i.rate), probe(custom(i, breakRemoved = true), i.rate)), f.day, f.policy, timeZone) ?: return null
        val totals = listOf(keep.dbl("totalPaidHours") ?: return null, pay.dbl("totalPaidHours") ?: return null)
        val (keepHours, payHours) = engine.formatOverviewHoursEach(totals) ?: return null
        return BreakWarning(
            message = message,
            // The day's unpaid break as the rulebook gives it (`payrollBreakOnDay` minutes); none: the line is left out.
            deductedMinutes = f.dayBreak?.int("minutes"),
            keepHours = keepHours,
            payHours = payHours,
        )
    }
}

private fun JsonObject.dbl(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }
