package us.projectplanner.android.data

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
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
import us.projectplanner.android.rulebook.DeadlineFormKept
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canManageDeadlines
import us.projectplanner.android.rulebook.deadlineCompleted
import us.projectplanner.android.rulebook.deadlineFileAttached
import us.projectplanner.android.rulebook.deadlineFormKept
import us.projectplanner.android.rulebook.deadlineFormOverNewer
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
@Serializable
data class DeadlineJob(val id: String, val smallWorks: Boolean, val name: String)

/** Somebody the form offers: the `users` id, the name shown, the [line] under it, and whether they are on this job (`deadlinePeopleForJob`). */
@Serializable
data class DeadlinePerson(val id: String, val name: String, val line: String = "", val isLive: Boolean = false)

/** The site audit a deadline is linked to: its id and the title stored with it. */
@Serializable
data class DeadlineAudit(val id: String, val title: String)

/** A deadline's file once it is up: the name it was picked with and its download link. */
data class DeadlineFile(val name: String, val url: String)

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
    /** The file picked on the form, once it is up ([AttachmentUploads]); null leaves the deadline's file as it is. */
    val file: DeadlineFile? = null,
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

    /** What is typed, as `deadlineFormValues` gives a form: what `deadlineFormOverNewer` keeps. The picked file is no part of it: it is given beside it, by name and link (P793). */
    fun values() = JsonObject(mapOf(
        "title" to JsonPrimitive(title),
        "detail" to JsonPrimitive(detail),
        "locations" to JsonArray(floors.map(String::trim).filter(String::isNotEmpty).map(::JsonPrimitive)),
        "trade" to JsonPrimitive(trade),
        "start" to JsonPrimitive(startDayKey),
        "due" to JsonPrimitive(dueDayKey.orEmpty()),
        "people" to JsonArray(people.map { JsonPrimitive(it.id) }),
        "critical" to JsonPrimitive(critical),
        "reminder" to JsonPrimitive(reminder),
        "auditId" to JsonPrimitive(siteAudit?.id.orEmpty()),
    ))

    /**
     * This form with [values] in it (`deadlineFormOverNewer`'s form). Whoever, and whichever audit, came from the stored
     * deadline goes by the name stored there: [kept], `deadlineFormKept` of it with this form's own people and audit.
     */
    internal fun with(values: JsonObject, kept: DeadlineFormKept): DeadlineDraft {
        fun on(name: String) = values[name] == JsonPrimitive(true)
        val named = people + kept.people.map { DeadlinePerson(it.id, it.name) }
        val audit = values.text("auditId").orEmpty()
        return copy(
            title = values.text("title").orEmpty(),
            detail = values.text("detail").orEmpty(),
            floors = values.texts("locations"),
            trade = values.text("trade"),
            dueDayKey = values.text("due")?.takeIf { it.isNotEmpty() },
            startDayKey = values.text("start"),
            critical = on("critical"),
            reminder = on("reminder"),
            people = values.texts("people").map { id -> named.firstOrNull { it.id.equals(id, ignoreCase = true) }?.copy(id = id) ?: DeadlinePerson(id, "") },
            siteAudit = if (audit.isEmpty()) null else siteAudit?.takeIf { it.id == audit } ?: DeadlineAudit(audit, kept.auditTitle.takeIf { kept.auditId == audit }.orEmpty()),
        )
    }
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

    /**
     * The rulebook refused it in its own [message]: something is missing, or somebody else changed or deleted that deadline
     * meanwhile. [newer]: the deadline as stored now, when it was changed; [deleted]: it is gone.
     */
    data class Refused(val message: String, val newer: DeadlineCopy? = null, val deleted: Boolean = false) : DeadlineSave

    /** The server refused it, or it was never sent; [code] is Firestore's. Nothing was written. */
    data class Failed(val code: String?) : DeadlineSave

    /**
     * It was sent and no answer came back: it may or may not be saved. Pressing again is safe ([DeadlineEditor]).
     * [newer]: the deadline as stored now, when somebody else has changed it since; [deleted]: they deleted it.
     */
    data class Unconfirmed(val newer: DeadlineCopy? = null, val deleted: Boolean = false) : DeadlineSave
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

    /** The form was closed: finds out whether changes whose answer never came were saved, as nobody will press again. Returns at once. */
    fun settleUnconfirmed()
}

/**
 * May this person add and change deadlines? The rulebook's own answer (`canManageDeadlines`, 1.166.0, §23); null when it
 * has none. An operative sees theirs, with nothing to change. The security rules do not check it: they let any member of
 * the company write a job's deadlines (web proposal P635).
 */
suspend fun mayManageDeadlines(engine: RulebookEngine, session: Session): Boolean? = engine.canManageDeadlines(signedInPerson(session))

/**
 * Changing a job's deadlines (parity A43, RULEBOOK §23 1.157.0 P241; iOS `DLStore` and `ProjectDeadlinesView.persistDeadlines`
 * → `FirebaseBackend.saveDeadlineChanges`; web `deadlineStore` / `deadlineSaver`). Online only
 * (`offlineAvailability('deadlines.save')`).
 *
 * - **The change** is the rulebook's: `deadlineFormSave` (then `deadlineFileAttached` for a file already uploaded),
 *   `deadlineRescheduled`, `deadlineProgressed`, `deadlineCompleted`
 *   or `deadlineReopened` on the deadline as the person opened it, by `personSignatureName` at this moment. Each gives
 *   the deadline with its history lines, or refuses in its own words.
 * - **The save** is one transaction: the job's list as stored now goes to `deadlineListSavePlan`, which lays the one
 *   change on it. A deadline somebody else changed or deleted meanwhile is left as theirs, and its message is shown. Rows
 *   kept are written back exactly as stored; a changed row's `timestampFields` become Timestamps. `items` and `set` are
 *   merged into the document with `writeMetadataFields(uid, 'android')` and the server time. The people on the job's
 *   deadlines (`settings/deadlineAssignments`) are its own partial update in the same transaction, written only when they
 *   differ, so an operative's jobs never lag behind (the website writes it straight after).
 * - **Two quick presses** (§23 "Two people at once"): one job's changes are saved one after another, and a second one
 *   made before the screen has caught up is made on the copy just saved ([newest]), so both are kept. A form is laid over
 *   that copy by `deadlineFormOverNewer`, as web's `deadlineFormChange`: what was not typed stays as the first left it.
 * - **A lost answer** never doubles or loses a change. Firestore runs the transaction again when a commit's answer is lost,
 *   also when that commit was saved: `deadlineListSavePlan` then finds this very change stored, which is [DeadlineSave.Saved]
 *   with its notice, not "nothing to save". With no answer at all it is [DeadlineSave.Unconfirmed] and kept ([Attempt]): the
 *   same press again sends the same change (same history ids), and any other change to that deadline first finds out whether
 *   it was saved and is then made on it. When nobody presses again it is looked up as the form closes and when the connection
 *   returns ([settleUnconfirmed]), so its notice still goes. A deadline changed since by somebody else still carries our
 *   change's history lines when ours was saved; without them it stays unconfirmed here. The form then says the rulebook's
 *   "Not saved yet…" (`deadlineFormOverNewer`), as web, though ours may have gone in first; Reschedule and the buttons say
 *   "Not confirmed".
 *   Who is newly assigned is worked out from the copy before the change, never a later read.
 *   The save runs in [scope] (the app's), so leaving the page meanwhile loses neither it nor its notice.
 * - **Notices** go out after the server has the save, for the form only: `deadlineAssignedNotices` ([DeadlineNotices]). After
 *   every change the deadline's reminder lines follow it ([DeadlineReminderSaving], 1.188.0 point 67), unless somebody else has
 *   changed it since: their save sees to it.
 * - The attached file is uploaded first, by the form ([AttachmentUploads]): a deadline never names a file that is not up.
 */
class DeadlineEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val notices: DeadlineNotices = DeadlineNotices.None,
    /** The account signed in on this phone now: only its own changes are looked up again. */
    private val signedIn: () -> String? = { null },
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val reminders: DeadlineReminderSaving = DeadlineReminderSaving.None,
) : DeadlineEditing {
    override val connection: StateFlow<Boolean> get() = online

    private val queues = ConcurrentHashMap<String, Mutex>()

    /** One change to the deadline [id] of [job]: what was [asked] of it as [opened], and what it was made on and into. */
    private class Attempt(
        val session: Session, val job: DeadlineJob, val path: String, val id: String,
        val asked: Any, val opened: DeadlineCopy?, val from: DeadlineCopy?, val changed: JsonObject, val tell: Boolean,
    ) {
        val key get() = path to id
        val settings get() = path.substringBeforeLast('/')

        /** The history lines this change adds; their ids are made for it alone. */
        private val lines = lineIds(changed) - lineIds(from?.item)

        /** Is this change in the history of the [stored] row? */
        fun isIn(stored: JsonObject): Boolean = lines.isNotEmpty() && lineIds(stored).containsAll(lines)

        private fun lineIds(item: JsonObject?): Set<String> =
            (item?.get("history") as? JsonArray)?.mapNotNull { (it as? JsonObject)?.text("id")?.let(::sameId) }?.toSet().orEmpty()
    }

    /** The change of each deadline (document, id) whose answer never came. */
    private val unconfirmed = ConcurrentHashMap<Pair<String, String>, Attempt>()

    /** New deadlines found saved by [settle] while their form may still be open: saving it again changes that one. */
    private val arrived = ConcurrentHashMap<Pair<String, String>, DeadlineCopy>()

    /** What each deadline this phone saved over has become, by document and the copy it was made on. */
    private val saved = object : LinkedHashMap<Pair<String, JsonObject>, DeadlineCopy>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, JsonObject>, DeadlineCopy>?) = size > KEPT_COPIES
    }

    init {
        scope.launch { online.collect { if (it) settleUnconfirmed() } }
    }

    override suspend fun blocked(session: Session): DeadlineSave? {
        if (!(mayManageDeadlines(engine, session) ?: return DeadlineSave.RulesUnavailable)) return DeadlineSave.NotAllowed
        val availability = engine.offlineAvailability(OFFLINE_ACTION) ?: return DeadlineSave.RulesUnavailable
        if (online.value || availability == OfflineAvailability.ALLOWED_OFFLINE) return null
        return DeadlineSave.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return DeadlineSave.RulesUnavailable)
    }

    override suspend fun create(session: Session, job: DeadlineJob, id: String, draft: DeadlineDraft): DeadlineSave = form(session, job, null, id, draft)

    override suspend fun edit(session: Session, job: DeadlineJob, opened: DeadlineCopy, draft: DeadlineDraft): DeadlineSave =
        form(session, job, opened, opened.item.text("id").orEmpty(), draft)

    private suspend fun form(session: Session, job: DeadlineJob, opened: DeadlineCopy?, id: String, draft: DeadlineDraft): DeadlineSave =
        change(session, job, opened, id, asked = draft, tell = true) { from, by ->
            // Made on what this phone has saved since the form was opened: only what was typed goes over it, or the form would put back the rest as it was.
            val now = if (opened == null || from == null || from == opened.item) draft else {
                val over = engine.deadlineFormOverNewer(opened.item, draft.values(), from, session.timeZone) ?: return@change null
                draft.with(over.form, engine.deadlineFormKept(from, draft.people.map { it.id }, listOfNotNull(draft.siteAudit?.id)) ?: return@change null)
            }
            formed(session, job, from, id, now, by)
        }

    private suspend fun formed(session: Session, job: DeadlineJob, from: JsonObject?, id: String, draft: DeadlineDraft, by: DeadlineChangeBy): DeadlineChange? {
        val context = JsonObject(mapOf(
            "id" to JsonPrimitive(id),
            "projectId" to JsonPrimitive(job.id),
            "contextKind" to JsonPrimitive(deadlineContextKind(job.smallWorks)),
            "userId" to JsonPrimitive(session.uid),
        ))
        val made = engine.deadlineFormSave(from, draft.json(), context, by, session.timeZone)
        // The file is attached to the deadline as it will be saved, unless that very file is on it already.
        val file = draft.file?.takeIf { from?.text("fileURL") != it.url }
        if (made !is DeadlineChange.Changed || file == null) return made
        return engine.deadlineFileAttached(made.item, file.name, file.url, by.copy(newIds = listOf(newId())))?.let(DeadlineChange::Changed)
    }

    override suspend fun formRefusal(session: Session, job: DeadlineJob, opened: DeadlineCopy?, id: String, draft: DeadlineDraft): DeadlineSave? =
        refusal(formed(session, job, opened?.item, id, draft.copy(file = null), ASKING))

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
        val path = "organizations/${session.organizationId}/settings/$documentId"
        val key = path to sameId(id)
        val work = scope.async {
            queue(path).withLock {
                val before = unconfirmed[key]
                if (before != null && before.asked == asked && before.opened?.item == opened?.item) return@withLock send(before, again = true)
                if (before != null) settle(before)?.let { return@withLock it }
                val from = (opened ?: arrived[key])?.let { newest(path, it) }
                val changed = when (val made = make(from?.item, DeadlineChangeBy(author, nowMs(), List(HISTORY_IDS) { newId() }))) {
                    null -> return@withLock none
                    is DeadlineChange.Refused -> return@withLock DeadlineSave.Refused(made.message)
                    is DeadlineChange.Changed -> made.item
                }
                send(Attempt(session, job, path, key.second, asked, opened, from, changed, tell), again = false)
            }
        }
        try {
            return work.await()
        } catch (left: CancellationException) {
            // The page was left while it was being saved, so nobody will press again.
            scope.launch { work.join(); settleUnconfirmed() }
            throw left
        }
    }

    private fun queue(path: String) = queues.getOrPut(path) { Mutex() }

    /** Sends [attempt]; [again]: it was sent before and never answered. */
    private suspend fun send(attempt: Attempt, again: Boolean): DeadlineSave {
        val runs = Runs()
        val result = writer.transaction(attempt.session.uid, SyncWriteTrigger.USER_ACTION) { lay(attempt, runs) }
        // Found stored by a run whose own answer was then lost: it is saved.
        val laid = (result as? TransactionResult.Committed)?.value ?: runs.stored
        if (laid != null) {
            unconfirmed.remove(attempt.key)
            return when (laid) {
                Laid.Nothing -> DeadlineSave.NothingToSave
                is Laid.Refused -> {
                    val newer = laid.stored?.let { read(attempt, it) }
                    // Sent before with no answer: that one may have been saved before theirs, so this is no "not saved".
                    val deleted = laid.stored == null
                    if (again || runs.sent > 0) DeadlineSave.Unconfirmed(newer, deleted) else DeadlineSave.Refused(laid.message, newer, deleted)
                }
                is Laid.Saved -> {
                    confirmed(attempt, laid)
                    DeadlineSave.Saved(attempt.changed.text("id").orEmpty())
                }
            }
        }
        val refused = result is TransactionResult.Failed && result.code in REFUSED
        if (again || runs.sent > 1 || runs.sent == 1 && !refused) {
            unconfirmed[attempt.key] = attempt
            return DeadlineSave.Unconfirmed()
        }
        return when (result) {
            is TransactionResult.Failed -> DeadlineSave.Failed(result.code)
            TransactionResult.NotAllowed -> DeadlineSave.NotAllowed
            else -> DeadlineSave.RulesUnavailable
        }
    }

    private suspend fun read(attempt: Attempt, row: JsonObject): DeadlineCopy? =
        engine.parseDeadlineItems(listOf(row), attempt.job.id, attempt.session.timeZone)?.singleOrNull()

    /** The server has [attempt]: the next change is made on it, whoever it put on the deadline is told, and its reminders follow. The deadline as it left it. */
    private suspend fun confirmed(attempt: Attempt, laid: Laid.Saved): DeadlineCopy? {
        // Changed since by somebody else: nothing is kept, so a change still open here meets theirs instead of replacing it.
        val now = laid.row?.let { read(attempt, it) }
        if (now != null && attempt.from != null && now.item != attempt.from.item) synchronized(saved) { saved[attempt.path to attempt.from.item] = now }
        if (attempt.tell) notices.assigned(attempt.session, attempt.job, attempt.changed, attempt.from?.item?.texts("assigneeUserIds").orEmpty())
        if (now != null) reminders.saved(attempt.session, attempt.job, now.item, attempt.from?.item)
        return now
    }

    override fun settleUnconfirmed() {
        if (unconfirmed.isEmpty()) return
        scope.launch {
            for (attempt in unconfirmed.values.toList()) queue(attempt.path).withLock {
                if (unconfirmed[attempt.key] !== attempt) return@withLock
                if (attempt.session.uid == signedIn()) settle(attempt) else unconfirmed.remove(attempt.key)
            }
        }
    }

    /**
     * Was [attempt] saved? Read from the server, nothing written. Null once that is known: its notice has gone if it was,
     * and it is no longer kept. Else what to say, and it is asked again later.
     */
    private suspend fun settle(attempt: Attempt): DeadlineSave? {
        val result = writer.transaction(attempt.session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = items(attempt)
            landed(attempt, stored, plan(stored, attempt) ?: noAnswer())
        }
        return when (result) {
            is TransactionResult.Committed -> {
                unconfirmed.remove(attempt.key)
                val now = result.value?.let { confirmed(attempt, it) }
                if (now != null && attempt.from == null) arrived[attempt.key] = now
                null
            }
            is TransactionResult.Failed -> DeadlineSave.Unconfirmed()
            else -> DeadlineSave.RulesUnavailable
        }
    }

    /** What one run of the transaction did. */
    private sealed interface Laid {
        data object Nothing : Laid
        /** [stored]: the deadline as stored now, or null when it is gone. */
        data class Refused(val message: String, val stored: JsonObject?) : Laid
        /** [row]: the changed deadline's row as written, its instants still epoch milliseconds; null: somebody else has changed it since. */
        data class Saved(val row: JsonObject?) : Laid
    }

    /** What the runs of one transaction came to so far. */
    private class Runs {
        /** How many handed the change to the server. */
        @Volatile var sent = 0

        /** A run found the change stored already. */
        @Volatile var stored: Laid.Saved? = null
    }

    private suspend fun plan(stored: JsonArray, attempt: Attempt): JsonObject? = engine.deadlineListSavePlan(
        projectId = attempt.job.id, stored = stored, base = listOfNotNull(attempt.from?.item), next = listOf(attempt.changed), loaded = attempt.from?.let { listOf(it.raw) },
    )

    private fun JsonObject.saysChanged(): Boolean? = (this["changed"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

    /** The job's list as stored now. */
    private suspend fun TransactionWriter.items(attempt: Attempt): JsonArray = read(attempt.path)?.get("items") as? JsonArray ?: JsonArray(emptyList())

    /**
     * [attempt] when it is what is stored ([plan] over [stored] finds nothing left to write), or when it was stored and
     * somebody else has changed the deadline since. Null: it is not there, or changes nothing.
     */
    private suspend fun TransactionWriter.landed(attempt: Attempt, stored: JsonArray, plan: JsonObject): Laid.Saved? {
        if (plan.text("message") != null) return if (stored.row(attempt.id)?.let(attempt::isIn) == true) Laid.Saved(null) else null
        return if (plan.saysChanged() ?: noAnswer()) null else rowOf(attempt)?.let(Laid::Saved)
    }

    /** The row [attempt] makes of the deadline it was made on; null when it changes nothing of it (the rulebook's comparison). */
    private suspend fun TransactionWriter.rowOf(attempt: Attempt): JsonObject? {
        val alone = plan(JsonArray(listOfNotNull(attempt.from?.raw)), attempt) ?: noAnswer()
        if (alone.saysChanged() ?: noAnswer() == false) return null
        return (alone["rows"] as? JsonArray)?.firstNotNullOfOrNull { row -> (row as? JsonObject)?.takeIf { it.text("source") == "next" }?.get("item") as? JsonObject } ?: noAnswer()
    }

    /** Reads the job's list, asks `deadlineListSavePlan` and writes exactly its answer. Run again when somebody else saved meanwhile. */
    private suspend fun TransactionWriter.lay(attempt: Attempt, runs: Runs): Laid {
        val stored = items(attempt)
        val plan = plan(stored, attempt) ?: noAnswer()
        // Stored already: an earlier run or press whose answer was lost.
        landed(attempt, stored, plan)?.let { runs.stored = it; return it }
        plan.text("message")?.let { return Laid.Refused(it, stored.row(attempt.id)) }
        if (plan.saysChanged() ?: noAnswer() == false) return Laid.Nothing
        val write = DeadlineListWrite.from(plan, stored, { ms -> timestampOf(ms) }, { seconds, nanos -> timestamp(seconds, nanos) }) ?: noAnswer()
        val people = plan["assignments"] as? JsonObject
        val peoplePath = people?.let { "${attempt.settings}/${it.text("documentId") ?: noAnswer()}" }
        val storedPeople = peoplePath?.let { read(it) }

        setMerge(attempt.path, write.fields, withMetadata = true, serverTimeFields = plan.texts("serverTimeFields"), tokens = write.tokens)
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

/** One id however it is written (§1: trimmed, any letter case), as `deadlineListSavePlan` compares them. */
private fun sameId(id: String): String = id.trim().lowercase()

/** The row of the deadline [id] in a stored list. */
private fun JsonArray.row(id: String): JsonObject? = firstNotNullOfOrNull { row -> (row as? JsonObject)?.takeIf { it.text("id")?.let(::sameId) == id } }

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
