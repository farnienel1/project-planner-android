package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TaskFilterChoice
import us.projectplanner.android.rulebook.TaskFilterOptions
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.rulebook.filterTasks
import us.projectplanner.android.rulebook.parseTaskSort
import us.projectplanner.android.rulebook.sortTasks
import us.projectplanner.android.rulebook.taskActiveFilterCount
import us.projectplanner.android.rulebook.taskDueFilterChoices
import us.projectplanner.android.rulebook.taskFilterMatchCounts
import us.projectplanner.android.rulebook.taskFilterOptions
import us.projectplanner.android.rulebook.taskNoFilters
import us.projectplanner.android.rulebook.taskPriorityFilterChoices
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

/** One list with the filters and sort on: the tab counts follow the filters, as web and iOS. */
data class FilteredTasks(val slice: TaskSlice, val panel: TaskFilterPanel)

/**
 * The Tasks filters and sort for the hub and a job's Tasks tab, all through the rulebook (RULEBOOK 1.91.0 §34, decision
 * B): `filterTasks`, `taskFilterOptions`, `taskActiveFilterCount`, `sortTasks`, `taskTabCounts`, `TASK_SORTS` /
 * `taskSortLabel`, `TASK_DUE_FILTERS`, `TASK_NO_FILTERS`, `taskPriorityLabel`. iOS: `TaskViewingRulebook` with
 * `TasksDetailView` (main) and `ProjectDetailView` (location). Dates go to the engine as the organisation's zone
 * ([timeZone], the session's), never the phone's. Kotlin only maps rows and keeps the rulebook's order.
 */
class TaskListFilters(private val engine: RulebookEngine, private val timeZone: String) {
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
        val options = engine.taskFilterOptions(tasks, locations(board.jobs.values), board.personKeys, board.roster) ?: return null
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

    private fun context(board: TaskBoardState.Ready): JsonObject = JsonObject(mapOf(
        "locations" to JsonArray(locations(board.jobs.values)),
        "personKeys" to JsonObject(board.personKeys.mapValues { JsonPrimitive(it.value) }),
        "nowMs" to JsonPrimitive(board.nowMs.toDouble()),
        "timeZone" to JsonPrimitive(timeZone),
    ))

    /**
     * "Assigned to": each person on [tasks] once (their `taskPersonKeys` key, named as the task card names them with
     * `taskAssigneeDisplay`), with how many of [tasks] `filterTasks` keeps for them. iOS `TaskAssigneeFilterChoices.build`
     * (web `TaskList` assignee options); the rulebook has no export for this list (known issue #86), so the count is the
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
