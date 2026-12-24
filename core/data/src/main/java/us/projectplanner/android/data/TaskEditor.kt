package us.projectplanner.android.data

import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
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
import us.projectplanner.android.rulebook.taskActions
import us.projectplanner.android.rulebook.taskChecklistAfterEdit
import us.projectplanner.android.rulebook.taskCompleteStep
import us.projectplanner.android.rulebook.taskCopy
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
) {
    internal val cleanItems: List<TaskDraftItem>
        get() = items.filter { it.title.isNotBlank() }.map { TaskDraftItem(it.id, it.title.trim(), it.description.trim()) }

    internal fun itemsJson(): JsonArray = JsonArray(cleanItems.map { item ->
        JsonObject(mapOf("id" to JsonPrimitive(item.id), "title" to JsonPrimitive(item.title), "description" to JsonPrimitive(item.description)))
    })
}

/** What one task write came to. The screen words each one; none of them is a guess. */
sealed interface TaskSave {
    data object Saved : TaskSave

    /** Nothing had changed, so nothing was written (RULEBOOK §1 "Never re-save what you didn't change"). */
    data object NothingToSave : TaskSave

    /** The server did not confirm in time; Firestore holds the write and sends it ("Pending sync"). */
    data object PendingSync : TaskSave

    /** Offline: the rulebook says this is online only ([message]: `OFFLINE_ONLINE_ONLY_MESSAGE`). Nothing was written. */
    data class OnlineOnly(val message: String) : TaskSave

    /** `taskFormErrors` refused the form: each message under its field key. Nothing was written. */
    data class Invalid(val errors: Map<String, String>) : TaskSave

    /** The complete step is not ready (`taskCompleteStep.completeEnabled` false): [hint] is its words. Nothing was written. */
    data class NotReady(val hint: String?) : TaskSave

    /** `taskAccess` says no for this person and action. Nothing was written. */
    data object NotAllowed : TaskSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : TaskSave

    /** The server refused it, or it could not be sent ([message]: `TASK_COPY.errors`, or the rulebook's "deleted elsewhere"). */
    data class Failed(val message: String) : TaskSave
}

/** The task screens' view of [TaskEditor], so their controllers are tested with a fake. */
interface TaskEditing {
    /** The phone's connection: [blocked] is asked again when it changes. */
    val connection: StateFlow<Boolean>
    suspend fun blocked(): TaskSave?
    /** Why the form can't be saved as it is, asked before its files go up; null: go on. */
    suspend fun formRefusal(session: Session, draft: TaskDraft, creating: Boolean): TaskSave? = null
    suspend fun create(session: Session, draft: TaskDraft): TaskSave
    suspend fun update(session: Session, taskId: String, draft: TaskDraft): TaskSave
    /** Start or Reopen (`taskActions`), one tap. */
    suspend fun act(session: Session, taskId: String, action: String, isAssignee: Boolean): TaskSave
    /** The complete step's "Complete task": the ticks, the notes, the new proof and Completed. */
    suspend fun complete(session: Session, taskId: String, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof = TaskProof()): TaskSave
    /** The complete step's "Save progress": the ticks, the notes and the new proof, the status as stored. */
    suspend fun saveProgress(session: Session, taskId: String, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof = TaskProof()): TaskSave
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
 * - **Edit, Start, Complete, Reopen, Save progress**: the stored document read from the server only, read by
 *   `parseTaskDocument`, laid into the `taskFields` input as iOS `projectTaskFields` does, the change put on it
 *   (`taskEditStatus` and `taskChecklistAfterEdit` for Edit; `taskActionStatus` and `taskStatusChangeFields` for an
 *   action; `taskCompleteStep` must allow Complete), then `taskWriteFields(stored, fields)`: only the changed fields, a
 *   partial update with the write metadata. A missing document is refused with `EDIT_OF_MISSING_DOCUMENT_MESSAGE`,
 *   never re-created.
 * - **Dates** are Firestore Timestamps, as iOS (`Timestamp(date:)`) and web store them: the due day as the start of that
 *   organisation day (`organizationDayStartMs`, web `dateFromDayKeyInZone`), `createdAt` and `completedAt` the phone's
 *   clock (iOS and web pass their own `now`). The rulebook's builders take them through as given (proposal P62 asks
 *   for `timestampFields`), so they go in as tokens the writer swaps for Timestamps; a stored instant is passed back
 *   as read, so an unchanged date is never rewritten.
 * - **Files** (parity A42): the attachments (`taskAttachmentFields`, on the form) and the proof of work (`taskProofFields`,
 *   on the complete step) are uploaded first by the page ([AttachmentUploads]), then written with the task, once.
 * - **Delete**: one delete in a transaction holding only it (iOS `DocumentReference.delete()`); its files are kept
 *   (RULEBOOK §24).
 * - **Notices** ([TaskNotices]): "New Task Assigned" once a new task is saved, "Task Completed" once a task that was not
 *   completed is, as web's `saveTask`; also when the server confirms it after the wait.
 * - Not here: the 500-task limit (`jobTaskLimitError`, P209) is asked by New task's controller
 *   (`TaskEditController.saveForm`) with every task of the organisation.
 */
class TaskEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val online: StateFlow<Boolean>,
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

    override suspend fun create(session: Session, draft: TaskDraft): TaskSave {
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
        val result = writer.create(
            path = path, fields = write.set, uid = session.uid, trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true,
            tokens = tokens(dueMs), onSettledAfterTimeout = { error -> if (error == null) tell() },
        )
        if (result == WriteResult.Saved) tell()
        return outcome(result, deleting = false)
    }

    override suspend fun update(session: Session, taskId: String, draft: TaskDraft): TaskSave {
        gate(session, ACCESS_EDIT, isAssignee = false)?.let { return it }
        invalid(draft)?.let { return it }
        return change(session, taskId) { stored, row ->
            val status = engine.taskEditStatus(row.text("status").orEmpty(), draft.status) ?: return@change null
            val items = draft.cleanItems.map { JsonObject(mapOf("id" to JsonPrimitive(it.id))) }
            val ticks = engine.taskChecklistAfterEdit(items, row.strings("completedItemIds")) ?: return@change null
            // A completed task keeps its completion; any other status clears it (`taskStatusChangeFields`, §23).
            val completion = engine.taskStatusChangeFields(completionOf(stored, row), status, row.text("completedBy").orEmpty(), JsonPrimitive(NOW_TOKEN))
                ?: return@change null
            val dueChanged = draft.dueDayKey != row.text("dueDayKey")
            val dueMs = if (dueChanged) dueMs(draft, session) ?: return@change null else null
            val attached = engine.attachedFields(draft) ?: return@change null
            val change = assigneeFields(draft) + attached + completion + mapOf(
                "title" to JsonPrimitive(draft.title.trim()),
                "details" to JsonPrimitive(draft.details.trim()),
                "priority" to JsonPrimitive(draft.priority),
                "items" to draft.itemsJson(),
                "completedItemIds" to JsonArray(ticks.map(::JsonPrimitive)),
            ) + (if (dueChanged) mapOf("dueDate" to JsonPrimitive(DUE_TOKEN)) else emptyMap())
            change to tokens(dueMs)
        }
    }

    override suspend fun act(session: Session, taskId: String, action: String, isAssignee: Boolean): TaskSave {
        gate(session, ACCESS_ACT, isAssignee)?.let { return it }
        val status = engine.taskActionStatus(action) ?: return TaskSave.RulesUnavailable
        if (status == STATUS_COMPLETED) return TaskSave.NotAllowed // Complete goes through the complete step (§34).
        return statusChange(session, taskId, status) { row ->
            // The button was shown for the task as the page last read it; the server copy may have moved on (someone
            // completed it meanwhile). Only an action `taskActions` still offers for the stored status is written, so a
            // stale Start never wipes a completion.
            val offered = engine.taskActions(row.text("status").orEmpty()) ?: return@statusChange null
            if (action !in offered.available) throw Stale()
            emptyMap()
        }
    }

    override suspend fun complete(session: Session, taskId: String, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave {
        gate(session, ACCESS_ACT, isAssignee)?.let { return it }
        // A task somebody else completed meanwhile keeps their completion, and its creator has been told (web `saveTask`).
        var already = false
        return statusChange(session, taskId, STATUS_COMPLETED, saved = { task -> if (!already) notices.completed(session, task) }) { row ->
            already = row.text("status") == STATUS_COMPLETED
            val items = (row["items"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            val step = engine.taskCompleteStep(items, ticks) ?: return@statusChange null
            if (!step.completeEnabled) throw NotReady(step.hint)
            engine.proofFields(row, ticks, notes, proof)
        }
    }

    override suspend fun saveProgress(session: Session, taskId: String, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave {
        gate(session, ACCESS_ACT, isAssignee)?.let { return it }
        // §34: Save progress keeps ticks, proof and notes and never changes the status.
        return change(session, taskId) { _, row -> engine.proofFields(row, ticks, notes, proof)?.let { it to emptyMap() } }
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

    private class NotReady(val hint: String?) : Exception()

    /** The action is no longer offered for the stored status: nothing is written. */
    private class Stale : Exception()

    /** A status change (Start, Reopen, Complete) with [extra] fields from the stored row. */
    private suspend fun statusChange(
        session: Session,
        taskId: String,
        status: String,
        saved: (task: JsonObject) -> Unit = {},
        extra: suspend (row: JsonObject) -> Map<String, JsonElement>?,
    ): TaskSave {
        val name = personName(session) ?: return TaskSave.RulesUnavailable
        return try {
            change(session, taskId, saved) { stored, row ->
                val more = extra(row) ?: return@change null
                val fields = engine.taskStatusChangeFields(completionOf(stored, row), status, name, JsonPrimitive(NOW_TOKEN)) ?: return@change null
                (fields + more) to tokens(null)
            }
        } catch (e: NotReady) {
            TaskSave.NotReady(e.hint)
        } catch (e: Stale) {
            TaskSave.NothingToSave
        }
    }

    /**
     * Reads the stored task from the server, lays it into the `taskFields` input (iOS `projectTaskFields`), puts
     * [build]'s fields on it and writes `taskWriteFields(stored, fields)`. [build] answers null when the rulebook gave no
     * answer. [saved] hears the task as saved (`taskFields`, with its `id`) once the server has it, never when nothing was
     * written.
     */
    private suspend fun change(
        session: Session,
        taskId: String,
        saved: (task: JsonObject) -> Unit = {},
        build: suspend (stored: JsonObject, row: JsonObject) -> Pair<Map<String, JsonElement>, Map<String, Any?>>?,
    ): TaskSave {
        val path = path(session, taskId) ?: return TaskSave.RulesUnavailable
        val stored = when (val read = reader.serverOnly(path)) {
            is DocumentRead.Found -> {
                if (read.fromCache) return failed(null, deleting = false)
                FirestoreJson.document(read.data)
            }
            DocumentRead.Missing -> return TaskSave.Failed(engine.textConstant(MISSING_MESSAGE) ?: return TaskSave.RulesUnavailable)
            is DocumentRead.Failed -> return failed(null, deleting = false)
        }
        val row = engine.parseTasks(listOf(StoredDocument(taskId, stored)), session.timeZone)?.singleOrNull()
            ?: return TaskSave.RulesUnavailable
        val (changes, tokens) = build(stored, row) ?: return TaskSave.RulesUnavailable
        val fields = engine.taskFields(JsonObject(inputOf(stored, row) + changes)) ?: return TaskSave.RulesUnavailable
        val write = RulebookWrite.fromAnswer(engine.taskWriteFields(stored, fields)) ?: return TaskSave.RulesUnavailable
        val tell = { saved(JsonObject(fields + ("id" to JsonPrimitive(taskId)))) }
        val result = writer.update(
            path = path, write = write, uid = session.uid, trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true, tokens = tokens,
            onSettledAfterTimeout = { error -> if (error == null) tell() },
        )
        if (result == WriteResult.Saved) tell()
        return outcome(result, deleting = false)
    }

    /**
     * The `taskFields` input for the stored task, as iOS `projectTaskFields` builds it from the read task: the reader's
     * values (`parseTaskDocument`: ids as stored, derived checklist ids), and each stored instant as it is stored, so an
     * unchanged date compares equal in `taskWriteFields` and is never rewritten.
     */
    private fun inputOf(stored: JsonObject, row: JsonObject): Map<String, JsonElement> {
        val out = LinkedHashMap<String, JsonElement>()
        for (key in COPIED) out[key] = row[key] ?: JsonNull
        out["items"] = JsonArray(((row["items"] as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { raw ->
            val item = raw as? JsonObject ?: return@mapNotNull null
            JsonObject(mapOf(
                "id" to (item["id"] ?: JsonNull),
                "title" to (item["title"] ?: JsonNull),
                "description" to (item["description"]?.takeUnless { it is JsonNull } ?: JsonPrimitive("")),
            ))
        })
        row.text("createdByUserId")?.takeIf { it.isNotEmpty() }?.let { out["createdByUserId"] = JsonPrimitive(it) }
        for (key in INSTANTS) out[key] = stored[key] ?: JsonNull
        out["organizationId"] = stored["organizationId"] ?: JsonNull
        return out
    }

    /** The stored completion, for `taskStatusChangeFields` (kept when the task is already completed). */
    private fun completionOf(stored: JsonObject, row: JsonObject) = JsonObject(mapOf(
        "completedAt" to (stored["completedAt"] ?: JsonNull),
        "completedBy" to (row["completedBy"] ?: JsonNull),
    ))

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

    private fun tokens(dueMs: Long?): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>(NOW_TOKEN to timestamp(nowMs()))
        if (dueMs != null) out[DUE_TOKEN] = timestamp(dueMs)
        return out
    }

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
        /** iOS `ProjectTaskStore.writeErrorText` for a failed delete (Swift, no `TASK_COPY` text). */
        const val DELETE_FAILED = "Couldn't delete the task. Check your connection and try again."
        private val COPIED = listOf(
            "id", "projectId", "title", "details", "createdBy", "status", "priority",
            "assignedOperativeId", "assignedManagerId", "assignedOperativeIds", "assignedManagerIds",
            "completedBy", "completionNotes", "completionImages", "completionFiles",
            "attachedImageURLs", "attachedFileURL", "attachedFileName", "attachedSiteAuditId", "attachedSiteAuditTitle",
            "completedItemIds",
        )
        private val INSTANTS = listOf("dueDate", "completedAt", "createdAt")

        /** A Firestore Timestamp of [epochMs]. */
        fun timestamp(epochMs: Long): Timestamp = Timestamp(Math.floorDiv(epochMs, 1000L), (Math.floorMod(epochMs, 1000L) * 1_000_000).toInt())
    }
}
