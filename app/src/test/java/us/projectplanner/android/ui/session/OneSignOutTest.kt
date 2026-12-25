package us.projectplanner.android.ui.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Sign Out" with nothing waiting ([OneSignOut]): without a signal it takes seconds, and the page is covered for all of them. */
@OptIn(ExperimentalCoroutinesApi::class)
class OneSignOutTest {
    @Test fun itRunsFromThePressUntilTheSignOutIsOver() = runTest(UnconfinedTestDispatcher()) {
        val noSignal = CompletableDeferred<Unit>()
        val out = OneSignOut(backgroundScope) { noSignal.await() }
        assertFalse("before the press", out.running.value)
        out.start()
        assertTrue("while the phone waits for a signal", out.running.value)
        noSignal.complete(Unit)
        assertFalse("signed out", out.running.value)
    }

    @Test fun aSecondPressMeanwhileDoesNothingAndALaterSignOutRunsAgain() = runTest(UnconfinedTestDispatcher()) {
        val noSignal = CompletableDeferred<Unit>()
        var times = 0
        val out = OneSignOut(backgroundScope) { times++; noSignal.await() }
        out.start()
        out.start()
        assertEquals(1, times)
        noSignal.complete(Unit)
        out.start()
        assertEquals("the next person's", 2, times)
    }

    /** What it throws has nobody above it to hear it, and closed the app. Now the page is the person's again, to press once more. */
    @Test fun oneThatFailsClosesNothingAndCanBePressedAgain() = runTest(UnconfinedTestDispatcher()) {
        val failed = mutableListOf<String?>()
        var times = 0
        val out = OneSignOut(backgroundScope, onFailed = { failed += it.message }) { if (++times == 1) error("no answer") }
        out.start()
        assertEquals(listOf<String?>("no answer"), failed)
        assertFalse("the page is not left covered", out.running.value)
        out.finish()
        assertEquals(2, times)
        assertEquals(1, failed.size)
    }
}
