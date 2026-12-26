package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.VariationNumberChange
import us.projectplanner.android.rulebook.VariationNumberChangeContext
import us.projectplanner.android.rulebook.VariationRenumberCopies
import us.projectplanner.android.rulebook.VariationSaveFields
import us.projectplanner.android.rulebook.VariationTrackerText
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseVariationDocuments
import us.projectplanner.android.rulebook.parseVariationLogDocument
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
import us.projectplanner.android.rulebook.variationRenumberMissingRefusal
import us.projectplanner.android.rulebook.variationRenumberPlan
import us.projectplanner.android.rulebook.variationRenumberSavedMessage
import us.projectplanner.android.rulebook.variationRenumberWriteFields
import us.projectplanner.android.rulebook.variationStaleNumberLocks
import us.projectplanner.android.rulebook.variationTrackerRenumberedFields

/**
 * What a change of the tracker's order or of one number is worked out from: the job's variations as the page showed them
 * and who is asking. Only for someone who may reorder ([VariationTracker.canReorder]).
 */
data class VariationTrackerBase(
    /** The job; its name is the first one stored on its variations (`parentName`), "" when none has one: the notice's. */
    val job: VariationJob,
    /** Every variation of the job, removed ones included (`mergeVariationSources`). */
    val rows: List<JsonObject>,
    val role: JsonObject,
    /** `isJobManager`. */
    val managesJob: Boolean,
)

/** What a change on the tracker came to: a new order, a new number, or Reopen. */
sealed interface TrackerChange {
    /** Saved; the rulebook's words for it. [copiesFailed]: all but the job's log, which has no room left ([savingWithLog]). */
    data class Saved(val message: String, val copiesFailed: Boolean = false) : TrackerChange

    /** Change number only: this must be answered yes first (`needsConfirm`). Nothing written. */
    data class Ask(val question: String) : TrackerChange

    /** Nothing written, and why. [pinned]: a Submitted or Closed variation would have moved (`VARIATION_PINNED_MESSAGE`). */
    data class NotSaved(val message: String, val pinned: Boolean = false) : TrackerChange

    /** Reopen: it was open already. Nothing written. */
    data object Unchanged : TrackerChange

    /** Reopen: the person has no name and no email to store as who did it ([variationActorName]). Nothing written. */
    data object NoName : TrackerChange

    /** "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : TrackerChange
}

/**
 * Saves a new tracker order and a changed number (parity A52, RULEBOOK §22 "The VO tracker", "Changing the number of an
 * open variation"). iOS: `FirebaseBackend.applyVariationOrder`, `changeVariationNumber`; web: `variationStorage.ts`, the
 * same names.
 *
 * Both read the job's variations from the server, clear a stale number lock on its own first (`variationStaleNumberLocks`:
 * the security rules read the stored lock), then make the change in one Firestore transaction that reads everything again
 * and asks the rulebook on what is stored now. Unlike web and iOS, that transaction also writes the two settings copies
 * and the job's log (`variationRenumberCopyWrites`), as [VariationEditor] does: all of it or none, so a copy fails alone
 * only when the log has no room left ([savingWithLog]). Online only: the caller asks the gate first.
 */
class VariationRenumbering(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reads: UserDeleteReads,
    private val notices: VariationNotices,
    private val session: Session,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val org = session.organizationId

    /** [order]: the open variations' ids as they should now stand; pinned ones keep their places. */
    suspend fun saveOrder(base: VariationTrackerBase, order: List<String>): TrackerChange = withOrWithoutLog { full -> saveOrder(base, order, full) }

    private suspend fun saveOrder(base: VariationTrackerBase, order: List<String>, full: Boolean): TrackerChange? {
        val stale = engine.textConstant(VariationTrackerText.STALE_MESSAGE) ?: return TrackerChange.RulesUnavailable
        val pinned = engine.textConstant(VariationTrackerText.PINNED_MESSAGE) ?: return TrackerChange.RulesUnavailable
        val current = when (val read = storedVariations(base)) {
            null -> return TrackerChange.RulesUnavailable
            is ServerRead.Failed -> return failed(read.message, read.code)
            is ServerRead.Found -> read.value
        }
        val parsed = engine.parseVariationDocuments(current) ?: return TrackerChange.RulesUnavailable
        // One added since the page loaded is not in the order at all.
        val shown = base.rows.map { it.key() }.toSet()
        if (parsed.any { it.key() !in shown }) return TrackerChange.NotSaved(stale)
        for (id in engine.variationStaleNumberLocks(parsed) ?: return TrackerChange.RulesUnavailable) {
            clearStaleLock(id)?.let { return it }
        }
        val documentIds = current.associate { it.id.lowercase() to it.id }
        val at = nowMs()
        var sent: Sent? = null
        val result = writer.transaction<TrackerChange>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val tracker = read(trackerPath(base))
            // Only variations the query found are read: the security rules refuse a read of one that is not there.
            val stored = base.rows.mapNotNull { row -> documentIds[row.key()]?.let { id -> read(variation(id))?.let { StoredDocument(id, it) } } }
            sent?.takeIf { it.isStored(stored) }?.let { return@transaction it.saved }
            val since = savedSince(base, shown)
            since.unread?.let { return@transaction it }
            if (since.rows.isNotEmpty()) return@transaction TrackerChange.NotSaved(stale)
            val now = (engine.parseVariationDocuments(stored) ?: noAnswer()).associateBy { it.key() }
            val live = base.rows.map { now[it.key()] ?: it }
            if (engine.variationRenumberConflict(base.rows, live) ?: noAnswer()) return@transaction TrackerChange.NotSaved(stale)
            val numbering = numbering(base, tracker)
            val plan = engine.variationRenumberPlan(live, numbering.prefix, numbering.padding, numbering.orderLocked, order) ?: noAnswer()
            plan.refused?.let { why ->
                return@transaction if (why == pinned) TrackerChange.NotSaved(why, pinned = true) else TrackerChange.NotSaved(failedWords(why))
            }
            val missing = engine.variationRenumberMissingRefusal(plan.changes, stored.map { it.id }) ?: noAnswer()
            missing.value?.let { return@transaction TrackerChange.NotSaved(failedWords(it)) }
            val documents = stored.associateBy { it.id.lowercase() }
            val changes = plan.changes.mapNotNull { change ->
                val document = documents[change.id.lowercase()] ?: return@mapNotNull null
                val write = engine.variationRenumberWriteFields(document.data, change.to, change.sequence, instant(at), session.uid) ?: noAnswer()
                write.value?.let { Change(document, it) }
            }
            val done = plan.rows.filter { it.changed }.map { it.from to it.to }
            val saved = TrackerChange.Saved(engine.variationRenumberSavedMessage(done, copiesFailed = full) ?: noAnswer(), copiesFailed = full)
            val stamp = tracker?.let { (engine.variationTrackerRenumberedFields(it) ?: noAnswer()).value }?.let { RulebookWrite.fromAnswer(it) ?: noAnswer() }
            write(base, changes, at, full, numberChange = null) { stamp?.let { save(trackerPath(base), it) } }
            sent = Sent(changes, saved, renumbered = done.isNotEmpty())
            saved
        }
        return if (full || !logFull(result)) outcome(result, base, sent) else null
    }

    /** [typed] becomes the number of the open variation [variationId]. [confirmed]: the reuse question was answered yes. */
    suspend fun changeNumber(base: VariationTrackerBase, variationId: String, typed: String, confirmed: Boolean): TrackerChange =
        withOrWithoutLog { full -> changeNumber(base, variationId, typed, confirmed, full) }

    private suspend fun changeNumber(base: VariationTrackerBase, variationId: String, typed: String, confirmed: Boolean, full: Boolean): TrackerChange? {
        val gone = TrackerChange.NotSaved(engine.textConstant(VariationTrackerText.NUMBER_NOT_FOUND_MESSAGE) ?: return TrackerChange.RulesUnavailable)
        val current = when (val read = storedVariations(base)) {
            null -> return TrackerChange.RulesUnavailable
            is ServerRead.Failed -> return failed(read.message, read.code)
            is ServerRead.Found -> read.value
        }
        val tracker = when (val read = reads.document(trackerPath(base))) {
            is ServerRead.Failed -> return failed(read.message, read.code)
            is ServerRead.Found -> read.value
        }
        val target = current.firstOrNull { it.id.equals(variationId, ignoreCase = true) } ?: return gone
        val inCollection = current.map { it.id.lowercase() }.toSet()
        // A variation kept only in its settings copies still counts: its numbers were issued.
        val copiesOnly = base.rows.filterNot { it.key() in inCollection }
        val asked = Question(base, target.id, typed, confirmed)
        val at = nowMs()

        val before = context(current, copiesOnly, base, tracker) ?: return TrackerChange.RulesUnavailable
        val number = when (val answer = asked.answer(before)) {
            null -> return TrackerChange.RulesUnavailable
            is Answer.Stop -> return answer.outcome
            is Answer.Number -> answer.number
        }
        val preview = engine.variationNumberChangeWriteFields(target.data, target.id, before.context, number, instant(at), session.uid) ?: return TrackerChange.RulesUnavailable
        if (preview.value?.clearStaleLockFirst == true) clearStaleLock(target.id)?.let { return it }

        var sent: Sent? = null
        val result = writer.transaction<TrackerChange>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val trackerNow = read(trackerPath(base))
            val stored = current.mapNotNull { row -> read(variation(row.id))?.let { StoredDocument(row.id, it) } }
            sent?.takeIf { it.isStored(stored) }?.let { return@transaction it.saved }
            val document = stored.firstOrNull { it.id == target.id } ?: return@transaction gone
            // One added since the query: its number is taken.
            val since = savedSince(base, inCollection + copiesOnly.map { it.key() })
            since.unread?.let { return@transaction it }
            val now = context(stored, copiesOnly + since.rows, base, trackerNow) ?: noAnswer()
            val to = when (val answer = asked.answer(now)) {
                null -> noAnswer()
                is Answer.Stop -> return@transaction answer.outcome
                is Answer.Number -> answer.number
            }
            val write = engine.variationNumberChangeWriteFields(document.data, target.id, now.context, to, instant(at), session.uid) ?: noAnswer()
            val set = write.value?.set ?: return@transaction gone
            val stamp = engine.variationNumberChangeTrackerWriteFields(trackerNow, base.job.id, base.job.parentType, session.uid, instant(at)) ?: noAnswer()
            val fields = RulebookWrite.fromAnswer(stamp) ?: noAnswer()
            val create = stamp.flag("create") ?: noAnswer()
            val saved = TrackerChange.Saved(engine.variationRenumberSavedMessage(listOf(document.data.text("voNumber").orEmpty() to to), copiesFailed = full) ?: noAnswer(), copiesFailed = full)
            val changes = listOf(Change(document, set))
            write(base, changes, at, full, now.context) { if (create) make(trackerPath(base), fields.set) else save(trackerPath(base), fields) }
            sent = Sent(changes, saved, renumbered = true)
            saved
        }
        return if (full || !logFull(result)) outcome(result, base, sent) else null
    }

    /** [save] as a whole, then once more without the job's log when that has no room for the entries (null; [savingWithLog]). */
    private suspend fun withOrWithoutLog(save: suspend (full: Boolean) -> TrackerChange?): TrackerChange =
        save(false) ?: save(true) ?: TrackerChange.RulesUnavailable

    private fun logFull(result: TransactionResult<*>) = (result as? TransactionResult.Failed)?.code == LOG_FULL

    // MARK: - The question of a new number

    private class Numbers(val context: VariationNumberChangeContext, val orderLocked: Boolean)

    private sealed interface Answer {
        data class Number(val number: String) : Answer
        data class Stop(val outcome: TrackerChange) : Answer
    }

    private inner class Question(val base: VariationTrackerBase, val variationId: String, val typed: String, val confirmed: Boolean) {
        /** `variationNumberChangeChoice` on [numbers]; null without an answer. */
        suspend fun answer(numbers: Numbers): Answer? {
            val c = numbers.context
            val choice = engine.variationNumberChangeChoice(typed, variationId, c.variations, c.prefix, c.padding, numbers.orderLocked, base.role, base.managesJob)
            return when (choice) {
                null -> null
                is VariationNumberChange.Refused -> Answer.Stop(TrackerChange.NotSaved(choice.message))
                is VariationNumberChange.Allowed -> {
                    val question = choice.question
                    if (question != null && !confirmed) Answer.Stop(TrackerChange.Ask(question)) else Answer.Number(choice.number)
                }
            }
        }
    }

    private suspend fun context(stored: List<StoredDocument>, copiesOnly: List<JsonObject>, base: VariationTrackerBase, tracker: JsonObject?): Numbers? {
        val rows = engine.parseVariationDocuments(stored) ?: return null
        val row = engine.parseVariationTrackerDocument(base.job.id, tracker) ?: return null
        val numbering = Numbering.of(row) ?: return null
        return Numbers(VariationNumberChangeContext(rows + copiesOnly, numbering.prefix, numbering.padding), numbering.orderLocked)
    }

    // MARK: - The writes

    private class Numbering(val prefix: String, val padding: Int, val orderLocked: Boolean) {
        companion object {
            /** [row] is `parseVariationTrackerDocument`'s answer. */
            fun of(row: JsonObject): Numbering? =
                Numbering(row.text("prefix") ?: return null, row.siteNumber("padding")?.toInt() ?: return null, row.flag("orderLocked") ?: return null)
        }
    }

    private suspend fun TransactionWriter.numbering(base: VariationTrackerBase, tracker: JsonObject?): Numbering =
        Numbering.of(engine.parseVariationTrackerDocument(base.job.id, tracker) ?: noAnswer()) ?: noAnswer()

    /** The variations in the job's log as it is now. */
    private suspend fun TransactionWriter.logged(base: VariationTrackerBase): List<JsonObject> {
        val id = base.rows.firstOrNull()?.text("id") ?: return emptyList()
        val log = read(settings((engine.variationCopyDocumentIds(id, base.job.id) ?: noAnswer()).log)) ?: return emptyList()
        return engine.parseVariationLogDocument(base.job.id, log) ?: noAnswer()
    }

    /** The variations of the job that are not among those the save knows; [unread]: why the server did not give them. */
    private class Since(val rows: List<JsonObject>, val unread: TrackerChange? = null)

    /**
     * Web `rowsSavedSince`, in every run of the transaction and in this order: the job's log, then its variations from the
     * server, as one can be missing from the log (no room left, an older app whose copy did not save). Every save writes the log,
     * so one that lands after they are read changes the log read before them, and the transaction runs again.
     */
    private suspend fun TransactionWriter.savedSince(base: VariationTrackerBase, known: Set<String>): Since {
        val logged = logged(base)
        val listed = when (val read = storedVariations(base)) {
            null -> noAnswer()
            is ServerRead.Failed -> return Since(emptyList(), failed(read.message, read.code))
            is ServerRead.Found -> engine.parseVariationDocuments(read.value) ?: noAnswer()
        }
        val found = listed.map { it.key() }.toSet()
        return Since((listed + logged.filterNot { it.key() in found }).filterNot { it.key() in known })
    }

    /** One variation as stored, and what its renumber sets on it. */
    private class Change(val document: StoredDocument, val set: JsonObject)

    /**
     * What a run of the transaction handed over. Firestore runs it again when the reply was lost: the variations then
     * already hold these numbers and places, and the save is done, not changed by "someone else".
     */
    private class Sent(val changes: List<Change>, val saved: TrackerChange.Saved, val renumbered: Boolean) {
        fun isStored(now: List<StoredDocument>): Boolean = changes.isNotEmpty() && changes.all { change ->
            val stored = now.firstOrNull { it.id == change.document.id }?.data ?: return@all false
            listOf("voNumber", "sequence").all { name -> change.set[name] == null || content(change.set[name]) == content(stored[name]) }
        }

        private fun content(value: JsonElement?) = (value as? JsonPrimitive)?.content
    }

    /**
     * Writes [changes] on the variations, their item copies and the job's log, with [tracker]'s write. Every read is made
     * first, as Firestore requires. The dates are the save's own instant and the stored ones, all written as Timestamps.
     * [full]: the log has no room for the entries ([touchLog]).
     */
    private suspend fun TransactionWriter.write(
        base: VariationTrackerBase,
        changes: List<Change>,
        at: Long,
        full: Boolean,
        numberChange: VariationNumberChangeContext?,
        tracker: TransactionWriter.() -> Unit,
    ) {
        val by = mapOf("updatedByUid" to JsonPrimitive(session.uid))
        val ids = changes.map { engine.variationCopyDocumentIds(it.document.id, base.job.id) ?: noAnswer() }
        val logPath = ids.firstOrNull()?.let { settings(it.log) }
        val items = ids.map { read(settings(it.item)) }
        val log = logPath?.let { read(it) }
        val copies = changes.mapIndexed { i, change ->
            engine.variationRenumberCopyWrites(change.document.id, change.document.data, change.set, items[i], session.uid, at, numberChange) ?: noAnswer()
        }
        val logFields = if (full) null else logFields(base, log, copies)
        changes.forEachIndexed { i, change ->
            save(variation(change.document.id), RulebookWrite(JsonObject(change.set + by)))
            copies[i].item?.let { save(settings(ids[i].item), RulebookWrite(it.dated() ?: noAnswer())) }
        }
        if (logPath != null) when {
            logFields == null -> touchLog(logPath, log)
            log == null -> make(logPath, logFields)
            else -> save(logPath, RulebookWrite(logFields))
        }
        tracker()
    }

    /** The job's log with each variation's entry laid over it in turn (`variationLogSave`), as one write. */
    private suspend fun TransactionWriter.logFields(base: VariationTrackerBase, stored: JsonObject?, copies: List<VariationRenumberCopies>): JsonObject {
        var log = stored
        var set = JsonObject(emptyMap())
        for (copy in copies) {
            val fields = (engine.variationLogSave(log, copy.log, base.job.id, base.job.parentType, org) ?: noAnswer()).dated() ?: noAnswer()
            set = JsonObject(set + fields)
            log = JsonObject(log.orEmpty() + fields)
        }
        return set
    }

    /** A partial update with every `{ seconds, nanoseconds }` in it as a Timestamp. */
    private fun TransactionWriter.save(path: String, write: RulebookWrite) {
        val (set, tokens) = StoredRows.tokenized(write.set) { s, n -> timestamp(s, n) }
        update(path, RulebookWrite(set as JsonObject, write.remove), withMetadata = true, tokens = tokens)
    }

    private fun TransactionWriter.make(path: String, fields: JsonObject) {
        val (set, tokens) = StoredRows.tokenized(fields) { s, n -> timestamp(s, n) }
        create(path, set as JsonObject, withMetadata = true, tokens = tokens)
    }

    /**
     * An Open variation that still stores `voNumberLocked: true` is unlocked in a transaction of its own that reads it
     * again, so one submitted on another device meanwhile keeps its lock. RULEBOOK §22: `{ voNumberLocked: false }`. Null
     * when it went through (or there was nothing to clear).
     */
    private suspend fun clearStaleLock(id: String): TrackerChange? {
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(variation(id)) ?: return@transaction
            val row = engine.parseVariationDocuments(listOf(StoredDocument(id, stored))) ?: noAnswer()
            if ((engine.variationStaleNumberLocks(row) ?: noAnswer()).isEmpty()) return@transaction
            update(variation(id), RulebookWrite(JsonObject(mapOf("voNumberLocked" to JsonPrimitive(false), "updatedByUid" to JsonPrimitive(session.uid)))), withMetadata = true)
        }
        return when (result) {
            is TransactionResult.Committed -> null
            TransactionResult.RulesUnavailable -> TrackerChange.RulesUnavailable
            TransactionResult.NotAllowed -> failed("", null)
            is TransactionResult.Failed -> failed(result.message, result.code)
        }
    }

    // MARK: - What it came to

    private suspend fun outcome(result: TransactionResult<TrackerChange>, base: VariationTrackerBase, sent: Sent?): TrackerChange = when (result) {
        is TransactionResult.Committed -> {
            if (result.value is TrackerChange.Saved && sent?.renumbered == true) notices.renumbered(session, base.job)
            result.value
        }
        TransactionResult.RulesUnavailable -> TrackerChange.RulesUnavailable
        TransactionResult.NotAllowed -> failed("", null)
        is TransactionResult.Failed -> failed(result.message, result.code)
    }

    /** iOS `failureMessage`: "Nothing was renumbered: {reason}"; no connection is the online-only words. */
    private suspend fun failed(reason: String, code: String?): TrackerChange {
        val words = if (code == "unavailable") engine.offlineOnlineOnlyMessage() else engine.variationRenumberFailedMessage(reason)
        return words?.let { TrackerChange.NotSaved(it) } ?: TrackerChange.RulesUnavailable
    }

    private suspend fun TransactionWriter.failedWords(reason: String): String = engine.variationRenumberFailedMessage(reason) ?: noAnswer()

    /** Every variation of the job, as the server has it now. */
    private suspend fun storedVariations(base: VariationTrackerBase): ServerRead<List<StoredDocument>>? =
        reads.jobVariations(engine, org, base.job.id)

    private fun variation(id: String) = siteDocumentPath(org, "variations", id)

    private fun settings(id: String) = siteDocumentPath(org, "settings", id)

    private fun trackerPath(base: VariationTrackerBase) = siteDocumentPath(org, "variationTrackers", base.job.id)

    private fun JsonObject.key() = text("id").orEmpty().lowercase()
}

/** The fields with the milliseconds at each of their `timestampFields` as a stored Timestamp reads. Null when a path does not lead to an instant. */
private fun VariationSaveFields.dated(): JsonObject? =
    timestampFields.fold<String, JsonElement?>(fields) { at, path -> at?.dated(path.split('.')) } as? JsonObject

private fun JsonElement.dated(path: List<String>): JsonElement? {
    if (path.isEmpty()) return when (this) {
        is JsonObject -> takeIf { keys == setOf("seconds", "nanoseconds") }
        is JsonPrimitive -> takeUnless { it.isString }?.content?.toDoubleOrNull()?.let { instant(it.toLong()) }
        else -> null
    }
    return when (this) {
        is JsonObject -> this[path.first()]?.dated(path.drop(1))?.let { JsonObject(this + (path.first() to it)) }
        is JsonArray -> path.first().toIntOrNull()?.let { i -> getOrNull(i)?.dated(path.drop(1))?.let { value -> JsonArray(toMutableList().also { it[i] = value }) } }
        else -> null
    }
}
