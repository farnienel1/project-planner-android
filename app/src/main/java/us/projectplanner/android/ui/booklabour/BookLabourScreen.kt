package us.projectplanner.android.ui.booklabour

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.UUID
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.BlockUi
import us.projectplanner.android.ui.booking.BookingSaveOutcomeAlert
import us.projectplanner.android.ui.booking.BreakWarningSheet
import us.projectplanner.android.ui.booking.CheckDaysSheet
import us.projectplanner.android.ui.booking.CheckDaysUi
import us.projectplanner.android.ui.booking.HoursBreakdownCard
import us.projectplanner.android.ui.booking.MultiPersonBlocks
import us.projectplanner.android.ui.booking.QuarterHourWheels
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.booking.TimeTile
import us.projectplanner.android.ui.booking.TextThenControls
import us.projectplanner.android.ui.components.Avatar
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.UnderAnotherPage
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.nameInitials
import us.projectplanner.android.ui.components.rememberTypedText
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.schedule.WhenClosed
import us.projectplanner.android.ui.schedulewizard.WizardHoursSheetHost
import us.projectplanner.android.ui.schedulewizard.WizardSlot
import us.projectplanner.android.ui.schedulewizard.conflictRowUi
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

/*
 * Book labour (slice S7): iOS BookLabourFlowView.swift, opened from Daily Overview's "Book labour" capsules. The words,
 * order and states are the iPhone's; what is shown is [BookLabourModel]'s, every answer the rulebook's.
 */

/** What the screen's controls do (one bundle, so the content can be hosted in tests). */
data class BookLabourActions(
    val onBack: () -> Unit = {},
    val onPerson: (String) -> Unit = {},
    val onMultiSelect: () -> Unit = {},
    val onSelectAll: () -> Unit = {},
    val onUntick: (String) -> Unit = {},
    val onContinue: () -> Unit = {},
    val onOther: () -> Unit = {},
    val onJobs: (smallWorks: Boolean) -> Unit = {},
    val onSearch: (String) -> Unit = {},
    /** Book yourself in's first page: typed in its box. */
    val onPlaceSearch: (String) -> Unit = {},
    val onLocation: (String) -> Unit = {},
    val onJob: (String) -> Unit = {},
    val onSlot: (String) -> Unit = {},
    val onCustom: () -> Unit = {},
    /** Book yourself in: a row of "My projects and small works". */
    /** The job's id, and whether it is a small work. */
    val onManagedJob: (String, Boolean) -> Unit = { _, _ -> },
    /** The clock page (one operative on a job). */
    val onClockQuick: (String) -> Unit = {},
    val onClockField: (TimeField) -> Unit = {},
    val onClockStart: (Int) -> Unit = {},
    val onClockEnd: (Int) -> Unit = {},
    val onClockBreak: (Boolean) -> Unit = {},
    val onClockSave: () -> Unit = {},
    val onClockAdvanced: () -> Unit = {},
    /** Book yourself in's hours page. */
    val onHoursSlot: (String) -> Unit = {},
    val onHoursField: (TimeField) -> Unit = {},
    val onHoursStart: (Int) -> Unit = {},
    val onHoursEnd: (Int) -> Unit = {},
    val onHoursRate: (Double) -> Unit = {},
    val onHoursSave: () -> Unit = {},
)

@Composable
fun BookLabourScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: BookLabourViewModel,
    dayKey: String,
    onClose: () -> Unit,
    /** My Schedule's "Book yourself in" (iOS `ManagerSelfBookingLocationPickerSheet`) instead of Book labour. */
    selfBooking: Boolean = false,
    /** Book yourself in: every day to book ("Book more than one day"), sorted; [dayKey] is the first. */
    dayKeys: List<String> = listOf(dayKey),
    /** The people a warning named, listed first. */
    focusedUserIds: List<String> = emptyList(),
    /** The page this is drawn on, to know when it has closed ([us.projectplanner.android.ui.nav.OpenPages]). */
    page: Page? = null,
) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(session, dayKey, dayKeys, visit) { viewModel.open(session, shared, dayKey, visit, selfBooking, dayKeys, focusedUserIds, shared.openPages.isOpen(page)) }
    val shown by viewModel.visit.collectAsStateWithLifecycle()
    val model by viewModel.model.collectAsStateWithLifecycle()
    viewModel.asking.collectAsStateWithLifecycle()
    WhenClosed(viewModel.closed, viewModel::closeHandled) { onClose() }
    val m = model.takeIf { shown == visit }
    if (m == null) {
        BookLabourContent(BookLabourUi.Loading, BookLabourActions(onBack = onClose), selfBooking)
        return
    }
    val ui by m.ui.collectAsStateWithLifecycle()
    val check by m.check.collectAsStateWithLifecycle()
    val alert by m.alert.collectAsStateWithLifecycle()
    val sheet by m.sheet.collectAsStateWithLifecycle()
    val second by m.secondBooking.collectAsStateWithLifecycle()
    val breakAsk by m.breakAsk.collectAsStateWithLifecycle()
    val hoursAsk by m.hoursAsk.collectAsStateWithLifecycle()
    BackHandler(onBack = m::back)
    Box(Modifier.fillMaxSize()) {
        UnderAnotherPage(covered = sheet != null) {
            BookLabourContent(
                ui,
                BookLabourActions(
                    onBack = m::back,
                    onPerson = m::tapPerson,
                    onMultiSelect = m::toggleMultiSelect,
                    onSelectAll = m::selectAll,
                    onUntick = m::untick,
                    onContinue = m::continueWithSelected,
                    onOther = m::openOther,
                    onJobs = m::openJobs,
                    onSearch = m::search,
                    onPlaceSearch = m::placeSearch,
                    onLocation = m::pickLocation,
                    onJob = m::pickJob,
                    onSlot = m::pickSlot,
                    onCustom = m::openCustom,
                    onManagedJob = m::pickManagedJob,
                    onClockQuick = m::clockQuick,
                    onClockField = m::clockField,
                    onClockStart = m::clockStart,
                    onClockEnd = m::clockEnd,
                    onClockBreak = m::clockBreak,
                    onClockSave = m::clockSave,
                    onClockAdvanced = m::clockAdvanced,
                    onHoursSlot = m::hoursSlot,
                    onHoursField = m::hoursField,
                    onHoursStart = m::hoursStart,
                    onHoursEnd = m::hoursEnd,
                    onHoursRate = m::hoursRate,
                    onHoursSave = m::hoursSave,
                ),
                selfBooking,
            )
        }
        // The Hours sheet over the screen (iOS `pickCustomManager`).
        sheet?.let { WizardHoursSheetHost(it) }
    }
    check?.let { c ->
        CheckDaysSheet(
            CheckDaysUi(
                heading = c.heading,
                rows = c.rows.map { conflictRowUi(it) },
                decisions = c.decisions,
                canBook = c.canBook,
                replaceEnabled = c.replaceEnabled,
                replaceLabel = c.replaceLabel,
                replaceHelp = c.replaceHelp,
                replaceChosenText = c.replaceChosenText,
                bookedLegend = c.bookedLegend,
            ),
            onDecide = m::decide,
            onBook = m::bookChecked,
            onCancel = m::cancelCheck,
        )
    }
    second?.let { SecondBookingDialog(it, onAdd = m::confirmSecondBooking, onCancel = m::cancelSecondBooking) }
    breakAsk?.let { BreakWarningDialog(it, onSave = m::confirmBreak, onBack = m::cancelBreak) }
    hoursAsk?.let { BreakWarningSheet(it.warning, it.timeline, onKeepBreak = m::hoursKeepBreak, onPayFullDay = m::hoursPayFullDay, onGoBack = m::hoursGoBack) }
    BookLabourAlertHost(alert, onDone = m::alertDone)
}

/**
 * Book yourself in's "Another booking this day" (iOS `MyScheduleView` `confirmationDialog`): the rulebook's title and
 * message (`secondBookingPrompt`), "Add booking" and "Cancel" (`SECOND_BOOKING_ADD_LABEL` / `_CANCEL_LABEL`).
 */
@Composable
internal fun SecondBookingDialog(ask: SecondBookingAskUi, onAdd: () -> Unit, onCancel: () -> Unit) {
    if (LocalAppLockCovering.current) return
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(ask.title) },
        text = { Text(ask.message, modifier = Modifier.testTag("managerScheduleContent.secondBookingMessage")) },
        confirmButton = {
            TextButton(onClick = onAdd, modifier = Modifier.testTag("managerScheduleContent.addBooking")) { Text(ask.addLabel) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("managerScheduleContent.cancel")) { Text(ask.cancelLabel) }
        },
        modifier = Modifier.testTag("managerScheduleContent.secondBooking"),
    )
}

/** The clock page's "Unpaid break" (iOS `breakWarningPrompt`): the rulebook's `customHoursBreakWarning` words. */
@Composable
internal fun BreakWarningDialog(message: String, onSave: () -> Unit, onBack: () -> Unit) {
    if (LocalAppLockCovering.current) return
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text(stringResource(R.string.book_labour_break_title)) },
        text = { Text(message, modifier = Modifier.testTag("bookLabourFlow.breakWarning.message")) },
        confirmButton = {
            TextButton(onClick = onSave, modifier = Modifier.testTag("bookLabourFlow.breakWarning.save")) { Text(stringResource(R.string.book_labour_break_save)) }
        },
        dismissButton = {
            TextButton(onClick = onBack, modifier = Modifier.testTag("bookLabourFlow.breakWarning.back")) { Text(stringResource(R.string.book_labour_break_back)) }
        },
        modifier = Modifier.testTag("bookLabourFlow.breakWarning"),
    )
}

/** The alerts over the screen, one at a time (iOS "Could not book" and the save's outcome). */
@Composable
internal fun BookLabourAlertHost(alert: BookLabourAlert?, onDone: (Boolean) -> Unit) {
    if (alert == null || LocalAppLockCovering.current) return
    if (alert is BookLabourAlert.Outcome) return BookingSaveOutcomeAlert(alert.report.outcome) { closes -> onDone(closes) }
    val couldNot = stringResource(R.string.book_labour_could_not_book)
    val (title, message) = when (alert) {
        is BookLabourAlert.NoOperative -> couldNot to stringResource(if (alert.one) R.string.book_labour_no_operative_one else R.string.book_labour_no_operative_some)
        is BookLabourAlert.Blocked -> couldNot to stringResource(R.string.book_labour_blocked, alert.names.joinToString(", "), alert.message)
        BookLabourAlert.BlocksUnavailable -> couldNot to stringResource(R.string.book_labour_blocks_unavailable)
        BookLabourAlert.StillLoading -> couldNot to stringResource(R.string.book_labour_still_loading)
        is BookLabourAlert.ReplaceWarning -> stringResource(R.string.booking_deleted) to alert.message
        BookLabourAlert.RulesUnavailable -> couldNot to stringResource(R.string.engine_failed)
        // iOS's "Choose days" alert (`weekendMixMessage`), with the rulebook's words.
        is BookLabourAlert.DaysRefused -> stringResource(R.string.schedule_choose_days) to alert.message
        is BookLabourAlert.Outcome -> return
    }
    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text(title) },
        text = { Text(message, modifier = Modifier.testTag("bookLabourFlow.alertMessage")) },
        confirmButton = { TextButton(onClick = { onDone(false) }, modifier = Modifier.testTag("bookLabourFlow.ok")) { Text(stringResource(R.string.ok)) } },
        modifier = Modifier.testTag("bookLabourFlow.alert"),
    )
}

@Composable
internal fun BookLabourContent(ui: BookLabourUi, actions: BookLabourActions, selfBooking: Boolean = false) {
    val state: PageState<BookLabourUi.Ready> = when (ui) {
        is BookLabourUi.Ready -> PageState.Ready(ui, ui.offline)
        BookLabourUi.RulesUnavailable -> PageState.RulesUnavailable
        BookLabourUi.Loading, BookLabourUi.NotAllowed, BookLabourUi.NoAccess -> PageState.Loading
    }
    val ready = ui as? BookLabourUi.Ready
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) {
            PPPage(
                title = stringResource(if (selfBooking) R.string.book_yourself_title else R.string.book_labour_title),
                tag = "bookLabourFlow",
                onBack = actions.onBack,
                // iOS opens Book yourself in as a sheet with the system's bar: its title, no figures.
                systemBar = selfBooking,
                header = { ready?.takeUnless { selfBooking }?.let { Band(it) } },
            ) {
                if (ui == BookLabourUi.NotAllowed) {
                    item { StateCard(Icons.Rounded.Lock, stringResource(R.string.jobgrid_locked_title), stringResource(R.string.jobgrid_locked), "bookLabourFlow.notAllowed") }
                } else if (ui == BookLabourUi.NoAccess) {
                    item { StateCard(Icons.Rounded.VisibilityOff, stringResource(R.string.book_labour_no_access_title), stringResource(R.string.book_labour_no_access_message), "bookLabourFlow.noAccess") }
                } else stateItems(state, "bookLabourFlow") { r ->
                    when (val step = r.step) {
                        BookLabourStep.People -> peopleItems(r, actions)
                        BookLabourStep.Destination -> if (r.selfBooking) selfPickerItems(r, actions) else {
                            item { PartyCard(r) }
                            item { BookTo(r, selected = null, actions) }
                            item { OtherNoteText(r) }
                        }
                        BookLabourStep.Other -> {
                            if (r.locations.isEmpty()) {
                                item { StateCard(Icons.Rounded.Tune, stringResource(R.string.book_labour_no_locations_title), stringResource(R.string.book_labour_no_locations_message), "bookLabourFlow.noLocations") }
                            } else {
                                item { PartyCard(r) }
                                item { BookTo(r, selected = BookToColumn.OTHER, actions) }
                                item { GroupTitle(stringResource(R.string.book_labour_select_location)) }
                                item { LocationList(r, actions) }
                            }
                        }
                        is BookLabourStep.Jobs -> jobItems(r, step.smallWorks, actions)
                        is BookLabourStep.Slot -> if (r.selfBooking) r.hours?.let { bookYourselfHoursItems(r, it, actions) } else {
                            item { PartyCard(r) }
                            item { SlotCard(r, actions) }
                        }
                        is BookLabourStep.Clock -> r.clock?.let { clock ->
                            item { PartyCard(r) }
                            item { ClockHeader(r, clock) }
                            if (clock.quickSlots.isNotEmpty()) item { ClockQuick(r, clock, actions) }
                            item { ClockCard(r, clock, actions) }
                            item {
                                SlotButton(
                                    stringResource(R.string.book_labour_advanced_editor),
                                    enabled = !r.saving,
                                    tag = "bookLabourFlow.advancedEditor",
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                    onClick = actions.onClockAdvanced,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (ready != null && ready.step == BookLabourStep.People && ready.multiSelect && ready.list == BookLabourList.LIST) {
            ContinueBar(ready, actions)
        }
    }
}

// MARK: - Band

@Composable
private fun Band(r: BookLabourUi.Ready) {
    // iOS `bookLabourBand` (BookLabourFlowView.swift:729–741): the day on every step; the figures over the list of people.
    NavyPageTitle(r.dayLine, "bookLabourFlow", Modifier.padding(top = 8.dp))
    if (r.step != BookLabourStep.People || r.list != BookLabourList.LIST) return
    NavyStats(
        listOfNotNull(
            NavyStat("${r.people.size}", stringResource(R.string.book_labour_stat_unbooked), "bookLabourFlow.stat.unbooked", tint = PPFamily.Alert.top),
            if (r.coverCount > 0) NavyStat("${r.coverCount}", stringResource(R.string.book_labour_stat_half_day), "bookLabourFlow.stat.halfDay", tint = PPColor.WarningAmber) else null,
        ),
        Modifier.padding(top = 14.dp), compact = true,
    )
}

// MARK: - Step 1

private fun androidx.compose.foundation.lazy.LazyListScope.peopleItems(r: BookLabourUi.Ready, actions: BookLabourActions) {
    when (r.list) {
        BookLabourList.EMPTY -> item {
            if (r.unread != null) NotReadCard(r.unread, "bookLabourFlow")
            else StateCard(Icons.Rounded.CheckCircleOutline, stringResource(R.string.book_labour_empty_title), stringResource(R.string.book_labour_empty_message), "bookLabourFlow.empty")
        }
        BookLabourList.LIST -> {
            item { PeopleCard(r, actions) }
            item {
                Text(
                    stringResource(if (r.multiSelect) R.string.book_labour_hint_multi else R.string.book_labour_hint_single),
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.Ink2,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeopleCard(r: BookLabourUi.Ready, actions: BookLabourActions) {
    PPCard(tag = "bookLabourFlow.people") {
        // Beside the title as iOS, or under it when large text leaves no room (look only).
        TextThenControls(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
            centred = false,
            text = {
                Column {
                    Text(stringResource(if (r.multiSelect) R.string.book_labour_select_people else R.string.book_labour_select_person), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    Text(stringResource(R.string.book_labour_day_count, r.dayLine, r.people.size), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                }
            },
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (r.multiSelect && r.people.isNotEmpty()) {
                    Capsule(stringResource(if (r.allSelected) R.string.book_labour_clear else R.string.book_labour_select_all), on = false, tag = "bookLabourFlow.selectAll", onClick = actions.onSelectAll)
                }
                if (r.people.isNotEmpty()) {
                    Capsule(
                        stringResource(if (r.multiSelect) R.string.book_labour_multi_on else R.string.book_labour_multi),
                        on = r.multiSelect,
                        tag = "bookLabourFlow.button",
                        icon = if (r.multiSelect) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        description = stringResource(if (r.multiSelect) R.string.book_labour_multi_off_label else R.string.book_labour_multi),
                        onClick = actions.onMultiSelect,
                    )
                }
            }
        }
        r.people.forEachIndexed { i, person ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = PPInk.Line)
            PersonRow(person, r.multiSelect, actions)
        }
    }
}

@Composable
private fun Capsule(text: String, on: Boolean, tag: String, icon: ImageVector? = null, description: String? = null, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clip(CircleShape)
            .background(if (on) PPColor.Brand else PPColor.Brand.copy(alpha = 0.12f))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .testTag(tag),
    ) {
        if (icon != null) Icon(icon, null, tint = if (on) Color.White else PPInk.Blue, modifier = Modifier.size(16.dp).padding(end = 2.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else PPInk.BlueText)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonRow(person: BookLabourPersonUi, multiSelect: Boolean, actions: BookLabourActions) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clickable(role = if (multiSelect) Role.Checkbox else Role.Button) { actions.onPerson(person.userId) }
            .semantics { if (multiSelect) selected = person.ticked }
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("bookLabourFlow.row.${person.userId}"),
    ) {
        if (multiSelect) {
            Icon(
                if (person.ticked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                null,
                tint = if (person.ticked) PPColor.Brand else PPInk.Ink3,
                modifier = Modifier.padding(end = 10.dp).size(24.dp),
            )
        }
        PersonAvatar(person.name, person.labour)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(person.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                person.roleChips.forEach { SmallChip(it, PPInk.BlueTint, PPInk.BlueText) }
                person.trade?.let { SmallChip(it, PPInk.VioletTint, PPInk.VioletText) }
                // The status chip sits with the others (not at the row's end), so the name keeps the row's width
                // under large text on a small phone.
                val cover = person.leaveCover != null
                SmallChip(
                    stringResource(if (cover) R.string.book_labour_chip_half_day else R.string.book_labour_chip_unbooked),
                    if (cover) PPInk.AmberTint else PPInk.RedTint,
                    if (cover) PPInk.AmberText else PPInk.RedText,
                )
            }
            person.leaveCover?.line?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, modifier = Modifier.testTag("bookLabourFlow.cover.${person.userId}"))
            }
        }
        if (!multiSelect) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3)
    }
}

/** iOS `bookLabourAvatar`: blue for people booked onto jobs as operatives, purple otherwise. */
@Composable
private fun PersonAvatar(name: String, labour: Boolean) {
    Avatar(name, size = 38.dp, background = if (labour) PPInk.Blue else PPInk.Violet, initials = nameInitials(name))
}

@Composable
private fun SmallChip(text: String, background: Color, ink: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = ink,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(background).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun ContinueBar(r: BookLabourUi.Ready, actions: BookLabourActions) {
    Column(
        Modifier.fillMaxWidth().background(PPInk.Card).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp).testTag("bookLabourFlow.continueBar"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (r.selectedCount == 0) stringResource(R.string.book_labour_none_selected) else stringResource(R.string.book_labour_selected_count, r.selectedCount),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = PPInk.Ink2,
        )
        val blocks = r.continueBlocks
        if (blocks == null) {
            Text(stringResource(R.string.book_labour_blocks_unavailable), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("bookLabourFlow.blocksUnavailable"))
        } else if (blocks.isNotEmpty()) {
            MultiPersonBlocks(blocks.map { BlockUi(it.personKey, it.name, "", it.message) }, r.removeLabel, actions.onUntick)
        }
        Button(
            onClick = actions.onContinue,
            enabled = r.continueEnabled,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PPColor.Brand, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("bookLabourFlow.continue"),
        ) {
            Text(
                if (r.selectedCount == 0) stringResource(R.string.book_labour_continue) else stringResource(R.string.book_labour_continue_count, r.selectedCount),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

// MARK: - Book yourself in

/** A list's corners: iOS's `ManagerSelfBookingLocationPickerSheet` draws 12, Book labour `PPMetrics.cardRadius`. */
private fun listRadius(r: BookLabourUi.Ready): Dp = if (r.selfBooking) 12.dp else 22.dp

/**
 * Book yourself in's first page (iOS `ManagerSelfBookingLocationPickerSheet`, `MyScheduleView.swift:2296–2373`): the day,
 * the search box, "Company locations" (`enabledScheduleLocations`, only when `canBookOtherLocationsFor` allows), "My
 * projects and small works" (the bookable jobs `isJobManager` says the viewer manages) and "Jobs" (Projects / Small works,
 * each "2 active", opening the searchable list). `selfBookingPlaceSearch` says what the search keeps of each; the three
 * headings always stay. The rows and counts are the model's; nothing is decided here.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.selfPickerItems(r: BookLabourUi.Ready, actions: BookLabourActions) {
    item {
        Text(r.dayLine, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("bookYourself.day"))
    }
    item {
        // The words being typed live here: the page answers a moment later, and must not take a letter back.
        var typed by remember { mutableStateOf(r.placeSearch) }
        OutlinedTextField(
            value = typed,
            onValueChange = {
                typed = it
                actions.onPlaceSearch(it)
            },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            placeholder = { Text(r.placeSearchPlaceholder) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).spokenHint(r.placeSearchPlaceholder, typed).testTag("bookYourself.search"),
        )
    }
    item { GroupTitle(stringResource(R.string.book_yourself_company_locations)) }
    if (r.locations.isNotEmpty()) item { LocationList(r, actions) }
    item { GroupTitle(stringResource(R.string.book_yourself_my_jobs)) }
    r.ownJobsMessage?.let { message -> item { EmptyCard(message, "bookYourself.noMyJobs", radius = listRadius(r)) } }
    if (r.managedJobs.isNotEmpty()) item {
        PPCard(radius = listRadius(r), tag = "bookYourself.myJobs") {
            r.managedJobs.forEachIndexed { i, job ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = PPInk.Line)
                ListRow(
                    tag = "bookYourself.myJob.${job.id}",
                    onClick = { actions.onManagedJob(job.id, job.smallWorks) },
                    leading = {
                        if (job.smallWorks) IconTile(Icons.Rounded.Construction, PPInk.Amber, PPInk.AmberTint, size = 32.dp)
                        else IconTile(Icons.Rounded.Folder, PPInk.Green, PPInk.GreenTint, size = 32.dp)
                    },
                ) {
                    Text(job.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    job.client?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2) }
                }
            }
        }
    }
    item { GroupTitle(stringResource(R.string.book_yourself_jobs)) }
    item {
        PPCard(radius = listRadius(r), tag = "bookYourself.jobs") {
            ListRow(
                tag = "bookYourself.projects",
                onClick = { actions.onJobs(false) },
                leading = { IconTile(Icons.Rounded.Folder, PPInk.Green, PPInk.GreenTint, size = 32.dp) },
            ) {
                Text(stringResource(R.string.book_labour_projects), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(r.projectsCountText, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
            }
            HorizontalDivider(Modifier.padding(start = 16.dp), color = PPInk.Line)
            ListRow(
                tag = "bookYourself.smallWorks",
                onClick = { actions.onJobs(true) },
                leading = { IconTile(Icons.Rounded.Construction, PPInk.Amber, PPInk.AmberTint, size = 32.dp) },
            ) {
                Text(stringResource(R.string.book_labour_small_works), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(r.smallWorksCountText, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
            }
        }
    }
}

// MARK: - Party and Book to

@Composable
private fun PartyCard(r: BookLabourUi.Ready) {
    val people = r.party
    val title: String
    val subtitle: String
    when {
        people.size <= 1 -> {
            title = people.firstOrNull()?.name.orEmpty()
            subtitle = r.dayLine
        }
        people.size <= 3 -> {
            title = people.joinToString(", ") { it.name }
            subtitle = stringResource(R.string.book_labour_party_some, people.size, r.dayLine)
        }
        else -> {
            title = stringResource(R.string.book_labour_party_many_title, people.size)
            subtitle = stringResource(R.string.book_labour_party_many, people.take(2).joinToString(", ") { it.name }, people.size - 2, r.dayLine)
        }
    }
    PPCard(tag = "bookLabourFlow.party") {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            PersonAvatar(people.firstOrNull()?.name.orEmpty(), people.firstOrNull()?.labour == true)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, maxLines = 2)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 2)
            }
        }
    }
}

private enum class BookToColumn { OTHER, PROJECTS, SMALL_WORKS }

@Composable
private fun BookTo(r: BookLabourUi.Ready, selected: BookToColumn?, actions: BookLabourActions) {
    PPCard(tag = "bookLabourFlow.bookTo") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.book_labour_book_to), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            TilesOrStack(gap = 8.dp) {
                BookToCell(BookToColumn.OTHER, selected, r.otherEnabled, Modifier) { if (selected != BookToColumn.OTHER) actions.onOther() }
                BookToCell(BookToColumn.PROJECTS, selected, true, Modifier) { actions.onJobs(false) }
                BookToCell(BookToColumn.SMALL_WORKS, selected, true, Modifier) { actions.onJobs(true) }
            }
        }
    }
}

@Composable
private fun BookToCell(column: BookToColumn, selected: BookToColumn?, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val (icon, label, accent, tint) = when (column) {
        BookToColumn.OTHER -> Quad(Icons.Rounded.MoreHoriz, stringResource(R.string.book_labour_other), PPInk.Blue, PPInk.BlueTint)
        BookToColumn.PROJECTS -> Quad(Icons.Rounded.Folder, stringResource(R.string.book_labour_projects), PPInk.Green, PPInk.GreenTint)
        BookToColumn.SMALL_WORKS -> Quad(Icons.Rounded.Construction, stringResource(R.string.book_labour_small_works), PPInk.Amber, PPInk.AmberTint)
    }
    val on = selected == column
    val ink = if (on) accent else PPInk.Ink
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (on) tint else PPInk.SlateTint)
            .border(if (on) 1.5.dp else 0.5.dp, if (on) accent else PPInk.Line, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = on }
            .alpha(if (enabled) 1f else 0.45f)
            .padding(vertical = 10.dp, horizontal = 4.dp)
            .testTag("bookLabourFlow.${column.name.lowercase()}"),
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = ink, textAlign = TextAlign.Center)
    }
}

/**
 * The tiles side by side in equal widths (iOS's three columns) when each tile's longest word fits its share; otherwise
 * (large text on a small phone) stacked full width, so a word is never split. As [TextThenControls]. Look only, no rule.
 */
@Composable
internal fun TilesOrStack(gap: Dp, content: @Composable () -> Unit) {
    Layout(content) { tiles, constraints ->
        val width = constraints.maxWidth
        val gapPx = gap.roundToPx()
        val share = (width - gapPx * (tiles.size - 1)) / tiles.size
        val sideBySide = share > 0 && tiles.all { it.minIntrinsicWidth(Constraints.Infinity) <= share }
        if (sideBySide) {
            val height = tiles.maxOf { it.minIntrinsicHeight(share) }
            val placed = tiles.map { it.measure(Constraints.fixed(share, height)) }
            layout(width, height) { placed.forEachIndexed { i, tile -> tile.placeRelative(i * (share + gapPx), 0) } }
        } else {
            val placed = tiles.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
            layout(width, placed.sumOf { it.height } + gapPx * (placed.size - 1)) {
                var y = 0
                placed.forEach { tile -> tile.placeRelative(0, y); y += tile.height + gapPx }
            }
        }
    }
}

private data class Quad(val icon: ImageVector, val label: String, val accent: Color, val tint: Color)

@Composable
private fun OtherNoteText(r: BookLabourUi.Ready) {
    val note = when (r.otherNote) {
        OtherNote.NO_LOCATIONS -> R.string.book_labour_other_no_locations
        OtherNote.NOT_ALLOWED -> R.string.book_labour_other_not_allowed
        null -> return
    }
    Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).testTag("bookLabourFlow.otherNote"))
}

// MARK: - Other

@Composable
private fun LocationList(r: BookLabourUi.Ready, actions: BookLabourActions) {
    PPCard(radius = listRadius(r), tag = "bookLabourFlow.locations") {
        r.locations.forEachIndexed { i, location ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = PPInk.Line)
            // iOS `scheduleLocationPickVisuals`.
            val (icon, tint, background) = when (location.locationType) {
                "office" -> Triple(Icons.Rounded.Business, PPInk.Blue, PPInk.BlueTint)
                "working_from_home" -> Triple(Icons.Rounded.Home, PPInk.Green, PPInk.GreenTint)
                "site_survey" -> Triple(Icons.Rounded.LocationOn, PPInk.RedText, PPInk.RedTint)
                else -> Triple(Icons.Rounded.Place, PPInk.Amber, PPInk.AmberTint)
            }
            ListRow(
                tag = "bookLabourFlow.row.$i.pickOtherLocation",
                onClick = { actions.onLocation(location.id) },
                leading = { IconTile(icon, tint, background, size = 32.dp) },
            ) {
                Text(location.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                // iOS says so under the company's own places in Book yourself in only.
                if (r.selfBooking && location.locationType == "custom") {
                    Text(stringResource(R.string.book_yourself_custom_location), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
                }
            }
        }
    }
}

@Composable
private fun ListRow(tag: String, onClick: () -> Unit, leading: @Composable () -> Unit, content: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
    ) {
        leading()
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { content() }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3)
    }
}

// MARK: - Jobs

private fun androidx.compose.foundation.lazy.LazyListScope.jobItems(r: BookLabourUi.Ready, smallWorks: Boolean, actions: BookLabourActions) {
    if (r.jobsTotal == 0) {
        item {
            if (r.jobsUnread != null) NotReadCard(r.jobsUnread, "bookLabourFlow.jobs")
            else StateCard(
                if (smallWorks) Icons.Rounded.Construction else Icons.Rounded.FolderOpen,
                stringResource(if (smallWorks) R.string.book_labour_no_live_small_works else R.string.book_labour_no_live_projects),
                stringResource(R.string.book_labour_create_work),
                "bookLabourFlow.noJobs",
            )
        }
        return
    }
    item { PartyCard(r) }
    // Book yourself in reaches the list from its "Jobs" rows (iOS `ManagerSelfBookingJobListView`): no Book to tiles.
    if (!r.selfBooking) item { BookTo(r, selected = if (smallWorks) BookToColumn.SMALL_WORKS else BookToColumn.PROJECTS, actions) }
    item {
        // The other list (Projects, Small works) starts with nothing typed, as the model's.
        val typed = key(smallWorks) { rememberTypedText(r.search) }
        OutlinedTextField(
            value = typed.text,
            onValueChange = {
                typed.type(it)
                actions.onSearch(it)
            },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            placeholder = { Text(stringResource(if (smallWorks) R.string.book_labour_search_small_works else R.string.book_labour_search_projects)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).spokenHint(stringResource(if (smallWorks) R.string.book_labour_search_small_works else R.string.book_labour_search_projects), typed.text).testTag("bookLabourFlow.search"),
        )
    }
    item { GroupTitle(stringResource(if (smallWorks) R.string.book_labour_active_small_works else R.string.book_labour_active_projects, r.jobs.size)) }
    item {
        if (r.selfBooking) {
            // iOS `ManagerSelfBookingJobListView`: each job on a card of its own, corners of 12.
            Column(Modifier.testTag("bookLabourFlow.jobs")) {
                if (r.jobs.isEmpty()) PPCard(radius = 12.dp) { NoMatches() }
                r.jobs.forEach { job -> PPCard(radius = 12.dp, tag = "bookLabourFlow.jobCard.${job.id}") { JobRow(job, smallWorks, actions) } }
            }
        } else PPCard(tag = "bookLabourFlow.jobs") {
            if (r.jobs.isEmpty()) NoMatches()
            r.jobs.forEachIndexed { i, job ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = PPInk.Line)
                JobRow(job, smallWorks, actions)
            }
        }
    }
}

@Composable
private fun NoMatches() = Text(
    stringResource(R.string.book_labour_no_matches),
    style = MaterialTheme.typography.bodyMedium,
    fontWeight = FontWeight.Medium,
    color = PPInk.Ink2,
    textAlign = TextAlign.Center,
    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp).testTag("bookLabourFlow.noMatches"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JobRow(job: BookLabourJobUi, smallWorks: Boolean, actions: BookLabourActions) {
    ListRow(
        tag = "bookLabourFlow.job.${job.id}",
        onClick = { actions.onJob(job.id) },
        leading = {
            if (smallWorks) IconTile(Icons.Rounded.Construction, PPInk.Amber, PPInk.AmberTint, size = 32.dp)
            else IconTile(Icons.Rounded.Folder, PPInk.Green, PPInk.GreenTint, size = 32.dp)
        },
    ) {
        // Side by side as iOS; the site name moves under a long job number, and a number wider than the row is drawn
        // smaller, rather than split mid-word (look only).
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                job.jobNumber, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = if (smallWorks) PPInk.AmberText else PPInk.BlueText,
                autoSize = WholeWordsAutoSize(MaterialTheme.typography.bodyMedium.fontSize, minScale = 1f, lines = Int.MAX_VALUE),
            )
            Text(job.siteName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
        }
        (job.client ?: job.locality)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2) }
    }
}

// MARK: - Slot

@Composable
private fun SlotCard(r: BookLabourUi.Ready, actions: BookLabourActions) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        r.placeTitle?.let { Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("bookLabourFlow.place")) }
        Text(r.dayLine, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        r.weekendNotes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, modifier = Modifier.padding(top = 4.dp).testTag("bookLabourFlow.weekendNote")) }
    }
    PPCard(tag = "bookLabourFlow.slots") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.book_labour_select_slot), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            if (r.slots.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    r.slots.forEach { slot ->
                        SlotButton(slotLabel(slot.value), enabled = slot.enabled && !r.saving, tag = "bookLabourFlow.row.${slot.value}.pickSlotManager", modifier = Modifier.weight(1f)) { actions.onSlot(slot.value) }
                    }
                }
            }
            SlotButton(stringResource(R.string.book_labour_custom), enabled = !r.saving, tag = "bookLabourFlow.custom", modifier = Modifier.fillMaxWidth(), onClick = actions.onCustom)
        }
    }
}

/** iOS `ManagerTimeSlot.displayName`: "FULL DAY", "AM", "PM"; anything else as the rulebook words it. */
@Composable
internal fun slotLabel(value: String): String = when (value) {
    WizardSlot.FULL_DAY -> stringResource(R.string.book_labour_slot_full_day)
    "AM" -> stringResource(R.string.book_labour_slot_am)
    "PM" -> stringResource(R.string.book_labour_slot_pm)
    else -> value
}

@Composable
private fun SlotButton(text: String, enabled: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = PPInk.BlueText,
        textAlign = TextAlign.Center,
        modifier = modifier
            // Faded first, so the fill and the border fade with the words when the button is off.
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(12.dp))
            .background(PPInk.BlueTint)
            .border(0.5.dp, PPInk.Blue.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 12.dp, horizontal = 4.dp)
            .testTag(tag),
    )
}

// MARK: - The clock page (one operative on a job)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClockHeader(r: BookLabourUi.Ready, clock: BookLabourClockUi) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("bookLabourFlow.clock.job")) {
        // The site name moves under a long job number rather than split mid-word (look only).
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (clock.jobNumber.isNotBlank()) Text(clock.jobNumber, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.BlueText)
            if (clock.siteName.isNotBlank()) Text(clock.siteName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        }
        Text(r.dayLine, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        r.weekendNotes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, modifier = Modifier.padding(top = 4.dp).testTag("bookLabourFlow.weekendNote")) }
    }
}

/** "Quick options": the rulebook's quick buttons ("Full day"). */
@Composable
private fun ClockQuick(r: BookLabourUi.Ready, clock: BookLabourClockUi, actions: BookLabourActions) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.book_labour_quick_options), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            clock.quickSlots.forEach { slot ->
                SlotButton(slot.label, enabled = !r.saving, tag = "bookLabourFlow.quick.${slot.key}", modifier = Modifier.weight(1f)) { actions.onClockQuick(slot.key) }
            }
        }
    }
}

/** "Custom hours": Start and End, "No break on this booking", the hours lines, Save booking and Advanced editor. */
@Composable
private fun ClockCard(r: BookLabourUi.Ready, clock: BookLabourClockUi, actions: BookLabourActions) {
    PPCard(tag = "bookLabourFlow.clock") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.book_labour_custom_hours), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            TilesOrStack(gap = 8.dp) {
                TimeTile(stringResource(R.string.book_labour_start), clock.start, clock.openField == TimeField.START, "bookLabourFlow.start", Modifier) {
                    actions.onClockField(TimeField.START)
                }
                TimeTile(stringResource(R.string.book_labour_end), clock.end, clock.openField == TimeField.END, "bookLabourFlow.end", Modifier) {
                    actions.onClockField(TimeField.END)
                }
            }
            clock.openField?.let { field ->
                val start = field == TimeField.START
                QuarterHourWheels(
                    title = stringResource(if (start) R.string.book_labour_start else R.string.book_labour_end),
                    minutes = if (start) clock.startMinutes else clock.endMinutes,
                    onChange = if (start) actions.onClockStart else actions.onClockEnd,
                    tagPrefix = if (start) "clockStart" else "clockEnd",
                    offersMidnight = !start && clock.midnightFinish,
                )
            }
            if (clock.showBreakToggle) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .toggleable(value = clock.breakRemoved, role = Role.Switch, onValueChange = actions.onClockBreak)
                        .heightIn(min = 48.dp)
                        .testTag("bookLabourFlow.noBreakOnThisBooking"),
                ) {
                    Text(stringResource(R.string.book_labour_no_break), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    PPSwitch(checked = clock.breakRemoved, onCheckedChange = null)
                }
            }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RevampColors.Surface)
                    .border(0.5.dp, RevampColors.Border, RoundedCornerShape(10.dp)).padding(10.dp).testTag("bookLabourFlow.breakdown"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(R.string.book_labour_breakdown), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                // `personDayHours`' lines as the rulebook words them: Existing booked (muted), New booking (green), Total booked.
                clock.lines.forEach { line ->
                    val colour = when (line.key) {
                        "new" -> RevampColors.ActiveGreen
                        "total" -> RevampColors.Ink
                        else -> RevampColors.Muted
                    }
                    Text("${line.label}: ${line.value}", style = MaterialTheme.typography.bodySmall, fontWeight = if (line.key == "total") FontWeight.Medium else FontWeight.Normal, color = colour, modifier = Modifier.testTag("bookLabourFlow.line.${line.key}"))
                }
                clock.breakdown?.let { HoursBreakdownCard(it) }
                clock.shortfall?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = RevampColors.UpcomingAmber, modifier = Modifier.testTag("booking.shortfall")) }
            }
            Text(
                stringResource(R.string.book_labour_save_booking),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
                    // Faded first, so the blue fill fades too when Save booking is off.
                    .alpha(if (clock.saveEnabled && !r.saving) 1f else 0.5f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(RevampColors.BlueFill)
                    .clickable(enabled = clock.saveEnabled && !r.saving, role = Role.Button, onClick = actions.onClockSave)
                    .heightIn(min = 48.dp)
                    .padding(vertical = 12.dp, horizontal = 4.dp)
                    .testTag("bookLabourFlow.saveBooking"),
            )
        }
    }
}

// MARK: - States

@Composable
private fun StateCard(icon: ImageVector, title: String, message: String, tag: String) = PPCard {
    // iOS `bookLabourStatePage` (BookLabourFlowView.swift:718–727): the state centred in a card at least 220 tall.
    Box(Modifier.fillMaxWidth().heightIn(min = 220.dp), contentAlignment = Alignment.Center) { UnavailableNotice(icon, title, tag, detail = message) }
}
