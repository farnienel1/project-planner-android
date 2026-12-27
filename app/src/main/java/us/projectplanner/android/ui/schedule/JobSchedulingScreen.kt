package us.projectplanner.android.ui.schedule

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.pluralStringResource
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import java.util.UUID
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingHoursEditor
import us.projectplanner.android.ui.booking.BookingLeaveGateHost
import us.projectplanner.android.ui.booking.underBooking
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.notReadLine
import us.projectplanner.android.ui.components.saysNotRead
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFamily

@Composable
fun JobSchedulingScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: JobSchedulingViewModel,
    jobId: String,
    kind: String?,
    /** The day a booking notice names: the grid opens on its week. Null, or not a day: this week. */
    startDay: String? = null,
    onClose: () -> Unit,
    /** "Book people": Schedule booking for this job (S5). */
    onBookPeople: () -> Unit = {},
    /** "Book a sub", or an empty day of a firm's row: Schedule subcontractor for this job (S8). */
    onBookSub: () -> Unit = {},
    /** The page this is drawn on, to know when it has closed ([us.projectplanner.android.ui.nav.OpenPages]). */
    page: Page? = null,
) {
    // This visit of the page (kept across rotation and pages above it, new when the page is opened again).
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(session, jobId, visit) { viewModel.open(session, shared, jobId, kind, visit, startDay, shared.openPages.isOpen(page)) }
    val shown by viewModel.visit.collectAsStateWithLifecycle()
    val latest by viewModel.ui.collectAsStateWithLifecycle()
    // Until this visit has started, the view model may still hold the last visit's grid: never show it.
    val ui = if (shown == visit) latest else JobSchedulingUi.Loading
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val chooser by viewModel.chooser.collectAsStateWithLifecycle()
    val quickAdd by viewModel.quickAdd.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    // An empty day of a firm's row asked for Schedule subcontractor.
    val bookSub by viewModel.bookSub.collectAsStateWithLifecycle()
    OpensOncePerTap(bookSub, onBookSub)
    // A person's leave day asked for Schedule booking.
    val bookPeople by viewModel.bookPeople.collectAsStateWithLifecycle()
    OpensOncePerTap(bookPeople, onBookPeople)
    Box(Modifier.fillMaxSize()) {
        // While Edit booking is open the grid underneath is hidden from TalkBack (the editor also takes every touch).
        Box(if (editor != null) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
            JobSchedulingContent(ui, onClose = onClose, onShift = viewModel::shift, onTile = viewModel::tapTile, onDayRow = viewModel::tapBooking, onBookPeople = onBookPeople, onBookSub = onBookSub)
        }
        // Edit booking over the grid (iOS presents it as a sheet); its own back closes it first.
        editor?.let { BookingHoursEditor(it) }
        // "Check these days" after Save, when the booking's slot or times change and they clash with leave (#56).
        BookingLeaveGateHost(viewModel.leaveGate)
        GridNoticeHost(notice, viewModel::noticeShown, Modifier.align(Alignment.BottomCenter))
    }
    chooser?.let { c ->
        val job = (ui as? JobSchedulingUi.Ready)?.let { r -> listOf(r.jobNumber, r.siteName).filter(String::isNotBlank).joinToString(" ") }.orEmpty()
        GridChooserSheet(c, job, onPick = viewModel::choose, onCancel = viewModel::closeChooser)
    }
    // Quick Add over the grid (iOS `.sheet(item: $quickAddRequest)`), from an empty tile.
    quickAdd?.let { QuickAddSheet(it) }
}

/**
 * Does [open] once for each tap the view model counted in [taps]. After Android ended the app the page gets back the count it had
 * seen while the view model counts from nought again: a lower count is no tap, so no page opens by itself.
 */
@Composable
internal fun OpensOncePerTap(taps: Long, open: () -> Unit) {
    var seen by rememberSaveable { mutableStateOf(taps) }
    LaunchedEffect(taps) {
        val tapped = taps > seen
        seen = taps
        if (tapped) open()
    }
}

@Composable
internal fun JobSchedulingContent(
    ui: JobSchedulingUi,
    onClose: () -> Unit,
    onShift: (Int) -> Unit,
    onTile: (String, String) -> Unit = { _, _ -> },
    onDayRow: (rowKey: String, dayKey: String, key: String) -> Unit = { _, _, _ -> },
    onBookPeople: () -> Unit = {},
    onBookSub: () -> Unit = {},
) {
    val state: PageState<JobSchedulingUi.Ready> = when (ui) {
        is JobSchedulingUi.Ready -> PageState.Ready(ui, ui.offline)
        JobSchedulingUi.RulesUnavailable -> PageState.RulesUnavailable
        is JobSchedulingUi.Unread -> PageState.RecordUnread(ui.why)
        else -> PageState.Loading
    }
    val ready = ui as? JobSchedulingUi.Ready
    // The day list's open days, kept for the last week that loaded (a reload through Loading keeps them); a new week
    // starts with today open when it is in the week (iOS `ensureTodaySchedulingDayExpanded`).
    var openWeek by rememberSaveable { mutableStateOf<String?>(null) }
    var openDays by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    if (ready != null && JobDayList.startsAgain(openWeek, ready.weekStartKey)) {
        openWeek = ready.weekStartKey
        openDays = ArrayList(JobDayList.initiallyOpen(ready.dayKeys, ready.todayKey))
    }
    PPPage(
        title = stringResource(R.string.jobgrid_title),
        tag = "jobgrid",
        onBack = onClose,
        inlineTitle = true,
        header = { ready?.let { JobSchedulingHeader(it, onShift) } },
    ) {
        when (ui) {
            JobSchedulingUi.Locked -> item {
                // iOS: the system's `ContentUnavailableView`, no card (ProjectDetailView.swift:719–723).
                UnavailableNotice(Icons.Rounded.Lock, stringResource(R.string.jobgrid_locked_title), "jobgrid.locked", detail = stringResource(R.string.jobgrid_locked))
            }
            JobSchedulingUi.NotFound -> item { EmptyCard(stringResource(R.string.jobgrid_not_found), "jobgrid.notFound") }
            else -> stateItems(state, "jobgrid") { r ->
                if (r.mayBookPeople || r.mayBookSub) item(key = "bookingActions") { BookingActionCards(r.mayBookPeople, onBookPeople, r.mayBookSub, onBookSub) }
                if (r.notBookable) item(key = "notBookable") { EmptyCard(stringResource(R.string.schedule_job_not_bookable), "jobgrid.notBookable") }
                if (r.bookingUnanswered) item(key = "bookingUnanswered") { RulesUnavailableRow("jobgrid.booking", wordsTag = "jobgrid.bookingRulesUnavailable") }
                item { WeekCard(r, onTile) }
                item { Legend(r.legend) }
                // The day list (A29; iOS `schedulingDayCard`): each day's bookings, a row opening its Edit booking.
                if (r.days.isNotEmpty()) item { SectionTitle(stringResource(R.string.jobdays_title), Modifier.testTag("jobgrid.dayList"), rounded = false) }
                for (day in r.days) item(key = "d-${day.dayKey}") {
                    JobDayCard(
                        day = day,
                        open = day.dayKey in openDays,
                        pendingLabel = r.pendingLabel,
                        onToggle = { openDays = ArrayList(JobDayList.toggle(openDays, day.dayKey)) },
                        onRow = { row -> onDayRow(row.rowKey, day.dayKey, row.key) },
                    )
                }
            }
        }
    }
}

/**
 * iOS `schedulingDualActions`: "Book people" (Schedule booking, S5) where a new labour booking is allowed on this job
 * ([NewBookings.people]), and "Book a sub" (Schedule subcontractor, S8) where it allows a subcontractor booking. One that may not be
 * used is not shown: iOS draws it faded, with no word of why (known issue #797). Without a rulebook answer the page says
 * so in their place.
 */
@Composable
private fun BookingActionCards(mayBookPeople: Boolean, onBookPeople: () -> Unit, mayBookSub: Boolean, onBookSub: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (mayBookPeople) BookingActionCard(
            title = stringResource(R.string.schedule_book_people),
            detail = stringResource(R.string.schedule_book_people_detail),
            icon = Icons.Rounded.Groups,
            family = PPFamily.Plan,
            tag = "projectDetail.person2Fill",
            onClick = onBookPeople,
            modifier = Modifier.weight(1f),
        )
        if (mayBookSub) BookingActionCard(
            title = stringResource(R.string.schedule_book_sub),
            detail = stringResource(R.string.schedule_book_sub_detail),
            icon = Icons.Rounded.Business,
            family = PPFamily.People,
            tag = "projectDetail.building2Fill",
            onClick = onBookSub,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BookingActionCard(
    title: String,
    detail: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    family: PPFamily,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Row(
        modifier
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(PPInk.Card)
            .border(0.5.dp, PPInk.Line, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // iOS `PPBookingActionCardLabel` (PPBookingComponents.swift:126–149): the icon 38 and lifted, the title subheadline bold.
        IconTile(icon, family, size = 38.dp, lifted = true)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
            Text(detail, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Normal, color = PPInk.Ink2)
        }
    }
}

/** iOS `schedulingWeekOverviewSection`: one card round the day header, everybody booked and the firms (`ppBookingCard(padding: 12)`). */
@Composable
private fun WeekCard(r: JobSchedulingUi.Ready, onTile: (String, String) -> Unit) {
    PPCard(radius = 18.dp, tag = "jobgrid.grid") {
        Column(Modifier.padding(12.dp)) {
            DayHeader(r)
            GridSection(stringResource(R.string.jobgrid_people), r.people.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.jobgrid_people_count, it, it) })
            if (r.people.isEmpty()) {
                Text(
                    r.peopleUnread?.let { notReadLine(it) } ?: stringResource(R.string.jobgrid_empty), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
                    modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("jobgrid.empty"),
                )
            }
            for (row in r.people) key("p-${row.key}") { GridRow(row, r.todayKey, onTile) }
            if (r.subcontractors.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                GridSection(stringResource(R.string.jobgrid_subcontractors), "${r.subcontractors.size}")
                for (row in r.subcontractors) key("s-${row.key}") { GridRow(row, r.todayKey, onTile) }
            } else if (saysNotRead(r.subcontractorsUnread)) {
                Spacer(Modifier.height(8.dp))
                GridSection(stringResource(R.string.jobgrid_subcontractors), null)
                Text(
                    notReadLine(NotRead.FAILED), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
                    modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("jobgrid.subcontractors.unread"),
                )
            }
        }
    }
}

/** iOS `schedulingPersonGridRow`: the person over their seven days. */
@Composable
private fun GridRow(row: GridRowUi, todayKey: String, onTile: (String, String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("jobgrid.row.${row.key}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GridInitials(row)
            Spacer(Modifier.width(8.dp))
            Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (row.unresolved) {
                Spacer(Modifier.width(6.dp))
                Text(row.chip ?: stringResource(R.string.jobgrid_unresolved), style = MaterialTheme.typography.labelSmall, color = PPInk.AmberText, modifier = Modifier.testTag("jobgrid.row.${row.key}.unresolved"))
            } else {
                row.role?.let { Spacer(Modifier.width(8.dp)); GridRolePill(it, Modifier.testTag("jobgrid.row.${row.key}.role")) }
            }
        }
        Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (tile in row.tiles) {
                // A tile opens Edit booking (or the chooser) only when the rulebook lets this person edit (iOS
                // `ScheduleGridTapGate`); an empty tile of a person's row opens Quick Add (S6) when the rulebook books
                // them from it; an empty tile of a firm's row opens Schedule subcontractor when a new firm booking is
                // allowed (S8, through [GridTileUi.opens]). An empty tile draws no text: TalkBack reads the rulebook's
                // `scheduleEmptyDayLabel` (iOS `SchedulingV2BookingCell`).
                // A tile with something on it says whose it is and which day first, as iOS `accessibilityText`.
                val leave = tile.leave?.takeIf { it.isNotBlank() }?.let { stringResource(if (tile.leavePending) R.string.schedule_pending_annual_leave else R.string.schedule_annual_leave) }
                val words = listOfNotNull(tile.headline, tile.caption, tile.standardText, tile.overtimeText, leave).distinct()
                val label = tile.emptyLabel ?: words.takeIf { it.isNotEmpty() }?.let { (listOf(row.name, ScheduleFormat.fullDay(tile.dayKey)) + it).joinToString(", ") }
                val spoken = if (label != null) Modifier.semantics(mergeDescendants = true) { contentDescription = label } else Modifier
                val tap = when {
                    tile.opens -> Modifier.clickable(role = Role.Button) { onTile(row.key, tile.dayKey) }
                    tile.quickAdd -> Modifier.clickable(role = Role.Button) { onTile(row.key, tile.dayKey) }
                    else -> Modifier
                }.then(spoken)
                Tile(tile, tile.dayKey == todayKey, Modifier.weight(1f).testTag("jobgrid.row.${row.key}.${tile.dayKey}").then(tap))
            }
        }
    }
}

/** The tiles' kinds in the order of the rulebook's legend words (`JOB_SCHEDULE_LEGEND`), for the colour beside each. */
private val LEGEND_TONES = listOf("standard", "split", "otOnly", "leave", "halfDay")

/** Each word of the rulebook's [legend] with the kind of tile it stands for; null for a word this app doesn't know. */
internal fun legendTones(legend: List<String>): List<Pair<String, String?>> = legend.mapIndexed { i, word -> word to LEGEND_TONES.getOrNull(i) }

/** Colours by the rulebook's tone; every word on the tile is the rulebook's. */
@Composable
private fun Tile(tile: GridTileUi, today: Boolean, modifier: Modifier) {
    // `scheduleCellKind`'s tones ("otOnly" is an overtime-only day, as iOS fills it in the overtime colour).
    val (fill, ink) = when {
        tile.leave != null && tile.tone == null -> PPInk.AmberTint to PPInk.AmberText
        else -> toneColours(tile.tone) ?: ((if (tile.weekend) PPInk.SlateTint else PPInk.Page) to PPInk.Ink2)
    }
    Column(
        modifier.height(58.dp).clip(RoundedCornerShape(8.dp)).background(fill).padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        tile.headline?.let { Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = if (today) FontWeight.ExtraBold else FontWeight.Bold, color = ink, maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.spokenByItsRow()) }
        tile.caption?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1, modifier = Modifier.spokenByItsRow()) }
        if (tile.tone == "split") tile.overtimeText?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1, modifier = Modifier.spokenByItsRow()) }
        tile.leave?.takeIf { it.isNotBlank() }?.let {
            // The tile itself says "Annual Leave" or "Pending Annual Leave" (above), not the rulebook's short label ("AL").
            Text(
                it, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText, maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(legend: List<String>) {
    FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 14.dp).testTag("jobgrid.legend"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((word, tone) in legendTones(legend)) LegendItem(word, tone)
        // A requested day is drawn in the leave colour, with "AL?" on it.
        LegendItem(stringResource(R.string.jobgrid_leave_requested), "leave", id = "requested")
    }
}

/**
 * iOS `SchedulingV2Legend`'s item: a 12-point square with corners of 3 in the colour of the tiles it stands for, then the
 * word. The tiles' fills are pale here, so the square has a line in the colour of their words.
 */
@Composable
private fun LegendItem(label: String, tone: String?, id: String? = tone) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        toneColours(tone)?.let { (fill, ink) ->
            val shape = RoundedCornerShape(3.dp)
            Box(Modifier.size(12.dp).clip(shape).background(fill).border(1.dp, ink, shape).testTag("jobgrid.legend.$id"))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2)
    }
}

// MARK: - Edit booking (wave 3 slice 3 part C2)

/** The chooser for a tile with several bookings (iOS `schedulingDayChooserSheet`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GridChooserSheet(chooser: GridChooserUi, job: String, onPick: (String) -> Unit, onCancel: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onCancel, sheetState = state, modifier = Modifier.testTag("jobgrid.chooser")) {
        GridChooserContent(chooser, job, onPick, onCancel)
    }
}

/** The chooser for one state (tests). [job] is "C1 One" for the place lines. */
@Composable
internal fun GridChooserContent(chooser: GridChooserUi, job: String, onPick: (String) -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("jobgrid.chooser.cancel")) { Text(stringResource(R.string.jobgrid_chooser_cancel)) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(chooser.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // The organisation day (a calendar key, no zone involved).
                Text(ScheduleFormat.dayTitle(chooser.dayKey), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
            }
            Spacer(Modifier.width(72.dp))
        }
        chooser.headline?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        chooser.choices.forEachIndexed { index, choice ->
            if (index > 0) HorizontalDivider(Modifier.padding(start = 16.dp))
            val label = if (choice.start != null && choice.end != null) stringResource(R.string.jobgrid_chooser_times, choice.start, choice.end, choice.hours) else choice.hours
            val place = stringResource(
                when (choice.collection) {
                    BookingCollection.LABOUR -> R.string.jobgrid_chooser_labour
                    BookingCollection.MANAGER_SCHEDULE -> R.string.jobgrid_chooser_manager
                    else -> R.string.jobgrid_chooser_subcontractor
                },
                job,
            )
            val tap = if (choice.editable) Modifier.clickable(role = Role.Button) { onPick(choice.key) } else Modifier
            Row(
                Modifier.fillMaxWidth().then(tap).padding(horizontal = 16.dp, vertical = 12.dp).testTag("jobgrid.chooser.${choice.key}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    Text(place, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                }
                if (choice.editable) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(18.dp))
            }
        }
        Text(stringResource(R.string.jobgrid_chooser_footer), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
    }
}

/**
 * The grid's save alerts (iOS `ScheduleBookingSaveAlert.forEdit`): "Booking saved", "Booking saved — Pending sync",
 * "Booking not saved". A delete shows as on Daily Overview and iOS (owner decision 14 Dec, Q23): its sound only, the
 * "Booking not deleted" alert, or the "Booking deleted" alert with the signed-timesheet warning.
 */
@Composable
internal fun GridNoticeHost(posted: GridEditRouting.Notice?, onShownId: (Long) -> Unit, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val outcome = posted?.outcome
    val onShown = { posted?.let { onShownId(it.id) }; Unit }
    val deleted = (outcome as? GridEditRouting.Outcome.Deleted)?.outcome
    val message = when (outcome) {
        // Edit booking could not open: the rules message alone, no save title.
        GridEditRouting.Outcome.RulesUnavailable -> stringResource(R.string.engine_failed)
        // A save the rulebook gave no words for (`bookingSaveOutcome`): the rules message alone.
        GridEditRouting.Outcome.Saved, GridEditRouting.Outcome.PendingSync, is GridEditRouting.Outcome.NotSaved ->
            if (posted?.words == null) stringResource(R.string.engine_failed) else null
        else -> (deleted as? BookingEditRouting.Outcome.Message)?.takeIf(BookingEditRouting::shows)?.let { messageText(it) }
    }
    LaunchedEffect(posted) {
        when {
            deleted is BookingEditRouting.Outcome.Silent -> onShown()
            // iOS: the delete's sound only (already played); nothing to show.
            deleted is BookingEditRouting.Outcome.Message && message == null -> onShown()
            message != null -> {
                snackbar.showSnackbar(message)
                onShown()
            }
        }
    }
    SnackbarHost(snackbar, modifier.padding(16.dp).testTag("jobgrid.notice"))
    val alert: Pair<String, String>? = when (outcome) {
        // The rulebook's title and message (`bookingSaveOutcome`, `edit: true`); a refusal with words of Android's own
        // (not allowed, unreadable, no rules) shows those under the rulebook's title.
        GridEditRouting.Outcome.Saved, GridEditRouting.Outcome.PendingSync -> posted?.words?.let { it.title to it.message }
        is GridEditRouting.Outcome.NotSaved -> posted?.words?.let { words ->
            words.title to underBooking(
                posted.about,
                when (outcome.reason.kind) {
                    BookingEditRouting.MessageKind.NOT_SAVED, BookingEditRouting.MessageKind.TEXT -> words.message
                    else -> messageText(outcome.reason)
                },
            )
        }
        is GridEditRouting.Outcome.Deleted -> when (deleted) {
            is BookingEditRouting.Outcome.NotDeleted -> stringResource(R.string.booking_not_deleted) to underBooking(posted?.about, deleted.text ?: stringResource(R.string.booking_not_deleted_fallback))
            is BookingEditRouting.Outcome.DeletedWithWarning -> stringResource(R.string.booking_deleted) to deleted.warning
            else -> null
        }
        GridEditRouting.Outcome.RulesUnavailable, null -> null
    }
    // Waits while the app lock is over the app (a save's answer can arrive then).
    alert?.takeIf { !LocalAppLockCovering.current }?.let { (title, text) ->
        AlertDialog(
            onDismissRequest = onShown,
            title = { Text(title) },
            text = { Text(text, modifier = Modifier.testTag("jobgrid.noticeText")) },
            confirmButton = {
                TextButton(onClick = onShown, modifier = Modifier.testTag("jobgrid.noticeOK")) { Text(stringResource(R.string.ok)) }
            },
        )
    }
}

@Composable
private fun messageText(m: BookingEditRouting.Outcome.Message): String = when (m.kind) {
    BookingEditRouting.MessageKind.SAVED -> stringResource(R.string.booking_saved)
    BookingEditRouting.MessageKind.PENDING_SYNC -> stringResource(R.string.booking_pending_sync)
    BookingEditRouting.MessageKind.DELETED -> stringResource(R.string.booking_deleted)
    BookingEditRouting.MessageKind.NOT_ALLOWED -> stringResource(R.string.booking_not_allowed)
    BookingEditRouting.MessageKind.UNREADABLE -> stringResource(R.string.booking_unreadable)
    BookingEditRouting.MessageKind.RULES_UNAVAILABLE -> stringResource(R.string.engine_failed)
    BookingEditRouting.MessageKind.NOT_SAVED -> stringResource(R.string.booking_not_saved)
    BookingEditRouting.MessageKind.TEXT -> m.text ?: stringResource(R.string.booking_not_saved)
}
