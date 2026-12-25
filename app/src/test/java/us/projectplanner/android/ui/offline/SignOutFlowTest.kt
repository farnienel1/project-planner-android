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
            out = OneSignOut(backgroundScope, signOut = signOut),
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
        val flow = SignOutFlow(backgroundScope, MutableStateFlow(2), syncFirst = { 0 }, waitUntilIdle = { sending.await() }, out = out)
        flow.signOutAnyway()
        assertFalse("still sending", out.running.value)
        sending.complete(Unit)
        assertTrue("the lock's spinner", out.running.value)
        out.start()
        noSignal.complete(Unit)
        assertEquals(1, times)
        assertFalse(out.running.value)
        assertFalse(flow.finishing.value)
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
