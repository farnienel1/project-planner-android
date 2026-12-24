package us.projectplanner.android.ui.booklabour

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.ui.booking.HoursBreakdownCard
import us.projectplanner.android.ui.booking.QuarterHourWheels
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.booking.TextThenControls
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.booking.TimeTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.schedule.HoursTimeline

/*
 * Book yourself in's hours page (iOS MyScheduleView.swift `ManagerSelfBookingEntryView`): the place, the timeline, FULL
 * DAY / AM / PM, Start and End, the rate and Save booking on one page. What it shows is [BookYourselfHours]'.
 */

/** The page's own side margin, for what is not a card (as the other pages' cards sit). */
private val SIDE = 16.dp

internal fun LazyListScope.bookYourselfHoursItems(r: BookLabourUi.Ready, hours: BookYourselfHoursUi, actions: BookLabourActions) {
    item {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            r.placeTitle?.let {
                Text(it, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.semantics { heading() }.testTag("bookLabourFlow.place"))
            }
            hours.days?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("bookYourself.days")) }
            hours.standardDay?.let { (start, end) ->
                Text(
                    stringResource(R.string.book_yourself_standard_day, start, end),
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.testTag("bookYourself.standardDay"),
                )
            }
        }
    }
    item {
        PPCard(tag = "bookYourself.timeline", radius = 12.dp) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    hours.slot?.let { slotLabel(it) } ?: stringResource(R.string.book_labour_custom_hours),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("bookYourself.chosen"),
                )
                HoursTimeline(hours.pieces, hours.breakPiece)
            }
        }
    }
    if (hours.presets.isNotEmpty()) item { Presets(hours, enabled = !r.saving, actions) }
    if (r.weekendNotes.isNotEmpty()) item {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            r.weekendNotes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, modifier = Modifier.testTag("bookLabourFlow.weekendNote")) }
        }
    }
    hours.breakdowns.forEach { item { Box(Modifier.padding(horizontal = SIDE, vertical = 4.dp)) { HoursBreakdownCard(it) } } }
    item { Times(hours, actions) }
    if (hours.rates.isNotEmpty()) item { Rate(hours.rates, enabled = !r.saving, actions) }
    item {
        Column(Modifier.padding(horizontal = SIDE, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            hours.error?.let {
                Text(
                    it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = RevampColors.RequiredPillFg,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("bookYourself.error"),
                )
            }
            FilledButton(
                stringResource(R.string.book_labour_save_booking), chosen = true, enabled = !r.saving, tag = "managerSelfBookingEntry.saveBooking",
                modifier = Modifier.fillMaxWidth(), onClick = actions.onHoursSave,
            )
        }
    }
}

/** "FULL DAY", "AM", "PM": the chosen one is filled (iOS `presetButton`). */
@Composable
private fun Presets(hours: BookYourselfHoursUi, enabled: Boolean, actions: BookLabourActions) {
    Box(Modifier.padding(horizontal = SIDE, vertical = 4.dp).testTag("bookYourself.presets")) {
        TilesOrStack(gap = 8.dp) {
            hours.presets.forEach { preset ->
                val chosen = preset.slot == hours.slot
                FilledButton(
                    slotLabel(preset.slot), chosen = chosen, enabled = enabled, tag = "managerSelfBookingEntry.${preset.slot.replace(' ', '_')}",
                    modifier = Modifier.semantics { selected = chosen }, onClick = { actions.onHoursSlot(preset.slot) },
                )
            }
        }
    }
}

@Composable
private fun FilledButton(text: String, chosen: Boolean, enabled: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = if (chosen) Color.White else RevampColors.Ink,
        textAlign = TextAlign.Center,
        modifier = modifier
            // Faded first, so the fill fades with the words while the booking is being saved.
            .alpha(if (enabled) 1f else 0.5f)
            .clip(shape)
            .background(if (chosen) RevampColors.BlueFill else RevampColors.Surface)
            .then(if (chosen) Modifier else Modifier.border(0.5.dp, RevampColors.SearchBorder, shape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 13.dp, horizontal = 4.dp)
            .testTag(tag),
    )
}

/** "Start time" and "End time": a tile opens its quarter-hour wheel under the two (iOS's compact pickers). */
@Composable
private fun Times(hours: BookYourselfHoursUi, actions: BookLabourActions) {
    PPCard(tag = "bookYourself.times", radius = 12.dp) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val startTitle = stringResource(R.string.book_yourself_start_time)
            val endTitle = stringResource(R.string.book_yourself_end_time)
            TilesOrStack(gap = 8.dp) {
                TimeTile(startTitle, hours.start, hours.openField == TimeField.START, "managerSelfBookingEntry.startTime", Modifier) { actions.onHoursField(TimeField.START) }
                TimeTile(endTitle, hours.end, hours.openField == TimeField.END, "managerSelfBookingEntry.endTime", Modifier) { actions.onHoursField(TimeField.END) }
            }
            hours.openField?.let { field ->
                val start = field == TimeField.START
                QuarterHourWheels(
                    title = if (start) startTitle else endTitle,
                    minutes = if (start) hours.startMinutes else hours.endMinutes,
                    onChange = if (start) actions.onHoursStart else actions.onHoursEnd,
                    tagPrefix = if (start) "selfStart" else "selfEnd",
                    offersMidnight = !start && hours.midnightFinish,
                )
            }
        }
    }
}

/** "Overtime rate": the rate on screen, opening the rulebook's list (iOS `BookingCreateOvertimeRateField`'s menu). */
@Composable
private fun Rate(rates: List<BookYourselfRate>, enabled: Boolean, actions: BookLabourActions) {
    var open by remember { mutableStateOf(false) }
    PPCard(tag = "bookYourself.rate", radius = 12.dp) {
        TextThenControls(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            text = {
                Text(stringResource(R.string.booking_edit_overtime_rate), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            },
        ) {
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                        .heightIn(min = 48.dp).padding(horizontal = 8.dp).testTag("bookingCreate.overtimeRate"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        rates.firstOrNull { it.selected }?.label.orEmpty(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                        color = PPInk.BlueText, textAlign = TextAlign.End, modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = PPInk.Blue)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    rates.forEach { rate ->
                        DropdownMenuItem(
                            text = { Text(rate.label) },
                            onClick = { open = false; actions.onHoursRate(rate.value) },
                            trailingIcon = { if (rate.selected) Icon(Icons.Rounded.Check, contentDescription = null) },
                            modifier = Modifier.semantics { selected = rate.selected }.testTag("bookingCreate.overtimeRate.${rate.value}"),
                        )
                    }
                }
            }
        }
    }
}
