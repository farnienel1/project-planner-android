package us.projectplanner.android.ui.dates

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import us.projectplanner.android.R

/**
 * Runs [onPicked] with the picker's millis each time the person picks another day (iOS `onDayPicked`,
 * `DatePickerAutoClose.swift`: the selected day changed). The day already shown, and the one restored after a rotation,
 * are not a pick.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OnDayPicked(state: DatePickerState, onPicked: (Long) -> Unit) {
    val latest by rememberUpdatedState(onPicked)
    LaunchedEffect(state) {
        snapshotFlow { state.selectedDateMillis }.drop(1).filterNotNull().collect { latest(it) }
    }
}

/**
 * My Schedule's "Choose a day" (iOS `MyScheduleView` `.sheet(isPresented: $showingDayPicker)`: a graphical calendar
 * titled "Choose a day" with "Done", which closes as soon as a day is picked, `onDayPicked`). No bounds, as iOS.
 * [selectedKey] is the day shown (`YYYY-MM-DD`); [onPicked] gets the picker's UTC-midnight millis, which the view model
 * reads through [PickedDay.pick]. The dialog then closes ([onDismiss]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChooseDayDialog(selectedKey: String, onPicked: (Long) -> Unit, onDismiss: () -> Unit, tag: String = "schedule.chooseDay") {
    val state = rememberDatePickerState(initialSelectedDateMillis = PickedDay.utcMillis(selectedKey))
    OnDayPicked(state) { ms ->
        onPicked(ms)
        onDismiss()
    }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(tag),
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("$tag.done")) { Text(stringResource(R.string.day_picker_done)) }
        },
    ) {
        DatePicker( // device-zone-ok: Material rings the phone's today (known issue #135); the pick is read back as its UTC midnight
            state,
            modifier = Modifier.testTag("$tag.picker"),
            title = {
                Text(
                    stringResource(R.string.schedule_choose_day),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp),
                )
            },
            showModeToggle = false,
        )
    }
}

/**
 * Date Overview's calendar (iOS `HistoricDailyOverviewView`: "Select date", a graphical `DatePicker` from a year before
 * today to a year after, in the organisation's calendar). It opens on [bounds]' today and only offers the days in
 * [bounds] (the rulebook's, [PickedDay.dateOverviewBounds]). It stays open: the day picked shows underneath, as iOS.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateOverviewCalendar(bounds: DayPickerBounds, onPicked: (Long) -> Unit, modifier: Modifier = Modifier) {
    val years = bounds.years ?: fallbackYears
    val state = rememberDatePickerState(
        initialSelectedDateMillis = PickedDay.utcMillis(bounds.todayKey),
        yearRange = years,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = bounds.allows(utcTimeMillis)
            override fun isSelectableYear(year: Int) = year in years
        },
    )
    OnDayPicked(state, onPicked)
    DatePicker(state, modifier = modifier, title = null, headline = null, showModeToggle = false) // device-zone-ok: Material rings the phone's today (known issue #135); the pick is read back as its UTC midnight
}

/** Material's own default year list, used only if a bound has no year (never, with the rulebook's day keys). */
@OptIn(ExperimentalMaterial3Api::class)
private val fallbackYears: IntRange get() = androidx.compose.material3.DatePickerDefaults.YearRange
