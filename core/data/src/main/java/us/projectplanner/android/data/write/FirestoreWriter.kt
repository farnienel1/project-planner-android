package us.projectplanner.android.data.write

import kotlinx.coroutines.CompletableDeferred
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.editOfMissingDocumentIsRefused
import us.projectplanner.android.rulebook.syncWriteAllowed
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.writeMetadataFields

/**
 * Where a write goes. [FirestoreWriteSink] in the app; a fake in tests, so the writer is tested on the JVM.
 */
interface WriteSink {
    /** Firestore's server-time value (`FieldValue.serverTimestamp()`). */
    val serverTimestamp: Any

    /** Firestore's delete-this-field value (`FieldValue.delete()`). */
    val deleteField: Any

    /**
     * Starts one partial `update` of the document at [path] and calls [onComplete] once when the server confirms
     * (null) or refuses (the error). The write is never cancelled: Firestore keeps it and sends it when it can.
     */
    fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit)

    /**
     * Starts one `set` of the document at [path]: merged into the stored fields when [merge] is true (`set` with
     * `SetOptions.merge()`), otherwise the whole document is replaced. Calls [onComplete] once, as [update] does. Only
     * for the documents whose security rules list their only keys (see [FirestoreWriter.setMerge],
     * [FirestoreWriter.setDocument]).
     */
    fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit)

    /** The Firestore error code as text (`not-found`, `permission-denied`, …), or null when [error] has none. */
    fun errorCode(error: Throwable): String?
}

/** What one write came to. Screens show these; none of them is a guess. */
sealed interface WriteResult {
    /** The server confirmed it. */
    data object Saved : WriteResult

    /** Nothing had changed, so nothing was written (RULEBOOK §1 "Never re-save what you didn't change"). */
    data object NothingToWrite : WriteResult

    /**
     * The server did not confirm in time. Firestore holds the write and sends it when it can; the row shows
     * "Pending sync" ([PendingWrites]). It is never queued a second time.
     */
    data object PendingSync : WriteResult

    /** The rulebook refused it; [message] is the rulebook's text (for example `EDIT_OF_MISSING_DOCUMENT_MESSAGE`). */
    data class Refused(val message: String) : WriteResult

    /** The rulebook did not answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : WriteResult

    /** The trigger may not write (`syncWriteAllowed` said no). A programming mistake; nothing was written. */
    data object NotAllowed : WriteResult

    /**
     * The server refused it for another reason, or the write could not be sent; [message] is Firestore's and [code]
     * its error code text (`permission-denied`, `unavailable`, …), for the rulebook's replay rules.
     */
    data class Failed(val message: String, val code: String? = null) : WriteResult
}

/**
 * The one place Android writes a shared document (parity checklist A80). The twin of iOS `FirestoreWriteAck.run` with
 * `FirebaseBackend`'s write helpers. It keeps the write discipline and decides nothing about the data:
 *
 * - only a trigger the rulebook allows writes (`syncWriteAllowed`: a user action or its offline replay);
 * - every write is a partial `update` of the fields a rulebook builder gave ([RulebookWrite]);
 * - with [withMetadata] it adds `writeMetadataFields(uid, 'android')` and the server `updatedAt` (RULEBOOK §1). The
 *   writer keeps no list of exceptions: a call site passes `withMetadata = false` only where the rulebook says the
 *   write carries none, and names that section (proposal P40 moves this into the builders' answers);
 * - beside `update`, two `set` forms for the documents whose security rules list their only keys and so refuse write
 *   metadata (web `firestore.rules`: `worksListPicks/{uid}` is set-merged, `users/{uid}/private/taxIds` is written
 *   whole); iOS writes both without metadata (`FirebaseBackend.writeMyWorksPicks`, `saveSensitiveProfile`). Their
 *   call sites pass `withMetadata = false` and name that rule; a dotted key is never set (RULEBOOK §1);
 * - it waits for the server for at most [waitMillis], then reports [WriteResult.PendingSync] and leaves the write to
 *   Firestore's own queue, as iOS does (15 s is iOS `FirestoreWriteAck.defaultTimeoutSeconds`, a Swift constant:
 *   proposal P37);
 * - a refusal because the document is gone is the rulebook's (`editOfMissingDocumentIsRefused`) and shows
 *   `EDIT_OF_MISSING_DOCUMENT_MESSAGE`; the document is never re-created.
 */
class FirestoreWriter(
    private val engine: RulebookEngine,
    private val sink: WriteSink,
    val pending: PendingWrites,
    private val waitMillis: Long = DEFAULT_WAIT_MILLIS,
) {
    /**
     * Updates the existing document at [path] with [write]. An update never creates a document: Firestore refuses it
     * when the document is gone, and that refusal is read by the rulebook.
     *
     * @param uid the signed-in user's id, for the write metadata.
     * @param trigger a [us.projectplanner.android.rulebook.SyncWriteTrigger] name.
     * @param tokens token texts in the builder's answer and the values that replace them (for example a Timestamp).
     * @param wait how long to wait for the server before reporting [WriteResult.PendingSync]; null waits until the
     *   server answers (iOS does this where it calls plain `updateData`, for example the legal pack).
     * @param onSettledAfterTimeout called once with the write's late outcome (null: confirmed) when, and only when,
     *   its wait ran out first, so the caller hears a late refusal (iOS `FirestoreWriteAck.run`'s
     *   `onSettledAfterTimeout`). Never called when the result is not [WriteResult.PendingSync].
     */
    suspend fun update(
        path: String,
        write: RulebookWrite,
        uid: String,
        trigger: String,
        withMetadata: Boolean,
        tokens: Map<String, Any?> = emptyMap(),
        serverTimeFields: List<String> = emptyList(),
        wait: Long? = waitMillis,
        onSettledAfterTimeout: ((Throwable?) -> Unit)? = null,
    ): WriteResult {
        val allowed = engine.syncWriteAllowed(trigger) ?: return WriteResult.RulesUnavailable
        if (!allowed) return WriteResult.NotAllowed
        if (write.isEmpty) return WriteResult.NothingToWrite

        val fields = LinkedHashMap(FirestoreValues.updateMap(write, sink.deleteField, tokens))
        serverTimeFields.forEach { fields[it] = sink.serverTimestamp }
        if (withMetadata && !addMetadata(fields, uid)) return WriteResult.RulesUnavailable
        return send(path = path, isCreate = false, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout) { done ->
            sink.update(path, fields, done)
        }
    }

    /**
     * Merges [fields] into the document at [path] (Firestore `set` with merge), creating it when it is missing: the
     * other fields stay as stored. For `organizations/{orgId}/worksListPicks/{uid}` (`myWorksPicksWriteFields`, RULEBOOK
     * §21 "merge; the other kind left as stored"), whose rules allow only `projects`, `smallWorks` and `updatedAt`.
     *
     * @param fields the rulebook builder's document fields (never dotted keys: a merge-set would store them as literal
     *   names, RULEBOOK §1).
     * @param serverTimeFields fields written as the server time (`FieldValue.serverTimestamp()`), as iOS adds
     *   `updatedAt` to the builder's answer.
     * The other parameters are [update]'s.
     */
    suspend fun setMerge(
        path: String,
        fields: JsonObject,
        uid: String,
        trigger: String,
        withMetadata: Boolean,
        serverTimeFields: List<String> = emptyList(),
        tokens: Map<String, Any?> = emptyMap(),
        wait: Long? = waitMillis,
        onSettledAfterTimeout: ((Throwable?) -> Unit)? = null,
    ): WriteResult = writeSet(
        path = path, fields = fields, merge = true, uid = uid, trigger = trigger, withMetadata = withMetadata,
        serverTimeFields = serverTimeFields, tokens = tokens, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout,
    )

    /**
     * Writes the document at [path] whole (Firestore `set` without merge): what was stored is replaced. Only for a
     * document the rulebook gives whole: `users/{uid}/private/taxIds` (`sensitiveProfileWriteFields` /
     * `taxIdsDocumentFields`, RULEBOOK §1 "Create shapes": "its only fields, written whole"). Never for any other
     * document: those are partial updates ([update]).
     *
     * The parameters are [setMerge]'s.
     */
    suspend fun setDocument(
        path: String,
        fields: JsonObject,
        uid: String,
        trigger: String,
        withMetadata: Boolean,
        serverTimeFields: List<String> = emptyList(),
        tokens: Map<String, Any?> = emptyMap(),
        wait: Long? = waitMillis,
        onSettledAfterTimeout: ((Throwable?) -> Unit)? = null,
    ): WriteResult = writeSet(
        path = path, fields = fields, merge = false, uid = uid, trigger = trigger, withMetadata = withMetadata,
        serverTimeFields = serverTimeFields, tokens = tokens, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout,
    )

    private suspend fun writeSet(
        path: String,
        fields: JsonObject,
        merge: Boolean,
        uid: String,
        trigger: String,
        withMetadata: Boolean,
        serverTimeFields: List<String>,
        tokens: Map<String, Any?>,
        wait: Long?,
        onSettledAfterTimeout: ((Throwable?) -> Unit)?,
    ): WriteResult {
        val allowed = engine.syncWriteAllowed(trigger) ?: return WriteResult.RulesUnavailable
        if (!allowed) return WriteResult.NotAllowed
        if (fields.isEmpty()) return WriteResult.NothingToWrite
        // RULEBOOK §1: a dotted key is only used with a partial update, never with a set. A programming mistake.
        if ((fields.keys + serverTimeFields).any { '.' in it }) return WriteResult.NotAllowed

        val out = LinkedHashMap<String, Any?>()
        fields.forEach { (key, value) -> out[key] = FirestoreValues.convert(value, tokens) }
        serverTimeFields.forEach { out[it] = sink.serverTimestamp }
        if (withMetadata && !addMetadata(out, uid)) return WriteResult.RulesUnavailable
        // A set never fails because the document is gone, so its refusal is read as a create's (iOS `isCreate`).
        return send(path = path, isCreate = true, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout) { done ->
            sink.set(path, out, merge, done)
        }
    }

    /** `writeMetadataFields(uid, 'android')` and the server `updatedAt` into [fields]; false without an answer. */
    private suspend fun addMetadata(fields: MutableMap<String, Any?>, uid: String): Boolean {
        val metadata = engine.writeMetadataFields(uid) ?: return false
        metadata.forEach { (k, v) -> fields[k] = FirestoreValues.convert(v) }
        fields["updatedAt"] = sink.serverTimestamp
        return true
    }

    /** Hands the write to the sink through [start], then waits as [update] describes. */
    private suspend fun send(
        path: String,
        isCreate: Boolean,
        wait: Long?,
        onSettledAfterTimeout: ((Throwable?) -> Unit)?,
        start: ((Throwable?) -> Unit) -> Unit,
    ): WriteResult {
        val done = CompletableDeferred<Throwable?>()
        start { error -> done.complete(error) }

        val settled = try {
            if (wait == null) Settled(done.await()) else withTimeoutOrNull(wait) { Settled(done.await()) }
        } catch (e: CancellationException) {
            // The caller went away while waiting. Firestore still sends the write, so it still shows Pending sync.
            if (!done.isCompleted) hold(path, done, onSettledAfterTimeout)
            throw e
        }
        if (settled == null) {
            hold(path, done, onSettledAfterTimeout)
            return WriteResult.PendingSync
        }
        val error = settled.error ?: return WriteResult.Saved
        return refusal(error, isCreate)
    }

    /**
     * Firestore holds the write. Mark it now, so the row shows Pending sync at once; when it finishes, whatever its
     * outcome, the caller hears it and the mark is cleared.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun hold(path: String, done: CompletableDeferred<Throwable?>, onSettled: ((Throwable?) -> Unit)?) {
        pending.mark(path)
        done.invokeOnCompletion {
            onSettled?.invoke(done.getCompleted())
            pending.settle(path)
        }
    }

    /**
     * What a write's error means, read by the rulebook as [update] reads it: [WriteResult.Refused] for a deleted
     * document, otherwise [WriteResult.Failed] with the error code. For a late outcome heard through
     * `onSettledAfterTimeout`. [isCreate] true for a [setMerge] or [setDocument] (never "deleted on another device").
     */
    suspend fun outcomeOf(error: Throwable, isCreate: Boolean = false): WriteResult = refusal(error, isCreate)

    private suspend fun refusal(error: Throwable, isCreate: Boolean): WriteResult {
        val code = sink.errorCode(error)
        val gone = engine.editOfMissingDocumentIsRefused(isCreate = isCreate, code = code)
            ?: return WriteResult.RulesUnavailable
        if (gone) {
            val message = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return WriteResult.RulesUnavailable
            return WriteResult.Refused(message)
        }
        return WriteResult.Failed(error.localizedMessage?.ifBlank { null } ?: "Please try again.", code)
    }

    private class Settled(val error: Throwable?)

    companion object {
        /** iOS `FirestoreWriteAck.defaultTimeoutSeconds` (15 s). A Swift constant, not a rulebook one (proposal P37). */
        const val DEFAULT_WAIT_MILLIS = 15_000L
    }
}
