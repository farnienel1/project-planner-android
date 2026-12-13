package us.projectplanner.android.data.write

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Known issue #128: a held save's late answer is worked out once, and [ServerConfirmation.following] runs it at once. */
class ServerConfirmationTest {
    @Test fun theAnswerIsWorkedOutOnceAndKept() = runTest {
        var runs = 0
        val c = ServerConfirmation { runs++; "Saved" }
        assertEquals("Saved", c.outcome())
        assertEquals("Saved", c.outcome())
        assertEquals(1, runs)
    }

    @Test fun followingRunsTheAnswerWithoutAPageWaitingForIt() = runTest {
        val late = LateServerAnswer()
        val cleaned = CompletableDeferred<Unit>()
        val c = ServerConfirmation.following(backgroundScope) { late.await().also { cleaned.complete(Unit) } }
        runCurrent()
        assertFalse(cleaned.isCompleted)
        late.onSettled(null)
        runCurrent()
        assertEquals(true, cleaned.isCompleted)
        val first = async { c.outcome() }
        assertEquals(null, first.await())
    }
}
