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
        backgroundScope, flowOf(setOf("o1", "o2")), { asked += it; answer() }, flowOf(setOf("p1")), { person, _ -> assertEquals("p1", person.id); signedUp += person.email; signUp() }, MutableStateFlow(online), Words, SharingStarted.Eagerly,
    ).also { runCurrent() }

    /** The key, then "Send email" on its question. */
    private fun ManageUsersResetController.touchAndSend(id: String, email: String, name: String) {
        ask(id, email, name)
        answerYes()
    }

    /** One touch sends nothing (owner, 31 Dec 2026): it asks, with the name and the address, and only "Send email" sends, once. */
    @Test
    fun theKeyAsksAndOnlySendEmailSends() = runTest {
        val online = MutableStateFlow(true)
        val controller = ManageUsersResetController(backgroundScope, flowOf(setOf("o1")), { asked += it; AuthResult.Done }, flowOf(emptySet()), { _, _ -> error("not the envelope") }, online, Words, SharingStarted.Eagerly)
        runCurrent()
        controller.answerYes()
        controller.ask("o1", " o1@x.test ", " Ollie ")
        runCurrent()
        assertEquals(RowResetAsk("o1", "o1@x.test", "Ollie"), controller.ui.value.asking)
        controller.dontAsk()
        controller.answerYes()
        runCurrent()
        assertNull(controller.ui.value.asking)
        assertEquals("nothing goes without a yes", emptyList<String>(), asked)

        // Without a signal nothing goes and the question stays.
        controller.ask("o1", "o1@x.test", "Ollie")
        online.value = false
        controller.answerYes()
        runCurrent()
        assertEquals(RowResetAsk("o1", "o1@x.test", "Ollie"), controller.ui.value.asking)
        online.value = true
        controller.answerYes()
        controller.answerYes()
        runCurrent()
        assertEquals("a second tap sends nothing", listOf("o1"), asked)
        assertEquals("sent to o1@x.test", controller.ui.value.said)
        assertNull(controller.ui.value.asking)

        // Nobody's name is their address twice.
        for (name in listOf("", "o1@x.test")) {
            controller.ask("o1", "o1@x.test", name)
            runCurrent()
            assertEquals(RowResetAsk("o1", "o1@x.test", ""), controller.ui.value.asking)
        }
        // No question for an email that could not go.
        controller.dontAsk()
        controller.ask("boss", "boss@x.test", "Bea Boss")
        controller.ask("o1", " ", "Ollie")
        online.value = false
        controller.ask("o1", "o1@x.test", "Ollie")
        runCurrent()
        assertNull(controller.ui.value.asking)
    }

    /** The key goes while its question is up (a colleague deleted them): the question goes too, and does not come back by itself. */
    @Test
    fun theQuestionGoesWithItsKey() = runTest {
        val offered = MutableStateFlow(setOf("o1", "o2"))
        val controller = ManageUsersResetController(backgroundScope, offered, { asked += it; AuthResult.Done }, flowOf(emptySet()), { _, _ -> error("not the envelope") }, MutableStateFlow(true), Words, SharingStarted.Eagerly)
        runCurrent()
        controller.ask("o1", "o1@x.test", "Ollie")
        runCurrent()
        offered.value = setOf("o1")
        runCurrent()
        assertEquals("somebody else's key", "o1", controller.ui.value.asking?.id)
        offered.value = setOf("o2")
        runCurrent()
        assertNull(controller.ui.value.asking)
        offered.value = setOf("o1", "o2")
        runCurrent()
        assertNull("never by itself", controller.ui.value.asking)
        controller.answerYes()
        runCurrent()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun theEmailGoesAndTheAlertSaysSo() = runTest {
        val controller = start { AuthResult.Done }
        controller.touchAndSend("o1", " o1@x.test ", "Ollie")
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
        controller.touchAndSend("o1", "o1@x.test", "Ollie")
        runCurrent()
        assertEquals("not sent: too many", controller.ui.value.said)
        answer = AuthResult.Failed("It may be on its way.", unconfirmed = true)
        controller.touchAndSend("o1", "o1@x.test", "Ollie")
        runCurrent()
        assertEquals("never after \"not sent\"", "It may be on its way.", controller.ui.value.said)
        answer = AuthResult.Offline
        controller.touchAndSend("o1", "o1@x.test", "Ollie")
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
        controller.touchAndSend("p1", "p1@x.test", "Pat Lee")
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
        controller.touchAndSend("o1", "o1@x.test", "Ollie")
        runCurrent()
        assertEquals("p1", controller.ui.value.sending)
        first.complete(SignUpEmailResult.Sent)
        runCurrent()
        assertNull(controller.ui.value.sending)
        assertEquals(emptyList<String>(), asked)
        assertEquals("a second tap sends nothing", listOf("p1@x.test"), signedUp)
    }

    /**
     * Manage users closed before the answer ("closed": Back, which its view model outlives; "session over": signed out). A failure
     * is told over the page the person is on, with whose it was, unless a later ask tells it; nothing waits for the next visit.
     */
    @Test
    fun anEmailThatFailsAfterThePageIsClosedIsToldOnceWithWhoseItWas() = runTest {
        for (passwordReset in listOf(false, true)) {
            val why = if (passwordReset) "not sent: 500" else "sign-up not sent: 500"
            for (case in listOf("closed", "session over", "open", "opened again", "sent", "asked again", "asked again over it")) {
                if (passwordReset && case.startsWith("asked again")) continue
                val hold = CompletableDeferred<Unit>()
                val late = mutableListOf<Triple<String, String, Boolean>>()
                val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
                var open = true
                val controller = ManageUsersResetController(
                    scope, flowOf(setOf("o1")), { hold.await(); if (case == "sent") AuthResult.Done else AuthResult.Failed("500") }, flowOf(setOf("p1")),
                    { _, passedOn ->
                        hold.await()
                        if (case.startsWith("asked again")) passedOn()
                        if (case == "sent") SignUpEmailResult.Sent else SignUpEmailResult.NotSent("500")
                    },
                    MutableStateFlow(true), Words, SharingStarted.Eagerly,
                    pageOpen = { open }, late = { person, said, reset -> late += Triple(person, said, reset) },
                )
                runCurrent()
                if (passwordReset) controller.touchAndSend("o1", "o1@x.test", "Ollie") else controller.resendSignUp("p1", "p1@x.test", "Pat Lee")
                runCurrent()
                open = case == "open" || case == "asked again over it"
                if (case == "session over") scope.cancel()
                runCurrent()
                if (case == "opened again") open = true
                hold.complete(Unit)
                runCurrent()
                val told = Triple(if (passwordReset) "Ollie" else "Pat Lee", why, passwordReset)
                assertEquals("$case $passwordReset", if (case == "closed" || case == "session over") listOf(told) else emptyList<Triple<String, String, Boolean>>(), late)
                assertEquals("$case $passwordReset", if (case == "open" || case == "opened again") why else null, controller.ui.value.said)
                if (case != "session over") assertNull("$case $passwordReset", controller.ui.value.sending)
                scope.cancel()
            }
        }
    }

    /** Somebody without a name: a reset that fails after the page is closed is told with their address. */
    @Test
    fun aLateFailureOfSomebodyWithoutANameSaysTheirAddress() = runTest {
        val late = mutableListOf<String>()
        val controller = ManageUsersResetController(
            backgroundScope, flowOf(setOf("o1")), { AuthResult.Failed("500") }, flowOf(emptySet()), { _, _ -> error("not the envelope") }, MutableStateFlow(true), Words, SharingStarted.Eagerly,
            pageOpen = { false }, late = { person, _, _ -> late += person },
        )
        runCurrent()
        controller.touchAndSend("o1", "o1@x.test", "o1@x.test")
        runCurrent()
        assertEquals(listOf("o1@x.test"), late)
    }

    @Test
    fun oneEmailAtATime() = runTest {
        val first = CompletableDeferred<AuthResult>()
        val controller = start { first.await() }
        controller.touchAndSend("o1", "o1@x.test", "Ollie")
        controller.touchAndSend("o2", "o2@x.test", "Olga")
        runCurrent()
        assertEquals("o1", controller.ui.value.sending)
        first.complete(AuthResult.Done)
        runCurrent()
        assertEquals(listOf("o1"), asked)
        assertNull(controller.ui.value.sending)
    }

    @Test
    fun nothingGoesOfflineOrForSomebodyTheRulebookDoesNotOffer() = runTest {
        start(online = false) { AuthResult.Done }.touchAndSend("o1", "o1@x.test", "Ollie")
        val controller = start { AuthResult.Done }
        controller.touchAndSend("boss", "boss@x.test", "Bea Boss")
        controller.touchAndSend("o1", " ", "Ollie")
        start(online = false).resendSignUp("p1", "p1@x.test", "Pat Lee")
        runCurrent()
        assertEquals(emptyList<String>(), asked + signedUp)
    }
}
