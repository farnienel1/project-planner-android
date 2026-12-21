package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingDaysMixWeekdayAndWeekend
import us.projectplanner.android.rulebook.weekendWeekdayMixMessage

/**
 * My Schedule's "Book more than one day" (iOS `MyScheduleView` manager view: `isMultiDaySelectionEnabled`,
 * `selectedDates`, the day tile's `simultaneousGesture` and the "Choose days" alert). Which days may go together is the
 * rulebook's: a day that would mix weekdays and weekend days is refused with `WEEKEND_WEEKDAY_MIX_MESSAGE`
 * (`bookingDaysMixWeekdayAndWeekend`, RULEBOOK 1.13.1 §4.3; iOS `CanonicalBusinessEngine.weekendWeekdayMixRefusal`).
 * With no answer nothing is picked and [onRulesUnavailable] runs (the page's "Couldn't load the rules — try again").
 */
class MultiDayPicker(
    private val engine: RulebookEngine,
    private val timeZone: String,
    private val scope: CoroutineScope,
    private val onRulesUnavailable: () -> Unit,
) {
    private val _picked = MutableStateFlow<List<String>?>(null)
    private val _message = MutableStateFlow<String?>(null)

    /** Null while off; else the days picked, sorted (empty after Clear). */
    val picked: StateFlow<List<String>?> = _picked.asStateFlow()

    /** The "Choose days" message (`WEEKEND_WEEKDAY_MIX_MESSAGE`) until OK. */
    val message: StateFlow<String?> = _message.asStateFlow()

    /** "Book more than one day" / "Booking N days": on, it starts with [shownDay] picked; off, the picks are dropped. */
    fun toggle(shownDay: String) = _picked.update { if (it == null) listOf(shownDay) else null }

    /** "Clear": no day picked; it stays on. */
    fun clear() = _picked.update { if (it == null) null else emptyList() }

    /** A day tile tapped while on: a picked day is unpicked; another is picked unless the rulebook refuses the mix. */
    fun tap(dayKey: String) {
        val picked = _picked.value ?: return
        if (dayKey in picked) {
            _picked.update { it?.minus(dayKey) }
            return
        }
        scope.launch {
            val next = (picked + dayKey).distinct().sorted()
            when (engine.bookingDaysMixWeekdayAndWeekend(next, timeZone)) {
                null -> onRulesUnavailable()
                true -> engine.weekendWeekdayMixMessage()?.let { _message.value = it } ?: onRulesUnavailable()
                false -> _picked.update { current -> current?.let { (it + dayKey).distinct().sorted() } }
            }
        }
    }

    /** OK on "Choose days". */
    fun messageShown() {
        _message.value = null
    }

    /** A new visit of the page: off, with no message. */
    fun reset() {
        _picked.value = null
        _message.value = null
    }
}
