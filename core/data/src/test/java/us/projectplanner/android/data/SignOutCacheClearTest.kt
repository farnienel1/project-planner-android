package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sign-out's clear of Firestore's on-phone cache (owner's request of 23 Dec 2026), with a marker in memory. */
class SignOutCacheClearTest {
    private class MemoryMarker : CacheClearMarker {
        var set = false
        override fun requested() = set
        override fun request() { set = true }
        override fun done() { set = false }
    }

    @Test fun everyWriteSentMayClearAndTheMarkSurvivesUntilDone() = runTest {
        val marker = MemoryMarker()
        val clear = SignOutCacheClear(marker) { true }
        assertFalse("nothing asked yet", clear.requested)
        assertTrue(clear.mayClear())
        clear.request()
        assertTrue(clear.requested)
        assertTrue(marker.requested())
        marker.done()
        assertFalse(clear.requested)
    }

    @Test fun aWriteStillWaitingKeepsTheCacheSoItIsStillSent() = runTest {
        assertFalse(SignOutCacheClear(MemoryMarker()) { false }.mayClear())
    }

    @Test fun noAnswerKeepsTheCache() = runTest {
        assertFalse(SignOutCacheClear(MemoryMarker()) { throw IllegalStateException("terminated") }.mayClear())
    }
}
