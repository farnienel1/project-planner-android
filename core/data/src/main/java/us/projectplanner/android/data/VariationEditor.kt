package us.projectplanner.android.data

import java.util.UUID
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.NewVariation
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.VariationActor
import us.projectplanner.android.rulebook.VariationSaveFields
import us.projectplanner.android.rulebook.VariationWrite
import us.projectplanner.android.rulebook.newVariationRow
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseVariationLogDocument
import us.projectplanner.android.rulebook.parseVariationTrades
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.variationCopyDocumentIds
import us.projectplanner.android.rulebook.variationEditFields
import us.projectplanner.android.rulebook.variationFields
import us.projectplanner.android.rulebook.variationItemCopyFields
import us.projectplanner.android.rulebook.variationLogEntryFields
import us.projectplanner.android.rulebook.variationLogSave
import us.projectplanner.android.rulebook.variationRowWithCounters
import us.projectplanner.android.rulebook.variationRowWithStatus
import us.projectplanner.android.rulebook.variationSaveRow
import us.projectplanner.android.rulebook.variationStatusChangeFields
import us.projectplanner.android.rulebook.variationTradesDocumentId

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
)

/** What a variation save came to. */
sealed interface VariationSave {
    /** The variation and both its copies are saved. */
    data class Saved(val variationId: String) : VariationSave

    /** Nothing had changed: nothing was written (RULEBOOK §1). */
    data object Unchanged : VariationSave

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : VariationSave

    /** The rulebook refused it (the number is taken, or the variation is gone); its own words. Nothing written. */
    data class Refused(val message: String) : VariationSave

    /** The person has no name to store as who did it ([variationActorName]). Nothing written. */
    data object NoName : VariationSave

    /** "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : VariationSave

    /** The server refused it or it could not be sent; Firestore's words. Nothing written. */
    data class Failed(val message: String) : VariationSave
}

/** The stored variation the editor opens on. */
sealed interface VariationOpened {
    /** [row] is `variationSaveRow` of the stored document: what an edit is compared with. */
    data class Ready(val row: JsonObject) : VariationOpened
    data object RulesUnavailable : VariationOpened

    /** It could not be read, or it is only in the settings copies (known issue #511). */
    data object NotRead : VariationOpened
}

/**
 * The name a new variation and a status change store for who did it: the rulebook's `parseUserDocument` `displayName`.
 * Null for a person with no name: what to store then is not in the rulebook (iOS stores their email, else "Unknown";
 * P596, known issue #519), so nothing that stores a name is saved for them.
 */
fun variationActorName(session: Session): String? = session.user.text("displayName")?.trim()?.ifEmpty { null }

/** Saving variations, as the editor and the detail page use it (a fake in their tests). */
interface VariationSaving {
    val online: StateFlow<Boolean>

    /** Whether a save may be made now: online only. */
    suspend fun gate(): ActionGate

    /** The organisation's own trades (`settings/variationTrades`); null when they could not be read. */
    suspend fun savedTrades(session: Session): List<String>?

    suspend fun open(session: Session, variationId: String): VariationOpened

    /** The id for a new variation: made once when its form opens, so pressing Save again is the same variation. */
    fun newId(): String

    /**
     * Add variation [id] ([newId]). [existing] is every variation of the job, removed ones included; [prefix] and
     * [padding] are the tracker's. Already saved by an earlier press whose reply was lost: it is never written over.
     */
    suspend fun add(session: Session, id: String, job: VariationJob, form: VariationFormInput, existing: List<JsonObject>, prefix: String, padding: Int): VariationSave

    /** Edit: only what differs from [opened], the row the editor opened on. */
    suspend fun edit(session: Session, opened: JsonObject, form: VariationFormInput): VariationSave

    /** Open, Submitted or Closed. The current status again writes nothing. */
    suspend fun setStatus(session: Session, variationId: String, status: String): VariationSave
}

/**
 * Adds, edits and changes the status of a variation (parity A52, RULEBOOK §22 "Saving a variation" 1.146.0). iOS:
 * `FirebaseBackend.saveVariation`, `VariationEditorSheet.save`, `VariationDetailView.applyStatus`; web:
 * `variationStorage.ts` `createVariation`, `updateVariation`, `setVariationStatus`.
 *
 * Each save is one Firestore transaction on the three documents a variation lives in: `variations/{id}`, its copy
 * `settings/variationItem_{id}` and its entry in the job's log `settings/variations_{jobId}`. All three or none: web
 * and iOS write the copies after the variation and warn when one fails, which cannot happen here (P132 (c) is not
 * needed). Every document, partial update, date path and message is the rulebook's; the writer adds
 * `writeMetadataFields(uid, 'android')` and the server's `updatedAt`.
 *
 * Online only: `variations.save` is not in the rulebook's `OFFLINE_ACTIONS`, and the rulebook answers an unlisted
 * action with online only.
 */
class VariationEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val gate: OfflineGate,
    override val online: StateFlow<Boolean>,
    private val notices: VariationNotices,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val makeId: () -> String = { UUID.randomUUID().toString().uppercase() },
) : VariationSaving {

    override fun newId(): String = makeId()

    override suspend fun gate(): ActionGate = gate.gate(ACTION, online.value)

    override suspend fun savedTrades(session: Session): List<String>? {
        val id = engine.variationTradesDocumentId() ?: return null
        return when (val read = reader.serverThenCache(settings(session.organizationId, id))) {
            is DocumentRead.Found -> engine.parseVariationTrades(FirestoreJson.document(read.data))
            DocumentRead.Missing -> engine.parseVariationTrades(null)
            is DocumentRead.Failed -> null
        }
    }

    override suspend fun open(session: Session, variationId: String): VariationOpened {
        val read = reader.serverThenCache(variation(session.organizationId, variationId)) as? DocumentRead.Found ?: return VariationOpened.NotRead
        val row = engine.variationSaveRow(variationId, FirestoreJson.document(read.data), nowMs()) ?: return VariationOpened.RulesUnavailable
        return VariationOpened.Ready(row)
    }

    override suspend fun add(session: Session, id: String, job: VariationJob, form: VariationFormInput, existing: List<JsonObject>, prefix: String, padding: Int): VariationSave {
        blocked()?.let { return it }
        val who = actor(session) ?: return VariationSave.NoName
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
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            // The item copy first: web's rules refuse a read of a `variations` document that is not there, and allow one
            // of a missing settings document. The copy is created with the variation, so it is there only after a save.
            earlier = if (read(paths.item) != null) read(paths.variation) else null
            if (earlier != null) return@transaction VariationSave.Saved(id)
            val log = read(paths.log)
            // Asked again with what the job's log holds now: a number someone else was given since the page loaded is
            // refused, never issued twice, and the place comes after theirs. Every save writes the log, so the
            // transaction runs again when one lands in between.
            val logged = log?.let { engine.parseVariationLogDocument(job.id, it) ?: noAnswer() }.orEmpty()
            val others = (shown + logged.filterNot { it.text("id").equals(id, ignoreCase = true) }.map(::numberRow)).distinct()
            row = when (val made = engine.newVariationRow(input(others))) {
                null -> noAnswer()
                is NewVariation.Refused -> return@transaction VariationSave.Refused(made.message)
                is NewVariation.Row -> made.row
            }
            val whole = engine.variationFields(row) ?: noAnswer()
            val entry = engine.variationLogEntryFields(null, row) ?: noAnswer()
            val copy = engine.variationItemCopyFields(row, org) ?: noAnswer()
            createWhole(paths.variation, whole)
            createWhole(paths.item, whole.copy(fields = JsonObject(whole.fields + copy)))
            saveLog(paths.log, log, entry, job.id, job.parentType, org)
            VariationSave.Saved(id)
        }
        val saved = outcome(result)
        if (saved !is VariationSave.Saved) return saved
        val stored = earlier?.let { engine.variationSaveRow(id, it, nowMs()) ?: return VariationSave.RulesUnavailable }
        // Saved by the earlier press: what was typed since goes in as an edit.
        val since = stored?.let { edit(session, it, form) }
        if (since != null && since !is VariationSave.Saved && since != VariationSave.Unchanged) return since
        notices.added(session, job, stored?.let { JsonObject(row + ("voNumber" to (it["voNumber"] ?: JsonNull))) } ?: row)
        return saved
    }

    override suspend fun edit(session: Session, opened: JsonObject, form: VariationFormInput): VariationSave {
        blocked()?.let { return it }
        val base = engine.variationRowWithCounters(opened) ?: return VariationSave.RulesUnavailable
        val typed = JsonObject(
            opened + mapOf(
                "heading" to JsonPrimitive(form.heading.trim()),
                "description" to JsonPrimitive(form.description),
                "labour" to JsonArray(form.labour),
                "materials" to JsonArray(form.materials),
                "customLines" to JsonArray(form.customLines),
                "subcontractorLines" to JsonArray(form.subcontractorLines),
            ),
        )
        val same = engine.variationRowWithCounters(typed) ?: return VariationSave.RulesUnavailable
        // Who edited it is stored with a change, and is not a change by itself.
        if ((engine.variationEditFields(base, same) ?: return VariationSave.RulesUnavailable).isEmpty) return VariationSave.Unchanged
        val next = JsonObject(same + mapOf("updatedByUid" to JsonPrimitive(session.uid), "updatedAtMs" to JsonPrimitive(nowMs())))
        val write = engine.variationEditFields(base, next) ?: return VariationSave.RulesUnavailable
        val id = opened.text("id") ?: return VariationSave.RulesUnavailable
        return change(session, id) { Change(base, next, write) }
    }

    override suspend fun setStatus(session: Session, variationId: String, status: String): VariationSave {
        blocked()?.let { return it }
        val who = actor(session) ?: return VariationSave.NoName
        val at = nowMs()
        return change(session, variationId) { stored ->
            val row = engine.variationSaveRow(variationId, stored, at) ?: noAnswer()
            if (row.text("status") == status) return@change null
            Change(
                base = row,
                next = engine.variationRowWithStatus(row, status, who, at) ?: noAnswer(),
                write = engine.variationStatusChangeFields(row, status, who, at) ?: noAnswer(),
            )
        }
    }

    private class Change(val base: JsonObject, val next: JsonObject, val write: VariationWrite)

    /**
     * One change of a stored variation on its three documents. [work] gets the variation as stored now; null: nothing to
     * change. An item copy that was never written is written whole.
     */
    private suspend fun change(session: Session, id: String, work: suspend TransactionWriter.(JsonObject) -> Change?): VariationSave {
        val org = session.organizationId
        val gone = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return VariationSave.RulesUnavailable
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(variation(org, id)) ?: return@transaction VariationSave.Refused(gone)
            val change = work(stored) ?: return@transaction VariationSave.Unchanged
            val parentId = change.next.text("parentId") ?: noAnswer()
            val paths = paths(org, id, parentId) ?: noAnswer()
            val item = read(paths.item)
            val log = read(paths.log)
            val entry = engine.variationLogEntryFields(change.base, change.next) ?: noAnswer()
            val partial = converted(change.write.set, change.write.remove, change.write.timestampFields)
            update(paths.variation, partial.write, withMetadata = true, tokens = partial.tokens)
            if (item != null) {
                update(paths.item, partial.write, withMetadata = true, tokens = partial.tokens)
            } else {
                val now = engine.variationSaveRow(id, JsonObject(stored - change.write.remove.toSet() + change.write.set), nowMs()) ?: noAnswer()
                val whole = engine.variationFields(now) ?: noAnswer()
                val copy = engine.variationItemCopyFields(now, org) ?: noAnswer()
                createWhole(paths.item, whole.copy(fields = JsonObject(whole.fields + copy)))
            }
            saveLog(paths.log, log, entry, parentId, change.next.text("parentType") ?: noAnswer(), org)
            VariationSave.Saved(id)
        }
        return outcome(result)
    }

    private fun TransactionWriter.createWhole(path: String, document: VariationSaveFields) {
        val whole = converted(document.fields, emptyList(), document.timestampFields)
        create(path, whole.write.set, withMetadata = true, tokens = whole.tokens)
    }

    /** The job's log with [entry] laid over its stored one: a partial update, or the first log of the job. */
    private suspend fun TransactionWriter.saveLog(path: String, stored: JsonObject?, entry: VariationSaveFields, parentId: String, parentType: String, organizationId: String) {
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

    /** The person as stored on what they add or set the status of; null when they have no name. */
    private fun actor(session: Session): VariationActor? = variationActorName(session)?.let { VariationActor(session.uid, it) }

    private fun variation(org: String, id: String) = siteDocumentPath(org, "variations", id)

    private fun settings(org: String, id: String) = siteDocumentPath(org, "settings", id)

    companion object {
        /** Not in `OFFLINE_ACTIONS`: the rulebook answers online only. */
        const val ACTION = "variations.save"
    }
}
