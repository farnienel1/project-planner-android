package us.projectplanner.android.data.write

import kotlinx.coroutines.CompletableDeferred
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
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
        wait: Long? = waitMillis,
        onSettledAfterTimeout: ((Throwable?) -> Unit)? = null,
    ): WriteResult {
        val allowed = engine.syncWriteAllowed(trigger) ?: return WriteResult.RulesUnavailable
        if (!allowed) return WriteResult.NotAllowed
        if (write.isEmpty) return WriteResult.NothingToWrite

        val fields = LinkedHashMap(FirestoreValues.updateMap(write, sink.deleteField, tokens))
        if (withMetadata) {
            val metadata = engine.writeMetadataFields(uid) ?: return WriteResult.RulesUnavailable
            metadata.forEach { (k, v) -> fields[k] = FirestoreValues.convert(v) }
            fields["updatedAt"] = sink.serverTimestamp
        }

        val done = CompletableDeferred<Throwable?>()
        sink.update(path, fields) { error -> done.complete(error) }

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
        return refusal(error)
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
     * `onSettledAfterTimeout`.
     */
    suspend fun outcomeOf(error: Throwable): WriteResult = refusal(error)

    private suspend fun refusal(error: Throwable): WriteResult {
        val code = sink.errorCode(error)
        val gone = engine.editOfMissingDocumentIsRefused(isCreate = false, code = code)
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
