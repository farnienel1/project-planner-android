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
 * Retry, pull to refresh and Warnings' Refresh are [ReadRetries]' own ([ReadRetriesTest]).
 */
class ListenerReattachTriggersTest {
    @Test fun aReturnToTheAppAndNewClaimsEachAskForAReattach() = runTest(UnconfinedTestDispatcher()) {
        val claims = AuthClaimsRefreshes()
        val foregrounds = AppForegrounds()
        val seen = mutableListOf<Any?>()
        backgroundScope.launch { listenerReattachTriggers(claims, foregrounds).collect { seen += it } }

        foregrounds.post()
        claims.post(AuthClaimsRefresh("u1", JsonPrimitive(2)))
        foregrounds.post()

        assertEquals(listOf(Unit, AuthClaimsRefresh("u1", JsonPrimitive(2)), Unit), seen)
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
