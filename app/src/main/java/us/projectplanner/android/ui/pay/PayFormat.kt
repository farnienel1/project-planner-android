package us.projectplanner.android.ui.pay

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Display only, for the formats the rulebook has no function for (iOS formats these in Swift too:
 * `TimesheetListDisplay.compactPayRun` / `exportedStamp`, `ScheduleCoverageFormat.hours`, the signature dates).
 * PAYE payrun days are the rulebook's `formatPayePayrunDay`, formatted in `PayData`.
 * Day keys and moments as the iPhone writes them (`TimesheetListDisplay`). The day keys come from the
 * rulebook; a moment is shown in the organisation's zone, never the phone's. Nothing here decides a date.
 */
internal object PayFormat {
    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

    private fun parse(key: String?): LocalDate? = key?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** "11 Dec 2026". */
    fun day(key: String?): String = parse(key)?.format(dayFormat) ?: ""

    /** "16–30 Nov 2026"; across months "26 Oct – 25 Nov 2026"; across years "29 Dec 2025 – 4 Jan 2026". */
    fun compactRun(start: String?, end: String?): String {
        val from = parse(start) ?: return ""
        val to = parse(end) ?: return day(start)
        val toText = "${to.dayOfMonth} ${months[to.monthValue - 1]} ${to.year}"
        return when {
            from.year == to.year && from.monthValue == to.monthValue -> "${from.dayOfMonth}–$toText"
            from.year == to.year -> "${from.dayOfMonth} ${months[from.monthValue - 1]} – $toText"
            else -> "${from.dayOfMonth} ${months[from.monthValue - 1]} ${from.year} – $toText"
        }
    }

    /** "24 Nov, 20:07" in the organisation's zone; the year only when it is not [todayKey]'s year. */
    fun stamp(ms: Double?, timeZone: String, todayKey: String?): String {
        if (ms == null) return ""
        val zone = runCatching { ZoneId.of(timeZone) }.getOrNull() ?: return ""
        val at = Instant.ofEpochMilli(ms.toLong()).atZone(zone)
        val sameYear = parse(todayKey)?.year == at.year
        val day = if (sameYear) "${at.dayOfMonth} ${months[at.monthValue - 1]}" else "${at.dayOfMonth} ${months[at.monthValue - 1]} ${at.year}"
        return "%s, %02d:%02d".format(Locale.UK, day, at.hour, at.minute)
    }

    /** "5.25h" (the rulebook's hours, without trailing zeros). */
    fun hours(value: Double): String {
        val text = "%.2f".format(Locale.UK, value).trimEnd('0').trimEnd('.')
        return "${text}h"
    }
}
