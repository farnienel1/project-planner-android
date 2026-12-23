package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.VariationNumberChange
import us.projectplanner.android.rulebook.VariationNumbering
import us.projectplanner.android.rulebook.VariationRenumberText
import us.projectplanner.android.rulebook.VariationSaveFields
import us.projectplanner.android.rulebook.VariationTrackerWrite
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseVariationDocuments
import us.projectplanner.android.rulebook.parseVariationTrackerDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.variationCopyDocumentIds
import us.projectplanner.android.rulebook.variationLogSave
import us.projectplanner.android.rulebook.variationNumberChangeChoice
import us.projectplanner.android.rulebook.variationNumberChangeTrackerWriteFields
import us.projectplanner.android.rulebook.variationNumberChangeWriteFields
import us.projectplanner.android.rulebook.variationRenumberConflict
import us.projectplanner.android.rulebook.variationRenumberCopyWrites
import us.projectplanner.android.rulebook.variationRenumberFailedMessage
import us.projectplanner.android.rulebook.variationRenumberInput
import us.projectplanner.android.rulebook.variationRenumberMissingRefusal
import us.projectplanner.android.rulebook.variationRenumberPlan
import us.projectplanner.android.rulebook.variationRenumberSavedMessage
import us.projectplanner.android.rulebook.variationRenumberWriteFields
import us.projectplanner.android.rulebook.variationStaleNumberLocks
import us.projectplanner.android.rulebook.variationTrackerRenumberedFields

/** What a new order or a new number came to. Every message is the rulebook's (or, inside it, the server's). */
sealed interface VariationRenumber {
    /** Saved, with the copies: "Saved: VO-003 → VO-004." */
    data class Saved(val message: String) : VariationRenumber

    /** Not saved; [message] as it is shown. [pinned]: `VARIATION_PINNED_MESSAGE`, shown with a lock. */
    data class Refused(val message: String, val pinned: Boolean = false) : VariationRenumber

    /** Change number: ask this first, then send again with `confirmed`. Nothing written. */
    data class Question(val message: String) : VariationRenumber

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : VariationRenumber

    /** "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : VariationRenumber
}

/** A new number for one variation. [screen] is every variation on the page, removed ones included. */
data class VariationNumberAsk(
    val variationId: String,
    val typed: String,
    /** The person answered "Use it again" to the rulebook's question. */
    val confirmed: Boolean,
    val screen: List<JsonObject>,
    val role: JsonObject,
    val managesJob: Boolean,
)

/** Changing the tracker's order and numbers, as the Tracker page uses it (a fake in its tests). */
interface VariationRenumbering {
    /**
     * Saves [order], the ids of the Open variations as they should read. [base] is every variation of the job as it was
     * when the change started: when anything about them changed since, nothing is saved.
     */
    suspend fun saveOrder(session: Session, job: VariationJob, order: List<String>, base: List<JsonObject>): VariationRenumber

    /** Change number on one Open variation. */
    suspend fun changeNumber(session: Session, job: VariationJob, ask: VariationNumberAsk): VariationRenumber
}

/**
 * The tracker's two number writes (parity A52, RULEBOOK §22 "Tracker order and numbers"). iOS:
 * `FirebaseBackend.applyVariationOrder` and `changeVariationNumber`; web: the functions of the same names in
 * `variationStorage.ts`.
 *
 * As on iOS, the job's variations are read from the server first; an Open one still stored with its number locked
 * (`variationStaleNumberLocks`) is unlocked in a small transaction of its own, because the security rules read the
 * stored lock. Then one transaction reads the tracker and the variations, asks the rulebook again on those copies, and
 * writes the variations, the tracker's version, and both settings copies of each changed variation
 * (`variationRenumberCopyWrites`, `variationLogSave`). iOS and web write the copies afterwards and warn when one fails;
 * here everything is saved or nothing is.
 *
 * Online only: `variations.renumber` is not in the rulebook's `OFFLINE_ACTIONS`.
 */
class VariationRenumberer(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reads: UserDeleteReads,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val notices: VariationNotices,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : VariationRenumbering {

    override suspend fun saveOrder(session: Session, job: VariationJob, order: List<String>, base: List<JsonObject>): VariationRenumber {
        blocked()?.let { return it }
        val stale = engine.textConstant(VariationRenumberText.STALE_MESSAGE) ?: return VariationRenumber.RulesUnavailable
        val pinned = engine.textConstant(VariationRenumberText.PINNED_MESSAGE) ?: return VariationRenumber.RulesUnavailable
        val org = session.organizationId
        val current = when (val read = stored(org, job.id)) {
            is ServerRead.Found -> read.value
            is ServerRead.Failed -> return failed(read.message)
        }
        // Someone added a variation since the page loaded.
        val known = base.map { it.id.lowercase() }.toSet()
        if (current.any { it.id.lowercase() !in known }) return VariationRenumber.Refused(stale)
        val now = engine.parseVariationDocuments(current)?.map(::variationRenumberInput) ?: return VariationRenumber.RulesUnavailable
        for (id in engine.variationStaleNumberLocks(now) ?: return VariationRenumber.RulesUnavailable) clearStaleLock(session, id)?.let { return it }

        // Each variation is read by the id it is stored under, whatever the letter case on the page.
        val storedIds = current.associate { it.id.lowercase() to it.id }
        val at = nowMs()
        var changed = false
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            changed = false
            val trackerPath = tracker(org, job.id)
            val trackerStored = read(trackerPath)
            val documents = LinkedHashMap<String, JsonObject>()
            for (row in base) storedIds[row.id.lowercase()]?.let { id -> read(variation(org, id))?.let { documents[id] = it } }
            val parsed = parsed(documents)
            val live = base.map { row -> variationRenumberInput(parsed[row.id.lowercase()] ?: row) }
            if (engine.variationRenumberConflict(base.map(::variationRenumberInput), live) ?: noAnswer()) return@transaction VariationRenumber.Refused(stale)
            val numbering = numbering(job.id, trackerStored) ?: noAnswer()
            val plan = engine.variationRenumberPlan(live, numbering.prefix, numbering.padding, numbering.orderLocked, order) ?: noAnswer()
            plan.refused?.let { return@transaction if (it == pinned) VariationRenumber.Refused(it, pinned = true) else VariationRenumber.Refused(failedText(it)) }
            val missing = engine.variationRenumberMissingRefusal(plan.changes, documents.keys.toList()) ?: noAnswer()
            missing.value?.let { return@transaction VariationRenumber.Refused(failedText(it)) }

            val writes = plan.changes.mapNotNull { change ->
                val id = storedIds[change.id.lowercase()] ?: noAnswer()
                val document = documents[id] ?: noAnswer()
                val fields = engine.variationRenumberWriteFields(document, change.to, change.sequence, at, session.uid) ?: noAnswer()
                fields.value?.let { NumberWrite(id, document, it) }
            }
            val renumbered = engine.variationTrackerRenumberedFields(trackerStored) ?: noAnswer()
            val numbers = plan.rows.filter { it.changed }.map { it.from to it.to }
            val saved = engine.variationRenumberSavedMessage(numbers, copiesFailed = false) ?: noAnswer()
            writeNumbers(session, job, writes, at, numberChange = null)
            renumbered.value?.let { writeTracker(trackerPath, it, at) }
            changed = numbers.isNotEmpty()
            VariationRenumber.Saved(saved)
        }
        return outcome(result).also { if (it is VariationRenumber.Saved && changed) notices.renumbered(session, job, storedJobName(base)) }
    }

    override suspend fun changeNumber(session: Session, job: VariationJob, ask: VariationNumberAsk): VariationRenumber {
        blocked()?.let { return it }
        val gone = engine.textConstant(VariationRenumberText.CHANGE_NUMBER_NOT_FOUND_MESSAGE) ?: return VariationRenumber.RulesUnavailable
        val org = session.organizationId
        val current = when (val read = stored(org, job.id)) {
            is ServerRead.Found -> read.value
            is ServerRead.Failed -> return failed(read.message)
        }
        val target = current.firstOrNull { it.id.equals(ask.variationId, ignoreCase = true) } ?: return VariationRenumber.Refused(gone)
        // A variation on the page that is stored only in its settings copies: its numbers still count.
        val storedIds = current.map { it.id.lowercase() }.toSet()
        val screenOnly = ask.screen.filter { it.id.lowercase() !in storedIds }.map(::variationRenumberInput)
        val trackerNow = when (val read = reads.document(tracker(org, job.id))) {
            is ServerRead.Found -> read.value
            is ServerRead.Failed -> return failed(read.message)
        }
        val at = nowMs()

        // Asked before anything is written, so a refused number or an unanswered question never touches a stale lock.
        val rows = (engine.parseVariationDocuments(current) ?: return VariationRenumber.RulesUnavailable).map(::variationRenumberInput) + screenOnly
        val before = numbering(job.id, trackerNow) ?: return VariationRenumber.RulesUnavailable
        val number = when (val choice = choice(ask, target.id, rows, before)) {
            null -> return VariationRenumber.RulesUnavailable
            is Choice.Stop -> return choice.answer
            is Choice.Go -> choice.number
        }
        val preview = engine.variationNumberChangeWriteFields(target.data, target.id, rows, before, number, at, session.uid) ?: return VariationRenumber.RulesUnavailable
        if (preview.value?.clearStaleLockFirst == true) clearStaleLock(session, target.id)?.let { return it }

        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val trackerPath = tracker(org, job.id)
            val trackerStored = read(trackerPath)
            val documents = LinkedHashMap<String, JsonObject>()
            for (row in current) read(variation(org, row.id))?.let { documents[row.id] = it }
            val document = documents[target.id] ?: return@transaction VariationRenumber.Refused(gone)
            val now = parsed(documents).values.map(::variationRenumberInput) + screenOnly
            val numbering = numbering(job.id, trackerStored) ?: noAnswer()
            val to = when (val choice = choice(ask, target.id, now, numbering) ?: noAnswer()) {
                is Choice.Stop -> return@transaction choice.answer
                is Choice.Go -> choice.number
            }
            val write = (engine.variationNumberChangeWriteFields(document, target.id, now, numbering, to, at, session.uid) ?: noAnswer()).value ?: noAnswer()
            val trackerWrite = engine.variationNumberChangeTrackerWriteFields(trackerStored, job.id, job.parentType, session.uid, at) ?: noAnswer()
            val saved = engine.variationRenumberSavedMessage(listOf(document.text("voNumber").orEmpty() to to), copiesFailed = false) ?: noAnswer()
            writeNumbers(session, job, listOf(NumberWrite(target.id, document, write.set)), at, numberChange = now to numbering)
            writeTracker(trackerPath, trackerWrite, at)
            VariationRenumber.Saved(saved)
        }
        return outcome(result).also { if (it is VariationRenumber.Saved) notices.renumbered(session, job, storedJobName(ask.screen)) }
    }

    private sealed interface Choice {
        data class Go(val number: String) : Choice
        data class Stop(val answer: VariationRenumber) : Choice
    }

    private suspend fun choice(ask: VariationNumberAsk, id: String, rows: List<JsonObject>, tracker: VariationNumbering): Choice? =
        when (val answer = engine.variationNumberChangeChoice(ask.typed, id, rows, tracker, ask.role, ask.managesJob)) {
            null -> null
            is VariationNumberChange.Refused -> Choice.Stop(VariationRenumber.Refused(answer.message))
            is VariationNumberChange.Allowed -> {
                val question = answer.question
                if (question != null && !ask.confirmed) Choice.Stop(VariationRenumber.Question(question)) else Choice.Go(answer.number)
            }
        }

    /** One variation's new number or place: [set] on its [stored] document. */
    private class NumberWrite(val id: String, val stored: JsonObject, val set: JsonObject)

    /** The variations and both copies of each. Every read is made before the first write, as Firestore asks. */
    private suspend fun TransactionWriter.writeNumbers(
        session: Session,
        job: VariationJob,
        writes: List<NumberWrite>,
        at: Long,
        numberChange: Pair<List<JsonObject>, VariationNumbering>?,
    ) {
        if (writes.isEmpty()) return
        val org = session.organizationId
        val ids = writes.map { engine.variationCopyDocumentIds(it.id, job.id) ?: noAnswer() }
        val logPath = settings(org, ids.first().log)
        val storedLog = read(logPath)
        val items = ids.map { read(settings(org, it.item)) }
        val copies = writes.mapIndexed { index, write ->
            engine.variationRenumberCopyWrites(write.id, write.stored, write.set, items[index], session.uid, at, numberChange) ?: noAnswer()
        }
        val log = copies.map { it.log }.fold(null as VariationSaveFields?) { before, entry ->
            // Each entry is laid over the log as the one before it left it.
            val sofar = before?.let { JsonObject(storedLog.orEmpty() + withStoredDates(it)) } ?: storedLog
            val next = engine.variationLogSave(sofar, entry, job.id, job.parentType, org) ?: noAnswer()
            next.copy(fields = JsonObject(before?.fields.orEmpty() + next.fields))
        } ?: noAnswer()

        writes.forEachIndexed { index, write ->
            // Who changed it, beside the number (iOS `updatedByUid`).
            val variation = converted(JsonObject(write.set + ("updatedByUid" to JsonPrimitive(session.uid))), emptyList(), numberDates(write.set, at))
            update(variation(org, write.id), variation.write, withMetadata = true, tokens = variation.tokens)
            copies[index].item?.let { copy ->
                val item = converted(copy.fields, emptyList(), copy.timestampFields)
                update(settings(org, ids[index].item), item.write, withMetadata = true, tokens = item.tokens)
            }
        }
        val whole = converted(log.fields, emptyList(), log.timestampFields)
        if (storedLog == null) create(logPath, whole.write.set, withMetadata = true, tokens = whole.tokens)
        else update(logPath, whole.write, withMetadata = true, tokens = whole.tokens)
    }

    /** The tracker's write: every instant in it is this change's own ([at], `enabledAt` of a first document). */
    private fun TransactionWriter.writeTracker(path: String, write: VariationTrackerWrite, at: Long) {
        val fields = converted(write.set, write.remove, write.set.keys.filter { write.set[it] == JsonPrimitive(at) })
        if (write.create) create(path, fields.write.set, withMetadata = true, tokens = fields.tokens)
        else update(path, fields.write, withMetadata = true, tokens = fields.tokens)
    }

    /** Where the dates of a number write are: its stamp, each stored history entry's `at`, and the new last entry's. */
    private fun numberDates(set: JsonObject, at: Long): List<String> {
        val stamp = listOf("updatedAt").filter { set[it] == JsonPrimitive(at) }
        val entries = set["numberHistory"] as? JsonArray ?: return stamp
        return stamp + entries.indices.filter { index ->
            val date = (entries[index] as? JsonObject)?.get("at")
            date is JsonObject || (index == entries.lastIndex && date == JsonPrimitive(at))
        }.map { "numberHistory.$it.at" }
    }

    private fun TransactionWriter.converted(set: JsonObject, remove: List<String>, dates: List<String>): SavePlanWrite =
        variationWrite(set, remove, dates) ?: noAnswer()

    /** An Open variation stored with its number locked is unlocked on its own, only while it is still so. Null: done. */
    private suspend fun clearStaleLock(session: Session, id: String): VariationRenumber? {
        val path = variation(session.organizationId, id)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val document = read(path) ?: return@transaction
            val fresh = parsed(mapOf(id to document)).values.map(::variationRenumberInput)
            if ((engine.variationStaleNumberLocks(fresh) ?: noAnswer()).isEmpty()) return@transaction
            val fields = JsonObject(mapOf("voNumberLocked" to JsonPrimitive(false), "updatedByUid" to JsonPrimitive(session.uid)))
            update(path, converted(fields, emptyList(), emptyList()).write, withMetadata = true)
        }
        return if (result is TransactionResult.Committed) null else outcome(result)
    }

    private suspend fun stored(org: String, jobId: String): ServerRead<List<StoredDocument>> =
        reads.query("organizations/$org/variations", inField = "parentId", inValues = listOf(jobId))

    /** The reader's rows of [documents] by id in lower case. */
    private suspend fun TransactionWriter.parsed(documents: Map<String, JsonObject>): Map<String, JsonObject> =
        (engine.parseVariationDocuments(documents.map { (id, data) -> StoredDocument(id, data) }) ?: noAnswer()).associateBy { it.id.lowercase() }

    private suspend fun numbering(jobId: String, stored: JsonObject?): VariationNumbering? =
        engine.parseVariationTrackerDocument(jobId, stored)?.let(::variationNumbering)

    private suspend fun blocked(): VariationRenumber? = when (val g = gate.gate(VariationTrackerActions.OFFLINE_ACTION, online.value)) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> VariationRenumber.Offline(g.message)
        ActionGate.RulesUnavailable -> VariationRenumber.RulesUnavailable
    }

    private suspend fun TransactionWriter.failedText(reason: String): String = engine.variationRenumberFailedMessage(reason) ?: noAnswer()

    private suspend fun failed(reason: String): VariationRenumber =
        engine.variationRenumberFailedMessage(reason)?.let { VariationRenumber.Refused(it) } ?: VariationRenumber.RulesUnavailable

    private suspend fun outcome(result: TransactionResult<*>): VariationRenumber = when (result) {
        is TransactionResult.Committed -> result.value as? VariationRenumber ?: VariationRenumber.RulesUnavailable
        TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> VariationRenumber.RulesUnavailable
        is TransactionResult.Failed ->
            if (result.code == "unavailable") engine.offlineOnlineOnlyMessage()?.let(VariationRenumber::Offline) ?: VariationRenumber.RulesUnavailable
            else failed(result.message)
    }

    /** The job's name as stored on its variations (iOS, web); null: the rulebook names the job itself. */
    private fun storedJobName(rows: List<JsonObject>): String? = rows.firstNotNullOfOrNull { row -> row.text("parentName")?.takeIf { it.isNotBlank() } }

    private val JsonObject.id: String get() = text("id").orEmpty()

    private fun tracker(org: String, jobId: String) = siteDocumentPath(org, "variationTrackers", jobId)

    private fun variation(org: String, id: String) = siteDocumentPath(org, "variations", id)

    private fun settings(org: String, id: String) = siteDocumentPath(org, "settings", id)
}

/** The numbers' settings in a `parseVariationTrackerDocument` row; null when the row is not one. */
internal fun variationNumbering(row: JsonObject): VariationNumbering? =
    VariationNumbering(row.text("prefix") ?: return null, row.siteNumber("padding")?.toInt() ?: return null, row.flag("orderLocked") ?: return null)

/** [save]'s fields with each date given in milliseconds as a stored `{ seconds, nanoseconds }`, as a read would give them. */
internal fun withStoredDates(save: VariationSaveFields): JsonObject {
    fun dated(element: JsonElement, steps: List<String>): JsonElement {
        if (steps.isEmpty()) {
            val ms = (element as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return element
            return JsonObject(mapOf("seconds" to JsonPrimitive(Math.floorDiv(ms, 1000L)), "nanoseconds" to JsonPrimitive(Math.floorMod(ms, 1000L) * 1_000_000L)))
        }
        val step = steps.first()
        return when (element) {
            is JsonObject -> element[step]?.let { JsonObject(element + (step to dated(it, steps.drop(1)))) } ?: element
            is JsonArray -> JsonArray(element.mapIndexed { index, row -> if (index.toString() == step) dated(row, steps.drop(1)) else row })
            else -> element
        }
    }
    return save.timestampFields.fold(save.fields) { fields, path -> dated(fields, path.split('.')) as JsonObject }
}
