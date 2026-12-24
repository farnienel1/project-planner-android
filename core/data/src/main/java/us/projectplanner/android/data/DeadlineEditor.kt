package us.projectplanner.android.data

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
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

    /** The server refused it, or it was never sent; [code] is Firestore's. Nothing was written. */
    data class Failed(val code: String?) : DeadlineSave

    /** It was sent and no answer came back: it may or may not be saved. Pressing again is safe ([DeadlineEditor]). */
    data object Unconfirmed : DeadlineSave
}

/** The deadline screens' view of [DeadlineEditor], so they are tested with a fake. */
interface DeadlineEditing {
    /** The phone's connection: [blocked] is asked again when it changes. */
    val connection: StateFlow<Boolean>

    /** Why this person can't change a deadline now, or null when they may. */
    suspend fun blocked(session: Session): DeadlineSave?

    /** What Save would say to the form as it stands, or null when it can be saved. Nothing is read or written. */
    suspend fun formRefusal(session: Session, job: DeadlineJob, opened: DeadlineCopy?, id: String, draft: DeadlineDraft): DeadlineSave?

    /** What Confirm would say to this day and reason, or null when the deadline can be moved. Nothing is read or written. */
    suspend fun rescheduleRefusal(session: Session, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave?

    /** [id]: the new deadline's id, kept by the form so a second press after a lost answer never adds it twice. */
    suspend fun create(session: Session, job: DeadlineJob, id: String, draft: DeadlineDraft): DeadlineSave
    suspend fun edit(session: Session, job: DeadlineJob, opened: DeadlineCopy, draft: DeadlineDraft): DeadlineSave
    suspend fun reschedule(session: Session, job: DeadlineJob, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave
    suspend fun progress(session: Session, job: DeadlineJob, opened: DeadlineCopy, percent: Int): DeadlineSave
    suspend fun complete(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave
    suspend fun reopen(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave
}

/**
 * May this person add and change deadlines? Admins and managers (RULEBOOK §23). The level is the rulebook's answer
 * (`permissionLevelOf`, [Session.permissionLevel]); it has no yes-or-no of its own for this yet (web proposal P630). An
 * operative sees theirs, with nothing to change. The security rules do not check it: they let any member of the company
 * write a job's deadlines (web proposal P635).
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
 * - **A lost answer** never doubles or loses a change. Firestore runs the transaction again when a commit's answer is lost,
 *   also when that commit was saved: `deadlineListSavePlan` then finds this very change stored, which is [DeadlineSave.Saved]
 *   with its notice, not "nothing to save". With no answer at all it is [DeadlineSave.Unconfirmed] and kept ([Attempt]): the
 *   same press again sends the same change (same history ids), and any other change to that deadline first finds out whether
 *   it was saved and is then made on it. Who is newly assigned is worked out from the copy before the change, never a later read.
 *   The save runs in [scope] (the app's), so leaving the page meanwhile loses neither it nor its notice.
 * - **Notices** go out after the server has the save, for the form only: `deadlineAssignedNotices` ([DeadlineNotices]).
 * - Not here: the attached file's upload (known issue #155).
 */
class DeadlineEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val notices: DeadlineNotices = DeadlineNotices.None,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    private val nowMs: () -> Long = System::currentTimeMillis,
) : DeadlineEditing {
    override val connection: StateFlow<Boolean> get() = online

    private val queues = ConcurrentHashMap<String, Mutex>()

    /** A change that was sent with no answer: what was [asked] of the deadline as [opened], and what it was made on and into. */
    private class Attempt(val asked: Any, val opened: DeadlineCopy?, val from: DeadlineCopy?, val changed: JsonObject, val tell: Boolean)

    /** The change of each deadline (document, id) whose answer never came. */
    private val unconfirmed = ConcurrentHashMap<Pair<String, String>, Attempt>()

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

    private suspend fun form(session: Session, job: DeadlineJob, opened: DeadlineCopy?, id: String, draft: DeadlineDraft): DeadlineSave =
        change(session, job, opened, id, asked = draft, tell = true) { from, by -> formed(session, job, from, id, draft, by) }

    private suspend fun formed(session: Session, job: DeadlineJob, from: JsonObject?, id: String, draft: DeadlineDraft, by: DeadlineChangeBy): DeadlineChange? {
        val context = JsonObject(mapOf(
            "id" to JsonPrimitive(id),
            "projectId" to JsonPrimitive(job.id),
            "contextKind" to JsonPrimitive(deadlineContextKind(job.smallWorks)),
            "userId" to JsonPrimitive(session.uid),
        ))
        return engine.deadlineFormSave(from, draft.json(), context, by, session.timeZone)
    }

    override suspend fun formRefusal(session: Session, job: DeadlineJob, opened: DeadlineCopy?, id: String, draft: DeadlineDraft): DeadlineSave? =
        refusal(formed(session, job, opened?.item, id, draft, ASKING))

    override suspend fun rescheduleRefusal(session: Session, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave? =
        refusal(engine.deadlineRescheduled(opened.item, dueDayKey, reason, note, ASKING, session.timeZone))

    private fun refusal(answer: DeadlineChange?): DeadlineSave? = when (answer) {
        null -> DeadlineSave.RulesUnavailable
        is DeadlineChange.Refused -> DeadlineSave.Refused(answer.message)
        is DeadlineChange.Changed -> null
    }

    override suspend fun reschedule(session: Session, job: DeadlineJob, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave =
        press(session, job, opened, listOf("reschedule", dueDayKey, reason, note)) { from, by -> engine.deadlineRescheduled(from, dueDayKey, reason, note, by, session.timeZone) }

    override suspend fun progress(session: Session, job: DeadlineJob, opened: DeadlineCopy, percent: Int): DeadlineSave =
        press(session, job, opened, listOf("progress", percent)) { from, by -> engine.deadlineProgressed(from, percent, by)?.let(DeadlineChange::Changed) }

    override suspend fun complete(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave =
        press(session, job, opened, "complete") { from, by -> engine.deadlineCompleted(from, by)?.let(DeadlineChange::Changed) }

    override suspend fun reopen(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave =
        press(session, job, opened, "reopen") { from, by -> engine.deadlineReopened(from, by)?.let(DeadlineChange::Changed) }

    private suspend fun press(session: Session, job: DeadlineJob, opened: DeadlineCopy, asked: Any, make: suspend (JsonObject, DeadlineChangeBy) -> DeadlineChange?): DeadlineSave =
        change(session, job, opened, opened.item.text("id").orEmpty(), asked, tell = false) { from, by -> make(from ?: return@change null, by) }

    /** One change, from the gate to the notice. [asked]: what was pressed or typed. [tell]: it can put people on the deadline. */
    private suspend fun change(
        session: Session,
        job: DeadlineJob,
        opened: DeadlineCopy?,
        id: String,
        asked: Any,
        tell: Boolean,
        make: suspend (JsonObject?, DeadlineChangeBy) -> DeadlineChange?,
    ): DeadlineSave {
        blocked(session)?.let { return it }
        val none = DeadlineSave.RulesUnavailable
        val documentId = engine.deadlinesDocumentId(job.id, job.smallWorks)?.takeIf { it.isNotBlank() } ?: return none
        val author = engine.personSignatureName(signedInPerson(session)) ?: return none
        val settings = "organizations/${session.organizationId}/settings"
        val path = "$settings/$documentId"
        return scope.async {
            queues.getOrPut(path) { Mutex() }.withLock {
                val key = path to id.trim().lowercase()
                val before = unconfirmed[key]
                if (before != null && before.asked == asked && before.opened?.item == opened?.item) return@withLock send(session, job, settings, path, key, before, again = true)
                val landed = if (before == null) null else when (val settled = settle(session, job, path, before)) {
                    is Settled.Unknown -> return@withLock settled.answer
                    is Settled.Known -> settled.copy.also { unconfirmed.remove(key) }
                }
                val from = opened?.let { newest(path, it) } ?: landed
                val changed = when (val made = make(from?.item, DeadlineChangeBy(author, nowMs(), List(HISTORY_IDS) { newId() }))) {
                    null -> return@withLock none
                    is DeadlineChange.Refused -> return@withLock DeadlineSave.Refused(made.message)
                    is DeadlineChange.Changed -> made.item
                }
                send(session, job, settings, path, key, Attempt(asked, opened, from, changed, tell), again = false)
            }
        }.await()
    }

    /** Sends [attempt]; [again]: it was sent before and never answered. */
    private suspend fun send(session: Session, job: DeadlineJob, settings: String, path: String, key: Pair<String, String>, attempt: Attempt, again: Boolean): DeadlineSave {
        val runs = Runs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { lay(settings, path, job, attempt, runs) }
        // Found stored by a run whose own answer was then lost: it is saved.
        val laid = (result as? TransactionResult.Committed)?.value ?: runs.stored
        if (laid != null) {
            unconfirmed.remove(key)
            return when (laid) {
                Laid.Nothing -> DeadlineSave.NothingToSave
                is Laid.Refused -> DeadlineSave.Refused(laid.message)
                is Laid.Saved -> {
                    confirmed(session, job, path, attempt, laid.row)
                    DeadlineSave.Saved(attempt.changed.text("id").orEmpty())
                }
            }
        }
        val refused = result is TransactionResult.Failed && result.code in REFUSED
        if (again || runs.sent > 1 || runs.sent == 1 && !refused) {
            unconfirmed[key] = attempt
            return DeadlineSave.Unconfirmed
        }
        return when (result) {
            is TransactionResult.Failed -> DeadlineSave.Failed(result.code)
            TransactionResult.NotAllowed -> DeadlineSave.NotAllowed
            else -> DeadlineSave.RulesUnavailable
        }
    }

    /** The server has [attempt] as [row]: the next change is made on it, and whoever it put on the deadline is told. */
    private suspend fun confirmed(session: Session, job: DeadlineJob, path: String, attempt: Attempt, row: JsonObject): DeadlineCopy? {
        val now = engine.parseDeadlineItems(listOf(row), job.id, session.timeZone)?.singleOrNull()
        if (now != null && attempt.from != null && now.item != attempt.from.item) synchronized(saved) { saved[path to attempt.from.item] = now }
        if (attempt.tell) notices.assigned(session, job, attempt.changed, attempt.from?.item?.texts("assigneeUserIds").orEmpty())
        return now
    }

    private sealed interface Settled {
        /** [copy]: the deadline as that change left it; null when it was not saved, or is no longer what is stored. */
        data class Known(val copy: DeadlineCopy?) : Settled
        data class Unknown(val answer: DeadlineSave) : Settled
    }

    /** Was [attempt] saved? Read from the server, nothing written. */
    private suspend fun settle(session: Session, job: DeadlineJob, path: String, attempt: Attempt): Settled {
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path)?.get("items") as? JsonArray ?: JsonArray(emptyList())
            val plan = plan(job, stored, attempt) ?: noAnswer()
            if (plan.text("message") == null && plan.saysChanged() == false) rowOf(job, attempt) else null
        }
        return when (result) {
            is TransactionResult.Committed -> Settled.Known(result.value?.let { confirmed(session, job, path, attempt, it) ?: return Settled.Unknown(DeadlineSave.RulesUnavailable) })
            is TransactionResult.Failed -> Settled.Unknown(DeadlineSave.Failed(result.code))
            else -> Settled.Unknown(DeadlineSave.RulesUnavailable)
        }
    }

    /** What one run of the transaction did. */
    private sealed interface Laid {
        data object Nothing : Laid
        data class Refused(val message: String) : Laid
        /** [row]: the changed deadline's row as written, its instants still epoch milliseconds. */
        data class Saved(val row: JsonObject) : Laid
    }

    /** What the runs of one transaction came to so far. */
    private class Runs {
        /** How many handed the change to the server. */
        @Volatile var sent = 0

        /** A run found the change stored already. */
        @Volatile var stored: Laid.Saved? = null
    }

    private suspend fun plan(job: DeadlineJob, stored: JsonArray, attempt: Attempt): JsonObject? = engine.deadlineListSavePlan(
        projectId = job.id, stored = stored, base = listOfNotNull(attempt.from?.item), next = listOf(attempt.changed), loaded = attempt.from?.let { listOf(it.raw) },
    )

    private fun JsonObject.saysChanged(): Boolean? = (this["changed"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

    /** The row [attempt] makes of the deadline it was made on; null when it changes nothing of it (the rulebook's comparison). */
    private suspend fun TransactionWriter.rowOf(job: DeadlineJob, attempt: Attempt): JsonObject? {
        val alone = plan(job, JsonArray(listOfNotNull(attempt.from?.raw)), attempt) ?: noAnswer()
        if (alone.saysChanged() ?: noAnswer() == false) return null
        return (alone["rows"] as? JsonArray)?.firstNotNullOfOrNull { row -> (row as? JsonObject)?.takeIf { it.text("source") == "next" }?.get("item") as? JsonObject } ?: noAnswer()
    }

    /** Reads the job's list, asks `deadlineListSavePlan` and writes exactly its answer. Run again when somebody else saved meanwhile. */
    private suspend fun TransactionWriter.lay(settings: String, path: String, job: DeadlineJob, attempt: Attempt, runs: Runs): Laid {
        val stored = read(path)?.get("items") as? JsonArray ?: JsonArray(emptyList())
        val plan = plan(job, stored, attempt) ?: noAnswer()
        plan.text("message")?.let { return Laid.Refused(it) }
        // Nothing to write: the change makes no difference, or it is stored already (an earlier run or press whose answer was lost).
        if (plan.saysChanged() ?: noAnswer() == false) return rowOf(job, attempt)?.let(Laid::Saved)?.also { runs.stored = it } ?: Laid.Nothing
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
        runs.sent++
        return Laid.Saved(write.changedRow)
    }

    /** [opened], or what this phone has since saved it as: the person's own second change is made on their first. */
    private fun newest(path: String, opened: DeadlineCopy): DeadlineCopy = synchronized(saved) {
        var copy = opened
        repeat(KEPT_COPIES) { copy = saved[path to copy.item] ?: return@synchronized copy }
        copy
    }

    companion object {
        /** `OFFLINE_ACTIONS` id of a deadline save (online only). iOS `OfflinePolicy` `deadlines.save`. */
        const val OFFLINE_ACTION = "deadlines.save"

        /** The most history lines one change adds (`DeadlineChangeBy.newIds`: a form save, up to three). */
        private const val HISTORY_IDS = 3

        /** Who and when for a change that is only asked about, never saved. */
        private val ASKING = DeadlineChangeBy("", 0, List(HISTORY_IDS) { "asking-$it" })
        private const val KEPT_COPIES = 50

        /** Firestore's answers that say the commit was turned down. Any other failure leaves open whether it was saved. */
        private val REFUSED = setOf(
            "invalid-argument", "not-found", "already-exists", "permission-denied", "failed-precondition", "aborted", "out-of-range", "unimplemented",
        )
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
