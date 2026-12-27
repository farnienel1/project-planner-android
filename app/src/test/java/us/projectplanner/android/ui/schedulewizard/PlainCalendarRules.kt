package us.projectplanner.android.ui.schedulewizard

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** A stand-in for the rules a month is drawn from, for months the recorded answers do not hold (OrganizationCalendarTest has the real ones). */
internal object PlainCalendarRules : RulebookEngine {
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
        fun text(i: Int) = (args[i] as JsonPrimitive).content
        fun day(i: Int) = LocalDate.parse(text(i))
        return RuleAnswer.Value(
            when (function) {
                "clampMonthDayInZone" -> LocalDate.of(text(0).toInt(), text(1).toInt(), 1).let { JsonPrimitive(it.withDayOfMonth(minOf(text(2).toInt(), it.lengthOfMonth())).toString()) }
                "organizationWeekDayKeys" -> day(0).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { first ->
                    JsonObject(mapOf(
                        "startDayKey" to JsonPrimitive(first.toString()), "endDayKey" to JsonPrimitive(first.plusDays(6).toString()),
                        "dayKeys" to JsonArray((0L..6L).map { JsonPrimitive(first.plusDays(it).toString()) }),
                    ))
                }
                "calendarDaysBetween" -> JsonPrimitive(ChronoUnit.DAYS.between(day(0), day(1)))
                "addCalendarDayKeys" -> JsonPrimitive(day(0).plusDays(text(1).toLong()).toString())
                "englishDayKeyText" -> JsonPrimitive(day(0).format(DateTimeFormatter.ofPattern(if (text(1) == "dayMonthYear") "d MMMM yyyy" else "EEEE d MMMM yyyy", Locale.UK)))
                else -> return RuleAnswer.NoAnswer(function)
            },
        )
    }
}
