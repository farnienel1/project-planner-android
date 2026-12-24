package us.projectplanner.android.data

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.merge

/**
 * Says each time the app comes back to the foreground (not its first start): the Android twin of iOS
 * `UIApplication.willEnterForegroundNotification`, posted by the app's activity callbacks (`AppForegroundTracker`).
 */
class AppForegrounds {
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val returns: SharedFlow<Unit> = events.asSharedFlow()

    fun post() {
        events.tryEmit(Unit)
    }
}

/** Says each time the person asks a page to read again (Warnings' Refresh button). */
class ReadAgainRequests {
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val requests: SharedFlow<Unit> = events.asSharedFlow()

    fun post() {
        events.tryEmit(Unit)
    }
}

/**
 * When [FirestorePlannedListener] attaches every failed source again at once, its wait starting again from 2 seconds:
 * - new claims on the ID token ([AuthClaimsRefreshes]; iOS `reloadOpenOrganizationData(claimsRefreshed: true)`);
 * - a return to the app ([AppForegrounds]; iOS `ReloadOnForeground.swift`: "a listener that failed removed itself;
 *   returning to the app attaches it again", and `LiveListenerClock.resetFailures`: "a launch, foreground return or
 *   organisation switch starts the retries afresh").
 * - Refresh on a page ([ReadAgainRequests]), so a read that failed is asked at once, not after its wait.
 * A listener that is attached and working is never touched (iOS: "no-op when attached").
 */
fun listenerReattachTriggers(claims: AuthClaimsRefreshes, foregrounds: AppForegrounds, readAgain: ReadAgainRequests = ReadAgainRequests()): Flow<Any?> =
    merge(claims.refreshes, foregrounds.returns, readAgain.requests)
