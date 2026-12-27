package us.projectplanner.android.ui.deadlines

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Domain
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Report
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.ViewTimeline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import us.projectplanner.android.R
import us.projectplanner.android.data.DeadlineLink
import us.projectplanner.android.data.DeadlineLinks
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.DeadlineHistoryLine
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.ui.components.AttachedRow
import us.projectplanner.android.ui.components.BesideOrUnder
import us.projectplanner.android.ui.components.DashedRing
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.FieldRow
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.HeaderChip
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.IosRowChevron
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.OnNavyCircleButton
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.StartTitleStyle
import us.projectplanner.android.ui.components.TitleTileIcon
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.record
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.filereport.FileReportDialog
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportTarget
import us.projectplanner.android.ui.filereport.rememberFileReports
import us.projectplanner.android.ui.files.AttachAuditSheet
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.rememberAttachmentPicker
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.site.HS
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest

private fun DeadlinesUi.pageState(): PageState<DeadlinesUi.Ready> = when (this) {
    DeadlinesUi.Loading -> PageState.Loading
    DeadlinesUi.RulesUnavailable, DeadlinesUi.NotFound -> PageState.RulesUnavailable
    is DeadlinesUi.Unread -> PageState.RecordUnread(why)
    is DeadlinesUi.Ready -> PageState.Ready(this, offline, unread, missing)
}

/**
 * [c]'s form, Reschedule page and alert over the page they were opened from; [page] is drawn when neither is open, as it was
 * left: scrolled, searched and with what was open, as under the iPhone's sheets (`DLDeadlinesScreen`, `DLDeadlineDetailScreen`).
 */
@Composable
internal fun DeadlineEditHost(c: DeadlineEditController?, page: @Composable () -> Unit) {
    // Before the form's picker: a file picked behind it needs the form open (known issue #810).
    val unreadable = stringResource(R.string.pay_claims_file_unreadable)
    if (c != null) KeepFilledForm(now = c::kept, reopen = { c.bringBack(it, unreadable) })
    val form = c?.form?.collectAsStateWithLifecycle()?.value
    val move = c?.reschedule?.collectAsStateWithLifecycle()?.value
    val alert = c?.alert?.collectAsStateWithLifecycle()?.value
    PageUnderSheet(covered = form != null || move != null, page)
    when {
        c != null && form != null -> {
            BackHandler(onBack = c::closeForm)
            val picker = rememberAttachmentPicker(c::bringFile, c::mayPick, c::pickFile, c::pickFailed)
            var auditing by rememberSaveable { mutableStateOf(false) }
            DeadlineFormContent(form, c::closeForm, c::change, c::toggleStart, c::refreshForm, c::saveForm, onFile = picker.files, onAudit = if (c.audits == null) null else ({ auditing = true }), fileComing = c.fileComing.collectAsStateWithLifecycle().value, onStopWaiting = c::stopWaiting, onAddDue = c::addDue, onClearDue = c::clearDue)
            if (auditing) c.audits?.let { audits ->
                AttachAuditSheet(audits.collectAsStateWithLifecycle().value, form.siteAudit?.id, stringResource(R.string.attach_audit_deadline_note), c::pickAudit) { auditing = false }
            }
        }
        c != null && move != null -> {
            BackHandler(onBack = c::closeReschedule)
            DeadlineRescheduleContent(move, c::closeReschedule, c::pickDay, c::pickReason, c::changeNote, c::refreshReschedule, c::confirmReschedule)
        }
    }
    if (c?.opening?.collectAsStateWithLifecycle()?.value == true) OpeningForm(c::stopOpening)
    if (c != null && alert != null) DeadlineAlertDialog(alert, c::dismissAlert, c::retryAlert)
}

/** "Loading…" once a form takes longer than a moment to open: it waits for the company's lists. Back opens nothing. */
@Composable
private fun OpeningForm(onStop: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(400)
        shown = true
    }
    if (shown) Dialog(onStop, DialogProperties(dismissOnClickOutside = false)) { Surface(shape = RoundedCornerShape(16.dp), color = PPInk.Card) { LoadingRow("deadlineForm") } }
}

@Composable
fun DeadlinesScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: DeadlinesViewModel,
    jobId: String,
    kind: String,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    DeadlineEditHost(controller) { DeadlinesContent(ui, onBack, viewModel::choose, onOpen, onAdd = { controller?.openNew() }) }
}

/**
 * A job's Deadlines (iOS `DLDeadlinesScreen`): the summary and tabs, the search, Filter and grouping, then the sections or
 * the six week view. All of it is `deadlineList`'s answer to what the person chose.
 */
@Composable
internal fun DeadlinesContent(ui: DeadlinesUi, onBack: () -> Unit, onChoose: (DeadlineListChoices) -> Unit, onOpen: (String) -> Unit, onAdd: () -> Unit = {}) {
    val ready = ui as? DeadlinesUi.Ready
    var timeline by rememberSaveable { mutableStateOf(false) }
    var filtering by rememberSaveable { mutableStateOf(false) }
    var closed by rememberSaveable { mutableStateOf(false) }
    // What is typed shows at once; the list follows when the rulebook has answered.
    var search by rememberSaveable { mutableStateOf("") }
    val choose: (DeadlineListChoices) -> Unit = { next -> search = next.search; onChoose(next) }
    // Android closed the app meanwhile: the box still has its words, the list has started again, so it is asked for them.
    LaunchedEffect(ready != null) {
        val asked = ready?.list?.filters?.choices ?: return@LaunchedEffect
        if (search.isNotEmpty() && asked.search != search) onChoose(asked.copy(search = search))
    }
    PPPage(
        title = stringResource(R.string.deadlines_title),
        tag = "deadlines",
        startTitle = StartTitleStyle.Bar,
        glassBack = true,
        onBack = onBack,
        subtitle = ready?.subtitle?.takeIf { it.isNotBlank() },
        actions = {
            if (ready != null) {
                OnNavyCircleButton(
                    36.dp, "deadlines.mode", { timeline = !timeline }, stringResource(if (timeline) R.string.deadlines_show_list else R.string.deadlines_show_timeline),
                    if (timeline) Icons.AutoMirrored.Rounded.List else Icons.Rounded.ViewTimeline, 20.dp,
                )
                if (ready.canManage) {
                    Spacer(Modifier.width(8.dp))
                    OnNavyCircleButton(36.dp, "deadlines.add", onAdd, ready.words["addDeadline"].orEmpty(), Icons.Rounded.Add, 22.dp)
                }
            }
        },
        header = {
            if (ready != null) {
                val list = ready.list
                val tab = list.filters.choices.tab ?: list.tabs.firstOrNull()?.first
                // iOS `DLNavyContextHeader` (DLScreens.swift:1470–1495): "P-104 · Project", the site's name and the calendar tile.
                NavyPageTitle(
                    ready.jobName, "deadlines", Modifier.padding(top = 4.dp),
                    eyebrow = stringResource(if (ready.smallWorks) R.string.hs_kind_small_work else R.string.hs_kind_project).let { kind ->
                        ready.jobNumber.takeIf(String::isNotBlank)?.let { stringResource(R.string.hs_eyebrow, it, kind) } ?: kind
                    },
                    tile = TitleTileIcon(Icons.Rounded.Event, PPFamily.Plan, 40.dp),
                )
                // "0 of 0 complete" and "All 0" would be a guess while the deadlines were not read.
                if (ready.unread == null) {
                    Text(
                        list.summary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary,
                        modifier = Modifier.padding(top = 12.dp).testTag("deadlines.summary"),
                    )
                    Row(Modifier.padding(top = 12.dp).selectableGroup().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        list.tabs.forEach { (key, label, count) ->
                            HeaderChip(stringResource(R.string.job_tasks_pill_count, label, count), tab == key, "deadlines.tab.$key") { choose(list.filters.choices.copy(tab = key, search = search)) }
                        }
                    }
                }
            }
        },
    ) {
        if (ui == DeadlinesUi.NotFound) {
            item { EmptyCard(stringResource(R.string.deadlines_job_not_found), "deadlines.notShown") }
            return@PPPage
        }
        stateItems(ui.pageState(), "deadlines") { shown ->
            val list = shown.list
            val clear = { choose(list.filters.cleared()) }
            item(key = "toolbar") { DeadlineToolbar(list.filters, search, shown.words, choose) { filtering = true } }
            if (timeline) {
                item { GroupTitle(stringResource(R.string.deadlines_six_weeks)) }
                val empty = list.timeline.empty
                item {
                    if (empty != null) DeadlineEmptyCard(empty, Icons.Rounded.ViewTimeline, "deadlines.timeline.empty", onAdd, clear)
                    else DeadlineTimeline(list.timeline, shown.words, onOpen)
                }
                return@stateItems
            }
            list.empty?.let { empty -> item { DeadlineEmptyCard(empty, Icons.Rounded.EventAvailable, "deadlines.empty", onAdd, clear) } }
            list.groups.forEach { group ->
                val hidden = closed && group.canCollapse
                item(key = "group.${group.id}") { DeadlineGroupHeader(group, hidden, shown.words) { closed = !closed } }
                if (!hidden) itemsIndexed(group.cards, key = { index, card -> "${group.id}.$index.${card.id}" }) { _, card -> DeadlineListCard(card, group.showFloors, shown.words, shown.canManage) { onOpen(card.id) } }
            }
        }
    }
    if (filtering && ready != null) DeadlineFilterSheet(ready.list.filters, ready.words, choose) { filtering = false }
}

// MARK: - One deadline (iOS `DLDeadlineDetailSheet`)

@Composable
fun DeadlineDetailScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: DeadlinesViewModel,
    jobId: String,
    kind: String,
    deadlineId: String,
    onBack: () -> Unit,
    onOpenAudit: ((auditId: String) -> Unit)? = {},
    onOpenDeadline: (String) -> Unit = {},
) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // iOS `attachmentCard`: the file opens in `InAppRemoteDocumentViewer` (noun "file"), with
    // `.fileReportContextMenu(FileReportTarget(surface: "deadline", …))` on its row (parity A24, A43).
    var viewing by rememberFileViewerRequest()
    val reports = rememberFileReports()
    var reporting by rememberFileReportTarget()
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val actions = controller?.let { c ->
        val gate by c.gate.collectAsStateWithLifecycle()
        val busy by c.busy.collectAsStateWithLifecycle()
        DeadlineDetailActions(
            gate, busy, onEdit = { c.openEdit(deadlineId) }, onReschedule = { c.openReschedule(deadlineId) },
            onProgress = { c.progress(deadlineId, it) }, onComplete = { c.complete(deadlineId) }, onReopen = { c.reopen(deadlineId) },
        )
    }
    DeadlineEditHost(controller) {
        CompositionLocalProvider(LocalFileReports provides reports) {
            DeadlineDetailContent(ui, deadlineId, onBack, onOpenFile = { viewing = it }, onReportFile = { reporting = it }, onOpenAudit = onOpenAudit, actions = actions, onOpenDeadline = onOpenDeadline)
        }
    }
    viewing?.let { FileViewerDialog(it, onClose = { viewing = null }) }
    reporting?.let { FileReportDialog(it, session, reports, onClose = { reporting = null }) }
}

/** What an admin or manager may do on a deadline's page. [gate]: null until the rulebook has said whether changes can be made now. */
internal class DeadlineDetailActions(
    val gate: DeadlineGate?,
    val busy: Boolean,
    val onEdit: () -> Unit,
    val onReschedule: () -> Unit,
    val onProgress: (Int) -> Unit,
    val onComplete: () -> Unit,
    val onReopen: () -> Unit,
) {
    val enabled: Boolean get() = gate != null && gate.blocked == null && !busy
}

/** The steps the iPhone's progress picker offers (`DLProgressPicker`). */
private val PROGRESS_STEPS = listOf(0, 25, 50, 75, 100)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeadlineDetailContent(
    ui: DeadlinesUi,
    deadlineId: String,
    onBack: () -> Unit,
    onOpenFile: (FileViewerRequest) -> Unit = {},
    onReportFile: (FileReportTarget) -> Unit = {},
    onOpenAudit: ((auditId: String) -> Unit)? = {},
    actions: DeadlineDetailActions? = null,
    /** A line under "Knock-on effects": another deadline of this job, by its id. */
    onOpenDeadline: (String) -> Unit = {},
) {
    val card = (ui as? DeadlinesUi.Ready)?.all?.firstOrNull { it.id == deadlineId }
    val can = actions?.takeIf { card != null && (ui as? DeadlinesUi.Ready)?.canManage == true }
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) {
            PPPage(
                title = stringResource(R.string.deadline_title),
                tag = "deadline",
                onBack = onBack,
                // iOS `HSNavBar(title: "Deadline", subtitle: contextTitle)`.
                startTitle = StartTitleStyle.Bar,
                glassBack = true,
                subtitle = if (card != null) ui.subtitle.takeIf { it.isNotBlank() } else null,
                actions = {
                    if (can != null) OnNavyCircleButton(36.dp, "deadline.edit", can.onEdit, stringResource(R.string.deadline_edit), Icons.Rounded.Edit, 18.dp, enabled = can.enabled)
                },
            ) {
                stateItems(ui.pageState().record { card != null }, "deadline") {
                    if (card == null) {
                        item { EmptyCard(stringResource(R.string.deadline_not_found), "deadline.notFound") }
                        return@stateItems
                    }
                    item { DeadlineHero(card, ui.words["criticalPath"].orEmpty()) }
                    item {
                        PPCard(radius = 20.dp, tag = "deadline.progress", modifier = Modifier.padding(top = 14.dp)) {
                            Column(Modifier.padding(14.dp)) {
                                // The status goes under the word where the largest text on a small phone would split it.
                                BesideOrUnder(8.dp, Modifier.fillMaxWidth(), atEdge = true) {
                                    Text(stringResource(R.string.deadline_progress_caps), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink2)
                                    StatusBadge(card.storedStatus, card.storedStatusLabel)
                                }
                                DeadlineBar(card.progressPercent, card.expectedPercent.takeUnless { card.done }, toneColour(card.tone).first, Modifier.padding(top = 10.dp))
                                // iOS `DLPacingBlock`: how far it is, against how far it should be when it is behind.
                                Text(
                                    card.paceText ?: stringResource(R.string.deadlines_percent_complete, card.progressPercent),
                                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                                    color = if (card.paceText != null) PPInk.AmberText else PPInk.Ink2, modifier = Modifier.padding(top = 5.dp).testTag("deadline.progress.line"),
                                )
                                // iOS `progressCard`: the picker, and Save progress once another step is picked; neither on a completed one.
                                if (can != null && !card.done) {
                                    // `key`, as `rememberSaveable` never compares its inputs with what it gives back: moved on by somebody
                                    // else while Android had the app ended, the old step stood picked with Save beside it (known issue #1545).
                                    var percent by key(card.id, card.progressPercent) { rememberSaveable { mutableIntStateOf(card.progressPercent) } }
                                    // One row of five as the iPhone's; three to a row when the phone's text is large.
                                    FlowRow(
                                        Modifier.padding(top = 12.dp).fillMaxWidth().selectableGroup().testTag("deadline.progress.picker"), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.3f) 3 else PROGRESS_STEPS.size,
                                    ) {
                                        PROGRESS_STEPS.forEach { step -> ProgressStep(step, step == percent, can.enabled, Modifier.weight(1f)) { percent = step } }
                                    }
                                    if (percent != card.progressPercent) {
                                        Button(onClick = { can.onProgress(percent) }, enabled = can.enabled, shape = CircleShape, modifier = Modifier.padding(top = 10.dp).fillMaxWidth().testTag("deadline.saveProgress")) {
                                            Text(stringResource(R.string.deadline_save_progress), fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                                card.paceText?.let { pace ->
                                    Text(
                                        stringResource(R.string.deadline_pace, card.statusLabel, pace),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PPInk.Ink2,
                                        modifier = Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(PPInk.AmberTint).padding(11.dp).testTag("deadline.pace"),
                                    )
                                }
                            }
                        }
                    }
                    item {
                        PPCard(radius = 20.dp, tag = "deadline.fields") {
                            // iOS `detailsCard`; the days under it are web's rows (the iPhone has the due day on the card above only).
                            FieldRow(Icons.Rounded.Domain, HS.InkSoft, HS.InkSoft.copy(alpha = 0.12f), stringResource(R.string.deadline_location), card.location ?: stringResource(R.string.deadline_not_set), "deadline.location")
                            RowDivider(start = 62.dp)
                            FieldRow(Icons.Rounded.Build, PPInk.Blue, PPInk.BlueTint, stringResource(R.string.deadline_trade), card.trade ?: stringResource(R.string.deadline_not_set), "deadline.trade")
                            RowDivider(start = 62.dp)
                            FieldRow(
                                Icons.Rounded.Groups, PPInk.Violet, PPInk.VioletTint, stringResource(R.string.deadline_responsible),
                                if (card.responsible.isEmpty()) stringResource(R.string.deadline_unassigned)
                                else card.responsible.joinToString(", ") + (card.company?.let { " · $it" } ?: ""),
                                "deadline.responsible",
                            )
                            RowDivider(start = 62.dp)
                            FieldRow(
                                Icons.Rounded.Notifications, PPInk.Amber, PPInk.AmberTint, stringResource(R.string.deadline_reminder),
                                card.reminderDays?.let { pluralStringResource(R.plurals.deadline_reminder_days, it, it) } ?: stringResource(R.string.deadline_none),
                                "deadline.reminder",
                            )
                            if (card.startDay.isNotBlank()) {
                                RowDivider(start = 62.dp)
                                FieldRow(Icons.Rounded.CalendarToday, PPInk.Slate, PPInk.SlateTint, stringResource(R.string.deadline_starts), card.startDay, "deadline.starts")
                            }
                            RowDivider(start = 62.dp)
                            FieldRow(Icons.Rounded.Event, PPInk.Blue, PPInk.BlueTint, stringResource(R.string.deadline_due), card.dueDay.ifBlank { stringResource(R.string.deadline_not_set) }, "deadline.due")
                        }
                    }
                    if (card.hasAttachment) {
                        item { GroupTitle(stringResource(R.string.deadline_attached_caps)) }
                        item { AttachedCard(card, onOpenFile, onReportFile, onOpenAudit) }
                    }
                    if (card.links != DeadlineLinks()) {
                        item { GroupTitle(stringResource(R.string.deadline_knock_on)) }
                        item { KnockOnCard(card.links, onOpenDeadline) }
                    }
                    card.scope?.let { scope ->
                        item { GroupTitle(stringResource(R.string.deadline_scope)) }
                        item { EmptyCard(scope, "deadline.scope", radius = 20.dp) }
                    }
                    if (card.history.isNotEmpty()) {
                        item { GroupTitle(stringResource(R.string.deadline_history)) }
                        item { HistoryCard(card.history) }
                        item {
                            Text(
                                stringResource(R.string.deadline_history_note), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("deadline.history.note"),
                            )
                        }
                    }
                }
            }
        }
        if (can != null && card != null) DetailBar(can, card.done, ui.reopenLabel)
    }
}

/** iOS `HSBadge` of the deadline's stored status (`DLStatus.icon`, `badgeTone(for:)`), beside PROGRESS. Drawing only. */
@Composable
private fun StatusBadge(status: String, label: String) {
    val (icon, ink, tint) = when (status) {
        "complete" -> Triple(Icons.Rounded.CheckCircle, PPInk.Green, PPInk.GreenTint)
        "blocked" -> Triple(Icons.Rounded.Report, PPInk.Violet, PPInk.VioletTint)
        "inProgress" -> Triple(Icons.Rounded.Contrast, HS.TealText, HS.TealBg)
        // `circle.dashed`.
        else -> Triple(null, PPInk.Slate, PPInk.SlateTint)
    }
    Row(Modifier.clip(CircleShape).background(tint).testTag("deadline.status.badge").padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon == null) DashedRing(ink, Modifier.size(14.dp)) else Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.textFor(ink), modifier = Modifier.testTag("deadline.status"))
    }
}

/** One step of iOS `DLProgressPicker`: 40 high, filled when it is the one picked; "100%" is drawn smaller before it breaks. */
@Composable
private fun ProgressStep(step: Int, on: Boolean, enabled: Boolean, modifier: Modifier, onPick: () -> Unit) {
    Box(
        modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(11.dp)).background(if (on) PPInk.BrandFill else PPInk.SlateTint)
            .selectable(on, enabled = enabled, role = Role.RadioButton) { onPick() }.testTag("deadline.progress.$step"),
        contentAlignment = Alignment.Center,
    ) {
        val style = MaterialTheme.typography.labelLarge
        Text(
            stringResource(R.string.deadline_progress, step), style = style, fontWeight = FontWeight.Bold, color = if (on) Color.White else PPInk.Ink2,
            autoSize = WholeWordsAutoSize(style.fontSize, minScale = 0.7f, lines = 1),
        )
    }
}

/** iOS `dependenciesSection` (DLScreens.swift:612): what this deadline waits on, then the ones that wait on it. A line opens its deadline, as on web. */
@Composable
private fun KnockOnCard(links: DeadlineLinks, onOpen: (String) -> Unit) {
    PPCard(radius = 20.dp, tag = "deadline.knockOn") {
        links.before.forEachIndexed { index, link ->
            if (index > 0) RowDivider(start = 62.dp)
            KnockOnRow(link, before = true, "deadline.finishFirst.$index", onOpen)
        }
        links.after.forEachIndexed { index, link ->
            if (index > 0 || links.before.isNotEmpty()) RowDivider(start = 62.dp)
            KnockOnRow(link, before = false, "deadline.waits.$index", onOpen)
        }
    }
}

/** iOS `DLDependencyRow`. Somebody else's deadline, which this person cannot open, is words only. */
@Composable
private fun KnockOnRow(link: DeadlineLink, before: Boolean, tag: String, onOpen: (String) -> Unit) {
    val line = when {
        before -> stringResource(R.string.deadline_finish_first, link.dueText)
        link.dueDay != null -> stringResource(R.string.deadline_waits_on_this_due, link.dueDay.orEmpty())
        else -> stringResource(R.string.deadline_waits_on_this, link.dueText)
    }
    val tap = if (link.opens) Modifier.clickable(role = Role.Button) { onOpen(link.id) } else Modifier.semantics(mergeDescendants = true) {}
    Row(Modifier.fillMaxWidth().then(tap).padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        // SF `arrow.turn.left.up` and `arrow.turn.right.down`: one arrow, turned.
        Box(Modifier.rotate(if (before) -90f else 90f).testTag("$tag.icon")) {
            if (before) IconTile(Icons.Rounded.TurnRight, HS.Violet, HS.VioletBg, size = 36.dp) else IconTile(Icons.Rounded.TurnRight, HS.Blue, HS.BlueBg, size = 36.dp)
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(link.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(line, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
        if (link.opens) {
            Spacer(Modifier.width(6.dp))
            IosRowChevron()
        }
    }
}

/** iOS `historySection` (DLScreens.swift:660) with a `DLHistoryRow` a line: its symbol, what happened, who and when, joined by a line. */
@Composable
private fun HistoryCard(history: List<DeadlineHistoryLine>) {
    PPCard(radius = 20.dp, tag = "deadline.history") {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            history.forEachIndexed { index, line ->
                val last = index == history.lastIndex
                val (icon, colour) = historyMark(line.type)
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics(mergeDescendants = true) {}.testTag("deadline.history.$index"), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(26.dp).clip(CircleShape).background(colour.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                            Icon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(14.dp))
                        }
                        if (!last) Box(Modifier.weight(1f).width(1.5.dp).background(PPInk.Line))
                    }
                    Column(Modifier.weight(1f).padding(bottom = if (last) 0.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(line.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                        Text(line.stamp, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                    }
                }
            }
        }
    }
}

/** The symbol and colour of a history line by the stored entry's `type` (iOS `DLChange.icon`, `.tint`). Drawing only. */
private fun historyMark(type: String): Pair<ImageVector, Color> = when (type) {
    "created" -> Icons.Rounded.AddCircle to PPInk.Slate
    "rescheduled" -> Icons.Rounded.EditCalendar to PPInk.Amber
    "progress" -> Icons.Rounded.BarChart to PPInk.Blue
    "status" -> Icons.Rounded.Sync to PPInk.Violet
    "completed" -> Icons.Rounded.Verified to PPInk.Green
    "assigned" -> Icons.Rounded.PersonAdd to PPInk.Slate
    "fileAttached", "siteAuditAttached" -> Icons.Rounded.AttachFile to PPInk.Slate
    else -> Icons.AutoMirrored.Rounded.Chat to PPInk.Slate
}

/**
 * iOS `DLDetailHero`: the critical path flag, the deadline's name, when it is due, the moved note when there is one, and the
 * countdown ring, on the colour of the rulebook's tone (`deadlineDisplay`). In large text the ring goes under the words.
 */
@Composable
private fun DeadlineHero(card: DeadlineCardUi, criticalPath: String) {
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (card.critical) CriticalFlag(criticalPath, "deadline.critical", ink = Color.White, ground = Color.Black.copy(alpha = 0.18f))
            Text(card.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.testTag("deadline.name"))
            Text(
                listOf(card.dueText, card.dueDay).filter(String::isNotBlank).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.testTag("deadline.dueLine"),
            )
            if (card.movedNote.isNotEmpty()) {
                Text(card.movedNote, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.testTag("deadline.moved"))
            }
        }
    }
    val box = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp).clip(RoundedCornerShape(20.dp))
        .background(Brush.linearGradient(deadlineHeroColours(card.tone))).testTag("deadline.hero").padding(18.dp)
    if (LocalDensity.current.fontScale > 1.3f) Column(box, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        words(Modifier)
        DeadlineRing(card)
    } else Row(box, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        words(Modifier.weight(1f))
        DeadlineRing(card)
    }
}

/**
 * iOS `DLCountdownRing`: the work done, drawn solid over where it should be by today (faint; not on a completed one), around
 * the rulebook's short countdown. Its small word ("to go", "overdue") is the phone's own on iOS; here the due line with it
 * says it, and is what a screen reader reads.
 */
@Composable
private fun DeadlineRing(card: DeadlineCardUi) {
    val size = 92.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    Box(Modifier.size(size).testTag("deadline.ring").clearAndSetSemantics { contentDescription = card.dueText }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(4.5.dp)) {
            fun arc(percent: Int, alpha: Float) = drawArc(
                Color.White.copy(alpha = alpha), startAngle = -90f, sweepAngle = 3.6f * percent, useCenter = false, style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round),
            )
            arc(100, 0.18f)
            card.expectedPercent.takeUnless { card.done }?.takeIf { it > 0 }?.let { arc(it, 0.35f) }
            if (card.progressPercent > 0) arc(card.progressPercent, 1f)
        }
        // Smaller until it fits whole, as iOS's `minimumScaleFactor(0.6)`.
        val pill = MaterialTheme.typography.titleMedium
        Text(card.pill, style = pill, fontWeight = FontWeight.Black, color = Color.White, autoSize = WholeWordsAutoSize(pill.fontSize, minScale = 0.6f, lines = 1), modifier = Modifier.padding(horizontal = 12.dp))
    }
}

/** iOS `HSBottomBar`: Reschedule, also on a completed deadline, beside Mark complete or Reopen; greyed out with the reason while nothing can be saved. */
@Composable
private fun DetailBar(can: DeadlineDetailActions, done: Boolean, reopenLabel: String) {
    DeadlineBottomBar(Modifier.testTag("deadline.actions")) {
        when (val blocked = can.gate?.blocked) {
            is DeadlineSave.OnlineOnly -> blocked.message
            DeadlineSave.RulesUnavailable -> stringResource(R.string.engine_failed)
            else -> null
        }?.let { ReasonOrRetry(it, "deadline.actions.blocked", style = MaterialTheme.typography.bodySmall) }
        // Side by side as the iPhone's; one under the other when the phone's text is large, so neither word is cut.
        val move: @Composable (Modifier) -> Unit = { width ->
            // iOS `HSGhostButton(tint: HS.amber)`: the card's colour in a thin amber edge, which stays while it is greyed out.
            OutlinedButton(
                onClick = can.onReschedule, enabled = can.enabled, shape = CircleShape, contentPadding = BAR_PADDING,
                colors = ButtonDefaults.outlinedButtonColors(containerColor = PPInk.Card, contentColor = PPInk.AmberText, disabledContainerColor = PPInk.Card),
                border = BorderStroke(1.dp, HS.Amber.copy(alpha = 0.22f)), modifier = width.testTag("deadline.reschedule"),
            ) {
                BarLabel(Icons.Rounded.EditCalendar, stringResource(R.string.deadline_reschedule))
            }
        }
        val finish: @Composable (Modifier) -> Unit = { width ->
            Button(
                onClick = if (done) can.onReopen else can.onComplete, enabled = can.enabled, shape = CircleShape, contentPadding = BAR_PADDING,
                modifier = width.testTag(if (done) "deadline.reopen" else "deadline.complete"),
            ) {
                BarLabel(if (done) Icons.AutoMirrored.Rounded.Undo else Icons.Rounded.Check, if (done) reopenLabel else stringResource(R.string.deadline_mark_complete))
            }
        }
        if (LocalDensity.current.fontScale > 1.3f) {
            move(Modifier.fillMaxWidth())
            finish(Modifier.fillMaxWidth())
        } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            move(Modifier.weight(1f))
            finish(Modifier.weight(1f))
        }
    }
}

/** Room for the symbol and both words of "Mark complete" beside Reschedule on a small phone. */
private val BAR_PADDING = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/** iOS's bar buttons are one line at 80 % or more: smaller first, then a second line, never a broken word. */
@Composable
private fun RowScope.BarLabel(icon: ImageVector, text: String) {
    val style = MaterialTheme.typography.labelLarge
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text(
        text, style = style, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, autoSize = WholeWordsAutoSize(style.fontSize, minScale = 0.8f, lines = 1),
        modifier = Modifier.weight(1f, fill = false),
    )
}

/**
 * iOS `DLDeadlineDetailScreen.attachmentCard` ("Attached"): the file row ("File", the stored name or "Attached file") and
 * the site audit row ("Site audit", the stored title or "Attached site audit", with a chevron). The file opens in the
 * document viewer only when the rulebook gave a link ([DeadlineCardUi.fileLink]); a long press offers "Report a problem
 * with this file" on surface `deadline` when the rulebook allows it. The audit row opens that audit's page.
 */
@Composable
private fun AttachedCard(
    card: DeadlineCardUi,
    onOpenFile: (FileViewerRequest) -> Unit,
    onReportFile: (FileReportTarget) -> Unit,
    onOpenAudit: ((String) -> Unit)?,
) {
    PPCard(radius = 20.dp, tag = "deadline.attached") {
        if (card.hasFile) {
            // iOS `FileReportTarget(surface: "deadline", parentId: live.id, fileRef: live.fileURL ?? "", fileName: live.fileName ?? "")`.
            val report = FileReportTarget(DEADLINE_SURFACE, card.id, card.fileRef.orEmpty(), card.fileName.orEmpty())
            val menu = rememberFileReportMenu(report)
            val title = card.fileName ?: card.title
            val noun = stringResource(R.string.deadline_file_noun)
            Box {
                AttachedRow(
                    Icons.Rounded.Description, PPInk.Blue, stringResource(R.string.deadline_file),
                    card.fileName ?: stringResource(R.string.deadline_attached_file),
                    chevron = false, tag = "deadline.file", menu = menu,
                    onClick = card.fileLink?.let { link -> { onOpenFile(FileViewerRequest(link, title, noun)) } }, tile = PPInk.BlueTint,
                )
                FileReportMenu(menu, "deadline.file", onReportFile)
            }
        }
        if (card.hasFile && card.siteAuditId != null) RowDivider(start = 62.dp)
        card.siteAuditId?.let { auditId ->
            AttachedRow(
                Icons.AutoMirrored.Rounded.Assignment, PPColor.Brand, stringResource(R.string.deadline_site_audit),
                card.siteAuditTitle ?: stringResource(R.string.deadline_attached_site_audit),
                chevron = onOpenAudit != null, tag = "deadline.siteAudit", menu = null,
                onClick = onOpenAudit?.let { open -> { open(auditId) } }, tile = PPInk.BlueTint,
            )
        }
    }
}

/** iOS `FileReportTarget(surface: "deadline", …)`: the rulebook's `FILE_REPORT_SURFACES` code for a deadline's file. */
private const val DEADLINE_SURFACE = "deadline"

/** The menu's Deadlines row opens no job: iOS has deadlines only inside a job. */
@Composable
fun DeadlinesNoJob(onBack: () -> Unit) {
    PPPage(title = stringResource(R.string.deadlines_title), tag = "deadlines", onBack = onBack, startTitle = StartTitleStyle.Bar, glassBack = true) {
        item { EmptyCard(stringResource(R.string.deadlines_pick_job), "deadlines.pickJob") }
        item { Spacer(Modifier.height(1.dp)) }
    }
}
