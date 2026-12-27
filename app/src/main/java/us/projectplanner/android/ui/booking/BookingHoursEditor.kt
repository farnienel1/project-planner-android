package us.projectplanner.android.ui.booking

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.key
import androidx.compose.ui.layout.layout
import us.projectplanner.android.ui.booklabour.TilesOrStack
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FreeBreakfast
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSegmentedPillsSelected
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.BelowStatusBarNavy
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.widestWord
import us.projectplanner.android.ui.pay.TotalsRow
import us.projectplanner.android.ui.components.EqualOrStacked
import us.projectplanner.android.ui.components.GlanceHeadline
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.components.ppNavyHeader
import us.projectplanner.android.ui.components.roomForWords

/** What the editor's controls do (tests pass only the ones they press). */
data class BookingEditorActions(
    val onCancel: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onSlot: (String) -> Unit = {},
    val onPerson: (String) -> Unit = {},
    val onToggleField: (TimeField) -> Unit = {},
    val onStart: (Int) -> Unit = {},
    val onEnd: (Int) -> Unit = {},
    val onBreak: (Boolean) -> Unit = {},
    val onRate: (Double?) -> Unit = {},
    val onMoreRates: () -> Unit = {},
    val onRateSheetPick: (Double?) -> Unit = {},
    val onRateSheetUse: () -> Unit = {},
    val onRateSheetClose: () -> Unit = {},
    val onKeepBooking: () -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    val onKeepBreak: () -> Unit = {},
    val onPayFullDay: () -> Unit = {},
    val onGoBack: () -> Unit = {},
    val onCloseRefusal: () -> Unit = {},
    val onCloseNotSaved: () -> Unit = {},
    val onJob: (SiteAuditJob) -> Unit = {},
)

/** Edit booking over the screen that opened it (iOS presents `OperativeCustomHoursSheet` as a full sheet). */
@Composable
fun BookingHoursEditor(controller: BookingEditorController) {
    val ui by controller.ui.collectAsStateWithLifecycle()
    BackHandler(onBack = controller::cancel)
    BookingHoursEditorContent(
        ui,
        BookingEditorActions(
            onCancel = controller::cancel,
            onDelete = controller::requestDelete,
            onSave = { controller.save() },
            onSlot = controller::selectSlot,
            onPerson = controller::togglePerson,
            onToggleField = controller::toggleField,
            onStart = controller::setStart,
            onEnd = controller::setEnd,
            onBreak = controller::setBreak,
            onRate = controller::pickRate,
            onMoreRates = controller::openRateSheet,
            onRateSheetPick = controller::pickInRateSheet,
            onRateSheetUse = controller::useRateSheetPick,
            onRateSheetClose = controller::closeRateSheet,
            onKeepBooking = controller::keepBooking,
            onConfirmDelete = controller::confirmDelete,
            onKeepBreak = controller::keepBreak,
            onPayFullDay = controller::payFullDay,
            onGoBack = controller::goBack,
            onCloseNotSaved = controller::closeNotSaved,
            onJob = controller::pickJob,
        ),
        booking = controller.target.booking.run { "$collection/$id" },
    )
}

/**
 * The editor for one state, with no live data (tests and previews). [booking]: which one it is. That its list of jobs was open is
 * kept under it: the next booking opens on its hours after Android ended the app (known issue #1544).
 */
@Composable
fun BookingHoursEditorContent(ui: BookingEditorUi, actions: BookingEditorActions, booking: String = ""): Unit = key(booking) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val job = ui.job.takeIf { picking }
    PageUnderSheet(covered = job != null) { EditorPage(ui, actions) { picking = true } }
    job?.let { row ->
        BookingJobPicker(row.jobs, onClose = { picking = false }) {
            actions.onJob(it)
            picking = false
        }
    }
}

@Composable
private fun EditorPage(ui: BookingEditorUi, actions: BookingEditorActions, onChangeJob: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            // Over Daily Overview: every touch lands here, so nothing underneath changes while editing (a sibling under
            // a hit gets no share of it). Not consumed: a consumed move cancels the tap of every button inside the
            // editor (Compose's tap detector checks it), so a tap with any movement did nothing.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent()
                }
            }
            .background(MaterialTheme.colorScheme.background)
            .testTag("bookingEditor"),
    ) {
        Column(Modifier.fillMaxSize()) {
            val sheet = @Composable {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    NavyHeader(ui, actions)
                    SheetContent(ui, actions, onChangeJob)
                }
            }
            val onSite = ui.onSite.takeIf { !ui.rulesUnavailable && !ui.loading }
            if (onSite != null) {
                // iOS `SubcontractorBookingEditSheet`: the firm's people above the sheet, in sight while the hours scroll.
                DarkStatusBarIconsWhile(true)
                OnSiteSection(onSite, actions)
                HorizontalDivider(color = PPInk.Line)
                Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.statusBars)) { sheet() }
            } else {
                // iOS `.ppNavyNavigationBar()` (BookingHoursEditSheet.swift:978).
                BelowStatusBarNavy(Modifier.weight(1f)) { sheet() }
            }
            if (!ui.rulesUnavailable && !ui.loading) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Over Save, not at the end of the hours as on the iPhone: the reason is in sight wherever they are scrolled to.
                        ui.error?.let { error ->
                            Row(verticalAlignment = Alignment.Top, modifier = Modifier.roomForWords().testTag("bookingEditor.error")) {
                                Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(error.text(), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears())
                            }
                        }
                        ui.review?.let { Text(it.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("bookingEditor.review.note")) }
                        Button(
                            onClick = actions.onSave,
                            enabled = ui.review?.saving != true && !ui.saving,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("bookingEditor.save"),
                            shape = RoundedCornerShape(15.dp), // iOS `PPBottomActionBar`
                        ) {
                            if (ui.saving) {
                                CircularProgressIndicator(Modifier.size(20.dp).testTag("bookingEditor.saving"), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(ui.saveLabel ?: stringResource(if (ui.review != null) R.string.booking_review_save else R.string.booking_edit_save), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
    if (ui.confirmDelete) {
        AlertDialog(
            onDismissRequest = actions.onKeepBooking,
            title = { Text(stringResource(R.string.booking_delete_title)) },
            text = { Text(stringResource(R.string.booking_delete_message)) },
            confirmButton = {
                TextButton(onClick = actions.onConfirmDelete, modifier = Modifier.testTag("bookingEditor.deleteConfirm")) {
                    Text(stringResource(R.string.booking_delete_confirm), color = PPInk.RedText)
                }
            },
            dismissButton = {
                TextButton(onClick = actions.onKeepBooking, modifier = Modifier.testTag("bookingEditor.keepBooking")) {
                    Text(stringResource(R.string.booking_delete_keep))
                }
            },
        )
    }
    ui.review?.refusal?.let { refusal ->
        AlertDialog(
            onDismissRequest = actions.onCloseRefusal,
            title = { Text(stringResource(R.string.booking_review_refused)) },
            text = { Text(refusal, modifier = Modifier.testTag("bookingEditor.review.refusal")) },
            confirmButton = {
                TextButton(onClick = actions.onCloseRefusal, modifier = Modifier.testTag("bookingEditor.review.refusal.ok")) { Text(stringResource(R.string.booking_review_ok)) }
            },
        )
    }
    // Waits while the app lock is over the app, as the pages' own alerts (`BookingEditNotice`).
    ui.notSaved?.takeIf { !LocalAppLockCovering.current }?.let { why ->
        AlertDialog(
            onDismissRequest = actions.onCloseNotSaved,
            title = { Text(stringResource(R.string.booking_not_saved_title)) },
            text = { Text(bookingEditMessageText(why), modifier = Modifier.testTag("bookingEditor.notSaved")) },
            confirmButton = {
                TextButton(onClick = actions.onCloseNotSaved, modifier = Modifier.testTag("bookingEditor.notSaved.ok")) { Text(stringResource(R.string.ok)) }
            },
        )
    }
    ui.rateSheet?.let { RateSheetHost(it, actions) }
    ui.breakWarning?.let { BreakWarningHost(ui, it, actions) }
}

@Composable
private fun EditorMessage.text(): String = when (this) {
    EditorMessage.RulesUnavailable -> stringResource(R.string.engine_failed)
    is EditorMessage.Text -> text
    is EditorMessage.NotDeleted -> why ?: stringResource(R.string.booking_not_deleted_fallback)
}

// MARK: - Navy header

@Composable
private fun NavyHeader(ui: BookingEditorUi, actions: BookingEditorActions) {
    Column(
        Modifier
            .fillMaxWidth()
            .ppNavyHeader()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NavyPill(stringResource(R.string.booking_edit_cancel), "bookingEditor.cancel", actions.onCancel)
            Text(
                stringResource(
                    when {
                        ui.review != null -> R.string.booking_review_title
                        ui.create != null && ui.create.personName == null -> R.string.booking_create_hours_title
                        else -> R.string.booking_edit_title
                    },
                ),
                modifier = Modifier.weight(1f).testTag("bookingEditor.title"),
                textAlign = TextAlign.Center,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
            )
            when {
                // No rules: only the message and Cancel (no trash, no Save).
                ui.rulesUnavailable || ui.loading -> Spacer(Modifier.width(48.dp))
                ui.canDelete -> IconButton(
                    onClick = actions.onDelete,
                    // Offline and online only: greyed out, with the rulebook's message in the sheet (iOS 50 %).
                    enabled = ui.deleteDisabledReason == null && !ui.saving,
                    modifier = Modifier
                        .size(48.dp)
                        .alpha(if (ui.deleteDisabledReason == null) 1f else 0.5f)
                        .clip(CircleShape)
                        .background(PPColor.OnNavyFill)
                        .testTag("bookingEditor.delete"),
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.booking_edit_delete_a11y), tint = Color(0xFFFF6B70))
                }
                ui.review != null -> NavyPill(stringResource(R.string.booking_review_save), "bookingEditor.saveTop", actions.onSave)
                else -> NavyPill(stringResource(R.string.booking_edit_save), "bookingEditor.saveTop", actions.onSave, enabled = !ui.saving)
            }
        }
        // A create sheet and a timesheet line's have no person row: only the subtitle (iOS `headerSection` without `headerName`).
        if (ui.review != null) Text(
            ui.review.subtitle, style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary, modifier = Modifier.testTag("bookingEditor.subtitle"),
        ) else if (ui.create != null) Text(
            ui.create.personName?.let { stringResource(R.string.booking_create_subtitle_person, it) } ?: stringResource(R.string.booking_create_subtitle_all),
            style = MaterialTheme.typography.bodyMedium,
            color = PPColor.OnNavySecondary,
            modifier = Modifier.testTag("bookingEditor.subtitle"),
        ) else Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(PPFamily.Plan.gradient), contentAlignment = Alignment.Center) {
                Text(ui.initials, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(ui.personName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, maxLines = 2, modifier = Modifier.testTag("bookingEditor.person"))
                if (ui.subtitle.isNotBlank()) {
                    Text(ui.subtitle, style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary, modifier = Modifier.testTag("bookingEditor.subtitle"))
                }
            }
        }
        ui.glance?.let { glance -> GlanceBlock(glance, create = ui.create != null, perDay = ui.perDay) }
        if (!ui.rulesUnavailable && !ui.loading) TheDayCard(ui)
    }
}

@Composable
private fun NavyPill(text: String, tag: String, onClick: () -> Unit, enabled: Boolean = true) {
    Text(
        text,
        color = if (enabled) Color.White else PPColor.OnNavySecondary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(PPColor.OnNavyFill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag(tag),
    )
}

@Composable
private fun GlanceBlock(glance: Glance, create: Boolean, perDay: Boolean) {
    Column(Modifier.testTag("bookingEditor.glance")) {
        // "9h on site" as the rulebook words it (`bookingOnSiteHours`); left out when it gives none.
        GlanceHeadline(
            stringResource(if (create) R.string.booking_create_at_a_glance else R.string.booking_edit_at_a_glance),
            if (perDay) stringResource(R.string.booking_create_per_day, glance.primary) else glance.primary, "bookingEditor.total",
            glance.onSiteHours, "bookingEditor.onSite",
        )
        // iOS `PPStatRow` (BookingHoursEditSheet.swift:1055, :1069–1084).
        NavyStats(
            glance.tiles.mapIndexed { i, tile ->
                NavyStat(tile.value, tile.label, "bookingEditor.tile.$i", hint = tile.detail, tint = if (tile.overtime) PPColor.WarningAmber else Color.White, hintTint = PPColor.WarningAmber)
            },
            Modifier.padding(top = 16.dp), compact = true,
        )
    }
}

@Composable
private fun TheDayCard(ui: BookingEditorUi) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.07f))
            .border(0.5.dp, PPColor.OnNavyStroke, shape)
            .padding(14.dp)
            .testTag("bookingEditor.theDay"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.booking_edit_the_day).uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary, letterSpacing = 1.1.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(stringResource(R.string.booking_edit_times, ui.startText, ui.endText), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.testTag("bookingEditor.dayTimes"))
            ui.dayBreakLabel?.let {
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.booking_edit_times_break, it), style = MaterialTheme.typography.bodySmall, color = PPColor.OnNavySecondary)
            }
        }
        ui.timeline?.let { timeline ->
            TimelineBar(timeline, onNavy = true)
            // A solid bar (subcontractor bookings) has no legend.
            if (!ui.solidTimeline) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LegendDot(stringResource(R.string.booking_edit_legend_standard), PPColor.Brand)
                    LegendDot(stringResource(R.string.booking_edit_legend_overtime), PPColor.WarningAmber)
                    if (ui.legendShowsBreak) LegendDot(stringResource(R.string.booking_edit_legend_break), Color.White.copy(alpha = 0.55f))
                }
            }
        }
    }
}

/** The 00–24 bar: the rulebook's segments, and the day's break as a stripe (positions only; display). */
@Composable
internal fun TimelineBar(timeline: Timeline, onNavy: Boolean, tag: String = "bookingEditor.timeline") {
    val track = if (onNavy) PPColor.OnNavyFill else MaterialTheme.colorScheme.surfaceVariant
    val axis = if (onNavy) PPColor.OnNavySecondary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.testTag(tag)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp)).background(track)) {
            val width = maxWidth
            timeline.segments.forEach { s ->
                Box(
                    Modifier
                        .offset(x = width * (s.start / DAY_MINUTES))
                        .width(width * ((s.end - s.start).coerceAtLeast(0) / DAY_MINUTES))
                        .fillMaxHeight()
                        .background(if (s.overtime) PPColor.WarningAmber else PPColor.Brand),
                )
            }
            val bs = timeline.breakStart
            val be = timeline.breakEnd
            if (bs != null && be != null && be > bs) {
                Box(
                    Modifier
                        .offset(x = width * (bs / DAY_MINUTES))
                        .width(width * ((be - bs) / DAY_MINUTES))
                        .fillMaxHeight()
                        .background(Color.White.copy(alpha = 0.7f)),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("00", "06", "12", "18", "24").forEach { Text(it, fontSize = 10.sp, color = axis) }
        }
    }
}

private const val DAY_MINUTES = 24f * 60f

@Composable
private fun LegendDot(label: String, colour: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = PPColor.OnNavySecondary)
    }
}

// MARK: - Sheet

@Composable
private fun SheetContent(ui: BookingEditorUi, actions: BookingEditorActions, onChangeJob: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            ui.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            ui.rulesUnavailable -> RulesUnavailableRow("bookingEditor", modifier = Modifier, color = MaterialTheme.colorScheme.onSurface)
            else -> {
                ui.weekendNotes.forEach { note ->
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.testTag("bookingEditor.weekendNote")) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (ui.canDelete) ui.deleteDisabledReason?.let { reason ->
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.testTag("bookingEditor.deleteDisabled")) {
                        Icon(Icons.Rounded.WifiOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ui.payeNote?.let { note ->
                    // iOS `Label(…, systemImage: "info.circle")` (:1191–1196).
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.testTag("bookingEditor.payeNote")) {
                        Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ui.job?.let { job ->
                    Text(stringResource(R.string.booking_edit_job), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    JobMoveCard(job, onChangeJob)
                }
                Text(stringResource(R.string.booking_edit_hours), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (ui.slotChips.isNotEmpty()) SlotChips(ui, actions)
                if (ui.inlineWheels) InlineHoursCard(ui, actions) else HoursCard(ui, actions)
                ui.breakCard?.let { card ->
                    BreakCardView(card, actions)
                    if (card.removedNote) RemovedNote()
                }
                ui.rateCard?.let { RateCardView(it, actions) }
                ui.breakdown?.let { BreakdownCard(it) }
                ui.moreBreakdowns.forEach { BreakdownCard(it) }
                ui.bookingNote?.let { NoteCard(it) }
                ui.review?.let { review ->
                    TotalsRow(Modifier.fillMaxWidth().testTag("bookingEditor.review.amount"), label = {
                        Text(stringResource(R.string.booking_review_amount), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }) { Text(review.amount ?: stringResource(R.string.booking_review_no_amount), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

/** iOS `BookingJobMoveCard`: where the booking is or will be, where it moves from once another job was picked, and "Move to another job". */
@Composable
private fun JobMoveCard(job: EditorJob, onChange: () -> Unit) = EditorCard {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("bookingEditor.job"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (job.place.isNotBlank()) Text(job.place, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        job.movedFrom?.let {
            Text(stringResource(R.string.booking_edit_moves_from, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    TextButton(onClick = onChange, contentPadding = PaddingValues(0.dp), modifier = Modifier.heightIn(min = 48.dp).testTag("bookingEditor.changeJob")) {
        Text(stringResource(R.string.booking_edit_move_job), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * "Operatives on site" (iOS `bookedOperativesSection`): the firm's people, ticked when the booking names them, over the
 * sheet's header. A long list scrolls in itself, in at most two fifths of the page, so there is always room for the hours
 * (the iPhone's grows until none is left).
 */
@Composable
private fun OnSiteSection(onSite: OnSite, actions: BookingEditorActions) {
    Column(
        Modifier
            .fillMaxWidth()
            .layout { section, page ->
                val placed = section.measure(page.copy(minHeight = 0, maxHeight = page.maxHeight * 2 / 5))
                layout(placed.width, placed.height) { placed.place(0, 0) }
            }
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("subcontractorBookingEdit.bookedOperativesSection"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.booking_edit_on_site), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.booking_edit_on_site_hint, onSite.firmName), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        onSite.people.forEach { person ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .toggleable(value = person.picked, role = Role.Checkbox, onValueChange = { actions.onPerson(person.id) })
                    .padding(10.dp)
                    .testTag("subcontractorBookingEdit.row.${person.id}.bookedOperativesSection"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(person.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    person.email?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (person.picked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (person.picked) PPInk.Violet else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EditorCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface).padding(12.dp)) { content() }
}

/**
 * The slot chips in the rulebook's words (`editSlotChoices`). Drawn as iOS `slotChoiceCard`'s `PPSegmentedPills`: a grey
 * track, 4 inside and between, the chosen one a filled capsule. The rulebook's words are longer than iOS's ("Morning
 * (AM)", "Custom hours"), so they wrap, or stack at large text on a small phone, instead of shrinking or losing letters.
 */
@Composable
private fun SlotChips(ui: BookingEditorUi, actions: BookingEditorActions) {
    EqualOrStacked(
        4.dp,
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(PPSystem.TertiaryFill).padding(4.dp).testTag("bookingEditor.slots"),
    ) {
        ui.slotChips.forEach { chip ->
            val selected = chip.value == ui.selectedSlot
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(if (selected) PPSegmentedPillsSelected else Color.Transparent)
                    .selectable(selected = selected, role = Role.Tab) { actions.onSlot(chip.value) }
                    .padding(horizontal = 6.dp, vertical = 6.dp)
                    .testTag("bookingEditor.slot.${chip.value.replace(' ', '_')}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    chip.label,
                    textAlign = TextAlign.Center,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) Color.White else PPSystem.Label,
                )
            }
        }
    }
}

@Composable
private fun HoursCard(ui: BookingEditorUi, actions: BookingEditorActions) {
    EditorCard(Modifier.testTag("bookingEditor.hoursCard")) {
        TilesOrStack(10.dp) {
            TimeTile(stringResource(R.string.booking_edit_start), ui.startText, ui.openField == TimeField.START, "bookingEditor.startTile", Modifier, stringResource(R.string.booking_edit_start_hint)) {
                actions.onToggleField(TimeField.START)
            }
            TimeTile(stringResource(R.string.booking_edit_end), ui.endText, ui.openField == TimeField.END, "bookingEditor.endTile", Modifier, stringResource(R.string.booking_edit_end_hint)) {
                actions.onToggleField(TimeField.END)
            }
        }
        ui.openField?.let { field ->
            val minutes = if (field == TimeField.START) ui.startMinutes else ui.endMinutes
            val set = if (field == TimeField.START) actions.onStart else actions.onEnd
            QuarterHourWheels(
                title = stringResource(if (field == TimeField.START) R.string.booking_edit_start else R.string.booking_edit_end),
                minutes = minutes,
                onChange = set,
                offersMidnight = field == TimeField.END && ui.midnightFinish,
            )
        }
    }
}

/** The job grid's hours (iOS `showsInlineWheels`): START and FINISH, each with its wheel always open. */
@Composable
private fun InlineHoursCard(ui: BookingEditorUi, actions: BookingEditorActions) {
    EditorCard(Modifier.testTag("bookingEditor.inlineHours")) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InlineWheel(stringResource(R.string.booking_edit_start), ui.startText, ui.startMinutes, actions.onStart, "start", Modifier.weight(1f))
            InlineWheel(stringResource(R.string.booking_edit_finish), ui.endText, ui.endMinutes, actions.onEnd, "end", Modifier.weight(1f), offersMidnight = ui.midnightFinish)
        }
    }
}

@Composable
private fun InlineWheel(label: String, value: String, minutes: Int, onChange: (Int) -> Unit, tag: String, modifier: Modifier, offersMidnight: Boolean = false) {
    Column(modifier.testTag("bookingEditor.inline.$tag")) {
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("bookingEditor.inline.$tag.value"))
        QuarterHourWheels(title = "", minutes = minutes, onChange = onChange, tagPrefix = tag, offersMidnight = offersMidnight)
    }
}

@Composable
internal fun TimeTile(title: String, value: String, active: Boolean, tag: String, modifier: Modifier, hint: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .clip(shape)
            .background(if (active) PPColor.Brand.copy(alpha = 0.12f) else MaterialTheme.colorScheme.background)
            .clickable(onClickLabel = hint, role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // iOS `PPTimeTileLabel`: `.title2` rounded semibold (PPBookingComponents.swift:396–398).
            val style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded)
            // The time is one word: tiles that cannot hold it side by side go one under the other ([TilesOrStack]), never "07:3" / "0".
            val whole = with(LocalDensity.current) { widestWord(value, style).toDp() }
            Text(value, Modifier.widthIn(min = whole), style = style)
        }
        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The quarter-hour wheel (iOS `BookingHMTimePickerColumn`): hours 0–23 and minutes 00, 15, 30, 45. [offersMidnight]: a
 * finish the rulebook says is 24:00 (`midnightFinish`) has 24 as one more hour at the end, on the hour only.
 */
@Composable
internal fun QuarterHourWheels(title: String, minutes: Int, onChange: (Int) -> Unit, tagPrefix: String? = null, offersMidnight: Boolean = false) {
    // Two wheels side by side (the inline hours) need their own tags; the tiles' single wheel keeps the plain ones.
    val tag = if (tagPrefix == null) "bookingEditor" else "bookingEditor.$tagPrefix"
    val hour = minutes / 60
    val minute = minutes % 60
    // Opens scrolled to the hour shown (one row above it in view), like the iPhone's wheel.
    val hourScroll = rememberScrollState()
    val rowPx = with(LocalDensity.current) { WHEEL_ROW.roundToPx() }
    LaunchedEffect(title) { hourScroll.scrollTo((hour - 1).coerceAtLeast(0) * rowPx) }
    Column(Modifier.padding(top = 10.dp).testTag("$tag.wheels")) {
        if (title.isNotEmpty()) Text(title, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).height(WHEEL_ROW * 4).verticalScroll(hourScroll)) {
                (0..23).forEach { h ->
                    WheelItem(h.toString().padStart(2, '0'), h == hour, "$tag.hour.$h") { onChange(h * 60 + minute) }
                }
                if (offersMidnight) WheelItem("24", minutes == BookingEditorController.MIDNIGHT, "$tag.hour.24") { onChange(BookingEditorController.MIDNIGHT) }
            }
            Column(Modifier.weight(1f)) {
                // Nothing comes after 24:00.
                val quarters = if (minutes == BookingEditorController.MIDNIGHT) listOf(0) else BookingEditorController.QUARTERS
                quarters.forEach { m ->
                    WheelItem(m.toString().padStart(2, '0'), m == minute, "$tag.minute.$m") { onChange(hour * 60 + m) }
                }
            }
        }
    }
}

/** One wheel row: 48 dp, the smallest touch target. */
private val WHEEL_ROW = 48.dp

@Composable
private fun WheelItem(text: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(WHEEL_ROW)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) PPInk.BrandFill else Color.Transparent)
            .semantics { this.selected = selected }
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            textAlign = TextAlign.Center,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun BreakCardView(card: BreakCard, actions: BookingEditorActions) {
    EditorCard(Modifier.testTag("bookingEditor.breakCard")) {
        // One switch named by "Unpaid break" and its caption (iOS `Toggle(isOn:) { … }`); the whole row is the tap target.
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = card.on, role = Role.Switch, onValueChange = actions.onBreak)
                .testTag("bookingEditor.breakSwitch"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Icons.Rounded.FreeBreakfast, if (card.on) PPFamily.Trade else PPFamily.System, size = 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.booking_edit_unpaid_break), fontWeight = FontWeight.SemiBold)
                Text(
                    if (card.on) card.caption.ifBlank { stringResource(R.string.booking_edit_no_break_taken) } else stringResource(R.string.booking_edit_break_removed),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (card.on) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFB86E00),
                    modifier = Modifier.testTag("bookingEditor.breakCaption"),
                )
            }
            PPSwitch(checked = card.on, onCheckedChange = null)
        }
    }
}

@Composable
private fun RemovedNote() {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PPColor.WarningAmber.copy(alpha = 0.16f))
            .padding(12.dp)
            .testTag("bookingEditor.breakRemovedNote"),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = Color(0xFFD2760B), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.booking_edit_break_removed_note), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = ppDynamic(Color(0xFF8A5300), Color(0xFFFFC56B)))  // iOS `PPChipTone.amber.ink`
    }
}

@Composable
private fun RateCardView(card: RateCard, actions: BookingEditorActions) {
    EditorCard(Modifier.testTag("bookingEditor.rateCard")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.booking_edit_overtime_rate), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                stringResource(R.string.booking_edit_more_rates),
                color = PPColor.Brand,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.minimumInteractiveComponentSize().clickable(onClickLabel = stringResource(R.string.booking_edit_more_rates_hint), role = Role.Button, onClick = actions.onMoreRates).padding(4.dp).testTag("bookingEditor.moreRates"),
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            card.chips.forEach { chip ->
                val caption = when {
                    chip.value == null && chip.paid != null -> stringResource(R.string.booking_edit_rate_org_paid, chip.paid)
                    chip.value == null -> stringResource(R.string.booking_edit_rate_org_default)
                    chip.paid != null -> stringResource(R.string.booking_edit_rate_paid, chip.paid)
                    else -> stringResource(R.string.booking_edit_rate_none)
                }
                // iOS: "Organisation rate ×1.5" / "Rate ×2".
                val description = if (chip.value == null) stringResource(R.string.booking_edit_rate_a11y_org, chip.title)
                else stringResource(R.string.booking_edit_rate_a11y, chip.title)
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (chip.selected) PPInk.BrandFill else MaterialTheme.colorScheme.background)
                        .semantics {
                            selected = chip.selected
                            contentDescription = description
                        }
                        .clickable { actions.onRate(chip.value) }
                        .padding(vertical = 9.dp)
                        .testTag("bookingEditor.rate.${chip.value ?: "org"}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val ink = if (chip.selected) Color.White else MaterialTheme.colorScheme.onSurface
                    Text(stringResource(R.string.booking_edit_rate_title, chip.title), fontWeight = FontWeight.Bold, color = ink, modifier = Modifier.spokenByItsRow())
                    // Full white on the brand fill: at 85 % it is 3.8:1 in dark mode (known issue #23).
                    Text(caption, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ink, modifier = Modifier.alpha(if (chip.selected) 1f else 0.85f), maxLines = 1)
                }
            }
        }
        Text(stringResource(R.string.booking_edit_rate_footnote), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
    }
}

/** The booking's note, to read only: under the hours, where the website's Edit booking has its Notes, with its label. */
@Composable
private fun NoteCard(note: String) {
    EditorCard(Modifier.semantics(mergeDescendants = true) {}.testTag("bookingEditor.note")) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.quick_add_notes), fontWeight = FontWeight.SemiBold)
            Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** iOS `BookingHoursEditSheet` shows `HoursBreakdownCardView`: the same card as Quick Add ([HoursBreakdownCard]). */
@Composable
private fun BreakdownCard(breakdown: Breakdown) {
    Box(Modifier.fillMaxWidth().testTag("bookingEditor.breakdown")) { HoursBreakdownCard(breakdown) }
}

// MARK: - More rates

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RateSheetHost(sheet: RateSheet, actions: BookingEditorActions) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = actions.onRateSheetClose, sheetState = state, modifier = Modifier.testTag("bookingEditor.rateSheet")) {
        RateSheetContent(sheet, actions)
    }
}

/** "More rates" for one state (iOS `OvertimeRateSheet`). */
@Composable
fun RateSheetContent(sheet: RateSheet, actions: BookingEditorActions) {
    // A sheet does not scroll by itself: on a phone on its side its last rates would be out of reach.
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            IconTile(Icons.Rounded.Bolt, PPFamily.Trade, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.booking_edit_overtime_rate), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded)
                if (sheet.organizationLabel != null) {
                    val spans = sheet.overtimeSpans.joinToString(", ") { (a, b) -> "$a – $b" }
                    Text(
                        when {
                            sheet.overtimeClockHours == null -> stringResource(R.string.booking_edit_rate_summary_none)
                            spans.isEmpty() -> stringResource(R.string.booking_edit_rate_summary, sheet.overtimeClockHours)
                            else -> stringResource(R.string.booking_edit_rate_summary_spans, sheet.overtimeClockHours, spans)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("bookingEditor.rateSummary"),
                    )
                }
            }
            IconButton(onClick = actions.onRateSheetClose, modifier = Modifier.testTag("bookingEditor.rateSheetClose")) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.close))
            }
        }
        if (sheet.organizationLabel == null) {
            Text(stringResource(R.string.booking_edit_rate_unavailable), modifier = Modifier.testTag("bookingEditor.rateUnavailable"))
            return@Column
        }
        val orgSelected = sheet.picked == null
        val shape = RoundedCornerShape(16.dp)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (orgSelected) PPColor.Brand.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant)
                .border(if (orgSelected) 1.5.dp else 0.dp, if (orgSelected) PPColor.Brand else Color.Transparent, shape)
                .semantics { selected = orgSelected }
                .clickable { actions.onRateSheetPick(null) }
                .padding(14.dp)
                .testTag("bookingEditor.rateSheet.org"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(sheet.organizationLabel, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.booking_edit_rate_from_org), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(figureLine(sheet.organization), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
            Icon(
                if (orgSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (orgSelected) PPColor.Brand else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(stringResource(R.string.booking_edit_rate_custom_header), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 0.8.sp)
        sheet.custom.chunked(3).forEach { rowOptions ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowOptions.forEach { option ->
                    val selected = sheet.picked != null && option.value == sheet.picked
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) PPInk.BrandFill else MaterialTheme.colorScheme.surfaceVariant)
                            .semantics { this.selected = selected }
                            .clickable { actions.onRateSheetPick(option.value) }
                            .padding(vertical = 10.dp)
                            .testTag("bookingEditor.rateSheet.${option.value}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val ink = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                        Text(stringResource(R.string.booking_edit_rate_title, option.title), fontWeight = FontWeight.Bold, color = ink)
                        Text(figureLine(option), fontSize = 11.sp, color = ink, modifier = Modifier.alpha(if (selected) 1f else 0.85f), maxLines = 1)
                    }
                }
                repeat(3 - rowOptions.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.booking_edit_rate_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Button(
            onClick = actions.onRateSheetUse,
            modifier = Modifier.fillMaxWidth().height(50.dp).testTag("bookingEditor.rateSheet.use"),
            shape = RoundedCornerShape(15.dp), // iOS `PPBottomActionBar`
        ) {
            Text(
                if (sheet.useTotal != null) stringResource(R.string.booking_edit_rate_use_total, sheet.useTitle, sheet.useTotal)
                else stringResource(R.string.booking_edit_rate_use, sheet.useTitle),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun figureLine(option: RateOption?): String {
    val clock = option?.clockHours
    val paid = option?.paidHours
    return if (clock != null && paid != null) stringResource(R.string.booking_edit_rate_figure, clock, paid)
    else stringResource(R.string.booking_edit_rate_no_overtime)
}

// MARK: - Unpaid break warning

@Composable
private fun BreakWarningHost(ui: BookingEditorUi, warning: BreakWarning, actions: BookingEditorActions) {
    BreakWarningSheet(warning, ui.timeline, onKeepBreak = actions.onKeepBreak, onPayFullDay = actions.onPayFullDay, onGoBack = actions.onGoBack)
}

/** The unpaid-break warning over any page that saves custom hours (Edit booking, the Hours sheet, Book yourself in). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BreakWarningSheet(warning: BreakWarning, timeline: Timeline?, onKeepBreak: () -> Unit, onPayFullDay: () -> Unit, onGoBack: () -> Unit) {
    // Waits while the app lock is over the app, as the other sheets that open by themselves (`LocalAppLockCovering`).
    if (LocalAppLockCovering.current) return
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onGoBack, sheetState = state, modifier = Modifier.testTag("bookingEditor.breakWarning")) {
        BreakWarningChoices(warning, timeline, onKeepBreak, onPayFullDay, onGoBack)
    }
}

/** The unpaid-break warning for one state (iOS `UnpaidBreakWarningSheet`). */
@Composable
fun BreakWarningContent(ui: BookingEditorUi, warning: BreakWarning, actions: BookingEditorActions) =
    BreakWarningChoices(warning, ui.timeline, onKeepBreak = actions.onKeepBreak, onPayFullDay = actions.onPayFullDay, onGoBack = actions.onGoBack)

@Composable
internal fun BreakWarningChoices(warning: BreakWarning, timeline: Timeline?, onKeepBreak: () -> Unit, onPayFullDay: () -> Unit, onGoBack: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // iOS `UnpaidBreakWarningSheet` (BookingHoursEditSheet.swift:2120).
        Box(Modifier.testTag("bookingEditor.breakWarning.icon")) { IconTile(Icons.Rounded.Warning, PPFamily.Alert, size = 44.dp, lifted = true) }
        Text(stringResource(R.string.booking_edit_heads_up), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = PPInk.AmberText, letterSpacing = 1.1.sp)
        Text(stringResource(R.string.booking_edit_runs_through_lunch), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded)
        Text(warning.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("bookingEditor.breakWarning.message"))
        timeline?.let { TimelineBar(it, onNavy = false) }
        WarningChoice(
            title = stringResource(R.string.booking_edit_keep_break),
            subtitle = warning.deductedMinutes?.let { stringResource(R.string.booking_edit_keep_break_detail, it) },
            hours = warning.keepHours,
            prominent = true,
            tag = "bookingEditor.keepBreak",
            onClick = onKeepBreak,
        )
        WarningChoice(
            title = stringResource(R.string.booking_edit_pay_full_day),
            subtitle = stringResource(R.string.booking_edit_pay_full_day_detail),
            hours = warning.payHours,
            prominent = false,
            tag = "bookingEditor.payFullDay",
            onClick = onPayFullDay,
        )
        TextButton(onClick = onGoBack, modifier = Modifier.fillMaxWidth().testTag("bookingEditor.goBack")) {
            Text(stringResource(R.string.booking_edit_go_back))
        }
    }
}

@Composable
private fun WarningChoice(title: String, subtitle: String?, hours: String, prominent: Boolean, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (prominent) PPInk.BrandFill else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (prominent) Color.White else MaterialTheme.colorScheme.onSurface
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = ink)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (prominent) ink else ink.copy(alpha = 0.8f)) }
        }
        Text(stringResource(R.string.booking_edit_choice_hours, hours), fontWeight = FontWeight.Bold, color = ink)
    }
}
