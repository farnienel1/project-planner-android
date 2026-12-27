package us.projectplanner.android.ui.dates

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.addCalendarDayKeysEach
import us.projectplanner.android.rulebook.calendarDaysBetween
import us.projectplanner.android.rulebook.clampMonthDayInZone
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.englishDayKeyTexts
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.organizationWeekDayKeysOf
import us.projectplanner.android.rulebook.organizationWeekStartDayKeyOf

/**
 * The organisation's calendar, as the day pickers draw it (known issue #135; owner 14 Dec: "go with how the iPhone and
 * web app do it"). iOS sets the organisation's zone on its graphical `DatePicker`s
 * (`.environment(\.timeZone, OrganizationRulebookContext.timeZone)`), so the day it marks as today is the organisation's.
 * Material's picker can't be given another today, so Android draws the month itself from the rulebook's days, as the
 * Annual leave calendar does. Every day key, "today", the month's ends, the week rows and every word come from the
 * rulebook; Kotlin only reads the year and month out of a `YYYY-MM-DD` key and lays the answers out:
 *
 * - today: `dayKeyInOrganizationZone(now, zone)` (iOS `CanonicalBusinessEngine.dayKeyInOrganizationZone`);
 * - the month's first and last day: `clampMonthDayInZone(year, month, 1 | 31, zone)` (iOS: no wrapper);
 * - the week rows, Monday first: `organizationWeekDayKeys(day, zone)` for the first and last day (iOS
 *   `CanonicalBusinessEngine.organizationWeekStartDayKey(containing:)` / `OrganizationWeekSupport.weekDayKeys`), then
 *   `calendarDaysBetween` and `addCalendarDayKeys` for the days between (iOS: no wrapper; it steps its organisation
 *   calendar);
 * - the month title, weekday names and each day's spoken name: `englishDayKeyText` (`dayMonthYear`, `weekdayDayMonth`,
 *   `weekdayDayMonthYear`, `dayShortMonthYear`; iOS calls it through `CanonicalBusinessEngine.callJSON`).
 *
 * [timeZone] is the organisation's (`organizationTimeZone`, the session's), never the phone's. [nowIso] gives the moment
 * now as ISO-8601 UTC (a test passes a fixed one).
 */
class OrganizationCalendar(
    private val engine: RulebookEngine,
    val timeZone: String,
    private val nowIso: () -> String = { DailyOverviewInput.iso(System.currentTimeMillis()) },
) {
    /** The organisation's today (`dayKeyInOrganizationZone`); null when the engine had no answer. */
    suspend fun today(): String? = engine.dayKeyInOrganizationZone(nowIso(), timeZone)?.takeIf { it.isNotEmpty() }

    /**
     * The month holding [dayKey] (`YYYY-MM-DD`), laid out in the organisation's weeks. Null when [dayKey] is not a day key
     * or any rulebook answer is missing: the picker then says "Couldn't load the rules — try again", never a guess.
     */
    suspend fun month(dayKey: String): PickerMonth? {
        val (year, month) = yearMonthOf(dayKey) ?: return null
        val first = engine.clampMonthDayInZone(year, month, 1, timeZone) ?: return null
        val last = engine.clampMonthDayInZone(year, month, LAST_DAY, timeZone) ?: return null
        val gridStart = engine.organizationWeek(first, timeZone)?.let(::organizationWeekStartDayKeyOf) ?: return null
        val gridEnd = engine.organizationWeek(last, timeZone)?.let(::organizationWeekDayKeysOf)?.lastOrNull() ?: return null
        val span = engine.calendarDaysBetween(gridStart, gridEnd) ?: return null
        // Whole weeks of seven, at most six rows (a month never spans more): anything else is not an answer to draw.
        val count = span + 1
        if (count < WEEK || count > WEEK * MAX_ROWS || count % WEEK != 0) return null
        val keys = engine.addCalendarDayKeysEach((0 until count).map { gridStart to it }) ?: return null
        val inMonth = keys.filter { it in first..last }
        if (inMonth.isEmpty() || inMonth.first() != first || inMonth.last() != last) return null
        val spoken = engine.englishDayKeyTexts(inMonth, "weekdayDayMonthYear")?.takeIf { texts -> texts.none { it.isEmpty() } } ?: return null
        val weekdayWords = engine.englishDayKeyTexts(keys.take(WEEK), "weekdayDayMonth")?.map { it.substringBefore(' ') } ?: return null
        if (weekdayWords.any { it.isEmpty() }) return null
        // "1 December 2026" without its day: the month and year, as iOS's picker titles it ("December 2026").
        val title = engine.englishDayKeyText(first, "dayMonthYear")?.substringAfter(' ', "")?.takeIf { it.isNotEmpty() } ?: return null
        val previous = engine.addCalendarDayKeys(first, -1) ?: return null
        val next = engine.addCalendarDayKeys(last, 1) ?: return null
        val names = inMonth.zip(spoken).toMap()
        // The neighbouring months' days in the first and last rows, for the calendars that show them faded; with no
        // words for them the cells stay blank.
        val outside = keys.filterNot { it in names }
        val outsideNames = if (outside.isEmpty()) emptyMap() else engine.englishDayKeyTexts(outside, "weekdayDayMonthYear")
            ?.takeIf { texts -> texts.none { it.isEmpty() } }?.let { outside.zip(it).toMap() }.orEmpty()
        return PickerMonth(
            year = year,
            firstKey = first,
            lastKey = last,
            title = title,
            weekdays = weekdayWords.map { PickerWeekday(short = it.take(SHORT_WEEKDAY).uppercase(), name = it) },
            weeks = keys.chunked(WEEK).map { row ->
                row.map { key -> names[key]?.let { PickerDay(key = key, number = dayNumberOf(key), spoken = it) } }
            },
            previousMonthKey = previous,
            nextMonthKey = next,
            allDays = keys.chunked(WEEK).map { row ->
                row.map { key -> (names[key] ?: outsideNames[key])?.let { PickerDay(key = key, number = dayNumberOf(key), spoken = it) } }
            },
        )
    }

    /**
     * The twelve months of [year] for the month and year chooser (iOS's picker opens a month and year wheel from its
     * title): each month's first and last day (`clampMonthDayInZone`) and its short name (`englishDayKeyText`
     * `dayShortMonthYear`, "1 Sept 2026" → "Sept"). Null when any answer is missing.
     */
    suspend fun monthsOf(year: Int): List<PickerMonthChoice>? {
        val choices = mutableListOf<PickerMonthChoice>()
        for (month in 1..MONTHS) {
            val first = engine.clampMonthDayInZone(year, month, 1, timeZone) ?: return null
            val last = engine.clampMonthDayInZone(year, month, LAST_DAY, timeZone) ?: return null
            val name = engine.englishDayKeyText(first, "dayShortMonthYear")?.split(' ')?.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return null
            val full = engine.englishDayKeyText(first, "dayMonthYear")?.substringAfter(' ', "")?.takeIf { it.isNotEmpty() } ?: return null
            choices += PickerMonthChoice(firstKey = first, lastKey = last, name = name, spoken = full)
        }
        return choices
    }

    companion object {
        private const val WEEK = 7
        private const val MAX_ROWS = 6
        private const val MONTHS = 12
        private const val LAST_DAY = 31
        private const val SHORT_WEEKDAY = 3
        private val DAY_KEY = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")

        /** The year and month written in a `YYYY-MM-DD` key (a format read, no date maths); null when it is not one. */
        fun yearMonthOf(dayKey: String?): Pair<Int, Int>? {
            val match = DAY_KEY.matchEntire(dayKey?.trim().orEmpty()) ?: return null
            val month = match.groupValues[2].toInt()
            return if (month in 1..MONTHS) match.groupValues[1].toInt() to month else null
        }

        /** The day of the month written in a `YYYY-MM-DD` key, without a leading zero ("2026-12-05" → "5"). */
        private fun dayNumberOf(dayKey: String): String = dayKey.substring(8).trimStart('0')
    }
}

/** One month of the picker: its ends, title, the weekday header and its weeks ([PickerDay] or null for a blank cell). */
data class PickerMonth(
    val year: Int,
    val firstKey: String,
    val lastKey: String,
    val title: String,
    val weekdays: List<PickerWeekday>,
    val weeks: List<List<PickerDay?>>,
    /** The last day of the month before and the first day of the month after (`addCalendarDayKeys(first, -1)`, `(last, 1)`). */
    val previousMonthKey: String,
    val nextMonthKey: String,
    /** [weeks] with the days of the months before and after filled in, which the booking calendars show faded, as iOS. */
    val allDays: List<List<PickerDay?>> = weeks,
) {
    fun holds(day: PickerDay): Boolean = day.key in firstKey..lastKey
}

/** A weekday column: "MON" on screen (as iOS's picker writes it), "Monday" for TalkBack. */
data class PickerWeekday(val short: String, val name: String)

/** A day cell: its key, the number shown and its name for TalkBack ("Tuesday, 15 December 2026"). */
data class PickerDay(val key: String, val number: String, val spoken: String)

/** A month in the month and year chooser. */
data class PickerMonthChoice(val firstKey: String, val lastKey: String, val name: String, val spoken: String)

/**
 * The open organisation's calendar for every day picker under it (`MainNavigation` in `AppRoot.kt` provides it from the
 * session's zone). Null outside a session: a picker then says "Couldn't load the rules — try
 * again" rather than fall back to the phone's calendar.
 */
val LocalOrganizationCalendar = staticCompositionLocalOf<OrganizationCalendar?> { null }

/** The app's one [RulebookEngine] as the pages ask it, for [organizationCalendar]. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface OrganizationCalendarEntryPoint {
    @ForPages fun rulebookEngine(): RulebookEngine
}

/** The organisation's calendar in [timeZone] (the session's `organizationTimeZone`), on the app's engine. */
fun organizationCalendar(context: Context, timeZone: String): OrganizationCalendar =
    OrganizationCalendar(EntryPointAccessors.fromApplication(context.applicationContext, OrganizationCalendarEntryPoint::class.java).rulebookEngine(), timeZone)
