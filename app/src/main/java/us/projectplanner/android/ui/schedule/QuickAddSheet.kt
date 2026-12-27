package us.projectplanner.android.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.CheckDaysUi
import us.projectplanner.android.ui.booking.HoursBreakdownCard
import us.projectplanner.android.ui.booking.InlineConflictRows
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.schedulewizard.conflictRowUi
import us.projectplanner.android.ui.theme.PPSystem

/*
 * Quick Add (slice S6): iOS ScheduleQuickAddSheet.swift, the sheet an empty tile of a job's week grid opens. Look only:
 * every word that comes from data is [QuickAddController]'s, from the rulebook. iOS sizes written `.system(size:)` do
 * not grow with the phone's text size, so those texts sit in [IosFixed]; iOS text styles (.footnote, .caption,
 * .subheadline, .body, .title3) grow.
 */

/** Text at iOS fixed point sizes: the phone's text size does not change it (iOS `.font(.system(size:))`). */
@Composable
private fun IosFixed(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f), content = content)
}

/** What the sheet's controls do (tests pass their own). */
data class QuickAddActions(
    val onSelect: (String) -> Unit = {},
    val onStart: (Int) -> Unit = {},
    val onEnd: (Int) -> Unit = {},
    val onNotes: (String) -> Unit = {},
    val onDecide: (String, BookingConflictAnswer) -> Unit = { _, _ -> },
    val onSave: () -> Unit = {},
    val onCancel: () -> Unit = {},
)

/** The sheet over the grid (iOS `.sheet(item: $quickAddRequest)`); a swipe down is Cancel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(controller: QuickAddController) {
    if (LocalAppLockCovering.current) return
    val ui by controller.ui.collectAsStateWithLifecycle()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = controller::cancel,
        sheetState = state,
        containerColor = PPSystem.GroupedBackground,
        dragHandle = null,
        modifier = Modifier.testTag("scheduleQuickAdd.sheet"),
    ) {
        QuickAddContent(
            ui,
            QuickAddActions(
                onSelect = controller::select,
                onStart = controller::pickStart,
                onEnd = controller::pickEnd,
                onNotes = controller::notes,
                onDecide = controller::decide,
                onSave = controller::save,
                onCancel = controller::cancel,
            ),
        )
    }
}

/** The sheet's content for one state (tests host it): the navy bar, then the page. */
@Composable
fun QuickAddContent(ui: QuickAddUi, actions: QuickAddActions) {
    Column(Modifier.fillMaxWidth().testTag("scheduleQuickAdd")) {
        // iOS `.navigationTitle("Quick Add")` inline on the navy bar, white "Cancel" on the leading side.
        Box(Modifier.fillMaxWidth().background(PPColor.Navy).heightIn(min = 52.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            TextButton(onClick = actions.onCancel, modifier = Modifier.align(Alignment.CenterStart).testTag("scheduleQuickAdd.cancel")) {
                Text(stringResource(R.string.quick_add_cancel), color = Color.White, maxLines = 1)
            }
            Text(
                stringResource(R.string.quick_add_title),
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 96.dp).semantics { heading() }.testTag("scheduleQuickAdd.title"),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(PPSystem.GroupedBackground)
                .verticalScroll(rememberScrollState())
                .padding(18.dp)
                .testTag("scheduleQuickAdd.page"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (ui) {
                QuickAddUi.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.testTag("scheduleQuickAdd.loading"))
                }
                QuickAddUi.RulesUnavailable -> RulesUnavailableRow("scheduleQuickAdd", modifier = Modifier)
                // iOS `commitQuickAdd`: "This person cannot be booked from here."
                QuickAddUi.NotBookable -> Text(
                    stringResource(R.string.quick_add_not_bookable),
                    color = RevampColors.Ink,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("scheduleQuickAdd.notBookable"),
                )
                is QuickAddUi.Ready -> ReadyPage(ui, actions)
            }
        }
    }
}

@Composable
private fun ReadyPage(ui: QuickAddUi.Ready, actions: QuickAddActions) {
    IosFixed {
        Text(ui.dateText, fontSize = 12.sp, color = RevampColors.Muted, modifier = Modifier.testTag("scheduleQuickAdd.date"))
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.quick_add_slot))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in listOf(ui.firstRow, ui.secondRow)) if (row.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { chip -> SlotChip(chip, chip.word == ui.selected, Modifier.weight(1f), actions.onSelect) }
                }
            }
        }
        ui.weekendNotes.forEach { note ->
            IosFixed {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag("booking.weekendNote")) {
                    Icon(Icons.Rounded.EventRepeat, contentDescription = null, tint = RevampColors.Muted, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(note, fontSize = 11.sp, color = RevampColors.Muted)
                }
            }
        }
    }
    if (ui.custom) {
        // iOS `customClocks`: Start and End menus side by side.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeMenu(stringResource(R.string.quick_add_start), "start", ui.start, ui.times, Modifier.weight(1f), actions.onStart)
            TimeMenu(stringResource(R.string.quick_add_end), "end", ui.end, ui.times, Modifier.weight(1f), actions.onEnd)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel(stringResource(R.string.quick_add_hours_breakdown))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(RevampColors.Surface)
                .border(0.5.dp, RevampColors.Border, RoundedCornerShape(12.dp))
                .padding(12.dp)
                .testTag("scheduleQuickAdd.breakdown"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ui.breakdown?.let { HoursBreakdownCard(it) }
            // `personDayHours`: Existing booked (muted), New booking (green), Total booked (ink), then the shortfall.
            ui.lines.forEach { line ->
                val colour = when (line.key) {
                    "existing" -> RevampColors.Muted
                    "new" -> RevampColors.ActiveGreen
                    else -> RevampColors.Ink
                }
                BreakdownLine(line.label, line.value, colour, "scheduleQuickAdd.line.${line.key}")
            }
            ui.shortfall?.let { (label, value) -> BreakdownLine(label, value, RevampColors.UpcomingAmber, "booking.shortfall") }
        }
    }
    if (ui.showNotes) {
        // The words being typed live here: the sheet is worked out again after each letter and answers a moment later, and
        // must not take a letter back.
        var typed by remember { mutableStateOf(ui.notes) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel(stringResource(R.string.quick_add_notes))
            OutlinedTextField(
                value = typed,
                onValueChange = {
                    typed = it
                    actions.onNotes(it)
                },
                // A sentence starts with a capital, as on the iPhone's keyboard.
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                placeholder = { Text(stringResource(R.string.quick_add_notes_placeholder)) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = RevampColors.Surface,
                    unfocusedContainerColor = RevampColors.Surface,
                    unfocusedBorderColor = RevampColors.Border,
                ),
                modifier = Modifier.fillMaxWidth().spokenField(stringResource(R.string.quick_add_notes), typed).testTag("scheduleQuickAdd.notes"),
            )
        }
    }
    ui.check?.let { check ->
        InlineConflictRows(
            CheckDaysUi(
                heading = check.heading,
                rows = check.rows.map { conflictRowUi(it) },
                canBook = ui.canSave,
                replaceEnabled = check.replaceEnabled,
                replaceLabel = check.replaceLabel,
                replaceHelp = check.replaceHelp,
                replaceChosenText = check.replaceChosenText,
                bookedLegend = check.bookedLegend,
            ),
            actions.onDecide,
            Modifier.testTag("scheduleQuickAdd.conflicts"),
        )
    }
    // Save is off until the rulebook answers, so its words have the Try again a refused save has in Save itself.
    if (ui.planUnavailable && ui.message == QuickAddMessage.RulesUnavailable) {
        RulesUnavailableRow("scheduleQuickAdd", modifier = Modifier, color = RevampColors.RequiredPillFg, wordsTag = "scheduleQuickAdd.message")
    } else ui.message?.let { message ->
        IosFixed {
            Text(
                when (message) {
                    is QuickAddMessage.Text -> message.text
                    QuickAddMessage.RulesUnavailable -> stringResource(R.string.engine_failed)
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = RevampColors.RequiredPillFg,
                modifier = Modifier.spokenWhenItAppears().testTag("scheduleQuickAdd.message"),
            )
        }
    }
    SaveButton(ui, actions.onSave)
}

/** iOS `breakdownLine`: title and value at 12 medium, in the line's colour. */
@Composable
private fun BreakdownLine(title: String, value: String, colour: Color, tag: String) {
    IosFixed {
        Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colour, modifier = Modifier.weight(1f))
            Text(value, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colour)
        }
    }
}

/** iOS `timeMenu`: the caption (9 medium, muted) over the time (15 medium) in a bordered box; a tap opens the menu. */
@Composable
private fun TimeMenu(title: String, id: String, value: QuickAddTime?, times: List<QuickAddTime>, modifier: Modifier, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        IosFixed { Text(title.uppercase(), fontSize = 9.sp, fontWeight = FontWeight.Medium, color = RevampColors.Muted) }
        Box {
            val shown = value?.label ?: stringResource(R.string.quick_add_choose_time)
            IosFixed {
                Text(
                    shown,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = RevampColors.Ink,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(RevampColors.Surface)
                        .border(0.5.dp, RevampColors.Border, shape)
                        .clickable(role = Role.Button) { open = true }
                        .semantics { contentDescription = "$title, $shown" }
                        .heightIn(min = 48.dp)
                        .padding(10.dp)
                        .testTag("scheduleQuickAdd.$id"),
                )
            }
            // The list opens at the time chosen now, not at 00:00 every time (as the Working hours' lists, `HoursPickBox`): a
            // menu row is 48 high. A new state each time it opens.
            val chosen = times.indexOfLast { it.minutes <= (value?.minutes ?: 0) }.coerceAtLeast(0)
            val top = with(LocalDensity.current) { (chosen * 48).dp.roundToPx() }
            key(open) {
                DropdownMenu(
                    expanded = open, onDismissRequest = { open = false }, scrollState = rememberScrollState(top),
                    modifier = Modifier.heightIn(max = 320.dp).testTag("scheduleQuickAdd.$id.menu"),
                ) {
                    times.forEach { time ->
                        DropdownMenuItem(
                            text = { Text(time.label, fontWeight = if (time.minutes == value?.minutes) FontWeight.Bold else FontWeight.Normal) },
                            onClick = { open = false; onPick(time.minutes) },
                            modifier = Modifier.testTag("scheduleQuickAdd.$id.${time.minutes}"),
                        )
                    }
                }
            }
        }
    }
}

/** iOS `sectionLabel`: upper case, .footnote semibold, secondary, tracking 0.8. */
@Composable
private fun SectionLabel(title: String) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
        color = PPInk.Ink2,
        letterSpacing = 0.8.sp,
        modifier = Modifier.semantics { heading() },
    )
}

/** iOS `slotChip`: title 13 semibold, range 11 medium ("Set times" for Custom), blue when picked; faded when off. */
@Composable
private fun SlotChip(chip: QuickAddChip, selected: Boolean, modifier: Modifier, onSelect: (String) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val ink = if (selected) RevampColors.Blue else RevampColors.Ink
    val title = stringResource(
        when (chip.kind) {
            QuickAddController.FULL_DAY -> R.string.quick_add_full_day
            QuickAddController.AM -> R.string.quick_add_am
            QuickAddController.PM -> R.string.quick_add_pm
            else -> R.string.quick_add_custom
        },
    )
    val range = chip.range?.let { (start, end) -> stringResource(R.string.quick_add_range, start, end) } ?: stringResource(R.string.quick_add_set_times)
    val id = when (chip.kind) {
        QuickAddController.FULL_DAY -> "fullDay"
        QuickAddController.AM -> "am"
        QuickAddController.PM -> "pm"
        else -> "custom"
    }
    IosFixed {
        Column(
            modifier
                .alpha(if (chip.enabled) 1f else 0.45f)
                .clip(shape)
                .background(if (selected) RevampColors.BlueTint else RevampColors.Surface)
                .border(if (selected) 1.5.dp else 0.5.dp, if (selected) RevampColors.Blue else RevampColors.Border, shape)
                .semantics { this.selected = selected }
                .clickable(enabled = chip.enabled, role = Role.Button) { onSelect(chip.word) }
                .heightIn(min = 48.dp)
                .padding(vertical = 10.dp)
                .testTag("scheduleQuickAdd.$id"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
            Text(range, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = ink, textAlign = TextAlign.Center)
        }
    }
}

/**
 * iOS's Save (15 semibold, white on the blue fill, grey when off; "Saving…" while busy). While the day's bookings are
 * still coming it is off and says so, as Schedule booking's Confirm.
 */
@Composable
private fun SaveButton(ui: QuickAddUi.Ready, onSave: () -> Unit) {
    IosFixed {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (ui.canSave) RevampColors.BlueFill else RevampColors.DisabledFill)
                .heightIn(min = 48.dp)
                .clickable(enabled = ui.canSave, role = Role.Button, onClick = onSave)
                .padding(vertical = 12.dp)
                .testTag("scheduleQuickAdd.save"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(
                    when {
                        ui.saving -> R.string.quick_add_saving
                        ui.loadingBookings -> R.string.schedule_booking_blocked_loading
                        else -> R.string.quick_add_save
                    },
                ),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
        }
    }
}
