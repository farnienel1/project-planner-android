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
    readEach("parseTaskDocument", documents, listOf(JsonObject(mapOf("timeZone" to JsonPrimitive(timeZone)))))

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

/** `taskTabKeys(task, nowMs, timeZone)` for many tasks in one trip, by task id. iOS: `TaskRulebook.tabs(for:)`. */
suspend fun RulebookEngine.taskTabKeys(tasks: List<JsonObject>, nowMs: Long, timeZone: String): Map<String, List<String>>? {
    if (tasks.isEmpty()) return emptyMap()
    val answers = tasks.chunked(READ_EACH_PER_TRIP).flatMap { part ->
        batch(part.map { RuleCall("taskTabKeys", args(taskRuleRow(it), ms(nowMs), JsonPrimitive(timeZone))) })
    }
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
suspend fun RulebookEngine.filterTasks(tasks: List<JsonObject>, filters: JsonObject, context: JsonObject): List<JsonObject>? {
    val ids = call("filterTasks", args(JsonArray(tasks.map(::taskRuleRow)), filters, context)).valueOrNull().objects()
        ?.map { it["id"].asText() ?: return null } ?: return null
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

/** [TaskWords] for many tasks in one trip, by task id. Null when any answer is missing. */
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
    val answers = calls.chunked(READ_EACH_PER_TRIP).flatMap { batch(it) }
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

/** `taskAssigneeDisplay(row)`: `{ name, removed }` ("Removed user" when the row is gone). iOS: `TaskRulebook.assigneeDisplay`. */
suspend fun RulebookEngine.taskAssigneeDisplay(rows: List<JsonObject?>): List<Pair<String, Boolean>>? {
    if (rows.isEmpty()) return emptyList()
    return batch(rows.map { RuleCall("taskAssigneeDisplay", args(it ?: JsonNull)) }).map { answer ->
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
