package us.projectplanner.android.ui.people

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.AuthResult
import us.projectplanner.android.data.SignUpEmailResult

/** The password key on Manage users' rows (parity A55): only for whom the rulebook offers it, online, one email at a time. */
@OptIn(ExperimentalCoroutinesApi::class)
class ManageUsersResetControllerTest {
    private object Words : RowResetWords {
        override fun sent(email: String) = "sent to $email"
        override fun notSent(why: String) = "not sent: $why"
        override fun signUpSent(email: String) = "sign-up sent to $email"
        override fun signUpNotSent(why: String) = "sign-up not sent: $why"
        override val signUpUnconfirmed = "MAY HAVE GONE"
        override val rules = "RULES"
        override suspend fun offline() = "OFFLINE"
    }

    private val asked = mutableListOf<String>()

    private val signedUp = mutableListOf<String>()

    private fun TestScope.start(online: Boolean = true, signUp: suspend () -> SignUpEmailResult = { SignUpEmailResult.Sent }, answer: suspend () -> AuthResult = { AuthResult.Done }) = ManageUsersResetController(
        backgroundScope, flowOf(setOf("o1", "o2")), { asked += it; answer() }, flowOf(setOf("p1")), { email, _ -> signedUp += email; signUp() }, MutableStateFlow(online), Words, SharingStarted.Eagerly,
    ).also { runCurrent() }

    @Test
    fun theEmailGoesAndTheAlertSaysSo() = runTest {
        val controller = start { AuthResult.Done }
        controller.send("o1", " o1@x.test ")
        runCurrent()
        assertEquals(listOf("o1"), asked)
        assertEquals(RowResetUi(setOf("o1", "o2"), said = "sent to o1@x.test", signUpOffered = setOf("p1")), controller.ui.value)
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

    /** The envelope (known issue #685): only for whom it is offered, each answer in its own words. */
    @Test
    fun theSignUpEmailGoesAgainAndTheAlertSaysWhatCameOfIt() = runTest {
        var answer: SignUpEmailResult = SignUpEmailResult.Sent
        val controller = start(signUp = { answer })
        for ((result, said) in listOf(
            SignUpEmailResult.Sent to "sign-up sent to p1@x.test",
            SignUpEmailResult.NotSent("500") to "sign-up not sent: 500",
            SignUpEmailResult.Unconfirmed to "MAY HAVE GONE",
            SignUpEmailResult.NoInvitation("NO OPEN INVITATION") to "NO OPEN INVITATION",
            SignUpEmailResult.RulesUnavailable to "RULES",
            SignUpEmailResult.Offline to "OFFLINE",
        )) {
            answer = result
            controller.resendSignUp("p1", " p1@x.test ", "Pat Lee")
            runCurrent()
            assertEquals(said, controller.ui.value.said)
        }
        assertEquals(List(6) { "p1@x.test" }, signedUp)
        controller.resendSignUp("o1", "o1@x.test", "Ollie")
        controller.send("p1", "p1@x.test")
        runCurrent()
        assertEquals("never the other's email", 6 to 0, signedUp.size to asked.size)
    }

    /** One email at a time, whichever of the two it is. */
    @Test
    fun noOtherEmailGoesWhileASignUpEmailIsOnItsWay() = runTest {
        val first = CompletableDeferred<SignUpEmailResult>()
        val controller = start(signUp = { first.await() })
        controller.resendSignUp("p1", "p1@x.test", "Pat Lee")
        controller.resendSignUp("p1", "p1@x.test", "Pat Lee")
        controller.send("o1", "o1@x.test")
        runCurrent()
        assertEquals("p1", controller.ui.value.sending)
        first.complete(SignUpEmailResult.Sent)
        runCurrent()
        assertNull(controller.ui.value.sending)
        assertEquals(emptyList<String>(), asked)
        assertEquals("a second tap sends nothing", listOf("p1@x.test"), signedUp)
    }

    /** Manage users closed before the answer: a failure is told over the page the person is on, unless a later ask tells it. */
    @Test
    fun aSignUpEmailThatFailsAfterThePageIsClosedIsToldWithWhoseItWas() = runTest {
        val failed = SignUpEmailResult.NotSent("500")
        for ((case, result) in listOf("closed" to failed, "open" to failed, "asked again" to failed, "sent" to SignUpEmailResult.Sent)) {
            val hold = CompletableDeferred<Unit>()
            val late = mutableListOf<Pair<String, String>>()
            val page = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
            val controller = ManageUsersResetController(
                page, flowOf(emptySet()), { AuthResult.Done }, flowOf(setOf("p1")),
                { _, passedOn -> hold.await(); if (case == "asked again") passedOn(); result },
                MutableStateFlow(true), Words, SharingStarted.Eagerly, late = { person, why -> late += person to why },
            )
            runCurrent()
            controller.resendSignUp("p1", "p1@x.test", "Pat Lee")
            runCurrent()
            if (case != "open") page.cancel()
            runCurrent()
            hold.complete(Unit)
            runCurrent()
            assertEquals(case, if (case == "closed") listOf("Pat Lee" to "sign-up not sent: 500") else emptyList<Pair<String, String>>(), late)
            if (case == "open") assertEquals("sign-up not sent: 500", controller.ui.value.said)
            page.cancel()
        }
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
        start(online = false).resendSignUp("p1", "p1@x.test", "Pat Lee")
        runCurrent()
        assertEquals(emptyList<String>(), asked + signedUp)
    }
}
