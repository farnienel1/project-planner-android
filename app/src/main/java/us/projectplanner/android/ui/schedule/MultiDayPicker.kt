package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    /** One tap at a time: each is decided on the days picked when its turn comes, never on an older set. */
    private val turns = Mutex()

    /**
     * A day tile tapped while on: a picked day is unpicked; another is picked unless the rulebook refuses the whole new
     * set. Taps are decided one after another ([turns]), each on the days picked when its turn comes, and a day is added
     * only if the picks are still the set the rulebook was asked about (else it is asked again about the new set), so two
     * quick taps can never add a weekday and a weekend day that were each checked alone.
     */
    fun tap(dayKey: String) {
        if (_picked.value == null) return
        scope.launch {
            turns.withLock {
                while (true) {
                    val picked = _picked.value ?: return@withLock
                    if (dayKey in picked) {
                        if (_picked.compareAndSet(picked, picked - dayKey)) return@withLock
                        continue
                    }
                    val next = (picked + dayKey).distinct().sorted()
                    val mixed = engine.bookingDaysMixWeekdayAndWeekend(next, timeZone)
                    // Toggled off, cleared or changed while the rulebook answered: ask again about the days picked now.
                    if (_picked.value != picked) continue
                    when (mixed) {
                        null -> onRulesUnavailable()
                        true -> engine.weekendWeekdayMixMessage()?.let { _message.value = it } ?: onRulesUnavailable()
                        false -> if (!_picked.compareAndSet(picked, next)) continue
                    }
                    return@withLock
                }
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
