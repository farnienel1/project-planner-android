package us.projectplanner.android.data

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.DeadlineChange
import us.projectplanner.android.rulebook.DeadlineChangeBy
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.deadlineCompleted
import us.projectplanner.android.rulebook.deadlineFormSave
import us.projectplanner.android.rulebook.deadlineListSavePlan
import us.projectplanner.android.rulebook.deadlineProgressed
import us.projectplanner.android.rulebook.deadlineReopened
import us.projectplanner.android.rulebook.deadlineRescheduled
import us.projectplanner.android.rulebook.deadlinesDocumentId
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseDeadlineItems
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.text

/** The job a deadline is on: its stored id, which kind of job, and its name as a notice says it ("site · job number"). */
data class DeadlineJob(val id: String, val smallWorks: Boolean, val name: String)

/** Somebody picked on the form: the `users` id and the name shown. */
data class DeadlinePerson(val id: String, val name: String)

/** The site audit a deadline is linked to: its id and the title stored with it. */
data class DeadlineAudit(val id: String, val title: String)

/**
 * The New / Edit deadline form as typed. The rulebook checks it and builds the deadline (`deadlineFormSave`); nothing is
 * tidied here. A day not chosen is null, never a stand-in day.
 */
data class DeadlineDraft(
    val title: String = "",
    val detail: String = "",
    val floors: List<String> = emptyList(),
    val trade: String? = null,
    val dueDayKey: String? = null,
    /** Null: no start date. */
    val startDayKey: String? = null,
    val critical: Boolean = false,
    val reminder: Boolean = false,
    val people: List<DeadlinePerson> = emptyList(),
    val siteAudit: DeadlineAudit? = null,
) {
    internal fun json() = JsonObject(mapOf(
        "title" to JsonPrimitive(title),
        "locations" to JsonArray(floors.map(::JsonPrimitive)),
        "trade" to (trade?.let(::JsonPrimitive) ?: JsonNull),
        "detail" to JsonPrimitive(detail),
        "dueDayKey" to (dueDayKey?.let(::JsonPrimitive) ?: JsonNull),
        "startDayKey" to (startDayKey?.let(::JsonPrimitive) ?: JsonNull),
        "isCritical" to JsonPrimitive(critical),
        "reminder" to JsonPrimitive(reminder),
        "assignees" to JsonArray(people.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "name" to JsonPrimitive(it.name))) }),
        "siteAudit" to (siteAudit?.let { JsonObject(mapOf("id" to JsonPrimitive(it.id), "title" to JsonPrimitive(it.title))) } ?: JsonNull),
    ))
}

/** What one deadline change came to. The screen words each one; none of them is a guess. */
sealed interface DeadlineSave {
    /** The server has it. */
    data class Saved(val deadlineId: String) : DeadlineSave

    /** The stored deadline already reads like this, so nothing was written (RULEBOOK §1). */
    data object NothingToSave : DeadlineSave

    /** Offline: the rulebook says this is online only ([message]: `OFFLINE_ONLINE_ONLY_MESSAGE`). Nothing was written. */
    data class OnlineOnly(val message: String) : DeadlineSave

    /** This person may not change deadlines. Nothing was written. */
    data object NotAllowed : DeadlineSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : DeadlineSave

    /** The rulebook refused it in its own [message]: something is missing, or somebody else changed that deadline meanwhile. */
    data class Refused(val message: String) : DeadlineSave

    /** The server refused it or could not be reached; [code] is Firestore's. Nothing was written. */
    data class Failed(val code: String?) : DeadlineSave
}

/** The deadline screens' view of [DeadlineEditor], so they are tested with a fake. */
interface DeadlineEditing {
    /** The phone's connection: [blocked] is asked again when it changes. */
    val connection: StateFlow<Boolean>

    /** Why this person can't change a deadline now, or null when they may. */
    suspend fun blocked(session: Session): DeadlineSave?

    /** [id]: the new deadline's id, kept by the form so a second press after a lost answer never adds it twice. */
    suspend fun create(session: Session, job: DeadlineJob, id: String, draft: DeadlineDraft): DeadlineSave
    suspend fun edit(session: Session, job: DeadlineJob, opened: DeadlineCopy, draft: DeadlineDraft): DeadlineSave
    suspend fun reschedule(session: Session, job: DeadlineJob, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave
    suspend fun progress(session: Session, job: DeadlineJob, opened: DeadlineCopy, percent: Int): DeadlineSave
    suspend fun complete(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave
    suspend fun reopen(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave
}

/**
 * May this person add and change deadlines? Admins and managers (RULEBOOK §23; the security rules allow only them). The
 * level is the rulebook's answer (`permissionLevelOf`, [Session.permissionLevel]); it has no yes-or-no of its own for
 * this yet (web proposal P630). An operative sees theirs, with nothing to change.
 */
fun mayManageDeadlines(session: Session): Boolean = session.permissionLevel == "admin" || session.permissionLevel == "manager"

/**
 * Changing a job's deadlines (parity A43, RULEBOOK §23 1.157.0 P241; iOS `DLStore` and `ProjectDeadlinesView.persistDeadlines`
 * → `FirebaseBackend.saveDeadlineChanges`; web `deadlineStore` / `deadlineSaver`). Online only
 * (`offlineAvailability('deadlines.save')`).
 *
 * - **The change** is the rulebook's: `deadlineFormSave`, `deadlineRescheduled`, `deadlineProgressed`, `deadlineCompleted`
 *   or `deadlineReopened` on the deadline as the person opened it, by `personSignatureName` at this moment. Each gives
 *   the deadline with its history lines, or refuses in its own words.
 * - **The save** is one transaction: the job's list as stored now goes to `deadlineListSavePlan`, which lays the one
 *   change on it. A deadline somebody else changed or deleted meanwhile is left as theirs, and its message is shown. Rows
 *   kept are written back exactly as stored; a changed row's `timestampFields` become Timestamps. `items` and `set` are
 *   merged into the document with `writeMetadataFields(uid, 'android')` and the server time. The people on the job's
 *   deadlines (`settings/deadlineAssignments`) are its own partial update in the same transaction, written only when they
 *   differ, so an operative's jobs never lag behind (the website writes it straight after).
 * - **Two quick presses** (§23 "Two people at once"): one job's changes are saved one after another, and a second one
 *   made before the screen has caught up is made on the copy just saved ([newest]), so both are kept.
 * - **Notices** go out after the server has the save, for the form only: `deadlineAssignedNotices` ([DeadlineNotices]).
 * - Not here: the attached file's upload (known issue #155).
 */
class DeadlineEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val notices: DeadlineNotices = DeadlineNotices.None,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    private val nowMs: () -> Long = System::currentTimeMillis,
) : DeadlineEditing {
    override val connection: StateFlow<Boolean> get() = online

    private val queues = ConcurrentHashMap<String, Mutex>()

    /** What each deadline this phone saved over has become, by document and the copy it was made on. */
    private val saved = object : LinkedHashMap<Pair<String, JsonObject>, DeadlineCopy>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, JsonObject>, DeadlineCopy>?) = size > KEPT_COPIES
    }

    override suspend fun blocked(session: Session): DeadlineSave? {
        if (!mayManageDeadlines(session)) return DeadlineSave.NotAllowed
        val availability = engine.offlineAvailability(OFFLINE_ACTION) ?: return DeadlineSave.RulesUnavailable
        if (online.value || availability == OfflineAvailability.ALLOWED_OFFLINE) return null
        return DeadlineSave.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return DeadlineSave.RulesUnavailable)
    }

    override suspend fun create(session: Session, job: DeadlineJob, id: String, draft: DeadlineDraft): DeadlineSave = form(session, job, null, id, draft)

    override suspend fun edit(session: Session, job: DeadlineJob, opened: DeadlineCopy, draft: DeadlineDraft): DeadlineSave =
        form(session, job, opened, opened.item.text("id").orEmpty(), draft)

    private suspend fun form(session: Session, job: DeadlineJob, opened: DeadlineCopy?, id: String, draft: DeadlineDraft): DeadlineSave {
        val context = JsonObject(mapOf(
            "id" to JsonPrimitive(id),
            "projectId" to JsonPrimitive(job.id),
            "contextKind" to JsonPrimitive(deadlineContextKind(job.smallWorks)),
            "userId" to JsonPrimitive(session.uid),
        ))
        return change(session, job, opened, tell = true) { from, by -> engine.deadlineFormSave(from, draft.json(), context, by, session.timeZone) }
    }

    override suspend fun reschedule(session: Session, job: DeadlineJob, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave =
        press(session, job, opened) { from, by -> engine.deadlineRescheduled(from, dueDayKey, reason, note, by, session.timeZone) }

    override suspend fun progress(session: Session, job: DeadlineJob, opened: DeadlineCopy, percent: Int): DeadlineSave =
        press(session, job, opened) { from, by -> engine.deadlineProgressed(from, percent, by)?.let(DeadlineChange::Changed) }

    override suspend fun complete(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave =
        press(session, job, opened) { from, by -> engine.deadlineCompleted(from, by)?.let(DeadlineChange::Changed) }

    override suspend fun reopen(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave =
        press(session, job, opened) { from, by -> engine.deadlineReopened(from, by)?.let(DeadlineChange::Changed) }

    private suspend fun press(session: Session, job: DeadlineJob, opened: DeadlineCopy, make: suspend (JsonObject, DeadlineChangeBy) -> DeadlineChange?): DeadlineSave =
        change(session, job, opened, tell = false) { from, by -> make(from ?: return@change null, by) }

    /** One change, from the gate to the notice. [tell]: it can put people on the deadline. */
    private suspend fun change(
        session: Session,
        job: DeadlineJob,
        opened: DeadlineCopy?,
        tell: Boolean,
        make: suspend (JsonObject?, DeadlineChangeBy) -> DeadlineChange?,
    ): DeadlineSave {
        blocked(session)?.let { return it }
        val none = DeadlineSave.RulesUnavailable
        val documentId = engine.deadlinesDocumentId(job.id, job.smallWorks)?.takeIf { it.isNotBlank() } ?: return none
        val author = engine.personSignatureName(signedInPerson(session)) ?: return none
        val settings = "organizations/${session.organizationId}/settings"
        val path = "$settings/$documentId"
        return queues.getOrPut(path) { Mutex() }.withLock {
            val from = opened?.let { newest(path, it) }
            val changed = when (val made = make(from?.item, DeadlineChangeBy(author, nowMs(), List(HISTORY_IDS) { newId() }))) {
                null -> return none
                is DeadlineChange.Refused -> return DeadlineSave.Refused(made.message)
                is DeadlineChange.Changed -> made.item
            }
            val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { lay(settings, path, job, from, changed) }
            when (result) {
                is TransactionResult.Committed -> when (val laid = result.value) {
                    Laid.Nothing -> DeadlineSave.NothingToSave
                    is Laid.Refused -> DeadlineSave.Refused(laid.message)
                    is Laid.Written -> {
                        if (from != null) remember(session, job, path, from, laid.row)
                        if (tell) notices.assigned(session, job, changed, from?.item?.texts("assigneeUserIds").orEmpty())
                        DeadlineSave.Saved(changed.text("id").orEmpty())
                    }
                }
                TransactionResult.RulesUnavailable -> none
                TransactionResult.NotAllowed -> DeadlineSave.NotAllowed
                is TransactionResult.Failed -> DeadlineSave.Failed(result.code)
            }
        }
    }

    /** What one run of the transaction did. */
    private sealed interface Laid {
        data object Nothing : Laid
        data class Refused(val message: String) : Laid
        /** [row]: the changed deadline's row as written, its instants still epoch milliseconds. */
        data class Written(val row: JsonObject) : Laid
    }

    /** Reads the job's list, asks `deadlineListSavePlan` and writes exactly its answer. Run again when somebody else saved meanwhile. */
    private suspend fun TransactionWriter.lay(settings: String, path: String, job: DeadlineJob, from: DeadlineCopy?, changed: JsonObject): Laid {
        val stored = read(path)?.get("items") as? JsonArray ?: JsonArray(emptyList())
        val plan = engine.deadlineListSavePlan(
            projectId = job.id, stored = stored, base = listOfNotNull(from?.item), next = listOf(changed), loaded = from?.let { listOf(it.raw) },
        ) ?: noAnswer()
        plan.text("message")?.let { return Laid.Refused(it) }
        when ((plan["changed"] as? JsonPrimitive)?.content) {
            "true" -> Unit
            "false" -> return Laid.Nothing
            else -> noAnswer()
        }
        val write = DeadlineListWrite.from(plan, stored, { ms -> timestampOf(ms) }, { seconds, nanos -> timestamp(seconds, nanos) }) ?: noAnswer()
        val people = plan["assignments"] as? JsonObject
        val peoplePath = people?.let { "$settings/${it.text("documentId") ?: noAnswer()}" }
        val storedPeople = peoplePath?.let { read(it) }

        setMerge(path, write.fields, withMetadata = true, serverTimeFields = plan.texts("serverTimeFields"), tokens = write.tokens)
        if (people != null && peoplePath != null) {
            val field = people.texts("fieldPath")
            val value = people["value"]
            if (field.isEmpty() || value == null) noAnswer()
            if (storedPeople == null) {
                create(peoplePath, people["createFields"] as? JsonObject ?: noAnswer(), withMetadata = true)
            } else if (field.fold<String, JsonElement?>(storedPeople) { at, key -> (at as? JsonObject)?.get(key) } != value) {
                update(peoplePath, RulebookWrite(JsonObject(mapOf(field.joinToString(".") to value)), emptyList()), withMetadata = true)
            }
        }
        return Laid.Written(write.changedRow)
    }

    /** [opened], or what this phone has since saved it as: the person's own second change is made on their first. */
    private fun newest(path: String, opened: DeadlineCopy): DeadlineCopy = synchronized(saved) {
        var copy = opened
        repeat(KEPT_COPIES) { copy = saved[path to copy.item] ?: return@synchronized copy }
        copy
    }

    private suspend fun remember(session: Session, job: DeadlineJob, path: String, from: DeadlineCopy, row: JsonObject) {
        val now = engine.parseDeadlineItems(listOf(row), job.id, session.timeZone)?.singleOrNull() ?: return
        if (now.item != from.item) synchronized(saved) { saved[path to from.item] = now }
    }

    companion object {
        /** `OFFLINE_ACTIONS` id of a deadline save (online only). iOS `OfflinePolicy` `deadlines.save`. */
        const val OFFLINE_ACTION = "deadlines.save"

        /** The most history lines one change adds (`DeadlineChangeBy.newIds`: a form save, up to three). */
        private const val HISTORY_IDS = 3
        private const val KEPT_COPIES = 50
    }
}

/** `contextKind` as every app stores it. iOS `ProjectDeadlinesView.contextKind`, web `ProjectDeadlinesSection`. */
fun deadlineContextKind(smallWorks: Boolean): String = if (smallWorks) "Small Work" else "Project"

/** The signed-in person as a `users` row with its id, for the rules that take a person. */
internal fun signedInPerson(session: Session) = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))

private fun JsonObject.texts(name: String): List<String> =
    (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

/**
 * A `deadlineListSavePlan` answer as the write layer writes it. Plain conversion, no rule: `rows` in order, each either the
 * stored row at its `index`, back exactly as stored ([StoredRows]), or the plan's own `item` with its `timestampFields` as
 * Timestamps ([SavePlanWrite]); then the plan's `set` fields. Null when a row or a path is not there: nothing is written.
 */
internal data class DeadlineListWrite(val fields: JsonObject, val tokens: Map<String, Any?>, val changedRow: JsonObject) {
    companion object {
        fun from(plan: JsonObject, stored: JsonArray, epochMs: (Long) -> Any, instant: (seconds: Long, nanoseconds: Int) -> Any): DeadlineListWrite? {
            val (kept, keptTokens) = StoredRows.tokenized(stored, instant)
            val paths = mutableListOf<String>()
            var changed: JsonObject? = null
            val rows = (plan["rows"] as? JsonArray ?: return null).mapIndexed { at, element ->
                val row = element as? JsonObject ?: return null
                when (row.text("source")) {
                    "stored" -> (row["index"] as? JsonPrimitive)?.content?.toIntOrNull()?.let((kept as JsonArray)::getOrNull) ?: return null
                    "next" -> (row["item"] as? JsonObject ?: return null).also { item ->
                        changed = item
                        (row["timestampFields"] as? JsonArray ?: return null).forEach { paths += "$ITEMS.$at.${(it as? JsonPrimitive)?.content ?: return null}" }
                    }
                    else -> return null
                }
            }
            val written = SavePlanWrite.from(
                JsonObject(mapOf(
                    "update" to JsonObject(mapOf(ITEMS to JsonArray(rows))),
                    "timestampFields" to JsonArray(paths.map(::JsonPrimitive)),
                    "deleteKeys" to JsonArray(emptyList()),
                    "serverTimestampFields" to JsonArray(emptyList()),
                )),
                epochMs, instant,
            ) ?: return null
            val set = plan["set"] as? JsonObject ?: return null
            return DeadlineListWrite(JsonObject(set + written.write.set), keptTokens + written.tokens, changed ?: return null)
        }

        private const val ITEMS = "items"
    }
}
