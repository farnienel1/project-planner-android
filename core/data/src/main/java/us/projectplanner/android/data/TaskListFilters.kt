package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TaskEmptyWords
import us.projectplanner.android.rulebook.TaskFilterChoice
import us.projectplanner.android.rulebook.TaskFilterOptions
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.rulebook.filterTasks
import us.projectplanner.android.rulebook.parseTaskSort
import us.projectplanner.android.rulebook.pruneTaskFilters
import us.projectplanner.android.rulebook.sortTasks
import us.projectplanner.android.rulebook.taskActiveFilterCount
import us.projectplanner.android.rulebook.taskCopy
import us.projectplanner.android.rulebook.taskDueFilterChoices
import us.projectplanner.android.rulebook.taskEmptyWords
import us.projectplanner.android.rulebook.taskFilterMatchCounts
import us.projectplanner.android.rulebook.taskFilterOptions
import us.projectplanner.android.rulebook.taskNoFilters
import us.projectplanner.android.rulebook.taskNoMatchWords
import us.projectplanner.android.rulebook.taskPriorityFilterChoices
import us.projectplanner.android.rulebook.taskSearch
import us.projectplanner.android.rulebook.taskSortChoices
import us.projectplanner.android.rulebook.taskTabCounts
import us.projectplanner.android.rulebook.text

/** What the Filters sheet, the chips and the sort menu show for one list (RULEBOOK 1.91.0 §34, decision B). */
data class TaskFilterPanel(
    /** The filters in effect (on a job's tab, without project / small works: the job is fixed). */
    val filters: TaskFilterSet,
    /** `taskActiveFilterCount` of [filters]: "Filters (n)". */
    val activeCount: Int,
    /** `taskFilterOptions` over the list before the filters. */
    val options: TaskFilterOptions,
    /** "Assigned to": one choice per person on the list's tasks, counted with `filterTasks`. */
    val assignees: List<TaskFilterChoice>,
    /** `TASK_PRIORITY_OPTIONS` tokens with `taskPriorityLabel`. */
    val priorities: List<Pair<String, String>>,
    /** `TASK_DUE_FILTERS`. */
    val dues: List<Pair<String, String>>,
    /** `TASK_NO_FILTERS`: Clear all. */
    val none: TaskFilterSet,
    /** The sort in effect (`parseTaskSort`). */
    val sort: String,
    /** `TASK_SORTS` with `taskSortLabel(key, tab)`, by tab. */
    val sorts: Map<String, List<Pair<String, String>>>,
    /** False on a job's own tab: the sheet has no project / small works filter (iOS `showsJobFilters`). */
    val showsJobFilters: Boolean,
)

/**
 * The list's words (`TASK_COPY`): the search box's, and what an empty tab says: [noMatch] while something is typed (null
 * while nothing is), else [empty]'s for the tab ([TaskEmptyWords.key]).
 */
data class TaskSearchPanel(val placeholder: String, val noMatch: TaskEmptyWords? = null, val empty: Map<String, TaskEmptyWords> = emptyMap(), val newTask: String = "") {
    /** Null: no words, never a guess. */
    fun emptyWords(tab: String, mine: Boolean): TaskEmptyWords? = noMatch ?: empty[TaskEmptyWords.key(tab, mine)]
}

/**
 * One list with the filters and sort on: the tab counts follow the filters, as web and iOS. [search]: the box, once
 * [TaskListFilters.search] has kept the tasks it finds.
 */
data class FilteredTasks(val slice: TaskSlice, val panel: TaskFilterPanel, val search: TaskSearchPanel? = null)

/**
 * The Tasks filters and sort for the hub and a job's Tasks tab, all through the rulebook (RULEBOOK 1.91.0 §34, decision
 * B): `filterTasks`, `taskFilterOptions`, `taskActiveFilterCount`, `sortTasks`, `taskTabCounts`, `TASK_SORTS` /
 * `taskSortLabel`, `TASK_DUE_FILTERS`, `TASK_NO_FILTERS`, `taskPriorityLabel`. iOS: `TaskViewingRulebook` with
 * `TasksDetailView` (main) and `ProjectDetailView` (location). Dates go to the engine as the organisation's zone
 * ([timeZone], the session's), never the phone's. Kotlin only maps rows and keeps the rulebook's order.
 */
class TaskListFilters(private val engine: RulebookEngine, private val timeZone: String) {
    /**
     * [stored] without what is no longer offered (`pruneTaskFilters`, RULEBOOK 1.179.0 §34, P154): judged against every job and
     * whoever assigned any task this person can see, on both screens. "Assigned to" is judged against the people of the board
     * ([TaskBoardState.Ready.personKeys]), so somebody who has left goes, as on the iPhone. Null: no answer.
     */
    suspend fun offered(board: TaskBoardState.Ready, stored: TaskFilterSet): TaskFilterSet? {
        if (stored == TaskFilterSet()) return stored
        val jobs = locations(board.everyJob)
        // Who assigned a task is only looked up when it is to be judged.
        val creators = if (!board.listsLoaded || stored.creatorKey.isEmpty()) emptyList()
        else (engine.taskFilterOptions(board.visible, jobs, board.personKeys, board.roster) ?: return null).creators
        return engine.pruneTaskFilters(stored, board.listsLoaded, jobs, creators, board.personKeys)
    }

    /**
     * [tasks] (the scope's or the job's visible tasks, before any filter) with [stored] and [sort] on. [location]: a job's
     * own tab, where a remembered project / small works value never applies (RULEBOOK §34 "A location tab ignores the
     * project / small works filters"; web `effectiveFilters`, iOS `jobTaskEffectiveFilters`). Null: no answer.
     */
    suspend fun apply(board: TaskBoardState.Ready, tasks: List<JsonObject>, stored: TaskFilterSet, sort: String, location: Boolean): FilteredTasks? {
        val filters = if (location) stored.copy(projectId = "", smallWorksId = "") else stored
        val count = engine.taskActiveFilterCount(filters) ?: return null
        val parsedSort = engine.parseTaskSort(sort) ?: return null
        val context = context(board)
        // iOS `TaskViewingRulebook.filter`: no filter on, the list as it is.
        val filtered = if (count == 0) tasks else engine.filterTasks(tasks, filters.json(), context) ?: return null
        val counts = engine.taskTabCounts(filtered, board.nowMs, timeZone) ?: return null
        val tabs = board.tabLabels.associate { (tab, _) ->
            val inTab = filtered.filter { board.tabKeys[it.text("id")].orEmpty().contains(tab) }
            tab to (engine.sortTasks(inTab, parsedSort, tab, board.nowMs, timeZone) ?: return null)
        }
        val options = engine.taskFilterOptions(tasks, locations(board.everyJob), board.personKeys, board.roster) ?: return null
        val assignees = assignees(board, tasks, context) ?: return null
        val panel = TaskFilterPanel(
            filters = filters,
            activeCount = count,
            options = options,
            assignees = assignees,
            priorities = engine.taskPriorityFilterChoices() ?: return null,
            dues = engine.taskDueFilterChoices() ?: return null,
            none = engine.taskNoFilters() ?: return null,
            sort = parsedSort,
            sorts = engine.taskSortChoices(board.tabLabels.map { it.first }) ?: return null,
            showsJobFilters = !location,
        )
        return FilteredTasks(TaskSlice(counts, tabs), panel)
    }

    /**
     * [found] with only the tasks `taskSearch` keeps for [query], in each tab's own order. The counts stay: they are
     * taken before the search (RULEBOOK §34). Nothing typed asks nothing and keeps every task, as web's `TaskList`. A row
     * holds what the task's card shows: its job's number and site, and one name per person. [location]: a job's own tab,
     * whose box has its own words. Null: no answer.
     */
    suspend fun search(board: TaskBoardState.Ready, found: FilteredTasks, query: String, location: Boolean): FilteredTasks? {
        val placeholder = engine.taskCopy("page", if (location) "searchPlaceholderLocation" else "searchPlaceholder") ?: return null
        val empty = engine.taskEmptyWords() ?: return null
        val newTask = engine.taskCopy("page", "newTask") ?: return null
        if (query.isBlank()) return found.copy(search = TaskSearchPanel(placeholder, empty = empty, newTask = newTask))
        val rows = found.slice.tabs.values.flatten().distinctBy { it.text("id") }.map { searchRow(board, it) }
        val kept = (engine.taskSearch(rows, query) ?: return null).map { it.text("id") }.toSet()
        return found.copy(
            slice = found.slice.copy(tabs = found.slice.tabs.mapValues { (_, tasks) -> tasks.filter { it.text("id") in kept } }),
            search = TaskSearchPanel(placeholder, engine.taskNoMatchWords(query.trim()) ?: return null, empty, newTask),
        )
    }

    private fun searchRow(board: TaskBoardState.Ready, task: JsonObject): JsonObject {
        val job = board.jobOf(task)
        val people = board.people[task.text("id")]
        return JsonObject(mapOf(
            "id" to (task["id"] ?: JsonNull),
            "title" to (task["title"] ?: JsonNull),
            "details" to (task["details"] ?: JsonNull),
            "jobNumber" to (job?.get("jobNumber") ?: JsonNull),
            "siteName" to (job?.get("siteName") ?: JsonNull),
            "assigneeNames" to JsonArray(people?.let { it.managers + it.operatives }.orEmpty().map(::JsonPrimitive)),
        ))
    }

    private fun context(board: TaskBoardState.Ready): JsonObject = JsonObject(mapOf(
        "locations" to JsonArray(locations(board.everyJob)),
        "personKeys" to JsonObject(board.personKeys.mapValues { JsonPrimitive(it.value) }),
        "nowMs" to JsonPrimitive(board.nowMs.toDouble()),
        "timeZone" to JsonPrimitive(timeZone),
    ))

    /**
     * "Assigned to": each person on [tasks] once (their `taskPersonKeys` key, named as the task card names them with
     * `taskAssigneeDisplay`), with how many of [tasks] `filterTasks` keeps for them. iOS `TaskAssigneeFilterChoices.build`
     * (web `TaskList` assignee options); the rulebook has no export for this list (known issue #87), so the count is the
     * rulebook's own filter answer rather than a Kotlin count. Ordered by name for display, as iOS.
     */
    private suspend fun assignees(board: TaskBoardState.Ready, tasks: List<JsonObject>, context: JsonObject): List<TaskFilterChoice>? {
        val names = LinkedHashMap<String, String>()
        for (task in tasks) for ((key, name) in board.people[task.text("id")]?.keyed.orEmpty()) names.putIfAbsent(key, name)
        if (names.isEmpty()) return emptyList()
        val keys = names.keys.toList()
        val counts = engine.taskFilterMatchCounts(tasks, keys.map { TaskFilterSet(assigneeKey = it) }, context) ?: return null
        return keys.mapIndexed { i, key -> TaskFilterChoice(key, names.getValue(key), counts[i]) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    companion object {
        /**
         * The locations the filters read (`TaskFilterLocation`): every loaded job with `smallWorks` for a small works
         * document, else `project`. iOS: `TaskViewingRulebook.locations`. A field mapping.
         */
        fun locations(jobs: Collection<JsonObject>): List<JsonObject> = jobs.map { row ->
            JsonObject(mapOf(
                "id" to (row["id"] ?: JsonNull),
                "kind" to JsonPrimitive(if (row.text("collection") == "smallWorks") "smallWorks" else "project"),
                "code" to (row["jobNumber"] ?: JsonNull),
                "name" to (row["siteName"] ?: JsonNull),
            ))
        }
    }
}
