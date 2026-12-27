package us.projectplanner.android.ui.dates

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.DialogColours
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenByItsRow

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
 * Runs [block] (rulebook calls, which answer on the engine's worker thread) and comes back on the main thread before
 * the picker's state is set. In the app the composition's own dispatcher does that already; under Compose's test
 * clock the resumption ran on the worker and applied the picker's recomposition there (CI, PR #199:
 * `CalledFromWrongThreadException` in a dialog, then a corrupt slot table when the activity closed). Threading only.
 */
private suspend fun <T> onMainThread(block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) { block() }

/**
 * The app's one calendar for picking a day (known issue #135, option (c)): a month drawn from the rulebook's days
 * ([OrganizationCalendar]) in the organisation's zone, styled as iOS's graphical `DatePicker` in the same sheets: the
 * month and year as the title with a chevron (tap it for a month and year chooser), previous and next month arrows, the
 * weekday header (Monday first, as the rulebook's weeks), the day grid, the picked day in a circle of [accentTint] (solid in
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
    accentTint: Color = PPInk.BlueTint,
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
        value = onMainThread { loadMonth(calendar, shownKey ?: openingKey) }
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
                            accentTint = accentTint,
                            tag = tag,
                            onChoose = { chosen ->
                                shownKey = chosen
                                choosingMonth = false
                            },
                        )
                    } else {
                        MonthGrid(month, state.todayKey, selectedKey, firstKey, lastKey, accent, accentTint, tag, onPick)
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
                // At large text on a small phone the month shrinks to fit beside the arrows (iOS `minimumScaleFactor`).
                Text(
                    title,
                    modifier = Modifier.weight(1f, fill = false),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PPInk.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = IosLineLimitShrink(17.sp, minScale = TEXT_MIN_SCALE),
                )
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
    accentTint: Color,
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
                    overflow = TextOverflow.Ellipsis,
                    autoSize = IosLineLimitShrink(13.sp, minScale = TEXT_MIN_SCALE),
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
                            accentTint = accentTint,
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
    accentTint: Color,
    todayWords: String,
    tag: String,
    onPick: (String) -> Unit,
    modifier: Modifier,
) {
    // iOS's graphical picker: the picked day in a light circle of the tint with its number in the tint, or a solid tint
    // circle with a white number when the picked day is today; today otherwise has its number in the tint. The light
    // circle is [accentTint], opaque, so the number stands out the same on any card. A see-through tint of the accent
    // depended on the card behind it in dark mode: about 4.0:1 on Date Overview's card, 3.3:1 on the dialogs' and
    // 2.75:1 on a Material `Card` (#3A3A3C), under 3:1.
    val fill = when {
        isSelected && isToday -> accent
        isSelected -> accentTint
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
                // TalkBack reads the cell's description ("Today, Tuesday, 15 December 2026") in its place; the text stays in
                // the tree, so the screen tests can check it is drawn whole.
                modifier = Modifier.spokenByItsRow().padding(4.dp),
                fontSize = 19.sp,
                fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Normal,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Seven cells across a 320 dp phone at twice the text size: the number shrinks to its cell.
                autoSize = IosLineLimitShrink(19.sp, minScale = TEXT_MIN_SCALE),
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
    accentTint: Color,
    tag: String,
    onChoose: (String) -> Unit,
) {
    var year by rememberSaveable { mutableStateOf(startYear) }
    val firstYear = OrganizationCalendar.yearMonthOf(firstKey)?.first ?: MIN_YEAR
    val lastYear = OrganizationCalendar.yearMonthOf(lastKey)?.first ?: MAX_YEAR
    var attempt by remember { mutableIntStateOf(0) }
    // With the year they are of: until the next year's are answered, no month of the last one stands under its title.
    val answered by produceState<Pair<Int, List<PickerMonthChoice>?>?>(null, calendar, year, attempt) {
        value = null
        value = year to onMainThread { calendar?.monthsOf(year) }
    }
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
        val answer = answered?.takeIf { it.first == year }
        val choices = answer?.second
        if (answer == null) {
            Box(Modifier.fillMaxWidth().heightIn(min = 200.dp))
        } else if (choices == null) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp).testTag("$tag.months.failed"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.engine_failed), color = PPInk.Ink, textAlign = TextAlign.Center)
                TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("$tag.months.retry")) { Text(stringResource(R.string.try_again)) }
            }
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
                                .background(if (shown) accentTint else Color.Transparent)
                                .selectable(selected = shown, enabled = enabled, role = Role.Button) { onChoose(choice.firstKey) }
                                .semantics { contentDescription = choice.spoken }
                                .testTag("$tag.months.${choice.firstKey}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                // Read as the box's description ("September 2026"), as the day numbers.
                                choice.name,
                                fontSize = 17.sp,
                                fontWeight = if (shown) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (!enabled) PPInk.Ink3 else if (shown) accent else PPInk.Ink, // ink3-ok: only a month outside the range is Ink3 (disabled)
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                autoSize = IosLineLimitShrink(17.sp, minScale = TEXT_MIN_SCALE),
                                modifier = Modifier.spokenByItsRow(),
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
 * How far the picker's texts may shrink to fit (iOS `minimumScaleFactor`): half, which only twice the text size on a
 * 320 dp phone needs. Layout only, no rule.
 */
private const val TEXT_MIN_SCALE = 0.5f

/** Material's date picker dialog width, the most the dialogs' card takes. */
private val DIALOG_MAX_WIDTH = 360.dp

/** The room the dialogs' card leaves on each side of the phone, and above and below it. */
private val DIALOG_SIDE_ROOM = 16.dp
private val DIALOG_END_ROOM = 24.dp

/**
 * The dialogs' card size: [DIALOG_MAX_WIDTH], or the room offered less [DIALOG_SIDE_ROOM] each side when that is
 * narrower; at most the height offered less [DIALOG_END_ROOM] above and below. The card measures as exactly that size,
 * with no margin of its own, so the dialog's content is the card and nothing beside it. Layout only.
 */
private fun Modifier.dialogCardSize(): Modifier = layout { measurable, constraints ->
    val widest = DIALOG_MAX_WIDTH.roundToPx()
    val width = if (constraints.hasBoundedWidth) minOf(widest, constraints.maxWidth - 2 * DIALOG_SIDE_ROOM.roundToPx()) else widest
    val height = if (constraints.hasBoundedHeight) {
        (constraints.maxHeight - 2 * DIALOG_END_ROOM.roundToPx()).coerceAtLeast(0)
    } else {
        Constraints.Infinity
    }
    val card = measurable.measure(Constraints(minWidth = width.coerceAtLeast(0), maxWidth = width.coerceAtLeast(0), maxHeight = height))
    layout(card.width, card.height) { card.place(0, 0) }
}

/**
 * A calendar in a dialog with OK and Cancel (the claim form, Insurance & accreditations, personal site audits, sub
 * contractor documents and the weekly report / pay run dates). It replaces Material's `DatePickerDialog` + `DatePicker`
 * and keeps each caller's handling: a tap only marks the day; OK gives the marked day (`YYYY-MM-DD`) to [onPicked]
 * when there is one, else runs [onNoPick]; Cancel and a tap outside run [onDismiss]. [initialKey] is marked at first
 * (not a day: nothing marked, and the calendar opens on the organisation's current month). The dialog is
 * [OrganizationDayPickerCard] in [DayPickerDialogWindow].
 */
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
    DayPickerDialogWindow(onDismiss) {
        OrganizationDayPickerCard(
            markedKey = marked,
            onMark = { marked = it },
            okText = okText,
            cancelText = cancelText,
            onOk = { marked?.let(onPicked) ?: onNoPick() },
            onCancel = onDismiss,
            firstKey = firstKey,
            okTag = okTag,
            cancelTag = cancelTag,
            tag = tag,
        )
    }
}

/**
 * What [OrganizationDayPickerDialog] shows: the calendar with [markedKey] marked, and Cancel and OK under it, in
 * [DayPickerDialogCard]. Separate so the screen tests can lay it out at a small phone's width.
 */
@Composable
internal fun OrganizationDayPickerCard(
    markedKey: String?,
    onMark: (String) -> Unit,
    okText: String,
    cancelText: String,
    onOk: () -> Unit,
    onCancel: () -> Unit,
    firstKey: String? = null,
    okTag: String? = null,
    cancelTag: String? = null,
    tag: String = "dayPicker",
) {
    DayPickerDialogCard(
        paneTitle = stringResource(R.string.day_picker_pane),
        buttons = {
            TextButton(onClick = onCancel, modifier = cancelTag?.let { Modifier.testTag(it) } ?: Modifier) { Text(cancelText) }
            TextButton(onClick = onOk, modifier = okTag?.let { Modifier.testTag(it) } ?: Modifier) { Text(okText) }
        },
    ) {
        Spacer(Modifier.height(12.dp))
        OrganizationDayPicker(selectedKey = markedKey, onPick = onMark, firstKey = firstKey, tag = tag)
    }
}

/**
 * The window of the day picker dialogs, in place of Material's `DatePickerDialog`, whose card is always 360 dp wide
 * and so is cut off on a phone narrower than that. [content] is the card ([DayPickerDialogCard]) and nothing else, so
 * the dialog's content is exactly the card, as in Material's dialog: a tap anywhere outside it, and Back, run
 * [onDismiss].
 */
@Composable
internal fun DayPickerDialogWindow(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false), content = content)
}

/**
 * The day picker dialogs' card: Material's date picker dialog card (its colour, shape and elevation), Material's 360 dp
 * wide, or the phone's width less 16 dp either side when that is narrower (every phone under 392 dp), and at most the
 * phone's height less 24 dp above and below. The card's own size is its whole size ([dialogCardSize]: no margin
 * around it), so a tap beside it is outside the dialog's content. TalkBack announces it as a pane titled [paneTitle],
 * as Material's dialogs. [content] scrolls (large text on a small phone) and [buttons] stay under it, at the end,
 * wrapping when they don't fit on one line. Their words take a dialog's blue ([DialogColours]).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DayPickerDialogCard(
    paneTitle: String,
    buttons: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.dialogCardSize().semantics { this.paneTitle = paneTitle }.then(modifier),
        shape = DatePickerDefaults.shape,
        color = DatePickerDefaults.colors().containerColor,
        tonalElevation = DatePickerDefaults.TonalElevation,
    ) {
        DialogColours {
            Column {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)
                FlowRow(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) { buttons() }
            }
        }
    }
}
