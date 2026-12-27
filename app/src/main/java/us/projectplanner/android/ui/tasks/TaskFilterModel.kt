package us.projectplanner.android.ui.tasks

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import us.projectplanner.android.R
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskFilterPanel
import us.projectplanner.android.data.TaskListFilters
import us.projectplanner.android.rulebook.TaskFilterChoice
import us.projectplanner.android.rulebook.TaskFilterOptions
import us.projectplanner.android.rulebook.TaskFilterSet

/*
 * The Tasks filters and sort as the screens hold them (parity A42, RULEBOOK 1.91.0 §34, decision B). Every value is the
 * rulebook's; this file only keeps the person's choices and lays the answers out (iOS `TaskFilterViews.swift`).
 */

/**
 * The filter bar, chips and sheet for one list and tab (iOS `TaskFilterSortBar`, `TaskFilterChips`, `TaskFilterSheet`).
 * Every value is the rulebook's ([TaskFilterPanel]); display only.
 */
data class TaskFilterUi(
    val filters: TaskFilterSet,
    /** `taskActiveFilterCount`: "Filters (n)". */
    val count: Int,
    val options: TaskFilterOptions,
    val assignees: List<TaskFilterChoice>,
    val priorities: List<Pair<String, String>>,
    val dues: List<Pair<String, String>>,
    /** `TASK_NO_FILTERS` (Clear all). */
    val none: TaskFilterSet,
    val sort: String,
    /** `taskSortLabel(sort, tab)`. */
    val sortLabel: String,
    /** `TASK_SORTS` with `taskSortLabel(key, tab)` for the tab shown. */
    val sorts: List<Pair<String, String>>,
    val showsJobFilters: Boolean,
) {
    companion object {
        /** [panel] for [tab]: the sort menu's words are the tab's (`taskSortLabel`). Null when the tab has none. */
        fun from(panel: TaskFilterPanel, tab: String): TaskFilterUi? {
            val sorts = panel.sorts[tab] ?: return null
            val label = sorts.firstOrNull { it.first == panel.sort }?.second ?: return null
            return TaskFilterUi(
                filters = panel.filters, count = panel.activeCount, options = panel.options, assignees = panel.assignees,
                priorities = panel.priorities, dues = panel.dues, none = panel.none, sort = panel.sort, sortLabel = label,
                sorts = sorts, showsJobFilters = panel.showsJobFilters,
            )
        }
    }
}

/** One screen's remembered filters and sort: loading, no answer from the rulebook, or ready. */
sealed interface RememberedTaskFilters {
    data object Loading : RememberedTaskFilters
    data object RulesUnavailable : RememberedTaskFilters
    data class Ready(val filters: TaskFilterSet, val sort: String) : RememberedTaskFilters
}

/**
 * One screen's filters and sort ([scope]: [TaskFilterPreference.MAIN] or [TaskFilterPreference.LOCATION]): read back
 * once per organisation, and kept on this phone at each change (iOS `loadRememberedFilters` and the `onChange`
 * handlers). What is no longer offered is the rulebook's to say ([keepOffered]).
 */
class TaskFilterChoices(private val scope: String) {
    val state = MutableStateFlow<RememberedTaskFilters>(RememberedTaskFilters.Loading)
    private var preference: TaskFilterPreference? = null
    private var organizationId: String = ""

    /** [asked]: each Try again. While the rulebook had no answer both are read again: the tasks wait for them. */
    suspend fun load(preference: TaskFilterPreference, organizationId: String, asked: Flow<Unit>? = null) {
        this.preference = preference
        this.organizationId = organizationId
        read(preference)
        asked?.collect { if (state.value == RememberedTaskFilters.RulesUnavailable) read(preference) }
    }

    private suspend fun read(preference: TaskFilterPreference) {
        val filters = preference.filters(scope, organizationId)
        val sort = preference.sort(scope, organizationId)
        state.value = if (filters == null || sort == null) RememberedTaskFilters.RulesUnavailable else RememberedTaskFilters.Ready(filters, sort)
    }

    /**
     * [remembered] without what is no longer offered on [board] (`pruneTaskFilters`), kept on this phone when something went.
     * Asked at every change, as the website does. As it is while the board is not read, and without an answer.
     */
    suspend fun keepOffered(board: TaskBoardState.Ready?, remembered: RememberedTaskFilters, filtering: TaskListFilters?): RememberedTaskFilters {
        if (board == null || remembered !is RememberedTaskFilters.Ready || filtering == null) return remembered
        val offered = filtering.offered(board, remembered.filters) ?: return remembered
        if (offered == remembered.filters) return remembered
        val kept = remembered.copy(filters = offered)
        // Not over a filter picked meanwhile: that one is on its way here.
        if (state.compareAndSet(remembered, kept)) preference?.saveFilters(scope, organizationId, offered)
        return kept
    }

    fun setFilters(next: TaskFilterSet) {
        val current = state.value as? RememberedTaskFilters.Ready ?: return
        if (current.filters == next) return
        state.value = current.copy(filters = next)
        preference?.saveFilters(scope, organizationId, next)
    }

    suspend fun setSort(next: String) {
        val current = state.value as? RememberedTaskFilters.Ready ?: return
        if (current.sort == next) return
        state.value = current.copy(sort = next)
        preference?.saveSort(scope, organizationId, next)
    }
}

/**
 * One active filter's chip (iOS `TaskFilterChips.chips`): [prefix] ("Project", …; null for Due, which shows its label
 * alone), [name] (the choice's label; null when the value isn't among the choices: "Selected"), and the filters with
 * this one off ([clear]).
 */
data class TaskFilterChip(val id: String, @StringRes val prefix: Int?, val name: String?, val clear: TaskFilterSet)

/** The chips of the filters that are on, in iOS order. Display only: the values and labels are the rulebook's. */
internal fun taskFilterChips(ui: TaskFilterUi): List<TaskFilterChip> {
    val f = ui.filters
    fun name(value: String, choices: List<TaskFilterChoice>) = choices.firstOrNull { it.value == value }?.label
    fun pair(value: String, choices: List<Pair<String, String>>) = choices.firstOrNull { it.first == value }?.second
    val out = ArrayList<TaskFilterChip>()
    if (f.projectId.isNotEmpty()) out += TaskFilterChip("project", R.string.task_filter_project, name(f.projectId, ui.options.projects), f.copy(projectId = ""))
    if (f.smallWorksId.isNotEmpty()) out += TaskFilterChip("smallWorks", R.string.task_filter_small_works, name(f.smallWorksId, ui.options.smallWorks), f.copy(smallWorksId = ""))
    if (f.creatorKey.isNotEmpty()) out += TaskFilterChip("creator", R.string.task_filter_assigned_by, name(f.creatorKey, ui.options.creators), f.copy(creatorKey = ""))
    if (f.assigneeKey.isNotEmpty()) out += TaskFilterChip("assignee", R.string.task_filter_assigned_to, name(f.assigneeKey, ui.assignees), f.copy(assigneeKey = ""))
    if (f.priority.isNotEmpty()) out += TaskFilterChip("priority", R.string.task_filter_priority, pair(f.priority, ui.priorities) ?: f.priority, f.copy(priority = ""))
    if (f.due.isNotEmpty()) out += TaskFilterChip("due", null, pair(f.due, ui.dues) ?: f.due, f.copy(due = ""))
    return out
}

