package us.projectplanner.android.ui.dates

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R

/**
 * My Schedule's "Choose a day" (iOS `MyScheduleView` `.sheet(isPresented: $showingDayPicker)`: a graphical calendar
 * titled "Choose a day" with "Done", which closes as soon as a day is picked, `onDayPicked`). No bounds, as iOS.
 * [selectedKey] is the day shown (`YYYY-MM-DD`); [onPicked] gets the picked day's UTC-midnight millis
 * ([PickedDay.utcMillis]), which the view model reads through [PickedDay.pick], as before. The dialog then closes
 * ([onDismiss]). Tapping the day already shown is not a pick (iOS `onDayPicked`: the selected day changed).
 *
 * The calendar is [OrganizationDayPicker]: today is the organisation's (known issue #135). iOS does not set the zone on
 * this one picker (`MyScheduleView.swift` :1308–1331); its proposal P179 does, and Android follows P179 (owner 14 Dec).
 */
@Composable
fun ChooseDayDialog(selectedKey: String, onPicked: (Long) -> Unit, onDismiss: () -> Unit, tag: String = "schedule.chooseDay") {
    DayPickerDialogWindow(onDismiss) { ChooseDayCard(selectedKey, onPicked, onDismiss, tag) }
}

/** What [ChooseDayDialog] shows: the title, the calendar and Done. Separate so the screen tests can lay it out at a small phone's width. */
@Composable
internal fun ChooseDayCard(selectedKey: String, onPicked: (Long) -> Unit, onDismiss: () -> Unit, tag: String = "schedule.chooseDay") {
    // The page's day, also when that moves on by itself while the picker is open (midnight).
    var shown by remember(selectedKey) { mutableStateOf(selectedKey) }
    DayPickerDialogCard(
        paneTitle = stringResource(R.string.schedule_choose_day),
        modifier = Modifier.testTag(tag),
        buttons = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("$tag.done")) { Text(stringResource(R.string.day_picker_done)) }
        },
    ) {
        Text(
            stringResource(R.string.schedule_choose_day),
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
        )
        OrganizationDayPicker(
            selectedKey = shown,
            onPick = { key ->
                if (key != shown) {
                    shown = key
                    PickedDay.utcMillis(key)?.let(onPicked)
                    onDismiss()
                }
            },
            modifier = Modifier.testTag("$tag.picker"),
            tag = "$tag.calendar",
        )
    }
}

/**
 * Date Overview's calendar (iOS `HistoricDailyOverviewView`: "Select date", a graphical `DatePicker` from a year before
 * today to a year after, in the organisation's zone). It opens on [bounds]' today and only offers the days in [bounds]
 * (the rulebook's, [PickedDay.dateOverviewBounds]). It stays open: the day picked shows underneath, as iOS. [onPicked]
 * gets the picked day's UTC-midnight millis, read by the view model through [PickedDay.pick] as before; the day already
 * picked is not a pick again. [dayKey] is the day shown underneath: when that moves on by itself (midnight) the calendar goes
 * with it, to its month.
 */
@Composable
fun DateOverviewCalendar(bounds: DayPickerBounds, onPicked: (Long) -> Unit, modifier: Modifier = Modifier, dayKey: String? = null) {
    var shown by rememberSaveable { mutableStateOf(bounds.todayKey) }
    var opened by rememberSaveable { mutableStateOf(shown) }
    // The days tapped, until the last one shows underneath: the answer to an earlier tap is no move of the page's own.
    var tapped by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(dayKey) {
        if (dayKey == null || dayKey != shown && dayKey in tapped) return@LaunchedEffect
        tapped = emptyList()
        if (dayKey != shown) {
            shown = dayKey
            opened = dayKey
        }
    }
    key(opened) {
        OrganizationDayPicker(
            selectedKey = shown,
            onPick = { picked ->
                if (picked != shown && bounds.contains(picked)) {
                    shown = picked
                    tapped = if (picked == dayKey) emptyList() else tapped + picked
                    PickedDay.utcMillis(picked)?.let(onPicked)
                }
            },
            modifier = modifier,
            firstKey = bounds.firstKey,
            lastKey = bounds.lastKey,
            tag = "dateOverview.calendar",
        )
    }
}
