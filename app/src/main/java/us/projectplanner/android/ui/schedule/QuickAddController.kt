package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import us.projectplanner.android.rulebook.bookingHoursBreakdownDays
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.formatClockMinutes
import us.projectplanner.android.rulebook.halfDayWindows
import us.projectplanner.android.rulebook.namedSlotKind
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.weekendBookingNotes
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.booking.BreakdownRow

/**
 * One slot chip of Quick Add (iOS `ScheduleQuickAddSheet.slotChip`).
 *
 * @property word the slot word `allowedTimeSlotsOnDay` offers ("FULL DAY", "AM", "PM", "CUSTOM").
 * @property kind `namedSlotKind(word)`: `FULL_DAY`, `AM`, `PM` or `CUSTOM` (picks the chip's title only).
 * @property range the slot's times from `halfDayWindows` + `formatClockMinutes` (start, end); null for Custom ("Set
 *   times") or when the rulebook gives the day no working hours.
 * @property enabled whether it can be picked: a named slot needs its times (iOS `.disabled(clocks == nil)`); Custom is
 *   never pickable on Android (custom hours wait on web proposal P196).
 */
data class QuickAddChip(val word: String, val kind: String, val range: Pair<String, String>?, val enabled: Boolean)

sealed interface QuickAddUi {
    data object Loading : QuickAddUi
    data object RulesUnavailable : QuickAddUi

    data class Ready(
        /** `englishDayKeyText(day, "weekdayDayShortMonth")`: "Wednesday 16 Dec". */
        val dateText: String,
        /** First row: Full day and AM when offered; second row: PM when offered, then Custom (iOS's two `HStack`s). */
        val firstRow: List<QuickAddChip>,
        val secondRow: List<QuickAddChip>,
        /** The chip picked (its word). */
        val selected: String,
        /** `weekendBookingNotes` for the day (none on a weekday). */
        val weekendNotes: List<String>,
        /** `bookingHoursBreakdownDays` for the picked named slot and its times; null for Custom or with no figures. */
        val breakdown: Breakdown?,
        /** Custom is the chip picked (a weekend day offers nothing else): custom hours are not on Android yet. */
        val customNotBuilt: Boolean,
    ) : QuickAddUi
}

/**
 * Quick Add on an empty grid tile (slice S6; iOS `ScheduleQuickAddSheet`, opened by `ProjectDetailView`
 * `openSchedulingBooking`). Every answer is the rulebook's: the slots offered on the day (`allowedTimeSlotsOnDay`,
 * `namedSlotKind`), their times (`halfDayWindows`, `formatClockMinutes`), the weekend lines (`weekendBookingNotes`), the
 * hours card (`bookingHoursBreakdownDays`) and the date line (`englishDayKeyText`). With no answer the sheet says
 * "Couldn't load the rules — try again".
 *
 * Not built, because the rulebook has no function for it (web proposals P201–P203, known issue #140): where Quick Add
 * saves and under which id (iOS `ScheduleWeekGrid.saveTarget`), so Save stays off; the Notes field (shown on iOS for
 * people saved as labour bookings); the Existing / New / Total booked lines and the shortfall line (they need the
 * person's other bookings that day); the leave and double-booking rows (they need the save target). Custom hours wait
 * on P196, as in the Schedule booking wizard.
 *
 * [policy] is the day's working hours in effect (`dailyOverviewSettings.payrollPolicy`, the grid's
 * `JobScheduleState.Ready.policies`). [timeZone] is the organisation's, never the phone's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickAddController(
    private val engine: RulebookEngine,
    /** The row's name (the grid's, iOS `request.person.name`): kept for the sheet, which does not print it (iOS). */
    val personName: String,
    val dayKey: String,
    private val policy: JsonElement,
    private val timeZone: String,
    scope: CoroutineScope,
    private val onClose: () -> Unit,
) {
    private val picked = MutableStateFlow<String?>(null)

    val ui: StateFlow<QuickAddUi> = picked
        .mapLatest { build(it) ?: QuickAddUi.RulesUnavailable }
        .stateIn(scope, SharingStarted.Eagerly, QuickAddUi.Loading)

    private suspend fun build(pick: String?): QuickAddUi? {
        val dateText = engine.englishDayKeyText(dayKey, DATE_STYLE)?.takeIf { it.isNotEmpty() } ?: return null
        val offered = engine.allowedTimeSlotsOnDay(dayKey, timeZone) ?: return null
        val kinds = offered.associateWith { engine.namedSlotKind(it) ?: return null }
        // iOS `slotClocks`: `halfDayWindows` of the day's working hours; none, and the named chips are off.
        val windows = (policy as? JsonObject)?.let { engine.halfDayWindows(it) }
        suspend fun range(kind: String): Pair<String, String>? {
            val name = WINDOW_OF[kind] ?: return null
            val window = windows?.get(name) as? JsonObject ?: return null
            val start = (window["start"] as? JsonPrimitive)?.intOrNull ?: return null
            val end = (window["end"] as? JsonPrimitive)?.intOrNull ?: return null
            return (engine.formatClockMinutes(start) ?: return null) to (engine.formatClockMinutes(end) ?: return null)
        }
        val chips = offered.map { word ->
            val kind = kinds.getValue(word)
            val times = if (kind == CUSTOM) null else range(kind)
            QuickAddChip(word, kind, times, enabled = kind != CUSTOM && times != null)
        }
        fun chip(kind: String) = chips.firstOrNull { it.kind == kind }
        // iOS lays the chips out in two rows (Full day, AM / PM, Custom); Custom is always shown.
        val custom = chip(CUSTOM) ?: QuickAddChip(CUSTOM_WORD, CUSTOM, null, enabled = false)
        val firstRow = listOfNotNull(chip(FULL_DAY), chip(AM))
        val secondRow = listOfNotNull(chip(PM)) + custom
        // iOS opens on Full day when the day offers it, else on Custom (a weekend).
        val opening = chip(FULL_DAY)?.word ?: custom.word
        val selected = pick?.takeIf { p -> (firstRow + secondRow).any { it.word == p && it.enabled } } ?: opening
        val selectedChip = (firstRow + secondRow).first { it.word == selected }
        val notes = engine.weekendBookingNotes(policy, listOf(dayKey), timeZone) ?: return null
        val times = selectedChip.range
        val breakdown = if (selectedChip.kind == CUSTOM || times == null) null else {
            val probe = JsonObject(mapOf(
                "timeSlot" to JsonPrimitive(selectedChip.word),
                "workStartTime" to JsonPrimitive(times.first),
                "workEndTime" to JsonPrimitive(times.second),
                "isBreakRemoved" to JsonPrimitive(false),
            ))
            val answer = engine.bookingHoursBreakdownDays(policy, listOf(dayKey), probe, timeZone) ?: return null
            (answer.value?.get("groups") as? JsonArray)?.firstOrNull()?.let { breakdownOf(it) }
        }
        return QuickAddUi.Ready(
            dateText = dateText,
            firstRow = firstRow,
            secondRow = secondRow,
            selected = selected,
            weekendNotes = notes,
            breakdown = breakdown,
            customNotBuilt = selectedChip.kind == CUSTOM,
        )
    }

    /** A chip tapped (iOS `slot = choice`); a chip that is off does nothing. */
    fun select(word: String) {
        val ready = ui.value as? QuickAddUi.Ready ?: return
        if ((ready.firstRow + ready.secondRow).none { it.word == word && it.enabled }) return
        picked.value = word
    }

    /** "Cancel" (iOS `onCancel`): the sheet closes, nothing is written. */
    fun cancel() = onClose()

    companion object {
        const val FULL_DAY = "FULL_DAY"
        const val AM = "AM"
        const val PM = "PM"
        const val CUSTOM = "CUSTOM"

        /** The `BOOKING_TIME_SLOTS` word for Custom, used only to draw the chip when the day's list leaves it out. */
        private const val CUSTOM_WORD = "CUSTOM"

        /** `englishText.ts` style "Tuesday 17 Nov" (iOS `weekday(.wide).day().month(.abbreviated)`). */
        const val DATE_STYLE = "weekdayDayShortMonth"

        /** Which `halfDayWindows` window a named slot shows (iOS `slotClocks`: day, am, pm). */
        private val WINDOW_OF = mapOf(FULL_DAY to "day", AM to "am", PM to "pm")

        internal fun breakdownOf(group: JsonElement): Breakdown? {
            val g = group as? JsonObject ?: return null
            return Breakdown(
                headerDetail = g.text("headerDetail").orEmpty(),
                rows = (g["rows"] as? JsonArray).orEmpty().mapNotNull { r ->
                    val row = r as? JsonObject ?: return@mapNotNull null
                    BreakdownRow(
                        kind = row.text("kind").orEmpty(),
                        label = row.text("label").orEmpty(),
                        details = (row["details"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
                        value = row.text("value").orEmpty(),
                        accessibilityLabel = row.text("accessibilityLabel")?.ifBlank { null },
                    )
                },
            )
        }
    }
}
