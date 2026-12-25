package us.projectplanner.android.ui.people

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.AuthResult

/** The password key on Manage users' rows (parity A55): only for whom the rulebook offers it, online, one email at a time. */
@OptIn(ExperimentalCoroutinesApi::class)
class ManageUsersResetControllerTest {
    private object Words : RowResetWords {
        override fun sent(email: String) = "sent to $email"
        override fun notSent(why: String) = "not sent: $why"
        override suspend fun offline() = "OFFLINE"
    }

    private val asked = mutableListOf<String>()

    private fun TestScope.start(online: Boolean = true, answer: suspend () -> AuthResult) = ManageUsersResetController(
        backgroundScope, flowOf(setOf("o1", "o2")), { asked += it; answer() }, MutableStateFlow(online), Words, SharingStarted.Eagerly,
    ).also { runCurrent() }

    @Test
    fun theEmailGoesAndTheAlertSaysSo() = runTest {
        val controller = start { AuthResult.Done }
        controller.send("o1", " o1@x.test ")
        runCurrent()
        assertEquals(listOf("o1"), asked)
        assertEquals(RowResetUi(setOf("o1", "o2"), said = "sent to o1@x.test"), controller.ui.value)
        controller.saidShown()
        runCurrent()
        assertNull(controller.ui.value.said)
    }

    @Test
    fun aRefusedEmailOrNoConnectionIsSaid() = runTest {
        var answer: AuthResult = AuthResult.Failed("too many")
        val controller = start { answer }
        controller.send("o1", "o1@x.test")
        runCurrent()
        assertEquals("not sent: too many", controller.ui.value.said)
        answer = AuthResult.Failed("It may be on its way.", unconfirmed = true)
        controller.send("o1", "o1@x.test")
        runCurrent()
        assertEquals("never after \"not sent\"", "It may be on its way.", controller.ui.value.said)
        answer = AuthResult.Offline
        controller.send("o1", "o1@x.test")
        runCurrent()
        assertEquals("OFFLINE", controller.ui.value.said)
    }

    @Test
    fun oneEmailAtATime() = runTest {
        val first = CompletableDeferred<AuthResult>()
        val controller = start { first.await() }
        controller.send("o1", "o1@x.test")
        controller.send("o2", "o2@x.test")
        runCurrent()
        assertEquals("o1", controller.ui.value.sending)
        first.complete(AuthResult.Done)
        runCurrent()
        assertEquals(listOf("o1"), asked)
        assertNull(controller.ui.value.sending)
    }

    @Test
    fun nothingGoesOfflineOrForSomebodyTheRulebookDoesNotOffer() = runTest {
        start(online = false) { AuthResult.Done }.send("o1", "o1@x.test")
        val controller = start { AuthResult.Done }
        controller.send("boss", "boss@x.test")
        controller.send("o1", " ")
        runCurrent()
        assertEquals(emptyList<String>(), asked)
    }
}
