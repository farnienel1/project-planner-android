package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.formatOverviewHours
import us.projectplanner.android.rulebook.payrollBreakMinutesOnStep
import us.projectplanner.android.rulebook.payrollBreakTimeOnStep
import us.projectplanner.android.rulebook.payrollPolicyTimeOnStep
import us.projectplanner.android.rulebook.weekendCountsAsCopy
import us.projectplanner.android.rulebook.weekendCountsAsHours
import us.projectplanner.android.rulebook.weekendCountsAsMax
import us.projectplanner.android.rulebook.weekendCountsAsStep
import us.projectplanner.android.rulebook.workingHoursSteps
import java.util.Locale

// What Working hours' boxes offer and say (parity A72, known issues #742 and #73 (4)): iOS `WorkingHoursTimeField`,
// `breakLengthRow`, `saturdayWindowContent` and `WorkingHoursWeekendPreview` (`OrganisationWorkingHoursView.swift`). Every
// step, limit, word and hour is the rulebook's.

/** The times ("07:30") and lunch lengths (minutes) the boxes list, on the rulebook's steps. */
data class HoursChoices(val dayTimes: List<String>, val breakTimes: List<String>, val breakMinutes: List<Int>)

/** A weekend window's "Counts as" box (`weekendCountsAsCopy`, `weekendCountsAsHours`). */
data class WeekendCountsAs(
    /** "Same as Monday–Friday". */
    val sameAsWeekdayLabel: String,
    /** "Counts as". */
    val label: String,
    /** The switch is on (`countsAsFollowsWeekday`): the box is not shown. */
    val sameAsWeekday: Boolean,
    /** "7.25", as `formatOverviewHours` words it. */
    val hours: String,
)

/** A weekend day's worked example (`weekendDayPreview`): its times, then either [lines] or the one [line]. */
data class WeekendExample(val start: String, val end: String, val lines: List<Line>, val line: String?) {
    /** [total] is drawn stronger (iOS `line.kind == "total"`). */
    data class Line(val label: String, val value: String, val total: Boolean)
}

internal object WorkingHoursBoxes {
    /** iOS `stepTimes` / `breakLengthRow`'s choices, written out from the rulebook's steps. Null without an answer. */
    suspend fun choices(engine: RulebookEngine): HoursChoices? = engine.workingHoursSteps()?.let { steps ->
        HoursChoices(clocks(steps.dayMinutes), clocks(steps.breakMinutes), (steps.breakLeast..steps.breakMost step steps.breakMinutes).toList())
    }

    private fun clocks(step: Int): List<String> = (0 until 24 * 60 step step).map { String.format(Locale.UK, "%02d:%02d", it / 60, it % 60) }

    /**
     * The boxes whose value the rulebook says is off its step (iOS "07:45 (saved)"), as the path of the field. A value the
     * list already offers is on its step; only the others are asked about.
     */
    suspend fun offStep(engine: RulebookEngine, policy: JsonObject, lunches: Map<String, WeekendHours>, choices: HoursChoices): Set<String> = buildSet {
        suspend fun time(path: String, clock: String?, lunch: Boolean) {
            if (clock.isNullOrBlank() || clock in (if (lunch) choices.breakTimes else choices.dayTimes)) return
            if ((if (lunch) engine.payrollBreakTimeOnStep(clock) else engine.payrollPolicyTimeOnStep(clock)) == false) add(path)
        }
        suspend fun length(path: String, minutes: JsonPrimitive?) {
            if (minutes == null || choices.breakMinutes.any { it.toString() == minutes.content }) return
            if (engine.payrollBreakMinutesOnStep(minutes) == false) add(path)
        }
        time("standardDayStart", policy.words("standardDayStart"), lunch = false)
        time("standardDayEnd", policy.words("standardDayEnd"), lunch = false)
        time("breakWindowStart", policy.words("breakWindowStart"), lunch = true)
        time("breakWindowEnd", policy.words("breakWindowEnd"), lunch = true)
        length("unpaidBreakMinutes", policy["unpaidBreakMinutes"] as? JsonPrimitive)
        for (day in WEEKEND) {
            val stored = policy[day] as? JsonObject ?: continue
            time("$day.definedWindowStart", stored.words("definedWindowStart"), lunch = false)
            time("$day.definedWindowEnd", stored.words("definedWindowEnd"), lunch = false)
            val lunch = lunches[day] ?: continue
            time("$day.breakWindowStart", lunch.start, lunch = true)
            time("$day.breakWindowEnd", lunch.end, lunch = true)
            length("$day.breakMinutes", lunch.minutes)
        }
    }

    suspend fun countsAs(engine: RulebookEngine, policy: JsonObject, day: String): WeekendCountsAs? {
        val stored = policy[day] as? JsonObject ?: return null
        val copy = engine.weekendCountsAsCopy(day) ?: return null
        return WeekendCountsAs(
            sameAsWeekdayLabel = copy.words("sameAsWeekdayLabel") ?: return null,
            label = copy.words("label") ?: return null,
            sameAsWeekday = (stored["countsAsFollowsWeekday"] as? JsonPrimitive)?.let { !it.isString && it.content == "true" } == true,
            hours = engine.weekendCountsAsHours(stored, policy)?.let { engine.formatOverviewHours(it) } ?: return null,
        )
    }

    /**
     * "Same as Monday–Friday" turned [on]: the window counts as the weekday paid day (`weekendCountsAsHours` with the
     * switch), or, turned off, starts at the rulebook's cap (`weekendCountsAsMax`). The day's fields to change, as web and
     * iOS store them; null without an answer (nothing changes).
     */
    suspend fun sameAsWeekday(engine: RulebookEngine, policy: JsonObject, on: Boolean): Map<String, JsonElement>? {
        val follows = JsonPrimitive(on)
        val hours = if (on) {
            engine.weekendCountsAsHours(JsonObject(mapOf(FOLLOWS to follows)), policy)?.let(::JsonPrimitive)
        } else {
            engine.weekendCountsAsMax(policy)
        } ?: return null
        return mapOf(FOLLOWS to follows, COUNTS_AS to hours)
    }

    /** One press of + or − on "Counts as" ([weekendCountsAsStep] from what it counts as now). */
    suspend fun stepped(engine: RulebookEngine, policy: JsonObject, day: String, up: Boolean): Map<String, JsonElement>? {
        val now = engine.weekendCountsAsHours(policy[day] as? JsonObject ?: return null, policy) ?: return null
        return mapOf(COUNTS_AS to (engine.weekendCountsAsStep(now, up, policy) ?: return null))
    }

    /** `weekendDayPreview`'s first row (one weekend day has one). Null when the script gave none. */
    fun example(preview: JsonObject?): WeekendExample? {
        val row = (preview?.get("rows") as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val lines = (row["lines"] as? JsonArray).orEmpty().map { it as? JsonObject ?: return null }.map {
            WeekendExample.Line(it.words("label") ?: return null, it.words("value") ?: return null, total = it.words("kind") == "total")
        }
        return WeekendExample(preview.words("start") ?: return null, preview.words("end") ?: return null, lines, row.words("line"))
    }

    private fun JsonObject.words(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private const val FOLLOWS = "countsAsFollowsWeekday"
    private const val COUNTS_AS = "countsAsStandardHours"
    private val WEEKEND = listOf("saturday", "sunday")
}
