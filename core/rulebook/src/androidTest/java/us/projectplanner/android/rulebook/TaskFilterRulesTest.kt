package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Tasks filters and sort wrappers (TaskRules.kt, parity A42) answer from the real packed rulebook (RULEBOOK 1.91.0
 * §34, web `lib/canonical/taskViewing.ts`), as iOS `TaskViewingRulebook` reads them. Every expected value below was
 * read from the packed `canonical-business.js` 1.122.2 with node.
 */
@RunWith(AndroidJUnit4::class)
class TaskFilterRulesTest {
    private val engine get() = TestEngine.engine

    private val london = "Europe/London"
    private val noon = 1_797_076_800_000L // 2026-12-12T12:00:00Z

    private fun ms(iso: String) = java.time.Instant.parse(iso).toEpochMilli()

    /** A task as the reader gives it (`dueDateMs`, which [taskRuleRow] passes as `dueDate`). */
    private fun task(id: String, title: String, priority: String, projectId: String, due: String?, vararg extra: Pair<String, Any>) = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "title" to JsonPrimitive(title),
            "status" to JsonPrimitive(if (id == "t3") "In Progress" else "To Do"),
            "priority" to JsonPrimitive(priority),
            "projectId" to JsonPrimitive(projectId),
            "dueDateMs" to (due?.let { JsonPrimitive(ms(it).toDouble()) } ?: JsonNull),
        ) + extra.associate { (k, v) ->
            k to when (v) {
                is List<*> -> JsonArray(v.map { JsonPrimitive(it as String) })
                else -> JsonPrimitive(v as String)
            }
        },
    )

    private val tasks = listOf(
        task("t1", "Alpha", "High", "J1", "2026-12-11T12:00:00Z", "createdByUserId" to "u-bo", "assignedOperativeIds" to listOf("op-al")),
        task("t2", "Bravo", "Low", "s1", "2026-12-12T23:30:00Z", "createdBy" to "Old Name", "assignedManagerIds" to listOf("m-mo")),
        task("t3", "Charlie", "Urgent", "j1", null),
        task("t4", "Delta", "Normal", "j1", "2026-12-16T12:00:00Z"),
    )

    private fun loc(id: String, kind: String, code: String, name: String) =
        JsonObject(mapOf("id" to JsonPrimitive(id), "kind" to JsonPrimitive(kind), "code" to JsonPrimitive(code), "name" to JsonPrimitive(name)))

    private val locations = listOf(loc("j1", "project", "P-1", "High St"), loc("s1", "smallWorks", "SW-1", "Mill Lane"))
    private val personKeys = mapOf("u-bo" to "p:bo", "op-al" to "p:al")

    private fun context(nowMs: Long = noon, zone: String = london) = JsonObject(mapOf(
        "locations" to JsonArray(locations),
        "personKeys" to JsonObject(personKeys.mapValues { JsonPrimitive(it.value) }),
        "nowMs" to JsonPrimitive(nowMs.toDouble()),
        "timeZone" to JsonPrimitive(zone),
    ))

    private suspend fun ids(filters: TaskFilterSet, list: List<JsonObject> = tasks, ctx: JsonObject = context()) =
        engine.filterTasks(list, filters.json(), ctx)!!.map { it.text("id") }

    @Test fun theSortsAndTheirWordsPerTab() = runTest {
        val active = listOf("overdue_first" to "Overdue first", "due_earliest" to "Due date, earliest first", "due_latest" to "Due date, latest first")
        val sorts = engine.taskSortChoices(listOf("active", "overdue", "completed"))!!
        assertEquals(active, sorts["active"])
        assertEquals(active, sorts["overdue"])
        assertEquals("Most recently completed", engine.taskSortCompletedDefaultLabel())
        assertEquals(listOf("overdue_first" to "Most recently completed") + active.drop(1), sorts["completed"])
        assertEquals("Most recently completed", engine.taskSortLabel("overdue_first", "completed"))
        assertEquals("Due date, latest first", engine.taskSortLabel("due_latest", "completed"))
    }

    @Test fun aRememberedSortIsReadBack() = runTest {
        assertEquals("due_latest", engine.parseTaskSort("due_latest"))
        assertEquals("overdue_first", engine.parseTaskSort("newest"))
        assertEquals("overdue_first", engine.parseTaskSort(null))
    }

    @Test fun rememberedFiltersAreReadBack() = runTest {
        val raw = JsonObject(mapOf("projectId" to JsonPrimitive("p1"), "priority" to JsonPrimitive("high"), "due" to JsonPrimitive("soon"), "creatorKey" to JsonPrimitive(5)))
        // Priority as its token, an unknown due dropped, a non-text value read as ''.
        assertEquals(TaskFilterSet(projectId = "p1", priority = "High"), engine.parseTaskFilters(raw))
        assertEquals(TaskFilterSet(), engine.parseTaskFilters(null))
        assertEquals(TaskFilterSet(), engine.taskNoFilters())
        assertEquals(2, engine.taskActiveFilterCount(TaskFilterSet(priority = "High", due = "week")))
        assertEquals(0, engine.taskActiveFilterCount(TaskFilterSet()))
    }

    @Test fun theDueAndPriorityChoices() = runTest {
        assertEquals(listOf("overdue" to "Overdue", "today" to "Due today", "week" to "Next 7 days", "none" to "No due date"), engine.taskDueFilterChoices())
        assertEquals(listOf("Low" to "Low", "Normal" to "Normal", "High" to "High", "Urgent" to "Urgent"), engine.taskPriorityFilterChoices())
    }

    @Test fun theOptionsWithCounts() = runTest {
        val roster = listOf(JsonObject(mapOf("id" to JsonPrimitive("u-bo"), "firstName" to JsonPrimitive("Bo"), "surname" to JsonPrimitive("Boss"))))
        val options = engine.taskFilterOptions(tasks, locations, personKeys, roster)!!
        assertEquals(listOf(TaskFilterChoice("j1", "P-1 · High St", 3)), options.projects)
        assertEquals(listOf(TaskFilterChoice("s1", "SW-1 · Mill Lane", 1)), options.smallWorks)
        assertEquals(listOf(TaskFilterChoice("p:bo", "Bo Boss", 1), TaskFilterChoice("name:old name", "Old Name", 1)), options.creators)
    }

    @Test fun eachFilter() = runTest {
        assertEquals(listOf("t1", "t3", "t4"), ids(TaskFilterSet(projectId = "J1")))
        assertEquals(listOf("t2"), ids(TaskFilterSet(smallWorksId = "s1")))
        assertEquals(listOf("t3"), ids(TaskFilterSet(priority = "urgent")))
        assertEquals(listOf("t1"), ids(TaskFilterSet(creatorKey = "p:bo")))
        assertEquals(listOf("t2"), ids(TaskFilterSet(creatorKey = "name:old name")))
        assertEquals(listOf("t1"), ids(TaskFilterSet(assigneeKey = "p:al")))
        assertEquals(listOf("t1"), ids(TaskFilterSet(due = "overdue")))
        assertEquals(listOf("t2"), ids(TaskFilterSet(due = "today")))
        assertEquals(listOf("t2", "t4"), ids(TaskFilterSet(due = "week")))
        assertEquals(listOf("t3"), ids(TaskFilterSet(due = "none")))
    }

    /** A remembered id the rulebook no longer knows keeps nothing, so `pruneTaskFilters` drops it (known issue #88, [OwnRemindersAndFiltersTest]). */
    @Test fun aStaleIdKeepsNothing() = runTest {
        assertEquals(emptyList<String?>(), ids(TaskFilterSet(projectId = "gone")))
        assertEquals(emptyList<String?>(), ids(TaskFilterSet(creatorKey = "p:nobody")))
    }

    /** Due is the organisation's day: 13:00 UTC on 12 Dec is today in London, tomorrow in Auckland (never the phone's day). */
    @Test fun dueFollowsTheOrganisationZone() = runTest {
        val one = listOf(task("z", "Z", "Normal", "j1", "2026-12-12T13:00:00Z"))
        val nine = ms("2026-12-12T09:00:00Z")
        assertEquals(listOf("z"), ids(TaskFilterSet(due = "today"), one, context(nine, london)))
        assertEquals(emptyList<String?>(), ids(TaskFilterSet(due = "today"), one, context(nine, "Pacific/Auckland")))
        assertEquals(listOf("z"), ids(TaskFilterSet(due = "week"), one, context(nine, "Pacific/Auckland")))
    }

    @Test fun matchCountsAreTheFiltersOwn() = runTest {
        val counts = engine.taskFilterMatchCounts(tasks, listOf(TaskFilterSet(assigneeKey = "p:al"), TaskFilterSet(projectId = "j1"), TaskFilterSet(due = "week")), context())
        assertEquals(listOf(1, 3, 2), counts)
    }

    /** Known issue #123: each count is the number of tasks the same filter then shows, read with the one reader. */
    @Test fun eachCountIsWhatItsFilterShows() = runTest {
        val sets = listOf(
            TaskFilterSet(assigneeKey = "p:al"), TaskFilterSet(projectId = "J1"), TaskFilterSet(smallWorksId = "s1"),
            TaskFilterSet(priority = "urgent"), TaskFilterSet(creatorKey = "name:old name"), TaskFilterSet(due = "overdue"),
            TaskFilterSet(due = "week"), TaskFilterSet(due = "none"), TaskFilterSet(projectId = "gone"),
        )
        assertEquals(sets.map { ids(it).size }, engine.taskFilterMatchCounts(tasks, sets, context()))
        assertEquals(listOf(1, 3, 1, 1, 1, 1, 2, 1, 0), engine.taskFilterMatchCounts(tasks, sets, context()))
    }

    @Test fun theSorts() = runTest {
        suspend fun order(sort: String) = engine.sortTasks(tasks, sort, "active", noon, london)!!.map { it.text("id") }
        assertEquals(listOf("t1", "t2", "t4", "t3"), order("overdue_first"))
        assertEquals(listOf("t1", "t2", "t4", "t3"), order("due_earliest"))
        assertEquals(listOf("t4", "t2", "t1", "t3"), order("due_latest"))
    }
}
