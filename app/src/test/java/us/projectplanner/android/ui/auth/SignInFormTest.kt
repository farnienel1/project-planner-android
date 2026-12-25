package us.projectplanner.android.ui.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.AuthResult
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** The sign-in and reset pages' model. The rulebook's words here are stand-ins, so a sentence kept in Kotlin would show. */
@OptIn(ExperimentalCoroutinesApi::class)
class SignInFormTest {
    private class Engine(var silent: Boolean = false) : RulebookEngine {
        val memoised = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (memo) memoised += function
            return answer(function, args)
        }

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (silent) return RuleAnswer.NoAnswer("silent")
            val value: JsonElement = when (function) {
                "signInFormMessages" -> {
                    val form = args[0].jsonObject
                    JsonArray(listOf("email", "password").filter { (form[it] as JsonPrimitive).content.isBlank() }.map { JsonPrimitive("rulebook: no $it") })
                }
                "signInEmailMessage" -> if ((args[0] as JsonPrimitive).content.isBlank()) JsonPrimitive("rulebook: no email") else JsonNull
                "OFFLINE_ONLINE_ONLY_MESSAGE" -> JsonPrimitive("rulebook: offline")
                else -> return RuleAnswer.NoAnswer("not canned")
            }
            return RuleAnswer.Value(value)
        }
    }

    private class Auth : SignInAuth {
        val signIns = mutableListOf<Pair<String, String>>()
        val resets = mutableListOf<String>()
        var result: AuthResult = AuthResult.Done
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun signIn(email: String, password: String): AuthResult {
            signIns += email to password
            hold?.await()
            return result
        }
        override suspend fun sendPasswordReset(email: String): AuthResult {
            resets += email
            hold?.await()
            return result
        }
    }

    private class Moments : SignInMoments {
        val said = mutableListOf<String>()
        override fun starting() { said += "starting" }
        override fun failed() { said += "failed" }
        override fun signedIn() { said += "signedIn" }
    }

    private val engine = Engine()
    private val auth = Auth()
    private val moments = Moments()
    private val online = MutableStateFlow(true)
    private val notice = SignedOutNotice()

    private fun TestScope.form() = SignInForm(engine, auth, moments, online, backgroundScope, notice)
    private fun test(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher(), testBody = body)

    @Test fun signInIsBrightOnlyWhenTheRulebookHasNothingToSay() = test {
        val form = form()
        form.onEmail("sam@example.test")
        assertFalse(form.ui.value.ready)
        form.onPassword("secret")
        assertTrue(form.ui.value.ready)
        form.onPassword("")
        assertFalse(form.ui.value.ready)
        assertEquals("What is typed must stay out of the engine's cache", emptyList<String>(), engine.memoised)
    }

    @Test fun anEmptyFormShowsTheRulebooksMessagesOneALineAndSendsNothing() = test {
        val form = form()
        form.signIn()
        assertEquals("rulebook: no email\nrulebook: no password", form.ui.value.error)
        assertFalse(form.ui.value.busy)
        assertTrue(auth.signIns.isEmpty() && moments.said.isEmpty())
        form.onEmail("s")
        assertNull("Typing clears the message", form.ui.value.error)
    }

    @Test fun aFilledFormSignsInAndStartsEmptyNextTime() = test {
        val form = form()
        form.onEmail("sam@example.test")
        form.onPassword("secret")
        auth.hold = CompletableDeferred()
        form.signIn()
        assertTrue(form.ui.value.busy)
        form.signIn()
        auth.hold!!.complete(Unit)
        assertEquals("One press at a time", listOf("sam@example.test" to "secret"), auth.signIns)
        assertEquals(listOf("starting", "signedIn"), moments.said)
        assertEquals(SignInUi(), form.ui.value)
    }

    @Test fun aRefusalKeepsWhatWasTypedAndLetsTheAppLockGo() = test {
        val form = form()
        form.onEmail("sam@example.test")
        form.onPassword("secret")
        auth.result = AuthResult.Failed("This account does not exist.")
        form.signIn()
        assertEquals("This account does not exist.", form.ui.value.error)
        assertEquals("secret", form.ui.value.password)
        assertFalse(form.ui.value.busy)
        assertEquals(listOf("starting", "failed"), moments.said)
        auth.result = AuthResult.Offline
        form.signIn()
        assertEquals("rulebook: offline", form.ui.value.error)
    }

    @Test fun withNoInternetSignInIsOffWithTheRulebooksSentence() = test {
        online.value = false
        val form = form()
        assertEquals("rulebook: offline", form.ui.value.offlineMessage)
        // The keyboard's Done still reaches signIn(): iOS says the same sentence above the button, before any check.
        form.signIn()
        assertEquals("rulebook: offline", form.ui.value.error)
        assertTrue(auth.signIns.isEmpty())
        online.value = true
        assertNull(form.ui.value.offlineMessage)
    }

    @Test fun whyTheAppSignedThePersonOutIsShownUntilSomethingIsTyped() = test {
        val form = form()
        form.onEmail("sam@example.test")
        form.onPassword("secret")
        // The locked company is found while the sign-in is still answering: its words stay, not an empty form's.
        auth.hold = CompletableDeferred()
        form.signIn()
        notice.say("Call the office.")
        auth.hold!!.complete(Unit)
        assertEquals("Call the office.", form.ui.value.error)
        form.onEmail("s")
        assertNull(form.ui.value.error)
        assertNull("Not shown again by a later visit", notice.message.value)
        notice.say("Your session has expired.")
        assertEquals("Your session has expired.", form.ui.value.error)
    }

    @Test fun withNoAnswerFromTheRulebookNothingIsSent() = test {
        engine.silent = true
        val form = form()
        form.onEmail("sam@example.test")
        form.onPassword("secret")
        assertFalse(form.ui.value.ready)
        form.signIn()
        assertEquals("Couldn't load the rules — try again", form.ui.value.error)
        form.sendReset("sam@example.test")
        assertEquals("Couldn't load the rules — try again", form.reset.value.error)
        assertTrue(auth.signIns.isEmpty() && auth.resets.isEmpty())
    }

    @Test fun theResetLinkIsSentOnlyForAnEmailTheRulebookAccepts() = test {
        val form = form()
        form.sendReset(" ")
        assertEquals("rulebook: no email", form.reset.value.error)
        assertTrue(auth.resets.isEmpty())
        form.sendReset(" sam@example.test ")
        assertEquals(ResetUi(sentTo = "sam@example.test"), form.reset.value)
    }

    /** No answer in time: the email may be on its way. The page says just that, and the link can be asked for again. */
    @Test fun aResetTheWebsiteDidNotConfirmIsSaidAsItIs() = test {
        val form = form()
        auth.result = AuthResult.Failed("It may be on its way.", unconfirmed = true)
        form.sendReset("sam@example.test")
        assertEquals(ResetUi(error = "It may be on its way."), form.reset.value)
    }

    @Test fun aSendStillRunningWhenThePageIsOpenedAgainIsDropped() = test {
        val form = form()
        auth.hold = CompletableDeferred()
        form.sendReset("sam@example.test")
        assertTrue(form.reset.value.busy)
        form.startReset()
        auth.hold!!.complete(Unit)
        assertEquals(ResetUi(), form.reset.value)
    }
}
