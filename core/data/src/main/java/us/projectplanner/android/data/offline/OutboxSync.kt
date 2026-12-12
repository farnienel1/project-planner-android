package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Starts a replay pass whenever the phone is online with someone signed in and the rulebook is running: at launch,
 * when the connection returns, when the person signs in, when a change is queued or retried, and when the app comes
 * back to the foreground ([appForegrounded]; iOS `SmartCacheService` on `willEnterForegroundNotification` →
 * `refreshConnectionAndSync`). The pass itself is [OutboxReplayer]; this only says when. "Retry now" in the sync list
 * and "Sync now" before signing out start their own pass ([OfflineSyncControl]).
 *
 * Not built: iOS's retry timer while changes wait (`OutboxRetryPolicy`, 60, 120, 300, 600 s). Those delays are Swift
 * constants with no rulebook export; Android does not copy them (proposal P150, known issue #53).
 *
 * The trigger is `offlineReplay` (`SYNC_WRITE_TRIGGERS`): it sends only what the person queued, never a re-save.
 *
 * @param rulesReady true once the rulebook engine answers; a pass before that would only stop at once.
 * @param changes [OutboxStore.changes].
 */
class OutboxSync(
    private val online: Flow<Boolean>,
    private val signedInUserId: Flow<String?>,
    private val rulesReady: Flow<Boolean>,
    private val changes: Flow<Int>,
    private val replayer: OutboxReplayer,
) {
    /** Bumped each time the app returns to the foreground: a new value is a new reason to send. */
    private val foregrounds = MutableStateFlow(0)

    /**
     * The app came back to the foreground (not its first start, which [start] covers). A pass runs if the phone is
     * online with someone signed in and the rulebook running; offline, the next connection sends it anyway.
     */
    fun appForegrounded() {
        foregrounds.update { it + 1 }
    }

    private data class Trigger(val userId: String, val changes: Int, val foregrounds: Int)

    fun start(scope: CoroutineScope) {
        // Apart from the passes, so a sign-out reaches a pass that is running.
        scope.launch {
            var previous: String? = null
            signedInUserId.collect { uid ->
                val now = uid?.trim()?.takeIf { it.isNotEmpty() }
                // Every sign-out, forced ones too (a revoked or expired session): the queue goes, as on iOS.
                if (previous != null && now != previous) {
                    try {
                        replayer.forgetAccount()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // The file couldn't be saved; the replayer still never sends it for another account.
                    }
                }
                replayer.signedIn(now)
                previous = now
            }
        }
        scope.launch {
            combine(online, signedInUserId, rulesReady, changes, foregrounds) { isOnline, uid, ready, count, back ->
                val who = uid?.takeIf { it.isNotBlank() }
                if (isOnline && ready && who != null) Trigger(who, count, back) else null
            }
                .distinctUntilChanged()
                // `collect`, not `collectLatest`: a pass is never cancelled half way, so a change Firestore already holds
                // is never left in the queue to be sent again.
                .collect { next ->
                    if (next == null) return@collect
                    try {
                        replayer.replay(next.userId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // A failed pass (the queue file couldn't be saved) must never stop the app; the next
                        // trigger tries again.
                    }
                }
        }
    }
}
