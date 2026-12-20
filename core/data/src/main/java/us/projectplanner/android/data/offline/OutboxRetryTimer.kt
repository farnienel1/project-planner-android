package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sends the queue again on a backing-off timer while changes the signed-in account queued are still waiting to be
 * retried, besides the other triggers ([OutboxSync]: launch, reconnect, sign-in, a change queued, foreground, Retry
 * now). iOS `SmartCacheService.updateOutboxRetryTimer` with `OutboxRetryPolicy`: a phone on a weak site signal often
 * never reports the connection going, so a change that failed once would otherwise wait until the app was reopened or
 * the connection toggled.
 *
 * - The timer runs while [retryable] is above 0, and stops itself when it falls to 0.
 * - Each pass waits [delayBeforePass]: 1, 2, 5, then every 10 minutes.
 * - A newly queued change (the count goes up) starts the waits again from 1 minute ([restartsBackoff]).
 * - A timer pass runs only while [online]; it never counts a failure as one of a change's tries (iOS
 *   `performSync(countsAsAttempt: false)`): [pass] sends with `countsAsAttempt = false`.
 *
 * Plumbing only, not a business rule: when this phone tries again to send what the person already queued. What is sent,
 * and whether a refusal is final, stays the rulebook's ([OutboxReplayer]).
 *
 * @param retryable how many queued changes the signed-in account may still retry on its own ([retryableCount]).
 * @param online whether the phone has a connection (and the rulebook is running) now.
 * @param pass one timer pass ([OutboxReplayer.replay] with `countsAsAttempt = false`).
 */
class OutboxRetryTimer(
    private val retryable: Flow<Int>,
    private val online: Flow<Boolean>,
    private val delaysMs: List<Long> = DELAYS_MS,
    private val pass: suspend () -> Unit,
) {
    fun start(scope: CoroutineScope): Job = scope.launch {
        val onlineNow = online.stateIn(this, SharingStarted.Eagerly, false)
        val waiting = MutableStateFlow(0)
        var timer: Job? = null
        var previous = 0
        retryable.collect { count ->
            waiting.value = count
            if (count <= 0) {
                timer?.cancel()
                timer = null
            } else if (timer?.isActive != true || restartsBackoff(previous, count)) {
                timer?.cancel()
                timer = launch {
                    var passIndex = 0
                    while (true) {
                        delay(delayBeforePass(passIndex, delaysMs))
                        passIndex++
                        if (waiting.value <= 0) return@launch
                        if (!onlineNow.value) continue
                        try {
                            // A send already under way always finishes, even when a new change or an empty queue
                            // restarts or stops the timer ([OutboxSync]: a pass is never cancelled half way; iOS runs
                            // `performSync` in its own task). Stopping it half way could send a change twice.
                            withContext(NonCancellable) { pass() }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // A failed pass (the queue file couldn't be saved) never stops the timer or the app.
                        }
                    }
                }
            }
            previous = count
        }
    }

    companion object {
        /**
         * iOS `OutboxRetryPolicy.delays` (60, 120, 300, 600 seconds). An engineering parameter (a retry backoff), not a
         * business rule: a Swift constant with no rulebook export, copied as such until web proposal P150
         * (`offlineRetryPlan`) packs it; then this list comes from the rulebook.
         */
        val DELAYS_MS: List<Long> = listOf(60_000L, 120_000L, 300_000L, 600_000L)

        /** The wait before timer pass [pass] (0-based); the last wait repeats (iOS `OutboxRetryPolicy.delay(beforePass:)`). */
        fun delayBeforePass(pass: Int, delaysMs: List<Long> = DELAYS_MS): Long =
            delaysMs[pass.coerceIn(0, delaysMs.size - 1)]

        /** A newly queued change starts the waits again from the first (iOS `OutboxRetryPolicy.restartsBackoff`). */
        fun restartsBackoff(previousRetryable: Int, retryable: Int): Boolean = retryable > previousRetryable

        /**
         * Queued changes the timer keeps alive: queued by [signedInUserId] and under [OutboxReplayer.MAX_ATTEMPTS] tries
         * (iOS `OfflineOutboxStore.autoRetryableCount(signedInUserId:)`). One stopped at the limit waits for Retry or
         * Discard in the sync list and does not keep the timer running. Nobody signed in: none.
         */
        fun retryableCount(entries: List<OutboxEntry>, signedInUserId: String?): Int {
            val uid = signedInUserId?.trim().orEmpty()
            if (uid.isEmpty()) return 0
            return entries.count { it.userId.trim() == uid && it.attemptCount < OutboxReplayer.MAX_ATTEMPTS }
        }
    }
}
