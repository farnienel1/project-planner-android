package us.projectplanner.android.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.ui.booking.PendingSyncBadge
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk

/**
 * The fill and ink (the tone's text variant, 4.5:1 on the fill; known issue #23) for a rulebook tone (`scheduleCellKind`: "standard", "split", "otOnly", "halfDay"), as the grid's
 * tiles colour them; null for no tone. Display only: the tone is the rulebook's.
 */
internal fun toneColours(tone: String?): Pair<Color, Color>? = when (tone) {
    null -> null
    "split" -> PPInk.VioletTint to PPInk.VioletText
    "otOnly" -> PPInk.RedTint to PPInk.RedText
    "halfDay" -> PPInk.BlueTint to PPInk.BlueText
    "leave" -> PPInk.AmberTint to PPInk.AmberText
    else -> PPInk.GreenTint to PPInk.GreenText
}

/**
 * One day card of the job page's day list (iOS `ProjectDetailView.schedulingDayCard`): the day, its overtime and
 * how many are booked, a chevron, and when open the day's bookings. A row opens its Edit booking when
 * [JobDayRowUi.opens]. Labour bookings made together stand under their header; iOS's "Edit group" on it opens the
 * scheduler on the whole group, which is not built here yet (known issue #139), so the header is not a button.
 */
@Composable
internal fun JobDayCard(day: JobDayUi, open: Boolean, pendingLabel: String?, onToggle: () -> Unit, onRow: (JobDayRowUi) -> Unit) {
    val tag = "jobgrid.dayList.${day.dayKey}"
    PPCard(radius = 12.dp, tag = tag) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(if (open) R.string.jobdays_close else R.string.jobdays_open), onClick = onToggle)
                .padding(12.dp).testTag("$tag.header"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(day.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = if (day.today) PPInk.Blue else PPInk.Ink, modifier = Modifier.weight(1f))
            Column(Modifier.padding(horizontal = 6.dp), horizontalAlignment = Alignment.End) {
                day.overtimeText?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = PPInk.AmberText, textAlign = TextAlign.End, modifier = Modifier.testTag("$tag.overtime"))
                }
                Text(
                    day.countText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (day.rows.isEmpty()) PPInk.Ink2 else PPInk.Blue,
                    textAlign = TextAlign.End,
                    modifier = Modifier.testTag("$tag.count"),
                )
            }
            Icon(
                if (open) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = PPInk.Ink3,
                modifier = Modifier.size(18.dp),
            )
        }
        if (open && day.rows.isNotEmpty()) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (row in day.rows) {
                    row.groupHeader?.let { GroupHeader(it, "$tag.group.${row.key}") }
                    JobDayRow(row, pendingLabel, "$tag.row.${row.key}") { onRow(row) }
                }
            }
        }
    }
}

/** "Group booking · 3 people" above the labour bookings made together (iOS `schedulingGroupedOperativeRows`). */
@Composable
private fun GroupHeader(text: String, tag: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(PPInk.BlueTint).padding(horizontal = 10.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Group, contentDescription = null, tint = PPInk.BlueText, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.BlueText)
    }
}

@Composable
private fun JobDayRow(row: JobDayRowUi, pendingLabel: String?, tag: String, onTap: () -> Unit) {
    val tap = if (row.opens) Modifier.clickable(role = Role.Button, onClick = onTap) else Modifier
    // With the phone's text larger than standard, the times and hours go under the name: beside it they took the whole
    // row and left the name no room (JobDayCardTest at 2x). At the standard size they stand beside it, the hours under
    // the times: on one line (iOS) "07:30–18:00 · no break" and "11h (8h + 2h × 1.5)" leave a 360 dp phone no name.
    val stacked = LocalDensity.current.fontScale > 1f
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(PPInk.Page).then(tap).padding(10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // A firm's booking: the people it names, one line each, as the iPhone (RULEBOOK §37 P75).
            for (person in row.people) Text(person, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(
                    when (row.collection) {
                        BookingCollection.MANAGER_SCHEDULE -> R.string.jobdays_manager
                        BookingCollection.LABOUR -> R.string.jobdays_labour
                        else -> R.string.jobdays_subcontractor
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = PPInk.Ink2,
            )
            // RULEBOOK §2: a change still on this phone (iOS `PendingSyncIndicator`); the words are the rulebook's.
            if (row.pending) pendingLabel?.let { PendingSyncBadge(it, tag = "$tag.pendingSync") }
            if (stacked) {
                Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { TimesAndHours(row, tag, stacked = true) }
            }
        }
        if (!stacked) {
            Column(Modifier.padding(start = 6.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) { TimesAndHours(row, tag, stacked = false) }
        }
        if (row.opens) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.padding(start = 4.dp).size(16.dp))
    }
}

/** The row's times and its hours chip (amber with overtime, else green, as iOS), beside the name or under it ([stacked]). */
@Composable
private fun TimesAndHours(row: JobDayRowUi, tag: String, stacked: Boolean) {
    Text(
        row.times,
        style = MaterialTheme.typography.labelSmall,
        color = PPInk.Ink2,
        modifier = Modifier.testTag("$tag.times"),
    )
    row.hours?.takeIf(String::isNotBlank)?.let { hours ->
        val (fill, ink) = if (row.overtime) PPInk.AmberTint to PPInk.AmberText else PPInk.GreenTint to PPInk.GreenText
        Text(
            hours,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = ink,
            maxLines = if (stacked) Int.MAX_VALUE else 1,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(fill).padding(horizontal = 6.dp, vertical = 3.dp).testTag("$tag.hours"),
        )
    }
}
