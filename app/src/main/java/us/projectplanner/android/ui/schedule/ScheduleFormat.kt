package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Display of organisation day keys (`YYYY-MM-DD`) the way the iPhone writes them. Calendar text only: the day key is
 * already the organisation's day, so no time zone is involved.
 */
object ScheduleFormat {
    private val long = DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.UK)
    private val short = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
    private val weekday = DateTimeFormatter.ofPattern("EEE", Locale.UK)
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
    private val full = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

    private val complete = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.UK)

    private fun date(key: String): LocalDate? = runCatching { LocalDate.parse(key) }.getOrNull()

    /** "Tuesday, 8 Dec". */
    fun dayTitle(key: String): String = date(key)?.format(long) ?: key

    /** "Tue 8 Dec". */
    fun shortDay(key: String): String = date(key)?.format(short) ?: key

    /** "Tue". */
    fun weekday(key: String): String = date(key)?.format(weekday) ?: ""

    /** "8". */
    fun dayNumber(key: String): String = date(key)?.dayOfMonth?.toString() ?: ""

    /** "7 Dec – 13 Dec". */
    fun range(start: String, end: String): String = "${date(start)?.format(dayMonth) ?: start} – ${date(end)?.format(dayMonth) ?: end}"

    /** "7 Dec 2026". */
    fun fullDay(key: String): String = date(key)?.format(full) ?: key

    /** "Tuesday, 8 December 2026" (iOS `.formatted(date: .complete, time: .omitted)`). */
    fun completeDay(key: String): String = date(key)?.format(complete) ?: key
}

/**
 * Asks (a gate, a setting, a range's words) until the engine answers (1 s, 2 s … 30 s), reporting each miss so the
 * screen can say "Couldn't load the rules — try again" meanwhile. Never guesses an answer. [asked]: a Try again or a
 * pull (`PlannedListener.retryAsks`) asks at once instead of after the wait.
 */
internal suspend fun <T : Any> askUntilAnswered(onMiss: () -> Unit, asked: Flow<Unit>? = null, ask: suspend () -> T?): T {
    var wait = 1_000L
    while (true) {
        ask()?.let { return it }
        onMiss()
        if (asked == null) delay(wait) else withTimeoutOrNull(wait) { asked.first() }
        wait = (wait * 2).coerceAtMost(30_000)
    }
}
