package us.projectplanner.android.ui.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.WorksListState
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.HeaderChip
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedControl
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.site.jobLine
import us.projectplanner.android.ui.theme.PPFamily

/** A job New task can go on, as the picker lists it. */
data class TaskJobRow(val id: String, val jobNumber: String, val siteName: String, val address: String?)

/** One list's jobs, and the ids `worksInTab` puts under each chip (`active`, `upcoming`, `completed`). */
data class TaskJobChoices(val jobs: List<TaskJobRow>, val tabs: Map<String, Set<String>>) {
    /** The jobs under chip [tab]; `all` is every job. */
    fun under(tab: String): List<TaskJobRow> = if (tab == ALL_TASK_JOBS) jobs else jobs.filter { it.id in tabs[tab].orEmpty() }
}

internal const val ALL_TASK_JOBS = "all"

/** The jobs this person sees (`visibleJobs`), the same ones whose own Tasks page they can open, in the list's order. */
internal fun taskJobChoices(state: WorksListState): PageState<TaskJobChoices> = when (state) {
    WorksListState.Loading -> PageState.Loading
    WorksListState.RulesUnavailable -> PageState.RulesUnavailable
    is WorksListState.Ready -> PageState.Ready(
        TaskJobChoices(
            jobs = state.visible.map { job ->
                TaskJobRow(job.text("id").orEmpty(), job.text("jobNumber").orEmpty(), job.text("siteName").orEmpty(), job.text("siteAddress")?.takeIf(String::isNotBlank))
            },
            tabs = state.tabs.mapValues { (_, jobs) -> jobs.mapNotNull { it.text("id") }.toSet() },
        ),
        offline = state.failedSources > 0,
    )
}

/**
 * "New task" on the Tasks page itself: pick the job, then the form a job's own Tasks page opens, with that job locked
 * ([TaskEditController.openNew], RULEBOOK §34 "Form"). Who gets the button is `taskAccess.canCreate`; which jobs are
 * listed is `visibleJobs` and under which chip `worksInTab`. Nothing is written here.
 */
class HubNewTask(
    val controller: TaskEditController,
    private val board: () -> TaskBoardState,
    /** The Projects (`projects`) or Small works (`smallWorks`) list; read only while the picker is open. */
    jobs: (kind: String) -> Flow<WorksListState>,
    scope: CoroutineScope,
) {
    private val _picking = MutableStateFlow(false)

    /** The job picker is open. */
    val picking: StateFlow<Boolean> = _picking

    val projects: StateFlow<PageState<TaskJobChoices>> = list(jobs("projects"), scope)
    val smallWorks: StateFlow<PageState<TaskJobChoices>> = list(jobs("smallWorks"), scope)

    private fun list(jobs: Flow<WorksListState>, scope: CoroutineScope): StateFlow<PageState<TaskJobChoices>> =
        jobs.map(::taskJobChoices).stateIn(scope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun start() {
        _picking.value = true
    }

    fun close() {
        _picking.value = false
    }

    /** The job was tapped: the form opens on it, once the tasks are read. */
    fun pick(jobId: String) {
        val ready = board() as? TaskBoardState.Ready ?: return
        _picking.value = false
        controller.openNew(ready, jobId)
    }
}

/**
 * [hub]'s pages over the Tasks page: the job picker, then the form; [content] is the Tasks page, with the "Task created"
 * toast. The same hosts as a job's Tasks page.
 */
@Composable
internal fun HubNewTaskHost(hub: HubNewTask?, content: @Composable () -> Unit) {
    if (hub == null) return content()
    val c = hub.controller
    val form by c.form.collectAsStateWithLifecycle()
    val picking by hub.picking.collectAsStateWithLifecycle()
    val opened = form
    when {
        opened != null -> {
            BackHandler(onBack = c::cancelForm)
            TaskFormHost(c, opened)
        }
        picking -> {
            BackHandler(onBack = hub::close)
            val projects by hub.projects.collectAsStateWithLifecycle()
            val smallWorks by hub.smallWorks.collectAsStateWithLifecycle()
            TaskJobPickerContent(projects, smallWorks, onClose = hub::close, onPick = hub::pick)
        }
        else -> TaskToastHost(c, content)
    }
    TaskAlertHost(c)
}

/**
 * Which job the new task goes on, as the iPhone picks a job for a site audit (`SiteAuditProjectPickerView`): Projects or
 * Small works, the All / Active / Upcoming / Completed chips (Active first), and one tap on the job. The iPhone's own
 * Tasks page has no New task button (known issue #725).
 */
@Composable
internal fun TaskJobPickerContent(
    projects: PageState<TaskJobChoices>,
    smallWorks: PageState<TaskJobChoices>,
    onClose: () -> Unit,
    onPick: (String) -> Unit,
) {
    var small by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf("active") }
    PPPage(
        plainBar = true,
        title = stringResource(if (small) R.string.works_small_works_title else R.string.works_projects_title),
        tag = "taskJobPicker",
        onBack = null,
        inlineTitle = true,
        actions = {
            TextButton(onClick = onClose, modifier = Modifier.testTag("taskJobPicker.close")) {
                Text(stringResource(R.string.close), color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        },
        header = {
            Row(Modifier.padding(top = 12.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TASK_JOB_TABS.forEach { (id, name) -> HeaderChip(stringResource(name), tab == id, "taskJobPicker.filter.$id") { tab = id } }
            }
        },
    ) {
        item {
            PPSegmentedControl(
                segments = listOf(PPSegment("taskJobPicker.projects"), PPSegment("taskJobPicker.smallWorks")),
                selectedIndex = if (small) 1 else 0,
                onSelect = { small = it == 1 },
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
            ) { index, selected ->
                Text(
                    stringResource(if (index == 0) R.string.works_projects_title else R.string.works_small_works_title),
                    style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = PPInk.Ink,
                )
            }
        }
        stateItems(if (small) smallWorks else projects, "taskJobPicker") { choices ->
            val jobs = choices.under(tab)
            if (jobs.isEmpty()) item { NoJobs(small, tab) }
            else itemsIndexed(jobs, key = { index, job -> "$index-${job.id}" }) { _, job ->
                PPCard {
                    MenuRow(
                        title = jobLine(job.jobNumber, job.siteName),
                        icon = if (small) Icons.Rounded.Construction else Icons.Rounded.Folder,
                        tag = "taskJobPicker.row.${job.id}",
                        onClick = { onPick(job.id) },
                        subtitle = job.address,
                        family = if (small) PPFamily.Trade else PPFamily.Sites,
                        titleWeight = FontWeight.Medium,
                        titleSize = 16.sp,
                    )
                }
            }
        }
    }
}

/** iOS `ContentUnavailableView`: "No projects" with the chip to change. */
@Composable
private fun NoJobs(small: Boolean, tab: String) {
    PPCard(tag = "taskJobPicker.empty") {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(if (small) R.string.task_job_none_small_works else R.string.task_job_none_projects),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink,
            )
            Text(
                stringResource(
                    when (tab) {
                        "active" -> R.string.task_job_none_active
                        "upcoming" -> R.string.task_job_none_upcoming
                        "completed" -> R.string.task_job_none_completed
                        else -> R.string.task_job_none_all
                    },
                ),
                style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
            )
        }
    }
}

/** `worksInTab`'s chips in the iPhone's order (`SiteAuditProjectFilter`). */
private val TASK_JOB_TABS = listOf(
    ALL_TASK_JOBS to R.string.works_all, "active" to R.string.works_active, "upcoming" to R.string.works_upcoming, "completed" to R.string.works_completed,
)
