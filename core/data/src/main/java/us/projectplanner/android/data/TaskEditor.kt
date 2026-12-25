package us.projectplanner.android.data

import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.liveCollection
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.parseTasks
import us.projectplanner.android.rulebook.rosterPersonName
import us.projectplanner.android.rulebook.taskAccess
import us.projectplanner.android.rulebook.taskActionStatus
import us.projectplanner.android.rulebook.taskChecklistAfterEdit
import us.projectplanner.android.rulebook.taskCompleteStep
import us.projectplanner.android.rulebook.taskCopy
import us.projectplanner.android.rulebook.taskEditFields
import us.projectplanner.android.rulebook.taskEditStatus
import us.projectplanner.android.rulebook.taskFields
import us.projectplanner.android.rulebook.taskFormErrors
import us.projectplanner.android.rulebook.taskStatusChangeFields
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.taskWriteFields
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import java.util.UUID

/** One checklist row as the form holds it (iOS `ProjectTaskItem`; ids are the row's own, kept on edit). */
@Serializable
data class TaskDraftItem(val id: String, val title: String, val description: String = "")

/**
 * A task as the New / Edit form holds it, as typed (RULEBOOK §34 "Form", `TASK_FORM_ORDER`). The rulebook builds the
 * stored fields (`taskFields`) and checks the form (`taskFormErrors`); nothing here is checked or tidied beyond the
 * text-field trim iOS does.
 *
 * @param locationId the job's stored id (project or small works).
 * @param dueDayKey the organisation day picked (`YYYY-MM-DD`), stored as that day's start in the organisation zone
 *   (`organizationDayStartMs`, as web `dateFromDayKeyInZone`).
 * @param status Edit only: the status chosen from `TASK_EDIT_STATUS_OPTIONS` (`taskEditStatus` decides what is stored).
 */
@Serializable
data class TaskDraft(
    val title: String = "",
    val details: String = "",
    val locationId: String = "",
    val managerIds: List<String> = emptyList(),
    val operativeIds: List<String> = emptyList(),
    val dueDayKey: String? = null,
    val priority: String = "Normal",
    val items: List<TaskDraftItem> = emptyList(),
    val status: String = "To Do",
    /** New task only: the id its files were uploaded under; null makes one. */
    val id: String? = null,
    /** Null: what is attached stays as it is stored. */
    val attachments: TaskAttachments? = null,
    /** Edit only: the ticked lines' ids (web `TaskForm`'s `ticks`); null: as the task was opened. */
    val ticks: List<String>? = null,
) {
    internal val cleanItems: List<TaskDraftItem>
        get() = items.filter { it.title.isNotBlank() }.map { TaskDraftItem(it.id, it.title.trim(), it.description.trim()) }

    internal fun itemsJson(): JsonArray = JsonArray(cleanItems.map { item ->
        JsonObject(mapOf("id" to JsonPrimitive(item.id), "title" to JsonPrimitive(item.title), "description" to JsonPrimitive(item.description)))
    })
}

/** What one task write came to. The screen words each one; none of them is a guess. */
sealed interface TaskSave {
    /** It was sent and nobody can say whether it is stored, so its files must stay where they are. */
    val maybeSaved: Boolean get() = false

    data object Saved : TaskSave

    /** Saved, and the rulebook has something to say in place of "Changes saved" ([message]: `taskEditFields`, a PDF replaced). */
    data class SavedWith(val message: String) : TaskSave

    /** Nothing had changed, so nothing was written (RULEBOOK §1 "Never re-save what you didn't change"). */
    data object NothingToSave : TaskSave

    /** The server did not confirm in time; Firestore holds the write and sends it ("Pending sync"). */
    data object PendingSync : TaskSave

    /** Offline: the rulebook says this is online only ([message]: `OFFLINE_ONLINE_ONLY_MESSAGE`). Nothing was written. */
    data class OnlineOnly(val message: String) : TaskSave

    /** `taskFormErrors` refused the form: each message under its field key. Nothing was written. */
    data class Invalid(val errors: Map<String, String>) : TaskSave

    /**
     * The complete step is not ready (`taskCompleteStep.completeEnabled` false): [hint] is its words. Nothing was written.
     * [task]: the task as it would have been stored (a `parseTaskDocument` row), when a colleague added or unticked a line
     * since the step opened; null: the lines the screen has. [stored]: that row's `items` and `completedItemIds` as they are
     * stored now, and nothing else of it: the next save is judged against these two.
     */
    data class NotReady(val hint: String?, val task: JsonObject? = null, val stored: JsonObject? = null, override val maybeSaved: Boolean = false) : TaskSave

    /** `taskAccess` says no for this person and action. Nothing was written. */
    data object NotAllowed : TaskSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : TaskSave

    /** [RulesUnavailable] on a second try, after a first one was sent whose answer was lost: that one may be stored. */
    data object RulesUnavailableMaybeSaved : TaskSave {
        override val maybeSaved: Boolean get() = true
    }

    /** The server refused it, or it could not be sent ([message]: `TASK_COPY.errors`, or the rulebook's "deleted elsewhere"). */
    data class Failed(val message: String, override val maybeSaved: Boolean = false) : TaskSave
}

/**
 * The task screens' view of [TaskEditor], so their controllers are tested with a fake. `opened` is the task as this
 * person's screen opened it (a `parseTaskDocument` row): only what differs from it is their change (`taskEditFields`).
 */
interface TaskEditing {
    /** The phone's connection: [blocked] is asked again when it changes. */
    val connection: StateFlow<Boolean>
    suspend fun blocked(): TaskSave?
    /** Why the form can't be saved as it is, asked before its files go up; null: go on. */
    suspend fun formRefusal(session: Session, draft: TaskDraft, creating: Boolean): TaskSave? = null
    suspend fun create(session: Session, draft: TaskDraft): TaskSave
    suspend fun update(session: Session, opened: JsonObject, draft: TaskDraft): TaskSave
    /** Start or Reopen (`taskActions`), one tap. */
    suspend fun act(session: Session, opened: JsonObject, action: String, isAssignee: Boolean): TaskSave
    /** The complete step's "Complete task": the ticks, the notes, the new proof and Completed. */
    suspend fun complete(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof = TaskProof()): TaskSave
    /** The complete step's "Save progress": the ticks, the notes and the new proof, never the status. */
    suspend fun saveProgress(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof = TaskProof()): TaskSave
    suspend fun delete(session: Session, taskId: String): TaskSave
}

/**
 * The task writes (parity A42; iOS `ProjectTaskStore.addTask` / `updateTaskReportingError` / `deleteTaskReportingError`
 * → `FirebaseBackend.saveProjectTask` / `deleteProjectTask`): New task, Edit task, Start / Complete / Reopen, Save
 * progress and Delete, each on one document `organizations/{orgId}/tasks/{id}` (the rulebook's listen register,
 * `liveCollection("tasks")`).
 *
 * - **Who** (RULEBOOK §34 "Who may do what"): `taskAccess(taskViewerRole(users/{uid}), { isAssignee })` before every
 *   write — `canCreate`, `canEdit`, `canAct` (Start, Complete, Reopen, Save progress) and `canDelete`; never a Kotlin
 *   role check.
 * - **Offline**: `offlineAvailability('tasks.save')`. Tasks are not in the rulebook's `OFFLINE_ACTIONS`, so it answers
 *   `onlineOnly` and Android is online only (iOS writes them offline through its own queue: known issue #154).
 * - **New task**: `taskFormErrors`, then `taskFields` (with `createdBy` / `createdByUserId`, `organizationId`, status To
 *   Do) and `taskWriteFields(null, fields).set` written whole on a new id ([FirestoreWriter.create]) with
 *   `writeMetadataFields(uid, 'android')`.
 * - **Edit, Start, Complete, Reopen, Save progress** ([save]; RULEBOOK §34 "Two people on one task", web
 *   `taskStore.saveTask`): one transaction that reads the task as it is stored now, asks `taskEditFields({ stored, opened,
 *   next })` and writes `taskWriteFields(stored, fields)`, a partial update with the write metadata. `opened` is the task
 *   as the person's screen opened it, `next` the same task with their change on it, both through `taskFields`: what a
 *   colleague saved meanwhile stays, and a task they completed stays completed by them. A missing document is refused
 *   with `EDIT_OF_MISSING_DOCUMENT_MESSAGE`, never re-created. No rulebook answer: nothing is written. A task is completed
 *   only when `taskCompleteStep` says so of the checklist as it will be stored, a line a colleague just added included.
 * - **Leaving**: a write runs in [scope], not in the page's own: the person may leave while it is sent, and it still ends
 *   with its notice (iOS saves in a `Task` of its own, and Cancel stays on). [scope] outlives a sign-out too, so a write
 *   goes out only while [signedIn] is still the person who made it (as [AttachmentUploader.takeBack]).
 * - **Dates** are Firestore Timestamps, as iOS (`Timestamp(date:)`) and web store them: the due day as the start of that
 *   organisation day (`organizationDayStartMs`, web `dateFromDayKeyInZone`), `createdAt` and `completedAt` the phone's
 *   clock (iOS and web pass their own `now`). The rulebook's builders take them through as given (proposal P62 asks
 *   for `timestampFields`): a new task's go in as tokens the writer swaps for Timestamps, an edit's as a stored instant
 *   reads (`{ seconds, nanoseconds }`), so the rulebook compares them with the stored ones ([StoredRows] writes them back).
 * - **Files** (parity A42): the attachments (`taskAttachmentFields`, on the form) and the proof of work (`taskProofFields`,
 *   on the complete step) are uploaded first by the page ([AttachmentUploads]), then written with the task, once.
 * - **Delete**: one delete in a transaction holding only it (iOS `DocumentReference.delete()`); its files are kept
 *   (RULEBOOK §24).
 * - **Notices** ([TaskNotices]): "New Task Assigned" once a new task is saved (also when the server confirms it after the
 *   wait), "Task Completed" once a save completed a task that was not stored as completed, as web's `saveTask`.
 * - Not here: the 500-task limit (`jobTaskLimitError`, P209) is asked by New task's controller
 *   (`TaskEditController.saveForm`) with every task of the organisation.
 */
class TaskEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val signedIn: () -> String?,
    private val notices: TaskNotices = TaskNotices.None,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    private val nowMs: () -> Long = System::currentTimeMillis,
) : TaskEditing {
    override val connection: StateFlow<Boolean> get() = online

    override suspend fun blocked(): TaskSave? {
        val availability = engine.offlineAvailability(OFFLINE_ACTION) ?: return TaskSave.RulesUnavailable
        if (availability == OfflineAvailability.ALLOWED_OFFLINE || online.value) return null
        return TaskSave.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return TaskSave.RulesUnavailable)
    }

    override suspend fun formRefusal(session: Session, draft: TaskDraft, creating: Boolean): TaskSave? =
        gate(session, if (creating) ACCESS_CREATE else ACCESS_EDIT, isAssignee = false) ?: invalid(draft)

    override suspend fun create(session: Session, draft: TaskDraft): TaskSave = carriedOn { created(session, draft) }

    override suspend fun update(session: Session, opened: JsonObject, draft: TaskDraft): TaskSave = carriedOn { updated(session, opened, draft) }

    override suspend fun act(session: Session, opened: JsonObject, action: String, isAssignee: Boolean): TaskSave =
        carriedOn { acted(session, opened, action, isAssignee) }

    override suspend fun complete(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave =
        carriedOn { completed(session, opened, ticks, notes, isAssignee, proof) }

    override suspend fun saveProgress(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave =
        carriedOn { progressed(session, opened, ticks, notes, isAssignee, proof) }

    /** [write] to its end, whoever still waits for it: the page that asked may be gone. */
    private suspend fun carriedOn(write: suspend () -> TaskSave): TaskSave = scope.async { write() }.await()

    private suspend fun created(session: Session, draft: TaskDraft): TaskSave {
        gate(session, ACCESS_CREATE, isAssignee = false)?.let { return it }
        invalid(draft)?.let { return it }
        val path = path(session, draft.id ?: newId()) ?: return TaskSave.RulesUnavailable
        val id = path.substringAfterLast('/')
        val dueMs = dueMs(draft, session) ?: return TaskSave.RulesUnavailable
        val name = personName(session) ?: return TaskSave.RulesUnavailable
        val attached = engine.attachedFields(draft) ?: return TaskSave.RulesUnavailable
        val input = JsonObject(
            assigneeFields(draft) + attached + mapOf(
                "id" to JsonPrimitive(id),
                "projectId" to JsonPrimitive(draft.locationId),
                "title" to JsonPrimitive(draft.title.trim()),
                "details" to JsonPrimitive(draft.details.trim()),
                "status" to JsonPrimitive(STATUS_TO_DO),
                "priority" to JsonPrimitive(draft.priority),
                "dueDate" to JsonPrimitive(DUE_TOKEN),
                "items" to draft.itemsJson(),
                "completedItemIds" to JsonArray(emptyList()),
                "createdBy" to JsonPrimitive(name),
                "createdByUserId" to JsonPrimitive(session.uid),
                "createdAt" to JsonPrimitive(NOW_TOKEN),
                "organizationId" to JsonPrimitive(session.organizationId),
            ),
        )
        val fields = engine.taskFields(input) ?: return TaskSave.RulesUnavailable
        val write = RulebookWrite.fromAnswer(engine.taskWriteFields(null, fields)) ?: return TaskSave.RulesUnavailable
        val tell = { notices.created(session, JsonObject(fields + ("id" to JsonPrimitive(id)))) }
        if (signedIn() != session.uid) return TaskSave.NotAllowed
        val result = writer.create(
            path = path, fields = write.set, uid = session.uid, trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true,
            tokens = tokens(dueMs), onSettledAfterTimeout = { error -> if (error == null) tell() },
        )
        if (result == WriteResult.Saved) tell()
        return outcome(result, deleting = false)
    }

    private suspend fun updated(session: Session, opened: JsonObject, draft: TaskDraft): TaskSave {
        gate(session, ACCESS_EDIT, isAssignee = false)?.let { return it }
        invalid(draft)?.let { return it }
        val status = engine.taskEditStatus(opened.text("status").orEmpty(), draft.status) ?: return TaskSave.RulesUnavailable
        val items = draft.cleanItems.map { JsonObject(mapOf("id" to JsonPrimitive(it.id))) }
        val ticks = engine.taskChecklistAfterEdit(items, draft.ticks ?: opened.strings("completedItemIds")) ?: return TaskSave.RulesUnavailable
        val attached = engine.attachedFields(draft) ?: return TaskSave.RulesUnavailable
        // The day as it was opened keeps the opened instant (web `TaskForm`), so it is no change of this person's.
        val due: Map<String, JsonElement> = if (draft.dueDayKey == opened.text("dueDayKey")) emptyMap()
        else mapOf("dueDate" to instant(dueMs(draft, session) ?: return TaskSave.RulesUnavailable))
        return save(session, opened, assigneeFields(draft) + attached + due + mapOf(
            "title" to JsonPrimitive(draft.title.trim()),
            "details" to JsonPrimitive(draft.details.trim()),
            "priority" to JsonPrimitive(draft.priority),
            "status" to JsonPrimitive(status),
            "items" to draft.itemsJson(),
            "completedItemIds" to JsonArray(ticks.map(::JsonPrimitive)),
        ))
    }

    private suspend fun acted(session: Session, opened: JsonObject, action: String, isAssignee: Boolean): TaskSave {
        gate(session, ACCESS_ACT, isAssignee)?.let { return it }
        val status = engine.taskActionStatus(action) ?: return TaskSave.RulesUnavailable
        if (status == STATUS_COMPLETED) return TaskSave.NotAllowed // Complete goes through the complete step (§34).
        return save(session, opened, statusFields(session, opened, status) ?: return TaskSave.RulesUnavailable)
    }

    private suspend fun completed(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave {
        gate(session, ACCESS_ACT, isAssignee)?.let { return it }
        val step = engine.taskCompleteStep(opened.items(), ticks) ?: return TaskSave.RulesUnavailable
        if (!step.completeEnabled) return TaskSave.NotReady(step.hint)
        val done = statusFields(session, opened, STATUS_COMPLETED) ?: return TaskSave.RulesUnavailable
        return save(session, opened, done + (engine.proofFields(opened, ticks, notes, proof) ?: return TaskSave.RulesUnavailable))
    }

    private suspend fun progressed(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave {
        gate(session, ACCESS_ACT, isAssignee)?.let { return it }
        // §34: Save progress keeps ticks, proof and notes and never changes the status.
        return save(session, opened, engine.proofFields(opened, ticks, notes, proof) ?: return TaskSave.RulesUnavailable)
    }

    override suspend fun delete(session: Session, taskId: String): TaskSave {
        gate(session, ACCESS_DELETE, isAssignee = false)?.let { return it }
        val path = path(session, taskId) ?: return TaskSave.RulesUnavailable
        return when (val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { delete(path) }) {
            is TransactionResult.Committed -> TaskSave.Saved
            TransactionResult.RulesUnavailable -> TaskSave.RulesUnavailable
            TransactionResult.NotAllowed -> TaskSave.NotAllowed
            is TransactionResult.Failed -> failed(result.code, deleting = true)
        }
    }

    /** `taskStatusChangeFields` of [opened] moved to [status] by this person now. Null: no rulebook answer. */
    private suspend fun statusFields(session: Session, opened: JsonObject, status: String): JsonObject? {
        val name = personName(session) ?: return null
        val completion = JsonObject(mapOf("completedAt" to openedInstant(opened, "completedAtMs"), "completedBy" to (opened["completedBy"] ?: JsonNull)))
        return engine.taskStatusChangeFields(completion, status, name, instant(nowMs()))
    }

    /** What one run of [save]'s transaction came to. */
    private sealed interface Run

    /** The task is not there any more. */
    private data object Gone : Run

    /** Not completed: `taskCompleteStep` of [task], the task as it would have been stored, says [hint]. [stored]: its lines and ticks now. */
    private class NotReadyYet(val hint: String?, val task: JsonObject, val stored: JsonObject) : Run

    private class Written(
        val fields: JsonObject,
        val write: RulebookWrite,
        val message: String?,
        /** The task as it is stored after the write, when the write completed one that was not; else null. */
        val completed: JsonObject?,
    ) : Run

    /**
     * The one save of a stored task (web `taskStore.saveTask`): [change] is this person's change on the task as their
     * screen [opened] it. In one transaction: the task as stored now, `taskEditFields`, `taskWriteFields`. Firestore may
     * run it again: because another device changed the task (the rulebook is asked again), or because the first run was
     * stored and only its answer was lost. Then the first run's fields are what is stored, and its message and notice
     * stand ("A save tried again because its answer was lost keeps what the first try did").
     */
    private suspend fun save(session: Session, opened: JsonObject, change: Map<String, JsonElement>): TaskSave {
        val taskId = opened.text("id") ?: return TaskSave.RulesUnavailable
        val path = path(session, taskId) ?: return TaskSave.RulesUnavailable
        val before = inputOf(opened)
        val openedFields = engine.taskFields(JsonObject(before)) ?: return TaskSave.RulesUnavailable
        val nextFields = engine.taskFields(JsonObject(before + change)) ?: return TaskSave.RulesUnavailable
        var sent: Written? = null
        var tries = 0
        val result = writer.transaction<Run>(session.uid, SyncWriteTrigger.USER_ACTION) {
            if (signedIn() != session.uid) notAllowed()
            val stored = read(path) ?: return@transaction Gone
            sent?.let { first ->
                val left = RulebookWrite.fromAnswer(engine.taskWriteFields(stored, first.fields)) ?: noAnswer()
                if (left.isEmpty) return@transaction first
            }
            val edit = engine.taskEditFields(stored, openedFields, nextFields) ?: noAnswer()
            val write = RulebookWrite.fromAnswer(engine.taskWriteFields(stored, edit.fields)) ?: noAnswer()
            // The task as stored now, when this write completes one that was not; else null.
            val undone = if (write.set.text("status") == STATUS_COMPLETED) asRead(session, taskId, stored).takeIf { it.text("status") != STATUS_COMPLETED } else null
            val after = if (undone != null) JsonObject(stored - write.remove.toSet() + write.set + ("id" to JsonPrimitive(taskId))) else null
            if (undone != null && after != null) {
                // §34: every line ticked, of the checklist as it will be stored: a colleague may have added one meanwhile.
                val task = asRead(session, taskId, after)
                val step = engine.taskCompleteStep(task.items(), task.strings("completedItemIds")) ?: noAnswer()
                if (!step.completeEnabled) return@transaction NotReadyYet(step.hint, task, JsonObject(undone.filterKeys { it in CHECKLIST }))
            }
            val (set, times) = StoredRows.tokenized(write.set) { seconds, nanos -> Timestamp(seconds, nanos) }
            update(path, RulebookWrite(set as JsonObject, write.remove), withMetadata = true, tokens = times)
            if (!write.isEmpty) tries++
            Written(edit.fields, write, edit.message, after).also { sent = it }
        }
        return when (result) {
            is TransactionResult.Committed -> when (val run = result.value) {
                Gone -> TaskSave.Failed(engine.textConstant(MISSING_MESSAGE) ?: return TaskSave.RulesUnavailable, maybeSaved = tries > 0)
                is NotReadyYet -> TaskSave.NotReady(run.hint, run.task, run.stored, maybeSaved = tries > 0)
                is Written -> {
                    run.completed?.let { notices.completed(session, it) }
                    when {
                        run.write.isEmpty -> TaskSave.NothingToSave
                        run.message != null -> TaskSave.SavedWith(run.message)
                        else -> TaskSave.Saved
                    }
                }
            }
            TransactionResult.RulesUnavailable -> if (tries > 0) TaskSave.RulesUnavailableMaybeSaved else TaskSave.RulesUnavailable
            TransactionResult.NotAllowed -> if (tries > 0) maybeSaved(failed(PERMISSION_DENIED, deleting = false)) else TaskSave.NotAllowed
            is TransactionResult.Failed -> {
                val said = failed(result.code, deleting = false)
                val open = tries > 1 || tries == 1 && result.code !in ManagerTimesheetSaver.REFUSED
                if (open) maybeSaved(said) else said
            }
        }
    }

    /** [said] of a save that was sent and may be stored all the same. */
    private fun maybeSaved(said: TaskSave): TaskSave = if (said is TaskSave.Failed) said.copy(maybeSaved = true) else TaskSave.RulesUnavailableMaybeSaved

    /** The task [stored] as the rulebook's reader gives it; no answer ends the transaction. */
    private suspend fun TransactionWriter.asRead(session: Session, taskId: String, stored: JsonObject): JsonObject =
        engine.parseTasks(listOf(StoredDocument(taskId, stored)), session.timeZone)?.singleOrNull() ?: noAnswer()

    /**
     * The `taskFields` input for the task as the screen opened it, as iOS `projectTaskFields` builds it from the read task:
     * the reader's values (`parseTaskDocument`: ids as stored, derived checklist ids), its instants as [instant]s.
     */
    private fun inputOf(opened: JsonObject): Map<String, JsonElement> {
        val out = LinkedHashMap<String, JsonElement>()
        for (key in COPIED) out[key] = opened[key] ?: JsonNull
        out["items"] = JsonArray(((opened["items"] as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { raw ->
            val item = raw as? JsonObject ?: return@mapNotNull null
            JsonObject(mapOf(
                "id" to (item["id"] ?: JsonNull),
                "title" to (item["title"] ?: JsonNull),
                "description" to (item["description"]?.takeUnless { it is JsonNull } ?: JsonPrimitive("")),
            ))
        })
        opened.text("createdByUserId")?.takeIf { it.isNotEmpty() }?.let { out["createdByUserId"] = JsonPrimitive(it) }
        out["dueDate"] = openedInstant(opened, "dueDateMs")
        out["completedAt"] = openedInstant(opened, "completedAtMs")
        return out
    }

    /** An instant of the read task (epoch milliseconds, or none) as a stored one reads. */
    private fun openedInstant(opened: JsonObject, name: String): JsonElement =
        (opened[name] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.let(::instant) ?: JsonNull

    /**
     * The assignee lists with their first id, as iOS (`assignedOperativeIds.first`) and web (`operativeIds[0]`). The
     * rulebook writes the pairs together (`TASK_OPERATIVE_WRITE_GROUP`, `TASK_MANAGER_WRITE_GROUP`) but `taskFields`
     * takes the single id as given and does not derive it (checked with node on 1.125.0), so the first id is copied from
     * the iPhone; proposal P245 asks `taskFields` to derive it (known issue #154).
     */
    private fun assigneeFields(draft: TaskDraft): Map<String, JsonElement> = mapOf(
        "assignedManagerIds" to JsonArray(draft.managerIds.map(::JsonPrimitive)),
        "assignedOperativeIds" to JsonArray(draft.operativeIds.map(::JsonPrimitive)),
        "assignedManagerId" to (draft.managerIds.firstOrNull()?.let(::JsonPrimitive) ?: JsonNull),
        "assignedOperativeId" to (draft.operativeIds.firstOrNull()?.let(::JsonPrimitive) ?: JsonNull),
    )

    private suspend fun invalid(draft: TaskDraft): TaskSave? {
        val errors = engine.taskFormErrors(
            title = draft.title,
            locationId = draft.locationId,
            assigneeCount = draft.managerIds.size + draft.operativeIds.size,
            dueDayKey = draft.dueDayKey,
            checklistCount = draft.cleanItems.size,
        ) ?: return TaskSave.RulesUnavailable
        return errors.takeIf { it.isNotEmpty() }?.let { TaskSave.Invalid(it) }
    }

    private suspend fun dueMs(draft: TaskDraft, session: Session): Long? =
        draft.dueDayKey?.let { engine.organizationDayStartMs(it, session.timeZone) }

    private fun tokens(dueMs: Long): Map<String, Any?> = mapOf(NOW_TOKEN to timestamp(nowMs()), DUE_TOKEN to timestamp(dueMs))

    private suspend fun gate(session: Session, access: String, isAssignee: Boolean): TaskSave? {
        val role = engine.taskViewerRole(session.userDocument) ?: return TaskSave.RulesUnavailable
        val allowed = engine.taskAccess(role, isAssignee)?.get(access) ?: return TaskSave.RulesUnavailable
        if (!allowed) return TaskSave.NotAllowed
        return blocked()
    }

    /** `organizations/{orgId}/tasks/{id}` from the rulebook's listen register; null when it names another path. */
    private suspend fun path(session: Session, id: String): String? {
        val register = engine.liveCollection("tasks")?.text("path") ?: return null
        if (register != REGISTER_PATH) return null
        return register.replace("{orgId}", session.organizationId) + "/" + id
    }

    /**
     * Who acted (`createdBy`, `completedBy`): `rosterPersonName(users/{uid})`. iOS falls back to the email, then "Unknown
     * User" (Swift, no export); Android invents no name: with no name from the rulebook the write is refused as
     * "Couldn't load the rules — try again" (proposal P245 asks for a writer-name export; known issue #154).
     */
    private suspend fun personName(session: Session): String? =
        engine.rosterPersonName(session.userDocument)?.trim()?.ifEmpty { null }

    private suspend fun outcome(result: WriteResult, deleting: Boolean): TaskSave = when (result) {
        WriteResult.Saved -> TaskSave.Saved
        WriteResult.NothingToWrite -> TaskSave.NothingToSave
        WriteResult.PendingSync -> TaskSave.PendingSync
        WriteResult.RulesUnavailable -> TaskSave.RulesUnavailable
        WriteResult.NotAllowed -> TaskSave.NotAllowed
        is WriteResult.Refused -> TaskSave.Failed(result.message)
        is WriteResult.Failed -> failed(result.code, deleting)
    }

    /**
     * The words a refused write shows, as iOS `ProjectTaskStore.writeErrorText`: a permission refusal reads
     * `TASK_COPY.errors.noAccess` (`deleteRefused` for a delete), anything else `saveFailed` (iOS's own sentence for a
     * delete, which has no `TASK_COPY` text).
     */
    private suspend fun failed(code: String?, deleting: Boolean): TaskSave {
        val key = when {
            code == PERMISSION_DENIED && deleting -> "deleteRefused"
            code == PERMISSION_DENIED -> "noAccess"
            deleting -> return TaskSave.Failed(DELETE_FAILED)
            else -> "saveFailed"
        }
        return TaskSave.Failed(engine.taskCopy("errors", key) ?: return TaskSave.RulesUnavailable)
    }

    /** The checklist of a read task. */
    private fun JsonObject.items(): List<JsonObject> = (this["items"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    private fun JsonObject.strings(name: String): List<String> =
        (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

    companion object {
        /** Not in the rulebook's `OFFLINE_ACTIONS`, so it answers `onlineOnly` (known issue #154). */
        const val OFFLINE_ACTION = "tasks.save"
        const val ACCESS_CREATE = "canCreate"
        const val ACCESS_EDIT = "canEdit"
        const val ACCESS_ACT = "canAct"
        const val ACCESS_DELETE = "canDelete"
        const val REGISTER_PATH = "organizations/{orgId}/tasks"
        const val STATUS_TO_DO = "To Do"
        const val STATUS_COMPLETED = "Completed"
        /** Token texts the writer swaps for Timestamps (`FirestoreValues` tokens). */
        const val DUE_TOKEN = "__ANDROID_TASK_DUE_DATE__"
        const val NOW_TOKEN = "__ANDROID_TASK_NOW__"
        private const val MISSING_MESSAGE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"
        private const val PERMISSION_DENIED = "permission-denied"
        /** A read task's checklist: its lines and which are ticked. */
        private val CHECKLIST = setOf("items", "completedItemIds")
        /** iOS `ProjectTaskStore.writeErrorText` for a failed delete (Swift, no `TASK_COPY` text). */
        const val DELETE_FAILED = "Couldn't delete the task. Check your connection and try again."
        private val COPIED = listOf(
            "id", "projectId", "title", "details", "createdBy", "status", "priority",
            "assignedOperativeId", "assignedManagerId", "assignedOperativeIds", "assignedManagerIds",
            "completedBy", "completionNotes", "completionImages", "completionFiles",
            "attachedImageURLs", "attachedFileURL", "attachedFileName", "attachedSiteAuditId", "attachedSiteAuditTitle",
            "completedItemIds",
        )

        /** A Firestore Timestamp of [epochMs]. */
        fun timestamp(epochMs: Long): Timestamp = Timestamp(Math.floorDiv(epochMs, 1000L), (Math.floorMod(epochMs, 1000L) * 1_000_000).toInt())
    }
}
