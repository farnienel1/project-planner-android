package us.projectplanner.android.ui.offline

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Home's ↻ and pull to refresh (iOS `HomeView.refreshHomeConnection`): the spinner while busy, the sync before the
 * screen's own step, one refresh at a time. Whether the sync sends anything (online only) is
 * `OfflineSyncControl.refreshConnectionAndSync`, covered by `OfflineSyncControlTest` in core:data.
 */
class ConnectionRefreshTest {
    @Test fun theSpinnerShowsUntilTheSyncAndTheScreensStepAreDone() = runTest {
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val refresh = ConnectionRefresh(backgroundScope) {
            order += "sync"
            release.await()
        }
        assertFalse(refresh.refreshing.value)
        refresh.refresh { order += "then" }
        assertTrue(refresh.refreshing.value)
        testScheduler.runCurrent()
        assertEquals(listOf("sync"), order)
        assertTrue(refresh.refreshing.value)
        release.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(listOf("sync", "then"), order)
        assertFalse(refresh.refreshing.value)
    }

    /** iOS disables the button while busy: a second tap or pull while one runs starts nothing. */
    @Test fun aSecondRefreshWhileBusyIsIgnored() = runTest {
        val release = CompletableDeferred<Unit>()
        var syncs = 0
        var steps = 0
        val refresh = ConnectionRefresh(backgroundScope) {
            syncs++
            release.await()
        }
        refresh.refresh { steps++ }
        testScheduler.runCurrent()
        refresh.refresh { steps++ }
        testScheduler.runCurrent()
        release.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(1, syncs)
        assertEquals(1, steps)
        // Done: the next one runs.
        refresh.refresh { steps++ }
        testScheduler.runCurrent()
        assertEquals(2, syncs)
        assertEquals(2, steps)
    }

    /** A sync that fails (the queue file couldn't be read) never leaves the spinner on, and the screen's step still runs. */
    @Test fun aFailedSyncStillEndsTheSpinner() = runTest {
        var steps = 0
        val refresh = ConnectionRefresh(backgroundScope) { error("queue file") }
        refresh.refresh { steps++ }
        testScheduler.runCurrent()
        assertEquals(1, steps)
        assertFalse(refresh.refreshing.value)
    }

    /** Retry, Try again and a pull: the reads that failed are asked at once, beside the sync, and waited for. */
    @Test fun theSpinnerShowsUntilTheReadsAskedAgainHaveAnswered() = runTest {
        val answer = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val refresh = ConnectionRefresh(backgroundScope, askReads = { order += "ask"; answer.await(); order += "answer" }) { order += "sync" }
        refresh.refresh { order += "then" }
        testScheduler.runCurrent()
        assertEquals(setOf("ask", "sync"), order.take(2).toSet())
        assertEquals("then", order.last())
        assertTrue(refresh.refreshing.value)
        answer.complete(Unit)
        testScheduler.runCurrent()
        assertEquals("answer", order.last())
        assertFalse(refresh.refreshing.value)
    }

    /** A queue file that cannot be read stops the sending, never the reading. */
    @Test fun aFailedSyncStillAsksTheReads() = runTest {
        var asked = 0
        val refresh = ConnectionRefresh(backgroundScope, askReads = { asked++ }) { error("queue file") }
        refresh.refresh()
        testScheduler.runCurrent()
        assertEquals(1, asked)
        assertFalse(refresh.refreshing.value)
    }
}
