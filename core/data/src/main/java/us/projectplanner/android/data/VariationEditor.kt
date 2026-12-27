package us.projectplanner.android.data

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.NewVariation
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.VariationActor
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.VariationSaveFields
import us.projectplanner.android.rulebook.VariationTrackerText
import us.projectplanner.android.rulebook.VariationWrite
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.mergeVariationSources
import us.projectplanner.android.rulebook.newVariationRow
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseVariationDocuments
import us.projectplanner.android.rulebook.parseVariationLogDocument
import us.projectplanner.android.rulebook.parseVariationTrades
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.variationCopyDocumentIds
import us.projectplanner.android.rulebook.variationEditFields
import us.projectplanner.android.rulebook.variationEvidenceAddWriteFields
import us.projectplanner.android.rulebook.variationEvidenceKeys
import us.projectplanner.android.rulebook.variationEvidenceRemovalWriteFields
import us.projectplanner.android.rulebook.variationFields
import us.projectplanner.android.rulebook.variationItemCopyFields
import us.projectplanner.android.rulebook.variationLogEntryFields
import us.projectplanner.android.rulebook.variationLogItems
import us.projectplanner.android.rulebook.variationLogSave
import us.projectplanner.android.rulebook.variationParentIdForms
import us.projectplanner.android.rulebook.variationRowWithCounters
import us.projectplanner.android.rulebook.variationRowWithStatus
import us.projectplanner.android.rulebook.variationSaveRow
import us.projectplanner.android.rulebook.variationStatusChangeFields
import us.projectplanner.android.rulebook.variationTradeOptions
import us.projectplanner.android.rulebook.variationTradesDocumentId
import us.projectplanner.android.rulebook.variationTradesWriteFields

/**
 * The job a variation belongs to. [name] is the job as stored on it (`parentName`; iOS `VariationNumbering.parentName`): the
 * rulebook's answer ([VariationsPage.jobStoredName], `variationParentName`), never put together by a caller. For a
 * renumber's notice it is the name already stored on the job's variations ([VariationTrackerBase.job]).
 */
data class VariationJob(val id: String, val kind: String, val name: String) {
    /** The stored `parentType`. */
    internal val parentType: String get() = if (kind == SMALL_WORKS) "smallWork" else "project"

    internal companion object {
        const val SMALL_WORKS = "smallWorks"
    }
}

/**
 * What the editor holds when Save is pressed. The lines are stored rows as the rulebook's line builders made them
 * (`variationLabourLineFields` …), or as `variationSaveRow` read them when nobody touched them.
 */
data class VariationFormInput(
    /** The number field as shown. Used for a new variation only: an edit never changes the number (iOS "fixed"). */
    val voNumber: String,
    val heading: String,
    val description: String,
    val labour: List<JsonObject> = emptyList(),
    val materials: List<JsonObject> = emptyList(),
    val customLines: List<JsonObject> = emptyList(),
    val subcontractorLines: List<JsonObject> = emptyList(),
) {
    /** [row] (`variationSaveRow`) holding what the form holds; its number, status and files stay. */
    fun over(row: JsonObject): JsonObject = JsonObject(
        row + mapOf(
            "heading" to JsonPrimitive(heading.trim()),
            "description" to JsonPrimitive(description),
            "labour" to JsonArray(labour),
            "materials" to JsonArray(materials),
            "customLines" to JsonArray(customLines),
            "subcontractorLines" to JsonArray(subcontractorLines),
        ),
    )

    /** [row] with only the lines the form holds too, by their ids: one it never had is not one it took off. */
    internal fun linesOf(row: JsonObject): JsonObject = JsonObject(
        row + mapOf("labour" to labour, "materials" to materials, "customLines" to customLines, "subcontractorLines" to subcontractorLines).mapValues { (kind, mine) ->
            val ids = mine.map { it.text("id") }.toSet()
            JsonArray((row[kind] as? JsonArray).orEmpty().filter { (it as? JsonObject)?.text("id") in ids })
        },
    )

    internal companion object {
        val TEXTS = listOf("heading", "description")
        val LINES = listOf("labour", "materials", "customLines", "subcontractorLines")

        /** The fields [over] gives. */
        val TYPED = TEXTS + LINES
    }
}

/** What a variation save came to. */
sealed interface VariationSave {
    /**
     * The variation and both its copies are saved. [copyNote]: all but its entry in the job's log, which has no room left
     * ([savingWithLog]); the rulebook's words for that, to be shown.
     */
    data class Saved(val variationId: String, val copyNote: String? = null) : VariationSave

    /** Nothing had changed: nothing was written (RULEBOOK §1). */
    data object Unchanged : VariationSave

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : VariationSave

    /**
     * The rulebook refused it (the number is taken, or the variation is gone); its own words. Nothing written. [removed]: an
     * earlier press of Add saved it and somebody removed it since, so the next press adds what was typed under a new id.
     */
    data class Refused(val message: String, val removed: Boolean = false) : VariationSave

    /** The person has no name and no email to store as who did it ([variationActorName]). Nothing written. */
    data object NoName : VariationSave

    /** "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : VariationSave

    /** The server refused it or it could not be sent; [message] is why in plain words. Nothing written. */
    data class Failed(val message: String) : VariationSave
}

/** The stored variation the editor opens on. */
sealed interface VariationOpened {
    /** [row] is `variationSaveRow` of the stored document: what an edit is compared with. */
    data class Ready(val row: JsonObject) : VariationOpened
    data object RulesUnavailable : VariationOpened

    /** It could not be read. */
    data object NotRead : VariationOpened
}

/**
 * The name a new variation and a status change store for who did it: `personSignatureName`, as web stores it (first name
 * and surname, else the email; iOS does the same in Swift). Null without an answer; "" for a person with neither, for whom
 * web and iOS store different words ("Someone", "Unknown"; P596, known issue #519), so nothing that stores a name is saved.
 */
suspend fun variationActorName(engine: RulebookEngine, session: Session): String? = engine.personSignatureName(session.user)?.trim()

/** Saving variations, as the editor and the detail page use it (a fake in their tests). */
interface VariationSaving {
    val online: StateFlow<Boolean>

    /** Whether a save may be made now: online only. */
    suspend fun gate(): ActionGate

    /** The organisation's own trades (`settings/variationTrades`); null when they could not be read. */
    suspend fun savedTrades(session: Session): List<String>?

    /** Adds [trade] to the organisation's own trades. [VariationSave.Unchanged]: it is a standard trade or there already. */
    suspend fun saveTrade(session: Session, trade: String): VariationSave

    /**
     * The variation to edit. [jobId]: its job, so one that is only in the older settings copies opens from the copy the
     * page shows (known issue #511), as on iOS.
     */
    suspend fun open(session: Session, variationId: String, jobId: String? = null): VariationOpened

    /** The id for a new variation: made once when its form opens, so pressing Save again is the same variation. */
    fun newId(): String

    /**
     * Add variation [id] ([newId]). [existing] is every variation of the job, removed ones included; [prefix] and
     * [padding] are the tracker's. Already saved by an earlier press whose reply was lost: it is never written over.
     */
    suspend fun add(session: Session, id: String, job: VariationJob, form: VariationFormInput, existing: List<JsonObject>, prefix: String, padding: Int): VariationSave

    /**
     * Edit: only what differs from [opened], the row the editor opened on, laid over the variation as it is stored now: two
     * people who each add a line both keep theirs (rulebook 1.198.0).
     */
    suspend fun edit(session: Session, opened: JsonObject, form: VariationFormInput): VariationSave

    /** Open, Submitted or Closed. The current status again writes nothing. [jobId]: as [open]'s. */
    suspend fun setStatus(session: Session, variationId: String, status: String, jobId: String? = null): VariationSave
}

/** One uploaded evidence file, as it goes on the variation: what was really uploaded (§22 "Evidence"). */
@Serializable
data class VariationEvidenceFile(
    val id: String,
    val fileName: String,
    /** The type `uploadAllowed` read from its bytes. */
    val contentType: String,
    val sizeBytes: Long,
    val storagePath: String,
    val downloadUrl: String,
    val uploadedAtMs: Long,
)

/** What putting uploaded files on a variation came to; files by their Storage path. */
data class VariationEvidenceLink(
    /** On the variation now. */
    val linked: Set<String> = emptySet(),
    /** Known not to be on it: only these may be deleted again. One in neither set is kept (nothing deleted on a guess). */
    val notLinked: Set<String> = emptySet(),
    /** How many of them `VARIATION_EVIDENCE_MAX_FILES` left out. */
    val overLimit: Int = 0,
    /** Why they could not be put on it. */
    val problem: VariationSave? = null,
    /** As [VariationSave.Saved.copyNote]. */
    val copyNote: String? = null,
)

/** The evidence of a saved variation, as the editor uses it (a fake in its tests). */
interface VariationEvidenceSaving {
    /** Puts uploaded [files] on variation [variationId], tried twice as web and iOS. [jobId]: as [VariationSaving.open]'s. */
    suspend fun linkEvidence(session: Session, variationId: String, files: List<VariationEvidenceFile>, jobId: String? = null): VariationEvidenceLink

    /** Takes one file off it and records that on `removedEvidence`. Unchanged: it was no longer on it. The file itself is not touched. */
    suspend fun removeEvidence(session: Session, variationId: String, evidenceId: String, jobId: String? = null): VariationSave
}

/**
 * RULEBOOK §22 "Two saves at once" (1.168.0), web `savingWithLog`: Firestore refuses a document over 1 MiB as
 * `invalid-argument`, and with it everything saved with it. A job's log with no room for the entry never stops the save
 * itself: [save] runs again without the entry (its argument `full`), and says that the copy did not update.
 */
internal suspend fun <T> savingWithLog(save: suspend (full: Boolean) -> TransactionResult<T>): TransactionResult<T> {
    val result = save(false)
    return if ((result as? TransactionResult.Failed)?.code == LOG_FULL) save(true) else result
}

/** Firestore's code for a document that is too big, as [us.projectplanner.android.data.write.WriteSink.errorCode] gives it. */
internal const val LOG_FULL = "invalid-argument"

/**
 * All a save writes on the job's log at [path] when it has no room (web `writeLogIn`): its `updatedAt`, so that another
 * save of the job at the same moment still runs again. Only a [stored] one is replaced: a new field would not fit either.
 */
internal fun TransactionWriter.touchLog(path: String, stored: JsonObject?) {
    if ((stored?.get("updatedAt") ?: JsonNull) !is JsonNull) update(path, RulebookWrite(JsonObject(emptyMap())), withMetadata = false, serverTimeFields = listOf("updatedAt"))
}

/**
 * Every variation of the job as the server has it, one stored under its old id form too (`variationParentIdForms`): its
 * number counts. Null without an answer.
 *
 * The page listens to this same query, and Firestore answers a second read of exactly that query from the listener's copy, which
 * can be behind. The limit (Firestore's largest) makes it a query of its own (web `jobVariationsServerQuery`).
 */
internal suspend fun UserDeleteReads.jobVariations(engine: RulebookEngine, organizationId: String, jobId: String): ServerRead<List<StoredDocument>>? =
    engine.variationParentIdForms(jobId)?.let { query("organizations/$organizationId/variations", inField = "parentId", inValues = it, limit = 10_000) }

/**
 * Adds, edits and changes the status of a variation (parity A52, RULEBOOK §22 "Saving a variation" 1.146.0). iOS:
 * `FirebaseBackend.saveVariation`, `VariationEditorSheet.save`, `VariationDetailView.applyStatus`; web:
 * `variationStorage.ts` `createVariation`, `updateVariation`, `setVariationStatus`.
 *
 * Each save is one Firestore transaction on the three documents a variation lives in: `variations/{id}`, its copy
 * `settings/variationItem_{id}` and its entry in the job's log `settings/variations_{jobId}`. All three or none: web
 * and iOS write the copies after the variation and warn when one fails, which happens here only for a log with no room
 * left ([savingWithLog]). A variation made before `variations/{id}` existed is only in the copies: it opens from the
 * newest one and its first save writes the whole document beside them ([changeCopies], known issue #511).
 *
 * Every document, partial update, date path and message is the rulebook's; the writer adds
 * `writeMetadataFields(uid, 'android')` and the server's `updatedAt`.
 *
 * Online only: `variations.save` is not in the rulebook's `OFFLINE_ACTIONS`, and the rulebook answers an unlisted
 * action with online only.
 */
class VariationEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    /** The job's variations on the server, asked for as one is added. */
    private val reads: UserDeleteReads,
    private val gate: OfflineGate,
    override val online: StateFlow<Boolean>,
    private val notices: VariationNotices,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val makeId: () -> String = { UUID.randomUUID().toString().uppercase() },
) : VariationSaving, VariationEvidenceSaving {

    override fun newId(): String = makeId()

    /** The new variations whose "New variation added" has gone: a form saved again (its files did not arrive) tells nobody twice. */
    private val told = ConcurrentHashMap.newKeySet<String>()

    /** New variations last sent without their entry in the job's log: said also when the reply was lost and Save is pressed again. */
    private val notInLog = ConcurrentHashMap.newKeySet<String>()

    /**
     * New variations as this phone last sent them. When the reply was lost and Save is pressed again, that is what this person's
     * changes are counted from, not what is stored by then: a line somebody else added to it meanwhile is not theirs to remove.
     */
    private val made = ConcurrentHashMap<String, JsonObject>()

    /** Edits sent since the form opened whose reply never came, by the variation's id ([countedFrom]). */
    private val unanswered = ConcurrentHashMap<String, List<JsonObject>>()

    override suspend fun gate(): ActionGate = gate.gate(ACTION, online.value)

    override suspend fun savedTrades(session: Session): List<String>? {
        val id = engine.variationTradesDocumentId() ?: return null
        return when (val read = reader.serverThenCache(settings(session.organizationId, id))) {
            is DocumentRead.Found -> engine.parseVariationTrades(FirestoreJson.document(read.data))
            DocumentRead.Missing -> engine.parseVariationTrades(null)
            is DocumentRead.Failed -> null
        }
    }

    /**
     * iOS `addCustomVariationTrade`: against the list as it is stored now, so another phone's trade stays. "In the list
     * already", whatever its capitals, is `variationTradeOptions`'s answer: the list is no longer with the trade added.
     */
    override suspend fun saveTrade(session: Session, trade: String): VariationSave {
        blocked()?.let { return it }
        val id = engine.variationTradesDocumentId() ?: return VariationSave.RulesUnavailable
        val path = settings(session.organizationId, id)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path)
            val own = engine.parseVariationTrades(stored) ?: noAnswer()
            val now = engine.variationTradeOptions(own) ?: noAnswer()
            val withIt = engine.variationTradeOptions(own + trade) ?: noAnswer()
            if (withIt.size == now.size) return@transaction VariationSave.Unchanged
            val fields = (engine.variationTradesWriteFields(stored, listOf(trade)) ?: noAnswer()).value ?: return@transaction VariationSave.Unchanged
            if (stored == null) setMerge(path, fields, withMetadata = true) else update(path, RulebookWrite(fields), withMetadata = true)
            VariationSave.Saved(id)
        }
        return outcome(result)
    }

    override suspend fun open(session: Session, variationId: String, jobId: String?): VariationOpened {
        val org = session.organizationId
        unanswered -= variationId
        val read = reader.serverThenCache(variation(org, variationId))
        // Web's rules refuse the read of one that is not there: only then the copies.
        val notThere = read is DocumentRead.Missing || (read as? DocumentRead.Failed)?.refused == true
        val stored = when {
            read is DocumentRead.Found -> FirestoreJson.document(read.data)
            jobId == null || !notThere -> null
            else -> {
                val paths = paths(org, variationId, jobId) ?: return VariationOpened.RulesUnavailable
                val (item, log) = listOf(paths.item, paths.log).map { path ->
                    when (val copy = reader.serverThenCache(path)) {
                        is DocumentRead.Found -> FirestoreJson.document(copy.data)
                        DocumentRead.Missing -> null
                        is DocumentRead.Failed -> return VariationOpened.NotRead
                    }
                }
                val copy = newestCopy(org, variationId, jobId, item, log) ?: return VariationOpened.RulesUnavailable
                copy.value?.document?.takeUnless { it.flag("isDeleted") == true }
            }
        } ?: return VariationOpened.NotRead
        val row = engine.variationSaveRow(variationId, stored, nowMs()) ?: return VariationOpened.RulesUnavailable
        return VariationOpened.Ready(row)
    }

    override suspend fun add(session: Session, id: String, job: VariationJob, form: VariationFormInput, existing: List<JsonObject>, prefix: String, padding: Int): VariationSave {
        blocked()?.let { return it }
        val who = VariationActor(session.uid, variationActorName(engine, session) ?: return VariationSave.RulesUnavailable)
        if (who.name.isEmpty()) return VariationSave.NoName
        val org = session.organizationId
        val at = nowMs()
        val shown = existing.filterNot { it.text("id").equals(id, ignoreCase = true) }.map(::numberRow)
        fun input(others: List<JsonObject>) = JsonObject(
            mapOf(
                "id" to JsonPrimitive(id),
                "organizationId" to JsonPrimitive(org),
                "parentType" to JsonPrimitive(job.parentType),
                "parentId" to JsonPrimitive(job.id),
                "parentName" to JsonPrimitive(job.name),
                "origin" to JsonPrimitive("app"),
                "voNumber" to JsonPrimitive(form.voNumber),
                "heading" to JsonPrimitive(form.heading),
                "description" to JsonPrimitive(form.description),
                "labour" to JsonArray(form.labour),
                "materials" to JsonArray(form.materials),
                "customLines" to JsonArray(form.customLines),
                "subcontractorLines" to JsonArray(form.subcontractorLines),
                "existing" to JsonArray(others),
                "tracker" to JsonObject(mapOf("prefix" to JsonPrimitive(prefix), "padding" to JsonPrimitive(padding))),
                "actor" to who.json,
                "nowMs" to JsonPrimitive(at),
            ),
        )
        var row = when (val made = engine.newVariationRow(input(shown))) {
            null -> return VariationSave.RulesUnavailable
            is NewVariation.Refused -> return VariationSave.Refused(made.message)
            is NewVariation.Row -> made.row
        }
        val paths = paths(org, id, job.id) ?: return VariationSave.RulesUnavailable
        var earlier: JsonObject? = null
        val result = saving(session) { full ->
            // The item copy first: web's rules refuse a read of a `variations` document that is not there, and allow one
            // of a missing settings document. The copy is created with the variation, so it is there only after a save.
            val before = if (read(paths.item) != null) read(paths.variation) else null
            earlier = before
            if (before != null) return@saving if (before.flag("isDeleted") == true) VariationSave.Refused(engine.textConstant(GONE) ?: noAnswer(), removed = true) else saved(id, id in notInLog)
            val log = read(paths.log)
            // Asked again with what the job has now: a number someone else was given since the page loaded is refused,
            // never issued twice, and the place comes after theirs. Every save writes the log, so the transaction runs
            // again when one lands in between.
            val logged = log?.let { engine.parseVariationLogDocument(job.id, it) ?: noAnswer() }.orEmpty()
            // One can be missing from the log too (no room left, an older app whose copy did not save). As web's
            // `rowsSavedSince`, in this order: the log, then the job's variations from the server, in every run. One saved
            // after they are read changes the log read before them, and the save runs again.
            val listed = when (val read = reads.jobVariations(engine, org, job.id)) {
                null -> noAnswer()
                is ServerRead.Failed -> fail(read.message, read.code)
                is ServerRead.Found -> engine.parseVariationDocuments(read.value) ?: noAnswer()
            }
            val others = (shown + (listed + logged).filterNot { it.text("id").equals(id, ignoreCase = true) }.map(::numberRow)).distinct()
            row = when (val made = engine.newVariationRow(input(others))) {
                null -> noAnswer()
                is NewVariation.Refused -> return@saving VariationSave.Refused(made.message)
                is NewVariation.Row -> made.row
            }
            val whole = engine.variationFields(row) ?: noAnswer()
            val entry = engine.variationLogEntryFields(null, row) ?: noAnswer()
            val copy = engine.variationItemCopyFields(row, org) ?: noAnswer()
            createWhole(paths.variation, whole)
            createWhole(paths.item, whole.copy(fields = JsonObject(whole.fields + copy)))
            saveLog(paths.log, log, entry, job.id, job.parentType, org, full)
            made[id] = row
            if (full) notInLog += id else notInLog -= id
            saved(id, full)
        }
        val saved = outcome(result)
        if (saved !is VariationSave.Saved) return saved
        val stored = earlier?.let { engine.variationSaveRow(id, it, nowMs()) ?: return VariationSave.RulesUnavailable }
        // Saved by the earlier press: what was typed since goes in as an edit. What was sent is not known once Android has closed
        // the app: then a stored line that is not on the form stays, for it can be somebody else's.
        val sent = made[id]
        val since = stored?.let { edit(session, if (sent == null) form.linesOf(it) else JsonObject(it + sent.filterKeys(VariationFormInput.TYPED::contains)), form) }
        if (sent != null && (since is VariationSave.Saved || since == VariationSave.Unchanged)) made[id] = form.over(sent)
        if (since != null && since !is VariationSave.Saved && since != VariationSave.Unchanged) return since
        if (told.add(id)) notices.added(session, job, stored?.let { JsonObject(row + ("voNumber" to (it["voNumber"] ?: JsonNull))) } ?: row)
        return since as? VariationSave.Saved ?: saved
    }

    override suspend fun edit(session: Session, opened: JsonObject, form: VariationFormInput): VariationSave {
        blocked()?.let { return it }
        val id = opened.text("id") ?: return VariationSave.RulesUnavailable
        val typed = form.over(opened)
        val base = engine.variationRowWithCounters(countedFrom(opened, typed, unanswered[id].orEmpty())) ?: return VariationSave.RulesUnavailable
        val same = engine.variationRowWithCounters(typed) ?: return VariationSave.RulesUnavailable
        // Who edited it is stored with a change, and is not a change by itself.
        if ((engine.variationEditFields(base, same) ?: return VariationSave.RulesUnavailable).isEmpty) return VariationSave.Unchanged
        val next = JsonObject(same + mapOf("updatedByUid" to JsonPrimitive(session.uid), "updatedAtMs" to JsonPrimitive(nowMs())))
        val result = change(session, id, opened.text("parentId")) { stored ->
            Change(base, next, engine.variationEditFields(base, next, stored) ?: noAnswer(), stored = stored)
        }
        when (result) {
            is VariationSave.Saved, VariationSave.Unchanged -> unanswered -= id
            is VariationSave.Failed, is VariationSave.Offline -> unanswered.merge(id, listOf(typed)) { sent, now -> sent + now }
            else -> Unit
        }
        return result
    }

    /**
     * What an edit is counted from: [opened], the variation as the form opened it. After a save whose reply was lost ([sent])
     * that save may be stored, so where the form ([typed]) is back to what it opened with, or no longer has a line it added,
     * it is counted from what was sent: else a line added, sent and then removed again would stay, as somebody else's does.
     */
    private fun countedFrom(opened: JsonObject, typed: JsonObject, sent: List<JsonObject>): JsonObject {
        if (sent.isEmpty()) return opened
        fun was(now: JsonElement?, typed: JsonElement?, sent: List<JsonElement?>): JsonElement? = sent.filter { it != now }.let { other -> if (typed != now || other.isEmpty()) now else other.last() }
        fun lines(row: JsonObject, kind: String) = (row[kind] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().associateBy { it.text("id").orEmpty() }
        val texts = VariationFormInput.TEXTS.associateWith { key -> was(opened[key], typed[key], sent.map { it[key] }) ?: JsonNull }
        val lists = VariationFormInput.LINES.associateWith { kind ->
            val (now, mine) = lines(opened, kind) to lines(typed, kind)
            val before = sent.map { lines(it, kind) }
            JsonArray((now.keys + before.flatMap { it.keys }).distinct().mapNotNull { id -> was(now[id], mine[id], before.map { it[id] }) })
        }
        return JsonObject(opened + texts + lists)
    }

    override suspend fun setStatus(session: Session, variationId: String, status: String, jobId: String?): VariationSave {
        blocked()?.let { return it }
        val who = VariationActor(session.uid, variationActorName(engine, session) ?: return VariationSave.RulesUnavailable)
        if (who.name.isEmpty()) return VariationSave.NoName
        val at = nowMs()
        return change(session, variationId, jobId) { stored ->
            val row = engine.variationSaveRow(variationId, stored, at) ?: noAnswer()
            if (row.text("status") == status) return@change null
            Change(
                base = row,
                next = engine.variationRowWithStatus(row, status, who, at) ?: noAnswer(),
                write = engine.variationStatusChangeFields(row, status, who, at) ?: noAnswer(),
            )
        }
    }

    // MARK: - Evidence (§22 "Evidence", §24; iOS `linkVariationEvidence`, `recordVariationEvidenceRemoval`; web `addVariationEvidence`, `removeVariationEvidence`)

    override suspend fun linkEvidence(session: Session, variationId: String, files: List<VariationEvidenceFile>, jobId: String?): VariationEvidenceLink {
        val entries = files.map { file ->
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive(file.id),
                    "fileName" to JsonPrimitive(file.fileName),
                    "contentType" to JsonPrimitive(file.contentType),
                    "sizeBytes" to JsonPrimitive(file.sizeBytes),
                    "storagePath" to JsonPrimitive(file.storagePath),
                    "downloadURL" to JsonPrimitive(file.downloadUrl),
                    "uploadedByUid" to JsonPrimitive(session.uid),
                    "uploadedAt" to instant(file.uploadedAtMs),
                ),
            )
        }
        var problem: VariationSave = VariationSave.RulesUnavailable
        repeat(LINK_TRIES) { attempt ->
            if (attempt > 0) delay(LINK_PAUSE_MS)
            var link: VariationEvidenceLink? = null
            val result = change(session, variationId, jobId) { stored ->
                val add = engine.variationEvidenceAddWriteFields(stored, entries) ?: noAnswer()
                link = VariationEvidenceLink(linked = (add.added + add.alreadyLinked).toSet(), notLinked = add.refused.toSet(), overLimit = add.refused.size)
                evidenceChange(session, variationId, stored, add.set) { copy -> (engine.variationEvidenceAddWriteFields(copy, entries) ?: noAnswer()).set }
            }
            val done = link
            if (done != null && (result is VariationSave.Saved || result == VariationSave.Unchanged)) return done.copy(copyNote = (result as? VariationSave.Saved)?.copyNote)
            problem = result
        }
        // Neither attempt answered. From the server, never the phone's copy, which could miss a link that did land.
        val read = reader.serverOnly(variation(session.organizationId, variationId)) as? DocumentRead.Found ?: return VariationEvidenceLink(problem = problem)
        val on = engine.variationEvidenceKeys(FirestoreJson.document(read.data)) ?: return VariationEvidenceLink(problem = problem)
        val (linked, notLinked) = files.map { it.storagePath }.partition { it in on }
        return VariationEvidenceLink(linked.toSet(), notLinked.toSet(), problem = problem.takeIf { notLinked.isNotEmpty() })
    }

    override suspend fun removeEvidence(session: Session, variationId: String, evidenceId: String, jobId: String?): VariationSave {
        blocked()?.let { return it }
        val at = instant(nowMs())
        return change(session, variationId, jobId) { stored ->
            suspend fun without(document: JsonObject) = (engine.variationEvidenceRemovalWriteFields(document, evidenceId, session.uid, at, variationId) ?: noAnswer()).set
            evidenceChange(session, variationId, stored, without(stored), ::without)
        }
    }

    /** The evidence fields the rulebook built from the variation ([set]) and, for its copy, from the copy's own list. */
    private suspend fun TransactionWriter.evidenceChange(session: Session, id: String, stored: JsonObject, set: JsonObject?, ofCopy: suspend (JsonObject) -> JsonObject?): Change? {
        fun stamped(fields: JsonObject) = JsonObject(fields + ("updatedByUid" to JsonPrimitive(session.uid))).let { VariationWrite(it, emptyList(), instantPaths(it)) }
        val write = stamped(set ?: return null)
        val at = nowMs()
        return Change(
            base = engine.variationSaveRow(id, stored, at) ?: noAnswer(),
            next = engine.variationSaveRow(id, JsonObject(stored + write.set), at) ?: noAnswer(),
            write = write,
            copy = { item -> ofCopy(item)?.let(::stamped) },
        )
    }

    /** A moment in the form [FirestoreJson] reads a stored Timestamp in. */
    private fun instant(ms: Long) = JsonObject(mapOf("seconds" to JsonPrimitive(Math.floorDiv(ms, 1_000L)), "nanoseconds" to JsonPrimitive(Math.floorMod(ms, 1_000L) * 1_000_000L)))

    /** Every date in fields kept as stored, for [converted]: `evidence.0.uploadedAt`. */
    private fun instantPaths(value: JsonElement, path: String = ""): List<String> = when {
        value is JsonObject && value.keys == setOf("seconds", "nanoseconds") -> listOf(path)
        value is JsonObject -> value.flatMap { (key, inner) -> instantPaths(inner, if (path.isEmpty()) key else "$path.$key") }
        value is JsonArray -> value.flatMapIndexed { index, inner -> instantPaths(inner, "$path.$index") }
        else -> emptyList()
    }

    /** One transaction, run again without the log's entry when that has no room ([savingWithLog]). */
    private suspend fun saving(session: Session, body: suspend TransactionWriter.(full: Boolean) -> VariationSave): TransactionResult<VariationSave> =
        savingWithLog { full -> writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { body(full) } }

    /** [id] is saved; [full]: without its entry in the job's log, and the rulebook's words for that. */
    private suspend fun TransactionWriter.saved(id: String, full: Boolean) =
        VariationSave.Saved(id, if (full) engine.textConstant(VariationTrackerText.COPIES_FAILED_TEXT) ?: noAnswer() else null)

    private class Change(
        val base: JsonObject,
        val next: JsonObject,
        val write: VariationWrite,
        /** The variation as it is stored now, when [write] lays its lines over it: the log's entry then says the same. */
        val stored: JsonObject? = null,
        /** What the item copy takes, worked out from its own fields (null: nothing); without it, the same as the variation. */
        val copy: (suspend (JsonObject) -> VariationWrite?)? = null,
    )

    /**
     * One change of a stored variation on its three documents. [work] gets the variation as stored now; null: nothing to
     * change. One that was deleted meanwhile is gone: nothing is written on it. An item copy that was never written is
     * written whole. When there is no `variations/{id}` (web's rules then refuse the read) and [jobId] is given, [changeCopies].
     */
    private suspend fun change(session: Session, id: String, jobId: String?, work: suspend TransactionWriter.(JsonObject) -> Change?): VariationSave {
        val org = session.organizationId
        val gone = engine.textConstant(GONE) ?: return VariationSave.RulesUnavailable
        var there = false
        val result = saving(session) { full ->
            there = false
            val stored = read(variation(org, id))?.takeUnless { it.flag("isDeleted") == true } ?: return@saving VariationSave.Refused(gone)
            there = true
            val change = work(stored) ?: return@saving VariationSave.Unchanged
            val parentId = change.next.text("parentId") ?: noAnswer()
            val paths = paths(org, id, parentId) ?: noAnswer()
            val item = read(paths.item)
            val log = read(paths.log)
            val entry = engine.variationLogEntryFields(change.base, change.next, change.stored) ?: noAnswer()
            val partial = converted(change.write.set, change.write.remove, change.write.timestampFields)
            update(paths.variation, partial.write, withMetadata = true, tokens = partial.tokens)
            saveItem(org, paths.item, item, change, partial) { wholeAfter(id, stored, change) }
            saveLog(paths.log, log, entry, parentId, change.next.text("parentType") ?: noAnswer(), org, full)
            saved(id, full)
        }
        val missing = !there && (result as? TransactionResult.Failed)?.code == PERMISSION_DENIED
        return if (missing && jobId != null) changeCopies(session, id, jobId, work) ?: outcome(result) else outcome(result)
    }

    /**
     * [change] of a variation that is only in the older settings copies (known issue #511): [work] gets the newest copy,
     * and the variation is written whole to `variations/{id}` as a new one is, so every app then reads the same document
     * (web `savePartialDocument` and iOS `writeOperationsDocument` write it whole when there is none). iOS saves the copies
     * and is refused the document. Null: no copy holds it, or the copies say it was removed. A document that is there after
     * all is never replaced: the read was refused because it has no job, and the rules refuse the write for the same reason.
     */
    private suspend fun changeCopies(session: Session, id: String, jobId: String, work: suspend TransactionWriter.(JsonObject) -> Change?): VariationSave? {
        val org = session.organizationId
        var none = false
        val result = saving(session) { full ->
            none = false
            val paths = paths(org, id, jobId) ?: noAnswer()
            val item = read(paths.item)
            val log = read(paths.log)
            val copy = (newestCopy(org, id, jobId, item, log) ?: noAnswer()).value
            if (copy == null || copy.document.flag("isDeleted") == true) {
                none = true
                return@saving VariationSave.Unchanged
            }
            val change = work(copy.document) ?: return@saving VariationSave.Unchanged
            val partial = converted(change.write.set, change.write.remove, change.write.timestampFields)
            val whole = wholeAfter(id, copy.document, change)
            // A log without it gets the whole entry, as a new variation's.
            val entry = (if (copy.inLog) engine.variationLogEntryFields(change.base, change.next, change.stored) else engine.variationLogEntryFields(null, whole.row)) ?: noAnswer()
            createWhole(paths.variation, whole.document)
            saveItem(org, paths.item, item.takeIf { copy.fromItem }, change, partial) { whole }
            saveLog(paths.log, log, entry, jobId, whole.row.text("parentType") ?: noAnswer(), org, full)
            saved(id, full)
        }
        return if (none) null else outcome(result)
    }

    /** A variation as a settings copy holds it. [fromItem]: `settings/variationItem_{id}`, else its entry in the job's log; [inLog]: the log has one. */
    private class CopiedVariation(val document: JsonObject, val fromItem: Boolean, val inLog: Boolean)

    /**
     * The copy of variation [id] the page shows when there is no `variations/{id}`: the newer of its [item] copy and its
     * entry in the job's [log] (`mergeVariationSources`). Value null: neither holds it. Null: no answer.
     */
    private suspend fun newestCopy(org: String, id: String, jobId: String, item: JsonObject?, log: JsonObject?): Answered<CopiedVariation>? {
        val entry = if (log == null) null else (engine.variationLogItems(jobId, log) ?: return null).firstOrNull { it.id.equals(id, ignoreCase = true) }?.data
        val ofItem = item?.let { copied(org, id, jobId, it, log) }
        val ofLog = entry?.let { copied(org, id, jobId, it, log) }
        if (ofItem == null) return Answered(ofLog?.let { CopiedVariation(it, fromItem = false, inLog = true) })
        if (ofLog == null) return Answered(CopiedVariation(ofItem, fromItem = true, inLog = false))
        val rows = engine.parseVariationDocuments(listOf(StoredDocument(id, ofItem), StoredDocument(id, ofLog)))?.takeIf { it.size == 2 } ?: return null
        val shown = engine.mergeVariationSources(emptyList(), fallback = listOf(rows[1]), itemDocs = listOf(rows[0]))?.singleOrNull() ?: return null
        val fromItem = shown == rows[0]
        // Nothing leaves the list of removed files (§24): the newer copy may lack what the other one holds.
        val removed = listOf(ofItem, ofLog).flatMap { (it[REMOVED_EVIDENCE] as? JsonArray).orEmpty() }.distinct()
        val newest = if (fromItem) ofItem else ofLog
        return Answered(CopiedVariation(if (removed.isEmpty()) newest else JsonObject(newest + (REMOVED_EVIDENCE to JsonArray(removed))), fromItem, inLog = true))
    }

    /** A copy with what an old one may lack: its id, the organisation's (iOS `payload.orgId = orgId`), and the job it is a copy for. */
    private fun copied(org: String, id: String, jobId: String, copy: JsonObject, log: JsonObject?): JsonObject {
        val whose = buildMap<String, JsonElement> {
            put("id", JsonPrimitive(id))
            put("orgId", JsonPrimitive(org))
            if (copy.text("parentId").isNullOrBlank()) put("parentId", JsonPrimitive(jobId))
            val type = log?.text("parentType")
            if (copy.text("parentType").isNullOrBlank() && !type.isNullOrBlank()) put("parentType", JsonPrimitive(type))
        }
        return JsonObject(copy + whose)
    }

    /**
     * The whole variation [change] leaves of [stored]. `variationFields` leaves out the record of removed files, which only
     * `variationEvidenceRemovalWriteFields` writes: it goes in as it is stored, with what [change] added (§24).
     */
    private suspend fun TransactionWriter.wholeAfter(id: String, stored: JsonObject, change: Change): WholeVariation {
        val after = JsonObject(stored - change.write.remove.toSet() + change.write.set)
        val now = engine.variationSaveRow(id, after, nowMs()) ?: noAnswer()
        val fields = engine.variationFields(now) ?: noAnswer()
        val removed = JsonObject(after.filter { (key, value) -> key == REMOVED_EVIDENCE && value !is JsonNull })
        return WholeVariation(now, VariationSaveFields(JsonObject(fields.fields + removed), fields.timestampFields + instantPaths(removed)))
    }

    private class WholeVariation(val row: JsonObject, val document: VariationSaveFields)

    /** The item copy: [change]'s own fields on the stored one ([item]), or the whole variation when there is none to update. */
    private suspend fun TransactionWriter.saveItem(org: String, path: String, item: JsonObject?, change: Change, partial: SavePlanWrite, whole: suspend () -> WholeVariation) {
        if (item != null) {
            val own = if (change.copy == null) partial else change.copy.invoke(item)?.let { converted(it.set, it.remove, it.timestampFields) }
            own?.let { update(path, it.write, withMetadata = true, tokens = it.tokens) }
        } else {
            val now = whole()
            val copy = engine.variationItemCopyFields(now.row, org) ?: noAnswer()
            createWhole(path, now.document.copy(fields = JsonObject(now.document.fields + copy)))
        }
    }

    private fun TransactionWriter.createWhole(path: String, document: VariationSaveFields) {
        val whole = converted(document.fields, emptyList(), document.timestampFields)
        create(path, whole.write.set, withMetadata = true, tokens = whole.tokens)
    }

    /** The job's log with [entry] laid over its stored one: a partial update, or the first log of the job. [full]: it has no room for it. */
    private suspend fun TransactionWriter.saveLog(path: String, stored: JsonObject?, entry: VariationSaveFields, parentId: String, parentType: String, organizationId: String, full: Boolean) {
        if (full) return touchLog(path, stored)
        val save = engine.variationLogSave(stored, entry, parentId, parentType, organizationId) ?: noAnswer()
        val log = converted(save.fields, emptyList(), save.timestampFields)
        if (stored == null) create(path, log.write.set, withMetadata = true, tokens = log.tokens)
        else update(path, log.write, withMetadata = true, tokens = log.tokens)
    }

    /** The rulebook's fields with every date in [dates] ("statusHistory.0.at") as an SDK Timestamp. */
    private fun TransactionWriter.converted(set: JsonObject, remove: List<String>, dates: List<String>): SavePlanWrite {
        val plan = JsonObject(
            mapOf(
                "update" to set,
                "timestampFields" to JsonArray(dates.map(::JsonPrimitive)),
                "deleteKeys" to JsonArray(remove.map(::JsonPrimitive)),
                "serverTimestampFields" to JsonArray(emptyList()),
            ),
        )
        return SavePlanWrite.from(plan, { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
    }

    private class Paths(val variation: String, val item: String, val log: String)

    private suspend fun paths(org: String, variationId: String, parentId: String): Paths? {
        val ids = engine.variationCopyDocumentIds(variationId, parentId) ?: return null
        return Paths(variation(org, variationId), settings(org, ids.item), settings(org, ids.log))
    }

    private suspend fun blocked(): VariationSave? = when (val g = gate()) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> VariationSave.Offline(g.message)
        ActionGate.RulesUnavailable -> VariationSave.RulesUnavailable
    }

    private suspend fun outcome(result: TransactionResult<VariationSave>): VariationSave = when (result) {
        is TransactionResult.Committed -> result.value
        TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> VariationSave.RulesUnavailable
        is TransactionResult.Failed ->
            if (result.code == "unavailable") engine.offlineOnlineOnlyMessage()?.let(VariationSave::Offline) ?: VariationSave.RulesUnavailable
            else VariationSave.Failed(result.message)
    }

    /** Only what a new number is worked out from, of a variation the page holds. */
    private fun numberRow(row: JsonObject) = JsonObject(listOf("id", "voNumber", "sequence", "numberHistory").associateWith { row[it] ?: JsonNull })

    private fun variation(org: String, id: String) = siteDocumentPath(org, "variations", id)

    private fun settings(org: String, id: String) = siteDocumentPath(org, "settings", id)

    companion object {
        /** Not in `OFFLINE_ACTIONS`: the rulebook answers online only. */
        const val ACTION = "variations.save"

        /** Web `addVariationEvidence` and iOS `uploadQueuedEvidence`: linked twice at most, a second apart. */
        private const val LINK_TRIES = 2
        private const val LINK_PAUSE_MS = 1_000L

        private const val PERMISSION_DENIED = "permission-denied"
        private const val GONE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"
        private const val REMOVED_EVIDENCE = "removedEvidence"
    }
}
