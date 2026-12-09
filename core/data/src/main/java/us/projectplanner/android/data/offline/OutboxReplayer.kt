package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.replayRefusedIsFinal

/** A queued change the server refused for good. Shown once to the person (slice 4: sync list and Not synced). */
data class RefusedReplay(val entry: OutboxEntry, val message: String?, val atMs: Long)

/** What one pass did. [waiting] counts entries left for another account or stopped at the try limit. */
data class ReplayReport(val synced: Int, val failed: Int, val refused: Int, val waiting: Int = 0)

/**
 * Sends the queue when the connection returns (parity A81). The twin of iOS `OfflineSyncCoordinator.processOutbox`:
 *
 * - nobody signed in: nothing is sent;
 * - an entry queued by another account is never written as this one, and never shown to this one: it stays queued
 *   for its own account (iOS `mayReplay`; what to do with it is proposal P38);
 * - an entry that failed [MAX_ATTEMPTS] times waits for Retry or Discard in the sync list;
 * - each entry is claimed while it is sent, and the entry sent is the queue's current one, so a change that joined
 *   it before the claim is sent with it and nothing joins it after;
 * - a write Firestore now holds (Pending sync) leaves the queue: Firestore sends it, never a second copy. If the
 *   server later fails it, the rulebook reads that refusal as it reads an immediate one;
 * - a refusal is final only when the rulebook says so (`replayRefusedIsFinal`, `EDIT_OF_MISSING_DOCUMENT_MESSAGE`
 *   through [FirestoreWriter]); anything else stays queued and is tried again;
 * - with no rulebook answer the pass stops and nothing counts as an attempt;
 * - an unexpected error on one entry counts as a failed try for that entry; it never stops the app.
 *
 * @param lateScope where a late outcome of a write Firestore held is read (it outlives the pass).
 */
class OutboxReplayer(
    private val store: OutboxStore,
    private val writer: FirestoreWriter,
    private val engine: RulebookEngine,
    private val lateScope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val pass = Mutex()
    @Volatile private var again = false
    @Volatile private var latestUid = ""
    private val refusedState = MutableStateFlow<List<RefusedReplay>>(emptyList())

    private val syncingState = MutableStateFlow(false)

    /** True while a pass is sending queued changes (iOS `isSyncing`: the banner's "Syncing…" row). */
    val syncing: StateFlow<Boolean> = syncingState.asStateFlow()

    /** Refused changes not yet shown to the person. */
    val refused: StateFlow<List<RefusedReplay>> = refusedState.asStateFlow()

    /** The person has seen these. */
    fun acknowledge(entryIds: Set<String>) = refusedState.update { list -> list.filterNot { it.entry.id in entryIds } }

    /**
     * The account now signed in (null when nobody is). A running pass checks it before each entry, so after a
     * sign-out nothing more is sent for the old account.
     */
    fun signedIn(userId: String?) {
        latestUid = userId?.trim().orEmpty()
    }

    /**
     * Sign-out, whatever caused it: nothing queued or refused here is kept for the next account (iOS
     * `clearDeviceQueuesOnSignOut`, which runs on every sign-out). A write still on its way for the old account is
     * not reported or put back later ([lateFailure] checks the account).
     */
    suspend fun forgetAccount() {
        latestUid = ""
        refusedState.update { emptyList() }
        store.clearAll()
    }

    /** Discard from the sync list: the entry leaves the queue unsent, as a refused replay does (§2). */
    suspend fun discard(entryId: String) = store.remove(entryId)

    /** Retry from the sync list. */
    suspend fun retry(entryId: String) = store.resetAttempts(entryId)

    /**
     * One pass over the queue for [signedInUserId]. If a pass is already running, it runs once more when it ends, for
     * the newest account given (so a change queued meanwhile is not left waiting), and this call returns at once with
     * nothing done.
     */
    suspend fun replay(signedInUserId: String?): ReplayReport {
        // The newest call's account is the one a rerun uses: a pass never sends for someone who has signed out.
        latestUid = signedInUserId?.trim().orEmpty()
        var total = ReplayReport(0, 0, 0)
        again = true
        // Checked again after unlocking: a call that came in just as the last pass ended is not lost.
        while (again) {
            if (!pass.tryLock()) return total
            try {
                while (again) {
                    again = false
                    val r = run(latestUid)
                    total = ReplayReport(total.synced + r.synced, total.failed + r.failed, total.refused + r.refused, r.waiting)
                }
            } finally {
                pass.unlock()
            }
        }
        syncingState.value = false
        return total
    }

    private suspend fun run(uid: String): ReplayReport {
        var synced = 0
        var failed = 0
        var refused = 0
        var waiting = 0
        if (uid.isEmpty()) return ReplayReport(0, 0, 0)
        store.load()
        for (id in store.entries.value.map { it.id }) {
            val entry = store.claim(id) ?: continue
            try {
                // latestUid, not uid: someone who signs out mid-pass has nothing more sent.
                if (entry.userId.trim() != uid || uid != latestUid || entry.attemptCount >= MAX_ATTEMPTS) {
                    waiting++
                    continue
                }
                // "Syncing…" only while something is really being sent.
                syncingState.value = true
                val outcome = try {
                    send(entry)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Outcome.Retry(COULD_NOT_SEND, countsAsAttempt = true)
                }
                when (outcome) {
                    Outcome.Sent -> { store.remove(entry.id); synced++ }
                    is Outcome.Refused -> { store.remove(entry.id); refuse(entry, outcome.message); refused++ }
                    is Outcome.Retry -> { store.markFailed(entry.id, outcome.message, outcome.countsAsAttempt); failed++ }
                    Outcome.NoRules -> return ReplayReport(synced, failed, refused, waiting)
                }
            } finally {
                store.release(entry.id)
            }
        }
        return ReplayReport(synced, failed, refused, waiting)
    }

    private sealed interface Outcome {
        data object Sent : Outcome
        data class Refused(val message: String?) : Outcome
        data class Retry(val message: String, val countsAsAttempt: Boolean) : Outcome
        data object NoRules : Outcome
    }

    private suspend fun send(entry: OutboxEntry): Outcome = when (entry.operation) {
        OutboxOperation.PARTIAL_UPDATE -> {
            val payload = runCatching { json.decodeFromJsonElement<PartialUpdatePayload>(entry.payload) }.getOrNull()
            if (payload == null) Outcome.Retry(UNREADABLE, countsAsAttempt = true) else sendPartial(entry, payload)
        }
        // Written by a newer build: kept for it, never guessed at.
        else -> Outcome.Retry(UNKNOWN_OPERATION, countsAsAttempt = false)
    }

    private suspend fun sendPartial(entry: OutboxEntry, payload: PartialUpdatePayload): Outcome {
        val isCreate = payload.replacesDocument
        val late: (Throwable?) -> Unit = { error -> if (error != null) lateScope.launch { lateFailure(entry, error, isCreate) } }
        val result = if (payload.replacesDocument) {
            // The whole document (`taxIdsDocumentFields`), as iOS replays `replacesDocument` with a set.
            writer.setDocument(
                path = payload.documentPath,
                fields = payload.set,
                uid = entry.userId,
                trigger = SyncWriteTrigger.OFFLINE_REPLAY,
                withMetadata = payload.withMetadata,
                serverTimeFields = payload.serverTimeFields,
                onSettledAfterTimeout = late,
            )
        } else {
            writer.update(
                path = payload.documentPath,
                write = RulebookWrite(payload.set, payload.remove),
                uid = entry.userId,
                trigger = SyncWriteTrigger.OFFLINE_REPLAY,
                withMetadata = payload.withMetadata,
                serverTimeFields = payload.serverTimeFields,
                onSettledAfterTimeout = late,
            )
        }
        return outcomeOf(result, isCreate)
    }

    private suspend fun outcomeOf(result: WriteResult, isCreate: Boolean): Outcome = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite, WriteResult.PendingSync -> Outcome.Sent
        is WriteResult.Refused -> Outcome.Refused(result.message)
        WriteResult.RulesUnavailable -> Outcome.NoRules
        // The rulebook no longer lets a replay write: kept, not an attempt (a rulebook change, not the server).
        WriteResult.NotAllowed -> Outcome.Retry(NOT_ALLOWED, countsAsAttempt = false)
        is WriteResult.Failed -> when (engine.replayRefusedIsFinal(result.code, isCreate = isCreate)) {
            null -> Outcome.NoRules
            // Firestore's own error text is not for the person: the alert says the app's fallback instead.
            true -> Outcome.Refused(null)
            false -> Outcome.Retry(result.message, countsAsAttempt = true)
        }
    }

    /** The server failed a write Firestore had held (it had left the queue as Pending sync). */
    private suspend fun lateFailure(entry: OutboxEntry, error: Throwable, isCreate: Boolean) {
        // Signed out (or another account) since it was sent: nothing is reported to, or queued for, the next account.
        if (entry.userId.trim() != latestUid) return
        val outcome = try {
            outcomeOf(writer.outcomeOf(error, isCreate), isCreate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome.NoRules
        }
        when (outcome) {
            is Outcome.Refused -> refuse(entry, outcome.message)
            is Outcome.Retry -> runCatching {
                store.putBack(entry.copy(attemptCount = entry.attemptCount + 1, lastError = outcome.message))
            }
            // Never lose the change: without a rulebook answer it goes back in the queue, not counted.
            else -> runCatching { store.putBack(entry) }
        }
    }

    private fun refuse(entry: OutboxEntry, message: String?) {
        refusedState.update { it + RefusedReplay(entry, message, now()) }
    }

    companion object {
        /** iOS `OfflineSyncCoordinator.maxAttempts` (5). A Swift constant, not a rulebook one (proposal P37). */
        const val MAX_ATTEMPTS = 5

        // Kotlin-side texts for failures iOS words in Swift (proposal P38).
        private const val UNREADABLE = "This change could not be read on this phone."
        private const val UNKNOWN_OPERATION = "This change was saved by a newer version of the app."
        private const val NOT_ALLOWED = "This change can't be sent right now."
        private const val COULD_NOT_SEND = "This change couldn't be sent."
    }
}
