package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * Task writes (RULEBOOK §23 "Task completion", §34 "Actions", "Edit", "Complete step", "Form", "Assignee pickers";
 * web `lib/canonical/taskRules.ts`, `projectTasks.ts`, `taskViewing.ts`). iOS: `TaskRulebook` (`Rulebook+Tasks.swift`:
 * `applyingStatus`, `actionStatus`, `editStatus`, `editStatusOptions`, `copy`), `TaskViewingRulebook.assigneeCandidates`
 * and `FirebaseBackend.projectTaskFields` / `saveProjectTask` (`taskFields`, `taskWriteFields`). Kotlin passes inputs and
 * returns answers; null means the engine had no answer (the screen says "Couldn't load the rules — try again").
 */

private fun twArgs(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.twText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.twTexts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.twInt(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()

private fun JsonElement?.twBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun twStrings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

/**
 * `taskFields(input)`: a task's stored fields from the task as the form holds it (status and priority normalised, empty
 * lists as null, items without an id or title dropped, `createdBy` / `createdByUserId` / `createdAt` / `organizationId`
 * only when given). iOS: `FirebaseBackend.projectTaskFields` → `CanonicalBusinessEngine.taskFields`.
 */
suspend fun RulebookEngine.taskFields(input: JsonObject): JsonObject? =
    call("taskFields", twArgs(input)).valueOrNull() as? JsonObject

/**
 * `taskWriteFields(before, next)`: the `{ set, remove }` partial write ([before] null for a new task, else the stored
 * document): assignee id with its list, completion by with at, and items with their ticks are written together;
 * `createdAt`, `createdBy`, `createdByUserId` and `organizationId` are never rewritten. iOS: `saveProjectTask` →
 * `writeOperationsDocument(writeFields: "taskWriteFields")`. The raw answer; `RulebookWrite.fromAnswer` reads it.
 */
suspend fun RulebookEngine.taskWriteFields(before: JsonObject?, next: JsonObject): JsonElement? =
    call("taskWriteFields", twArgs(before ?: JsonNull, next)).valueOrNull()

/**
 * [taskEditFields]: the fields for [taskWriteFields] (its `next`), and what the person is told in place of "Changes saved"
 * (null: nothing). [refusal] (1.190.0, point 38): they completed a task whose checklist changed meanwhile and is not all
 * ticked; nothing is written, and these words are said.
 */
data class TaskEditAnswer(val fields: JsonObject, val message: String?, val refusal: String? = null)

/**
 * `taskEditFields({ stored, opened, next })` → `{ fields, message, refusal? }` (RULEBOOK §34 "Two people on one task", 1.174.0): the
 * save of one task two people have open. Only what this person changed since their screen opened is in `fields`, laid over
 * the task as it is [stored] now; [opened] and [next] are [taskFields] of the task as the screen opened it and as they save
 * it. iOS: `taskEditFields(stored:opened:next:)` beside `taskFields`, the name web's v1.174.0 note proposes (iOS main has
 * no wrapper yet).
 */
suspend fun RulebookEngine.taskEditFields(stored: JsonObject, opened: JsonObject, next: JsonObject): TaskEditAnswer? {
    val answer = call("taskEditFields", twArgs(JsonObject(mapOf("stored" to stored, "opened" to opened, "next" to next)))).valueOrNull() as? JsonObject ?: return null
    val fields = answer["fields"] as? JsonObject ?: return null
    fun words(name: String): TextOrNone? = when (val value = answer[name]) {
        null, JsonNull -> TextOrNone(null)
        else -> value.twText()?.let { TextOrNone(it) }
    }
    return TaskEditAnswer(fields, (words("message") ?: return null).text, (words("refusal") ?: return null).text)
}

/**
 * `taskStatusChangeFields(task, status, { completedBy, now })` → `{ status, completedAt, completedBy }` (RULEBOOK §23:
 * kept when the task is already completed, set on completing, null for any other status). [task] carries the stored
 * `completedAt` / `completedBy`; [now] is passed through as given (a token the writer swaps for a Timestamp). iOS:
 * `TaskRulebook.applyingStatus`.
 */
suspend fun RulebookEngine.taskStatusChangeFields(task: JsonObject, status: String, completedBy: String, now: JsonElement): JsonObject? =
    call(
        "taskStatusChangeFields",
        twArgs(task, JsonPrimitive(status), JsonObject(mapOf("completedBy" to JsonPrimitive(completedBy), "now" to now))),
    ).valueOrNull() as? JsonObject

/** `taskActions(status)` → `{ primary, available }` (start / complete / reopen). iOS: `TaskRulebook.actions`. */
data class TaskActions(val primary: String, val available: List<String>)

suspend fun RulebookEngine.taskActions(status: String): TaskActions? {
    val row = call("taskActions", twArgs(JsonPrimitive(status)), memo = true).valueOrNull() as? JsonObject ?: return null
    return TaskActions(row["primary"].twText() ?: return null, row["available"].twTexts() ?: return null)
}

/** `taskActionStatus(action)`: the stored status an action moves to (Reopen → In Progress). iOS: `TaskRulebook.actionStatus`. */
suspend fun RulebookEngine.taskActionStatus(action: String): String? =
    call("taskActionStatus", twArgs(JsonPrimitive(action)), memo = true).valueOrNull().twText()

/** `TASK_ACTION_LABELS[action]`: "Start", "Complete", "Reopen". iOS: `TaskRulebook.actionLabel`. */
suspend fun RulebookEngine.taskActionLabels(): Map<String, String>? =
    (constant("TASK_ACTION_LABELS").valueOrNull() as? JsonObject)?.mapValues { (_, v) -> v.twText() ?: return null }

/** `taskEditStatus(stored, chosen)`: a completed task keeps Completed; else the chosen status Edit offers. iOS: `TaskRulebook.editStatus`. */
suspend fun RulebookEngine.taskEditStatus(stored: String, chosen: String): String? =
    call("taskEditStatus", twArgs(JsonPrimitive(stored), JsonPrimitive(chosen)), memo = true).valueOrNull().twText()

/** `TASK_EDIT_STATUS_OPTIONS`: To Do and In Progress. iOS: `TaskRulebook.editStatusOptions`. */
suspend fun RulebookEngine.taskEditStatusOptions(): List<String>? = constant("TASK_EDIT_STATUS_OPTIONS").valueOrNull().twTexts()

/** `TASK_DEFAULT_PRIORITY` ("Normal"). */
suspend fun RulebookEngine.taskDefaultPriority(): String? = constant("TASK_DEFAULT_PRIORITY").valueOrNull().twText()

/**
 * `taskChecklistAfterEdit({ items, completedItemIds })`: the ticks kept after an edit (every tick of an item still on
 * the checklist, and the old iPhone title row's id). iOS: `TaskRulebook.checklistAfterEdit`.
 */
suspend fun RulebookEngine.taskChecklistAfterEdit(items: List<JsonObject>, completedItemIds: List<String>): List<String>? =
    call(
        "taskChecklistAfterEdit",
        twArgs(JsonObject(mapOf("items" to JsonArray(items), "completedItemIds" to twStrings(completedItemIds)))),
    ).valueOrNull().twTexts()

/** `taskToggleChecklistItem(completedItemIds, itemId)`: the ticks after one tap (ids without case). iOS: `TaskRulebook.toggle`. */
suspend fun RulebookEngine.taskToggleChecklistItem(completedItemIds: List<String>, itemId: String): List<String>? =
    call("taskToggleChecklistItem", twArgs(twStrings(completedItemIds), JsonPrimitive(itemId))).valueOrNull().twTexts()

/** `taskCompleteStep({ items, completedItemIds })` in full. iOS: `TaskRulebook.completeStep`. */
data class TaskCompleteStep(
    val total: Int,
    val done: Int,
    val remaining: Int,
    val completeEnabled: Boolean,
    val saveProgressEnabled: Boolean,
    /** "Tick 2 more to complete"; null when nothing is left. */
    val hint: String?,
    val showChecklist: Boolean,
)

suspend fun RulebookEngine.taskCompleteStep(items: List<JsonObject>, completedItemIds: List<String>): TaskCompleteStep? {
    val row = call(
        "taskCompleteStep",
        twArgs(JsonObject(mapOf("items" to JsonArray(items), "completedItemIds" to twStrings(completedItemIds)))),
    ).valueOrNull() as? JsonObject ?: return null
    return TaskCompleteStep(
        total = row["total"].twInt() ?: return null,
        done = row["done"].twInt() ?: return null,
        remaining = row["remaining"].twInt() ?: return null,
        completeEnabled = row["completeEnabled"].twBool() ?: return null,
        saveProgressEnabled = row["saveProgressEnabled"].twBool() ?: return null,
        hint = row["hint"].twText(),
        showChecklist = row["showChecklist"].twBool() ?: return null,
    )
}

/**
 * `taskFormErrors({ title, locationId, assigneeCount, dueDate, checklistCount })`: each error under its field key
 * (`title`, `location`, `assignees`, `dueDate`, `checklist`); empty when the form may be saved. iOS / web: the form's
 * field errors (`TASK_FORM_ORDER`).
 */
suspend fun RulebookEngine.taskFormErrors(
    title: String,
    locationId: String,
    assigneeCount: Int,
    dueDayKey: String?,
    checklistCount: Int,
): Map<String, String>? {
    val draft = JsonObject(mapOf(
        "title" to JsonPrimitive(title),
        "locationId" to JsonPrimitive(locationId),
        "assigneeCount" to JsonPrimitive(assigneeCount),
        "dueDate" to (dueDayKey?.let(::JsonPrimitive) ?: JsonNull),
        "checklistCount" to JsonPrimitive(checklistCount),
    ))
    val row = call("taskFormErrors", twArgs(draft)).valueOrNull() as? JsonObject ?: return null
    return row.mapValues { (_, v) -> v.twText() ?: return null }
}

/** `TASK_FIELD_LIMITS`: `titleMax`, `descriptionMax`, `checklistMaxItems`, `itemMax`, `completionNotesMax`. */
suspend fun RulebookEngine.taskFieldLimits(): Map<String, Int>? =
    (constant("TASK_FIELD_LIMITS").valueOrNull() as? JsonObject)?.mapValues { (_, v) -> v.twInt() ?: return null }

/** `taskAssigneeCandidates` → the row ids a picker offers and the rows whose person is gone (lower case). */
data class TaskAssigneeCandidates(val managerIds: List<String>, val operativeIds: List<String>, val goneIds: List<String>)

/**
 * `taskAssigneeCandidates({ managers, operatives, roster })`: current people only (RULEBOOK 1.91.0 §34). iOS:
 * `TaskViewingRulebook.assigneeCandidates`.
 */
suspend fun RulebookEngine.taskAssigneeCandidates(managers: List<JsonObject>, operatives: List<JsonObject>, roster: List<JsonObject>): TaskAssigneeCandidates? {
    val input = JsonObject(mapOf("managers" to JsonArray(managers), "operatives" to JsonArray(operatives), "roster" to JsonArray(roster)))
    val row = call("taskAssigneeCandidates", twArgs(input)).valueOrNull() as? JsonObject ?: return null
    return TaskAssigneeCandidates(
        managerIds = row["managerIds"].twTexts() ?: return null,
        operativeIds = row["operativeIds"].twTexts() ?: return null,
        goneIds = row["goneIds"].twTexts() ?: return null,
    )
}

/**
 * `TASK_COPY[group][key]` filled with `taskCopyText(template, values)` ("Delete {title}?"). Null when the rulebook has
 * no such text. iOS: `TaskRulebook.copy(group, key, values:)`.
 */
suspend fun RulebookEngine.taskCopy(group: String, key: String, values: Map<String, String> = emptyMap()): String? {
    val copy = constant("TASK_COPY").valueOrNull() as? JsonObject ?: return null
    val template = (copy[group] as? JsonObject)?.get(key).twText() ?: return null
    if (values.isEmpty()) return template
    val filled = JsonObject(values.mapValues { JsonPrimitive(it.value) })
    return call("taskCopyText", twArgs(JsonPrimitive(template), filled), memo = true).valueOrNull().twText()
}

/** What a list says when it has no tasks: its title and the line under it. */
data class TaskEmptyWords(val title: String, val body: String) {
    companion object {
        const val ACTIVE_MINE = "active_mine"
        const val ACTIVE_EVERYONE = "active_everyone"
        const val OVERDUE = "overdue"
        const val COMPLETED = "completed"
        val KEYS = listOf(ACTIVE_MINE, ACTIVE_EVERYONE, OVERDUE, COMPLETED)

        /** The key of the empty list on [tab] (web `TaskList`'s empty words): only Active tells the person's own tasks from everyone's. */
        fun key(tab: String, mine: Boolean): String = when (tab) {
            OVERDUE, COMPLETED -> tab
            else -> if (mine) ACTIVE_MINE else ACTIVE_EVERYONE
        }
    }
}

/**
 * `TASK_COPY.empty.search`: what a list says when the words typed match no task, its title filled with [query]
 * (`taskCopyText`: "No tasks match "gate""), as web's `TaskList`.
 */
suspend fun RulebookEngine.taskNoMatchWords(query: String): TaskEmptyWords? {
    val copy = constant("TASK_COPY").valueOrNull() as? JsonObject ?: return null
    val words = (copy["empty"] as? JsonObject)?.get("search") as? JsonObject ?: return null
    val title = words["title"].twText() ?: return null
    val filled = call("taskCopyText", twArgs(JsonPrimitive(title), JsonObject(mapOf("query" to JsonPrimitive(query))))).valueOrNull().twText()
    return TaskEmptyWords(filled ?: return null, words["body"].twText() ?: return null)
}

/** What an empty list says by `TASK_COPY.empty`'s own keys ([TaskEmptyWords.KEYS]); null when any is missing. */
suspend fun RulebookEngine.taskEmptyWords(): Map<String, TaskEmptyWords>? {
    val empty = (constant("TASK_COPY").valueOrNull() as? JsonObject)?.get("empty") as? JsonObject ?: return null
    return TaskEmptyWords.KEYS.associateWith { key ->
        val words = empty[key] as? JsonObject ?: return null
        TaskEmptyWords(words["title"].twText() ?: return null, words["body"].twText() ?: return null)
    }
}

/** The whole `TASK_COPY` group [group] (`form`, `complete`, `detail`, `delete`, `toasts`, `errors`), each key with its text. */
suspend fun RulebookEngine.taskCopyGroup(group: String): Map<String, String>? {
    val copy = constant("TASK_COPY").valueOrNull() as? JsonObject ?: return null
    val texts = copy[group] as? JsonObject ?: return null
    return texts.mapNotNull { (k, v) -> v.twText()?.let { k to it } }.toMap()
}

/**
 * `jobTaskLimitError(jobId, tasks)`: New task's refusal when the job already holds `JOB_TASK_LIMIT` (500) tasks,
 * completed ones included ("Task limit reached. Please delete the first 50 completed tasks to clear some space."); the
 * answer's value is null when the task may be added. [tasks] is every task of the organisation, never only the visible
 * ones (RULEBOOK §34, P209). An edit is never refused. iOS: none yet (`ProjectTaskStore.addTask` counts in Swift).
 */
suspend fun RulebookEngine.jobTaskLimitError(jobId: String, tasks: List<JsonObject>): Maybe<String>? {
    val answer = call("jobTaskLimitError", twArgs(JsonPrimitive(jobId), JsonArray(tasks))).valueOrNull() ?: return null
    if (answer is JsonNull) return Maybe(null)
    return Maybe(answer.twText() ?: return null)
}

/** `JOB_TASK_LIMIT`: how many tasks a project or small works may hold (500). */
suspend fun RulebookEngine.jobTaskLimit(): Int? = constant("JOB_TASK_LIMIT").valueOrNull().twInt()

// MARK: - Who is told

/**
 * `taskCreatedNotices({ task, actor, roster, operatives, managers })` (P239): "New Task Assigned", one row per assignee's
 * account, never the person who created it: `{ id, title, message, dayKey, relatedId, recipientUserId }`. [task] is the task
 * as saved with its `id`; [actor] and [roster] are `users` rows, [operatives] and [managers] the rows it is assigned to.
 * iOS words and addresses it in `NotificationService.notifyTaskCreated`.
 */
suspend fun RulebookEngine.taskCreatedNotices(
    task: JsonObject,
    actor: JsonObject,
    roster: List<JsonObject>,
    operatives: List<JsonObject>,
    managers: List<JsonObject>,
): List<JsonObject>? =
    noticeRows(call("taskCreatedNotices", twArgs(JsonObject(mapOf(
        "task" to JsonObject(task.filterKeys { it in CREATED_TASK_FIELDS }),
        "actor" to actor,
        "roster" to JsonArray(roster),
        "operatives" to JsonArray(operatives),
        "managers" to JsonArray(managers),
    )))).valueOrNull())

/**
 * `taskCompletedNotices({ task, actor, actorName, roster })` (P239): "Task Completed" for the task's creator, never the
 * person who completed it. The name is the task's stored `completedBy`, else [actor]'s. Rows as [taskCreatedNotices].
 * iOS: `NotificationService.notifyTaskCompleted`.
 */
suspend fun RulebookEngine.taskCompletedNotices(task: JsonObject, actor: JsonObject, roster: List<JsonObject>): List<JsonObject>? =
    noticeRows(call("taskCompletedNotices", twArgs(JsonObject(mapOf(
        "task" to JsonObject(task.filterKeys { it in COMPLETED_TASK_FIELDS }),
        "actor" to actor,
        "actorName" to actor,
        "roster" to JsonArray(roster),
    )))).valueOrNull())

private val CREATED_TASK_FIELDS = setOf(
    "id", "title", "createdBy", "createdByUserId", "assignedOperativeId", "assignedOperativeIds", "assignedManagerId", "assignedManagerIds",
)
private val COMPLETED_TASK_FIELDS = setOf("id", "title", "createdBy", "createdByUserId", "completedBy")

private fun noticeRows(value: JsonElement?): List<JsonObject>? = (value as? JsonArray)?.map { it as? JsonObject ?: return null }
