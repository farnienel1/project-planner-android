package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the screens may do with the queue (parity A16, A81): the sync list's Retry now, Retry and Discard, the refusal
 * the person is told once, and the sign-out that first tries to send what is waiting (iOS `OfflineSyncQueueSheet`,
 * `SignOutConfirmation`). Passes run in [scope], which outlives any screen, so closing a screen never cuts a pass.
 *
 * Nothing is sent while [online] is false (iOS `refreshConnectionAndSync` syncs only when online): a send offline
 * would only hand the change to Firestore's own queue, out of the sync list and the sign-out warning.
 */
class OfflineSyncControl(
    private val store: OutboxStore,
    private val replayer: OutboxReplayer,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val finishSyncMillis: Long = FINISH_SYNC_TIMEOUT_MILLIS,
) {
    init {
        // The saved queue is read at once (iOS `OfflineOutboxStore.init`), so the banner, the sync list and the
        // sign-out warning count it from the first screen, offline too.
        scope.launch { safely { store.load() } }
    }

    /** Every queued change on this phone, oldest first. */
    val entries: StateFlow<List<OutboxEntry>> = store.entries

    val syncing: StateFlow<Boolean> = replayer.syncing

    val refused: StateFlow<List<RefusedReplay>> = replayer.refused

    /** True when [entry] stopped trying on its own and waits for Retry or Discard. */
    fun reachedAttemptLimit(entry: OutboxEntry): Boolean = entry.attemptCount >= OutboxReplayer.MAX_ATTEMPTS

    /** "Retry now" in the sync list (iOS `refreshConnectionAndSync(userRetry:)`): only online. */
    fun retryNow(userId: String?) {
        if (!online.value) return
        scope.launch { safely { replayer.replay(userId) } }
    }

    /** "Retry" on a change that stopped trying: it starts its tries again; [OutboxSync] sends it once online. */
    fun retry(entryId: String) {
        scope.launch { safely { replayer.retry(entryId) } }
    }

    /** "Discard": the change leaves the queue unsent. */
    fun discard(entryId: String) {
        scope.launch { safely { replayer.discard(entryId) } }
    }

    /** The person has seen these refusals. */
    fun acknowledge(entryIds: Set<String>) = replayer.acknowledge(entryIds)

    /**
     * "Sync now" before signing out: sends what is waiting, waiting at most [finishSyncMillis] (a slow send carries
     * on in the background). Offline nothing is sent. Returns how many changes are still waiting.
     */
    suspend fun syncBeforeSignOut(userId: String?): Int {
        safely { store.load() }
        if (online.value) {
            withTimeoutOrNull(finishSyncMillis) {
                scope.launch { safely { replayer.replay(userId) } }.join()
                replayer.syncing.first { !it }
            }
        }
        return store.entries.value.size
    }

    /** "Sign out anyway": lets a pass that is sending now finish first, never waiting longer than the limit. */
    suspend fun waitUntilIdle() {
        withTimeoutOrNull(finishSyncMillis) { replayer.syncing.first { !it } }
    }

    /** At sign-out: nothing queued or refused here is kept for the next account (iOS `clearDeviceQueuesOnSignOut`). */
    suspend fun clearOnSignOut() {
        safely { replayer.forgetAccount() }
    }

    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The queue file couldn't be read or saved; the next pass or sign-out tries again.
        }
    }

    companion object {
        /** iOS `SignOutConfirmationModifier.finishSyncTimeoutSeconds` (12 s). A Swift constant (proposal P37). */
        const val FINISH_SYNC_TIMEOUT_MILLIS = 12_000L
    }
}
