package us.projectplanner.android.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.FilteredTasks
import us.projectplanner.android.data.JobTasksState
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LeaveApprovalsData
import us.projectplanner.android.data.LeaveApprovalsState
import us.projectplanner.android.data.LeaveDecider
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OwnQualificationReminders
import us.projectplanner.android.data.OwnQualificationRemindersData
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredLink
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskDetailState
import us.projectplanner.android.data.TaskEditor
import us.projectplanner.android.data.TaskSave
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.data.TaskHubState
import us.projectplanner.android.data.TaskListFilters
import us.projectplanner.android.data.TaskSearchPanel
import us.projectplanner.android.data.TasksData
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.NewTaskJob
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.rulebook.newTaskJobs
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.leave.HubLeaveDecisions
import us.projectplanner.android.ui.leave.LeaveApprovalsUi
import us.projectplanner.android.ui.leave.LeaveDecisionsController
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject
import javax.inject.Provider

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
    /** "P-104 High Street" of the task's job; null when the job is not loaded. */
    val jobLine: String?,
    val jobIsSmallWorks: Boolean,
    val managers: List<String>,
    val operatives: List<String>,
    val createdBy: String?,
    /** Everybody on the task once, managers first: the name, and whether they were removed ([TaskPeople.assignees]). */
    val assignees: List<Pair<String, Boolean>> = emptyList(),
) {
    companion object {
        fun from(board: TaskBoardState.Ready, task: JsonObject): TaskCardUi? {
            val id = task.text("id") ?: return null
            val words = board.words[id] ?: return null
            val people = board.people[id]
            val job = board.jobOf(task)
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
                jobLine = job?.let { listOfNotNull(it.text("jobNumber"), it.text("siteName")).filter(String::isNotBlank).joinToString(" ") },
                jobIsSmallWorks = job?.text("collection") == "smallWorks",
                managers = people?.managers.orEmpty(),
                operatives = people?.operatives.orEmpty(),
                createdBy = task.text("createdBy")?.takeIf { it.isNotBlank() },
                assignees = people?.assignees.orEmpty(),
            )
        }

        fun list(board: TaskBoardState.Ready, tasks: List<JsonObject>): List<TaskCardUi> = tasks.mapNotNull { from(board, it) }
    }
}

/** The buttons on the hub's cards: loading, no rulebook answer, or ready ([TaskEditController.cardActionsFor]). */
sealed interface TaskCardActionsState {
    data object Loading : TaskCardActionsState
    data object RulesUnavailable : TaskCardActionsState
    data class Ready(val byTask: Map<String, TaskCardAction>) : TaskCardActionsState
}

/** The Tasks hub (iOS `TasksDetailView`). Its cards' buttons are [TasksHubViewModel.cardActions]. */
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
        /** Filters (n), the sort menu, the chips and the sheet; null only in tests that leave them out. */
        val filter: TaskFilterUi? = null,
        /** The tasks were not read and none are held ([TaskBoardState.Ready.tasksUnread]): iOS `errorState` with Retry when the read failed. */
        val unread: NotRead? = null,
        /** The search box; null only in tests that leave it out. */
        val search: TaskSearchPanel? = null,
        /** `taskAccess(role).canCreate`: "New task" shows in the bar. */
        val canCreate: Boolean = false,
    ) : TasksHubUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TasksHubViewModel @Inject constructor(
    private val filterStore: TaskFilterStore,
    private val editing: Provider<TaskEditor>,
    private val attaching: Provider<TaskAttachingFactory>,
    private val decider: Provider<LeaveDecider>,
    private val sends: Provider<PageSends>,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    /** [TasksData.hub] of the open session. */
    private val source = MutableStateFlow<((Flow<String?>) -> Flow<TaskHubState>)?>(null)
    private val engine = MutableStateFlow<RulebookEngine?>(null)
    private val leave = MutableStateFlow<Flow<LeaveApprovalsState>?>(null)
    private val qualifications = MutableStateFlow<Flow<OwnQualificationReminders>?>(null)

    /** Each "Try again" on the cards' buttons: a new value, so they are asked of the rulebook again. */
    private val retries = MutableStateFlow(0)

    /** Each "Try again" of the page ([us.projectplanner.android.data.PlannedListener.retryAsks]), once it is open. */
    private val asked = MutableStateFlow<Flow<Unit>?>(null)

    private val _controller = MutableStateFlow<TaskEditController?>(null)
    /** Start / Complete / Reopen on the cards (parity A42); null until [open]. */
    val controller: StateFlow<TaskEditController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.failedTold()
    }
    private val filtering = MutableStateFlow<TaskListFilters?>(null)
    private val scope = MutableStateFlow<String?>(null)
    private var preference: TaskFilterPreference? = null
    /** Null: `TASK_DEFAULT_TAB` (the first of `TASK_TABS`, Active). */
    private val tab = MutableStateFlow<String?>(null)
    private val choices = TaskFilterChoices(TaskFilterPreference.MAIN)

    private val hub: StateFlow<TaskHubState> = source
        .flatMapLatest { it?.invoke(scope) ?: flowOf(TaskHubState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TaskHubState.Loading)

    private val _search = MutableStateFlow("")
    /** The words typed in the search box. */
    val search: StateFlow<String> = _search

    /** The search is its own step after the filters, so a letter typed asks the rulebook only for the search. */
    val ui: StateFlow<TasksHubUi> = combine(hub, choices.state, filtering) { h, r, f -> Triple(h, r, f) }
        .mapLatest { (h, stored, f) ->
            val r = choices.keepOffered((h as? TaskHubState.Ready)?.board, stored, f)
            Listed(h, r, f, filtered(h, r, f))
        }
        .let { listed -> combine(listed, tab, _search) { l, t, q -> Triple(l, t, q) } }
        .mapLatest { (l, t, q) -> build(l, t, q) }
        // The tasks can be there and only their filters, sort or search without an answer: those are asked again too.
        .startedAgain(asked.flatMapLatest { it ?: emptyFlow() }) { it == TasksHubUi.RulesUnavailable }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TasksHubUi.Loading)

    /** [filtered]: [hub]'s tasks with the filters and sort on; null while either is unread, or without the rules. */
    internal data class Listed(val hub: TaskHubState, val remembered: RememberedTaskFilters, val filtering: TaskListFilters?, val filtered: FilteredTasks?)

    private val picking = MutableStateFlow(false)

    /**
     * New task's job, picked first (web's Tasks page, RULEBOOK 1.188.0 §21): the jobs `newTaskJobs` offers of those loaded,
     * again as more come; null while it is not asked. The iPhone has New task on a job's page only.
     */
    val newTaskJobs: StateFlow<PageState<List<NewTaskJob>>?> = combine(picking, hub, engine, retries) { on, h, e, _ -> if (on) h to e else null }
        .mapLatest { asked -> asked?.let { (h, e) -> jobsOffered(h, e) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Each card's button, whatever tab or filter is on; asked again as the tasks change. */
    val cardActions: StateFlow<TaskCardActionsState> = cardActionsOf(hub, engine, retries)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TaskCardActionsState.Loading)

    private val _decisions = MutableStateFlow<HubLeaveDecisions?>(null)
    /** Approve, Decline and the rest on "Annual leave approvals"; null until [open]. */
    internal val decisions: StateFlow<HubLeaveDecisions?> = _decisions

    /**
     * "Annual leave approvals" above the tasks: on its own, so neither waits for the other. Each list is passed to
     * [decisions] to ask what every request offers: without that a card has no buttons.
     */
    val approvals: StateFlow<LeaveApprovalsUi> = leave
        .flatMapLatest { it ?: flowOf(LeaveApprovalsState.Loading) }
        .map(LeaveApprovalsUi::of)
        .onEach { if (it is LeaveApprovalsUi.Shown) _decisions.value?.controller?.check(it.records) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LeaveApprovalsUi.None)

    /** "Qualification reminders" above the tasks of somebody in operative mode: on its own, as [approvals]. */
    val reminders: StateFlow<OwnQualificationReminders> = qualifications
        .flatMapLatest { it ?: flowOf(OwnQualificationReminders.None) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OwnQualificationReminders.None)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (source.value != null) return
        val org = shared.organization(session)
        val decider = decider.get()
        open(
            session, shared.engine, TasksData(shared.engine, org, session, viewModelScope)::hub, LeaveApprovalsData(shared.engine, org, session).state,
            TaskEditController(
                shared.engine, editing.get(), viewModelScope, session,
                latestTasks = { (hub.value as? TaskHubState.Ready)?.board?.allTasks },
                attaching = attaching.get().of(shared.engine, shared.listener, session, org.viewer),
                sendScope = sends.get(),
            ),
            LeaveDecisionsController(decider, viewModelScope, session) { decider.basis(session, org) },
            OwnQualificationRemindersData(shared.engine, org, session).state,
            asked = shared.listener.retryAsks,
        )
    }

    /** [open] with its parts given: the tasks, the leave waiting, what a card's button and a decision go through, and the reminders. */
    internal fun open(
        session: Session,
        engine: RulebookEngine,
        tasks: (Flow<String?>) -> Flow<TaskHubState>,
        leave: Flow<LeaveApprovalsState>,
        cards: TaskEditController,
        decisions: LeaveDecisionsController,
        reminders: Flow<OwnQualificationReminders> = flowOf(OwnQualificationReminders.None),
        asked: Flow<Unit>? = null,
    ) {
        this.engine.value = engine
        this.asked.value = asked
        _controller.value = cards
        _decisions.value = HubLeaveDecisions(decisions)
        source.value = tasks
        this.leave.value = leave
        qualifications.value = reminders
        filtering.value = TaskListFilters(engine, session.timeZone)
        val preference = TaskFilterPreference(engine, filterStore)
        this.preference = preference
        scope.value = preference.shownTo()
        viewModelScope.launch { choices.load(preference, session.organizationId, asked) }
        // As [JobTasksViewModel]: New task opened before the people lists were read. The tasks are only read while it waits.
        viewModelScope.launch {
            cards.form.map { it?.waitsForPeople == true && !it.busy }.distinctUntilChanged()
                .flatMapLatest { waits -> if (waits) hub.map { (it as? TaskHubState.Ready)?.board }.distinctUntilChanged() else flowOf(null) }
                .collectLatest { it?.let { ready -> cards.peopleCame(ready) } }
        }
    }

    /** "New task": which job it is for comes first. */
    fun newTask() {
        picking.value = true
    }

    /** Back from the jobs: no task. */
    fun closeJobs() {
        picking.value = false
    }

    /** The New task form on the [job] picked. */
    fun pickJob(job: NewTaskJob) {
        val board = (hub.value as? TaskHubState.Ready)?.board ?: return
        picking.value = false
        _controller.value?.openNew(board, job.id, job.collection)
    }

    fun setFilters(next: TaskFilterSet) = choices.setFilters(next)

    fun chooseSort(key: String) {
        viewModelScope.launch { choices.setSort(key) }
    }

    /** Kept on this phone, as iOS (`pp.tasks.scope`). */
    fun chooseScope(key: String) {
        scope.value = key
        preference?.saveShownTo(key)
    }

    /** The button on [taskId]'s card ([TaskEditController.actOnCard]). */
    fun act(taskId: String) {
        val offered = (cardActions.value as? TaskCardActionsState.Ready)?.byTask?.get(taskId) ?: return
        val task = (hub.value as? TaskHubState.Ready)?.tasks?.firstOrNull { it.text("id") == taskId } ?: return
        _controller.value?.actOnCard(task, offered)
    }

    /** Try again on "Couldn't load the rules — try again" of the cards or of New task's jobs. */
    fun retryActions() {
        retries.value += 1
    }

    /** [TaskEditController.filled] of New task or the complete step. */
    fun filled(): String? = _controller.value?.filled()

    /** New task or the complete step again as [filled] left it when Android closed the app; the tasks are read. */
    fun reopen(filled: String) {
        val board = (hub.value as? TaskHubState.Ready)?.board ?: return
        val task = TaskEditController.taskIdIn(filled)?.let { id -> board.visible.firstOrNull { it.text("id") == id } ?: return }
        _controller.value?.reopen(board, task, filled)
    }

    /**
     * iOS `TasksDetailView`: `tab` (Active) and `searchText` are the view's own, and so are a card's complete step and what
     * it said (and here New task); the filters, the sort and My tasks / Everyone are kept on the phone.
     */
    override fun startAgain() {
        tab.value = null
        _search.value = ""
        picking.value = false
        _controller.value?.pageClosed()
    }

    /** The page is gone: a save on its way, its files first, goes on ([TaskEditController.pageGone]). */
    override fun onCleared() {
        _controller.value?.pageGone()
    }

    fun chooseTab(key: String) {
        tab.value = key
    }

    fun search(typed: String) {
        _search.value = typed
    }

    companion object {
        /**
         * `newTaskJobs` over the jobs the page has: a job stored in both collections as both. Nothing offered while more jobs may
         * come, or when they were not read, is not "no jobs".
         */
        private suspend fun jobsOffered(hub: TaskHubState, engine: RulebookEngine?): PageState<List<NewTaskJob>> {
            if (hub !is TaskHubState.Ready || engine == null) return if (hub == TaskHubState.RulesUnavailable) PageState.RulesUnavailable else PageState.Loading
            val (smallWorks, projects) = hub.board.everyJob.partition { it.text("collection") == "smallWorks" }
            val jobs = engine.newTaskJobs(projects, smallWorks) ?: return PageState.RulesUnavailable
            return when {
                jobs.isNotEmpty() -> PageState.Ready(jobs)
                hub.board.moreJobsToCome -> PageState.Loading
                else -> PageState.Ready(jobs, unread = hub.board.jobsUnread)
            }
        }

        /** The cards' buttons for each list of tasks and [retries] value: a "Try again" asks the rulebook again when nothing else changed. */
        internal fun cardActionsOf(hub: Flow<TaskHubState>, engine: Flow<RulebookEngine?>, retries: Flow<Int>): Flow<TaskCardActionsState> =
            combine(hub, engine, retries) { h, e, _ -> h to e }.mapLatest { (h, e) ->
                if (h !is TaskHubState.Ready || e == null) TaskCardActionsState.Loading
                else TaskEditController.cardActionsFor(e, h.board, h.tasks)?.let { TaskCardActionsState.Ready(it) } ?: TaskCardActionsState.RulesUnavailable
            }

        /** The remembered filters and sort on the scope's tasks ([TaskListFilters.apply]), once all are known. */
        private suspend fun filtered(state: TaskHubState, remembered: RememberedTaskFilters, filtering: TaskListFilters?): FilteredTasks? =
            if (state !is TaskHubState.Ready || remembered !is RememberedTaskFilters.Ready) null
            else filtering?.apply(state.board, state.tasks, remembered.filters, remembered.sort, location = false)

        /** The hub with the filters, the sort and the search on; loading until they are known. */
        internal suspend fun build(listed: Listed, chosenTab: String?, query: String): TasksHubUi {
            val state = listed.hub
            return when (state) {
                TaskHubState.Loading -> TasksHubUi.Loading
                TaskHubState.RulesUnavailable -> TasksHubUi.RulesUnavailable
                is TaskHubState.Ready -> when (listed.remembered) {
                    RememberedTaskFilters.Loading -> TasksHubUi.Loading
                    RememberedTaskFilters.RulesUnavailable -> TasksHubUi.RulesUnavailable
                    is RememberedTaskFilters.Ready -> if (listed.filtering == null) TasksHubUi.Loading else {
                        val found = listed.filtered?.let { listed.filtering.search(state.board, it, query, location = false) }
                        if (found == null) TasksHubUi.RulesUnavailable else present(state, chosenTab, found)
                    }
                }
            }
        }

        /** [filtered]: the scope's tasks with the filters and sort on (tab counts follow the filters); null: as listed. */
        internal fun present(state: TaskHubState, chosenTab: String?, filtered: FilteredTasks? = null): TasksHubUi = when (state) {
            TaskHubState.Loading -> TasksHubUi.Loading
            TaskHubState.RulesUnavailable -> TasksHubUi.RulesUnavailable
            is TaskHubState.Ready -> {
                val board = state.board
                val slice = filtered?.slice ?: state.slice
                val tab = chosenTab?.takeIf { key -> board.tabLabels.any { it.first == key } } ?: board.tabLabels.first().first
                val filter = filtered?.let { TaskFilterUi.from(it.panel, tab) }
                if (filtered != null && filter == null) TasksHubUi.RulesUnavailable else TasksHubUi.Ready(
                    scopes = if (board.access["seesEveryone"] == true) board.scopes else emptyList(),
                    scope = state.scope,
                    tabs = board.tabLabels.map { (key, label) -> Triple(key, label, slice.counts[key] ?: 0) },
                    tab = tab,
                    tasks = TaskCardUi.list(board, slice.tabs[tab].orEmpty()),
                    offline = board.failedSources > 0,
                    filter = filter,
                    unread = board.tasksUnread,
                    search = filtered?.search,
                    canCreate = board.access["canCreate"] == true,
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
    /** It could not be read, so nobody can say that it is not there. */
    data class Unread(val why: NotRead) : JobTasksUi
    data class Ready(
        /** `taskTabCounts` over the job's tasks, with `TASK_TABS` labels. */
        val counts: List<Triple<String, String, Int>>,
        /** `mine`, `active`, `overdue` or `completed`. */
        val pill: String,
        val tasks: List<TaskCardUi>,
        val offline: Boolean,
        /** Filters (n), the sort menu, the chips and the sheet (no project / small works filter here); null only in tests. */
        val filter: TaskFilterUi? = null,
        /** `taskAccess(role).canCreate`: "New task" shows in the bar. */
        val canCreate: Boolean = false,
        /** `taskAccess(role).canEdit`: each card has the pencil (iOS `ProjectTaskRow.canShowSettingsCog`). */
        val canEdit: Boolean = false,
        /** As [TasksHubUi.Ready.unread]. */
        val unread: NotRead? = null,
        /** As [TasksHubUi.Ready.search]. */
        val search: TaskSearchPanel? = null,
    ) : JobTasksUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobTasksViewModel @Inject constructor(
    private val filterStore: TaskFilterStore,
    private val editing: Provider<TaskEditor>,
    private val attaching: Provider<TaskAttachingFactory>,
    private val sends: Provider<PageSends>,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    /** Every task ([TasksData.board]), and the job's ([TasksData.job]). */
    private class Source(val board: Flow<TaskBoardState>, val job: Flow<JobTasksState>, val jobId: String)

    private val source = MutableStateFlow<Source?>(null)

    private val _controller = MutableStateFlow<TaskEditController?>(null)
    /** New task and a card's Edit task (parity A42); null until [open]. */
    val controller: StateFlow<TaskEditController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.failedTold()
    }

    /** As [TasksHubViewModel.asked]. */
    private val asked = MutableStateFlow<Flow<Unit>?>(null)

    /** The board as last read, for the New task form's people and job. */
    private val board: StateFlow<TaskBoardState> = source
        .flatMapLatest { it?.board ?: flowOf(TaskBoardState.Loading) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, TaskBoardState.Loading)
    private val filtering = MutableStateFlow<TaskListFilters?>(null)
    /** iOS default: Active. */
    private val pill = MutableStateFlow(ACTIVE)
    private val choices = TaskFilterChoices(TaskFilterPreference.LOCATION)
    private val _search = MutableStateFlow("")
    /** As [TasksHubViewModel.search]. */
    val search: StateFlow<String> = _search

    val ui: StateFlow<JobTasksUi> = source
        .flatMapLatest { it?.job ?: flowOf(JobTasksState.Loading) }
        .let { job -> combine(job, choices.state, filtering) { j, r, f -> Triple(j, r, f) } }
        .mapLatest { (j, stored, f) ->
            val r = choices.keepOffered((j as? JobTasksState.Ready)?.board, stored, f)
            Listed(j, r, f, filtered(j, r, f))
        }
        .let { listed -> combine(listed, pill, _search) { l, p, q -> Triple(l, p, q) } }
        .mapLatest { (l, p, q) -> build(l, p, q) }
        .startedAgain(asked.flatMapLatest { it ?: emptyFlow() }) { it == JobTasksUi.RulesUnavailable }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobTasksUi.Loading)

    /** As [TasksHubViewModel.Listed]. */
    internal data class Listed(val job: JobTasksState, val remembered: RememberedTaskFilters, val filtering: TaskListFilters?, val filtered: FilteredTasks?)

    /** [kind]: the job's collection, `projects` or `smallWorks`. */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String? = null) {
        if (source.value != null) return
        val org = shared.organization(session)
        val tasks = TasksData(shared.engine, org, session, viewModelScope)
        open(
            session, shared.engine, tasks.board, tasks.job(jobId, kind), jobId,
            TaskEditController(
                shared.engine, editing.get(), viewModelScope, session,
                latestTasks = { (board.value as? TaskBoardState.Ready)?.allTasks },
                attaching = attaching.get().of(shared.engine, shared.listener, session, org.viewer),
                jobKind = kind,
                sendScope = sends.get(),
            ),
            asked = shared.listener.retryAsks,
        )
    }

    /** [open] with its parts given: every task, the job's, and what New task and a card's pencil go through. */
    internal fun open(
        session: Session, engine: RulebookEngine, board: Flow<TaskBoardState>, job: Flow<JobTasksState>, jobId: String, cards: TaskEditController,
        asked: Flow<Unit>? = null,
    ) {
        this.asked.value = asked
        source.value = Source(board, job, jobId)
        filtering.value = TaskListFilters(engine, session.timeZone)
        _controller.value = cards
        viewModelScope.launch { choices.load(TaskFilterPreference(engine, filterStore), session.organizationId, asked) }
        // New task opened before the people lists were read: they come into the open form.
        viewModelScope.launch {
            combine(this@JobTasksViewModel.board, cards.form) { b, form -> (b as? TaskBoardState.Ready)?.takeIf { form?.waitsForPeople == true && !form.busy } }
                .distinctUntilChanged()
                .collectLatest { it?.let { ready -> cards.peopleCame(ready) } }
        }
    }

    /** "New task": the form on this job, once the board is read. */
    fun newTask() {
        val ready = board.value as? TaskBoardState.Ready ?: return
        val jobId = source.value?.jobId ?: return
        _controller.value?.openNew(ready, jobId)
    }

    /** The pencil on [taskId]'s card: Edit task, as on the task's own page (iOS `EditProjectTaskView`). */
    fun edit(taskId: String) {
        val ready = board.value as? TaskBoardState.Ready ?: return
        _controller.value?.openEdit(ready, ready.visible.firstOrNull { it.text("id") == taskId } ?: return)
    }

    /** [TaskEditController.filled] of New task or Edit task. */
    fun filled(): String? = _controller.value?.filled()

    /** The form again as [filled] left it when Android closed the app, once the board is read. A task gone since stays closed. */
    fun reopen(filled: String) {
        viewModelScope.launch {
            val ready = board.first { it is TaskBoardState.Ready } as TaskBoardState.Ready
            val editing = TaskEditController.taskIdIn(filled)
            val task = editing?.let { id -> ready.visible.firstOrNull { it.text("id") == id } ?: return@launch }
            _controller.value?.reopen(ready, task, filled)
        }
    }

    fun choose(next: String) {
        pill.value = next
    }

    fun search(typed: String) {
        _search.value = typed
    }

    /**
     * iOS `ProjectDetailView`: `selectedProjectTaskScope` (Active), `projectTasksSearchText` and the task form belong to
     * the job's page, so they go when that closes.
     */
    override fun startAgain() {
        pill.value = ACTIVE
        _search.value = ""
        _controller.value?.pageClosed()
    }

    /** The page is gone: a save on its way, its files first, goes on ([TaskEditController.pageGone]). */
    override fun onCleared() {
        _controller.value?.pageGone()
    }

    fun setFilters(next: TaskFilterSet) = choices.setFilters(next)

    fun chooseSort(key: String) {
        viewModelScope.launch { choices.setSort(key) }
    }

    companion object {
        private const val ACTIVE = "active"

        /** iOS `jobTaskTab`: "Assigned to me" sorts and labels as Active. */
        internal fun tabOf(pill: String): String = if (pill == "mine") "active" else pill

        /** The remembered filters (project / small works never apply here) and sort on the job's tasks, once all are known. */
        private suspend fun filtered(state: JobTasksState, remembered: RememberedTaskFilters, filtering: TaskListFilters?): FilteredTasks? =
            if (state !is JobTasksState.Ready || remembered !is RememberedTaskFilters.Ready) null
            else filtering?.apply(state.board, state.tasks, remembered.filters, remembered.sort, location = true)

        /** The job's page with the filters, the sort and the search on. */
        internal suspend fun build(listed: Listed, pill: String, query: String): JobTasksUi {
            val state = listed.job
            return when (state) {
                is JobTasksState.Ready -> when (listed.remembered) {
                    RememberedTaskFilters.Loading -> JobTasksUi.Loading
                    RememberedTaskFilters.RulesUnavailable -> JobTasksUi.RulesUnavailable
                    is RememberedTaskFilters.Ready -> if (listed.filtering == null) JobTasksUi.Loading else {
                        val found = listed.filtered?.let { listed.filtering.search(state.board, it, query, location = true) }
                        if (found == null) JobTasksUi.RulesUnavailable else present(state, pill, found)
                    }
                }
                else -> present(state, pill)
            }
        }

        /** [filtered]: the job's tasks with the filters and sort on (counts follow the filters); null: as listed. */
        internal fun present(state: JobTasksState, pill: String, filtered: FilteredTasks? = null): JobTasksUi = when (state) {
            JobTasksState.Loading -> JobTasksUi.Loading
            JobTasksState.RulesUnavailable -> JobTasksUi.RulesUnavailable
            JobTasksState.NotFound -> JobTasksUi.NotFound
            is JobTasksState.Unread -> JobTasksUi.Unread(state.why)
            is JobTasksState.Ready -> {
                val slice = filtered?.slice ?: state.slice
                // iOS "Assigned to me": the filtered Active tasks assigned to the viewer, in the Active order chosen.
                val mine = if (filtered == null) state.mine else slice.tabs["active"].orEmpty().filter { it.text("id") in state.board.mineIds }
                val filter = filtered?.let { TaskFilterUi.from(it.panel, tabOf(pill)) }
                if (filtered != null && filter == null) JobTasksUi.RulesUnavailable else JobTasksUi.Ready(
                    counts = state.board.tabLabels.map { (key, label) -> Triple(key, label, slice.counts[key] ?: 0) },
                    pill = pill,
                    tasks = TaskCardUi.list(state.board, if (pill == "mine") mine else slice.tabs[pill].orEmpty()),
                    offline = state.board.failedSources > 0,
                    filter = filter,
                    canCreate = state.board.access["canCreate"] == true,
                    canEdit = state.board.access["canEdit"] == true,
                    unread = state.board.tasksUnread,
                    search = filtered?.search,
                )
            }
        }
    }
}

/** The task page's buttons: loading, no rulebook answer, or ready. */
sealed interface TaskActionsState {
    data object Loading : TaskActionsState
    data object RulesUnavailable : TaskActionsState
    data class Ready(val ui: TaskActionsUi) : TaskActionsState
}

/** A task's page (iOS `CompletedTaskDetailView`), with its buttons in [TaskDetailViewModel.actions]. */
sealed interface TaskDetailUi {
    data object Loading : TaskDetailUi
    data object RulesUnavailable : TaskDetailUi
    data object NotFound : TaskDetailUi
    /** It could not be read, so nobody can say that it is not there. */
    data class Unread(val why: NotRead) : TaskDetailUi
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
        /** The day and time on the organisation's clock ("5 Dec 2026, 14:05"). */
        val completedAt: String?,
        val completionNotes: String?,
        /**
         * The completion proof photos and files (`parseTaskDocument`'s `completionImages`, `completionFiles`), each with
         * `safeExternalUrl`'s link (null: refused, no link shows). iOS `CompletedTaskDetailView.completionSummarySection`.
         */
        val completionPhotos: List<StoredLink>,
        val completionFiles: List<StoredLink>,
        val offline: Boolean,
        /**
         * The stored attachment links as the task holds them (`attachedFileURL`, `attachedImageURLs`), for the attachment
         * viewer, which opens only what `safeExternalUrl` accepts (iOS `TaskAttachmentViewerSheet`, parity A24).
         */
        val fileUrl: String? = null,
        val imageUrls: List<String> = emptyList(),
        /** When it was created, as [completedAt]. */
        val createdAt: String? = null,
    ) : TaskDetailUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TaskDetailViewModel @Inject constructor(
    private val editing: TaskEditor, private val attaching: TaskAttachingFactory, private val sends: PageSends,
) : ViewModel(), SaysWhatFailed {
    private val source = MutableStateFlow<Pair<TasksData, String>?>(null)
    private val engine = MutableStateFlow<RulebookEngine?>(null)

    /** Each "Try again" on the buttons: a new value, so the buttons are asked of the rulebook again. */
    private val retries = MutableStateFlow(0)

    private val state: StateFlow<TaskDetailState> = source
        .flatMapLatest { it?.first?.task(it.second) ?: flowOf(TaskDetailState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TaskDetailState.Loading)

    val ui: StateFlow<TaskDetailUi> = state
        .map(::present)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TaskDetailUi.Loading)

    private val _controller = MutableStateFlow<TaskEditController?>(null)
    /** Edit, Start / Complete / Reopen, Save progress and Delete (parity A42); null until [open]. */
    val controller: StateFlow<TaskEditController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.failedTold()
    }

    /**
     * The page's buttons ([TaskEditController.actionsFor]), asked again as the task or the connection changes. Null
     * while loading; [TaskActionsState.RulesUnavailable] when the rulebook gave no answer.
     */
    val actions: StateFlow<TaskActionsState> = actionsOf(state, engine, editing.connection, retries) { editing.blocked() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TaskActionsState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, taskId: String) {
        if (source.value != null) return
        source.value = TasksData(shared.engine, shared.organization(session), session, viewModelScope) to taskId
        engine.value = shared.engine
        _controller.value = TaskEditController(
            shared.engine, editing, viewModelScope, session,
            attaching = attaching.of(shared.engine, shared.listener, session, shared.organization(session).viewer), sendScope = sends,
        )
    }

    /** The page is gone: a save on its way, its files first, goes on ([TaskEditController.pageGone]). */
    override fun onCleared() {
        _controller.value?.pageGone()
    }

    /** Try again on the buttons' "Couldn't load the rules — try again". */
    fun retryActions() {
        retries.value += 1
    }

    /** A rulebook action: Complete opens the complete step; Start and Reopen write at once. */
    fun act(action: String) {
        val s = state.value as? TaskDetailState.Ready ?: return
        val c = _controller.value ?: return
        val id = s.task.text("id") ?: return
        val isAssignee = id in s.board.mineIds
        if (action == "complete") c.openComplete(s.task, isAssignee) else c.act(s.task, action, isAssignee)
    }

    fun edit() {
        val s = state.value as? TaskDetailState.Ready ?: return
        _controller.value?.openEdit(s.board, s.task)
    }

    /** [TaskEditController.filled] of the form or the complete step. */
    fun filled(): String? = _controller.value?.filled()

    /** The form or the complete step again as [filled] left it when Android closed the app; the task is read. */
    fun reopen(filled: String) {
        val s = state.value as? TaskDetailState.Ready ?: return
        _controller.value?.reopen(s.board, s.task, filled)
    }

    fun askDelete() {
        val s = state.value as? TaskDetailState.Ready ?: return
        val id = s.task.text("id") ?: return
        _controller.value?.askDelete(id, s.task.text("title").orEmpty())
    }

    companion object {
        /**
         * The page's buttons ([TaskEditController.actionsFor]) for each task, engine, connection and [retries] value: a
         * "Try again" is a new [retries] value, so the rulebook is asked again even when nothing else changed.
         */
        internal fun actionsOf(
            state: Flow<TaskDetailState>,
            engine: Flow<RulebookEngine?>,
            connection: Flow<Boolean>,
            retries: Flow<Int>,
            blocked: suspend () -> TaskSave?,
        ): Flow<TaskActionsState> = combine(state, engine, connection, retries) { s, e, _, _ -> s to e }
            .mapLatest { (s, e) ->
                if (s !is TaskDetailState.Ready || e == null) TaskActionsState.Loading else {
                    val stop = when (val b = blocked()) {
                        null -> null
                        is TaskSave.OnlineOnly -> b.message
                        else -> return@mapLatest TaskActionsState.RulesUnavailable
                    }
                    TaskEditController.actionsFor(e, s.board, s.task, stop)?.let { TaskActionsState.Ready(it) } ?: TaskActionsState.RulesUnavailable
                }
            }

        private fun count(task: JsonObject, name: String) = (task[name] as? JsonArray)?.size ?: 0

        internal fun present(state: TaskDetailState): TaskDetailUi = when (state) {
            TaskDetailState.Loading -> TaskDetailUi.Loading
            TaskDetailState.RulesUnavailable -> TaskDetailUi.RulesUnavailable
            TaskDetailState.NotFound -> TaskDetailUi.NotFound
            is TaskDetailState.Unread -> TaskDetailUi.Unread(state.why)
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
                        completedAt = state.completedAt,
                        completionNotes = task.text("completionNotes")?.takeIf { it.isNotBlank() },
                        completionPhotos = state.completionImages,
                        completionFiles = state.completionFiles,
                        offline = state.board.failedSources > 0,
                        fileUrl = task.text("attachedFileURL")?.takeIf { it.isNotBlank() },
                        imageUrls = (task["attachedImageURLs"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content.orEmpty() }.orEmpty(),
                        createdAt = state.createdAt,
                    )
                }
            }
        }
    }
}
