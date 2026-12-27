package us.projectplanner.android.ui.booking

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Warning
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import us.projectplanner.android.R
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.PPSystem

/*
 * The sheets of a booking save (S4), built for the booking screens of slice S5 and hosted in tests now: "Check these
 * days" with orange double-booking rows (✕, Replace, ✓) and purple leave rows (✕, ✓), the "remove them" blocks, the
 * outcome alert and the "Booking Confirmed" sheet. Shape only: the rows, blocks, heading, Replace's words and what
 * the save came to are the rulebook's (`bookingSavePlan` through core/data `BookingSaver`). iOS:
 * BookingConflictRowsView.swift, MultiPersonBookingBlocksView.swift, BookingConfirmationView.swift, and the alert of
 * ScheduleOperativeView.swift.
 */

/** Which colour a "Check these days" row takes. */
enum class ConflictKind { DOUBLE_BOOKING, ANNUAL_LEAVE }

/**
 * One row of the plan, worded for the sheet (`BookingSavePlanRow` plus the screen's names and labels).
 *
 * @property id the plan's `requestId`.
 * @property dayLabel "Wed 9 Dec" (`timesheetChangeDayLabel`).
 * @property detail a double booking's `bookingClashRowText` detail, or a leave row's rulebook label and slot.
 * @property pending pending leave, shown softer until answered.
 * @property replaceOffered the plan offers Replace (`replaceOffered`).
 * @property decision the answer shown as chosen: the plan's own for the bookings there now (one of [BookingConflictDecision]);
 *   null: not answered.
 * @property clashBookingIds the bookings it overlaps, as the plan gave them: an answer is given for these ([BookingConflictAnswer]).
 */
data class ConflictRowUi(
    val id: String,
    val kind: ConflictKind,
    val personName: String,
    val dayLabel: String,
    val detail: String,
    val pending: Boolean = false,
    val replaceOffered: Boolean = false,
    val decision: String? = null,
    val clashBookingIds: List<String> = emptyList(),
)

/**
 * "Check these days" as shown. [canBook] the plan's `canBook`;
 * [replaceEnabled] `offlineAvailability('booking.replace')` allows it now; the words are the rulebook's
 * (`BOOKING_CONFLICTS_HEADING`, `BOOKING_REPLACE_LABEL` / `_HELP` / `_CHOSEN_TEXT`, and the orange legend
 * `BOOKING_ALREADY_BOOKED_LABEL`, 1.125.0).
 */
data class CheckDaysUi(
    val heading: String,
    val rows: List<ConflictRowUi>,
    val canBook: Boolean = false,
    val replaceEnabled: Boolean = true,
    val replaceLabel: String,
    val replaceHelp: String,
    val replaceChosenText: String,
    val bookedLegend: String,
)

/** One person to remove (`MultiPersonBookingBlock`), with [daysText] the screen's day labels of its `dayKeys`. */
data class BlockUi(val personKey: String, val name: String, val daysText: String, val message: String)

/** "Check these days" over the screen (iOS `BookingConflictSheet`, medium/large detents). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckDaysSheet(
    ui: CheckDaysUi,
    onDecide: (String, BookingConflictAnswer) -> Unit,
    onBook: () -> Unit,
    onCancel: () -> Unit,
) {
    if (LocalAppLockCovering.current) return
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = state,
        containerColor = LeaveTones.Canvas,
        modifier = Modifier.testTag("checkDays.sheet"),
    ) {
        CheckDaysContent(ui, onDecide, onBook, onCancel)
    }
}

/** The sheet's content, with no live data (tests): Cancel, the title and Book, the heading, the legend, the rows. */
@Composable
fun CheckDaysContent(
    ui: CheckDaysUi,
    onDecide: (String, BookingConflictAnswer) -> Unit,
    onBook: () -> Unit,
    onCancel: () -> Unit,
    /** The test tags' first word: `checkDays`, or `leaveGate` for Edit booking's question ([LeaveGateContent]). */
    tag: String = "checkDays",
) {
    // iOS `BookingConflictSheet` draws on `ProjectWorksRevampColors.canvas`, light and dark.
    Column(Modifier.fillMaxWidth().background(LeaveTones.Canvas).padding(bottom = 16.dp).testTag(tag)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("$tag.cancel")) { Text(stringResource(R.string.leave_gate_cancel)) }
            Text(
                stringResource(R.string.leave_gate_title),
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = onBook, enabled = ui.canBook, modifier = Modifier.testTag("$tag.book")) {
                Text(stringResource(R.string.leave_gate_book), fontWeight = FontWeight.SemiBold)
            }
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(ui.heading, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("$tag.heading"))
            ConflictLegend(ui.bookedLegend)
            ui.rows.forEach { row -> ConflictRow(row, ui, tag, onDecide) }
        }
    }
}

/**
 * The rows of "Check these days" inline, without the sheet (iOS `ScheduleOperativeMainConflictBlock` and
 * `SelectOperativesView`'s expanded row: the heading, the legend and the rows, on the screen itself).
 */
@Composable
fun InlineConflictRows(ui: CheckDaysUi, onDecide: (String, BookingConflictAnswer) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(ui.heading, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        ConflictLegend(ui.bookedLegend)
        ui.rows.forEach { row -> ConflictRow(row, ui, "checkDays", onDecide) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConflictLegend(bookedLegend: String) {
    val dark = PPAppearance.isDark
    // At the largest text on a small phone the second goes under the first, so neither word is split.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((color, title) in listOf(
            (if (dark) LeaveTones.OrangeDark else LeaveTones.OrangeLight) to bookedLegend,
            (if (dark) LeaveTones.PurpleDark else LeaveTones.PurpleLight) to stringResource(R.string.leave_gate_legend_leave),
        )) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(4.dp))
                Text(title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ConflictRow(row: ConflictRowUi, ui: CheckDaysUi, tagPrefix: String, onDecide: (String, BookingConflictAnswer) -> Unit) {
    val decision = row.decision
    // Given for the bookings this very row shows.
    fun decide(value: String) = onDecide(row.id, BookingConflictAnswer(value, row.clashBookingIds))
    val dark = PPAppearance.isDark
    val leave = row.kind == ConflictKind.ANNUAL_LEAVE
    val tone = when {
        leave -> if (dark) LeaveTones.PurpleDark else LeaveTones.PurpleLight
        else -> if (dark) LeaveTones.OrangeDark else LeaveTones.OrangeLight
    }
    val tint = when {
        leave -> if (dark) LeaveTones.PurpleTintDark else LeaveTones.PurpleTintLight
        else -> if (dark) LeaveTones.OrangeTintDark else LeaveTones.OrangeTintLight
    }
    // The orange as small words is 3.0:1 on its tint in light mode (iOS draws it so): the words take its text
    // variant (known issue #23); the dot, border and Replace keep the orange.
    val words = if (leave) tone else PPInk.textFor(tone)
    val dropped = decision == BookingConflictDecision.DROP
    val fade = if (leave && row.pending && decision == null) LeaveTones.PENDING_ALPHA else 1f
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(12.dp)
    val detail = when (decision) {
        BookingConflictDecision.CONFIRM -> stringResource(R.string.leave_gate_confirmed, row.detail)
        BookingConflictDecision.DROP -> stringResource(R.string.leave_gate_dropped, row.detail)
        BookingConflictDecision.REPLACE -> stringResource(R.string.booking_save_detail_join, row.detail, ui.replaceChosenText)
        else -> row.detail
    }
    val tag = "$tagPrefix.row.${row.id}"
    val title = stringResource(R.string.leave_gate_row_title, row.personName, row.dayLabel)
    // Words are split only at spaces (a range like "08:00–12:00" stays whole): the buttons go under the words when
    // the room beside them is narrower than the widest word. Look only.
    val measurer = rememberTextMeasurer()
    val widestWord = remember(title, detail, measurer) {
        val titleStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        val detailStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
        val widths = title.split(' ').filter { it.isNotEmpty() }.map { measurer.measure(it, titleStyle, softWrap = false).size.width } +
            detail.split(' ').filter { it.isNotEmpty() }.map { measurer.measure(it, detailStyle, softWrap = false).size.width }
        widths.maxOrNull() ?: 0
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background((if (dropped) MaterialTheme.colorScheme.surface else tint).let { it.copy(alpha = it.alpha * fade) })
            .border(1.dp, (if (decision == null) tone else MaterialTheme.colorScheme.outlineVariant).let { it.copy(alpha = it.alpha * fade) }, shape)
            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp)
            .testTag(tag),
        // iOS `HStack(alignment: .top)`: the dot (5 down), the first line and the buttons start at the top of the row. The
        // card's 12 of padding is 4 here plus the 8 around the words and inside each 48 dp touch target.
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 13.dp).size(9.dp).alpha(fade).clip(CircleShape).background(tone))
        Spacer(Modifier.width(10.dp))
        TextThenControls(Modifier.weight(1f), centred = false, widestWord = widestWord, text = {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (dropped) muted else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (dropped) TextDecoration.LineThrough else null,
                modifier = Modifier.testTag("$tag.title"),
            )
            Text(
                detail,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (dropped) muted else words,
                modifier = Modifier.testTag("$tag.detail"),
            )
        }
        }) {
        Row(Modifier.alpha(fade), verticalAlignment = Alignment.CenterVertically) {
            ChoiceCircle(
                selected = dropped,
                color = MaterialTheme.colorScheme.error,
                label = stringResource(R.string.leave_gate_drop_a11y, row.dayLabel, row.personName),
                tag = "$tag.drop",
                confirm = false,
            ) { decide(BookingConflictDecision.DROP) }
            if (!leave && row.replaceOffered) {
                ReplaceCapsule(
                    selected = decision == BookingConflictDecision.REPLACE,
                    enabled = ui.replaceEnabled,
                    color = tone,
                    text = ui.replaceLabel,
                    label = stringResource(R.string.booking_save_replace_a11y, ui.replaceHelp, row.dayLabel, row.personName),
                    tag = "$tag.replace",
                ) { decide(BookingConflictDecision.REPLACE) }
            }
            ChoiceCircle(
                selected = decision == BookingConflictDecision.CONFIRM,
                color = LeaveTones.ConfirmBlue,
                label = stringResource(R.string.leave_gate_confirm_a11y, row.dayLabel, row.personName),
                tag = "$tag.confirm",
                confirm = true,
            ) { decide(BookingConflictDecision.CONFIRM) }
        }
        }
    }
}

/**
 * The words, then the buttons beside them (iOS `HStack`: the words take what the buttons leave). When the room left
 * is narrower than the words' longest word (large text on a small phone), the buttons go under the words instead,
 * aligned to the end, so a word is never split (as Book time off's day chips). Look only, no rule.
 */
@Composable
internal fun TextThenControls(
    modifier: Modifier = Modifier,
    centred: Boolean = true,
    /**
     * The widest whole word of the words, in px, when the text's own narrowest width can split one (a time range
     * such as "08:00–12:00" breaks after its colon or dash). 0: the text's narrowest width is used alone.
     */
    widestWord: Int = 0,
    /** The most of the width the buttons take beside the words (words among them then wrap); under the words they have it all. */
    controlsShare: Float = 1f,
    text: @Composable () -> Unit,
    controls: @Composable () -> Unit,
) {
    Layout(contents = listOf(text, controls), modifier = modifier) { (textMeasurables, controlMeasurables), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val width = constraints.maxWidth
        val words = textMeasurables.first()
        val needed = maxOf(words.minIntrinsicWidth(Constraints.Infinity), widestWord)
        val controlsPart = controlMeasurables.first()
        val most = (width * controlsShare).toInt()
        val held = controlsShare < 1f && needed <= width - minOf(controlsPart.maxIntrinsicWidth(Constraints.Infinity), most)
        val buttons = controlsPart.measure(if (held) loose.copy(maxWidth = most) else loose)
        val room = width - buttons.width
        val besideFits = room > 0 && needed <= room
        if (besideFits) {
            val placedWords = words.measure(Constraints(minWidth = room, maxWidth = room))
            val height = maxOf(placedWords.height, buttons.height).coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(width, height) {
                placedWords.placeRelative(0, if (centred) (height - placedWords.height) / 2 else 0)
                buttons.placeRelative(room, if (centred) (height - buttons.height) / 2 else 0)
            }
        } else {
            val placedWords = words.measure(Constraints(minWidth = width, maxWidth = width))
            val height = (placedWords.height + buttons.height).coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(width, height) {
                placedWords.placeRelative(0, 0)
                buttons.placeRelative(width - buttons.width, placedWords.height)
            }
        }
    }
}

/** Replace: a capsule 32 dp high (12 sp bold, 10 dp sides) inside a 48 dp touch target; 0.45 when not allowed now. */
@Composable
private fun ReplaceCapsule(selected: Boolean, enabled: Boolean, color: Color, text: String, label: String, tag: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .testTag(tag),
    ) {
        Box(
            Modifier
                .heightIn(min = 32.dp)
                .clip(CircleShape)
                .background(if (selected) color else MaterialTheme.colorScheme.surface)
                .border(1.dp, color, CircleShape)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                // White on the orange fill is under 4.5:1: the fill's words are the dark ink (as the amber fills').
                color = if (selected) PPInk.OnAmberFill else PPInk.textFor(color),
                modifier = Modifier.spokenByItsRow(),
            )
        }
    }
}

/** ✕ or ✓: a 32 dp circle inside a 48 dp touch target. */
@Composable
private fun ChoiceCircle(selected: Boolean, color: Color, label: String, tag: String, confirm: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .testTag(tag),
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(if (selected) color else MaterialTheme.colorScheme.surface)
                .border(1.dp, color, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (confirm) Icons.Rounded.Check else Icons.Rounded.Close,
                contentDescription = null,
                tint = if (selected) Color.White else color,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * The people to remove before a booking for more than one person saves (iOS `MultiPersonBookingBlocksView`): a red
 * card, each person with a warning sign, "name · days", the rulebook's message and its Remove. [blocks] null: the
 * rulebook did not answer: the standard "Couldn't load the rules — try again" (AGENTS rule 3; iOS words its own, owner question).
 */
@Composable
fun MultiPersonBlocks(blocks: List<BlockUi>?, removeLabel: String, onRemove: (String) -> Unit, modifier: Modifier = Modifier) {
    val dark = PPAppearance.isDark
    // iOS draws the words in #A32E2E in both modes; in dark mode that is under 4.5:1, so they take the red text there.
    val words = if (dark) PPInk.RedText else Color(0xFFA32E2E)
    if (blocks == null) {
        Text(
            stringResource(R.string.engine_failed),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = PPInk.RedText,
            modifier = modifier.testTag("multiPersonBlocks.unavailable"),
        )
        return
    }
    if (blocks.isEmpty()) return
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            // iOS `Color.red.opacity(0.08)` over the sheet's page (canvas), so the card stays dark in dark mode.
            .background(LeaveTones.Canvas)
            .background(PPSystem.Red.copy(alpha = 0.08f))
            .padding(12.dp)
            .testTag("multiPersonBlocks"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (block in blocks) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPSystem.Red, modifier = Modifier.size(18.dp))
                // iOS `HStack(alignment: .top)`.
                TextThenControls(Modifier.weight(1f), centred = false, text = {
                Column(Modifier.padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        stringResource(R.string.booking_save_block_title, block.name, block.daysText),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = words,
                        modifier = Modifier.testTag("multiPersonBlocks.${block.personKey}.title"),
                    )
                    Text(block.message, fontSize = 12.sp, color = words, modifier = Modifier.testTag("multiPersonBlocks.${block.personKey}.message"))
                }
                }) {
                // iOS `.buttonStyle(.bordered).tint(.red)`: a pale red fill with no outline. Its words are the card's red
                // (4.5:1 or more on the fill in both modes; iOS's bright red is under 4.5:1).
                FilledTonalButton(
                    onClick = { onRemove(block.personKey) },
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = PPSystem.Red.copy(alpha = 0.12f), contentColor = words),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("multiPersonBlocks.${block.personKey}.remove"),
                ) { Text(removeLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

/**
 * "Booking Confirmed" (iOS `BookingConfirmationView`): the green tick springs in, the title and message (the rulebook's
 * `bookingSaveOutcome`, 1.125.0: `BOOKING_CONFIRMED_TITLE` / `BOOKING_CONFIRMED_MESSAGE`) and Done; it
 * closes by itself after 1.2 s, and cannot be swiped away. [onClose] runs once, from Done or the timer; the screen
 * then closes (iOS `onDismiss: dismiss()`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookingConfirmationSheet(title: String, message: String, onClose: () -> Unit) {
    if (LocalAppLockCovering.current) return
    var closed by remember { mutableStateOf(false) }
    val close = { if (!closed) { closed = true; onClose() } }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { false })
    ModalBottomSheet(
        onDismissRequest = {},
        sheetState = state,
        containerColor = MaterialTheme.colorScheme.surface,
        // iOS shows no grabber on a sheet with one detent that cannot be swiped away.
        dragHandle = null,
        modifier = Modifier.testTag("bookingConfirmation.sheet"),
    ) {
        BookingConfirmationContent(title, message, onDone = close)
    }
    LaunchedEffect(Unit) {
        delay(CONFIRMATION_AUTO_CLOSE_MILLIS)
        close()
    }
}

/** iOS auto-closes the confirmation after 1.2 s (`BookingConfirmationView.onAppear`). */
const val CONFIRMATION_AUTO_CLOSE_MILLIS = 1_200L

/** The confirmation's content (tests). */
@Composable
fun BookingConfirmationContent(title: String, message: String, onDone: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val spring = spring<Float>(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
    val scale by animateFloatAsState(if (shown) 1f else 0.65f, spring, label = "tick")
    val alpha by animateFloatAsState(if (shown) 1f else 0.4f, spring, label = "tickAlpha")
    Column(
        // iOS sheet background (`systemBackground`, elevated: white light, #1C1C1E dark).
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            // Done is the only way out of this sheet: it can be reached on a phone on its side at the largest text too.
            .verticalScroll(rememberScrollState())
            .padding(top = 12.dp, bottom = 24.dp)
            .testTag("bookingConfirmation"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(
            Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = PPSystem.Green,
            modifier = Modifier.size(82.dp).scale(scale).alpha(alpha),
        )
        Text(
            title,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("bookingConfirmation.title"),
        )
        Text(
            message,
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 20.dp).testTag("bookingConfirmation.message"),
        )
        Button(
            onClick = onDone,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PPSystem.BlueFill, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 48.dp).testTag("bookingConfirmation.done"),
        ) { Text(stringResource(R.string.booking_save_done), fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
    }
}

/** The alert's title and message for an outcome other than Confirmed (iOS `ScheduleBookingSaveAlert`). */
data class SaveOutcomeWords(val title: String, val message: String?)

/**
 * The alert's words: the rulebook's `bookingSaveOutcome` title and message for a save that ran (1.125.0, P187), "Couldn't
 * load the rules — try again" where the rulebook did not answer (an online-only save is a refused one, in its words).
 * Null: no alert (not ready; the plan's rows show again).
 */
@Composable
fun saveOutcomeWords(outcome: BookingSaveOutcome): SaveOutcomeWords? {
    val noRules = stringResource(R.string.engine_failed)
    return when (outcome) {
        is BookingSaveOutcome.Finished -> SaveOutcomeWords(outcome.text.title, if (outcome.rulesUnavailable) noRules else outcome.text.message)
        BookingSaveOutcome.RulesUnavailable, BookingSaveOutcome.Unworded -> SaveOutcomeWords(noRules, null)
        is BookingSaveOutcome.NotReady -> null
    }
}

/**
 * The outcome alert (iOS `.alert(item: $saveOutcomeAlert)`): title, message and OK. [onOk] gets whether the screen
 * closes ([BookingSaveOutcome.closesScreen]).
 */
@Composable
fun BookingSaveOutcomeAlert(outcome: BookingSaveOutcome, onOk: (closesScreen: Boolean) -> Unit) {
    if (LocalAppLockCovering.current) return
    val words = saveOutcomeWords(outcome) ?: return
    AlertDialog(
        onDismissRequest = { onOk(outcome.closesScreen) },
        title = { Text(words.title, modifier = Modifier.testTag("bookingSaveAlert.title")) },
        text = words.message?.let { message -> { Text(message, modifier = Modifier.testTag("bookingSaveAlert.message")) } },
        confirmButton = {
            TextButton(onClick = { onOk(outcome.closesScreen) }, modifier = Modifier.testTag("bookingSaveAlert.ok")) {
                Text(stringResource(R.string.ok))
            }
        },
        modifier = Modifier.testTag("bookingSaveAlert"),
    )
}
