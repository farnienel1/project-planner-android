package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

// My Schedule's "Total hours" card (iOS `MyScheduleTodaysHoursCard`, `mergedDaySegments`), in trips for a whole week.

/** One day asked about: the person's bookings as `personDayHours` reads them and the working hours in effect that day. */
data class ScheduleDayHoursInput(
    val dayKey: String,
    val personIds: List<String>,
    val bookings: List<JsonObject>,
    val policy: JsonObject,
    /** `payrollHoursResult` of each of the day's bookings, whole: what `dayOvertimeIncludedText` adds up. */
    val results: List<JsonObject>,
)

/** The day's unpaid break: "30" minutes, "11:30" to "12:00", and where it is on the drawing (minutes from midnight). */
data class ScheduleDayBreak(val minutes: String, val start: String, val end: String, val startMinutes: Int, val endMinutes: Int)

data class DayTotalHours(
    /** `personDayHours` `existingHours`, "8" (`formatOverviewHours`). */
    val totalText: String,
    /** The day's own hours, "07:30" to "16:00" (`customHoursPrefillForDays`: a weekend day's window when it has one). */
    val standardStart: String,
    val standardEnd: String,
    /** `weekdayPaidHours`, "8". */
    val paidDayText: String,
    /**
     * `dayOvertimeIncludedText` (RULEBOOK 1.172.0 §4.3, P688) over all the day's bookings: "incl. 6h OT × 1.5 = 9h", with
     * several rates "incl. 6h OT"; null with none. iOS adds them in Swift (`mergedDaySegments`, `overtimeIncludedLine`).
     */
    val overtimeText: String?,
    /** `payrollBreakOnDay` when `unpaidBreakAppliesOnDay`; null when the day takes none off. */
    val unpaidBreak: ScheduleDayBreak?,
)

private fun RuleAnswer.number(): Double? = (valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun RuleAnswer.words(): String? = (valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/** The figures and words of the "Total hours" card for each of [days]. Null when any answer is missing. */
suspend fun RulebookEngine.scheduleDayHours(days: List<ScheduleDayHoursInput>, timeZone: String): List<DayTotalHours>? {
    if (days.isEmpty()) return emptyList()
    val zone = JsonPrimitive(timeZone)
    val asked = batchInTrips(days.flatMap { d ->
        val day = JsonPrimitive(d.dayKey)
        listOf(
            RuleCall("personDayHours", JsonArray(listOf(JsonObject(mapOf(
                "personIds" to JsonArray(d.personIds.map(::JsonPrimitive)),
                "dayKey" to day,
                "bookings" to JsonArray(d.bookings),
                "newBooking" to JsonNull,
                "policy" to d.policy,
                "timeZone" to zone,
            ))))),
            RuleCall("customHoursPrefillForDays", JsonArray(listOf(d.policy, JsonArray(listOf(day)), zone))),
            RuleCall("weekdayPaidHours", JsonArray(listOf(d.policy))),
            RuleCall("unpaidBreakAppliesOnDay", JsonArray(listOf(d.policy, day, zone))),
            RuleCall("payrollBreakOnDay", JsonArray(listOf(d.policy, day, zone))),
            RuleCall("dayOvertimeIncludedText", JsonArray(listOf(JsonArray(d.results)))),
        )
    }).chunked(6)
    val texts = batchInTrips(asked.flatMap { (total, _, paidDay, _, dayBreak) ->
        val hours = (total.valueOrNull() as? JsonObject)?.number("existingHours") ?: return null
        val rest = dayBreak.valueOrNull() as? JsonObject
        listOf(
            RuleCall("formatOverviewHours", JsonArray(listOf(JsonPrimitive(hours)))),
            RuleCall("formatOverviewHours", JsonArray(listOf(JsonPrimitive(paidDay.number() ?: return null)))),
            RuleCall("formatClockMinutes", JsonArray(listOf(JsonPrimitive(rest?.number("start")?.toInt() ?: 0)))),
            RuleCall("formatClockMinutes", JsonArray(listOf(JsonPrimitive(rest?.number("end")?.toInt() ?: 0)))),
        )
    }).chunked(4)
    return asked.zip(texts).map { (answers, words) ->
        val day = answers[1].valueOrNull() as? JsonObject ?: return null
        val applies = (answers[3].valueOrNull() as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: return null
        val rest = answers[4].let { if (it is RuleAnswer.Value) it.json as? JsonObject else return null }
        val start = rest?.number("start")?.toInt()
        val end = rest?.number("end")?.toInt()
        val minutes = rest?.number("minutes")
        DayTotalHours(
            totalText = words[0].words() ?: return null,
            standardStart = day.text("start") ?: return null,
            standardEnd = day.text("end") ?: return null,
            paidDayText = words[1].words() ?: return null,
            overtimeText = (answers[5].words() ?: return null).ifEmpty { null },
            unpaidBreak = if (!applies || start == null || end == null || minutes == null) null else ScheduleDayBreak(
                minutes = minutes.toBigDecimal().stripTrailingZeros().toPlainString(),
                start = words[2].words() ?: return null,
                end = words[3].words() ?: return null,
                startMinutes = start,
                endMinutes = end,
            ),
        )
    }
}

/** `normalizeHolidayTimeSlot`: "FULL DAY", "AM" or "PM". iOS: `HolidayTimeSlot`. */
suspend fun RulebookEngine.normalizeHolidayTimeSlot(slot: String?): String? =
    call("normalizeHolidayTimeSlot", JsonArray(listOf(slot?.let(::JsonPrimitive) ?: JsonNull)), memo = true).words()
