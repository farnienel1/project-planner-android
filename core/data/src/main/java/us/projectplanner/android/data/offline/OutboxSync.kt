package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Starts a replay pass whenever the phone is online with someone signed in and the rulebook is running: at launch,
 * when the connection returns, when the person signs in, and when a change is queued or retried (iOS replays on
 * reconnect and on launch, `SmartCacheService`). The pass itself is [OutboxReplayer]; this only says when.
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
            combine(online, signedInUserId, rulesReady, changes) { isOnline, uid, ready, count ->
                val who = uid?.takeIf { it.isNotBlank() }
                if (isOnline && ready && who != null) who to count else null
            }
                .distinctUntilChanged()
                // `collect`, not `collectLatest`: a pass is never cancelled half way, so a change Firestore already holds
                // is never left in the queue to be sent again.
                .collect { next ->
                    if (next == null) return@collect
                    try {
                        replayer.replay(next.first)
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
