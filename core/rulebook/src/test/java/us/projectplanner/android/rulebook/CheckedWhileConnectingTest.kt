package us.projectplanner.android.rulebook

import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The script's check and the connection side by side ([checkedWhileConnecting]), with stand-ins and in the test's own time, and a
 * connection nobody waits for any more ([awaitOrClose]): the phone gives an app one at a time, so one left open stops the next start.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CheckedWhileConnectingTest {
    private class Connection : AutoCloseable {
        var closed = 0
        override fun close() {
            closed++
        }
    }

    private val connection = Connection()
    private var opened = 0
    private val mismatch = PackMismatchException("the script is not the right one")

    private suspend fun start(checkMs: Long, connectMs: Long, checkFails: Boolean = false, connectFails: Boolean = false) = runCatching {
        checkedWhileConnecting(
            check = { delay(checkMs); if (checkFails) throw mismatch; "script" },
            connect = { delay(connectMs); if (connectFails) error("no connection"); opened++; connection },
        )
    }

    /** Failed before: one after the other, 261. */
    @Test fun theShorterOfTheTwoCostsNothing() = runTest {
        assertEquals("script" to connection, start(checkMs = 88, connectMs = 173).getOrThrow())
        assertEquals(173L, currentTime)
        assertEquals(0, connection.closed)
    }

    @Test fun aConnectionThatIsReadyFirstWaitsForTheCheck() = runTest {
        val started = async { start(checkMs = 200, connectMs = 50) }
        testScheduler.advanceTimeBy(199)
        assertFalse("nothing to load into yet", started.isCompleted)
        assertEquals("script" to connection, started.await().getOrThrow())
        assertEquals(200L, currentTime)
    }

    @Test fun aFailedCheckEndsAConnectionThatIsThere() = runTest {
        assertEquals(mismatch.message, start(checkMs = 200, connectMs = 50, checkFails = true).exceptionOrNull()?.message)
        assertEquals(1, connection.closed)
    }

    /** It is not waited for, and never comes. */
    @Test fun aFailedCheckStopsAConnectionOnItsWay() = runTest {
        assertEquals(mismatch.message, start(checkMs = 50, connectMs = 60_000, checkFails = true).exceptionOrNull()?.message)
        assertEquals(50L, currentTime)
        advanceUntilIdle()
        assertEquals("nothing goes on behind it", 50L, currentTime)
        assertEquals(0, connection.closed)
    }

    @Test fun aFailedCheckAboutWhenTheConnectionComesInLeavesNoneOpen() = runTest {
        for (connectMs in 49L..51L) start(checkMs = 50, connectMs = connectMs, checkFails = true)
        advanceUntilIdle()
        assertEquals(opened, connection.closed)
    }

    /** As when the check came first: a script that is not the right one is what is wrong, not the phone. */
    @Test fun whenBothFailTheCheckIsTheReasonTold() = runTest {
        assertEquals(mismatch.message, start(checkMs = 200, connectMs = 50, checkFails = true, connectFails = true).exceptionOrNull()?.message)
    }

    @Test fun aFailedConnectionIsAFailedStart() = runTest {
        assertEquals("no connection", start(checkMs = 200, connectMs = 50, connectFails = true).exceptionOrNull()?.message)
    }

    // MARK: A connection nobody waits for any more

    private fun TestScope.waiting(future: SettableFuture<Connection>) = launch(start = CoroutineStart.UNDISPATCHED) { future.awaitOrClose() }

    /** Cancelled, the phone's library would refuse every later connection of the app: it is let come, and closed. */
    @Test fun aConnectionThatComesInAfterTheWaitEndedIsClosed() = runTest {
        val future = SettableFuture.create<Connection>()
        waiting(future).cancel()
        runCurrent()
        assertFalse("not cancelled", future.isDone)
        future.set(connection)
        assertEquals(1, connection.closed)
    }

    @Test fun aConnectionThatFailsSaysWhy() = runTest {
        val future = SettableFuture.create<Connection>()
        val wait = async { runCatching { future.awaitOrClose() } }
        runCurrent()
        future.setException(IllegalStateException("bindService() returned false"))
        assertEquals("bindService() returned false", wait.await().exceptionOrNull()?.message)
    }

    /** It came in, and before the engine could take it the wait was over: it would have stayed open with nobody to close it. */
    @Test fun aConnectionThatCameInAsTheWaitEndedIsClosed() = runTest {
        val future = SettableFuture.create<Connection>()
        val wait = waiting(future)
        future.set(connection)
        wait.cancel()
        runCurrent()
        assertEquals(1, connection.closed)
    }

    @Test fun aConnectionThatWasWaitedForStaysOpen() = runTest {
        val future = SettableFuture.create<Connection>()
        val wait = waiting(future)
        future.set(connection)
        runCurrent()
        assertTrue(wait.isCompleted && !wait.isCancelled)
        assertEquals(0, connection.closed)
    }
}
