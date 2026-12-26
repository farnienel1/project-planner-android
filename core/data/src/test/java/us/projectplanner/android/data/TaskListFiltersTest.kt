package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TaskEmptyWords
import us.projectplanner.android.rulebook.TaskFilterChoice
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.rulebook.TaskWords
import us.projectplanner.android.rulebook.text

/**
 * The Tasks filters and sort (parity A42, RULEBOOK 1.91.0 §34) from the board: plumbing only. The rulebook is a stand-in
 * that records what it is asked and answers simply (a filter keeps a task whose field equals the value); the real answers
 * are checked on the emulator (core/rulebook `TaskFilterRulesTest`). The tests check that Kotlin asks the rulebook for
 * every answer, passes the organisation's zone, drops project / small works on a job's tab, counts "Assigned to" with
 * `filterTasks`, and shows "Couldn't load the rules" when an answer is missing.
 */
class TaskListFiltersTest {
    private class Recording(private val silent: Set<String> = emptySet()) : RulebookEngine {
        val calls = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            this.calls += c.function to c.args
            if (c.function in silent) RuleAnswer.NoAnswer("silent") else answer(c.function, c.args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: ${c.function}")
        }

        private fun s(v: String) = JsonPrimitive(v)
        private fun row(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to s(it.second) })

        private fun answer(function: String, args: JsonArray): JsonElement? = when (function) {
            "taskActiveFilterCount" -> JsonPrimitive(args[0].jsonObject.values.count { it.jsonPrimitive.content.isNotEmpty() })
            "parseTaskSort" -> s(args[0].jsonPrimitive.content.takeIf { it in setOf("overdue_first", "due_earliest", "due_latest") } ?: "overdue_first")
            "filterTasks" -> {
                val filters = args[1].jsonObject.filterValues { it.jsonPrimitive.content.isNotEmpty() }
                JsonArray(args[0].jsonArray.filter { task ->
                    filters.all { (key, value) ->
                        val field = task.jsonObject[key]
                        (field as? JsonArray)?.contains(value) ?: (field == value)
                    }
                })
            }
            "taskTabCounts" -> JsonObject(mapOf("active" to JsonPrimitive(args[0].jsonArray.size), "overdue" to JsonPrimitive(0), "completed" to JsonPrimitive(0)))
            "sortTasks" -> if (args[1].jsonPrimitive.content == "due_latest") JsonArray(args[0].jsonArray.reversed()) else args[0]
            "taskFilterOptions" -> JsonObject(mapOf(
                "projects" to JsonArray(listOf(JsonObject(mapOf("value" to s("j1"), "label" to s("P-1 · High St"), "count" to JsonPrimitive(2))))),
                "smallWorks" to JsonArray(emptyList()),
                "creators" to JsonArray(listOf(JsonObject(mapOf("value" to s("p:bo"), "label" to s("Bo Boss"), "count" to JsonPrimitive(1))))),
            ))
            "TASK_PRIORITY_OPTIONS" -> JsonArray(listOf(row("token" to "Low"), row("token" to "High")))
            "taskPriorityLabel" -> args[0]
            "TASK_DUE_FILTERS" -> JsonArray(listOf(row("key" to "overdue", "label" to "Overdue"), row("key" to "week", "label" to "Next 7 days")))
            "TASK_NO_FILTERS" -> TaskFilterSet().json()
            "TASK_SORTS" -> JsonArray(listOf(row("key" to "overdue_first", "label" to "Overdue first"), row("key" to "due_latest", "label" to "Due date, latest first")))
            "taskSortLabel" -> {
                val key = args[0].jsonPrimitive.content
                val tab = args[1].jsonPrimitive.content
                s(if (key == "overdue_first" && tab == "completed") "Most recently completed" else if (key == "overdue_first") "Overdue first" else "Due date, latest first")
            }
            "TASK_COPY" -> JsonObject(mapOf(
                "page" to row("searchPlaceholder" to "Search tasks, projects or people", "searchPlaceholderLocation" to "Search tasks or people", "newTask" to "New task"),
                "empty" to JsonObject(mapOf(
                    "search" to row("title" to "No tasks match \"{query}\"", "body" to "Try a different word."),
                    "active_mine" to row("title" to "Mine none", "body" to "Mine."), "active_everyone" to row("title" to "None active", "body" to "All."),
                    "overdue" to row("title" to "None late", "body" to "Late."), "completed" to row("title" to "None done", "body" to "Done."),
                )),
            ))
            "taskCopyText" -> s(args[0].jsonPrimitive.content.replace("{query}", args[1].jsonObject["query"]!!.jsonPrimitive.content))
            // The stand-in keeps a row whose title is the words typed; the real matching is checked on the emulator.
            "taskSearch" -> JsonArray(args[0].jsonArray.filter { it.jsonObject["title"] == args[1] })
            // The stand-in drops the project once everything has loaded, and "Assigned to" when it is given the people; the
            // real judging is checked on the emulator.
            "pruneTaskFilters" -> {
                val offered = args[1].jsonObject
                val dropped = listOf("projectId") + if ("personKeys" in offered) listOf("assigneeKey") else emptyList()
                if (offered["loaded"] == JsonPrimitive(true)) JsonObject(args[0].jsonObject + dropped.associateWith { s("") }) else args[0]
            }
            else -> null
        }

        fun argsOf(function: String) = calls.filter { it.first == function }.map { it.second }
    }

    private fun task(id: String, priority: String, assignees: List<String>, tabs: List<String> = listOf("active")) = JsonObject(mapOf(
        "id" to JsonPrimitive(id),
        "priority" to JsonPrimitive(priority),
        // The stand-in's filter reads this as the person keys on the task.
        "assigneeKey" to JsonArray(assignees.map(::JsonPrimitive)),
        "projectId" to JsonPrimitive("j1"),
    )) to tabs

    private val t1 = task("t1", "High", listOf("p:al", "p:mo"))
    private val t2 = task("t2", "Low", listOf("p:al"))
    private val t3 = task("t3", "High", emptyList(), listOf("completed"))
    private val tasks = listOf(t1, t2, t3).map { it.first }

    private val words = TaskWords("To do", "grey", "High", "amber", "Due today", null, "amber", false, 0, 0)

    private val board = TaskBoardState.Ready(
        visible = tasks,
        mineIds = setOf("t1"),
        role = JsonObject(emptyMap()),
        access = mapOf("seesEveryone" to true),
        defaultScope = "everyone",
        scopes = listOf("mine" to "My tasks", "everyone" to "Everyone"),
        tabLabels = listOf("active" to "Active", "overdue" to "Overdue", "completed" to "Completed"),
        tabKeys = listOf(t1, t2, t3).associate { it.first.text("id")!! to it.second },
        words = tasks.associate { it.text("id")!! to words },
        people = mapOf(
            "t1" to TaskPeople(listOf("Mo Manager"), listOf("Al Op"), false, listOf("p:mo" to "Mo Manager", "p:al" to "Al Op")),
            "t2" to TaskPeople(emptyList(), listOf("Al Op"), false, listOf("p:al" to "Al Op")),
            "t3" to TaskPeople(emptyList(), emptyList(), false),
        ),
        jobs = mapOf(
            "j1" to JsonObject(mapOf("id" to JsonPrimitive("j1"), "jobNumber" to JsonPrimitive("P-1"), "siteName" to JsonPrimitive("High St"))),
            "s1" to JsonObject(mapOf("id" to JsonPrimitive("s1"), "collection" to JsonPrimitive("smallWorks"), "jobNumber" to JsonPrimitive("SW-1"))),
        ),
        nowMs = 1_765_500_000_000,
        fromCache = false,
        failedSources = 0,
        personKeys = mapOf("u-al" to "p:al"),
        roster = listOf(JsonObject(mapOf("id" to JsonPrimitive("u-bo"), "firstName" to JsonPrimitive("Bo")))),
    )

    private val zone = "Europe/London"

    @Test fun noFilterKeepsEveryTaskAndAsksForTheDefaultOrderInTheOrganisationZone() = runTest {
        val engine = Recording()
        val result = TaskListFilters(engine, zone).apply(board, tasks, TaskFilterSet(), "overdue_first", location = false)!!
        // iOS `TaskViewingRulebook.filter`: no filter on, no `filterTasks` call for the list (only the assignee counts).
        assertTrue(engine.argsOf("filterTasks").all { it[1].jsonObject["assigneeKey"]!!.jsonPrimitive.content.isNotEmpty() })
        assertEquals(listOf("t1", "t2"), result.slice.tabs["active"]!!.map { it.text("id") })
        assertEquals(listOf("t3"), result.slice.tabs["completed"]!!.map { it.text("id") })
        // The counts are `taskTabCounts` over the whole list (the stand-in counts every task it is given).
        assertEquals(3, result.slice.counts["active"])
        // Every sort call carries the sort, the tab and the organisation's zone (never the phone's).
        val sorts = engine.argsOf("sortTasks")
        assertTrue(sorts.isNotEmpty())
        assertTrue(sorts.all { it[1] == JsonPrimitive("overdue_first") && it[4] == JsonPrimitive(zone) })
        assertEquals(0, result.panel.activeCount)
        assertTrue(result.panel.showsJobFilters)
    }

    @Test fun theFiltersGoToTheRulebookWithTheBoardsDayAndZone() = runTest {
        val engine = Recording()
        val result = TaskListFilters(engine, zone).apply(board, tasks, TaskFilterSet(priority = "High", due = ""), "due_latest", location = false)!!
        val call = engine.argsOf("filterTasks").first { it[1].jsonObject["priority"] == JsonPrimitive("High") }
        val context = call[2].jsonObject
        assertEquals(JsonPrimitive(zone), context["timeZone"])
        assertEquals(JsonPrimitive(board.nowMs.toDouble()), context["nowMs"])
        assertEquals(JsonObject(mapOf("u-al" to JsonPrimitive("p:al"))), context["personKeys"])
        // Locations: every loaded job, small works as `smallWorks`.
        val kinds = context["locations"]!!.jsonArray.associate { it.jsonObject.text("id") to it.jsonObject.text("kind") }
        assertEquals(mapOf("j1" to "project", "s1" to "smallWorks"), kinds)
        // The filter keeps t1 (active) and t3 (completed); the tab counts follow the filters.
        assertEquals(listOf("t1"), result.slice.tabs["active"]!!.map { it.text("id") })
        assertEquals(listOf("t3"), result.slice.tabs["completed"]!!.map { it.text("id") })
        assertEquals(2, result.slice.counts["active"])
        assertEquals(1, result.panel.activeCount)
        assertEquals("due_latest", result.panel.sort)
    }

    @Test fun aJobsTabNeverAppliesARememberedProjectOrSmallWorks() = runTest {
        val engine = Recording()
        val stored = TaskFilterSet(projectId = "j9", smallWorksId = "s9", priority = "Low")
        val result = TaskListFilters(engine, zone).apply(board, tasks, stored, "overdue_first", location = true)!!
        assertEquals(TaskFilterSet(priority = "Low"), result.panel.filters)
        assertEquals(1, result.panel.activeCount)
        assertFalse(result.panel.showsJobFilters)
        val sent = engine.argsOf("filterTasks").map { it[1].jsonObject }
        assertTrue(sent.all { it["projectId"] == JsonPrimitive("") && it["smallWorksId"] == JsonPrimitive("") })
        assertEquals(listOf("t2"), result.slice.tabs["active"]!!.map { it.text("id") })
    }

    @Test fun aRememberedIdTheRulebookNoLongerKnowsIsPassedAsStored() = runTest {
        // What goes is `pruneTaskFilters`' to say ([offered]): `apply` passes a stale project id to `filterTasks` unchanged.
        val engine = Recording()
        TaskListFilters(engine, zone).apply(board, tasks, TaskFilterSet(projectId = "gone"), "overdue_first", location = false)!!
        assertTrue(engine.argsOf("filterTasks").any { it[1].jsonObject["projectId"] == JsonPrimitive("gone") })
    }

    /** RULEBOOK 1.179.0 §34 (P154), every job, whoever assigned any task the person can see, and the people "Assigned to" may be. */
    @Test fun whatIsNoLongerOfferedIsTheRulebooksAnswer() = runTest {
        val engine = Recording()
        val stored = TaskFilterSet(projectId = "gone", creatorKey = "p:bo", assigneeKey = "p:left", due = "week")
        assertEquals(stored.copy(projectId = "", assigneeKey = ""), TaskListFilters(engine, zone).offered(board.copy(listsLoaded = true), stored))
        val (filters, offered) = engine.argsOf("pruneTaskFilters").single().map { it.jsonObject }
        assertEquals(stored.json(), filters)
        assertEquals(setOf("loaded", "locations", "creators", "personKeys"), offered.keys)
        assertEquals("the board's people", JsonObject(mapOf("u-al" to JsonPrimitive("p:al"))), offered["personKeys"])
        assertEquals(JsonPrimitive(true), offered["loaded"])
        assertEquals(mapOf("j1" to "project", "s1" to "smallWorks"), offered.getValue("locations").jsonArray.associate { it.jsonObject.text("id") to it.jsonObject.text("kind") })
        assertEquals(listOf("p:bo"), offered.getValue("creators").jsonArray.map { it.jsonObject.text("value") })
        val asked = engine.argsOf("taskFilterOptions").single()[0].jsonObject.getValue("tasks").jsonArray
        assertEquals("over every task they can see", board.visible.map { it.text("id") }, asked.map { it.jsonObject.text("id") })
    }

    @Test fun beforeEverythingHasLoadedNothingIsDropped() = runTest {
        val engine = Recording()
        val stored = TaskFilterSet(projectId = "gone", creatorKey = "p:gone")
        assertEquals(stored, TaskListFilters(engine, zone).offered(board, stored))
        assertEquals(JsonPrimitive(false), engine.argsOf("pruneTaskFilters").single()[1].jsonObject["loaded"])
        assertTrue(engine.argsOf("taskFilterOptions").isEmpty())
    }

    @Test fun withNoFilterOnNothingIsAskedAndNoAnswerIsNoAnswer() = runTest {
        val engine = Recording()
        assertEquals(TaskFilterSet(), TaskListFilters(engine, zone).offered(board.copy(listsLoaded = true), TaskFilterSet()))
        assertTrue(engine.calls.isEmpty())
        for (silent in listOf("pruneTaskFilters", "taskFilterOptions")) {
            assertNull(silent, TaskListFilters(Recording(setOf(silent)), zone).offered(board.copy(listsLoaded = true), TaskFilterSet(creatorKey = "p:bo")))
        }
    }

    @Test fun theSheetsChoicesAreTheRulebooks() = runTest {
        val result = TaskListFilters(Recording(), zone).apply(board, tasks, TaskFilterSet(), "overdue_first", location = false)!!
        val panel = result.panel
        assertEquals(listOf(TaskFilterChoice("j1", "P-1 · High St", 2)), panel.options.projects)
        assertEquals(listOf(TaskFilterChoice("p:bo", "Bo Boss", 1)), panel.options.creators)
        assertEquals(listOf("Low" to "Low", "High" to "High"), panel.priorities)
        assertEquals(listOf("overdue" to "Overdue", "week" to "Next 7 days"), panel.dues)
        assertEquals(TaskFilterSet(), panel.none)
        assertEquals("Most recently completed", panel.sorts["completed"]!!.first().second)
        assertEquals("Overdue first", panel.sorts["active"]!!.first().second)
    }

    @Test fun assignedToListsEachPersonOnceCountedByTheRulebooksFilter() = runTest {
        val engine = Recording()
        val result = TaskListFilters(engine, zone).apply(board, tasks, TaskFilterSet(), "overdue_first", location = false)!!
        // Al is on t1 and t2; Mo on t1. Ordered by name; the counts are `filterTasks` answers.
        assertEquals(listOf(TaskFilterChoice("p:al", "Al Op", 2), TaskFilterChoice("p:mo", "Mo Manager", 1)), result.panel.assignees)
        val asked = engine.argsOf("filterTasks").map { it[1].jsonObject["assigneeKey"]!!.jsonPrimitive.content }
        assertEquals(setOf("p:al", "p:mo"), asked.toSet())
    }

    /** RULEBOOK 1.169.0 §34 (P153): what a card shows goes to `taskSearch`; the counts are taken before it. */
    @Test fun theSearchAsksTheRulebookOnceForEveryTabAndKeepsTheCounts() = runTest {
        fun titled(task: JsonObject, title: String) = JsonObject(task + ("title" to JsonPrimitive(title)))
        val named = listOf(titled(tasks[0], "gate"), titled(tasks[1], "skip"), titled(tasks[2], "gate"))
        // A stored job id in another case still finds its job, as the card does.
        val upper = JsonObject(named[0] + ("projectId" to JsonPrimitive("J1")) + ("details" to JsonPrimitive("By the road")))
        val searched = board.copy(tabKeys = mapOf("t1" to listOf("active", "overdue"), "t2" to listOf("active"), "t3" to listOf("completed")))
        val engine = Recording()
        val filters = TaskListFilters(engine, zone)
        val listed = filters.apply(searched, listOf(upper) + named.drop(1), TaskFilterSet(), "overdue_first", location = false)!!
        assertNull("no box before the search has run", listed.search)

        val found = filters.search(searched, listed, "gate", location = false)!!
        val (rows, query) = engine.argsOf("taskSearch").single().let { it[0].jsonArray to it[1] }
        assertEquals(JsonPrimitive("gate"), query)
        assertEquals("a task on two tabs is asked about once", listOf("t1", "t2", "t3"), rows.map { it.jsonObject.text("id") })
        assertEquals(
            JsonObject(mapOf(
                "id" to JsonPrimitive("t1"), "title" to JsonPrimitive("gate"), "details" to JsonPrimitive("By the road"),
                "jobNumber" to JsonPrimitive("P-1"), "siteName" to JsonPrimitive("High St"),
                "assigneeNames" to JsonArray(listOf("Mo Manager", "Al Op").map(::JsonPrimitive)),
            )),
            rows[0],
        )
        assertEquals(mapOf("active" to listOf("t1"), "overdue" to listOf("t1"), "completed" to listOf("t3")), found.slice.tabs.mapValues { (_, t) -> t.map { it.text("id") } })
        assertEquals(listed.slice.counts, found.slice.counts)
        assertEquals(listed.panel, found.panel)
    }

    @Test fun nothingTypedKeepsEveryTaskAndTheBoxHasTheRulebooksWords() = runTest {
        val engine = Recording()
        val filters = TaskListFilters(engine, zone)
        val listed = filters.apply(board, tasks, TaskFilterSet(), "overdue_first", location = false)!!
        val blank = filters.search(board, listed, "  ", location = false)!!
        assertEquals(listed.slice, blank.slice)
        assertEquals(TaskSearchPanel("Search tasks, projects or people", empty = none, newTask = "New task"), blank.search)
        assertTrue(engine.argsOf("taskSearch").isEmpty())
        // A job's own tab has its own words, and what an empty tab says names what was typed.
        assertEquals(
            TaskSearchPanel("Search tasks or people", TaskEmptyWords("No tasks match \"gate\"", "Try a different word."), none, "New task"),
            filters.search(board, listed, " gate ", location = true)!!.search,
        )
    }

    /** `TASK_COPY.empty` as canned. */
    private val none = mapOf(
        "active_mine" to TaskEmptyWords("Mine none", "Mine."), "active_everyone" to TaskEmptyWords("None active", "All."),
        "overdue" to TaskEmptyWords("None late", "Late."), "completed" to TaskEmptyWords("None done", "Done."),
    )

    /** An empty tab in the rulebook's words, as web's `TaskList` picks them; what was typed comes first; nothing is made up. */
    @Test fun anEmptyTabHasTheRulebooksWords() {
        val panel = TaskSearchPanel("Search", empty = none)
        assertEquals("Mine none", panel.emptyWords("active", mine = true)?.title)
        assertEquals("the job's own pill", "Mine none", panel.emptyWords("mine", mine = true)?.title)
        assertEquals("None active", panel.emptyWords("active", mine = false)?.title)
        for (mine in listOf(true, false)) {
            assertEquals("None late", panel.emptyWords("overdue", mine)?.title)
            assertEquals("None done", panel.emptyWords("completed", mine)?.title)
        }
        assertEquals("No match", panel.copy(noMatch = TaskEmptyWords("No match", "")).emptyWords("overdue", mine = true)?.title)
        assertNull(TaskSearchPanel("Search").emptyWords("active", mine = true))
    }

    @Test fun aSearchWithoutAnAnswerIsNoAnswer() = runTest {
        for (silent in listOf("taskSearch", "TASK_COPY", "taskCopyText")) {
            val filters = TaskListFilters(Recording(setOf(silent)), zone)
            val listed = filters.apply(board, tasks, TaskFilterSet(), "overdue_first", location = false)!!
            assertNull(silent, filters.search(board, listed, "gate", location = false))
        }
    }

    @Test fun aMissingAnswerIsNoAnswer() = runTest {
        for (silent in listOf("taskActiveFilterCount", "parseTaskSort", "sortTasks", "taskTabCounts", "taskFilterOptions", "TASK_NO_FILTERS", "TASK_SORTS", "taskSortLabel", "TASK_DUE_FILTERS", "taskPriorityLabel")) {
            assertNull(silent, TaskListFilters(Recording(setOf(silent)), zone).apply(board, tasks, TaskFilterSet(), "overdue_first", location = false))
        }
        assertNull(TaskListFilters(Recording(setOf("filterTasks")), zone).apply(board, tasks, TaskFilterSet(priority = "High"), "overdue_first", location = false))
    }
}
