package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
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
 * While changes the signed-in account queued are still waiting, [OutboxRetryTimer] also tries again after the rulebook's
 * waits (`offlineRetryDelaySeconds`, 1.147.0 P150: 1, 2, 5, then every 10 minutes; iOS `OutboxRetryPolicy`); its passes
 * never use up a change's tries.
 *
 * The trigger is `offlineReplay` (`SYNC_WRITE_TRIGGERS`): it sends only what the person queued, never a re-save.
 *
 * @param rulesReady true once the rulebook engine answers; a pass before that would only stop at once.
 * @param changes [OutboxStore.changes].
 * @param entries [OutboxStore.entries], for the retry timer; with none (the default) the timer never runs.
 * @param retryDelayMillis the retry timer's wait before pass n, in milliseconds (`offlineRetryDelaySeconds(n)`); null
 *   without an answer. The default never answers, so the timer never runs.
 */
class OutboxSync(
    private val online: Flow<Boolean>,
    private val signedInUserId: Flow<String?>,
    private val rulesReady: Flow<Boolean>,
    private val changes: Flow<Int>,
    private val replayer: OutboxReplayer,
    private val entries: Flow<List<OutboxEntry>> = emptyFlow(),
    private val retryDelayMillis: suspend (pass: Int) -> Long? = { null },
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
        // The retry timer (iOS `OutboxRetryPolicy`): a pass after each of the rulebook's waits while a change can still
        // be retried, online with the rulebook running; skipped while another pass runs (iOS `isSyncing`).
        val uidNow = signedInUserId.stateIn(scope, SharingStarted.Eagerly, null)
        OutboxRetryTimer(
            retryable = combine(entries, signedInUserId) { list, uid -> OutboxRetryTimer.retryableCount(list, uid) }
                .distinctUntilChanged(),
            online = combine(online, rulesReady) { isOnline, ready -> isOnline && ready },
            delayMillis = retryDelayMillis,
        ) {
            val uid = uidNow.value?.trim()?.takeIf { it.isNotEmpty() }
            if (uid != null && !replayer.passRunning.value) replayer.replay(uid, countsAsAttempt = false)
        }.start(scope)
        // Apart from the passes, so a sign-out reaches a pass that is running.
        scope.launch {
            var previous: String? = null
            signedInUserId.collect { uid ->
                val now = uid?.trim()?.takeIf { it.isNotEmpty() }
                // A sign-out the person chose has emptied the queue by now ([OfflineSyncControl.clearOnSignOut]). After any
                // other (a revoked or expired session) what they queued is kept for them, and never shown to the next account.
                try {
                    if (previous != null && now != previous) replayer.leaveAccount()
                    if (now != null) replayer.takeUpAccount(now)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The file couldn't be read; the replayer still never sends it for another account.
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
