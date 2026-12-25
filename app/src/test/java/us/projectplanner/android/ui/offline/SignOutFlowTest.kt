package us.projectplanner.android.ui.offline

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.ui.session.OneSignOut

/** The two buttons of the sign-out question with changes waiting (parity A7) against iOS `SignOutConfirmationModifier`. */
@OptIn(ExperimentalCoroutinesApi::class)
class SignOutFlowTest {
    private val done = mutableListOf<String>()
    private var asks = 0

    private fun TestScope.flow(
        left: suspend () -> Int = { 0 },
        idle: suspend () -> Unit = {},
        signOut: suspend () -> Unit = { done += "signOut" },
    ): SignOutFlow {
        val flow = SignOutFlow(
            backgroundScope,
            MutableStateFlow(2),
            syncFirst = { left().also { done += "synced" } },
            waitUntilIdle = { idle(); done += "idle" },
            who = { "ann" },
            out = OneSignOut(backgroundScope) { signOut() },
        )
        backgroundScope.launch { flow.askAgain.collect { asks++ } }
        return flow
    }

    @Test fun syncNowSendsThenSignsOutWhenNothingIsLeft() = runTest(UnconfinedTestDispatcher()) {
        flow(left = { 0 }).syncNow()
        assertEquals(listOf("synced", "signOut"), done)
        assertEquals(0, asks)
    }

    /** Offline or refused: the person stays signed in and is asked again (iOS `isPresented = true`). */
    @Test fun syncNowWithChangesLeftAsksAgainAndDoesNotSignOut() = runTest(UnconfinedTestDispatcher()) {
        val flow = flow(left = { 1 })
        flow.syncNow()
        assertEquals(listOf("synced"), done)
        assertEquals(1, asks)
        assertFalse(flow.finishing.value)
        // Asked again, the person can still choose to discard.
        flow.signOutAnyway()
        assertEquals(listOf("synced", "idle", "signOut"), done)
    }

    @Test fun signOutAnywayWaitsForTheSendInProgressFirst() = runTest(UnconfinedTestDispatcher()) {
        val sending = CompletableDeferred<Unit>()
        val flow = flow(idle = { sending.await() })
        flow.signOutAnyway()
        assertTrue("\"Finishing sync…\" shows while it waits", flow.finishing.value)
        assertEquals(emptyList<String>(), done)
        sending.complete(Unit)
        assertEquals(listOf("idle", "signOut"), done)
        assertFalse(flow.finishing.value)
    }

    /** iOS `guard !isSyncing else { return }`: taps don't stack. */
    @Test fun aSecondPressWhileFinishingDoesNothing() = runTest(UnconfinedTestDispatcher()) {
        val sending = CompletableDeferred<Int>()
        val flow = flow(left = { sending.await() })
        flow.syncNow()
        flow.syncNow()
        flow.signOutAnyway()
        sending.complete(0)
        assertEquals(listOf("synced", "signOut"), done)
    }

    /** The lock's page and this question ask for the same sign-out: the lock shows it, and "Sign out" pressed there too is no second one. */
    @Test fun theAppLockKnowsOfItAndDoesNotSignOutASecondTime() = runTest(UnconfinedTestDispatcher()) {
        val sending = CompletableDeferred<Unit>()
        val noSignal = CompletableDeferred<Unit>()
        var times = 0
        val out = OneSignOut(backgroundScope) { times++; noSignal.await() }
        val flow = SignOutFlow(backgroundScope, MutableStateFlow(2), syncFirst = { 0 }, waitUntilIdle = { sending.await() }, who = { "ann" }, out = out)
        flow.signOutAnyway()
        assertTrue("the lock's spinner, from the press on", out.running.value)
        assertEquals("still sending", 0, times)
        sending.complete(Unit)
        assertTrue("and while it signs out", out.running.value)
        out.start()
        noSignal.complete(Unit)
        assertEquals(1, times)
        assertFalse(out.running.value)
        assertFalse(flow.finishing.value)
    }

    /**
     * The app signed Ann out by itself while "Sync now" was still sending (her session had expired), and Ben, or Ann again, signed
     * in before it was done. Failed before: they were signed out and what they had waiting was cleared, or Ben was asked about
     * Ann's changes.
     */
    @Test fun whoeverSignedInWhileItWasStillSendingIsLeftAlone() = runTest(UnconfinedTestDispatcher()) {
        for ((next, left) in listOf("ben" to 0, "ben" to 1, "ann" to 0)) {
            var who: String? = "ann"
            val signedOut = mutableListOf<String?>()
            val sending = CompletableDeferred<Int>()
            val out = OneSignOut(backgroundScope) { signedOut += who; who = null }
            val flow = SignOutFlow(backgroundScope, MutableStateFlow(2), syncFirst = { sending.await() }, waitUntilIdle = {}, who = { who }, out = out)
            backgroundScope.launch { flow.askAgain.collect { asks++ } }
            flow.syncNow()
            out.finish(chosen = false)
            assertEquals("the app's own sign-out does not wait for the sending", listOf<String?>("ann"), signedOut)
            who = next
            sending.complete(left)
            assertEquals("$next stays signed in", listOf<String?>("ann"), signedOut)
            assertEquals("$next is asked nothing", 0, asks)
            assertFalse(flow.finishing.value)
            assertFalse(out.running.value)
        }
    }

    /** "Finishing sync…" goes when the sign-out ends, not before it. */
    @Test fun finishingLastsUntilTheSignOutIsOver() = runTest(UnconfinedTestDispatcher()) {
        val signingOut = CompletableDeferred<Unit>()
        val flow = flow(signOut = { signingOut.await(); done += "signOut" })
        flow.syncNow()
        assertTrue(flow.finishing.value)
        signingOut.complete(Unit)
        assertFalse(flow.finishing.value)
        assertEquals(listOf("synced", "signOut"), done)
    }
}
