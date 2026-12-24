package us.projectplanner.android.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.ui.booking.TextThenControls
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFont

/**
 * The navy header of the job's Scheduling page (iOS `schedulingNavyHeader`): the client and place with the job's type,
 * the job number over the site's name, the week with its arrows, and how many people and firms are on it. The two
 * figures count the page's own rows. (iOS counts booked ids, so a person booked both ways is two there; its section
 * title, like this, counts them once.)
 */
@Composable
internal fun JobSchedulingHeader(r: JobSchedulingUi.Ready, onShift: (Int) -> Unit) {
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (r.clientLine.isNotBlank() || r.typeLabel.isNotBlank()) {
            TextThenControls(Modifier.fillMaxWidth(), text = {
                Text(r.clientLine.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary, modifier = Modifier.testTag("jobgrid.client"))
            }) {
                if (r.typeLabel.isNotBlank()) {
                    Text(
                        r.typeLabel.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White,
                        modifier = Modifier.clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape)
                            .padding(horizontal = 10.dp, vertical = 5.dp).testTag("jobgrid.type"),
                    )
                } else {
                    Spacer(Modifier)
                }
            }
        }
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(r.jobNumber, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPColor.Glow, modifier = Modifier.testTag("jobgrid.jobNumber"))
            Text(r.siteName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded, color = Color.White, modifier = Modifier.testTag("jobgrid.siteName"))
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.07f))
                .border(0.5.dp, PPColor.OnNavyStroke, RoundedCornerShape(18.dp)).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundArrow(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.schedule_previous_week), "jobgrid.previousWeek") { onShift(-1) }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.jobgrid_week_of), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary, textAlign = TextAlign.Center)
                Text(ScheduleFormat.fullDay(r.dayKeys.first()), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.testTag("jobgrid.week"))
            }
            RoundArrow(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.schedule_next_week), "jobgrid.nextWeek") { onShift(1) }
        }
        NavyStats(
            listOf(
                NavyStat("${r.people.size}", stringResource(R.string.jobgrid_stat_people), "jobgrid.stat.people"),
                NavyStat("${r.subcontractors.size}", stringResource(R.string.jobgrid_stat_subcontractors), "jobgrid.stat.subcontractors"),
            ),
            compact = true,
        )
    }
}

/** The seven days over the grid (iOS `schedulingGridHeader`): the weekday, the date and how many are booked. */
@Composable
internal fun DayHeader(r: JobSchedulingUi.Ready) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (day in r.dayKeys) {
            val today = day == r.todayKey
            val weekend = day in r.weekendDays
            val count = r.bookedOn(day)
            val booked = stringResource(R.string.jobgrid_day_booked, ScheduleFormat.completeDay(day), count)
            val spoken = if (today) stringResource(R.string.jobgrid_day_today, booked) else booked
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (today) PPInk.Blue else if (weekend) PPInk.Card.copy(alpha = 0.5f) else PPInk.Card)
                    .padding(vertical = 7.dp, horizontal = 2.dp).testTag("jobgrid.day.$day").clearAndSetSemantics { contentDescription = spoken },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                DayText(ScheduleFormat.weekday(day).uppercase(), MaterialTheme.typography.labelSmall, if (today) Color.White else PPInk.Ink2)
                DayText(ScheduleFormat.dayNumber(day), MaterialTheme.typography.titleMedium, if (today) Color.White else if (weekend) PPInk.Ink2 else PPInk.Ink)
                Box(
                    Modifier.clip(CircleShape).background(if (today) Color.White else if (count > 0) PPInk.BlueTint else Color.Transparent)
                        .widthIn(min = 18.dp).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    DayText(if (count > 0) "$count" else stringResource(R.string.jobgrid_none_booked), MaterialTheme.typography.labelSmall, if (today) TODAY_COUNT else if (count > 0) PPInk.BlueText else PPInk.Ink2)
                }
            }
        }
    }
}

/** On the white count of today's blue tile, in both themes. */
private val TODAY_COUNT = Color(0xFF1F58B8)

/** One line that shrinks before it is cut, as iOS's `lineLimit(1)` with `minimumScaleFactor`: seven fit across a phone. */
@Composable
private fun DayText(text: String, style: TextStyle, colour: Color) {
    Text(text, style = style, fontWeight = FontWeight.Bold, color = colour, maxLines = 1, autoSize = IosLineLimitShrink(style.fontSize, minScale = 0.5f))
}

/** A section's title with its count and a hairline (iOS `schedulingSectionLabel`). */
@Composable
internal fun GridSection(title: String, count: String?) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink2, modifier = Modifier.weight(1f, fill = false).semantics { heading() })
        count?.let { Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.testTag("jobgrid.sectionCount")) }
        Box(Modifier.weight(1f).height(1.dp).background(PPInk.Line))
    }
}

/** The person's initials in their role's colour. TalkBack reads the name beside it. */
@Composable
internal fun GridInitials(row: GridRowUi) {
    val colour = row.role?.let { roleFill(it) } ?: PPInk.Slate
    Box(Modifier.size(26.dp).clip(CircleShape).background(colour).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(MyScheduleEditing.initials(row.name), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1, autoSize = IosLineLimitShrink(MaterialTheme.typography.labelSmall.fontSize, minScale = 0.4f), modifier = Modifier.padding(horizontal = 3.dp))
    }
}

/** "Admin", "Mgr", "Op" or "Sub" (iOS `ScheduleWeekAccountRole.badge`). */
@Composable
internal fun GridRolePill(role: GridRole, modifier: Modifier = Modifier) {
    val (text, tint) = when (role) {
        GridRole.Admin, GridRole.Manager -> PPInk.BlueText to PPInk.BlueTint
        GridRole.Operative -> PPInk.GreenText to PPInk.GreenTint
        GridRole.Subcontractor -> PPInk.VioletText to PPInk.VioletTint
    }
    val label = when (role) {
        GridRole.Admin -> R.string.jobgrid_role_admin
        GridRole.Manager -> R.string.jobgrid_role_manager
        GridRole.Operative -> R.string.jobgrid_role_operative
        GridRole.Subcontractor -> R.string.jobgrid_role_subcontractor
    }
    Text(stringResource(label), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = text, modifier = modifier.clip(CircleShape).background(tint).padding(horizontal = 6.dp, vertical = 2.dp))
}

/** iOS `ScheduleWeekTone`: admin and manager blue, operative green, subcontractor purple. */
@Composable
private fun roleFill(role: GridRole): Color = when (role) {
    GridRole.Admin, GridRole.Manager -> Color(0xFF1F58B8)
    GridRole.Operative -> Color(0xFF0B7A55)
    GridRole.Subcontractor -> Color(0xFF6A3FD0)
}
