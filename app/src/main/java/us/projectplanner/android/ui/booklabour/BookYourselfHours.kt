package us.projectplanner.android.ui.booklabour

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.BookLabourSnapshot
import us.projectplanner.android.data.BookLabourSource
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.CustomHoursFields
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingHoursBreakdownDays
import us.projectplanner.android.rulebook.bookingStandardDayOn
import us.projectplanner.android.rulebook.bookingWheelTimes
import us.projectplanner.android.rulebook.customHoursBookingFields
import us.projectplanner.android.rulebook.customHoursBreakWarning
import us.projectplanner.android.rulebook.customHoursTimesError
import us.projectplanner.android.rulebook.formatClockMinutes
import us.projectplanner.android.rulebook.formatOverviewHoursEach
import us.projectplanner.android.rulebook.overtimeMultiplierCreateFields
import us.projectplanner.android.rulebook.overtimeRateCreateControl
import us.projectplanner.android.rulebook.payrollBreakOnDay
import us.projectplanner.android.rulebook.payrollHoursResult
import us.projectplanner.android.rulebook.payrollHoursResultEach
import us.projectplanner.android.rulebook.slotInterval
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.unpaidBreakAppliesOnDay
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.BreakWarning
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.booking.Segment
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.booking.Timeline
import us.projectplanner.android.ui.booking.breakdownOf
import us.projectplanner.android.ui.schedule.ScheduleHoursPiece
import us.projectplanner.android.ui.schedule.ScheduleHoursUi
import us.projectplanner.android.ui.schedulewizard.WizardSlot
import kotlin.math.abs

/** "FULL DAY", "AM" or "PM" with the times it stands for (`slotInterval`). */
data class BookYourselfPreset(val slot: String, val start: String, val end: String)

/** One rate on "Overtime rate", in the rulebook's words ("×1.5 (organisation rate)"). */
data class BookYourselfRate(val value: Double, val label: String, val selected: Boolean)

/** Book yourself in's hours page (iOS `ManagerSelfBookingEntryView`): one page for a named slot and for custom hours. */
data class BookYourselfHoursUi(
    /** "Standard day set: 07:30–16:00": the working hours' own standard day; null when they hold none. */
    val standardDay: Pair<String, String>?,
    /** The days named, when several are booked at once ("Book more than one day"); null for one day, as iOS. */
    val days: String?,
    /** The named slots the days offer (`allowedTimeSlotsOnDay`); none at a weekend. */
    val presets: List<BookYourselfPreset>,
    /** The named slot chosen; null: "Custom hours". */
    val slot: String?,
    /** The times ("HH:mm"), and where the quarter-hour wheels stand (`bookingWheelTimes`). */
    val start: String,
    val end: String,
    val startMinutes: Int,
    val endMinutes: Int,
    /** The End wheel has 24:00 at its end: the page stood on a 24:00 finish. */
    val midnightFinish: Boolean,
    val openField: TimeField?,
    /** The 6:00–18:00 bar (`payrollHoursResult`'s segments) and the unpaid break on it. */
    val pieces: List<ScheduleHoursPiece>,
    val breakPiece: ScheduleHoursPiece?,
    /** "How the hours add up" (`bookingHoursBreakdownDays`), for custom hours. */
    val breakdowns: List<Breakdown>,
    /** "Overtime rate" (`overtimeRateCreateControl`), for custom hours; empty on a named slot. */
    val rates: List<BookYourselfRate>,
    /** The rulebook's refusal of the last Save. */
    val error: String?,
)

/** The hours as set: a named slot with its times, or ([slot] null) custom hours with the rate ([rate] null: the organisation's). */
internal data class BookYourselfSet(
    val slot: String?,
    val start: String,
    val end: String,
    val rate: Double? = null,
    /** The page has stood on a 24:00 finish, so its End wheel keeps offering one. */
    val midnight: Boolean = false,
)

/** The unpaid-break question over the page (`customHoursBreakWarning`), with the hours drawn. */
data class BookYourselfBreakAsk(val warning: BreakWarning, val timeline: Timeline)

/** What Save booking may do. */
internal sealed interface BookYourselfSave {
    data object RulesUnavailable : BookYourselfSave
    data class Refused(val message: String) : BookYourselfSave
    data class Ask(val hours: ScheduleHoursChoice, val ask: BookYourselfBreakAsk) : BookYourselfSave
    data class Book(val hours: ScheduleHoursChoice, val namedSlot: String?) : BookYourselfSave
}

/**
 * The answers of Book yourself in's hours page. Every time, hour, rate and refusal is the rulebook's; null (or
 * [BookYourselfSave.RulesUnavailable]) when any is missing. With several days booked, the times and the drawing are the
 * first day's, and "How the hours add up" is every day's.
 */
internal class BookYourselfHours(
    private val engine: RulebookEngine,
    private val source: BookLabourSource,
    private val timeZone: String,
    /** The `BOOKING_TIME_SLOTS` word custom hours are stored as. */
    private val customWord: suspend () -> String?,
) {
    class Page(val set: BookYourselfSet, val ui: BookYourselfHoursUi)

    private fun policyOn(snap: BookLabourSnapshot, day: String) = snap.daySettings[day]?.get("payrollPolicy") as? JsonObject

    /** The page for [set]; null [set]: as it opens. */
    suspend fun page(snap: BookLabourSnapshot, set: BookYourselfSet?, openField: TimeField?, error: String?): Page? {
        // Every day booked is priced under its own working hours: a day without them shows no page.
        if (snap.dayKeys.any { policyOn(snap, it) == null }) return null
        val day = snap.dayKeys.firstOrNull() ?: return null
        val policy = policyOn(snap, day) ?: return null
        val presets = (source.slots(snap) ?: return null).filter { it != WizardSlot.CUSTOM }.map { preset(it, policy, day) ?: return null }
        val chosen = set?.slot?.let { slot -> presets.firstOrNull { it.slot == slot } }
        val shown = when {
            set != null && set.slot == null -> set
            set != null && chosen != null -> set.copy(start = chosen.start, end = chosen.end)
            else -> opening(snap, presets) ?: return null
        }
        val custom = shown.slot == null
        val booking = choice(shown)?.json() ?: return null
        val wheels = engine.bookingWheelTimes(shown.start, shown.end) ?: return null
        val refused = custom && (engine.customHoursTimesError(shown.start, shown.end) ?: return null).value != null
        // Times the rulebook refuses have no hours to draw or add up (iOS draws nothing until the end is after the start).
        val pieces = if (refused) emptyList() else ScheduleHoursUi.piecesOf(engine.payrollHoursResult(booking, day, policy, timeZone) ?: return null)
        val rest = if (engine.unpaidBreakAppliesOnDay(policy, day, timeZone) ?: return null) (engine.payrollBreakOnDay(policy, day, timeZone) ?: return null).value else null
        val restStart = rest?.whole("start")
        val restEnd = rest?.whole("end")
        val breakdowns = if (!custom || refused) emptyList() else {
            val answer = engine.bookingHoursBreakdownDays(snap.settings["payrollPolicyState"] ?: JsonNull, snap.dayKeys, booking, timeZone) ?: return null
            (answer.value?.get("groups") as? JsonArray).orEmpty().mapNotNull(::breakdownOf)
        }
        val rates = if (!custom) emptyList() else {
            val control = engine.overtimeRateCreateControl(snap.organization, day, timeZone) ?: return null
            val on = shown.rate ?: control.number("prefill") ?: return null
            (control["options"] as? JsonArray ?: return null).map { o ->
                val option = o as? JsonObject ?: return null
                val value = option.number("value") ?: return null
                BookYourselfRate(value, option.text("label") ?: return null, selected = abs(value - on) < SAME)
            }
        }
        val midnight = shown.midnight || wheels.midnightFinish
        val standardStart = policy.text("standardDayStart")
        val standardEnd = policy.text("standardDayEnd")
        return Page(
            shown.copy(midnight = midnight),
            BookYourselfHoursUi(
                standardDay = if (standardStart != null && standardEnd != null) standardStart to standardEnd else null,
                days = snap.dayLine.takeIf { snap.dayKeys.size > 1 },
                presets = presets,
                slot = shown.slot,
                start = shown.start,
                end = shown.end,
                startMinutes = BookingEditorController.minutesOf(wheels.start) ?: return null,
                endMinutes = BookingEditorController.finishMinutes(wheels) ?: return null,
                midnightFinish = midnight,
                openField = openField,
                pieces = pieces,
                breakPiece = if (restStart != null && restEnd != null) ScheduleHoursUi.breakOn(pieces, restStart, restEnd) else null,
                breakdowns = breakdowns,
                rates = rates,
                error = error,
            ),
        )
    }

    /** iOS `init`: FULL DAY when the day offers it, else (a weekend) custom hours on `customHoursPrefillForDays`. */
    private suspend fun opening(snap: BookLabourSnapshot, presets: List<BookYourselfPreset>): BookYourselfSet? {
        presets.firstOrNull { it.slot == WizardSlot.FULL_DAY }?.let { return BookYourselfSet(it.slot, it.start, it.end) }
        val (start, end) = source.prefill(snap) ?: return null
        return BookYourselfSet(null, start, end)
    }

    /** iOS `defaultTimes(for:)`: the slot's own times under the day's working hours. */
    private suspend fun preset(slot: String, policy: JsonObject, dayKey: String): BookYourselfPreset? {
        val ownDay = engine.bookingStandardDayOn(policy, dayKey) ?: return null
        val times = (engine.slotInterval(JsonObject(mapOf("timeSlot" to JsonPrimitive(slot))), ownDay) ?: return null).value ?: return null
        val start = engine.formatClockMinutes(times.whole("start") ?: return null) ?: return null
        val end = engine.formatClockMinutes(times.whole("end") ?: return null) ?: return null
        return BookYourselfPreset(slot, start, end)
    }

    /** The booking: a named slot is stored without times or a rate, as iOS. */
    private suspend fun choice(set: BookYourselfSet): ScheduleHoursChoice? =
        if (set.slot != null) ScheduleHoursChoice(set.slot) else ScheduleHoursChoice(customWord() ?: return null, set.start, set.end, rate = set.rate)

    /** The rate a pick leaves on the booking (`overtimeMultiplierCreateFields`): none when it is the organisation's own. */
    suspend fun rateKept(snap: BookLabourSnapshot, rate: Double): Answered<Double>? {
        val organizationRate = organizationRate(snap) ?: return null
        return Answered((engine.overtimeMultiplierCreateFields(rate, organizationRate) ?: return null).number("otMultiplierOverride"))
    }

    private suspend fun organizationRate(snap: BookLabourSnapshot): Double? =
        engine.overtimeRateCreateControl(snap.organization, snap.dayKeys.firstOrNull() ?: return null, timeZone)?.number("organizationMultiplier")

    suspend fun save(snap: BookLabourSnapshot, set: BookYourselfSet): BookYourselfSave {
        val none = BookYourselfSave.RulesUnavailable
        if (set.slot != null) return BookYourselfSave.Book(ScheduleHoursChoice(set.slot), namedSlot = set.slot)
        val fields = when (val answer = engine.customHoursBookingFields(set.start, set.end, false, set.rate, organizationRate(snap) ?: return none)) {
            null -> return none
            is CustomHoursFields.Refused -> return BookYourselfSave.Refused(answer.message)
            is CustomHoursFields.Ok -> answer
        }
        val hours = ScheduleHoursChoice(
            customWord() ?: return none,
            fields.workStartTime ?: return none,
            fields.workEndTime ?: return none,
            breakRemoved = fields.isBreakRemoved,
            rate = fields.otMultiplierOverride,
        )
        // RULEBOOK §8: every app asks before saving custom hours that cover the unpaid break (`customHoursBreakWarning`),
        // each day under its own working hours. iOS's page has no such question; Android's Hours sheet asked it here before.
        for (day in snap.dayKeys) {
            val policy = policyOn(snap, day) ?: return none
            val message = (engine.customHoursBreakWarning(policy, day, hours.json(), timeZone) ?: return none).value ?: continue
            return BookYourselfSave.Ask(hours, breakAsk(hours, message, day, policy) ?: return none)
        }
        return BookYourselfSave.Book(hours, namedSlot = null)
    }

    private suspend fun breakAsk(hours: ScheduleHoursChoice, message: String, day: String, policy: JsonObject): BookYourselfBreakAsk? {
        val (keep, pay) = engine.payrollHoursResultEach(listOf(hours.json(), hours.copy(breakRemoved = true).json()), day, policy, timeZone) ?: return null
        val totals = listOf(keep.number("totalPaidHours") ?: return null, pay.number("totalPaidHours") ?: return null)
        val (keepHours, payHours) = engine.formatOverviewHoursEach(totals) ?: return null
        val rest = (engine.payrollBreakOnDay(policy, day, timeZone) ?: return null).value
        return BookYourselfBreakAsk(
            BreakWarning(message, deductedMinutes = rest?.whole("minutes"), keepHours = keepHours, payHours = payHours),
            Timeline(ScheduleHoursUi.piecesOf(keep).map { Segment(it.start, it.end, it.overtime) }, rest?.whole("start"), rest?.whole("end")),
        )
    }

    private companion object {
        /** Two rates are the same rate (doubles). */
        const val SAME = 0.0001
    }
}

private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
private fun JsonObject.whole(key: String): Int? = number(key)?.toInt()
