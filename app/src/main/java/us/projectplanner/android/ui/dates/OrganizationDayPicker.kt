package us.projectplanner.android.ui.dates

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk

/** What the picker has to draw: waiting for the rulebook, its month, or no answer. */
private sealed interface MonthLoad {
    data object Loading : MonthLoad
    data object Failed : MonthLoad
    data class Ready(val month: PickerMonth, val todayKey: String) : MonthLoad
}

/** The organisation's today and the month to show (the one holding [wanted], else today's), or [MonthLoad.Failed]. */
private suspend fun loadMonth(calendar: OrganizationCalendar?, wanted: String?): MonthLoad {
    calendar ?: return MonthLoad.Failed
    val today = calendar.today() ?: return MonthLoad.Failed
    val anchor = wanted?.takeIf { OrganizationCalendar.yearMonthOf(it) != null } ?: today
    val month = calendar.month(anchor) ?: return MonthLoad.Failed
    return MonthLoad.Ready(month, today)
}

/**
 * The app's one calendar for picking a day (known issue #135, option (c)): a month drawn from the rulebook's days
 * ([OrganizationCalendar]) in the organisation's zone, styled as iOS's graphical `DatePicker` in the same sheets: the
 * month and year as the title with a chevron (tap it for a month and year chooser), previous and next month arrows, the
 * weekday header (Monday first, as the rulebook's weeks), the day grid, the picked day in a filled circle (solid in
 * [accent] when it is today, as iOS) and today's number in [accent]. TalkBack says "Today" only for the organisation's
 * today, never the phone's.
 *
 * [selectedKey] is the day shown picked (`YYYY-MM-DD`, or null / not a day for none). The calendar opens on its month,
 * else on the organisation's current month. Only days from [firstKey] to [lastKey] (either end optional; day keys
 * compare as text, as the rulebook compares them) can be picked, and the arrows stop at them. [onPick] gets the day key
 * of the day tapped; what it means (close, wait for OK, read through [PickedDay]) is the caller's, unchanged.
 */
@Composable
fun OrganizationDayPicker(
    selectedKey: String?,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    firstKey: String? = null,
    lastKey: String? = null,
    accent: Color = PPInk.Blue,
    tag: String = "dayPicker",
) {
    val calendar = LocalOrganizationCalendar.current
    // The day the picker opened on: later picks do not move the month (the month shown already holds them).
    val openingKey = remember { selectedKey }
    // A day of the month on screen once the person pages; null: the opening month.
    var shownKey by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingMonth by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val load by produceState<MonthLoad>(MonthLoad.Loading, calendar, shownKey, attempt) {
        value = loadMonth(calendar, shownKey ?: openingKey)
    }
    Column(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().testTag(tag)) {
            when (val state = load) {
                MonthLoad.Loading -> Box(Modifier.fillMaxWidth().heightIn(min = 320.dp).testTag("$tag.loading"))
                MonthLoad.Failed -> Column(
                    Modifier.fillMaxWidth().padding(16.dp).testTag("$tag.failed"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.engine_failed), color = PPInk.Ink, textAlign = TextAlign.Center)
                    TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("$tag.retry")) { Text(stringResource(R.string.try_again)) }
                }
                is MonthLoad.Ready -> {
                    val month = state.month
                    val canGoBack = firstKey == null || month.previousMonthKey >= firstKey
                    val canGoOn = lastKey == null || month.nextMonthKey <= lastKey
                    MonthHeader(
                        title = month.title,
                        choosingMonth = choosingMonth,
                        accent = accent,
                        canGoBack = canGoBack,
                        canGoOn = canGoOn,
                        onTitle = { choosingMonth = !choosingMonth },
                        onBack = { shownKey = month.previousMonthKey },
                        onOn = { shownKey = month.nextMonthKey },
                        tag = tag,
                    )
                    if (choosingMonth) {
                        MonthChooser(
                            calendar = calendar,
                            startYear = month.year,
                            shownFirstKey = month.firstKey,
                            firstKey = firstKey,
                            lastKey = lastKey,
                            accent = accent,
                            tag = tag,
                            onChoose = { chosen ->
                                shownKey = chosen
                                choosingMonth = false
                            },
                        )
                    } else {
                        MonthGrid(month, state.todayKey, selectedKey, firstKey, lastKey, accent, tag, onPick)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthHeader(
    title: String,
    choosingMonth: Boolean,
    accent: Color,
    canGoBack: Boolean,
    canGoOn: Boolean,
    onTitle: () -> Unit,
    onBack: () -> Unit,
    onOn: () -> Unit,
    tag: String,
) {
    val chooseLabel = stringResource(R.string.day_picker_choose_month)
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // iOS: "December 2026 ›" in the picker's tint opens its month and year wheel.
        Box(Modifier.weight(1f)) {
            Row(
                Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClickLabel = chooseLabel, onClick = onTitle)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 4.dp)
                    .semantics { heading() }
                    .testTag("$tag.title"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.rotate(if (choosingMonth) 90f else 0f),
                )
            }
        }
        if (!choosingMonth) {
            IconButton(onClick = onBack, enabled = canGoBack, modifier = Modifier.testTag("$tag.previous")) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.day_picker_previous_month),
                    tint = if (canGoBack) accent else PPInk.Ink3,
                )
            }
            IconButton(onClick = onOn, enabled = canGoOn, modifier = Modifier.testTag("$tag.next")) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.day_picker_next_month),
                    tint = if (canGoOn) accent else PPInk.Ink3,
                )
            }
        }
    }
}

@Composable
private fun MonthGrid(
    month: PickerMonth,
    todayKey: String,
    selectedKey: String?,
    firstKey: String?,
    lastKey: String?,
    accent: Color,
    tag: String,
    onPick: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("$tag.dayGrid")) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            month.weekdays.forEach { weekday ->
                Text(
                    weekday.short,
                    modifier = Modifier.weight(1f).semantics { contentDescription = weekday.name },
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PPInk.Ink2,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        val todayWords = stringResource(R.string.day_picker_today)
        month.weeks.forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { day ->
                    if (day == null) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        DayCell(
                            day = day,
                            isToday = day.key == todayKey,
                            isSelected = day.key == selectedKey,
                            enabled = (firstKey == null || day.key >= firstKey) && (lastKey == null || day.key <= lastKey),
                            accent = accent,
                            todayWords = todayWords,
                            tag = tag,
                            onPick = onPick,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: PickerDay,
    isToday: Boolean,
    isSelected: Boolean,
    enabled: Boolean,
    accent: Color,
    todayWords: String,
    tag: String,
    onPick: (String) -> Unit,
    modifier: Modifier,
) {
    // iOS's graphical picker: the picked day in a light circle of the tint with its number in the tint, or a solid tint
    // circle with a white number when the picked day is today; today otherwise has its number in the tint.
    val fill = when {
        isSelected && isToday -> accent
        isSelected -> accent.copy(alpha = 0.16f)
        else -> Color.Transparent
    }
    val ink = when {
        isSelected && isToday -> Color.White
        !enabled -> PPInk.Ink3
        isSelected || isToday -> accent
        else -> PPInk.Ink
    }
    val spoken = if (isToday) "$todayWords, ${day.spoken}" else day.spoken
    Box(
        modifier
            .heightIn(min = 44.dp)
            .selectable(selected = isSelected, enabled = enabled, role = Role.Button) { onPick(day.key) }
            .semantics { contentDescription = spoken }
            .testTag("$tag.day.${day.key}"),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.sizeIn(minWidth = 40.dp, minHeight = 40.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
            Text(
                day.number,
                modifier = Modifier.padding(4.dp).clearAndSetSemantics { },
                fontSize = 19.sp,
                fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Normal,
                color = ink,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * iOS's month and year wheel, as a year with arrows over its twelve months (`OrganizationCalendar.monthsOf`). A month
 * wholly outside the picker's range can't be chosen.
 */
@Composable
private fun MonthChooser(
    calendar: OrganizationCalendar?,
    startYear: Int,
    shownFirstKey: String,
    firstKey: String?,
    lastKey: String?,
    accent: Color,
    tag: String,
    onChoose: (String) -> Unit,
) {
    var year by rememberSaveable { mutableStateOf(startYear) }
    val firstYear = OrganizationCalendar.yearMonthOf(firstKey)?.first ?: MIN_YEAR
    val lastYear = OrganizationCalendar.yearMonthOf(lastKey)?.first ?: MAX_YEAR
    val months by produceState<List<PickerMonthChoice>?>(null, calendar, year) { value = calendar?.monthsOf(year) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("$tag.months")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { year-- }, enabled = year > firstYear, modifier = Modifier.testTag("$tag.months.previousYear")) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.day_picker_previous_year), tint = if (year > firstYear) accent else PPInk.Ink3)
            }
            Text("$year", Modifier.weight(1f).testTag("$tag.months.year"), textAlign = TextAlign.Center, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            IconButton(onClick = { year++ }, enabled = year < lastYear, modifier = Modifier.testTag("$tag.months.nextYear")) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.day_picker_next_year), tint = if (year < lastYear) accent else PPInk.Ink3)
            }
        }
        val choices = months
        if (choices == null) {
            Box(Modifier.fillMaxWidth().heightIn(min = 200.dp))
        } else {
            choices.chunked(MONTHS_PER_ROW).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { choice ->
                        val enabled = (firstKey == null || choice.lastKey >= firstKey) && (lastKey == null || choice.firstKey <= lastKey)
                        val shown = choice.firstKey == shownFirstKey
                        Box(
                            Modifier.weight(1f)
                                .heightIn(min = 48.dp)
                                .padding(4.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (shown) accent.copy(alpha = 0.16f) else Color.Transparent)
                                .selectable(selected = shown, enabled = enabled, role = Role.Button) { onChoose(choice.firstKey) }
                                .semantics { contentDescription = choice.spoken }
                                .testTag("$tag.months.${choice.firstKey}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                choice.name,
                                modifier = Modifier.clearAndSetSemantics { },
                                fontSize = 17.sp,
                                fontWeight = if (shown) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (!enabled) PPInk.Ink3 else if (shown) accent else PPInk.Ink, // ink3-ok: only a month outside the range is Ink3 (disabled)
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The years the chooser offers when the picker has no range (Material's own `DatePickerDefaults.YearRange`). */
private const val MIN_YEAR = 1900
private const val MAX_YEAR = 2100
private const val MONTHS_PER_ROW = 3

/**
 * A calendar in a dialog with OK and Cancel (the claim form, Insurance & accreditations, personal site audits, sub
 * contractor documents and the weekly report / pay run dates). It replaces Material's `DatePickerDialog` + `DatePicker`
 * and keeps each caller's handling: a tap only marks the day; OK gives the marked day (`YYYY-MM-DD`) to [onPicked]
 * when there is one, else runs [onNoPick]; Cancel and a tap outside run [onDismiss]. [initialKey] is marked at first
 * (not a day: nothing marked, and the calendar opens on the organisation's current month).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganizationDayPickerDialog(
    initialKey: String?,
    okText: String,
    cancelText: String,
    onDismiss: () -> Unit,
    onPicked: (String) -> Unit,
    onNoPick: () -> Unit = onDismiss,
    firstKey: String? = null,
    okTag: String? = null,
    cancelTag: String? = null,
    tag: String = "dayPicker",
) {
    var marked by rememberSaveable { mutableStateOf(initialKey?.takeIf { OrganizationCalendar.yearMonthOf(it) != null }) }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { marked?.let(onPicked) ?: onNoPick() },
                modifier = okTag?.let { Modifier.testTag(it) } ?: Modifier,
            ) { Text(okText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = cancelTag?.let { Modifier.testTag(it) } ?: Modifier) { Text(cancelText) }
        },
    ) {
        // Scrolls at large text, so every day and the buttons can still be reached.
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 12.dp)) {
            OrganizationDayPicker(selectedKey = marked, onPick = { marked = it }, firstKey = firstKey, tag = tag)
        }
    }
}
