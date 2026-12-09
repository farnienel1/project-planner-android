package us.projectplanner.android.data.offline

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the screens may do with the queue (parity A16, A81): the sync list's Retry now, Retry and Discard, the refusal
 * the person is told once, and the sign-out that first tries to send what is waiting (iOS `OfflineSyncQueueSheet`,
 * `SignOutConfirmation`). Passes run in [scope], which outlives any screen, so closing a screen never cuts a pass.
 */
class OfflineSyncControl(
    private val store: OutboxStore,
    private val replayer: OutboxReplayer,
    private val scope: CoroutineScope,
    private val finishSyncMillis: Long = FINISH_SYNC_TIMEOUT_MILLIS,
) {
    /** Every queued change on this phone, oldest first. */
    val entries: StateFlow<List<OutboxEntry>> = store.entries

    val syncing: StateFlow<Boolean> = replayer.syncing

    val refused: StateFlow<List<RefusedReplay>> = replayer.refused

    /** True when [entry] stopped trying on its own and waits for Retry or Discard. */
    fun reachedAttemptLimit(entry: OutboxEntry): Boolean = entry.attemptCount >= OutboxReplayer.MAX_ATTEMPTS

    /** "Retry now" in the sync list (iOS `refreshConnectionAndSync(userRetry:)`). */
    fun retryNow(userId: String?) {
        scope.launch { runCatching { replayer.replay(userId) } }
    }

    /** "Retry" on a change that stopped trying: it starts its tries again and a pass starts. */
    fun retry(entryId: String) {
        scope.launch { runCatching { replayer.retry(entryId) } }
    }

    /** "Discard": the change leaves the queue unsent. */
    fun discard(entryId: String) {
        scope.launch { runCatching { replayer.discard(entryId) } }
    }

    /** The person has seen these refusals. */
    fun acknowledge(entryIds: Set<String>) = replayer.acknowledge(entryIds)

    /**
     * "Sync now" before signing out: sends what is waiting, waiting at most [finishSyncMillis] (a slow send carries
     * on in the background). Returns how many changes are still waiting.
     */
    suspend fun syncBeforeSignOut(userId: String?): Int {
        withTimeoutOrNull(finishSyncMillis) {
            scope.launch { runCatching { replayer.replay(userId) } }.join()
            replayer.syncing.first { !it }
        }
        return store.entries.value.size
    }

    /** "Sign out anyway": lets a pass that is sending now finish first, never waiting longer than the limit. */
    suspend fun waitUntilIdle() {
        withTimeoutOrNull(finishSyncMillis) { replayer.syncing.first { !it } }
    }

    /** At sign-out: nothing queued or refused here is kept for the next account (iOS `clearDeviceQueuesOnSignOut`). */
    suspend fun clearOnSignOut() {
        runCatching { store.clearAll() }
        replayer.clearRefused()
    }

    companion object {
        /** iOS `SignOutConfirmationModifier.finishSyncTimeoutSeconds` (12 s). A Swift constant (proposal P37). */
        const val FINISH_SYNC_TIMEOUT_MILLIS = 12_000L
    }
}
