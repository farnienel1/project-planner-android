package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/*
 * Delete my account is sent once at a time, outside the page's scope (review of PR #60): leaving the page and coming
 * back while the first press is still being sent cannot send it again, and the clean-up after a 200 runs even if the
 * page's scope has gone. The canned word copies web lib/canonical `ORGANIZATION_DELETE_CONFIRMATION`.
 */
class AccountDeletionRunnerTest {
    /** A backend whose POST waits until the test answers it. */
    private class SlowBackend : AccountDeletionBackend {
        val posts = mutableListOf<CompletableDeferred<DeletionHttpAnswer>>()
        override suspend fun checkPassword(password: String): DeletionPasswordCheck = DeletionPasswordCheck.Accepted("u1")
        override suspend fun idToken(): String? = "token-1"
        override suspend fun post(token: String, body: String): DeletionHttpAnswer =
            CompletableDeferred<DeletionHttpAnswer>().also { posts += it }.await()
    }

    private val backend = SlowBackend()
    private val deleter = AccountDeleter(CannedEngine(mapOf("ORGANIZATION_DELETE_CONFIRMATION" to { _ -> JsonPrimitive("DELETE") })), backend)
    private val events = mutableListOf<String>()

    private fun TestScope.runner() = AccountDeletionRunner(
        deleter,
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
    ) { events += "cleared and signed out" }

    private fun AccountDeletionRunner.press(): Boolean =
        send("u1", "DELETE", "secret-1", emptyList(), emptyMap()) { events += "outcome $it (deleting=${deleting.value})" }

    @Test fun aSecondPressWhileTheFirstIsBeingSentSendsNothing() = runTest {
        val runner = runner()
        assertTrue(runner.press())
        advanceUntilIdle()
        assertTrue(runner.deleting.value)
        // The page was left and opened again: its new form still shows "Deleting…" and a press is refused.
        assertFalse(runner.press())
        advanceUntilIdle()
        assertEquals(1, backend.posts.size)

        backend.posts.single().complete(DeletionHttpAnswer.Response(403, """{"error":"The owner account cannot be deleted."}"""))
        advanceUntilIdle()
        assertFalse(runner.deleting.value)
        assertEquals(listOf("outcome Refused(message=The owner account cannot be deleted.) (deleting=true)"), events)

        // Answered: the next press is sent.
        assertTrue(runner.press())
        advanceUntilIdle()
        assertEquals(2, backend.posts.size)
    }

    @Test fun theCleanUpAfterADeleteRunsEvenWhenThePageHasGone() = runTest {
        val runner = runner()
        val page = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        page.cancel() // the gate's view models were cleared while "Deleting…" showed
        assertTrue(runner.press())
        advanceUntilIdle()
        backend.posts.single().complete(DeletionHttpAnswer.Response(200, """{"ok":true}"""))
        advanceUntilIdle()
        assertEquals(listOf("cleared and signed out", "outcome Deleted (deleting=true)"), events)
        assertFalse(runner.deleting.value)
    }

    @Test fun aRefusalDoesNotSignOut() = runTest {
        val runner = runner()
        runner.press()
        advanceUntilIdle()
        backend.posts.single().complete(DeletionHttpAnswer.TimedOut)
        advanceUntilIdle()
        assertEquals(listOf("outcome Refused(message=${AccountDeleter.TIMED_OUT}) (deleting=true)"), events)
    }
}
