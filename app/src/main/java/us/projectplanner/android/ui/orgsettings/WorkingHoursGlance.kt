package us.projectplanner.android.ui.orgsettings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.HoursGlance
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

// The two pictures of the draft at the top of Working hours (parity A72): iOS `dayTimelineCard` and
// `weekAtAGlanceCard`. The times are the draft's own; every hour figure is the rulebook's ([HoursGlance]).

/** A multiplier or days, to one decimal at most ("1.5", "28"): a full stop whatever the phone's language, as iOS's `String(format:)`. */
internal fun oneDecimalText(value: Double): String = DecimalFormat("0.#", DecimalFormatSymbols(Locale.UK)).format(value)

/** One line of "Week at a glance", its figures as text. */
internal sealed interface GlanceLine {
    data class Weekday(val start: String, val end: String, val paid: String, val multiplier: String) : GlanceLine
    data class EveryHour(val multiplier: String, val unpaidLunch: Boolean) : GlanceLine
    data class Window(val start: String, val end: String, val flat: String, val multiplier: String, val unpaidLunch: Boolean) : GlanceLine
    data object SameAsSaturday : GlanceLine
}

internal data class WeekGlance(val weekday: GlanceLine, val saturday: GlanceLine, val sunday: GlanceLine)

/** The day drawn on the 05:00 to 21:00 bar, in minutes after midnight; null when the times are not a day (iOS `dayTimelineValid`). */
internal data class DayBar(val start: Int, val end: Int, val breakStart: Int, val breakEnd: Int)

internal object HoursGlanceText {
    private const val NONE = "—"

    private fun JsonObject.at(name: String): JsonPrimitive? = (this[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }
    private fun JsonObject.words(name: String): String = at(name)?.content?.trim().orEmpty()
    private fun JsonObject.flag(name: String): Boolean? = at(name)?.takeUnless { it.isString }?.booleanOrNull
    private fun JsonObject.multiplier(name: String): String = at(name)?.takeUnless { it.isString }?.doubleOrNull?.let(::oneDecimalText) ?: NONE

    /** The rulebook's hours with "h" ("7.25h"); "—" with no answer. */
    fun hours(hours: String?): String = hours?.let { "${it}h" } ?: NONE

    fun week(policy: JsonObject, glance: HoursGlance): WeekGlance {
        val sunday = policy["sunday"] as? JsonObject ?: JsonObject(emptyMap())
        return WeekGlance(
            weekday = GlanceLine.Weekday(
                policy.words("standardDayStart"), policy.words("standardDayEnd"),
                // As iOS: no paid day while the times are not a day.
                hours(glance.weekdayPaid.takeIf { bar(policy) != null }), policy.multiplier("weekdayOutsideStandardMultiplier"),
            ),
            saturday = weekend(policy["saturday"] as? JsonObject ?: JsonObject(emptyMap()), glance.saturdayCountsAs),
            sunday = if (sunday.flag("sameAsSaturday") == true) GlanceLine.SameAsSaturday else weekend(sunday, glance.sundayCountsAs),
        )
    }

    private fun weekend(day: JsonObject, countsAs: String?): GlanceLine {
        val unpaidLunch = day.flag("breakPaid") == false
        if (day.flag("allHoursAtMultiplierMode") == true) return GlanceLine.EveryHour(day.multiplier("allHoursMultiplier"), unpaidLunch)
        return GlanceLine.Window(day.words("definedWindowStart"), day.words("definedWindowEnd"), hours(countsAs), day.multiplier("outsideWindowMultiplier"), unpaidLunch)
    }

    fun bar(policy: JsonObject): DayBar? {
        val start = minutes(policy.words("standardDayStart")) ?: return null
        val end = minutes(policy.words("standardDayEnd")) ?: return null
        val breakStart = minutes(policy.words("breakWindowStart")) ?: return null
        val breakEnd = minutes(policy.words("breakWindowEnd")) ?: return null
        return DayBar(start, end, breakStart, breakEnd).takeIf { end > start }
    }

    /** Minutes after midnight, for drawing only. */
    fun clockMinutes(clock: String): Int? = minutes(clock)

    private fun minutes(clock: String): Int? {
        val match = CLOCK.matchEntire(clock) ?: return null
        return match.groupValues[1].toInt() * 60 + match.groupValues[2].toInt()
    }

    private val CLOCK = Regex("([01]\\d|2[0-3]):([0-5]\\d)")
}

/** The two cards, above Monday to Friday as iOS. [glance] null: the rulebook's figures are not in yet, shown as "—". */
internal fun LazyListScope.workingHoursPictures(policy: JsonObject, glance: HoursGlance?, tag: String) {
    item(key = "$tag.timeline") { DayTimelineCard(policy, "$tag.timeline") }
    item(key = "$tag.glance") { WeekGlanceCard(HoursGlanceText.week(policy, glance ?: HoursGlance()), "$tag.glance") }
}

@Composable
internal fun DayTimelineCard(policy: JsonObject, tag: String) {
    PPCard(tag = tag) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val bar = HoursGlanceText.bar(policy)
            if (bar == null) {
                Text(stringResource(R.string.org_day_invalid), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.invalid"))
                return@Column
            }
            DayBarPicture(bar)
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
                axisHours(LocalDensity.current.fontScale).forEach { Text(it, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, maxLines = 1) }
            }
            val times = policy.clocks()
            Legend(PPInk.Violet, stringResource(R.string.org_day_standard, times[0], times[1]), "$tag.day")
            val paid = (policy["breakPaid"] as? JsonPrimitive)?.booleanOrNull == true
            Legend(
                PPInk.Line, stringResource(if (paid) R.string.org_day_break_paid else R.string.org_day_break_unpaid, (policy["unpaidBreakMinutes"] as? JsonPrimitive)?.content.orEmpty(), times[2], times[3]),
                "$tag.break",
            )
            Legend(PPInk.Amber, stringResource(R.string.org_day_overtime, (HoursGlanceText.week(policy, HoursGlance()).weekday as GlanceLine.Weekday).multiplier), "$tag.overtime")
        }
    }
}

private val AXIS = listOf("05:00", "09:00", "13:00", "17:00", "21:00")

/** The hours under the bar: every other one in large text, where five of them no longer stand beside each other and the last was cut. */
internal fun axisHours(fontScale: Float): List<String> = if (fontScale > 1.3f) AXIS.filterIndexed { i, _ -> i % 2 == 0 } else AXIS

private fun JsonObject.clocks(): List<String> =
    listOf("standardDayStart", "standardDayEnd", "breakWindowStart", "breakWindowEnd").map { (this[it] as? JsonPrimitive)?.content.orEmpty() }

/** iOS `WorkingHoursDayTimeline`: the day and its break on 05:00 to 21:00; the rest of the bar is overtime. The lines under it say the same. */
@Composable
private fun DayBarPicture(bar: DayBar) {
    val day = PPInk.Violet
    val pause = PPInk.Card.copy(alpha = 0.8f)
    val from = 5 * 60
    val to = 21 * 60
    Canvas(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(8.dp)).background(PPInk.AmberTint).clearAndSetSemantics {}) {
        fun x(minutes: Int) = (minutes.coerceIn(from, to) - from).toFloat() / (to - from) * size.width
        fun width(a: Int, b: Int, least: Float) = maxOf(least, x(b) - x(a))
        drawRoundRect(day, Offset(x(bar.start), 0f), Size(width(bar.start, bar.end, 4.dp.toPx()), size.height), CornerRadius(6.dp.toPx()))
        if (bar.breakEnd > bar.breakStart) {
            drawRect(pause, Offset(x(bar.breakStart), 0f), Size(width(bar.breakStart, bar.breakEnd, 3.dp.toPx()), size.height))
        }
    }
}

@Composable
private fun Legend(color: Color, text: String, tag: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Box(Modifier.size(10.dp).background(color, RoundedCornerShape(2.dp)))
    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink, modifier = Modifier.testTag(tag))
}

@Composable
internal fun WeekGlanceCard(week: WeekGlance, tag: String) {
    PPCard(tag = tag) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.org_glance_title), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = PPInk.Ink2)
            GlanceRow(PPInk.Violet, stringResource(R.string.org_glance_weekday), week.weekday, "$tag.weekday")
            GlanceRow(PPInk.Amber, stringResource(R.string.org_hours_saturday), week.saturday, "$tag.saturday")
            GlanceRow(PPInk.Red, stringResource(R.string.org_hours_sunday), week.sunday, "$tag.sunday")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlanceRow(color: Color, label: String, line: GlanceLine, tag: String) {
    val style = MaterialTheme.typography.bodySmall
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.padding(top = 5.dp).size(8.dp).background(color, CircleShape))
        // The words go under the day when the text is too large for both on one line.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, style = style, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.widthIn(min = 64.dp))
            Text(glanceText(line), style = style, color = PPInk.Ink2, modifier = Modifier.testTag(tag))
        }
    }
}

@Composable
private fun glanceText(line: GlanceLine): String = when (line) {
    is GlanceLine.Weekday -> stringResource(R.string.org_glance_weekday_line, line.start, line.end, line.paid, line.multiplier)
    is GlanceLine.EveryHour -> withLunch(stringResource(R.string.org_glance_every_hour, line.multiplier), line.unpaidLunch)
    is GlanceLine.Window -> withLunch(stringResource(R.string.org_glance_window, line.start, line.end, line.flat, line.multiplier), line.unpaidLunch)
    GlanceLine.SameAsSaturday -> stringResource(R.string.org_glance_same_as_saturday)
}

@Composable
private fun withLunch(text: String, unpaid: Boolean): String = if (unpaid) stringResource(R.string.org_glance_unpaid_lunch, text) else text
