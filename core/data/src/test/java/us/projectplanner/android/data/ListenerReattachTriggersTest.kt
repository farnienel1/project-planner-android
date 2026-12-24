package us.projectplanner.android.data

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Parity A79: failed live listeners are attached again at once on new claims and on each return to the app (iOS
 * `ReloadOnForeground.swift`, `LiveListenerClock.resetFailures`), through [FirestorePlannedListener]'s `reattachNow`.
 */
class ListenerReattachTriggersTest {
    @Test fun aReturnToTheAppAndNewClaimsBothAskForAReattach() = runTest(UnconfinedTestDispatcher()) {
        val claims = AuthClaimsRefreshes()
        val foregrounds = AppForegrounds()
        val seen = mutableListOf<Any?>()
        backgroundScope.launch { listenerReattachTriggers(claims, foregrounds).collect { seen += it } }

        foregrounds.post()
        claims.post(AuthClaimsRefresh("u1", JsonPrimitive(2)))
        foregrounds.post()

        assertEquals(listOf(Unit, AuthClaimsRefresh("u1", JsonPrimitive(2)), Unit), seen)
    }

    /** Refresh on Warnings: a read that failed is asked again at once, not after its wait. */
    @Test fun refreshOnAPageAsksForAReattach() = runTest(UnconfinedTestDispatcher()) {
        val readAgain = ReadAgainRequests()
        val seen = mutableListOf<Any?>()
        backgroundScope.launch { listenerReattachTriggers(AuthClaimsRefreshes(), AppForegrounds(), readAgain).collect { seen += it } }
        readAgain.post()
        assertEquals(listOf<Any?>(Unit), seen)
    }

    /** Every open listener hears the same return (one per screen's plan), and none is told before it listens. */
    @Test fun eachListenerHearsEachReturn() = runTest(UnconfinedTestDispatcher()) {
        val foregrounds = AppForegrounds()
        foregrounds.post() // nobody listening yet: not replayed later
        var a = 0
        var b = 0
        backgroundScope.launch { foregrounds.returns.collect { a++ } }
        backgroundScope.launch { foregrounds.returns.collect { b++ } }
        foregrounds.post()
        foregrounds.post()
        assertEquals(2, a)
        assertEquals(2, b)
    }
}
