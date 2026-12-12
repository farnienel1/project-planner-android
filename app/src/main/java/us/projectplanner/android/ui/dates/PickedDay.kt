package us.projectplanner.android.ui.dates

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.pageDayKey

/**
 * The day a calendar picker gives, as the rulebook takes it (AGENTS.md rule 0: `YYYY-MM-DD` for days, never the
 * phone's zone).
 *
 * Material's `DatePicker` keeps a picked calendar day as the UTC midnight that starts it (`selectedDateMillis`), whatever
 * the phone's zone. So the day is read back **in UTC only**: [dayKey] and [utcMillis] are a plain format change between
 * that number and the day it names, with no zone of the phone's and no date maths. The day key then goes through the
 * rulebook ([pick], `addCalendarDayKeys(key, 0)` through [pageDayKey]), as a page's `dayKey` argument does (#99), and is
 * an organisation day from there on: the screen asks the rulebook for everything about it in the organisation's zone.
 *
 * iOS: `DatePicker` in the organisation's calendar (`OrganizationRulebookContext.calendar`), then `startOfDay` there
 * (MyScheduleView `applySelectedDay`; DailyOverviewView `HistoricDailyOverviewView`).
 */
object PickedDay {
    /** The calendar day the picker's UTC-midnight millis name, as `YYYY-MM-DD`. Read in UTC only. */
    fun dayKey(utcMillis: Long): String = Instant.ofEpochMilli(utcMillis).atOffset(ZoneOffset.UTC).toLocalDate().toString()

    /** The picker's millis for a `YYYY-MM-DD` day (its UTC midnight), to show it selected; null when it is not a day. */
    fun utcMillis(dayKey: String): Long? =
        runCatching { LocalDate.parse(dayKey).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()

    /** The year a `YYYY-MM-DD` day key starts with (the picker's year list); null when it has none. */
    fun year(dayKey: String): Int? = dayKey.substringBefore('-').takeIf { it.length == 4 }?.toIntOrNull()

    /**
     * The organisation day the person picked: the picker's day through the rulebook's [pageDayKey]. Null when the engine
     * had no answer or did not read it as a day (the day shown then stays as it was), or when [bounds] are given and the
     * day is outside them.
     */
    suspend fun pick(engine: RulebookEngine, utcMillis: Long, bounds: DayPickerBounds? = null): String? {
        val day = engine.pageDayKey(dayKey(utcMillis)) ?: return null
        return day.takeIf { bounds == null || bounds.contains(it) }
    }

    /**
     * Date Overview's days: today in the organisation's zone (`dayKeyInOrganizationZone`, from [nowIso], an ISO-8601 UTC
     * moment) and a year either side as `addCalendarDayKeys(today, ∓365)`. iOS bounds the picker a calendar year either
     * side (`Calendar.date(byAdding: .year, value: ±1)`, `HistoricDailyOverviewView` minDate / maxDate); the rulebook
     * exports no year step, so a span holding 29 February ends a day short of iOS's (known issue #86). Null when the
     * engine had no answer: the screen says "Couldn't load the rules — try again" and never guesses the range.
     */
    suspend fun dateOverviewBounds(engine: RulebookEngine, nowIso: String, timeZone: String): DayPickerBounds? {
        val today = engine.dayKeyInOrganizationZone(nowIso, timeZone) ?: return null
        val first = engine.addCalendarDayKeys(today, -DATE_OVERVIEW_DAYS) ?: return null
        val last = engine.addCalendarDayKeys(today, DATE_OVERVIEW_DAYS) ?: return null
        return DayPickerBounds(todayKey = today, firstKey = first, lastKey = last)
    }

    /** How far either side of today Date Overview's picker goes, in calendar days (iOS: one calendar year). */
    const val DATE_OVERVIEW_DAYS = 365
}

/**
 * The days a picker offers, from the rulebook: [firstKey] to [lastKey] (`YYYY-MM-DD`, both included) around [todayKey].
 * Day keys compare as text, the way the rulebook compares them.
 */
data class DayPickerBounds(val todayKey: String, val firstKey: String, val lastKey: String) {
    fun contains(dayKey: String): Boolean = dayKey in firstKey..lastKey

    /** Whether the picker may offer the day it holds as [utcMillis] (read in UTC only, as [PickedDay.dayKey]). */
    fun allows(utcMillis: Long): Boolean = contains(PickedDay.dayKey(utcMillis))

    /** The years the picker lists; null when a key has no year. */
    val years: IntRange?
        get() {
            val first = PickedDay.year(firstKey) ?: return null
            val last = PickedDay.year(lastKey) ?: return null
            return first..last
        }
}
