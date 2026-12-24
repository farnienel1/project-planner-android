package us.projectplanner.android.ui.report

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.ReportRange
import us.projectplanner.android.ui.schedule.ScheduleFormat
import us.projectplanner.android.ui.theme.PPColor

/** iOS `WeeklyReportColors.cyan` and `.orange`. */
internal val ReportCyan = Color(0xFF0EA5E9)
private val Orange = Color(0xFFF97316)

/**
 * The Weekly report's heading (iOS `WeeklyReportView.brandHeader`): the bar chart, PROJECT PLANNER over the company's
 * name, the company's logo (WEEKLY REPORT without one), the orange and cyan line, and the chosen days in a pill.
 */
@Composable
internal fun WeeklyReportHeading(heading: ReportHeading, range: ReportRange) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).testTag("report.brand"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BarChart()
        Column(Modifier.weight(1f)) {
            Text(
                buildAnnotatedString {
                    append(stringResource(R.string.brand_project))
                    append(" ")
                    withStyle(SpanStyle(color = ReportCyan)) { append(stringResource(R.string.brand_planner)) }
                },
                fontSize = fixed(16.dp), lineHeight = fixed(20.dp), letterSpacing = fixed(1.2.dp), fontWeight = FontWeight.Black, color = Color.White,
                modifier = Modifier.testTag("report.brand.name"),
            )
            if (heading.organizationName.isNotBlank()) {
                Text(
                    heading.organizationName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPColor.OnNavyCaption,
                    modifier = Modifier.testTag("report.brand.organization"),
                )
            }
        }
        val logo = heading.logo
        if (logo != null) {
            // The company's name is read out beside it.
            Image(remember(logo) { logo.asImageBitmap() }, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.width(56.dp).height(44.dp).testTag("report.brand.logo"))
        } else {
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.testTag("report.brand.words")) {
                CornerWord(stringResource(R.string.report_brand_weekly), ReportCyan)
                CornerWord(stringResource(R.string.report_brand_report), Color.White.copy(alpha = 0.7f))
            }
        }
    }
    Row(Modifier.padding(top = 14.dp).fillMaxWidth().clip(CircleShape)) {
        Box(Modifier.width(40.dp).height(2.dp).background(Orange))
        Box(Modifier.weight(1f).height(2.dp).background(ReportCyan))
    }
    // iOS `PPOnNavyPill`.
    Row(
        Modifier.padding(top = 16.dp).clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
        Text(
            stringResource(R.string.report_generate_range, ScheduleFormat.fullDay(range.startDayKey), ScheduleFormat.fullDay(range.endDayKey)),
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.testTag("report.range"),
        )
    }
}

/** A size that does not grow with the phone's text size, as iOS `.system(size:)`: PROJECT PLANNER here is a drawn mark. */
@Composable
private fun fixed(size: Dp) = with(LocalDensity.current) { size.toSp() }

@Composable
private fun CornerWord(text: String, color: Color) =
    Text(text, fontSize = fixed(10.dp), lineHeight = fixed(14.dp), letterSpacing = fixed(2.dp), fontWeight = FontWeight.ExtraBold, color = color)

/** iOS `barChartIcon`: four bars on a faint tile. */
@Composable
private fun BarChart() {
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf(9.dp, 18.dp, 13.dp, 8.dp).forEach { height ->
                Box(Modifier.width(5.dp).height(height).clip(RoundedCornerShape(2.dp)).background(ReportCyan.copy(alpha = 0.85f)))
            }
        }
    }
}
