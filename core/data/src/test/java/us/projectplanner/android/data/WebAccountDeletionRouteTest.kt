package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Delete my account's request (A22), with the App Check token (P149). Nothing here calls the website. Real time
 * ([runBlocking]): the request runs on its own thread, and the test clock would skip its time limit.
 */
class WebAccountDeletionRouteTest {
    /** The phone's HTTP client, faked: what was asked, and the answer or the failure it gives. */
    private class FakeConnection(url: URL, val failure: IOException?) : HttpURLConnection(url) {
        val sent = ByteArrayOutputStream()
        val headers = mutableMapOf<String, String>()
        var closed = false

        override fun setRequestProperty(key: String, value: String) { headers[key] = value }
        override fun getOutputStream() = sent
        override fun getResponseCode(): Int = failure?.let { throw it } ?: 200
        override fun getInputStream(): InputStream = ByteArrayInputStream(OK.toByteArray())
        override fun getErrorStream(): InputStream = getInputStream()
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
    }

    private var asked: FakeConnection? = null

    private fun route(failure: IOException? = null, appCheckWaitMs: Long = 5_000, appCheckToken: suspend () -> String?) =
        WebAccountDeletionRoute({ url -> FakeConnection(url, failure).also { asked = it } }, appCheckWaitMs, appCheckToken)

    private val withoutAppCheck = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer id-token")

    @Test fun theAppCheckTokenGoesWithTheRequest() = runBlocking {
        assertEquals(DeletionHttpAnswer.Response(200, OK), route { "app-check" }.post("id-token", BODY))
        val request = checkNotNull(asked)
        assertEquals("https://projectplanner.us/api/account/delete", request.url.toString())
        assertEquals("POST", request.requestMethod)
        assertEquals(BODY, request.sent.toString("UTF-8"))
        assertEquals(withoutAppCheck + ("X-Firebase-AppCheck" to "app-check"), request.headers)
        assertFalse(request.instanceFollowRedirects)
        assertTrue(request.closed)
    }

    @Test fun theRequestGoesWithoutOneThatDoesNotCome() = runBlocking {
        val none = listOf<suspend () -> String?>(
            { null }, { " " }, { throw IllegalStateException("App Check is not set up") },
            // Firebase gave the token up: not this request being cancelled.
            { throw CancellationException("given up") },
        )
        for (token in none) {
            assertEquals(DeletionHttpAnswer.Response(200, OK), route(appCheckToken = token).post("id-token", BODY))
            assertEquals(withoutAppCheck, checkNotNull(asked).headers)
        }
    }

    /** Without the limit on the wait, "Deleting…" would stay up for ever with nothing sent. */
    @Test fun aTokenThatNeverComesHoldsTheRequestUpOnlyForTheWait() = runBlocking {
        val answer = withTimeoutOrNull(10_000) { route(appCheckWaitMs = 50) { awaitCancellation() }.post("id-token", BODY) }
        assertEquals(DeletionHttpAnswer.Response(200, OK), answer)
        assertEquals(withoutAppCheck, checkNotNull(asked).headers)
    }

    @Test fun aRequestCancelledWhileWaitingForTheTokenIsNeverSent() = runBlocking {
        val request = launch(start = CoroutineStart.UNDISPATCHED) { route { awaitCancellation() }.post("id-token", BODY) }
        request.cancelAndJoin()
        assertNull(asked)
    }

    @Test fun aRequestThatBrokeSaysHow() = runBlocking {
        assertEquals(DeletionHttpAnswer.TimedOut, route(SocketTimeoutException()) { null }.post("id-token", BODY))
        assertEquals(DeletionHttpAnswer.Failed, route(IOException()) { null }.post("id-token", BODY))
    }

    private companion object {
        const val BODY = """{"confirmation":"DELETE"}"""
        const val OK = """{"ok":true}"""
    }
}
