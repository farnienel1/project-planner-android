package us.projectplanner.android.ui.warnings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.rulebook.ClashLane
import us.projectplanner.android.rulebook.ClashTimeline
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.ppDynamic

/**
 * The stretch of the day a clash's drawing covers and its hour marks, in minutes from midnight. Drawing only, as the
 * iPhone draws it (`WarningTimelineMath.fitWindow` / `axisTicks`): "bars, ticks and colours stay in each app"
 * (web lib/canonical/clashTimeline.ts). Every time in it is the rulebook's.
 */
internal data class ClashWindow(val start: Int, val end: Int, val ticks: List<Int>) {
    fun fraction(minutes: Int): Float = ((minutes - start).toFloat() / (end - start)).coerceIn(0f, 1f)

    companion object {
        private const val HOUR = 60
        private const val DAY = 24 * HOUR
        private const val LEAST = 8 * HOUR
        private const val MOST_TICKS = 6

        fun of(lanes: List<ClashLane>): ClashWindow {
            val timed = lanes.filterNot { it.allDay }
            if (timed.isEmpty()) return window(6 * HOUR, 20 * HOUR)
            var start = (timed.minOf { it.startMinutes } / HOUR * HOUR - HOUR).coerceIn(0, DAY - HOUR)
            var end = ((timed.maxOf { it.endMinutes } + HOUR - 1) / HOUR * HOUR + HOUR).coerceIn(start + HOUR, DAY)
            while (end - start < LEAST) if (start > 0) start -= HOUR else end += HOUR
            return window(start, end)
        }

        private fun window(start: Int, end: Int): ClashWindow {
            val step = listOf(1, 2, 3, 4, 6).first { (end - start) / (it * HOUR) + 1 <= MOST_TICKS } * HOUR
            return ClashWindow(start, end, ((start + step - 1) / step * step..end step step).toList())
        }
    }
}

/** One booking's colour, by its place in the card (iOS `ClashBarPalette`): its job number, its icon tile and its bar. */
internal enum class ClashPalette(private val bright: Color, private val deep: Color) {
    Green(Color(0xFF2AA06B), Color(0xFF17724A)),
    Blue(Color(0xFF2E85E8), Color(0xFF0A5FC0)),
    Indigo(Color(0xFF7C6FE8), Color(0xFF4A3FC0)),
    Amber(Color(0xFFD08A1C), Color(0xFF9A5B08));

    val bar: Brush get() = Brush.verticalGradient(listOf(bright, deep))

    val ink: Color get() = when (this) {
        Green -> ppDynamic(Color(0xFF0F6E56), Color(0xFF4AD3A7))
        Blue -> ppDynamic(Color(0xFF185FA5), Color(0xFF61A7E8))
        Indigo -> ppDynamic(Color(0xFF3C3489), Color(0xFFC4B7FD))
        Amber -> ppDynamic(Color(0xFF854F0B), Color(0xFFF4C460))
    }

    val soft: Color get() = when (this) {
        Green -> ppDynamic(Color(0xFFE1F5EE), Color(0xFF17382A))
        Blue -> ppDynamic(Color(0xFFE6F1FB), Color(0xFF1C2C3F))
        Indigo -> ppDynamic(Color(0xFFEEEDFE), Color(0xFF2C2950))
        Amber -> ppDynamic(Color(0xFFFAEEDA), Color(0xFF3D2E17))
    }

    companion object {
        fun at(index: Int): ClashPalette = entries[index % entries.size]
    }
}

/** iOS `ProjectWorksRevampColors.grayTint`: behind the drawing and the trash. */
internal val ClashGround: Color get() = ppDynamic(Color(0xFFF2F3F5), Color(0xFF252832))

/** iOS `microStrip`: one thin bar per booking over the hours. The same times are words in the rows, so TalkBack skips it. */
@Composable
internal fun ClashStrip(timeline: ClashTimeline, hours: Map<Int, String>, tag: String) {
    val window = ClashWindow.of(timeline.lanes)
    Column(Modifier.fillMaxWidth().background(ClashGround, RoundedCornerShape(12.dp)).padding(start = 12.dp, end = 12.dp, top = 11.dp, bottom = 7.dp).testTag(tag)) {
        timeline.lanes.forEachIndexed { i, lane ->
            if (i > 0) Spacer(Modifier.height(3.dp))
            ClashLaneBar(lane, timeline, window, ClashPalette.at(i), height = 9.dp, corner = 3.dp)
        }
        ClashAxis(window, hours)
    }
}

/** iOS `clashLane`: the booking's bar in its colour, the overlaps red behind it and hatched white on it. */
@Composable
internal fun ClashLaneBar(lane: ClashLane, timeline: ClashTimeline, window: ClashWindow, palette: ClashPalette, height: Dp, corner: Dp) {
    val ground = ClashGround
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val radius = CornerRadius(corner.toPx())
        fun x(minutes: Int) = window.fraction(minutes) * size.width
        clipPath(Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), radius)) }) {
            drawRect(ground)
            timeline.regions.forEach { region ->
                drawRect(OVERLAP, Offset(x(region.startMinutes), 0f), Size((x(region.endMinutes) - x(region.startMinutes)).coerceAtLeast(1f), size.height))
            }
            val left = x(lane.startMinutes)
            val bar = Rect(left, 0f, (left + 3.dp.toPx()).coerceAtLeast(x(lane.endMinutes)), size.height)
            clipPath(Path().apply { addRoundRect(RoundRect(bar, radius)) }) {
                drawRect(palette.bar, bar.topLeft, bar.size)
                if (lane.allDay) {
                    hatch(bar, 9.dp, 0.30f)
                } else {
                    timeline.regions.forEach { region ->
                        val from = maxOf(region.startMinutes, lane.startMinutes)
                        val to = minOf(region.endMinutes, lane.endMinutes)
                        if (to > from) hatch(Rect(x(from), 0f, x(to), size.height), 7.dp, 0.34f)
                    }
                }
            }
        }
    }
}

/** iOS `ClashHatchOverlay`: white lines leaning right. */
private fun DrawScope.hatch(area: Rect, spacing: Dp, opacity: Float) = clipRect(area.left, area.top, area.right, area.bottom) {
    var x = area.left - area.height
    while (x < area.right) {
        drawLine(Color.White.copy(alpha = opacity), Offset(x, area.bottom), Offset(x + area.height, area.top), strokeWidth = 2.dp.toPx())
        x += spacing.toPx()
    }
}

/** iOS `axisRow`: the hours under the bars. An hour that would run into the one before it (large text) is left out. */
@Composable
internal fun ClashAxis(window: ClashWindow, hours: Map<Int, String>) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontSize = 10.sp, lineHeight = 13.sp, color = PPInk.Ink2, fontFeatureSettings = "tnum")
    val labels = window.ticks.mapNotNull { tick -> hours[tick]?.let { tick to measurer.measure(it, style) } }
    val height = with(LocalDensity.current) { (labels.maxOfOrNull { it.second.size.height } ?: 0).toDp() }
    Canvas(Modifier.padding(top = 5.dp).fillMaxWidth().height(height)) {
        var free = 0f
        labels.forEach { (tick, words) ->
            val left = (window.fraction(tick) * size.width - words.size.width / 2f).coerceIn(0f, (size.width - words.size.width).coerceAtLeast(0f))
            if (left >= free) {
                drawText(words, topLeft = Offset(left, 0f))
                free = left + words.size.width + 4.dp.toPx()
            }
        }
    }
}

private val OVERLAP = Color(0xFFB3261E).copy(alpha = 0.12f)
