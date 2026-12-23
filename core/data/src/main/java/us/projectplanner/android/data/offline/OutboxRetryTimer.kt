package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
 * - Each pass waits what the rulebook says ([delayMillis], `offlineRetryDelaySeconds(pass)`, 1.147.0 P150: 1, 2, 5,
 *   then every 10 minutes). With no answer no wait is guessed: the timer asks again for the same pass once [online]
 *   (online with the rulebook running) comes back, for example after the rulebook's "Try again", or when a newly
 *   queued change restarts it. The other triggers still send meanwhile.
 * - A newly queued change (the count goes up) starts the waits again from the first pass ([restartsBackoff]).
 * - A timer pass runs only while [online]; it never counts a failure as one of a change's tries (iOS
 *   `performSync(countsAsAttempt: false)`): [pass] sends with `countsAsAttempt = false`.
 *
 * Plumbing only, not a business rule: when this phone tries again to send what the person already queued. What is sent,
 * and whether a refusal is final, stays the rulebook's ([OutboxReplayer]).
 *
 * @param retryable how many queued changes the signed-in account may still retry on its own ([retryableCount]).
 * @param online whether the phone has a connection (and the rulebook is running) now.
 * @param delayMillis the wait before timer pass n (0-based), in milliseconds: `offlineRetryDelaySeconds(n)`; null when
 *   the rulebook did not answer.
 * @param pass one timer pass ([OutboxReplayer.replay] with `countsAsAttempt = false`).
 */
class OutboxRetryTimer(
    private val retryable: Flow<Int>,
    private val online: Flow<Boolean>,
    private val delayMillis: suspend (pass: Int) -> Long?,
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
                        // No answer (or one that is not a wait): no wait is guessed. Ask again for the same pass once
                        // the phone is online with the rulebook running again (after a drop, if it is now).
                        val wait = waitBefore(passIndex)
                        if (wait == null) {
                            if (onlineNow.value) onlineNow.first { !it }
                            onlineNow.first { it }
                            continue
                        }
                        delay(wait)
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

    private suspend fun waitBefore(passIndex: Int): Long? = try {
        delayMillis(passIndex)?.takeIf { it > 0 }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        /**
         * A newly queued change starts the waits again from the first (RULEBOOK §2 1.147.0: "A newly queued item starts
         * again at 1 minute"; iOS `OutboxRetryPolicy.restartsBackoff`): the count of retryable changes went up.
         */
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
