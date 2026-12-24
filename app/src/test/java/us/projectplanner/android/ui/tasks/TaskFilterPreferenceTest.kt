package us.projectplanner.android.ui.tasks

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.FilteredTasks
import us.projectplanner.android.data.JobTasksState
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskFilterPanel
import us.projectplanner.android.data.TaskSlice
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TaskFilterChoice
import us.projectplanner.android.rulebook.TaskFilterOptions
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.rulebook.TaskWords

/**
 * The Tasks filters and sort kept on this phone (parity A42, RULEBOOK 1.91.0 §34 "each app keeps the choice on its
 * device"), after iOS `TaskViewingRulebook.rememberedFilters` / `rememberFilters` / `rememberedSort` / `rememberSort`:
 * the keys `pp.tasks.{filters|sort}.{scope}.{org}`, read back through `parseTaskFilters` / `parseTaskSort`. The rulebook
 * is a stand-in that records what it is given; the real answers are checked on the emulator (core/rulebook
 * `TaskFilterRulesTest`). Also the view-model logic around it: the chips, the sort words per tab and a job's
 * "Assigned to me" with the filters on.
 */
class TaskFilterPreferenceTest {
    private class MemoryStore : TaskFilterStore {
        val values = linkedMapOf<String, String>()
        override fun get(key: String): String? = values[key]
        override fun set(key: String, value: String) { values[key] = value }
    }

    /** `parseTaskFilters` keeps the six keys as text ('' else); `parseTaskSort` keeps a `TASK_SORTS` key, else the default. */
    private class Parser(private val silent: Boolean = false) : RulebookEngine {
        val filtersAsked = mutableListOf<JsonElement>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            if (silent) return@map RuleAnswer.NoAnswer("silent")
            when (c.function) {
                "parseTaskFilters" -> {
                    filtersAsked += c.args[0]
                    val row = c.args[0] as? JsonObject ?: JsonObject(emptyMap())
                    val keys = listOf("projectId", "smallWorksId", "creatorKey", "assigneeKey", "priority", "due")
                    RuleAnswer.Value(JsonObject(keys.associateWith { JsonPrimitive((row[it] as? JsonPrimitive)?.takeIf { p -> p.isString }?.content.orEmpty()) }))
                }
                "parseTaskSort" -> {
                    val raw = (c.args[0] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    RuleAnswer.Value(JsonPrimitive(raw?.takeIf { it in setOf("overdue_first", "due_earliest", "due_latest") } ?: "overdue_first"))
                }
                else -> RuleAnswer.NoAnswer("not canned: ${c.function}")
            }
        }
    }

    @Test fun theKeysAreTheIphones() {
        assertEquals("pp.tasks.filters.main.org1", TaskFilterPreference.filtersKey(TaskFilterPreference.MAIN, "org1"))
        assertEquals("pp.tasks.sort.main.org1", TaskFilterPreference.sortKey(TaskFilterPreference.MAIN, "org1"))
        assertEquals("pp.tasks.filters.location.org1", TaskFilterPreference.filtersKey(TaskFilterPreference.LOCATION, "org1"))
        assertEquals("pp.tasks.sort.location.org1", TaskFilterPreference.sortKey(TaskFilterPreference.LOCATION, "org1"))
    }

    /** iOS `TasksDetailView.scopeDefaultsKey`: My tasks / Everyone is one choice for the phone, whichever organisation is open. */
    @Test fun myTasksOrEveryoneIsKeptOnThePhone() {
        val store = MemoryStore()
        assertNull(TaskFilterPreference(Parser(), store).shownTo())
        TaskFilterPreference(Parser(), store).saveShownTo("mine")
        assertEquals("mine", store.values["pp.tasks.scope"])
        assertEquals("mine", TaskFilterPreference(Parser(), store).shownTo())
    }

    @Test fun nothingStoredReadsThroughTheRulebook() = runTest {
        val engine = Parser()
        val preference = TaskFilterPreference(engine, MemoryStore())
        assertEquals(TaskFilterSet(), preference.filters(TaskFilterPreference.MAIN, "org1"))
        assertEquals("overdue_first", preference.sort(TaskFilterPreference.MAIN, "org1"))
        // `parseTaskFilters(null)`: nothing stored is passed as nothing, never a guessed set.
        assertEquals(listOf<JsonElement>(JsonNull), engine.filtersAsked)
    }

    @Test fun savedFiltersReadBackPerOrganisationAndScreen() = runTest {
        val store = MemoryStore()
        val preference = TaskFilterPreference(Parser(), store)
        val picked = TaskFilterSet(creatorKey = "p:bo", priority = "High", due = "week")
        preference.saveFilters(TaskFilterPreference.MAIN, "org1", picked)
        val stored = Json.parseToJsonElement(store.values.getValue("pp.tasks.filters.main.org1")).jsonObject
        assertEquals(setOf("projectId", "smallWorksId", "creatorKey", "assigneeKey", "priority", "due"), stored.keys)
        assertEquals("High", stored["priority"]!!.jsonPrimitive.content)
        assertEquals(picked, preference.filters(TaskFilterPreference.MAIN, "org1"))
        // Another organisation and the job's tab keep their own.
        assertEquals(TaskFilterSet(), preference.filters(TaskFilterPreference.MAIN, "org2"))
        assertEquals(TaskFilterSet(), preference.filters(TaskFilterPreference.LOCATION, "org1"))
    }

    @Test fun storedTextGoesToTheRulebookAsItIs() = runTest {
        val store = MemoryStore()
        store.values["pp.tasks.filters.main.org1"] = """{"projectId":"gone","due":"soon"}"""
        store.values["pp.tasks.filters.main.org2"] = "not json"
        val engine = Parser()
        val preference = TaskFilterPreference(engine, store)
        preference.filters(TaskFilterPreference.MAIN, "org1")
        preference.filters(TaskFilterPreference.MAIN, "org2")
        // No pruning in Kotlin (P154): a stale id and an unknown due value are the rulebook's to read.
        assertEquals(JsonObject(mapOf("projectId" to JsonPrimitive("gone"), "due" to JsonPrimitive("soon"))), engine.filtersAsked[0])
        assertEquals(JsonNull, engine.filtersAsked[1])
    }

    @Test fun aSortIsStoredOnlyWhenTheRulebookReadsItBack() = runTest {
        val store = MemoryStore()
        val preference = TaskFilterPreference(Parser(), store)
        assertEquals("due_latest", preference.saveSort(TaskFilterPreference.LOCATION, "org1", "due_latest"))
        assertEquals("due_latest", store.values["pp.tasks.sort.location.org1"])
        assertEquals("due_latest", preference.sort(TaskFilterPreference.LOCATION, "org1"))
        assertNull(preference.saveSort(TaskFilterPreference.LOCATION, "org1", "newest"))
        assertEquals("due_latest", store.values["pp.tasks.sort.location.org1"])
    }

    @Test fun noOrganisationStoresNothing() = runTest {
        val store = MemoryStore()
        val preference = TaskFilterPreference(Parser(), store)
        preference.saveFilters(TaskFilterPreference.MAIN, " ", TaskFilterSet(priority = "Low"))
        assertNull(preference.saveSort(TaskFilterPreference.MAIN, "", "due_latest"))
        assertTrue(store.values.isEmpty())
    }

    @Test fun choicesLoadThenKeepEachChange() = runTest {
        val store = MemoryStore()
        store.values["pp.tasks.sort.main.org1"] = "due_earliest"
        val choices = TaskFilterChoices(TaskFilterPreference.MAIN)
        assertEquals(RememberedTaskFilters.Loading, choices.state.value)
        choices.load(TaskFilterPreference(Parser(), store), "org1")
        assertEquals(RememberedTaskFilters.Ready(TaskFilterSet(), "due_earliest"), choices.state.value)
        choices.setFilters(TaskFilterSet(due = "overdue"))
        choices.setSort("due_latest")
        assertEquals(RememberedTaskFilters.Ready(TaskFilterSet(due = "overdue"), "due_latest"), choices.state.value)
        assertEquals("due_latest", store.values["pp.tasks.sort.main.org1"])
        assertTrue(store.values.getValue("pp.tasks.filters.main.org1").contains("\"due\":\"overdue\""))
    }

    @Test fun noAnswerIsRulesUnavailable() = runTest {
        val choices = TaskFilterChoices(TaskFilterPreference.LOCATION)
        choices.load(TaskFilterPreference(Parser(silent = true), MemoryStore()), "org1")
        assertEquals(RememberedTaskFilters.RulesUnavailable, choices.state.value)
        // Nothing is kept while the rules can't answer.
        choices.setFilters(TaskFilterSet(due = "week"))
        assertEquals(RememberedTaskFilters.RulesUnavailable, choices.state.value)
    }

    // MARK: The bar, chips and a job's tab

    private val options = TaskFilterOptions(
        projects = listOf(TaskFilterChoice("j1", "P-1 · High St", 2)),
        smallWorks = emptyList(),
        creators = listOf(TaskFilterChoice("p:bo", "Bo Boss", 1)),
    )

    private fun panel(filters: TaskFilterSet, sort: String = "overdue_first") = TaskFilterPanel(
        filters = filters,
        activeCount = listOf(filters.projectId, filters.smallWorksId, filters.creatorKey, filters.assigneeKey, filters.priority, filters.due).count { it.isNotEmpty() },
        options = options,
        assignees = listOf(TaskFilterChoice("p:al", "Al Op", 2)),
        priorities = listOf("Low" to "Low", "High" to "High"),
        dues = listOf("overdue" to "Overdue", "week" to "Next 7 days"),
        none = TaskFilterSet(),
        sort = sort,
        sorts = mapOf(
            "active" to listOf("overdue_first" to "Overdue first", "due_latest" to "Due date, latest first"),
            "completed" to listOf("overdue_first" to "Most recently completed", "due_latest" to "Due date, latest first"),
        ),
        showsJobFilters = true,
    )

    @Test fun theSortWordsAreTheTabs() {
        assertEquals("Overdue first", TaskFilterUi.from(panel(TaskFilterSet()), "active")!!.sortLabel)
        assertEquals("Most recently completed", TaskFilterUi.from(panel(TaskFilterSet()), "completed")!!.sortLabel)
        assertNull(TaskFilterUi.from(panel(TaskFilterSet()), "overdue"))
    }

    @Test fun theChipsInTheIphonesOrder() {
        val filters = TaskFilterSet(projectId = "gone", creatorKey = "p:bo", assigneeKey = "p:al", priority = "High", due = "week")
        val chips = taskFilterChips(TaskFilterUi.from(panel(filters), "active")!!)
        assertEquals(listOf("project", "creator", "assignee", "priority", "due"), chips.map { it.id })
        // A value that isn't among the choices reads "Selected" (null here), as iOS; Due has no prefix.
        assertEquals(listOf(null, "Bo Boss", "Al Op", "High", "Next 7 days"), chips.map { it.name })
        assertEquals(listOf(R.string.task_filter_project, R.string.task_filter_assigned_by, R.string.task_filter_assigned_to, R.string.task_filter_priority, null), chips.map { it.prefix })
        // Each ✕ turns only its own filter off.
        assertEquals(filters.copy(projectId = ""), chips[0].clear)
        assertEquals(filters.copy(due = ""), chips[4].clear)
    }

    @Test fun aJobsAssignedToMeFollowsTheFiltersAndTheActiveSort() {
        val words = TaskWords("To do", "grey", "High", "amber", "Due today", null, "amber", false, 0, 0)
        fun t(id: String) = JsonObject(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive(id)))
        val board = TaskBoardState.Ready(
            visible = listOf(t("t1"), t("t2"), t("t3")), mineIds = setOf("t1", "t3"), role = JsonObject(emptyMap()), access = emptyMap(),
            defaultScope = "everyone", scopes = emptyList(), tabLabels = listOf("active" to "Active", "overdue" to "Overdue", "completed" to "Completed"),
            tabKeys = emptyMap(), words = listOf("t1", "t2", "t3").associateWith { words }, people = emptyMap(), jobs = emptyMap(),
            nowMs = 0, fromCache = false, failedSources = 0,
        )
        val unfiltered = TaskSlice(mapOf("active" to 3), mapOf("active" to listOf(t("t1"), t("t2"), t("t3"))))
        val state = JobTasksState.Ready(board, unfiltered, listOf(t("t1"), t("t3")), board.visible)
        // The filters keep t3 and t2, sorted t3 first: "Assigned to me" is t3 alone, in that order.
        val filtered = FilteredTasks(TaskSlice(mapOf("active" to 2), mapOf("active" to listOf(t("t3"), t("t2")))), panel(TaskFilterSet(priority = "High"), "due_latest"))
        val ui = JobTasksViewModel.present(state, "mine", filtered) as JobTasksUi.Ready
        assertEquals(listOf("t3"), ui.tasks.map { it.id })
        assertEquals(2, ui.counts.first { it.first == "active" }.third)
        assertEquals("Due date, latest first", ui.filter!!.sortLabel)
        assertEquals("active", JobTasksViewModel.tabOf("mine"))
        // Without the filters' answer the page shows the job's list as it was.
        assertEquals(listOf("t1", "t3"), (JobTasksViewModel.present(state, "mine") as JobTasksUi.Ready).tasks.map { it.id })
    }
}
