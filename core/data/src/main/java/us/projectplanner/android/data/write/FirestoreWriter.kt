package us.projectplanner.android.data.write

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.atomic.AtomicReference
import us.projectplanner.android.data.PLEASE_TRY_AGAIN
import us.projectplanner.android.data.refusedLine
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.QualificationLibraryWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState
import us.projectplanner.android.rulebook.editOfMissingDocumentIsRefused
import us.projectplanner.android.rulebook.isPushTokenPlaceholderUserId
import us.projectplanner.android.rulebook.newRecordSaveOutcome
import us.projectplanner.android.rulebook.serverErrorReason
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
     * The SDK Timestamp of the instant [epochMs] (epoch milliseconds): `com.google.firebase.Timestamp` in the app, a
     * marker in tests. For the fields a create builder names in `timestampFields` (RULEBOOK §1 "Create documents"): a
     * number there would sort below every Timestamp and drop out of every `date >=` listener.
     */
    fun timestamp(epochMs: Long): Any

    /**
     * The SDK Timestamp of a stored instant read back as `{seconds, nanoseconds}` ([us.projectplanner.android.data.FirestoreJson]),
     * kept to the nanosecond, for a stored row written back whole (a timesheet's `expenseEntries` with one decision
     * changed): the rulebook's fingerprints read those instants, so they must come back exactly as stored. Fakes that
     * only know milliseconds keep the default.
     */
    fun timestamp(seconds: Long, nanoseconds: Int): Any = timestamp(seconds * 1000L + nanoseconds / 1_000_000)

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

    /**
     * Runs [body] in one Firestore transaction (every read before any write, as Firestore requires) and calls
     * [onComplete] once with null when it committed, else the error. Firestore may run [body] more than once when
     * another device wrote the same documents meanwhile; [body] reads again each time. A transaction is never queued
     * offline: it commits or fails.
     */
    fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit)

    /**
     * Starts one Firestore write batch of [ops] (all or nothing: Firestore `WriteBatch`) and calls [onComplete] once
     * when the server confirms (null) or refuses (the error), as [update] does. Like a single write, a batch is never
     * cancelled: Firestore keeps it and sends it when it can.
     */
    fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit)

    /**
     * Reads the document at [path] from the server, never from the phone's copy, and calls [onRead] once with what came
     * of it ([ServerCopy]). [by]: looked for with a query instead of by its id ([LookBy]). A fake that holds no server
     * keeps the default: no answer.
     */
    fun serverCopy(path: String, by: LookBy? = null, onRead: (ServerCopy) -> Unit) = onRead(ServerCopy(ServerCopyState.UNREACHED))

    /** The Firestore error code as text (`not-found`, `permission-denied`, …), or null when [error] has none. */
    fun errorCode(error: Throwable): String?

    /**
     * Firestore's remove-these-from-the-array value (`FieldValue.arrayRemove(...)`), for [FirestoreWriter.deviceOwnedArrayRemove]
     * only. Fakes keep the default marker.
     */
    fun arrayRemove(values: List<String>): Any = ArrayRemoveMarker(values)

    /**
     * Firestore's add-these-to-the-array value (`FieldValue.arrayUnion(...)`), for a rulebook builder that says to union a
     * row onto an array (`healthSafetySignatureWriteFields`' `arrayRow` onto `signatures`, RULEBOOK 1.8.0 §1). [values]
     * are already in Firestore form. Fakes keep the default marker.
     */
    fun arrayUnion(values: List<Any?>): Any = ArrayUnionMarker(values)

    /**
     * Calls [onComplete] once every write this phone has handed to Firestore for the signed-in user has reached the
     * server (Firestore `waitForPendingWrites`), or with the error when it cannot tell. Fakes answer at once.
     */
    fun waitForPendingWrites(onComplete: (Throwable?) -> Unit) = onComplete(null)
}

/**
 * A look at the server by a query on [field] == [value] ([WriteSink.serverCopy]): the security rules refuse a look by id at
 * a leave adjustment or a saved report that is not there, and answer the query on the person it is about (RULEBOOK §1).
 */
data class LookBy(val field: String, val value: String)

/** [WriteSink.arrayRemove]'s default: what a fake sink records in place of `FieldValue.arrayRemove`. */
data class ArrayRemoveMarker(val values: List<String>)

/** [WriteSink.arrayUnion]'s default: what a fake sink records in place of `FieldValue.arrayUnion`. */
data class ArrayUnionMarker(val values: List<Any?>)

/** One operation of a [WriteSink.commitBatch], its fields already in Firestore form ([FirestoreWriter.batch] builds them). */
sealed interface SinkOp {
    val path: String

    /** A `set`: merged into the stored fields when [merge], otherwise the whole document. */
    data class SetDoc(override val path: String, val fields: Map<String, Any?>, val merge: Boolean) : SinkOp

    /** A partial `update` (dotted keys are field paths). */
    data class UpdateDoc(override val path: String, val fields: Map<String, Any?>) : SinkOp

    data class DeleteDoc(override val path: String) : SinkOp
}

/**
 * One write of a [FirestoreWriter.batch], as a rulebook builder gave it. The same three forms as the single writes:
 * [SetDocument] ([FirestoreWriter.create] / [FirestoreWriter.setDocument] / [FirestoreWriter.setMerge]), [UpdateDocument]
 * ([FirestoreWriter.update]) and [DeleteDocument].
 */
/**
 * What [FirestoreWriter.batchInChunks] came to: [written] of [total] operations are in Firestore (confirmed, or held as
 * Pending sync when [pendingSync]); [stoppedWith] is the result of the chunk that stopped the run, null when every chunk
 * went.
 */
data class ChunkedWriteResult(val written: Int, val total: Int, val pendingSync: Boolean, val stoppedWith: WriteResult?)

sealed interface BatchWrite {
    val path: String

    /**
     * A `set` of [fields] (the builder's document fields; never a dotted key): the whole document, or merged into the
     * stored one when [merge]. With [withMetadata], `writeMetadataFields(uid, 'android')` and the server `updatedAt` are
     * added; [serverTimeFields] are written as the server time; [tokens] as in [FirestoreWriter.update]. Passes the
     * writer's [CreateGuard] (a set can create the document).
     */
    data class SetDocument(
        override val path: String,
        val fields: JsonObject,
        val withMetadata: Boolean,
        val merge: Boolean = false,
        val serverTimeFields: List<String> = emptyList(),
        val tokens: Map<String, Any?> = emptyMap(),
    ) : BatchWrite

    /** A partial `update` of an existing document with [write] ([FirestoreWriter.update]'s rules). An empty one is left out. */
    data class UpdateDocument(
        override val path: String,
        val write: RulebookWrite,
        val withMetadata: Boolean,
        val serverTimeFields: List<String> = emptyList(),
        val tokens: Map<String, Any?> = emptyMap(),
    ) : BatchWrite

    /** Deletes the document (a missing one is not an error: Firestore allows it). */
    data class DeleteDocument(override val path: String) : BatchWrite

    /**
     * A new document from a rulebook create builder ([FirestoreWriter.createDocument]'s rules: [CreateDocumentFields],
     * [CreateGuard.allowsCreateDocument]). Written whole, never merged.
     */
    data class CreateDocument(override val path: String, val document: us.projectplanner.android.rulebook.CreateDocument) : BatchWrite
}

/** The reads and writes of one transaction ([WriteSink.runTransaction]). */
interface TransactionScope {
    /** The document at [path] as rulebook JSON ([us.projectplanner.android.data.FirestoreJson]), or null when it is missing. */
    fun read(path: String): JsonObject?

    /** A plain `set` of the whole document at [path] (never a merge). */
    fun set(path: String, fields: Map<String, Any?>)

    /**
     * A partial `update` of the existing document at [path] (dotted keys are field paths; Firestore refuses it when the
     * document is gone). For a save that reads the stored copy first and writes only the builder's fields (the
     * organisation's working hours and payment runs, iOS `transaction.updateData`).
     */
    fun update(path: String, fields: Map<String, Any?>)

    /**
     * A merge-`set` of [fields] at [path] (nested maps, never dotted keys): creates the document when it is missing and
     * leaves its other fields as they are. For a list a rulebook builder rebuilds from the stored copy inside the same
     * transaction (the organisation's insurance & accreditations section, iOS `transaction.setData(…, merge: true)` in
     * `FirebaseBackend+OrgCompliance.swift`).
     */
    fun setMerge(path: String, fields: Map<String, Any?>)

    fun delete(path: String)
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
     * The server refused it for another reason, or the write could not be sent; [message] is why in the rulebook's words
     * (`serverErrorReason`), else "Please try again."; [code] is Firestore's error code text (`permission-denied`,
     * `unavailable`, …), for the rulebook's replay rules.
     */
    data class Failed(override val message: String, val code: String? = null) : WriteResult, FailedWrite {
        /** Firestore's own words. Never shown: only to tell a full page from another refusal ([us.projectplanner.android.data.healthSafetyPageFull]). */
        var serverWords: String? = null
            internal set
        override var server: ServerReason? = null
            internal set
    }
}

/** A save that failed: [WriteResult.Failed] and [TransactionResult.Failed]. */
sealed interface FailedWrite {
    val message: String

    /** Set when [message] is only why, for the page's own sentence to go before it ([us.projectplanner.android.data.failureWords]); null: a whole sentence already. */
    val server: ServerReason?
}

/** Why the server refused, in the rulebook's words (`serverErrorReason`); [text] null: nothing a person can do. */
data class ServerReason(val text: String?)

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
 * - a write that asks for the server's own answer (`wait = null`) waits for it, but at most [serverAnswerMillis]
 *   ([SERVER_ANSWER_LIMIT_MILLIS], 15 s, known issues #128 and #137). Firestore answers a write only while the user it was
 *   queued under is still signed in, so before this a sign-out or account switch mid-save left "Saving…" for ever
 *   (owner decision 17 Nov "A save never sticks on Saving…"). Past the limit it is [WriteResult.PendingSync] like any
 *   bounded wait: Firestore holds the write and [onSettledAfterTimeout] hears its late outcome, so the caller can
 *   show "saved on this phone, waiting for the server" ([ServerConfirmation]) and then the server's real answer;
 * - a refusal because the document is gone is the rulebook's (`editOfMissingDocumentIsRefused`) and shows
 *   `EDIT_OF_MISSING_DOCUMENT_MESSAGE`; the document is never re-created;
 * - [create] writes a new document whole (a plain `set`, never a merge: RULEBOOK §2 "A create always writes a new
 *   document id … never a merge onto an existing document"), and [transaction] runs reads, a rulebook decision and
 *   the writes it allows as one (a booking delete with its tombstone, a Replace: RULEBOOK §2 "Offline delete",
 *   "Offline Replace"). Both pass [createGuard] first: a new labour or subcontractor booking or leave request is
 *   never a plain create ([CreateGuard.App]);
 * - [createDocument] writes a new document a rulebook create builder gave whole (RULEBOOK §1 "Create documents",
 *   1.123.0): its `timestampFields` as Timestamps, its `serverTimeFields` as the server time, the write metadata when
 *   it says so ([CreateDocumentFields]). The only way a labour, subcontractor or manager schedule booking or a leave request is created
 *   (known issue #49 closed for those creates; manager schedule bookings since 1.124.0, web P52);
 * - [batch] writes several documents all or nothing (sets, updates and deletes), with the same wait, Pending sync and
 *   refusal reading as a single write (wave 4: clash approvals, un-approve, dismissals, the catalogue).
 */
class FirestoreWriter(
    private val engine: RulebookEngine,
    private val sink: WriteSink,
    val pending: PendingWrites,
    val waitMillis: Long = DEFAULT_WAIT_MILLIS,
    private val createGuard: CreateGuard = CreateGuard.App,
    private val serverAnswerMillis: Long = SERVER_ANSWER_LIMIT_MILLIS,
    /**
     * The Firebase Auth uid signed in on this phone now (the app passes `Firebase.auth.currentUser?.uid`). Only the
     * device-owned writes read it: they go to that account's own users document and no other. Null (the default) means
     * no device-owned write is allowed.
     */
    private val authUid: () -> String? = { null },
    /** Told of each write the server refused: the error's class and code, never its words, a path or a person. */
    private val log: (String) -> Unit = {},
) {
    /** Where the rulebook is asked about a look at the server ([savedOrRefused]): on the thread that brought its answer. */
    private val looks = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    /** [WriteSink.timestamp]: the SDK Timestamp of [epochMs], for a caller's [tokens]. */
    fun timestamp(epochMs: Long): Any = sink.timestamp(epochMs)

    /** [WriteSink.deleteField]: takes a field off in a merged set ([BatchWrite.SetDocument] with `merge`), for a caller's tokens. */
    val deleteField: Any get() = sink.deleteField

    /** [WriteSink.arrayUnion]: Firestore's array-union value of [values] (already in Firestore form), for a caller's tokens. */
    fun arrayUnion(values: List<Any?>): Any = sink.arrayUnion(values)

    /**
     * Updates the existing document at [path] with [write]. An update never creates a document: Firestore refuses it
     * when the document is gone, and that refusal is read by the rulebook.
     *
     * @param uid the signed-in user's id, for the write metadata.
     * @param trigger a [us.projectplanner.android.rulebook.SyncWriteTrigger] name.
     * @param tokens token texts in the builder's answer and the values that replace them (for example a Timestamp).
     * @param wait how long to wait for the server before reporting [WriteResult.PendingSync]; null waits for the
     *   server's own answer (iOS awaits plain `updateData` there, for example the legal pack), but never longer than
     *   [serverAnswerMillis] (known issue #128): then it is [WriteResult.PendingSync] too, and the caller shows it as
     *   waiting for the server ([ServerConfirmation]).
     * @param onSettledAfterTimeout called once with the write's late outcome (null: confirmed) when, and only when,
     *   its wait ran out first, or the caller was cancelled while waiting (also when the server answered at that very
     *   moment, or while its refusal was being read by the rulebook), so the caller hears a late refusal (iOS `FirestoreWriteAck.run`'s `onSettledAfterTimeout`). Otherwise
     *   never called when the result is not [WriteResult.PendingSync].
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
        /**
         * Called just after the sink took the write (no suspension point between them): from here on the write is sent.
         * Not called when the sink throws (the write never reached Firestore).
         */
        onSending: (() -> Unit)? = null,
    ): WriteResult {
        val allowed = engine.syncWriteAllowed(trigger) ?: return WriteResult.RulesUnavailable
        if (!allowed) return WriteResult.NotAllowed
        if (write.isEmpty) return WriteResult.NothingToWrite

        val fields = LinkedHashMap(FirestoreValues.updateMap(write, sink.deleteField, tokens))
        serverTimeFields.forEach { fields[it] = sink.serverTimestamp }
        if (withMetadata && !addMetadata(fields, uid)) return WriteResult.RulesUnavailable
        return send(paths = listOf(path), isCreate = false, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout) { done ->
            sink.update(path, fields, done)
            onSending?.invoke()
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
     * @param onSending called just after the sink took the write (no suspension point between them): from here Firestore
     *   holds it. Not called when nothing was handed over.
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
        onSending: (() -> Unit)? = null,
    ): WriteResult = writeSet(
        path = path, fields = fields, merge = true, uid = uid, trigger = trigger, withMetadata = withMetadata,
        serverTimeFields = serverTimeFields, tokens = tokens, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout,
        onSending = onSending,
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

    /**
     * Writes a NEW document at [path] whole: a plain `set`, never a merge (RULEBOOK §2: a create always writes a new
     * document id). [path] holds the new id the caller made. Refused with [WriteResult.NotAllowed], nothing written,
     * when [createGuard] does not allow the path: every new booking and leave request, which are created only through
     * [createDocument] (manager schedule bookings too since 1.124.0, web P52)
     * ([CreateGuard.App]). [setMerge] and [setDocument] pass the same guard (a set can create a document).
     *
     * The parameters are [setMerge]'s. [onSending] is called just after the sink took the write (no suspension point
     * between them), so a caller knows from then on that the write is sent even if it is cancelled while waiting; it is
     * not called when the sink throws.
     */
    suspend fun create(
        path: String,
        fields: JsonObject,
        uid: String,
        trigger: String,
        withMetadata: Boolean,
        serverTimeFields: List<String> = emptyList(),
        tokens: Map<String, Any?> = emptyMap(),
        wait: Long? = waitMillis,
        onSettledAfterTimeout: ((Throwable?) -> Unit)? = null,
        onSending: (() -> Unit)? = null,
        /** False: a refusal comes back as it is, for a caller that looks at the server itself ([NewRecordSaver]). */
        looksBack: Boolean = true,
    ): WriteResult {
        return writeSet(
            path = path, fields = fields, merge = false, uid = uid, trigger = trigger, withMetadata = withMetadata,
            serverTimeFields = serverTimeFields, tokens = tokens, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout,
            onSending = onSending, looksBack = looksBack,
        )
    }

    /**
     * [create] for a document the security rules let somebody change later (a person): one already at [path] is left as it is,
     * whatever became of an earlier try, and is the answer; null: this one was written. One [transaction], so Firestore holds
     * nothing back to send later. The rules refuse a read of a person who is not there, which reads as nobody there.
     */
    suspend fun createUnlessThere(path: String, fields: JsonObject, uid: String, trigger: String, withMetadata: Boolean, serverTimeFields: List<String>): TransactionResult<JsonObject?> =
        transaction(uid, trigger) {
            val there = readUnless(path) { code -> code == PERMISSION_DENIED }
            if (there == null) create(path, fields, withMetadata, serverTimeFields)
            there
        }

    /**
     * Writes the NEW document a rulebook create builder gave ([CreateDocument]: `bookingCreateDocument`,
     * `subcontractorBookingCreateDocument`, `holidayRequestCreateDocument`, RULEBOOK §1 "Create documents") at [path]
     * whole: a plain `set`, never a merge. [CreateDocumentFields] turns it into Firestore values: each
     * `timestampFields` number as [WriteSink.timestamp], each `serverTimeFields` key as the server time, and
     * `writeMetadataFields(uid, 'android')` with the server `updatedAt` only when `withWriteMetadata`.
     *
     * [WriteResult.NotAllowed], nothing written: [CreateGuard.allowsCreateDocument] refuses [path] (a guard that holds a
     * collection back; the app's own holds none since 1.124.0, web P52), the trigger may not write, or the document is
     * a caller's mistake (its id is not [path]'s last part or its `id` field, a server-time field is also in `set`, a
     * dotted key). [WriteResult.RulesUnavailable], nothing written: no rulebook answer, or a Timestamp field that is neither a number nor null.
     *
     * The other parameters are [create]'s.
     */
    suspend fun createDocument(
        path: String,
        document: CreateDocument,
        uid: String,
        trigger: String,
        wait: Long? = waitMillis,
        onSettledAfterTimeout: ((Throwable?) -> Unit)? = null,
        onSending: (() -> Unit)? = null,
    ): WriteResult {
        if (!createGuard.allowsCreateDocument(path)) return WriteResult.NotAllowed
        val allowed = engine.syncWriteAllowed(trigger) ?: return WriteResult.RulesUnavailable
        if (!allowed) return WriteResult.NotAllowed
        val metadata = if (document.withWriteMetadata) engine.writeMetadataFields(uid) ?: return WriteResult.RulesUnavailable else null
        val out = when (val fields = CreateDocumentFields.toFirestore(document, sink, path, metadata)) {
            is CreateFields.Ready -> fields.fields
            CreateFields.NoAnswer -> return WriteResult.RulesUnavailable
            CreateFields.NotAllowed -> return WriteResult.NotAllowed
        }
        return send(paths = listOf(path), isCreate = true, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout) { done ->
            sink.set(path, out, false, savedOrRefused(path, out, done))
            onSending?.invoke()
        }
    }

    /**
     * True when a create builder's document may be written at [path] ([CreateGuard.allowsCreateDocument]). A caller
     * that got [WriteResult.NotAllowed] from [createDocument] asks this to tell "waits for an app update" (a guard that holds the collection back) from
     * a refused trigger or a caller's mistake.
     */
    fun createDocumentAllowed(path: String): Boolean = createGuard.allowsCreateDocument(path)

    /**
     * True when a new document may be written at [path] ([CreateGuard]). A caller that got [WriteResult.NotAllowed] or
     * [TransactionResult.NotAllowed] asks this to tell a guarded path from a trigger the rulebook refused.
     */
    fun createAllowed(path: String): Boolean = createGuard.allows(path)

    /**
     * True when an edit of [path] carrying [fields] must wait for P51 like a create ([CreateGuard.editWaitsOnP51]):
     * a date-like field as an instant in a guarded collection.
     */
    fun editWaitsOnP51(path: String, fields: JsonObject): Boolean = CreateGuard.editWaitsOnP51(createGuard, path, fields)

    /**
     * Runs [body] as one Firestore transaction: it reads, asks the rulebook, and writes only what the rulebook allows
     * ([TransactionWriter]). Nothing is half applied: every write of the body commits together or none does. The iOS
     * twin is `db.runTransaction` in `FirebaseBackend+OfflineDelete.swift` / `+OfflineReplace.swift`.
     *
     * Only a trigger the rulebook allows runs (`syncWriteAllowed`); the write metadata is asked once before
     * (`writeMetadataFields(uid, 'android')`). There is no bounded wait and no Pending sync: Firestore never holds a
     * transaction for later, so it commits or fails. Firestore may run [body] again when another device changed the
     * same documents meanwhile; the answer is the last run's.
     */
    suspend fun <T> transaction(uid: String, trigger: String, body: suspend TransactionWriter.() -> T): TransactionResult<T> {
        val allowed = engine.syncWriteAllowed(trigger) ?: return TransactionResult.RulesUnavailable
        if (!allowed) return TransactionResult.NotAllowed
        return runTransaction(uid, body)
    }

    /**
     * The one write a launch, a sign-in or Firebase's new-token callback may make: a field this device itself owns.
     * RULEBOOK §1 "Never re-save what you didn't change": launch, return to the foreground, reconnect, a background sync
     * and a listener never write records — "the only exceptions are writes of a field the device itself owns (the
     * signed-in user's `lastSeenAt`, this device's push token)". `syncWriteAllowed` refuses every launch trigger and the
     * rulebook has no export naming those fields, so this entry point keeps them as a fixed list, [DEVICE_OWNED_FIELDS]
     * (web proposal P257 asks for `deviceOwnedWriteAllowed(field)` so apps stop hard-coding §1's list).
     *
     * Runs [body] as one transaction on `users/{uid}` only, the signed-in account's own document ([DeviceOwnedWrites]):
     * it may read that document and merge-set [DEVICE_OWNED_FIELDS], nothing else; any other field ends the transaction
     * with nothing written ([TransactionResult.NotAllowed]). Every write carries `writeMetadataFields(uid, 'android')`
     * and the server `updatedAt` (RULEBOOK §1 "Writes carry metadata"). iOS twin: `FirebaseBackend.writePushTokens`
     * (`db.runTransaction`, merge-set of `pushTokens` and `pushTokenUpdatedAt`; iOS adds no metadata there).
     *
     * [uid] must be the Firebase Auth uid signed in on this phone now ([authUid]) and never an invite placeholder id
     * (`isPushTokenPlaceholderUserId`, RULEBOOK §13): otherwise [TransactionResult.NotAllowed], nothing written.
     */
    suspend fun <T> deviceOwnedTransaction(uid: String, body: suspend DeviceOwnedWrites.() -> T): TransactionResult<T> {
        when (deviceOwnedAccount(uid)) {
            null -> return TransactionResult.RulesUnavailable
            false -> return TransactionResult.NotAllowed
            true -> Unit
        }
        val path = "users/$uid"
        return runTransaction(uid) { DeviceOwnedWrites(this, path).body() }
    }

    /**
     * Makes the entries of a company's ready-made qualification library that are missing (parity A59, P751), as one transaction.
     * RULEBOOK §1 "Never re-save what you didn't change" names "seeding a starter library that is missing … creates only
     * documents that do not exist" beside the device-owned fields ([deviceOwnedTransaction]): nobody pressed anything, so
     * no trigger is asked. [writes] are `starterQualificationWrites`' answer, at most [MAX_BATCH_OPERATIONS] at a time.
     *
     * It can only create documents of `organizations/{organizationId}/qualifications` that the transaction's own read, always
     * the server's, does not find: one that is there is left as it is, whatever it holds. Any other id is a caller's mistake
     * ([TransactionResult.NotAllowed], nothing written), and so is an account that is not the one signed in ([deviceOwnedAccount]).
     */
    suspend fun createMissingQualifications(uid: String, organizationId: String, writes: List<QualificationLibraryWrite>): TransactionResult<Unit> {
        fun isId(text: String) = text.isNotBlank() && '/' !in text
        if (writes.size > MAX_BATCH_OPERATIONS || !isId(organizationId) || !writes.all { isId(it.documentId) }) return TransactionResult.NotAllowed
        when (deviceOwnedAccount(uid)) {
            null -> return TransactionResult.RulesUnavailable
            false -> return TransactionResult.NotAllowed
            true -> Unit
        }
        val folder = "organizations/$organizationId/qualifications"
        return runTransaction(uid) {
            // Every read before any write (Firestore's rule).
            val missing = writes.filter { read("$folder/${it.documentId}") == null }
            for (write in missing) {
                val (fields, tokens) = libraryEntryFields(write)
                create("$folder/${write.documentId}", fields, withMetadata = false, tokens = tokens)
            }
        }
    }

    /**
     * Removes [values] from the device-owned array [field] of `users/{uid}` (Firestore `arrayRemove`, a partial update:
     * the document must exist). For sign-out: RULEBOOK §13 "signing out removes this device's token" with
     * `pushTokensToRemoveOnSignOut`. Allowed only for [DEVICE_OWNED_FIELDS] ([WriteResult.NotAllowed] otherwise, nothing
     * written), with the write metadata and the same account checks as [deviceOwnedTransaction]. Waits for the server
     * at most [wait], then reports [WriteResult.PendingSync] but marks nothing in [pending]: the removal belongs to the
     * account signing out, and no row of the next account should show "Pending sync" for it. iOS twin:
     * `FirebaseBackend.removePushToken` (`updateData(["pushTokens": FieldValue.arrayRemove(tokens)])`, no metadata).
     */
    suspend fun deviceOwnedArrayRemove(
        uid: String,
        field: String,
        values: List<String>,
        wait: Long? = waitMillis,
    ): WriteResult {
        if (field !in DEVICE_OWNED_FIELDS) return WriteResult.NotAllowed
        when (deviceOwnedAccount(uid)) {
            null -> return WriteResult.RulesUnavailable
            false -> return WriteResult.NotAllowed
            true -> Unit
        }
        if (values.isEmpty()) return WriteResult.NothingToWrite
        val path = "users/$uid"
        val fields = LinkedHashMap<String, Any?>()
        fields[field] = sink.arrayRemove(values)
        if (!addMetadata(fields, uid)) return WriteResult.RulesUnavailable
        return send(paths = listOf(path), isCreate = false, wait = wait, onSettledAfterTimeout = null, holdOnTimeout = false) { done ->
            sink.update(path, fields, done)
        }
    }

    /**
     * Waits until every write this phone handed to Firestore for the signed-in user has reached the server, at most
     * [limitMillis]. True when they all did; false on the limit or an error (the caller goes on either way). For a push
     * token registration after an offline sign-out of the same account: its queued removal must land before the
     * registration reads the stored list, or the removal would land after it and take the token away again.
     */
    suspend fun awaitPendingWrites(limitMillis: Long): Boolean = withTimeoutOrNull(limitMillis) { pendingWritesLanded().await() } ?: false

    /**
     * Asks Firestore the question of [awaitPendingWrites] and returns at once: the answer completes with true once every
     * write handed to Firestore before this call has reached the server, with false on an error.
     */
    fun pendingWritesLanded(): Deferred<Boolean> {
        val landed = CompletableDeferred<Boolean>()
        try {
            sink.waitForPendingWrites { error -> landed.complete(error == null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            landed.complete(false)
        }
        return landed
    }

    /**
     * True when [uid] is the account signed in now ([authUid]) and not an invite placeholder
     * (`isPushTokenPlaceholderUserId`); false otherwise; null when the rulebook did not answer.
     */
    private suspend fun deviceOwnedAccount(uid: String): Boolean? {
        val id = uid.trim()
        if (id.isEmpty() || id != uid || '/' in id || id != authUid()?.trim()) return false
        val placeholder = engine.isPushTokenPlaceholderUserId(id) ?: return null
        return !placeholder
    }

    /** [transaction]'s run, once the trigger is allowed (or the write is device-owned). */
    private suspend fun <T> runTransaction(uid: String, body: suspend TransactionWriter.() -> T): TransactionResult<T> {
        val metadata = engine.writeMetadataFields(uid) ?: return TransactionResult.RulesUnavailable
        val lastRun = AtomicReference<TransactionWriter?>(null)
        val answer = AtomicReference<Any?>(null)
        val done = CompletableDeferred<Throwable?>()
        try {
            sink.runTransaction(
                { scope ->
                    val run = TransactionWriter(scope, sink, metadata, createGuard)
                    lastRun.set(run)
                    // Firestore runs this on its own worker thread and needs the answer before it commits; the engine
                    // answers on its own dispatcher, so waiting here blocks no screen.
                    answer.set(runBlocking { run.body() })
                },
                { error -> done.complete(error) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The transaction could not even start (a bad path): nothing was written.
            done.complete(e)
        }
        val error = done.await()
        lastRun.get()?.failure?.let { return it }
        when (lastRun.get()?.stopped) {
            TransactionWriter.Stop.NO_ANSWER -> return TransactionResult.RulesUnavailable
            TransactionWriter.Stop.NOT_ALLOWED -> return TransactionResult.NotAllowed
            null -> Unit
        }
        if (error == null) {
            @Suppress("UNCHECKED_CAST")
            return TransactionResult.Committed(answer.get() as T)
        }
        val code = sink.errorCode(error)
        log(refusedLine("transaction", error, code))
        val reason = engine.serverErrorReason(code)?.value
        return TransactionResult.Failed(reason ?: PLEASE_TRY_AGAIN, code).also {
            it.serverWords = error.message
            it.server = ServerReason(reason)
        }
    }

    /**
     * Writes [ops] as ONE Firestore batch: every set, update and delete is applied together or none is (iOS
     * `Firestore.batch()` … `commit`, web `writeBatch`). For several documents a rulebook answer gives together: a
     * clash approval (`clashApprovalWrites`: `acceptedBookingClashes` and `warningResolutions`), an un-approve
     * (`clashDocumentsToRemove`: several deletes), a dismissal of a clash cluster, the catalogue's spreadsheet writes.
     *
     * The same discipline as the single writes: only a trigger the rulebook allows (`syncWriteAllowed`); each set and
     * update as its single form builds it ([BatchWrite]); the write metadata asked once (`writeMetadataFields(uid,
     * 'android')`) for the operations that carry it; a set passes the [CreateGuard] and never carries a dotted key. An
     * empty update is left out; with nothing left, [WriteResult.NothingToWrite]. More than [MAX_BATCH_OPERATIONS]
     * operations (Firestore's own limit) is a caller's mistake: [WriteResult.NotAllowed], nothing written (the caller
     * splits them, as the rulebook's batched answers do).
     *
     * It waits for the server as [update] does: when [wait] runs out, every document of the batch shows Pending sync
     * ([PendingWrites]) until Firestore sends it, and [onSettledAfterTimeout] hears the late outcome. A refusal is read by
     * the rulebook (`editOfMissingDocumentIsRefused`): a batch with an update reads "deleted on another device" as
     * [update] does; a batch of sets and deletes only is read as a create. A batch of new documents only
     * ([BatchWrite.CreateDocument]) that is refused is looked for on the server first, as [createDocument]'s one is.
     *
     * A delete of a booking ([DELETED_WITH_TOMBSTONE]) is refused ([WriteResult.NotAllowed], nothing written): those go
     * through the booking editor with their tombstone.
     */
    suspend fun batch(
        ops: List<BatchWrite>,
        uid: String,
        trigger: String,
        wait: Long? = waitMillis,
        onSettledAfterTimeout: ((Throwable?) -> Unit)? = null,
    ): WriteResult {
        if (ops.size > MAX_BATCH_OPERATIONS) return WriteResult.NotAllowed
        for (op in ops) {
            // A booking is deleted with its tombstone (RULEBOOK §2, [us.projectplanner.android.data.BookingEditor.delete]),
            // never as a bare delete in a batch, which would let another phone's queue bring it back.
            if (op is BatchWrite.DeleteDocument && CreateGuard.organizationCollection(op.path) in DELETED_WITH_TOMBSTONE) return WriteResult.NotAllowed
            if (op is BatchWrite.CreateDocument && !createGuard.allowsCreateDocument(op.path)) return WriteResult.NotAllowed
            if (op !is BatchWrite.SetDocument) continue
            if (!createGuard.allows(op.path)) return WriteResult.NotAllowed
            // RULEBOOK §1: a dotted key is only used with a partial update, never with a set. A programming mistake.
            if ((op.fields.keys + op.serverTimeFields).any { '.' in it }) return WriteResult.NotAllowed
        }
        val allowed = engine.syncWriteAllowed(trigger) ?: return WriteResult.RulesUnavailable
        if (!allowed) return WriteResult.NotAllowed
        val kept = ops.filter { op ->
            when (op) {
                is BatchWrite.SetDocument -> op.fields.isNotEmpty() || op.serverTimeFields.isNotEmpty()
                is BatchWrite.UpdateDocument -> !op.write.isEmpty
                is BatchWrite.DeleteDocument -> true
                is BatchWrite.CreateDocument -> true
            }
        }
        if (kept.isEmpty()) return WriteResult.NothingToWrite

        val needsMetadata = kept.any {
            (it as? BatchWrite.SetDocument)?.withMetadata == true || (it as? BatchWrite.UpdateDocument)?.withMetadata == true ||
                (it as? BatchWrite.CreateDocument)?.document?.withWriteMetadata == true
        }
        val metadata = if (needsMetadata) engine.writeMetadataFields(uid) ?: return WriteResult.RulesUnavailable else null
        fun stamp(out: MutableMap<String, Any?>, withMetadata: Boolean) {
            if (!withMetadata || metadata == null) return
            metadata.forEach { (k, v) -> out[k] = FirestoreValues.convert(v) }
            out["updatedAt"] = sink.serverTimestamp
        }
        val sinkOps = kept.map { op ->
            when (op) {
                is BatchWrite.SetDocument -> {
                    val out = LinkedHashMap<String, Any?>()
                    op.fields.forEach { (key, value) -> out[key] = FirestoreValues.convert(value, op.tokens) }
                    op.serverTimeFields.forEach { out[it] = sink.serverTimestamp }
                    stamp(out, op.withMetadata)
                    SinkOp.SetDoc(op.path, out, op.merge)
                }
                is BatchWrite.UpdateDocument -> {
                    val out = LinkedHashMap(FirestoreValues.updateMap(op.write, sink.deleteField, op.tokens))
                    op.serverTimeFields.forEach { out[it] = sink.serverTimestamp }
                    stamp(out, op.withMetadata)
                    SinkOp.UpdateDoc(op.path, out)
                }
                is BatchWrite.DeleteDocument -> SinkOp.DeleteDoc(op.path)
                is BatchWrite.CreateDocument -> when (val fields = CreateDocumentFields.toFirestore(op.document, sink, op.path, metadata)) {
                    is CreateFields.Ready -> SinkOp.SetDoc(op.path, fields.fields, merge = false)
                    CreateFields.NoAnswer -> return WriteResult.RulesUnavailable
                    CreateFields.NotAllowed -> return WriteResult.NotAllowed
                }
            }
        }
        val isCreate = kept.none { it is BatchWrite.UpdateDocument }
        return send(paths = sinkOps.map { it.path }.distinct(), isCreate = isCreate, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout) { done ->
            // New records only: a refusal is looked into, as for one ([savedOrRefused]). They are saved together, so the
            // first answers for all of them.
            val first = sinkOps.first()
            val newRecords = kept.all { it is BatchWrite.CreateDocument } && first is SinkOp.SetDoc
            sink.commitBatch(sinkOps, if (newRecords) savedOrRefused(first.path, first.fields, done) else done)
        }
    }

    /**
     * Writes many operations (more than one batch holds, for example the catalogue's spreadsheet) as consecutive
     * [batch]es: at most [MAX_BATCH_OPERATIONS] operations and about [MAX_BATCH_BYTES] of field data per chunk (Firestore
     * refuses a request over 10 MiB; the size is estimated from each operation's path and fields as text, so a chunk
     * stays well under it). Every chunk passes [batch]'s own checks.
     *
     * Semantics: **each chunk is atomic, the run is not.** Chunks are sent in order, each after the previous one was
     * confirmed or held as Pending sync; the run stops at the first chunk that is not ([ChunkedWriteResult.stoppedWith]),
     * and [ChunkedWriteResult.written] counts the operations of the chunks before it, which stay written. A caller that
     * needs all-or-nothing over more than one batch must not use this. An operation larger than [MAX_BATCH_BYTES] on its
     * own is sent alone (Firestore then judges it).
     *
     * [onProgress] hears [ChunkedWriteResult.written] after each chunk that went (iOS `writeMaterialCatalogue`'s
     * `onProgress` after each `batch.commit()`), so a screen can show "N of M".
     *
     * With [stopOnPendingSync], a chunk the server did not confirm within [wait] stops the run there, as iOS awaits each
     * `batch.commit()` before the next: [ChunkedWriteResult.stoppedWith] is [WriteResult.PendingSync], the later chunks
     * are never sent, and [ChunkedWriteResult.written] counts only the confirmed chunks (the held one is still sent by
     * Firestore and shows Pending sync). For a run whose later chunks must not go before the earlier ones are confirmed,
     * such as deletes after the writes that replace them.
     */
    suspend fun batchInChunks(
        ops: List<BatchWrite>,
        uid: String,
        trigger: String,
        wait: Long? = waitMillis,
        stopOnPendingSync: Boolean = false,
        onProgress: ((Int) -> Unit)? = null,
    ): ChunkedWriteResult {
        var written = 0
        var pending = false
        for (chunk in chunks(ops)) {
            when (val result = batch(chunk, uid, trigger, wait)) {
                WriteResult.Saved, WriteResult.NothingToWrite -> written += chunk.size
                WriteResult.PendingSync -> {
                    if (stopOnPendingSync) return ChunkedWriteResult(written, ops.size, pendingSync = true, stoppedWith = WriteResult.PendingSync)
                    written += chunk.size
                    pending = true
                }
                else -> return ChunkedWriteResult(written, ops.size, pending, result)
            }
            onProgress?.invoke(written)
        }
        return ChunkedWriteResult(written, ops.size, pending, null)
    }

    private fun chunks(ops: List<BatchWrite>): List<List<BatchWrite>> {
        val out = mutableListOf<List<BatchWrite>>()
        var current = mutableListOf<BatchWrite>()
        var bytes = 0L
        for (op in ops) {
            val size = estimatedBytes(op)
            if (current.isNotEmpty() && (current.size == MAX_BATCH_OPERATIONS || bytes + size > MAX_BATCH_BYTES)) {
                out += current
                current = mutableListOf()
                bytes = 0
            }
            current += op
            bytes += size
        }
        if (current.isNotEmpty()) out += current
        return out
    }

    private fun estimatedBytes(op: BatchWrite): Long = when (op) {
        is BatchWrite.SetDocument -> op.path.length + op.fields.toString().length + 64L * (op.serverTimeFields.size + 3)
        is BatchWrite.UpdateDocument -> op.path.length + op.write.toString().length + 64L * (op.serverTimeFields.size + 3)
        is BatchWrite.DeleteDocument -> op.path.length.toLong()
        is BatchWrite.CreateDocument -> op.path.length + op.document.set.toString().length + 64L * (op.document.serverTimeFields.size + 3)
    } * 2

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
        /** Called just after the sink took the write (no suspension point between them); not when the sink throws. */
        onSending: (() -> Unit)? = null,
        /** The document is new ([create]): a refusal is looked into ([savedOrRefused]). */
        looksBack: Boolean = false,
    ): WriteResult {
        // A set may create the document (a merge too, when it is missing): the create guard covers every set, so no
        // new booking or leave request reaches Firestore through setMerge / setDocument either (known issue #49).
        if (!createGuard.allows(path)) return WriteResult.NotAllowed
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
        return send(paths = listOf(path), isCreate = true, wait = wait, onSettledAfterTimeout = onSettledAfterTimeout) { done ->
            sink.set(path, out, merge, if (looksBack) savedOrRefused(path, out, done) else done)
            onSending?.invoke()
        }
    }

    /**
     * What the answer to a NEW document's write tells [done]. Firestore sends a write again when its answer was lost, and
     * where the security rules let a document be added but never changed the second one is refused although the first was
     * saved. So after a refusal the server is read, and `newRecordSaveOutcome` says whether what was [sent] is there.
     * Anything else stays the refusal it was, in the caller's own words: the rulebook has words for a save that is not
     * known only for a leave adjustment and the saved reports, which are saved with [NewRecordSaver].
     */
    private fun savedOrRefused(path: String, sent: Map<String, Any?>, done: (Throwable?) -> Unit): (Throwable?) -> Unit = { error ->
        if (error == null || sink.errorCode(error) != PERMISSION_DENIED) done(error)
        else sink.serverCopy(path) { copy ->
            looks.launch {
                val outcome = try {
                    engine.newRecordSaveOutcome(plain(sent), copy)
                } catch (e: Exception) {
                    null
                }
                done(if (outcome == NewRecordOutcome.SAVED) null else error)
            }
        }
    }

    /** What the SERVER has at [path] now ([WriteSink.serverCopy]). */
    suspend fun serverCopy(path: String, by: LookBy? = null): ServerCopy {
        val answer = CompletableDeferred<ServerCopy>()
        sink.serverCopy(path, by) { answer.complete(it) }
        return answer.await()
    }

    /** The texts, numbers and yes/nos of [sent] for the rulebook, which compares no others (a time is the server's own). */
    private fun plain(sent: Map<String, Any?>): JsonObject = JsonObject(
        sent.mapNotNull { (key, value) ->
            when (value) {
                is String -> key to JsonPrimitive(value)
                is Number -> key to JsonPrimitive(value)
                is Boolean -> key to JsonPrimitive(value)
                else -> null
            }
        }.toMap(),
    )

    /** `writeMetadataFields(uid, 'android')` and the server `updatedAt` into [fields]; false without an answer. */
    private suspend fun addMetadata(fields: MutableMap<String, Any?>, uid: String): Boolean {
        val metadata = engine.writeMetadataFields(uid) ?: return false
        metadata.forEach { (k, v) -> fields[k] = FirestoreValues.convert(v) }
        fields["updatedAt"] = sink.serverTimestamp
        return true
    }

    /** Hands the write to the sink through [start], then waits as [update] describes. */
    private suspend fun send(
        paths: List<String>,
        isCreate: Boolean,
        wait: Long?,
        onSettledAfterTimeout: ((Throwable?) -> Unit)?,
        /** False: a write that runs out of time is left to Firestore without a Pending sync mark ([deviceOwnedArrayRemove]). */
        holdOnTimeout: Boolean = true,
        start: ((Throwable?) -> Unit) -> Unit,
    ): WriteResult {
        val done = CompletableDeferred<Throwable?>()
        start { error -> done.complete(error) }

        val settled = try {
            // `wait = null` asks for the server's own answer, but never waits for ever (known issue #128).
            withTimeoutOrNull(wait ?: serverAnswerMillis) { Settled(done.await()) }
                // The answer may have come at the very moment the wait ran out: it is the answer, not a time-out.
                ?: if (done.isCompleted) Settled(answerOf(done)) else null
        } catch (e: CancellationException) {
            // The caller went away while waiting. Firestore still sends the write, so it still shows Pending sync. If
            // the server answered at that very moment, the caller's late-answer hook still hears it (known issue #128).
            if (done.isCompleted) onSettledAfterTimeout?.invoke(answerOf(done))
            else if (holdOnTimeout) hold(paths, done, onSettledAfterTimeout)
            throw e
        }
        if (settled == null) {
            if (holdOnTimeout) hold(paths, done, onSettledAfterTimeout)
            return WriteResult.PendingSync
        }
        val error = settled.error ?: return WriteResult.Saved
        return try {
            refusal(error, isCreate)
        } catch (e: CancellationException) {
            // Cancelled while the rulebook reads the server's answer: the caller's late-answer hook still hears it, so a
            // follower never waits for ever (known issue #128).
            onSettledAfterTimeout?.invoke(error)
            throw e
        }
    }

    /**
     * Firestore holds the write (every document of a batch). Mark them now, so their rows show Pending sync at once;
     * when it finishes, whatever its outcome, the caller hears it and the marks are cleared.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun hold(paths: List<String>, done: CompletableDeferred<Throwable?>, onSettled: ((Throwable?) -> Unit)?) {
        paths.forEach(pending::mark)
        done.invokeOnCompletion {
            onSettled?.invoke(done.getCompleted())
            paths.forEach(pending::settle)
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
        log(refusedLine("write", error, code))
        val gone = engine.editOfMissingDocumentIsRefused(isCreate = isCreate, code = code)
            ?: return WriteResult.RulesUnavailable
        if (gone) {
            val message = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return WriteResult.RulesUnavailable
            return WriteResult.Refused(message)
        }
        val reason = engine.serverErrorReason(code)?.value
        return WriteResult.Failed(reason ?: PLEASE_TRY_AGAIN, code).also {
            it.serverWords = error.message
            it.server = ServerReason(reason)
        }
    }

    private class Settled(val error: Throwable?)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun answerOf(done: CompletableDeferred<Throwable?>): Throwable? = done.getCompleted()

    companion object {
        /** iOS `FirestoreWriteAck.defaultTimeoutSeconds` (15 s). A Swift constant, not a rulebook one (proposal P37). */
        const val DEFAULT_WAIT_MILLIS = 15_000L

        private const val PERMISSION_DENIED = "permission-denied"

        /**
         * The longest a save that asks for the server's own answer (`wait = null`) waits before it is shown as waiting
         * for the server (known issue #128): 15 s, the iPhone's general write wait (iOS
         * `FirestoreWriteAck.defaultTimeoutSeconds`, `Core/FirestoreWriteAck.swift:23`; owner answer 14 Dec, known issue
         * #137: "copy the iPhone"), as web's owner decision 17 Nov.
         *
         * The iPhone waits 20 s only for qualification writes (`OperativeQualificationsEditorView.writeWaitSeconds`,
         * `Views/OperativeQualificationsEditorView.swift:60`, :742–748; web decision 23 Nov) and the sub contractor
         * document link (`FirebaseBackend.subcontractorDocumentLinkConfirmSeconds`,
         * `Core/FirebaseBackend+SubcontractorDocuments.swift:177`). Neither uses this constant on Android: My
         * Qualifications is read only (no qualification write yet), and the link is a [transaction], which has no
         * bounded wait (known issue #128, follow-up). Each gets its own 20 s, citing iOS, when it is bounded.
         * Not in the rulebook yet: proposal P173 moves it into `WRITE_TIMING` (P37); Android then reads it from there.
         */
        const val SERVER_ANSWER_LIMIT_MILLIS = 15_000L

        /** Firestore's limit on the writes of one batch (`WriteBatch`: 500). Not a business rule. */
        const val MAX_BATCH_OPERATIONS = 500

        /**
         * The estimated field data one chunk of [batchInChunks] may carry: well under Firestore's 10 MiB request limit,
         * leaving room for the request's own overhead. Not a business rule.
         */
        const val MAX_BATCH_BYTES = 8L * 1024 * 1024

        /**
         * Collections whose documents are deleted only with their tombstone (RULEBOOK §2, the booking editor): a bare
         * delete of one in [batch] is refused. The rulebook's `TOMBSTONED_BOOKING_COLLECTIONS`, which does not list
         * `holidayBookings`: leave is removed with a bare delete on every app (iOS `deleteHolidayBooking`, web
         * `deleteBooking`; 1.133.0 P300 queues a self-booker's removal offline as `annual_leave.remove_own`).
         * `FirestoreWriterBatchTest.aLeaveRecordIsABareDelete` pins the list to the rulebook 1.133.0 one.
         */
        val DELETED_WITH_TOMBSTONE: Set<String> = setOf("bookings", "managerSiteBookings", "subcontractorBookings")

        /**
         * The fields [deviceOwnedTransaction] and [deviceOwnedArrayRemove] may write on `users/{uid}`: this device's push
         * token list and its time (RULEBOOK §1's "this device's push token", §13 "Push tokens (P41)": "Written with
         * `pushTokenUpdatedAt` only when the list changes"), and §1's other device-owned field, the signed-in user's
         * `lastSeenAt` ([us.projectplanner.android.data.LastSeenHeartbeat]). Not a business rule of Android's own: a copy
         * of §1's exception list until the rulebook exports it (web proposal P257).
         */
        val DEVICE_OWNED_FIELDS: Set<String> = setOf("pushTokens", "pushTokenUpdatedAt", "lastSeenAt")
    }
}

/**
 * What a [FirestoreWriter.deviceOwnedTransaction] body may do: read the signed-in account's own users document and
 * merge-set [FirestoreWriter.DEVICE_OWNED_FIELDS] on it. Nothing else can be reached from here.
 */
class DeviceOwnedWrites internal constructor(private val tx: TransactionWriter, val path: String) {
    /** The account's users document as rulebook JSON, or null when it is missing. */
    fun read(): JsonObject? = tx.read(path)

    /**
     * Merge-sets [fields] (rulebook JSON) and [timestampFields] (each written as the SDK Timestamp of its epoch
     * milliseconds) on [path], with the write metadata and the server `updatedAt`. A field outside
     * [FirestoreWriter.DEVICE_OWNED_FIELDS] ends the transaction with nothing written.
     */
    fun setMerge(fields: JsonObject, timestampFields: Map<String, Long> = emptyMap()) {
        if ((fields.keys + timestampFields.keys).any { it !in FirestoreWriter.DEVICE_OWNED_FIELDS }) tx.notAllowed()
        // Each timestamp goes in as a placeholder text the writer's token map turns into the SDK Timestamp.
        val tokens = timestampFields.entries.associate { (key, ms) -> TIMESTAMP_TOKEN + key to tx.timestampOf(ms) }
        val all = JsonObject(fields + timestampFields.keys.associateWith { JsonPrimitive(TIMESTAMP_TOKEN + it) })
        tx.setMerge(path, all, withMetadata = true, tokens = tokens)
    }

    /** The rulebook did not answer: the transaction ends and nothing is written ([TransactionResult.RulesUnavailable]). */
    fun noAnswer(): Nothing = tx.noAnswer()

    private companion object {
        const val TIMESTAMP_TOKEN = "\u0000deviceOwnedTimestamp:"
    }
}

/** What one [FirestoreWriter.transaction] came to. */
sealed interface TransactionResult<out T> {
    /** It committed (or the body chose to write nothing); [value] is the body's answer. */
    data class Committed<T>(val value: T) : TransactionResult<T>

    /** The rulebook did not answer, before or inside the body: nothing was written. */
    data object RulesUnavailable : TransactionResult<Nothing>

    /** The trigger may not write, or a write was refused before it was made (see [TransactionWriter.create]). */
    data object NotAllowed : TransactionResult<Nothing>

    /**
     * The server refused it or it could not run; [message] is why in the rulebook's words (`serverErrorReason`), else "Please
     * try again."; [code] is the Firestore error code text, for the rulebook.
     */
    data class Failed(override val message: String, val code: String?) : TransactionResult<Nothing>, FailedWrite {
        /** As [WriteResult.Failed.serverWords]: never shown. */
        var serverWords: String? = null
            internal set
        override var server: ServerReason? = null
            internal set
    }
}

/**
 * The reads and writes one transaction body may make, with the writer's discipline: every read before any write
 * (Firestore's rule), a create is a whole new document checked by the [CreateGuard], and a dotted key is never set.
 */
class TransactionWriter internal constructor(
    private val scope: TransactionScope,
    private val sink: WriteSink,
    private val metadata: JsonObject,
    private val guard: CreateGuard,
) {
    internal enum class Stop { NO_ANSWER, NOT_ALLOWED }

    /** Why this run ended before it wrote, if it did. */
    @Volatile internal var stopped: Stop? = null
        private set

    /** What a run ended itself with ([fail]). */
    @Volatile internal var failure: TransactionResult.Failed? = null
        private set

    /** The document at [path] as rulebook JSON, or null when it is missing. */
    fun read(path: String): JsonObject? = scope.read(path)

    /**
     * [read] of a document the security rules may refuse this person by now (it is gone, or no longer theirs): null as well when [refused]
     * says so of the read's error code. Any other failure ends the transaction as in [read].
     */
    suspend fun readUnless(path: String, refused: suspend (String) -> Boolean): JsonObject? = try {
        scope.read(path)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (refused(sink.errorCode(e) ?: throw e)) null else throw e
    }

    /** [WriteSink.timestamp] to the nanosecond: a stored instant written back exactly as it was read ([StoredRows]). */
    fun timestamp(seconds: Long, nanoseconds: Int): Any = sink.timestamp(seconds, nanoseconds)

    /** The server's time as a value inside a written map (a token's, as [timestamp]); a top-level field is a `serverTimeFields` one. */
    internal val serverTime: Any get() = sink.serverTimestamp

    /** [WriteSink.timestamp] of epoch milliseconds ([DeviceOwnedWrites.setMerge]). */
    internal fun timestampOf(epochMs: Long): Any = sink.timestamp(epochMs)

    /** A library entry's `set` and the tokens that turn each of its `timestampFields` into the SDK Timestamp of its milliseconds. */
    internal fun libraryEntryFields(write: QualificationLibraryWrite): Pair<JsonObject, Map<String, Any?>> {
        val tokens = write.timestampFields.associate { field ->
            "$LIBRARY_TOKEN$field" to timestampOf((write.set[field] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: noAnswer())
        }
        return JsonObject(write.set + write.timestampFields.associateWith { JsonPrimitive("$LIBRARY_TOKEN$it") }) to tokens
    }

    /**
     * A new document at [path], written whole (never a merge). With [withMetadata], `writeMetadataFields(uid,
     * 'android')` and the server `updatedAt` are added; without, only [fields] and [serverTimeFields] are written (a
     * booking's tombstone: RULEBOOK §2 "A tombstone carries only … no write metadata", with its server `deletedAt`).
     * A path the [CreateGuard] refuses, or a dotted key, ends the transaction with nothing written.
     */
    fun create(
        path: String,
        fields: JsonObject,
        withMetadata: Boolean,
        serverTimeFields: List<String> = emptyList(),
        tokens: Map<String, Any?> = emptyMap(),
    ) {
        if (!guard.allows(path) || (fields.keys + serverTimeFields).any { '.' in it }) stop(Stop.NOT_ALLOWED)
        val out = LinkedHashMap<String, Any?>()
        fields.forEach { (key, value) -> out[key] = FirestoreValues.convert(value, tokens) }
        serverTimeFields.forEach { out[it] = sink.serverTimestamp }
        if (withMetadata) {
            metadata.forEach { (key, value) -> out[key] = FirestoreValues.convert(value) }
            out["updatedAt"] = sink.serverTimestamp
        }
        scope.set(path, out)
    }

    /**
     * A new document from a rulebook create builder at [path], written whole (never a merge), as
     * [FirestoreWriter.createDocument] writes it ([CreateDocumentFields]: Timestamps, server times, metadata only when
     * `withWriteMetadata`). A path [CreateGuard.allowsCreateDocument] refuses, or a caller's mistake (id mismatch, a
     * server-time field also set, a dotted key), ends the transaction with nothing written; an unusable Timestamp field
     * ends it as no rulebook answer.
     */
    fun createDocument(path: String, document: CreateDocument) {
        if (!guard.allowsCreateDocument(path)) stop(Stop.NOT_ALLOWED)
        when (val fields = CreateDocumentFields.toFirestore(document, sink, path, metadata)) {
            is CreateFields.Ready -> scope.set(path, fields.fields)
            CreateFields.NoAnswer -> stop(Stop.NO_ANSWER)
            CreateFields.NotAllowed -> stop(Stop.NOT_ALLOWED)
        }
    }

    /**
     * A new document at [path] made of what another one has [stored] (a deleted booking made again, a timesheet's next
     * revision): each Timestamp is written as the Timestamp it was ([StoredRows]), so it needs no create builder to name them. [serverTimeFields],
     * `writeMetadataFields(uid, 'android')` and the server `updatedAt` are added. The [CreateGuard]'s collections as
     * [createDocument].
     */
    internal fun createAgain(path: String, stored: JsonObject, serverTimeFields: List<String>) {
        if (!guard.allowsCreateDocument(path) || (stored.keys + serverTimeFields).any { '.' in it }) stop(Stop.NOT_ALLOWED)
        val (fields, tokens) = StoredRows.tokenized(stored) { seconds, nanos -> timestamp(seconds, nanos) }
        val out = LinkedHashMap<String, Any?>()
        (fields as JsonObject).forEach { (key, value) -> out[key] = FirestoreValues.convert(value, tokens) }
        serverTimeFields.forEach { out[it] = sink.serverTimestamp }
        metadata.forEach { (key, value) -> out[key] = FirestoreValues.convert(value) }
        out["updatedAt"] = sink.serverTimestamp
        scope.set(path, out)
    }

    /**
     * A whole-document `set` at [path] that may replace a stored document (iOS `transaction.setData`): an overtime review
     * `overtimeReviews/{userId}_{bookingId}` written again by a later Return. The same fields, metadata and guard as
     * [create].
     */
    fun set(
        path: String,
        fields: JsonObject,
        withMetadata: Boolean,
        serverTimeFields: List<String> = emptyList(),
    ) = create(path, fields, withMetadata, serverTimeFields)

    /**
     * A partial update of the existing document at [path] with [write] (a rulebook builder's fields; dotted keys are field
     * paths, `remove` paths are deleted). [serverTimeFields] are written as the server time, as [FirestoreWriter.update]
     * does. With [withMetadata], `writeMetadataFields(uid, 'android')` and the server `updatedAt` are added. An empty
     * [write] with no [serverTimeFields] writes nothing. iOS: `transaction.updateData(WriteMetadata.stamped(fields, …))`
     * in `FirebaseBackend.runPayrollPolicyTransaction`.
     */
    fun update(
        path: String,
        write: RulebookWrite,
        withMetadata: Boolean,
        tokens: Map<String, Any?> = emptyMap(),
        serverTimeFields: List<String> = emptyList(),
    ) {
        if (write.isEmpty && serverTimeFields.isEmpty()) return
        val out = LinkedHashMap(FirestoreValues.updateMap(write, sink.deleteField, tokens))
        serverTimeFields.forEach { out[it] = sink.serverTimestamp }
        if (withMetadata) {
            metadata.forEach { (key, value) -> out[key] = FirestoreValues.convert(value) }
            out["updatedAt"] = sink.serverTimestamp
        }
        scope.update(path, out)
    }

    /**
     * A merge-`set` of [fields] at [path] ([TransactionScope.setMerge]): a rulebook payload of nested maps (for example
     * `orgComplianceMergePayload`'s `{ documents: { section: list } }`), so it works whether or not the document exists
     * yet. [serverTimeFields] are written as the server time; with [withMetadata], `writeMetadataFields(uid, 'android')`
     * and the server `updatedAt` are added. A dotted key ends the transaction with nothing written (a dotted key in a
     * merge is a literal field name, RULEBOOK §1). An empty [fields] with no [serverTimeFields] writes nothing.
     */
    fun setMerge(
        path: String,
        fields: JsonObject,
        withMetadata: Boolean,
        serverTimeFields: List<String> = emptyList(),
        tokens: Map<String, Any?> = emptyMap(),
    ) {
        // A merge creates the document when it is missing, so it passes the create guard as every set does.
        if (!guard.allows(path) || (fields.keys + serverTimeFields).any { '.' in it }) stop(Stop.NOT_ALLOWED)
        if (fields.isEmpty() && serverTimeFields.isEmpty()) return
        val out = LinkedHashMap<String, Any?>()
        fields.forEach { (key, value) -> out[key] = FirestoreValues.convert(value, tokens) }
        serverTimeFields.forEach { out[it] = sink.serverTimestamp }
        if (withMetadata) {
            metadata.forEach { (key, value) -> out[key] = FirestoreValues.convert(value) }
            out["updatedAt"] = sink.serverTimestamp
        }
        scope.setMerge(path, out)
    }

    fun delete(path: String) = scope.delete(path)

    /** The rulebook did not answer: the transaction ends and nothing is written. */
    fun noAnswer(): Nothing = stop(Stop.NO_ANSWER)

    /** A write the body may not make (a create the [CreateGuard] holds back): the transaction ends, nothing written. */
    fun notAllowed(): Nothing = stop(Stop.NOT_ALLOWED)

    /**
     * Something the body needs could not be read outside the transaction (a list): it ends as [TransactionResult.Failed], with
     * nothing written. Ending it matters: a body that only returns is still committed, and Firestore can then run it again,
     * waiting for the same read each time. It never runs one again that ended this way.
     */
    fun fail(message: String, code: String?): Nothing {
        failure = TransactionResult.Failed(message, code)
        throw StoppedTransaction(message)
    }

    private fun stop(reason: Stop): Nothing {
        stopped = reason
        throw StoppedTransaction(reason.name)
    }

    private class StoppedTransaction(reason: String) : RuntimeException(reason)

    private companion object {
        const val LIBRARY_TOKEN = "\u0000libraryTimestamp:"
    }
}
