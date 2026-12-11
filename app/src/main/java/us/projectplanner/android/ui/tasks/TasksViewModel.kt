package us.projectplanner.android.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.JobTasksState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskDetailState
import us.projectplanner.android.data.TaskHubState
import us.projectplanner.android.data.TasksData
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** One task card, copied from the rulebook's answers ([TaskBoardState.Ready]). Display only. */
data class TaskCardUi(
    val id: String,
    val title: String,
    val details: String?,
    val statusLabel: String,
    val statusTone: String,
    val priorityLabel: String,
    val priorityTone: String,
    val dueLabel: String,
    val dueSecondary: String?,
    val dueTone: String,
    val overdue: Boolean,
    val checklistDone: Int,
    val checklistTotal: Int,
    /** "P-104 · High Street" of the task's job; null when the job is not loaded. */
    val jobLine: String?,
    val jobIsSmallWorks: Boolean,
    val managers: List<String>,
    val operatives: List<String>,
    val createdBy: String?,
) {
    companion object {
        fun from(board: TaskBoardState.Ready, task: JsonObject): TaskCardUi? {
            val id = task.text("id") ?: return null
            val words = board.words[id] ?: return null
            val people = board.people[id]
            val job = task.text("projectId")?.let { pid -> board.jobs[pid] ?: board.jobs.entries.firstOrNull { it.key.equals(pid, ignoreCase = true) }?.value }
            return TaskCardUi(
                id = id,
                title = task.text("title").orEmpty(),
                details = task.text("details")?.takeIf { it.isNotBlank() },
                statusLabel = words.statusLabel,
                statusTone = words.statusTone,
                priorityLabel = words.priorityLabel,
                priorityTone = words.priorityTone,
                dueLabel = words.dueLabel,
                dueSecondary = words.dueSecondary,
                dueTone = words.dueTone,
                overdue = words.overdue,
                checklistDone = words.checklistDone,
                checklistTotal = words.checklistTotal,
                jobLine = job?.let { listOfNotNull(it.text("jobNumber"), it.text("siteName")).filter(String::isNotBlank).joinToString(" · ") },
                jobIsSmallWorks = job?.text("collection") == "smallWorks",
                managers = people?.managers.orEmpty(),
                operatives = people?.operatives.orEmpty(),
                createdBy = task.text("createdBy")?.takeIf { it.isNotBlank() },
            )
        }

        fun list(board: TaskBoardState.Ready, tasks: List<JsonObject>): List<TaskCardUi> = tasks.mapNotNull { from(board, it) }
    }
}

/** The Tasks hub (iOS `TasksDetailView`), read only. */
sealed interface TasksHubUi {
    data object Loading : TasksHubUi
    data object RulesUnavailable : TasksHubUi
    data class Ready(
        /** `TASK_SCOPES`, shown only when `taskAccess.seesEveryone`. */
        val scopes: List<Pair<String, String>>,
        val scope: String,
        /** `TASK_TABS` with their `taskTabCounts`. */
        val tabs: List<Triple<String, String, Int>>,
        val tab: String,
        val tasks: List<TaskCardUi>,
        val offline: Boolean,
    ) : TasksHubUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TasksHubViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<TasksData?>(null)
    private val scope = MutableStateFlow<String?>(null)
    /** Null: `TASK_DEFAULT_TAB` (the first of `TASK_TABS`, Active). */
    private val tab = MutableStateFlow<String?>(null)

    val ui: StateFlow<TasksHubUi> = data
        .flatMapLatest { it?.hub(scope) ?: flowOf(TaskHubState.Loading) }
        .let { hub -> combine(hub, tab) { h, t -> present(h, t) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TasksHubUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = TasksData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope)
    }

    fun chooseScope(key: String) {
        scope.value = key
    }

    fun chooseTab(key: String) {
        tab.value = key
    }

    companion object {
        internal fun present(state: TaskHubState, chosenTab: String?): TasksHubUi = when (state) {
            TaskHubState.Loading -> TasksHubUi.Loading
            TaskHubState.RulesUnavailable -> TasksHubUi.RulesUnavailable
            is TaskHubState.Ready -> {
                val board = state.board
                val tab = chosenTab?.takeIf { key -> board.tabLabels.any { it.first == key } } ?: board.tabLabels.first().first
                TasksHubUi.Ready(
                    scopes = if (board.access["seesEveryone"] == true) board.scopes else emptyList(),
                    scope = state.scope,
                    tabs = board.tabLabels.map { (key, label) -> Triple(key, label, state.slice.counts[key] ?: 0) },
                    tab = tab,
                    tasks = TaskCardUi.list(board, state.slice.tabs[tab].orEmpty()),
                    offline = board.failedSources > 0,
                )
            }
        }
    }
}

/** A job's Tasks page (iOS `ProjectDetailView.tasksContent`). Pills: `mine` (Assigned to me), then `TASK_TABS`. */
sealed interface JobTasksUi {
    data object Loading : JobTasksUi
    data object RulesUnavailable : JobTasksUi

    /** The job isn't among the loaded jobs: "Project unavailable", as the job's own page (known issue #19). */
    data object NotFound : JobTasksUi
    data class Ready(
        /** `taskTabCounts` over the job's tasks, with `TASK_TABS` labels. */
        val counts: List<Triple<String, String, Int>>,
        /** `mine`, `active`, `overdue` or `completed`. */
        val pill: String,
        val tasks: List<TaskCardUi>,
        val offline: Boolean,
    ) : JobTasksUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobTasksViewModel @Inject constructor() : ViewModel() {
    private val source = MutableStateFlow<Pair<TasksData, String>?>(null)
    /** iOS default: Active. */
    private val pill = MutableStateFlow("active")

    val ui: StateFlow<JobTasksUi> = source
        .flatMapLatest { it?.first?.job(it.second) ?: flowOf(JobTasksState.Loading) }
        .let { job -> combine(job, pill) { j, p -> present(j, p) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobTasksUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String) {
        if (source.value != null) return
        source.value = TasksData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope) to jobId
    }

    fun choose(next: String) {
        pill.value = next
    }

    companion object {
        internal fun present(state: JobTasksState, pill: String): JobTasksUi = when (state) {
            JobTasksState.Loading -> JobTasksUi.Loading
            JobTasksState.RulesUnavailable -> JobTasksUi.RulesUnavailable
            JobTasksState.NotFound -> JobTasksUi.NotFound
            is JobTasksState.Ready -> JobTasksUi.Ready(
                counts = state.board.tabLabels.map { (key, label) -> Triple(key, label, state.slice.counts[key] ?: 0) },
                pill = pill,
                tasks = TaskCardUi.list(state.board, if (pill == "mine") state.mine else state.slice.tabs[pill].orEmpty()),
                offline = state.board.failedSources > 0,
            )
        }
    }
}

/** A task's page (iOS `CompletedTaskDetailView`), read only. */
sealed interface TaskDetailUi {
    data object Loading : TaskDetailUi
    data object RulesUnavailable : TaskDetailUi
    data object NotFound : TaskDetailUi
    data class Ready(
        val card: TaskCardUi,
        val createdDay: String?,
        /** `TASK_COPY.detail.reassign` when someone on the task was removed (`taskAssigneeDisplay`), else null. */
        val removedNote: String?,
        /** Checklist items with their `taskItemTicked` answer. */
        val checklist: List<Pair<String, Boolean>>,
        /** Attached photos (count) and the attached file's name. */
        val photos: Int,
        val hasFile: Boolean,
        val fileName: String?,
        val completedBy: String?,
        val completedDay: String?,
        val completionNotes: String?,
        val completionPhotos: Int,
        val completionFiles: Int,
        val offline: Boolean,
        /**
         * The stored attachment links as the task holds them (`attachedFileURL`, `attachedImageURLs`), for the attachment
         * viewer, which opens only what `safeExternalUrl` accepts (iOS `TaskAttachmentViewerSheet`, parity A24).
         */
        val fileUrl: String? = null,
        val imageUrls: List<String> = emptyList(),
    ) : TaskDetailUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TaskDetailViewModel @Inject constructor() : ViewModel() {
    private val source = MutableStateFlow<Pair<TasksData, String>?>(null)

    val ui: StateFlow<TaskDetailUi> = source
        .flatMapLatest { it?.first?.task(it.second) ?: flowOf(TaskDetailState.Loading) }
        .map(::present)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TaskDetailUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel, taskId: String) {
        if (source.value != null) return
        source.value = TasksData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope) to taskId
    }

    companion object {
        private fun count(task: JsonObject, name: String) = (task[name] as? JsonArray)?.size ?: 0

        internal fun present(state: TaskDetailState): TaskDetailUi = when (state) {
            TaskDetailState.Loading -> TaskDetailUi.Loading
            TaskDetailState.RulesUnavailable -> TaskDetailUi.RulesUnavailable
            TaskDetailState.NotFound -> TaskDetailUi.NotFound
            is TaskDetailState.Ready -> {
                val task = state.task
                val card = TaskCardUi.from(state.board, task)
                if (card == null) TaskDetailUi.RulesUnavailable else {
                    val items = (task["items"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.text("title") } ?: emptyList()
                    TaskDetailUi.Ready(
                        card = card,
                        createdDay = state.createdDay,
                        removedNote = state.reassignNote.takeIf { state.board.access["canEdit"] == true && state.board.people[card.id]?.anyRemoved == true },
                        checklist = items.zip(state.ticked),
                        photos = count(task, "attachedImageURLs"),
                        hasFile = !task.text("attachedFileURL").isNullOrBlank(),
                        fileName = task.text("attachedFileName")?.takeIf { it.isNotBlank() },
                        completedBy = task.text("completedBy")?.takeIf { it.isNotBlank() },
                        completedDay = state.completedDay,
                        completionNotes = task.text("completionNotes")?.takeIf { it.isNotBlank() },
                        completionPhotos = count(task, "completionImages"),
                        completionFiles = count(task, "completionFiles"),
                        offline = state.board.failedSources > 0,
                        fileUrl = task.text("attachedFileURL")?.takeIf { it.isNotBlank() },
                        imageUrls = (task["attachedImageURLs"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content.orEmpty() }.orEmpty(),
                    )
                }
            }
        }
    }
}
