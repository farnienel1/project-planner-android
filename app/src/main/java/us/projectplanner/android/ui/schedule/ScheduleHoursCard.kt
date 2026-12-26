package us.projectplanner.android.ui.schedule

import us.projectplanner.android.ui.components.widestWord
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.PricedBooking
import us.projectplanner.android.rulebook.ScheduleDayBreak
import us.projectplanner.android.rulebook.DayTotalHours
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.booking.TextThenControls
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.warnings.ClashAxis
import us.projectplanner.android.ui.warnings.ClashGround
import us.projectplanner.android.ui.warnings.ClashWindow

/** A stretch of the hours bar, minutes from midnight: orange when the rulebook pays it at a multiplier, else blue. */
data class ScheduleHoursPiece(val start: Int, val end: Int, val overtime: Boolean)

/**
 * The "Total hours" card (iOS `MyScheduleTodaysHoursCard`). Every figure and time is the rulebook's ([DayTotalHours]
 * and each booking's `payrollHoursResult` segments); only where it is drawn is worked out here.
 */
data class ScheduleHoursUi(
    val hours: DayTotalHours,
    val pieces: List<ScheduleHoursPiece>,
    /** The day's unpaid break, when a booking that day keeps its break: the line under the bar. */
    val unpaidBreak: ScheduleDayBreak?,
    /** The break's stretch on the bar, inside the hours worked; null when it is outside them. */
    val breakPiece: ScheduleHoursPiece?,
    /** "FULL DAY", "AM" or "PM" on a day of annual leave: the part of the bar the leave fills. */
    val leaveSlot: String?,
) {
    companion object {
        private const val DAY = 24 * 60

        fun of(hours: DayTotalHours, bookings: List<PricedBooking>, leaveSlot: String?): ScheduleHoursUi {
            val pieces = bookings.flatMap { piecesOf(it.result) }
            val rest = hours.unpaidBreak?.takeIf { bookings.any { it.booking.flag("isBreakRemoved") != true } }
            return ScheduleHoursUi(hours, pieces, rest, rest?.let { breakOn(pieces, it.startMinutes, it.endMinutes) }, leaveSlot)
        }

        /** One booking's stretches on the bar: its `payrollHoursResult` segments. */
        fun piecesOf(result: JsonObject): List<ScheduleHoursPiece> =
            (result["segments"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { segment ->
                val start = minutes(segment.text("clockStart")) ?: return@mapNotNull null
                val end = minutes(segment.text("clockEnd")) ?: return@mapNotNull null
                // Hours past midnight are told as the next day's clock ("01:00"): to the end of this day here.
                ScheduleHoursPiece(start, if (end <= start) DAY else end, overtime = segment.text("kind") != "standardWindow")
            }

        /** The unpaid break's stretch inside the hours drawn (iOS `breakRange`); null when it is outside them. */
        fun breakOn(pieces: List<ScheduleHoursPiece>, start: Int, end: Int): ScheduleHoursPiece? {
            val from = maxOf(start, pieces.minOfOrNull { it.start } ?: DAY)
            val to = minOf(end, pieces.maxOfOrNull { it.end } ?: 0)
            return if (to > from) ScheduleHoursPiece(from, to, overtime = false) else null
        }

        /** The rulebook's "07:30" as a place on the bar. */
        private fun minutes(clock: String?): Int? {
            val (h, m) = clock?.split(":")?.takeIf { it.size == 2 } ?: return null
            return (h.toIntOrNull() ?: return null) * 60 + (m.toIntOrNull() ?: return null)
        }
    }
}

/** iOS `ScheduleHoursTimelineSupport`: the bar runs from 6:00 to 18:00, with these five hours under it. */
private val HoursWindow = ClashWindow(6 * 60, 18 * 60, listOf(6, 9, 12, 15, 18).map { it * 60 })
private val HoursLabels = HoursWindow.ticks.associateWith { "${it / 60}:00" }

private val LeaveBrush = Brush.horizontalGradient(listOf(Color(0xFF993D1C), Color(0xFFC76645)))
private val StandardBrush: Brush
    get() = Brush.horizontalGradient(listOf(ppDynamic(Color(0xFF185FA5), Color(0xFF61A7E8)), ppDynamic(Color(0xFF378ADD), Color(0xFF7AB8F0))))
private val OvertimeOrange = Color(0xFFF28C33).copy(alpha = 0.92f)
private val BreakOrange = Color(0xFFFAA626).copy(alpha = 0.95f)

@Composable
internal fun ScheduleHoursCard(day: ScheduleDayUi, ui: ScheduleHoursUi, modifier: Modifier = Modifier) {
    PPCard(modifier, tag = "schedule.hours.${day.dayKey}") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (day.leaveSlot != null) LeaveHours(day, day.leaveSlot, ui) else BookedHours(ui)
        }
    }
}

@Composable
private fun BookedHours(ui: ScheduleHoursUi) {
    val hours = ui.hours
    val standard = stringResource(R.string.schedule_hours_standard_paid, hours.standardStart, hours.standardEnd, hours.paidDayText)
    TextThenControls(
        widestWord = hoursTitleWidth(standard),
        text = { HoursTitle(leave = false, standard) },
        controls = {
            Column(Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row {
                    Text(hours.totalText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, modifier = Modifier.alignByBaseline().testTag("schedule.hours.total"))
                    Text(stringResource(R.string.schedule_hours_unit), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(start = 3.dp).alignByBaseline())
                }
                hours.overtimeText?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText, textAlign = TextAlign.End, modifier = Modifier.testTag("schedule.hours.overtime"))
                }
            }
        },
    )
    // iOS `centerLabel`: the total once more, small, at the start of the bar; none on a day with no hours.
    HoursTimeline(ui.pieces, ui.breakPiece, stringResource(R.string.schedule_hours_on_bar, hours.totalText).takeIf { ui.pieces.isNotEmpty() })
    ui.unpaidBreak?.let {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp, 4.dp).background(BreakOrange, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.schedule_hours_break, it.minutes, it.start, it.end),
                style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, modifier = Modifier.testTag("schedule.hours.break"),
            )
        }
    }
}

/** The day is on leave: iOS fills the whole bar, or its morning or afternoon half, with the leave's words on it. */
@Composable
private fun LeaveHours(day: ScheduleDayUi, slotLabel: String, ui: ScheduleHoursUi) {
    val standard = stringResource(R.string.schedule_hours_standard, ui.hours.standardStart, ui.hours.standardEnd)
    TextThenControls(
        widestWord = hoursTitleWidth(standard),
        text = { HoursTitle(leave = true, standard) },
        controls = {
            Text(
                stringResource(R.string.schedule_annual_leave),
                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText,
                modifier = Modifier.padding(start = 8.dp).background(PPInk.AmberTint, CircleShape).padding(horizontal = 8.dp, vertical = 4.dp).testTag("schedule.hours.leavePill"),
            )
        },
    )
    val label = stringResource(if (day.leavePending) R.string.schedule_pending_leave_label else R.string.schedule_leave_label, slotLabel)
    val wholeDay = ui.leaveSlot != "AM" && ui.leaveSlot != "PM"
    Column {
        Box(Modifier.fillMaxWidth().heightIn(min = 28.dp).clip(RoundedCornerShape(10.dp)).background(ClashGround), contentAlignment = Alignment.Center) {
            when {
                // iOS's white words sit on the grey half too on a half day, where they cannot be read: under the bar then.
                wholeDay -> Text(
                    label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().background(LeaveBrush).padding(horizontal = 8.dp, vertical = 6.dp).testTag("schedule.hours.leave"),
                )
                else -> Row(Modifier.fillMaxWidth()) {
                    for (half in listOf("AM", "PM")) {
                        Box(Modifier.weight(1f).height(28.dp).then(if (half == ui.leaveSlot) Modifier.background(LeaveBrush).testTag("schedule.hours.leave.$half") else Modifier))
                    }
                }
            }
        }
        ClashAxis(HoursWindow, HoursLabels)
    }
    if (!wholeDay) {
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("schedule.hours.leave"))
    }
}

/** The least [HoursTitle] needs so that no time in it is split: its tile, the gap and its widest word, in px. */
@Composable
private fun hoursTitleWidth(standard: String): Int =
    with(LocalDensity.current) { (TitleTile + TitleGap).roundToPx() } + maxOf(
        widestWord(stringResource(R.string.schedule_hours_title), MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)),
        widestWord(standard, MaterialTheme.typography.bodySmall),
    )

private val TitleTile = 31.dp
private val TitleGap = 13.dp

@Composable
private fun HoursTitle(leave: Boolean, standard: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconTile(if (leave) Icons.Rounded.WbSunny else Icons.Rounded.Schedule, if (leave) PPFamily.Trade else PPFamily.Plan, TitleTile)
        Spacer(Modifier.width(TitleGap))
        Column {
            Text(stringResource(R.string.schedule_hours_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(standard, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("schedule.hours.standard"))
        }
    }
}

/** iOS `ScheduleHoursTimelineBar` with its hours under it ("Total hours", and Book yourself in's hours page). */
@Composable
internal fun HoursTimeline(pieces: List<ScheduleHoursPiece>, breakPiece: ScheduleHoursPiece?, total: String? = null) {
    Column {
        Box(contentAlignment = Alignment.CenterStart) {
            HoursBar(pieces, breakPiece)
            // iOS writes it in white with a soft shadow, which can't be read where the day starts later: the page's ink there.
            total?.let {
                val onBlue = pieces.any { p -> !p.overtime && p.start <= HoursWindow.start && p.end >= HoursWindow.start + 2 * 60 }
                Text(
                    it, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Medium, color = if (onBlue) Color.White else PPInk.Ink,
                    maxLines = 1, modifier = Modifier.padding(start = 6.dp).testTag("schedule.hours.onBar"),
                )
            }
        }
        ClashAxis(HoursWindow, HoursLabels)
    }
}

/** iOS `ScheduleHoursTimelineBar`: standard hours blue, hours at a multiplier orange, the unpaid break over them. */
@Composable
private fun HoursBar(pieces: List<ScheduleHoursPiece>, breakPiece: ScheduleHoursPiece?) {
    val ground = ClashGround
    val standard = StandardBrush
    Canvas(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(8.dp)).testTag("schedule.hours.bar")) {
        drawRect(ground)
        fun x(minutes: Int) = HoursWindow.fraction(minutes) * size.width
        for (piece in pieces) {
            val width = x(piece.end) - x(piece.start)
            // Wholly before 6:00 or after 18:00: off the bar, as on the iPhone.
            if (width <= 0f) continue
            val at = Offset(x(piece.start), 0f)
            val area = Size(width.coerceAtLeast(4.dp.toPx()), size.height)
            if (piece.overtime) drawRect(OvertimeOrange, at, area) else drawRect(standard, at, area)
        }
        breakPiece?.let {
            val inset = 3.dp.toPx()
            val width = x(it.end) - x(it.start)
            if (width > 0f) drawRoundRect(BreakOrange, Offset(x(it.start), inset), Size(width.coerceAtLeast(2.dp.toPx()), size.height - inset * 2), CornerRadius(2.dp.toPx()))
        }
    }
}

/** The manager page's figures for the day shown (iOS `managerNavyHeader`, :1780–1789). */
@Composable
internal fun DayStats(ui: MyScheduleUi.Ready) {
    val day = ui.selected ?: return
    val hours = day.hours ?: return
    NavyStats(
        listOf(
            NavyStat(day.bookingCount.toString(), pluralStringResource(R.plurals.schedule_stat_bookings, day.bookingCount), "schedule.stat.bookings"),
            NavyStat(hours.hours.totalText, stringResource(R.string.schedule_stat_total_hours), "schedule.stat.hours"),
            NavyStat(stringResource(R.string.schedule_stat_of_days, ui.daysBooked, ui.days.size), stringResource(R.string.schedule_stat_days_week), "schedule.stat.days"),
        ),
        Modifier.padding(top = 18.dp),
    )
}

/** The own-week page's figures (iOS `operativeNavyHeader`, :3104–3113). */
@Composable
internal fun WeekStats(ui: MyScheduleUi.Ready) {
    NavyStats(
        listOf(
            NavyStat(stringResource(R.string.schedule_stat_of_days, ui.daysBooked, ui.days.size), stringResource(R.string.schedule_stat_days), "schedule.stat.days"),
            NavyStat(ui.weekBookings.toString(), pluralStringResource(R.plurals.schedule_stat_bookings, ui.weekBookings), "schedule.stat.bookings"),
            NavyStat(ui.leaveDays.toString(), pluralStringResource(R.plurals.schedule_stat_leave_days, ui.leaveDays), "schedule.stat.leave"),
        ),
        Modifier.padding(top = 18.dp),
    )
}
