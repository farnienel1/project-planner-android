package us.projectplanner.android.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * [ask]'s answer for the time now, then again each time one of [dueMs] arrives, until none is left in the future. For a
 * list the rulebook keeps by the clock (`inboxNotificationVisibleToUser` hides a reminder until its `createdAt`): without
 * it a reminder that falls due while the app is open shows only when something else changes the list (known issue #720).
 * As web `notificationStore.publishInbox` sets a timer for the next future `createdAt` and asks again. Which rows show is
 * always the rulebook's answer; this only says when to ask.
 *
 * It looks at the clock at least once a minute rather than sleeping for the whole wait: a phone that slept, or whose
 * clock was put right, still shows the reminder within a minute of being used again.
 */
internal fun <T> askedAgainWhenDue(nowMs: () -> Long, dueMs: List<Long>, ask: suspend (Long) -> T): Flow<T> = flow {
    while (true) {
        val now = nowMs()
        emit(ask(now))
        val next = dueMs.filter { it > now }.minOrNull() ?: return@flow
        while (true) {
            val left = next - nowMs()
            if (left <= 0) break
            // Web's 50 ms past the moment, so the next answer is never a hair too early.
            delay(minOf(left + 50, LOOK_AGAIN_MS))
        }
    }
}

/**
 * Returns once the clock says [dueMs] (a second from now at the soonest), looking at it at least once a minute: `delay` stands
 * still while the phone sleeps, so a wait for tomorrow made in one go ends hours into it (known issue #1548).
 */
suspend fun untilTheClockSays(dueMs: Long, nowMs: () -> Long) {
    do delay((dueMs - nowMs()).coerceIn(1_000, LOOK_AGAIN_MS)) while (nowMs() < dueMs)
}

private const val LOOK_AGAIN_MS = 60_000L
