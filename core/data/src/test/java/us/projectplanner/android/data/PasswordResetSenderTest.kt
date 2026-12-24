package us.projectplanner.android.data

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** Forgot password (A3) and More › Reset password (A10): the website's route, as web's hand-off note. Nothing here calls the website. */
class PasswordResetSenderTest {
    private val posted = mutableListOf<String>()
    private val firebase = mutableListOf<String>()
    private val notSent = AuthResult.Failed(AuthRepository.RESET_FAILED)

    private fun sender(answer: PasswordResetAnswer, fallback: AuthResult = AuthResult.Done) =
        PasswordResetSender({ posted += it; answer }) { firebase += it; fallback }

    private suspend fun send(status: Int, body: String) = sender(PasswordResetAnswer.Response(status, body)).send("ollie@example.com")

    @Test fun theWebsiteSendsTheAppsOwnEmail() = runTest {
        assertEquals(AuthResult.Done, sender(PasswordResetAnswer.Response(200, """{"ok":true}""")).send(" Ollie@Example.com "))
        assertEquals(listOf("""{"email":"ollie@example.com","continueUrl":"https://projectplanner.us/login"}"""), posted)
        assertTrue("Firebase sends nothing", firebase.isEmpty())
    }

    @Test fun firebaseSendsItsOwnOnlyWhenTheWebsiteCannotSendAtAll() = runTest {
        val cannotSend = PasswordResetAnswer.Response(503, """{"ok":false,"fallback":"firebase"}""")
        assertEquals(AuthResult.Done, sender(cannotSend).send("ollie@example.com"))
        assertEquals(listOf("ollie@example.com"), firebase)
        // What Firebase answers is what the person is told.
        assertEquals(AuthResult.Offline, sender(cannotSend, fallback = AuthResult.Offline).send("ollie@example.com"))
    }

    @Test fun aRefusalIsToldInTheRoutesOwnWords() = runTest {
        assertEquals(AuthResult.Failed("Please enter a valid email."), send(400, """{"error":"Please enter a valid email."}"""))
        assertEquals(
            AuthResult.Failed("Too many requests. Please try again shortly."),
            send(429, """{"error":"Too many requests. Please try again shortly.","retryAfterSec":60}"""),
        )
        assertEquals(notSent, send(429, ""))
        assertTrue(firebase.isEmpty())
    }

    @Test fun anyOtherFailureIsTodaysMessageAndNoSecondEmail() = runTest {
        assertEquals(notSent, send(503, """{"error":"busy"}"""))
        assertEquals(notSent, send(500, """{"error":"stack trace"}"""))
        assertEquals(notSent, send(404, "<html>"))
        assertEquals(notSent, send(301, ""))
        assertEquals("an answer that does not say it was sent", notSent, send(200, "<html>"))
        assertEquals("the email may be on its way", notSent, sender(PasswordResetAnswer.Unclear).send("ollie@example.com"))
        assertEquals(AuthResult.Offline, sender(PasswordResetAnswer.NoConnection).send("ollie@example.com"))
        assertTrue(firebase.isEmpty())
    }

    /** The phone's HTTP client, faked: what was asked, and the answer or the failure it gives. */
    private class FakeConnection(url: URL, val status: Int = 200, val answer: String = "", val failure: IOException? = null) : HttpURLConnection(url) {
        val sent = ByteArrayOutputStream()
        val headers = mutableMapOf<String, String>()
        var closed = false

        override fun setRequestProperty(key: String, value: String) { headers[key] = value }
        override fun getOutputStream() = sent
        override fun getResponseCode(): Int = failure?.let { throw it } ?: status
        override fun getInputStream(): InputStream = ByteArrayInputStream(answer.toByteArray())
        override fun getErrorStream(): InputStream = getInputStream()
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
    }

    /** Real time ([runBlocking]): the request runs on its own thread, and the test clock would skip its time limit. */
    private suspend fun ask(connection: (URL) -> FakeConnection): Pair<PasswordResetAnswer, FakeConnection> {
        lateinit var used: FakeConnection
        val answer = WebPasswordResetRoute(open = { url -> connection(url).also { used = it } }).post("""{"email":"a@example.com"}""")
        return answer to used
    }

    @Test fun theRequestIsAPlainPostToTheHostThatDoesNotRedirect() = runBlocking {
        val (answer, asked) = ask { FakeConnection(it, 429, """{"error":"later"}""") }
        assertEquals(PasswordResetAnswer.Response(429, """{"error":"later"}"""), answer)
        assertEquals("https://projectplanner.us/api/auth/password-reset", asked.url.toString())
        assertEquals("POST", asked.requestMethod)
        assertEquals("""{"email":"a@example.com"}""", asked.sent.toString("UTF-8"))
        assertEquals("no sign-in token", mapOf("Content-Type" to "application/json"), asked.headers)
        assertFalse(asked.instanceFollowRedirects)
        assertTrue(asked.closed)
    }

    @Test fun aRequestThatNeverLeftIsOfflineAndOneThatBrokeIsUnclear() = runBlocking {
        assertEquals(PasswordResetAnswer.NoConnection, ask { FakeConnection(it, failure = UnknownHostException()) }.first)
        assertEquals(PasswordResetAnswer.Unclear, ask { FakeConnection(it, failure = SocketTimeoutException()) }.first)
    }
}
