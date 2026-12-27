package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * Tasks (RULEBOOK §34; web `lib/canonical/tasks*.ts`). iOS: `TaskRulebook` (`Rulebook+Tasks.swift`),
 * `TaskViewingRulebook` (`Rulebook+TaskViewing.swift`), `TaskAssignmentRulebook` and `TaskPeopleRulebook`. Kotlin only
 * passes inputs and returns answers; a null answer means the engine had no answer (the screen says "Couldn't load the
 * rules — try again").
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asStrings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.asInt(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun ms(value: Long) = JsonPrimitive(value.toDouble())

/**
 * `liveCollection(id)`: the rulebook's register of what each screen listens to (`LIVE_COLLECTIONS`), such as
 * `{ id: "tasks", path: "organizations/{orgId}/tasks", listen: true }`. iOS: the register its stores follow.
 */
suspend fun RulebookEngine.liveCollection(id: String): JsonObject? =
    call("liveCollection", args(JsonPrimitive(id)), memo = true).valueOrNull() as? JsonObject

/**
 * `parseTaskDocument(id, data, { timeZone })` for every stored task; a document the reader rejects is left out.
 * iOS: `FirebaseBackend.projectTask(documentId:data:)`.
 */
suspend fun RulebookEngine.parseTasks(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? =
    readEach("parseTaskDocument", documents, listOf(JsonObject(mapOf("timeZone" to JsonPrimitive(timeZone)))), leaveOutOdd = true)

/**
 * A read task (`parseTaskDocument`) in the shape the §34 rules read: the reader's `dueDateMs`, `completedAtMs` and
 * `updatedAtMs` under the rules' `dueDate`, `completedAt` and `updatedAt`. A field mapping, as iOS `TaskRulebook.row`.
 */
fun taskRuleRow(task: JsonObject): JsonObject = JsonObject(task + mapOf(
    "dueDate" to (task["dueDateMs"] ?: JsonNull),
    "completedAt" to (task["completedAtMs"] ?: JsonNull),
    "updatedAt" to (task["updatedAtMs"] ?: JsonNull),
    "createdAt" to (task["createdAtMs"] ?: JsonNull),
))

/** `visibleTasksForViewer(input)`: the tasks this viewer may see. iOS: `TaskViewingRulebook.visibleTasks`. */
suspend fun RulebookEngine.visibleTasksForViewer(input: JsonObject): List<JsonObject>? =
    call("visibleTasksForViewer", args(input)).valueOrNull().objects()

/** `tasksAssignedToViewer(input)`: the tasks assigned to the viewer. iOS: `TaskAssignmentRulebook.assignedTasks`. */
suspend fun RulebookEngine.tasksAssignedToViewer(input: JsonObject): List<JsonObject>? =
    call("tasksAssignedToViewer", args(input)).valueOrNull().objects()

/**
 * `taskTabKeys(task, nowMs, timeZone)` for many tasks in trips of [READ_EACH_PER_TRIP] ([batchInTrips]), by task id.
 * Null when any answer is missing. iOS: `TaskRulebook.tabs(for:)`.
 */
suspend fun RulebookEngine.taskTabKeys(tasks: List<JsonObject>, nowMs: Long, timeZone: String): Map<String, List<String>>? {
    if (tasks.isEmpty()) return emptyMap()
    val answers = batchInTrips(tasks.map { RuleCall("taskTabKeys", args(taskRuleRow(it), ms(nowMs), JsonPrimitive(timeZone))) })
    return tasks.mapIndexed { i, task ->
        (task["id"].asText() ?: return null) to (answers[i].valueOrNull().asStrings() ?: return null)
    }.toMap()
}

/** `taskTabCounts(tasks, nowMs, timeZone)`: `{ active, overdue, completed }`. iOS: `TaskRulebook.tabCounts`. */
suspend fun RulebookEngine.taskTabCounts(tasks: List<JsonObject>, nowMs: Long, timeZone: String): Map<String, Int>? {
    val row = call("taskTabCounts", args(JsonArray(tasks.map(::taskRuleRow)), ms(nowMs), JsonPrimitive(timeZone)))
        .valueOrNull() as? JsonObject ?: return null
    return row.mapValues { (_, v) -> v.asInt() ?: return null }
}

/** `sortTasksForTab(tasks, tab, nowMs, timeZone)`: the given tasks in the tab's order. iOS: `TaskRulebook.sorted`. */
suspend fun RulebookEngine.sortTasksForTab(tasks: List<JsonObject>, tab: String, nowMs: Long, timeZone: String): List<JsonObject>? {
    if (tasks.size < 2) return tasks
    val ids = call("sortTasksForTab", args(JsonArray(tasks.map(::taskRuleRow)), JsonPrimitive(tab), ms(nowMs), JsonPrimitive(timeZone)))
        .valueOrNull().objects()?.map { it["id"].asText() ?: return null } ?: return null
    val byId = tasks.associateBy { it["id"].asText() }
    val ordered = ids.mapNotNull { byId[it] }
    return ordered.takeIf { it.size == tasks.size }
}

/** `filterTasks(tasks, filters, context)`. iOS: `TaskViewingRulebook.filter` (a job's page passes its job as the filter). */
suspend fun RulebookEngine.filterTasks(tasks: List<JsonObject>, filters: JsonObject, context: JsonObject): List<JsonObject>? =
    tasksKeptByFilterAnswer(tasks, call("filterTasks", args(JsonArray(tasks.map(::taskRuleRow)), filters, context)).valueOrNull())

/**
 * `taskSearch(rows, query)` (RULEBOOK 1.169.0 §34, P153): the rows the search box keeps, in the given order. A row is
 * `{ id, title, details, jobNumber, siteName, assigneeNames }`. The tabs' counts are taken before it. iOS: none yet
 * (`TasksDetailView` and `ProjectDetailView` match in Swift).
 */
suspend fun RulebookEngine.taskSearch(rows: List<JsonObject>, query: String): List<JsonObject>? =
    call("taskSearch", args(JsonArray(rows), JsonPrimitive(query))).valueOrNull().objects()

/**
 * The one reader of a `filterTasks` answer (known issue #123), used by [filterTasks] and [taskFilterMatchCounts]: the
 * tasks of [tasks] whose `id` is among the answered rows' ids, in [tasks] order. Null when there is no answer, the answer
 * is not a list of rows, or any answered row has no text `id`. Reads the answer only: it decides nothing.
 */
internal fun tasksKeptByFilterAnswer(tasks: List<JsonObject>, answer: JsonElement?): List<JsonObject>? {
    val ids = answer.objects()?.map { it["id"].asText() ?: return null } ?: return null
    val keep = ids.toSet()
    return tasks.filter { it["id"].asText() in keep }
}

/** `taskAccess(role, { isAssignee })`: `{ seesEveryone, canCreate, canEdit, canDelete, canAct }`. iOS: `TaskRulebook.access`. */
suspend fun RulebookEngine.taskAccess(role: JsonObject, isAssignee: Boolean = false): Map<String, Boolean>? {
    val row = call("taskAccess", args(role, JsonObject(mapOf("isAssignee" to JsonPrimitive(isAssignee))))).valueOrNull() as? JsonObject
        ?: return null
    return row.mapValues { (_, v) -> v.asBool() ?: return null }
}

/** `taskScopeFor(role, remembered)`: `mine` or `everyone`. iOS: `TaskRulebook.scope`. */
suspend fun RulebookEngine.taskScopeFor(role: JsonObject, remembered: String?): String? =
    call("taskScopeFor", args(role, remembered?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().asText()

/** A `{ key, label }` list constant (`TASK_TABS`, `TASK_SCOPES`, `DEADLINE_TABS`, `DEADLINE_GROUPS`), in order. */
suspend fun RulebookEngine.keyLabelList(name: String): List<Pair<String, String>>? =
    (constant(name).valueOrNull() as? JsonArray)?.map { raw ->
        val row = raw as? JsonObject ?: return null
        (row["key"].asText() ?: return null) to (row["label"].asText() ?: return null)
    }

/** One task's words, all from the rulebook (iOS `TaskRulebook.statusLabel`, `priorityLabel`, `priorityTone`, `dueText`). */
data class TaskWords(
    /** `taskStatusLabel`: "To do", "In progress", "Completed". */
    val statusLabel: String,
    /** `taskStatusTone`. */
    val statusTone: String,
    /** `taskPriorityLabel`: Low / Normal / High / Urgent. */
    val priorityLabel: String,
    /** `taskPriorityTone`: grey, blue, amber, red. */
    val priorityTone: String,
    /** `taskDueLabel`: `{ label, secondary, tone, overdue }`. */
    val dueLabel: String,
    val dueSecondary: String?,
    val dueTone: String,
    val overdue: Boolean,
    /** `taskCompleteStep`: `{ total, done }` of the checklist. */
    val checklistTotal: Int,
    val checklistDone: Int,
)

/** [TaskWords] for many tasks (six calls each) in trips of [READ_EACH_PER_TRIP] calls ([batchInTrips]), by task id. Null when any answer is missing. */
suspend fun RulebookEngine.taskWords(tasks: List<JsonObject>, nowMs: Long, timeZone: String): Map<String, TaskWords>? {
    if (tasks.isEmpty()) return emptyMap()
    val per = 6
    val calls = tasks.flatMap { task ->
        val status = task["status"] ?: JsonNull
        val priority = task["priority"] ?: JsonNull
        listOf(
            RuleCall("taskStatusLabel", args(status)),
            RuleCall("taskStatusTone", args(status)),
            RuleCall("taskPriorityLabel", args(priority)),
            RuleCall("taskPriorityTone", args(priority)),
            RuleCall("taskDueLabel", args(taskRuleRow(task), ms(nowMs), JsonPrimitive(timeZone))),
            RuleCall("taskCompleteStep", args(task)),
        )
    }
    val answers = batchInTrips(calls)
    return tasks.mapIndexed { i, task ->
        val a = answers.subList(i * per, i * per + per).map { it.valueOrNull() }
        val due = a[4] as? JsonObject ?: return null
        val step = a[5] as? JsonObject ?: return null
        (task["id"].asText() ?: return null) to TaskWords(
            statusLabel = a[0].asText() ?: return null,
            statusTone = a[1].asText() ?: return null,
            priorityLabel = a[2].asText() ?: return null,
            priorityTone = a[3].asText() ?: return null,
            dueLabel = due["label"].asText() ?: return null,
            dueSecondary = due["secondary"].asText(),
            dueTone = due["tone"].asText() ?: return null,
            overdue = due["overdue"].asBool() ?: return null,
            checklistTotal = step["total"].asInt() ?: return null,
            checklistDone = step["done"].asInt() ?: return null,
        )
    }.toMap()
}

/** `taskPersonKeys({ managers, operatives, roster }).keys`: lower-case id → one key per person. iOS: `TaskViewingRulebook.personKeys`. */
suspend fun RulebookEngine.taskPersonKeys(input: JsonObject): Map<String, String>? =
    ((call("taskPersonKeys", args(input)).valueOrNull() as? JsonObject)?.get("keys") as? JsonObject)
        ?.mapValues { (_, v) -> v.asText() ?: return null }

/** The person [id] stands for in [taskPersonKeys]' answer; an id it does not name stands for itself (`taskPersonIndex().keyOf`, iOS `TaskPersonIndex.key`). */
fun Map<String, String>.taskPersonOf(id: String): String = id.trim().lowercase().let { this[it] ?: "id:$it" }

/** `taskAssigneeDisplay(row)`: `{ name, removed }` ("Removed user" when the row is gone). iOS: `TaskRulebook.assigneeDisplay`. */
suspend fun RulebookEngine.taskAssigneeDisplay(rows: List<JsonObject?>): List<Pair<String, Boolean>>? {
    if (rows.isEmpty()) return emptyList()
    return batchInTrips(rows.map { RuleCall("taskAssigneeDisplay", args(it ?: JsonNull)) }).map { answer ->
        val row = answer.valueOrNull() as? JsonObject ?: return null
        (row["name"].asText() ?: return null) to (row["removed"].asBool() ?: return null)
    }
}

/** `taskShortDateText(dayKey)`: "5 Dec". */
suspend fun RulebookEngine.taskShortDateText(dayKey: String): String? =
    call("taskShortDateText", args(JsonPrimitive(dayKey)), memo = true).valueOrNull().asText()

/** `taskItemTicked(task, itemId)` for each checklist item, in order. */
suspend fun RulebookEngine.taskItemsTicked(task: JsonObject, itemIds: List<String>): List<Boolean>? {
    if (itemIds.isEmpty()) return emptyList()
    return batch(itemIds.map { RuleCall("taskItemTicked", args(task, JsonPrimitive(it))) }).map { it.valueOrNull().asBool() ?: return null }
}

/** `jobManagerIds(job)`: every manager id the job names. iOS: `Project.allAssignedManagerIds` through the rulebook. */
suspend fun RulebookEngine.jobManagerIds(job: JsonObject): List<String>? =
    call("jobManagerIds", args(job)).valueOrNull().asStrings()

// MARK: Filters and sorts (RULEBOOK 1.91.0 §34, owner decision B). iOS: `TaskViewingRulebook` (`Rulebook+TaskViewing.swift`).

/** `TaskFilters` ('' = any). iOS: `TaskFilterSet`. A field mapping only: the rulebook reads and checks every value. */
data class TaskFilterSet(
    val projectId: String = "",
    val smallWorksId: String = "",
    val creatorKey: String = "",
    val assigneeKey: String = "",
    val priority: String = "",
    val due: String = "",
) {
    /** iOS `TaskFilterSet.json`: the six keys, each a string. */
    fun json(): JsonObject = JsonObject(mapOf(
        "projectId" to JsonPrimitive(projectId),
        "smallWorksId" to JsonPrimitive(smallWorksId),
        "creatorKey" to JsonPrimitive(creatorKey),
        "assigneeKey" to JsonPrimitive(assigneeKey),
        "priority" to JsonPrimitive(priority),
        "due" to JsonPrimitive(due),
    ))

    companion object {
        /** iOS `TaskFilterSet(json:)`: a key the answer doesn't hold as text reads as ''. Null when [row] isn't an object. */
        fun of(row: JsonElement?): TaskFilterSet? {
            val o = row as? JsonObject ?: return null
            return TaskFilterSet(
                projectId = o["projectId"].asText().orEmpty(),
                smallWorksId = o["smallWorksId"].asText().orEmpty(),
                creatorKey = o["creatorKey"].asText().orEmpty(),
                assigneeKey = o["assigneeKey"].asText().orEmpty(),
                priority = o["priority"].asText().orEmpty(),
                due = o["due"].asText().orEmpty(),
            )
        }
    }
}

/** `TaskFilterOption`: `{ value, label, count }`. iOS: `TaskFilterChoice`. */
data class TaskFilterChoice(val value: String, val label: String, val count: Int)

/** One job New task offers on the Tasks page. [collection]: where it is stored, `projects` or `smallWorks`. [label]: its row, "Project · C123 Station Rd". */
data class NewTaskJob(val id: String, val collection: String, val label: String)

/**
 * `newTaskJobs({ projects, smallWorks })` (1.188.0, point 169): the jobs New task offers on the Tasks page, of those loaded:
 * every live one, the projects first, in the order given. Each job as `parseJobDocument` read it. iOS has New task on a job's
 * page only. Null: no answer.
 */
suspend fun RulebookEngine.newTaskJobs(projects: List<JsonObject>, smallWorks: List<JsonObject>): List<NewTaskJob>? {
    fun rows(jobs: List<JsonObject>) = JsonArray(jobs.map { job -> JsonObject(job.filterKeys { it in NEW_TASK_JOB_KEYS }) })
    val offered = call("newTaskJobs", args(JsonObject(mapOf("projects" to rows(projects), "smallWorks" to rows(smallWorks))))).valueOrNull() as? JsonArray ?: return null
    return offered.map {
        val row = it as? JsonObject ?: return null
        NewTaskJob(
            id = row["id"].asText() ?: return null,
            collection = when (row["kind"].asText()) {
                "project" -> "projects"
                "smallWorks" -> "smallWorks"
                else -> return null
            },
            label = row["label"].asText() ?: return null,
        )
    }
}

private val NEW_TASK_JOB_KEYS = setOf("id", "jobNumber", "siteName", "isLive")

/** `taskFilterOptions` → `{ projects, smallWorks, creators }`. */
data class TaskFilterOptions(
    val projects: List<TaskFilterChoice>,
    val smallWorks: List<TaskFilterChoice>,
    val creators: List<TaskFilterChoice>,
)

/** `TASK_NO_FILTERS`: every filter off (Clear all). iOS: `TaskFilterSet.none`. */
suspend fun RulebookEngine.taskNoFilters(): TaskFilterSet? = TaskFilterSet.of(constant("TASK_NO_FILTERS").valueOrNull())

/**
 * `parseTaskFilters(raw)`: a remembered filter set read back (unknown due values dropped, priority as its token, '' for
 * anything missing). [raw] is the stored object, or null when nothing was stored. iOS: `TaskViewingRulebook.parseFilters`.
 */
suspend fun RulebookEngine.parseTaskFilters(raw: JsonElement?): TaskFilterSet? =
    TaskFilterSet.of(call("parseTaskFilters", args(raw ?: JsonNull), memo = true).valueOrNull())

/**
 * `pruneTaskFilters(filters, { loaded, locations, creators, personKeys })` (1.179.0, P154): [filters] without the jobs and the
 * "Assigned by" that are no longer offered; priority and due stay. [loaded]: the tasks, the jobs, the Managers and Operatives
 * rows and the roster have all come from the server; before that nothing is dropped. [locations] is every job, [creators]
 * [taskFilterOptions]'s. With [personKeys] "Assigned to" is judged too, as on the iPhone and here; without, it stays, as on
 * the website. iOS: `TaskViewingRulebook.pruned` (still in Swift). Null: no answer.
 */
suspend fun RulebookEngine.pruneTaskFilters(
    filters: TaskFilterSet,
    loaded: Boolean,
    locations: List<JsonObject>,
    creators: List<TaskFilterChoice>,
    personKeys: Map<String, String>? = null,
): TaskFilterSet? {
    val offered = JsonObject(buildMap {
        put("loaded", JsonPrimitive(loaded))
        put("locations", JsonArray(locations))
        put("creators", JsonArray(creators.map { JsonObject(mapOf("value" to JsonPrimitive(it.value), "label" to JsonPrimitive(it.label), "count" to JsonPrimitive(it.count))) }))
        if (personKeys != null) put("personKeys", JsonObject(personKeys.mapValues { JsonPrimitive(it.value) }))
    })
    return TaskFilterSet.of(call("pruneTaskFilters", args(filters.json(), offered)).valueOrNull())
}

/** `parseTaskSort(raw)`: a `TASK_SORTS` key, else `TASK_DEFAULT_SORT`. iOS: `TaskViewingRulebook.parseSort`. */
suspend fun RulebookEngine.parseTaskSort(raw: String?): String? =
    call("parseTaskSort", args(raw?.let(::JsonPrimitive) ?: JsonNull), memo = true).valueOrNull().asText()

/** `taskActiveFilterCount(filters)`: the "Filters (n)" number. iOS: `TaskViewingRulebook.activeFilterCount`. */
suspend fun RulebookEngine.taskActiveFilterCount(filters: TaskFilterSet): Int? =
    call("taskActiveFilterCount", args(filters.json()), memo = true).valueOrNull().asInt()

/** `taskSortLabel(key, tab)` ("Most recently completed" for overdue first on Completed). iOS: `TaskViewingRulebook.sortLabel`. */
suspend fun RulebookEngine.taskSortLabel(key: String, tab: String): String? =
    call("taskSortLabel", args(JsonPrimitive(key), JsonPrimitive(tab)), memo = true).valueOrNull().asText()

/** `TASK_SORT_COMPLETED_DEFAULT_LABEL`: overdue first's words on the Completed tab. */
suspend fun RulebookEngine.taskSortCompletedDefaultLabel(): String? = constant("TASK_SORT_COMPLETED_DEFAULT_LABEL").valueOrNull().asText()

/**
 * The sort menu for [tabs]: `TASK_SORTS` keys in order, each with `taskSortLabel(key, tab)`, by tab, in one trip.
 * iOS: `TaskViewingRulebook.sortChoices(tab:)`.
 */
suspend fun RulebookEngine.taskSortChoices(tabs: List<String>): Map<String, List<Pair<String, String>>>? {
    val keys = keyLabelList("TASK_SORTS")?.map { it.first } ?: return null
    if (tabs.isEmpty()) return emptyMap()
    val answers = batch(tabs.flatMap { tab -> keys.map { RuleCall("taskSortLabel", args(JsonPrimitive(it), JsonPrimitive(tab))) } })
    return tabs.mapIndexed { t, tab ->
        tab to keys.mapIndexed { k, key -> key to (answers[t * keys.size + k].valueOrNull().asText() ?: return null) }
    }.toMap()
}

/** `TASK_DUE_FILTERS`: `(key, label)` in order (Overdue, Due today, Next 7 days, No due date). iOS: `TaskViewingRulebook.dueFilterChoices`. */
suspend fun RulebookEngine.taskDueFilterChoices(): List<Pair<String, String>>? = keyLabelList("TASK_DUE_FILTERS")

/**
 * The priority filter's choices: each `TASK_PRIORITY_OPTIONS` token (the stored value, `Low` … `Urgent`) with its
 * `taskPriorityLabel`. iOS: `ProjectTask.Priority.allCases` with `TaskRulebook.priorityLabel` (`TaskFilterSheet`).
 */
suspend fun RulebookEngine.taskPriorityFilterChoices(): List<Pair<String, String>>? {
    val tokens = (constant("TASK_PRIORITY_OPTIONS").valueOrNull() as? JsonArray)?.map { (it as? JsonObject)?.get("token").asText() ?: return null }
        ?: return null
    if (tokens.isEmpty()) return emptyList()
    return tokens.zip(batch(tokens.map { RuleCall("taskPriorityLabel", args(JsonPrimitive(it))) })).map { (token, answer) ->
        token to (answer.valueOrNull().asText() ?: return null)
    }
}

/**
 * `taskFilterOptions({ tasks, locations, personKeys, roster })`: the projects, small works and creators the filters
 * offer, with counts over [tasks]. iOS: `TaskViewingRulebook.filterOptions`.
 */
suspend fun RulebookEngine.taskFilterOptions(
    tasks: List<JsonObject>,
    locations: List<JsonObject>,
    personKeys: Map<String, String>,
    roster: List<JsonObject>,
): TaskFilterOptions? {
    val input = JsonObject(mapOf(
        "tasks" to JsonArray(tasks.map(::taskRuleRow)),
        "locations" to JsonArray(locations),
        "personKeys" to JsonObject(personKeys.mapValues { JsonPrimitive(it.value) }),
        "roster" to JsonArray(roster),
    ))
    val answer = call("taskFilterOptions", args(input)).valueOrNull() as? JsonObject ?: return null
    fun choices(key: String): List<TaskFilterChoice>? = answer[key].objects()?.mapNotNull { row ->
        val value = row["value"].asText()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        TaskFilterChoice(value, row["label"].asText() ?: value, row["count"].asInt() ?: 0)
    }
    return TaskFilterOptions(choices("projects") ?: return null, choices("smallWorks") ?: return null, choices("creators") ?: return null)
}

/**
 * How many of [tasks] each filter set in [filters] keeps: `filterTasks(tasks, filters, context)` per set (the "Assigned
 * to" choices' counts). Each count is the number of tasks [filterTasks] would then show, read with the same
 * [tasksKeptByFilterAnswer] (known issue #123), so a count is always what the filter then shows. Every call carries every
 * task row and the context, so as many go per trip as keep that under [SHARED_ARGUMENT_CHARS_PER_TRIP] ([batchInTrips],
 * [tripSizeCarrying]). Null when any answer is missing or unreadable (a row without a text `id`): no counts at all.
 */
suspend fun RulebookEngine.taskFilterMatchCounts(tasks: List<JsonObject>, filters: List<TaskFilterSet>, context: JsonObject): List<Int>? {
    if (filters.isEmpty()) return emptyList()
    val rows = JsonArray(tasks.map(::taskRuleRow))
    val answers = batchInTrips(filters.map { RuleCall("filterTasks", args(rows, it.json(), context)) }, TripSize.carrying(rows, context))
    if (answers.size != filters.size) return null
    return answers.map { tasksKeptByFilterAnswer(tasks, it.valueOrNull())?.size ?: return null }
}

/**
 * `sortTasks(tasks, sort, tab, nowMs, timeZone)`: the given tasks in the chosen order (`overdue_first` is the 1.89.0
 * tab order, `sortTasksForTab`). iOS: `TaskViewingRulebook.sort`. Null when the engine had no answer or lost a task.
 */
suspend fun RulebookEngine.sortTasks(tasks: List<JsonObject>, sort: String, tab: String, nowMs: Long, timeZone: String): List<JsonObject>? {
    if (tasks.size < 2) return tasks
    val ids = call("sortTasks", args(JsonArray(tasks.map(::taskRuleRow)), JsonPrimitive(sort), JsonPrimitive(tab), ms(nowMs), JsonPrimitive(timeZone)))
        .valueOrNull().objects()?.map { it["id"].asText() ?: return null } ?: return null
    val byId = tasks.associateBy { it["id"].asText() }
    val ordered = ids.mapNotNull { byId[it] }
    return ordered.takeIf { it.size == tasks.size }
}
