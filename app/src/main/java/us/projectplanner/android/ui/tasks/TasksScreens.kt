package us.projectplanner.android.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.ui.components.AttachedRow
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.HeaderChip
import us.projectplanner.android.ui.components.HeroTile
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.StripeCard
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.filereport.FileReportDialog
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportTarget
import us.projectplanner.android.ui.filereport.rememberFileReports
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.ViewerStyle
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest

/** The rulebook's tones (`taskStatusTone`, `taskPriorityTone`, `taskDueLabel.tone`) as colours. Display only. */
internal fun toneColour(tone: String): Pair<Color, Color> = when (tone) {
    "red" -> PPInk.Red to PPInk.RedTint
    "amber" -> PPInk.Amber to PPInk.AmberTint
    "green" -> PPInk.Green to PPInk.GreenTint
    "blue", "primary" -> PPInk.Blue to PPInk.BlueTint
    else -> PPInk.Slate to PPInk.SlateTint
}

@Composable
private fun Capsule(text: String, tone: String, tag: String? = null) {
    val (ink, tint) = toneColour(tone)
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = PPInk.textFor(ink),
        maxLines = 1,
        modifier = Modifier.clip(CircleShape).background(tint).padding(horizontal = 9.dp, vertical = 3.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

/**
 * A task card's status or priority capsule as iOS draws it: a fixed 9 pt (`.font(.system(size: 9, weight: .medium))`,
 * TasksDetailView.swift:936–960) that never grows with the phone's text size, drawn at a font scale of 1 as the tab
 * bar's `BarName`; the priority pill with its 6 pt dot (:951–954). Layout only.
 */
@Composable
private fun CardCapsule(text: String, tone: String, tag: String? = null, dot: Boolean = false) {
    val (ink, tint) = toneColour(tone)
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
        Row(
            Modifier.clip(CircleShape).background(tint).padding(horizontal = 7.dp, vertical = 2.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dot) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(ink))
                Spacer(Modifier.width(3.dp))
            }
            // No line limit, as iOS (TasksDetailView.swift:940–941, :956–957).
            Text(text, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.textFor(ink))
        }
    }
}

@Composable
private fun PeopleLine(icon: ImageVector, names: List<String>) {
    if (names.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Icon(icon, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(names.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A task card (iOS `MyTasksRedesignTaskCard` / `ProjectTaskRow`), without its action buttons (writes come later). */
@Composable
internal fun TaskCard(task: TaskCardUi, tag: String, showJob: Boolean, onOpen: () -> Unit) {
    val stripe = if (task.overdue) PPInk.Red else toneColour(task.statusTone).first
    StripeCard(stripe, tag = "$tag.${task.id}", onClick = onOpen) {
        // iOS `MyTasksRedesignTaskCard` (TasksDetailView.swift:665–733): the title (no line limit, :676–679) with the
        // status capsule; the job line (no limit, :687–689); the due date on its own line, on the right (:692–703); and
        // last the priority pill on its own row, on the right (:726–730). Both capsules are a fixed 9 pt (:936–960).
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(task.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            CardCapsule(task.statusLabel, task.statusTone, "$tag.${task.id}.status")
        }
        if (showJob) task.jobLine?.let { line ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Icon(if (task.jobIsSmallWorks) Icons.Rounded.Construction else Icons.Rounded.Folder, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(line, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
        }
        if (!showJob) task.details?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)) }
        PeopleLine(Icons.Rounded.Badge, task.managers)
        PeopleLine(Icons.Rounded.Person, task.operatives)
        Text(
            task.dueLabel,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = PPInk.textFor(toneColour(task.dueTone).first),
            textAlign = TextAlign.End,
            modifier = Modifier.padding(top = 8.dp).fillMaxWidth().testTag("$tag.${task.id}.due"),
        )
        Text(
            if (task.checklistTotal > 0) stringResource(R.string.tasks_checklist_count, task.checklistDone, task.checklistTotal) else stringResource(R.string.tasks_no_checklist),
            style = MaterialTheme.typography.bodySmall,
            color = PPInk.Ink2,
            modifier = Modifier.padding(top = 6.dp),
        )
        Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            CardCapsule(task.priorityLabel, task.priorityTone, dot = true)
        }
        if (!showJob) task.createdBy?.let {
            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(1.dp).background(PPInk.Line))
            Text(stringResource(R.string.task_created_by, it), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun EmptyTasks(title: String, body: String, tag: String) {
    PPCard(tag = tag) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

// MARK: - Tasks hub

private fun TasksHubUi.pageState(): PageState<TasksHubUi.Ready> = when (this) {
    TasksHubUi.Loading -> PageState.Loading
    TasksHubUi.RulesUnavailable -> PageState.RulesUnavailable
    is TasksHubUi.Ready -> PageState.Ready(this, offline)
}

@Composable
fun TasksHubScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: TasksHubViewModel,
    onBack: () -> Unit,
    onOpenTask: (String) -> Unit,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "tasks.refresh"),
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // iOS `TasksDetailView` `.refreshable` (`taskStore.loadData()`, `holidayStore.loadData()`): both are live listeners
    // here and are kept (known issue #85), so a pull sends what is waiting (online only) and the list stays.
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    TasksHubContent(
        ui, onBack, viewModel::chooseScope, viewModel::chooseTab, onOpenTask, viewModel::setFilters, viewModel::chooseSort,
        refresh = PageRefresh(refreshing) { refresher.refresh() },
    )
}

@Composable
internal fun TasksHubContent(
    ui: TasksHubUi,
    onBack: () -> Unit,
    onScope: (String) -> Unit,
    onTab: (String) -> Unit,
    onOpenTask: (String) -> Unit,
    onFilters: (TaskFilterSet) -> Unit = {},
    onSort: (String) -> Unit = {},
    refresh: PageRefresh? = null,
) {
    val ready = ui as? TasksHubUi.Ready
    var showingFilters by rememberSaveable { mutableStateOf(false) }
    ready?.filter?.let { filter -> if (showingFilters) TaskFilterSheetHost(filter, onFilters) { showingFilters = false } }
    PPPage(
        title = stringResource(R.string.tasks_title),
        tag = "tasks",
        onBack = onBack,
        refresh = refresh,
        header = {
            if (ready != null) {
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    ready.tabs.forEach { (key, label, count) ->
                        val colour = when (key) {
                            "overdue" -> if (count > 0) PPInk.Red else PPInk.Slate
                            "completed" -> PPInk.Green
                            else -> PPInk.Amber
                        }
                        HeroTile("$count", label, colour, Modifier.weight(1f), tag = "tasks.stat.$key")
                    }
                }
                if (ready.scopes.isNotEmpty()) {
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ready.scopes.forEach { (key, label) -> HeaderChip(label, ready.scope == key, "tasks.scope.$key") { onScope(key) } }
                    }
                }
                Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ready.tabs.forEach { (key, label, count) ->
                        HeaderChip(stringResource(R.string.job_tasks_pill_count, label, count), ready.tab == key, "tasks.tab.$key") { onTab(key) }
                    }
                }
            }
        },
    ) {
        stateItems(ui.pageState(), "tasks") { hub ->
            // RULEBOOK 1.91.0 §34 (decision B): Filters (n), the sort and the chips (iOS `TasksDetailView.filterBar`).
            hub.filter?.let { filter -> item { TaskFilterSortBar(filter, "tasks", { showingFilters = true }, onSort, onFilters) } }
            if (hub.tasks.isEmpty()) {
                item {
                    val mine = hub.scope == "mine"
                    val (title, body) = when (hub.tab) {
                        "completed" -> R.string.tasks_empty_completed to if (mine) R.string.tasks_empty_completed_mine_body else R.string.tasks_empty_completed_everyone_body
                        "overdue" -> R.string.tasks_empty_overdue to R.string.tasks_empty_overdue_body
                        else -> if (mine) R.string.tasks_empty_active_mine to R.string.tasks_empty_active_mine_body
                        else R.string.tasks_empty_active_everyone to R.string.tasks_empty_active_everyone_body
                    }
                    Spacer(Modifier.height(12.dp))
                    EmptyTasks(stringResource(title), stringResource(body), "tasks.empty")
                }
            } else {
                item { Spacer(Modifier.height(12.dp)) }
                items(hub.tasks, key = { it.id }) { task -> TaskCard(task, "tasks.row", showJob = true) { onOpenTask(task.id) } }
            }
        }
    }
}

// MARK: - A job's Tasks page

private fun JobTasksUi.pageState(): PageState<JobTasksUi.Ready> = when (this) {
    JobTasksUi.Loading -> PageState.Loading
    // NotFound is drawn before the states (its own card); never "Couldn't load the rules".
    JobTasksUi.RulesUnavailable, JobTasksUi.NotFound -> PageState.RulesUnavailable
    is JobTasksUi.Ready -> PageState.Ready(this, offline)
}

@Composable
fun JobTasksScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: JobTasksViewModel,
    jobId: String,
    onBack: () -> Unit,
    onOpenTask: (String) -> Unit,
) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    JobTasksContent(ui, onBack, viewModel::choose, onOpenTask, viewModel::setFilters, viewModel::chooseSort)
}

@Composable
internal fun JobTasksContent(
    ui: JobTasksUi,
    onBack: () -> Unit,
    onPill: (String) -> Unit,
    onOpenTask: (String) -> Unit,
    onFilters: (TaskFilterSet) -> Unit = {},
    onSort: (String) -> Unit = {},
) {
    val ready = ui as? JobTasksUi.Ready
    var showingFilters by rememberSaveable { mutableStateOf(false) }
    ready?.filter?.let { filter -> if (showingFilters) TaskFilterSheetHost(filter, onFilters) { showingFilters = false } }
    PPPage(
        title = stringResource(R.string.job_tasks_title),
        tag = "jobTasks",
        onBack = onBack,
        header = {
            if (ready != null) {
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    ready.counts.forEach { (key, label, count) ->
                        val colour = when (key) {
                            "overdue" -> PPInk.Red
                            "completed" -> PPInk.Green
                            else -> PPInk.Amber
                        }
                        HeroTile("$count", label, colour, Modifier.weight(1f), tag = "jobTasks.stat.$key")
                    }
                }
                Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HeaderChip(stringResource(R.string.job_tasks_assigned_to_me), ready.pill == "mine", "jobTasks.pill.mine") { onPill("mine") }
                    ready.counts.forEach { (key, label, count) ->
                        // iOS: "Active · n" always; Overdue and Completed show their count only above 0.
                        val text = if (key == "active" || count > 0) stringResource(R.string.job_tasks_pill_count, label, count) else label
                        HeaderChip(text, ready.pill == key, "jobTasks.pill.$key") { onPill(key) }
                    }
                }
            }
        },
    ) {
        if (ui == JobTasksUi.NotFound) {
            // iOS `ProjectsView.projectDetailDestination` for a job it can't find, the same words as the job's page.
            item {
                Spacer(Modifier.height(12.dp))
                EmptyTasks(stringResource(R.string.job_unavailable), stringResource(R.string.job_unavailable_body), "jobTasks.notFound")
            }
            return@PPPage
        }
        stateItems(ui.pageState(), "jobTasks") { job ->
            // RULEBOOK 1.91.0 §34: the main screen's filters and sort, without project / small works (iOS `ProjectDetailView`).
            job.filter?.let { filter -> item { TaskFilterSortBar(filter, "jobTasks", { showingFilters = true }, onSort, onFilters) } }
            if (job.tasks.isEmpty()) {
                item {
                    val (title, body) = when (job.pill) {
                        "completed" -> R.string.job_tasks_empty_completed to R.string.job_tasks_empty_completed_body
                        "mine" -> R.string.job_tasks_empty_mine to R.string.job_tasks_empty_mine_body
                        "overdue" -> R.string.job_tasks_empty_overdue to R.string.job_tasks_empty_overdue_body
                        else -> R.string.job_tasks_empty_active to R.string.job_tasks_empty_active_body
                    }
                    Spacer(Modifier.height(12.dp))
                    EmptyTasks(stringResource(title), stringResource(body), "jobTasks.empty")
                }
            } else {
                item { Spacer(Modifier.height(12.dp)) }
                items(job.tasks, key = { it.id }) { task -> TaskCard(task, "jobTasks.row", showJob = false) { onOpenTask(task.id) } }
            }
        }
    }
}

// MARK: - A task's page

private fun TaskDetailUi.pageState(): PageState<TaskDetailUi.Ready> = when (this) {
    TaskDetailUi.Loading -> PageState.Loading
    TaskDetailUi.RulesUnavailable, TaskDetailUi.NotFound -> PageState.RulesUnavailable
    is TaskDetailUi.Ready -> PageState.Ready(this, offline)
}

@Composable
fun TaskDetailScreen(session: Session, shared: SessionDataViewModel, viewModel: TaskDetailViewModel, taskId: String, onBack: () -> Unit) {
    LaunchedEffect(session, taskId) { viewModel.open(session, shared, taskId) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // iOS `CompletedTaskDetailView.attachmentRow` → `TaskAttachmentViewerSheet` (parity A24): the file opens inside the app.
    var viewing by rememberFileViewerRequest()
    // iOS `.fileReportContextMenu(FileReportTarget(surface: "task_attachment", …))` on each attachment row (A24 / D1).
    val reports = rememberFileReports()
    var reporting by rememberFileReportTarget()
    CompositionLocalProvider(LocalFileReports provides reports) {
        TaskDetailContent(
            ui, onBack,
            onOpenAttachment = { url, title -> viewing = FileViewerRequest(url, title, style = ViewerStyle.Attachment) },
            onReportFile = { reporting = it },
        )
    }
    viewing?.let { FileViewerDialog(it, onClose = { viewing = null }) }
    reporting?.let { FileReportDialog(it, session, reports, onClose = { reporting = null }) }
}

@Composable
internal fun TaskDetailContent(
    ui: TaskDetailUi,
    onBack: () -> Unit,
    onOpenAttachment: (url: String, title: String) -> Unit = { _, _ -> },
    onReportFile: (FileReportTarget) -> Unit = {},
) {
    val ready = ui as? TaskDetailUi.Ready
    PPPage(
        title = ready?.card?.title ?: stringResource(R.string.task_title),
        tag = "task",
        onBack = onBack,
        subtitle = ready?.card?.details,
        header = {
            if (ready != null) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Capsule(ready.card.statusLabel, ready.card.statusTone, "task.status")
                Capsule(ready.card.priorityLabel, ready.card.priorityTone, "task.priority")
                ready.card.jobLine?.let { line ->
                    // iOS `CompletedTaskDetailView` header (ProjectDetailView.swift:6785–6797): the job line has no line limit.
                    Text(line, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 9.dp, vertical = 3.dp))
                }
            }
        },
    ) {
        if (ui == TaskDetailUi.NotFound) {
            item { EmptyCard(stringResource(R.string.task_not_found), "task.notFound") }
            return@PPPage
        }
        stateItems(ui.pageState(), "task") { task ->
            val card = task.card
            item { GroupTitle(stringResource(R.string.task_details_caps)) }
            item {
                PPCard(tag = "task.details") {
                    InfoRow(stringResource(R.string.task_created_by_label), listOfNotNull(card.createdBy, task.createdDay).joinToString(" · "), tag = "task.createdBy")
                    InfoRow(stringResource(R.string.task_due), listOfNotNull(card.dueLabel, card.dueSecondary).joinToString(" · "), tag = "task.due")
                    val people = card.managers + card.operatives
                    InfoRow(stringResource(R.string.task_assigned_to), people.joinToString(", ").ifBlank { stringResource(R.string.task_nobody_assigned) }, tag = "task.assigned")
                }
            }
            task.removedNote?.let { note -> item {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.AmberText,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.AmberTint).padding(12.dp).testTag("task.removedNote"),
                )
            } }
            if (task.checklist.isNotEmpty()) {
                item { GroupTitle(stringResource(R.string.task_checklist_caps) + " · " + stringResource(R.string.task_checklist_done, card.checklistDone, card.checklistTotal)) }
                item {
                    PPCard(tag = "task.checklist") {
                        task.checklist.forEachIndexed { index, (title, ticked) ->
                            if (index > 0) RowDivider(start = 44.dp)
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("task.checklist.$index"), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (ticked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (ticked) PPInk.Green else PPInk.Ink3,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(title, style = MaterialTheme.typography.bodyMedium, color = if (ticked) PPInk.Ink2 else PPInk.Ink, textDecoration = if (ticked) TextDecoration.LineThrough else null)
                            }
                        }
                    }
                }
            }
            val files = task.photos + if (task.hasFile) 1 else 0
            if (files > 0) {
                item { GroupTitle(stringResource(R.string.task_attachments_caps, files)) }
                item {
                    PPCard(tag = "task.attachments") {
                        (1..task.photos).forEach { number ->
                            val label = stringResource(R.string.task_photo, number)
                            val url = task.imageUrls.getOrNull(number - 1)
                            // iOS passes no file name for an attached image (`reportFileName: ""`).
                            val report = url?.let { FileReportTarget(TASK_ATTACHMENT_SURFACE, card.id, it) }
                            AttachmentRow(url, label, label, Icons.Rounded.Image, "task.attachment.image.$number", onOpenAttachment, report, onReportFile)
                        }
                        if (task.hasFile) {
                            val title = task.fileName ?: stringResource(R.string.task_file)
                            val report = task.fileUrl?.let { FileReportTarget(TASK_ATTACHMENT_SURFACE, card.id, it, task.fileName.orEmpty()) }
                            AttachmentRow(task.fileUrl, title, title, Icons.Rounded.Description, "task.attachment.file", onOpenAttachment, report, onReportFile)
                        }
                    }
                }
            }
            val proof = task.completionPhotos.isNotEmpty() || task.completionFiles.isNotEmpty()
            if (task.completedBy != null || task.completedDay != null || task.completionNotes != null || proof) {
                item { GroupTitle(stringResource(R.string.task_completion_caps)) }
                item {
                    PPCard(tag = "task.completion") {
                        // iOS draws "Completed by <name>" only when there is a name, and the completion date as its own line
                        // only when there is one; neither shows an empty placeholder.
                        task.completedBy?.let { InfoRow(stringResource(R.string.task_completed_by), it, tag = "task.completedBy") }
                        task.completedDay?.let { InfoRow(stringResource(R.string.task_completed_on), it, tag = "task.completedDay") }
                        task.completionNotes?.let { InfoRow(stringResource(R.string.task_completion_notes), it) }
                        // iOS `completionSummarySection`: each proof photo opens `TaskAttachmentViewerItem(url:, title: "Proof
                        // photo")` and each file the viewer too, with `completionReportTarget(url)` (surface "task_attachment",
                        // no file name). Only a link `safeExternalUrl` accepted opens; a refused one shows no link.
                        val proofTitle = stringResource(R.string.task_proof_photo)
                        task.completionPhotos.forEachIndexed { index, photo ->
                            val label = stringResource(R.string.task_photo, index + 1)
                            val report = FileReportTarget(TASK_ATTACHMENT_SURFACE, card.id, photo.ref)
                            AttachmentRow(photo.link, proofTitle, label, Icons.Rounded.Image, "task.completion.image.${index + 1}", onOpenAttachment, report, onReportFile)
                        }
                        // The rulebook's reader gives no file name for a completion file, so the row says the app's "File"
                        // (iOS names it from the link's last part in Swift, `completionFileLabel`; not copied).
                        val fileLabel = stringResource(R.string.task_file)
                        task.completionFiles.forEachIndexed { index, file ->
                            val report = FileReportTarget(TASK_ATTACHMENT_SURFACE, card.id, file.ref)
                            AttachmentRow(file.link, fileLabel, fileLabel, Icons.Rounded.Description, "task.completion.file.${index + 1}", onOpenAttachment, report, onReportFile)
                        }
                    }
                }
            }
        }
    }
}

/**
 * One attachment row ([AttachedRow], as the deadline's Attached card): [label] with no value placeholder, and a chevron
 * only when there is a link to open. A tap opens the attachment viewer with the stored link and [title] (the viewer asks
 * `safeExternalUrl`); a long press offers "Report a problem with this file" when the rulebook allows it for [report]
 * (iOS `.fileReportContextMenu`).
 */
@Composable
private fun AttachmentRow(
    url: String?,
    title: String,
    label: String,
    icon: ImageVector,
    tag: String,
    onOpen: (String, String) -> Unit,
    report: FileReportTarget?,
    onReport: (FileReportTarget) -> Unit,
) {
    val menu = rememberFileReportMenu(report)
    Box {
        AttachedRow(icon, PPInk.Blue, null, label, chevron = url != null, tag = tag, menu = menu, onClick = url?.let { { onOpen(it, title) } })
        FileReportMenu(menu, tag, onReport)
    }
}

/** iOS `FileReportTarget(surface: "task_attachment", …)`: the rulebook's `FILE_REPORT_SURFACES` code for a task's files. */
private const val TASK_ATTACHMENT_SURFACE = "task_attachment"
