package us.projectplanner.android.ui.overview

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.dates.DayPickerBounds
import us.projectplanner.android.ui.dates.PickedDay

/**
 * Date Overview's days (iOS `HistoricDailyOverviewView`: `selectedDate`, `minDate`, `maxDate`), for
 * [DailyOverviewViewModel]. Every day is the rulebook's: today in the organisation's zone and the calendar's ends
 * ([PickedDay.dateOverviewBounds]), and each picked day through `pageDayKey` ([PickedDay.pick]). No date maths here. The
 * caller runs one call at a time (the view model's day lock).
 */
class DateOverviewDays(private val engine: RulebookEngine) {
    private val _bounds = MutableStateFlow<DayPickerBounds?>(null)

    /** The days the calendar offers while Date Overview is open; null: closed. */
    val bounds: StateFlow<DayPickerBounds?> = _bounds

    private val _day = MutableStateFlow<String?>(null)

    /** The day Date Overview shows (`YYYY-MM-DD`, an organisation day); null while closed. */
    val day: StateFlow<String?> = _day

    /**
     * Opens on today in the organisation's [timeZone] ([nowIso]: an ISO-8601 UTC moment), as iOS starts `selectedDate`
     * on today each time. False when the engine had no answer (it stays closed). Already open: nothing changes.
     */
    suspend fun open(nowIso: String, timeZone: String): Boolean {
        if (_bounds.value != null) return true
        val bounds = PickedDay.dateOverviewBounds(engine, nowIso, timeZone) ?: return false
        _day.value = bounds.todayKey
        _bounds.value = bounds
        return true
    }

    /**
     * A day picked on the calendar (the picker's UTC-midnight millis). True when the day shown changed; false while
     * closed, with no rulebook answer, outside the calendar's days, or for the day already shown.
     */
    suspend fun pick(utcMillis: Long): Boolean {
        val bounds = _bounds.value ?: return false
        val day = PickedDay.pick(engine, utcMillis, bounds) ?: return false
        if (day == _day.value) return false
        _day.value = day
        return true
    }

    /**
     * The organisation's day has moved on, to [nowIso]'s: Date Overview left open on today shows the new day, a day picked on
     * the calendar stays, and the calendar's ends move too (iOS `OrganizationDayWatch.shownDay`, `minDate`, `maxDate`). False
     * when the engine had no answer (nothing moves); closed: nothing to move.
     */
    suspend fun movesOn(nowIso: String, timeZone: String): Boolean {
        val before = _bounds.value ?: return true
        val bounds = PickedDay.dateOverviewBounds(engine, nowIso, timeZone) ?: return false
        if (_day.value == before.todayKey) _day.value = bounds.todayKey
        _bounds.value = bounds
        return true
    }

    /** Done, or a new visit of the page: closed, with no day. */
    fun close() {
        _bounds.value = null
        _day.value = null
    }
}
