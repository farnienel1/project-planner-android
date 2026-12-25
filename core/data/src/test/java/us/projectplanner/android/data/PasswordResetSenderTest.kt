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
        assertEquals(AuthResult.Offline, sender(PasswordResetAnswer.NoConnection).send("ollie@example.com"))
        assertTrue(firebase.isEmpty())
    }

    /** No answer in time, or a broken one: it may have gone, so it is never called unsent, and Firebase sends no second one. */
    @Test fun anEmailTheWebsiteDidNotConfirmIsNotCalledUnsent() = runTest {
        val unconfirmed = AuthResult.Failed(PasswordResetSender.UNCONFIRMED, unconfirmed = true)
        assertEquals(unconfirmed, sender(PasswordResetAnswer.Unclear).send("ollie@example.com"))
        // The website's host gave up on the route: no words of the route's own.
        for (status in listOf(500, 502, 503, 504)) for (page in listOf("", "<html>", """{"errorMessage":"Task timed out"}""")) assertEquals("$status $page", unconfirmed, send(status, page))
        assertTrue(firebase.isEmpty())
    }

    private val tokens = mutableListOf<String>()

    private suspend fun staffReset(answer: PasswordResetAnswer, idToken: suspend () -> String? = { "token-1" }) =
        StaffPasswordResetSender(idToken) { body, token -> posted += body; tokens += token; answer }.send("org-1", "u-1")

    /** Somebody else's password (Edit user, Manage users): the website is told who, never which address. */
    @Test fun somebodyElsesResetIsAskedOfTheWebsiteByTheirId() = runTest {
        assertEquals(AuthResult.Done, staffReset(PasswordResetAnswer.Response(200, """{"ok":true}""")))
        assertEquals(listOf("""{"organizationId":"org-1","userId":"u-1"}""") to listOf("token-1"), posted to tokens)
    }

    @Test fun somebodyElsesResetSaysWhatTheWebsiteSaid() = runTest {
        assertEquals(
            AuthResult.Failed("You cannot send a password reset to this person."),
            staffReset(PasswordResetAnswer.Response(403, """{"error":"You cannot send a password reset to this person."}""")),
        )
        assertEquals(
            AuthResult.Failed("Could not send the password reset email. Try again."),
            staffReset(PasswordResetAnswer.Response(502, """{"error":"Could not send the password reset email. Try again."}""")),
        )
        assertEquals(notSent, staffReset(PasswordResetAnswer.Response(404, "<html>")))
        assertEquals("an answer that does not say it was sent", notSent, staffReset(PasswordResetAnswer.Response(200, "<html>")))
        assertEquals(AuthResult.Offline, staffReset(PasswordResetAnswer.NoConnection))
    }

    /** No answer in time, or a broken one: the email may have gone, so it is never called unsent. */
    @Test fun aResetTheWebsiteDidNotConfirmIsNotCalledUnsent() = runTest {
        val unconfirmed = AuthResult.Failed(StaffPasswordResetSender.UNCONFIRMED, unconfirmed = true)
        assertEquals(unconfirmed, staffReset(PasswordResetAnswer.Unclear))
        // The website's host gave up on the route: no words of the route's own.
        for (status in listOf(500, 502, 503, 504)) assertEquals("$status", unconfirmed, staffReset(PasswordResetAnswer.Response(status, "<html>")))
    }

    @Test fun withoutASignInNothingIsAsked() = runTest {
        assertEquals(notSent, staffReset(PasswordResetAnswer.Response(200, """{"ok":true}""")) { null })
        assertEquals(notSent, staffReset(PasswordResetAnswer.Response(200, """{"ok":true}""")) { throw IllegalStateException("no user") })
        assertTrue(posted.isEmpty())
    }

    /** The phone's HTTP client, faked: what was asked, and the answer or the failure it gives. */
    private class FakeConnection(url: URL, val status: Int = 200, val answer: String = "", val failure: IOException? = null) : HttpURLConnection(url) {
        val sent = ByteArrayOutputStream()
        val headers = mutableMapOf<String, String>()
        var closed = false

        /** The length the body is sent with, once: a body kept for a second try has none (-1). */
        val fixedLength get() = fixedContentLength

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
        assertEquals("never posted twice by the phone's own client", asked.sent.size(), asked.fixedLength)
        assertEquals("no sign-in token", mapOf("Content-Type" to "application/json"), asked.headers)
        assertFalse(asked.instanceFollowRedirects)
        assertTrue(asked.closed)
    }

    @Test fun aStaffResetGoesToItsOwnRouteWithTheSignInToken() = runBlocking {
        lateinit var used: FakeConnection
        val route = WebPasswordResetRoute(open = { url -> FakeConnection(url, 200, """{"ok":true}""").also { used = it } }, endpoint = StaffPasswordResetSender.ENDPOINT, timeoutMs = StaffPasswordResetSender.TIMEOUT_MS)
        assertEquals(PasswordResetAnswer.Response(200, """{"ok":true}"""), route.post("""{"userId":"u-1"}""", "token-1"))
        assertEquals("https://projectplanner.us/api/users/send-password-reset", used.url.toString())
        assertEquals(mapOf("Content-Type" to "application/json", "Authorization" to "Bearer token-1"), used.headers)
        assertFalse(used.instanceFollowRedirects)
        assertEquals("the website gives its own email 20 s, then sends Firebase's", 45_000, used.readTimeout)
    }

    /** The same client reads from the website for the insurance share links ([WebComplianceShareWebsite]). */
    @Test fun aReadIsAPlainGetWithTheSignInTokenAndNothingSent() = runBlocking {
        lateinit var used: FakeConnection
        val route = WebPasswordResetRoute(open = { url -> FakeConnection(url, 200, """{"links":[]}""").also { used = it } }, endpoint = "https://projectplanner.us/api/compliance/share-links?organizationId=org-1")
        assertEquals(PasswordResetAnswer.Response(200, """{"links":[]}"""), route.get("token-1"))
        assertEquals("GET", used.requestMethod)
        assertEquals("organizationId=org-1", used.url.query)
        assertEquals(mapOf("Authorization" to "Bearer token-1"), used.headers)
        assertEquals(0, used.sent.size())
        assertFalse(used.doOutput)
        assertFalse(used.instanceFollowRedirects)
        assertTrue(used.closed)
    }

    @Test fun aRequestThatNeverLeftIsOfflineAndOneThatBrokeIsUnclear() = runBlocking {
        assertEquals(PasswordResetAnswer.NoConnection, ask { FakeConnection(it, failure = UnknownHostException()) }.first)
        assertEquals(PasswordResetAnswer.Unclear, ask { FakeConnection(it, failure = SocketTimeoutException()) }.first)
    }
}
