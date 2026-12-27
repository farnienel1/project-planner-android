package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.TaskWords
import us.projectplanner.android.rulebook.constant
import us.projectplanner.android.rulebook.dayAndTimeTextEach
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.valueOrNull
import us.projectplanner.android.rulebook.deadlineAssignedProjectIds
import us.projectplanner.android.rulebook.deadlineAssignmentsDocumentId
import us.projectplanner.android.rulebook.filterTasks
import us.projectplanner.android.rulebook.keyLabelList
import us.projectplanner.android.rulebook.liveCollection
import us.projectplanner.android.rulebook.parseTasks
import us.projectplanner.android.rulebook.safeExternalUrls
import us.projectplanner.android.rulebook.sortTasksForTab
import us.projectplanner.android.rulebook.taskAccess
import us.projectplanner.android.rulebook.taskAssigneeDisplay
import us.projectplanner.android.rulebook.taskItemsTicked
import us.projectplanner.android.rulebook.taskPersonKeys
import us.projectplanner.android.rulebook.taskPersonOf
import us.projectplanner.android.rulebook.taskShortDateText
import us.projectplanner.android.rulebook.taskScopeFor
import us.projectplanner.android.rulebook.taskTabCounts
import us.projectplanner.android.rulebook.taskTabKeys
import us.projectplanner.android.rulebook.taskWords
import us.projectplanner.android.rulebook.tasksAssignedToViewer
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.visibleTasksForViewer

/**
 * The organisation's `tasks`, live, read the way iOS `ProjectTaskStore.startLiveUpdates` reads them: the rulebook's
 * listen register (`liveCollection("tasks")`: the whole `organizations/{orgId}/tasks` collection, as every app reads
 * it; there is no task query plan), each document through `parseTaskDocument`. Any other answer from the register is
 * a shape this app doesn't know: read nothing, "Couldn't load the rules".
 */
fun organizationTasks(engine: RulebookEngine, listener: PlannedListener, session: Session, parity: DataParityLedger? = null): Flow<Live> = flow {
    while (engine.liveCollection("tasks")?.text("path") != "organizations/{orgId}/tasks") {
        emit(Live.RulesUnavailable)
        if (!listener.awaitAsk()) return@flow
    }
    val queries = listOf<PlannedQuery>(PlannedQuery.All("tasks"))
    val source = listener.listen(session.organizationId, queries)
    emitAll(
        // Recorded for the data check (RULEBOOK §27) when the session's ledger is given.
        (parity?.track("tasks", ParityQuery.Plan(session.organizationId, queries, null)) { source } ?: source)
            .distinctUntilChanged()
            // Task documents that arrived but none could be read keep the tasks held (iOS ProjectTaskStore.swift:51).
            .readAgain(listener.retryAsks) { snapshots ->
                snapshots.readLive(
                    refuseUnread = true,
                    rowCount = { LiveSnapshotMerge.readableRowCount(engine, it.map(StoredDocument::id)) },
                    parse = { engine.parseTasks(it, session.timeZone) },
                ) { rows, items -> Live.Rows(items, rows.fromCache, rows.failedSources, serverAnswered = rows.serverAnswered, everySourceSpoke = rows.everySourceSpoke) }
            },
    )
}.distinctUntilChanged()

/**
 * The stored ids of the jobs whose deadlines name the signed-in operative (`deadlineAssignedProjectIds` over
 * `settings/{DEADLINE_ASSIGNMENTS_DOCUMENT_ID}`, every id the person goes by, mapped back to the loaded jobs' ids), as
 * `{ id }` rows. iOS: `ProjectsView.refreshDeadlineAssignedProjectIds` (operative mode only; anyone else: none).
 * Null [jobs]: before any job is loaded, the document's own keys, for the job reads themselves ([OrganizationData.jobs]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun operativeDeadlineJobIds(
    engine: RulebookEngine,
    listener: PlannedListener,
    session: Session,
    viewer: Flow<ViewerState>,
    jobs: Flow<Live?>?,
): Flow<Live?> = viewer
    .map { state ->
        when (state) {
            ViewerState.Loading -> null
            ViewerState.RulesUnavailable -> false to emptyList<String>()
            is ViewerState.Ready -> operativeMode(state.viewer.viewer) to ((state.viewer.viewer["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList())
        }
    }
    .distinctUntilChanged()
    .flatMapLatest<Pair<Boolean, List<String>>?, Live?> { need ->
        when {
            need == null -> flowOf(null)
            !need.first -> flowOf(Live.Rows(emptyList(), fromCache = false, failedSources = 0))
            else -> flow<Live?> {
                var id = engine.deadlineAssignmentsDocumentId()
                while (id.isNullOrBlank()) {
                    emit(Live.RulesUnavailable)
                    if (!listener.awaitAsk()) return@flow
                    id = engine.deadlineAssignmentsDocumentId()
                }
                val ids = need.second
                val document = listener.listenDocument("organizations/${session.organizationId}/settings/$id")
                emitAll(
                    if (jobs == null) combine(document, listener.askRounds()) { doc, _ -> deadlineIdsAmong(engine, doc, null, ids) }
                    else combine(document, jobs, listener.askRounds()) { doc, jobRows, _ -> deadlineIdsOf(engine, doc, jobRows, ids) },
                )
            }
        }
    }
    .distinctUntilChanged()

private suspend fun deadlineIdsOf(engine: RulebookEngine, doc: PlannedRows, jobRows: Live?, personIds: List<String>): Live? = when (jobRows) {
    null -> null
    Live.RulesUnavailable -> Live.RulesUnavailable
    is Live.Rows -> deadlineIdsAmong(engine, doc, jobRows.items.mapNotNull { it.text("id") }, personIds)
}

/** Among [jobIds], or (null) the document's own keys. */
private suspend fun deadlineIdsAmong(engine: RulebookEngine, doc: PlannedRows, jobIds: List<String>?, personIds: List<String>): Live =
    engine.deadlineAssignedProjectIds(doc.documents.firstOrNull()?.data, personIds, jobIds)
        ?.let { found -> Live.Rows(found.map { JsonObject(mapOf("id" to JsonPrimitive(it))) }, doc.fromCache, doc.failedSources, serverAnswered = doc.serverAnswered) }
        ?: Live.RulesUnavailable

/** `taskViewerRole`'s operative mode, as the read viewer carries it. */
internal fun operativeMode(viewer: JsonObject): Boolean =
    ((viewer["role"] as? JsonObject)?.get("isOperativeMode") as? JsonPrimitive)?.takeUnless { it.isString }?.content == "true"

/** One tab's tasks and every tab's count, for one list of tasks. */
data class TaskSlice(
    /** `taskTabCounts`: `active`, `overdue`, `completed`. */
    val counts: Map<String, Int>,
    /** Per tab key: the tasks whose `taskTabKeys` hold it, in `sortTasksForTab` order. */
    val tabs: Map<String, List<JsonObject>>,
)

/** A task's assignees as the iPhone lists them: managers, then operatives, one name per person. */
data class TaskPeople(
    val managers: List<String>,
    val operatives: List<String>,
    val anyRemoved: Boolean,
    /** Each person on the task once, managers first: their `taskPersonKeys` key and the same name (the "Assigned to" filter). */
    val keyed: List<Pair<String, String>> = emptyList(),
    /** The same people in the same order: the name, and whether they were removed (iOS `assigneeEntries`, a card's circles). */
    val assignees: List<Pair<String, Boolean>> = emptyList(),
)

/** Every visible task with its rulebook answers. */
sealed interface TaskBoardState {
    data object Loading : TaskBoardState
    data object RulesUnavailable : TaskBoardState
    data class Ready(
        /** `visibleTasksForViewer`. */
        val visible: List<JsonObject>,
        /** `tasksAssignedToViewer` over [visible], by id. */
        val mineIds: Set<String>,
        /** The viewer's `taskViewerRole`. */
        val role: JsonObject,
        /** `taskAccess(role)`. */
        val access: Map<String, Boolean>,
        /** `taskScopeFor(role, null)`: the scope shown first. */
        val defaultScope: String,
        /** `TASK_SCOPES` and `TASK_TABS`, in order. */
        val scopes: List<Pair<String, String>>,
        val tabLabels: List<Pair<String, String>>,
        /** `taskTabKeys`, `taskWords`, by task id. */
        val tabKeys: Map<String, List<String>>,
        val words: Map<String, TaskWords>,
        val people: Map<String, TaskPeople>,
        /** The loaded jobs, by id (the task's job line). */
        val jobs: Map<String, JsonObject>,
        val nowMs: Long,
        val fromCache: Boolean,
        val failedSources: Int,
        /** `taskPersonKeys(...).keys`: lower-case id → one key per person (the filters' people). */
        val personKeys: Map<String, String> = emptyMap(),
        /** The users roster as read (`taskFilterOptions` names who assigned a task from it). */
        val roster: List<JsonObject> = emptyList(),
        /** The `managers` and `operatives` rows as read: the New / Edit task assignee picker (`taskAssigneeCandidates`). */
        val managerRows: List<JsonObject> = emptyList(),
        val operativeRows: List<JsonObject> = emptyList(),
        /** Every task of the organisation as the listener read it: New task's limit (`jobTaskLimitError`, P209). */
        val allTasks: List<JsonObject> = emptyList(),
        /** The tasks were not read and the phone holds none, so "no tasks" is not known (iOS `TaskVisibilityState.failed`). */
        val tasksUnread: NotRead? = null,
        /** A task that is not among them may still be there ([missingNotRead]); null: there is none. */
        val tasksMissing: NotRead? = null,
        /** Every stored job, a job in both collections as both ([Live.Rows.everyJob]): the filters' locations (iOS `allJobs`). */
        val everyJob: List<JsonObject> = jobs.values.toList(),
        /** [Live.Rows.moreToCome] of the jobs: one that is not loaded may still be on its way. */
        val moreJobsToCome: Boolean = false,
        /** What a list of the jobs with nothing in it means: a read of them failed, or the server has not answered; null: there is none. */
        val jobsUnread: NotRead? = null,
        /**
         * The server answered for the tasks, the jobs, the users, the Operatives and the Managers rows, and no job and nobody
         * visiting is still to come ([Live.Rows.moreToCome]): only then may a remembered filter be dropped (`pruneTaskFilters`'
         * `loaded`).
         */
        val listsLoaded: Boolean = false,
    ) : TaskBoardState {
        /**
         * The job with this [id], of [kind] (`projects` or `smallWorks`) when the page knows it: a small work whose id a
         * project has too is that small work. Null: not loaded.
         */
        fun job(id: String, kind: String? = null): JsonObject? =
            (if (kind == null) null else everyJob.firstOrNull { it.text("id") == id && it.text("collection") == kind })
                ?: jobs[id] ?: everyJob.firstOrNull { it.text("id") == id }

        /** The job [task]'s card names (its `projectId`, whatever its case); null: not loaded. */
        fun jobOf(task: JsonObject): JsonObject? =
            task.text("projectId")?.let { id -> jobs[id] ?: jobs.entries.firstOrNull { it.key.equals(id, ignoreCase = true) }?.value }
    }
}

/** The Tasks hub: the scope shown (`taskScopeFor`) and its tasks by tab. */
sealed interface TaskHubState {
    data object Loading : TaskHubState
    data object RulesUnavailable : TaskHubState
    /** [tasks]: the scope's tasks before any filter (the filters and their options read them). */
    data class Ready(val board: TaskBoardState.Ready, val scope: String, val slice: TaskSlice, val tasks: List<JsonObject> = emptyList()) : TaskHubState
}

/** A job's Tasks page: the job's visible tasks by tab, and the active ones assigned to the viewer ("Assigned to me"). */
sealed interface JobTasksState {
    data object Loading : JobTasksState
    data object RulesUnavailable : JobTasksState

    /**
     * The job is not among the loaded jobs (deleted, or not this organisation's), so its tasks can't be listed: iOS shows
     * "Project unavailable" for a job it can't find (`ProjectsView.projectDetailDestination`), never "no tasks".
     */
    data object NotFound : JobTasksState

    /** Not among the rows this phone has, and nobody can say that it is not there ([missingNotRead]). */
    data class Unread(val why: NotRead) : JobTasksState
    /** [tasks]: the job's visible tasks before any filter (the filters and their options read them). */
    data class Ready(val board: TaskBoardState.Ready, val slice: TaskSlice, val mine: List<JsonObject>, val tasks: List<JsonObject> = emptyList()) : JobTasksState
}

/** One task's page. */
sealed interface TaskDetailState {
    data object Loading : TaskDetailState
    data object RulesUnavailable : TaskDetailState

    /** Not among the tasks this person may see (deleted, or never theirs). */
    data object NotFound : TaskDetailState

    /** Not among the rows this phone has, and nobody can say that it is not there ([missingNotRead]). */
    data class Unread(val why: NotRead) : TaskDetailState

    data class Ready(
        val board: TaskBoardState.Ready,
        val task: JsonObject,
        /** `taskShortDateText` of the organisation day it was created (`dayKeyInOrganizationZone`); null without a date. */
        val createdDay: String?,
        /** When it was completed on the organisation's clock, "5 Dec 2026, 14:05" (`savedReportTimeText`); null when not completed. */
        val completedAt: String?,
        /** `taskItemTicked` for each checklist item, in order. */
        val ticked: List<Boolean>,
        /** `TASK_COPY.detail.reassign`: the note shown when someone on the task was removed. */
        val reassignNote: String,
        /**
         * The completion proof (`parseTaskDocument`'s `completionImages` and `completionFiles`), each stored link with
         * `safeExternalUrl`'s answer (null: refused, so no link shows), in the reader's order. iOS
         * `CompletedTaskDetailView.completionSummarySection` opens them in `TaskAttachmentViewerSheet`.
         */
        val completionImages: List<StoredLink> = emptyList(),
        val completionFiles: List<StoredLink> = emptyList(),
        /** When it was created, as [completedAt]. */
        val createdAt: String? = null,
    ) : TaskDetailState
}

/**
 * One stored file link as the record holds it ([ref], for "Report a problem with this file", as iOS passes it) and the
 * link `safeExternalUrl` accepts for it ([link]; null when the rulebook refused it, so the screen shows no link).
 */
data class StoredLink(val ref: String, val link: String?)

/** A reader's moment field ([name], epoch milliseconds); null when there is none. */
private fun JsonObject.moment(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()

/** The strings of a reader's list field ([name]), in order; anything that is not a string is left out. */
private fun JsonObject.linkList(name: String): List<String> =
    (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

/**
 * A row of the Managers list as the task rules read it (iOS `TaskViewingRulebook.managerRow`). With its stored account link: two rows
 * of one person may be on different emails, and `taskPersonKeys` then knows them by the account (known issue #1830).
 */
internal fun taskManagerRow(row: JsonObject): JsonObject =
    JsonObject(listOf("id", "email", "linkedUserId").associateWith { row[it] ?: JsonNull })

/** A row of the Operatives list as the task rules read it, as [taskManagerRow] (iOS `TaskViewingRulebook.operativeRow`). */
internal fun taskOperativeRow(row: JsonObject): JsonObject = JsonObject(taskManagerRow(row) + ("isActive" to (row["isActive"] ?: JsonNull)))

/**
 * Tasks (RULEBOOK §34), read only: the Tasks hub, a job's Tasks page and a task's page. iOS: `TaskStoreAnswers`,
 * `TasksDetailView`, `ProjectDetailView.tasksContent`, `CompletedTaskDetailView`. Which tasks a person sees, which tab
 * each is under, the counts, the order and every word are the rulebook's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TasksData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val session: Session,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    /** The session's one tasks listener ([OrganizationData.tasks], known issue #18); this page's view of it is its own. */
    val tasks: Flow<Live> = org.tasks

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs).shareIn(scope, sharing, 1)

    val board: Flow<TaskBoardState> = combine(
        listOf(org.viewer, tasks, org.jobs, org.users, org.operatives, org.managers, midnight),
    ) { it.toList() }
        .mapLatestAgain(org.asked, { it == TaskBoardState.RulesUnavailable }) { build(it) }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    private suspend fun build(values: List<Any?>): TaskBoardState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 6).map { it as Live? }
        val now = values[6] as Long
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return TaskBoardState.RulesUnavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return TaskBoardState.Loading
        val (tasks, jobs, users, operatives, managers) = lists.map { it as Live.Rows }
        val no = TaskBoardState.RulesUnavailable
        val zone = session.timeZone
        val role = viewer.viewer.viewer["role"] as? JsonObject ?: return no

        val operativeRows = operatives.items.map(::taskOperativeRow)
        val managerRows = managers.items.map(::taskManagerRow)
        val email = session.user.text("email")?.let(::JsonPrimitive) ?: JsonNull
        // iOS `RulebookRosterLists.levelRow(viewer)`: the stored level flags with the id and email.
        val levelViewer = JsonObject(session.userDocument + mapOf("id" to JsonPrimitive(session.uid), "email" to email))
        val input = JsonObject(mapOf(
            "viewer" to levelViewer,
            "tasks" to JsonArray(tasks.items),
            // iOS `TaskViewingRulebook.allJobs`, web `[...projects, ...smallWorks]`: a manager of either document sees its tasks.
            "jobs" to JsonArray(jobs.everyJob),
            "roster" to JsonArray(users.items),
            "operatives" to JsonArray(operativeRows),
            "managers" to JsonArray(managerRows),
        ))
        val visible = engine.visibleTasksForViewer(input) ?: return no
        val mine = engine.tasksAssignedToViewer(JsonObject(input + mapOf(
            "viewer" to JsonObject(mapOf("id" to JsonPrimitive(session.uid), "email" to email)),
            "tasks" to JsonArray(visible),
        ))) ?: return no
        val access = engine.taskAccess(role) ?: return no
        val defaultScope = engine.taskScopeFor(role, null) ?: return no
        val scopes = engine.keyLabelList("TASK_SCOPES") ?: return no
        val tabs = engine.keyLabelList("TASK_TABS") ?: return no
        val tabKeys = engine.taskTabKeys(visible, now, zone) ?: return no
        val words = engine.taskWords(visible, now, zone) ?: return no
        val keys = engine.taskPersonKeys(JsonObject(mapOf(
            "managers" to JsonArray(managerRows),
            "operatives" to JsonArray(operativeRows),
            "roster" to JsonArray(users.items),
        ))) ?: return no
        val people = people(visible, keys, users.items, operatives.items, managers.items) ?: return no
        val rows = listOf(tasks, jobs, users, operatives, managers)
        return TaskBoardState.Ready(
            visible = visible,
            mineIds = mine.mapNotNull { it.text("id") }.toSet(),
            role = role,
            access = access,
            defaultScope = defaultScope,
            scopes = scopes,
            tabLabels = tabs,
            tabKeys = tabKeys,
            words = words,
            people = people,
            jobs = jobs.items.associateBy { it.text("id").orEmpty() },
            everyJob = jobs.everyJob,
            moreJobsToCome = jobs.moreToCome,
            jobsUnread = jobs.missingNotRead(),
            listsLoaded = rows.all { it.serverAnswered && it.failedSources == 0 } && rows.none { it.moreToCome },
            nowMs = now,
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
            personKeys = keys,
            roster = users.items,
            managerRows = managers.items,
            operativeRows = operatives.items,
            allTasks = tasks.items,
            tasksUnread = tasks.notRead(),
            tasksMissing = tasks.missingNotRead(),
        )
    }

    /**
     * Each task's assignee names, managers first, one per person (`taskPersonKeys`), each written by
     * `taskAssigneeDisplay` ("Removed user" when the row is gone). iOS: `TaskPeopleRulebook.assigneeNames`.
     */
    private suspend fun people(
        tasks: List<JsonObject>,
        keys: Map<String, String>,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        managers: List<JsonObject>,
    ): Map<String, TaskPeople>? {
        val managersById = managers.associateBy { it.text("id")?.lowercase() }
        val operativesById = operatives.associateBy { it.text("id")?.lowercase() }
        val usersById = users.associateBy { it.text("id")?.lowercase() }
        val perTask = tasks.map { task ->
            fun ids(many: String, one: String) = ((task[many] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()) +
                listOfNotNull(task.text(one))
            val seen = HashSet<String>()
            val picked = ArrayList<Pair<Boolean, JsonObject?>>()
            val pickedKeys = ArrayList<String>()
            for (id in ids("assignedManagerIds", "assignedManagerId")) {
                val key = id.lowercase()
                val person = keys.taskPersonOf(id)
                if (seen.add(person)) { picked += true to (managersById[key] ?: usersById[key]); pickedKeys += person }
            }
            for (id in ids("assignedOperativeIds", "assignedOperativeId")) {
                val key = id.lowercase()
                val person = keys.taskPersonOf(id)
                if (seen.add(person)) { picked += false to (operativesById[key] ?: usersById[key]); pickedKeys += person }
            }
            picked to pickedKeys
        }
        // Everybody on every task in one go, not a question to the rules for each task (known issue #1421).
        val answers = (engine.taskAssigneeDisplay(perTask.flatMap { (picked, _) -> picked.map { it.second } }) ?: return null).iterator()
        return tasks.zip(perTask).associate { (task, people) ->
            val (picked, pickedKeys) = people
            val names = picked.map { answers.next() }
            val all = picked.zip(names)
            task.text("id").orEmpty() to TaskPeople(
                managers = all.filter { it.first.first }.map { it.second.first },
                operatives = all.filter { !it.first.first }.map { it.second.first },
                anyRemoved = names.any { it.second },
                keyed = pickedKeys.zip(names.map { it.first }),
                assignees = names,
            )
        }
    }

    /** Counts and sorted tabs for [tasks] (part of the board). Null when the engine had no answer. */
    suspend fun slice(board: TaskBoardState.Ready, tasks: List<JsonObject>): TaskSlice? {
        val counts = engine.taskTabCounts(tasks, board.nowMs, session.timeZone) ?: return null
        val tabs = board.tabLabels.associate { (tab, _) ->
            val inTab = tasks.filter { board.tabKeys[it.text("id")].orEmpty().contains(tab) }
            tab to (engine.sortTasksForTab(inTab, tab, board.nowMs, session.timeZone) ?: return null)
        }
        return TaskSlice(counts, tabs)
    }

    /**
     * A job's visible tasks: `filterTasks` with the job as its project or small works filter, as iOS
     * `ProjectDetailView.myProjectTasksAfterFilters` with no other filter on. The job is the only location passed: the rule
     * keeps one kind for an id, so a small work whose id a project has too would have no tasks beside that project.
     */
    suspend fun jobTasks(board: TaskBoardState.Ready, jobId: String, kind: String? = null): List<JsonObject>? {
        val job = board.job(jobId, kind) ?: return emptyList()
        val smallWorks = job.text("collection") == "smallWorks"
        val filterKey = if (smallWorks) "smallWorksId" else "projectId"
        // iOS `TaskViewingRulebook.locations`: `smallWorks` for a small works document, else `project`.
        val location = JsonObject(mapOf(
            "id" to (job["id"] ?: JsonNull),
            "kind" to JsonPrimitive(if (smallWorks) "smallWorks" else "project"),
            "code" to (job["jobNumber"] ?: JsonNull),
            "name" to (job["siteName"] ?: JsonNull),
        ))
        return engine.filterTasks(
            board.visible,
            JsonObject(mapOf(filterKey to JsonPrimitive(jobId))),
            JsonObject(mapOf(
                "locations" to JsonArray(listOf(location)),
                "personKeys" to JsonObject(emptyMap()),
                "nowMs" to JsonPrimitive(board.nowMs.toDouble()),
                "timeZone" to JsonPrimitive(session.timeZone),
            )),
        )
    }

    /** The hub for the scope the person picked ([choice]; null: the rulebook's default), through `taskScopeFor`. */
    fun hub(choice: Flow<String?>): Flow<TaskHubState> = combine(board, choice) { b, c -> b to c }
        .mapLatestAgain(org.asked, { it == TaskHubState.RulesUnavailable }) { (b, c) ->
            when (b) {
                TaskBoardState.Loading -> TaskHubState.Loading
                TaskBoardState.RulesUnavailable -> TaskHubState.RulesUnavailable
                is TaskBoardState.Ready -> {
                    val scope = engine.taskScopeFor(b.role, c)
                    val tasks = when (scope) {
                        "everyone" -> b.visible
                        "mine" -> b.visible.filter { it.text("id") in b.mineIds }
                        else -> null
                    }
                    val slice = tasks?.let { slice(b, it) }
                    if (scope == null || slice == null) TaskHubState.RulesUnavailable else TaskHubState.Ready(b, scope, slice, tasks.orEmpty())
                }
            }
        }
        .distinctUntilChanged()

    /** A job's Tasks page. [kind]: its collection, `projects` or `smallWorks`; null when not known. */
    fun job(jobId: String, kind: String? = null): Flow<JobTasksState> = board
        .mapLatestAgain(org.asked, { it == JobTasksState.RulesUnavailable }) { b ->
            when (b) {
                TaskBoardState.Loading -> JobTasksState.Loading
                TaskBoardState.RulesUnavailable -> JobTasksState.RulesUnavailable
                is TaskBoardState.Ready -> if (b.job(jobId, kind) == null) (if (b.moreJobsToCome) JobTasksState.Loading else b.jobsUnread?.let { JobTasksState.Unread(it) } ?: JobTasksState.NotFound) else {
                    val tasks = jobTasks(b, jobId, kind)
                    val slice = tasks?.let { slice(b, it) }
                    // iOS "Assigned to me": the job's tasks under Active that are assigned to the viewer, Active order.
                    val mine = slice?.tabs?.get("active")?.filter { it.text("id") in b.mineIds }
                    if (slice == null || mine == null) JobTasksState.RulesUnavailable else JobTasksState.Ready(b, slice, mine, tasks.orEmpty())
                }
            }
        }
        .distinctUntilChanged()

    /** One task's page. */
    fun task(taskId: String): Flow<TaskDetailState> = board
        .mapLatestAgain(org.asked, { it == TaskDetailState.RulesUnavailable }) { b ->
            when (b) {
                TaskBoardState.Loading -> TaskDetailState.Loading
                TaskBoardState.RulesUnavailable -> TaskDetailState.RulesUnavailable
                is TaskBoardState.Ready -> {
                    val task = b.visible.firstOrNull { it.text("id") == taskId }
                    if (task == null) b.tasksMissing?.let { TaskDetailState.Unread(it) } ?: TaskDetailState.NotFound else detail(b, task) ?: TaskDetailState.RulesUnavailable
                }
            }
        }
        .distinctUntilChanged()

    private suspend fun detail(b: TaskBoardState.Ready, task: JsonObject): TaskDetailState.Ready? {
        suspend fun dayText(field: String): Pair<Boolean, String?> {
            val ms = task.moment(field)?.toLong() ?: return true to null
            val key = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(ms), session.timeZone) ?: return false to null
            val text = engine.taskShortDateText(key) ?: return false to null
            return true to text
        }
        val created = dayText("createdAtMs")
        if (!created.first) return null
        val times = engine.dayAndTimeTextEach(listOf(task.moment("createdAtMs"), task.moment("completedAtMs")), session.timeZone) ?: return null
        val (createdAt, completedAt) = times.map { it.ifBlank { null } }
        val itemIds = (task["items"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.text("id") } ?: emptyList()
        val ticked = engine.taskItemsTicked(task, itemIds) ?: return null
        val copy = engine.constant("TASK_COPY").valueOrNull() as? JsonObject ?: return null
        val reassign = (copy["detail"] as? JsonObject)?.text("reassign") ?: return null
        // The completion proof's links, one rulebook trip for both lists (`safeExternalUrl`, RULEBOOK §24).
        val images = task.linkList("completionImages")
        val files = task.linkList("completionFiles")
        val safe = engine.safeExternalUrls(images + files) ?: return null
        val links = (images + files).mapIndexed { index, ref -> StoredLink(ref, safe.getOrNull(index)) }
        return TaskDetailState.Ready(b, task, created.second, completedAt, ticked, reassign, links.take(images.size), links.drop(images.size), createdAt)
    }
}
