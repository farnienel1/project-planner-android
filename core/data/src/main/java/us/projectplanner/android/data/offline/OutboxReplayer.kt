package us.projectplanner.android.data.offline

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

/** What one pass did. */
data class ReplayReport(val synced: Int, val failed: Int, val refused: Int)

/**
 * Sends the queue when the connection returns (parity A81). The twin of iOS `OfflineSyncCoordinator.processOutbox`:
 *
 * - nobody signed in: nothing is sent;
 * - an entry queued by another account is never written as this one: it leaves the queue (RULEBOOK §2, §16);
 * - an entry that failed [MAX_ATTEMPTS] times waits for Retry or Discard in the sync list;
 * - each entry is claimed while it is sent, so two passes never send it twice;
 * - a write Firestore now holds (Pending sync) leaves the queue: Firestore sends it, never a second copy;
 * - a refusal is final only when the rulebook says so (`replayRefusedIsFinal`, `EDIT_OF_MISSING_DOCUMENT_MESSAGE`
 *   through [FirestoreWriter]); anything else stays queued and is tried again;
 * - with no rulebook answer the pass stops and nothing counts as an attempt.
 */
class OutboxReplayer(
    private val store: OutboxStore,
    private val writer: FirestoreWriter,
    private val engine: RulebookEngine,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val pass = Mutex()
    private val refusedState = MutableStateFlow<List<RefusedReplay>>(emptyList())

    /** Refused changes not yet shown to the person. */
    val refused: StateFlow<List<RefusedReplay>> = refusedState.asStateFlow()

    /** The person has seen these. */
    fun acknowledge(entryIds: Set<String>) = refusedState.update { list -> list.filterNot { it.entry.id in entryIds } }

    /** Discard from the sync list: the entry leaves the queue unsent, as a refused replay does (§2). */
    suspend fun discard(entryId: String) = store.remove(entryId)

    /** Retry from the sync list. */
    suspend fun retry(entryId: String) = store.resetAttempts(entryId)

    /** One pass over the queue for [signedInUserId]. A pass already running is not started twice. */
    suspend fun replay(signedInUserId: String?): ReplayReport {
        if (!pass.tryLock()) return ReplayReport(0, 0, 0)
        try {
            return run(signedInUserId?.trim().orEmpty())
        } finally {
            pass.unlock()
        }
    }

    private suspend fun run(uid: String): ReplayReport {
        var synced = 0
        var failed = 0
        var refused = 0
        if (uid.isEmpty()) return ReplayReport(0, 0, 0)
        store.load()
        for (entry in store.entries.value) {
            if (entry.userId.trim() != uid) {
                store.remove(entry.id)
                refuse(entry, null)
                refused++
                continue
            }
            if (entry.attemptCount >= MAX_ATTEMPTS) {
                failed++
                continue
            }
            if (!store.claim(entry.id)) continue
            try {
                when (val outcome = send(entry)) {
                    Outcome.Sent -> { store.remove(entry.id); synced++ }
                    is Outcome.Refused -> { store.remove(entry.id); refuse(entry, outcome.message); refused++ }
                    is Outcome.Retry -> { store.markFailed(entry.id, outcome.message, outcome.countsAsAttempt); failed++ }
                    Outcome.NoRules -> return ReplayReport(synced, failed, refused)
                }
            } finally {
                store.release(entry.id)
            }
        }
        return ReplayReport(synced, failed, refused)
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
        val result = writer.update(
            path = payload.documentPath,
            write = RulebookWrite(payload.set, payload.remove),
            uid = entry.userId,
            trigger = SyncWriteTrigger.OFFLINE_REPLAY,
            withMetadata = payload.withMetadata,
        )
        return when (result) {
            WriteResult.Saved, WriteResult.NothingToWrite, WriteResult.PendingSync -> Outcome.Sent
            is WriteResult.Refused -> Outcome.Refused(result.message)
            WriteResult.RulesUnavailable -> Outcome.NoRules
            // The rulebook no longer lets a replay write: kept, not an attempt (a rulebook change, not the server).
            WriteResult.NotAllowed -> Outcome.Retry(NOT_ALLOWED, countsAsAttempt = false)
            is WriteResult.Failed -> {
                val final = engine.replayRefusedIsFinal(result.code, isCreate = false)
                when (final) {
                    null -> Outcome.NoRules
                    true -> Outcome.Refused(result.message)
                    false -> Outcome.Retry(result.message, countsAsAttempt = true)
                }
            }
        }
    }

    private fun refuse(entry: OutboxEntry, message: String?) {
        refusedState.update { it + RefusedReplay(entry, message, now()) }
    }

    companion object {
        /** iOS `OfflineSyncCoordinator.maxAttempts` (5). A Swift constant, not a rulebook one (proposal P37). */
        const val MAX_ATTEMPTS = 5

        private const val UNREADABLE = "This change could not be read on this phone."
        private const val UNKNOWN_OPERATION = "This change was saved by a newer version of the app."
        private const val NOT_ALLOWED = "This change can't be sent right now."
    }
}
