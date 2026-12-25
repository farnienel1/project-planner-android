package us.projectplanner.android.data

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.text
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.URL
import java.net.UnknownHostException
import kotlin.coroutines.cancellation.CancellationException

/** What the website's reset route answered. */
sealed interface PasswordResetAnswer {
    data class Response(val status: Int, val body: String) : PasswordResetAnswer

    /** The website could not be reached, so nothing was asked. */
    data object NoConnection : PasswordResetAnswer

    /** No answer, or a broken one: the email may be on its way. */
    data object Unclear : PasswordResetAnswer
}

/** What a reset route says went wrong, in its own words; null when it said nothing (another page answered in its place). */
private fun JsonObject?.routeError(): String? = this?.text("error")?.trim()?.ifEmpty { null }

/** One request to the website's reset route ([WebPasswordResetRoute]; a fake in the tests). */
fun interface PasswordResetRoute {
    suspend fun post(body: String): PasswordResetAnswer
}

/**
 * "Forgot password?" (parity A3) and a person's own "Reset password" in More (A10): the app's own email, sent by the
 * website's route as web's hand-off note `password-reset-email.md` asks of the phone apps. The route answers the same
 * whether or not the account exists. [firebase] sends Firebase's own email, only when the route says it cannot send at
 * all (503 `fallback: "firebase"`): after any other failure the app's email may already be on its way.
 * No Firestore write and no business rule here.
 */
class PasswordResetSender(private val route: PasswordResetRoute, private val firebase: suspend (email: String) -> AuthResult) {
    suspend fun send(email: String): AuthResult {
        val address = email.trim().lowercase()
        val request = JsonObject(mapOf("email" to JsonPrimitive(address), "continueUrl" to JsonPrimitive(CONTINUE_URL)))
        val answer = when (val sent = route.post(request.toString())) {
            is PasswordResetAnswer.Response -> sent
            PasswordResetAnswer.NoConnection -> return AuthResult.Offline
            PasswordResetAnswer.Unclear -> return AuthResult.Failed(UNCONFIRMED, unconfirmed = true)
        }
        val body = runCatching { Json.parseToJsonElement(answer.body) as? JsonObject }.getOrNull()
        return when (answer.status) {
            200 -> if ((body?.get("ok") as? JsonPrimitive)?.booleanOrNull == true) AuthResult.Done else NOT_SENT
            400, 429 -> body.routeError()?.let { AuthResult.Failed(it) } ?: NOT_SENT
            503 -> if (body?.text("fallback") == "firebase") firebase(address) else unanswered(body)
            in 500..599 -> unanswered(body)
            else -> NOT_SENT
        }
    }

    /** A failure of the website's: in the route's own words nothing was sent; without them its host gave up on the route, as [PasswordResetAnswer.Unclear]. */
    private fun unanswered(body: JsonObject?): AuthResult = if (body.routeError() != null) NOT_SENT else AuthResult.Failed(UNCONFIRMED, unconfirmed = true)

    companion object {
        /** Where the email's page leads back to, as the hand-off note gives it; the server picks the path from the email. */
        const val CONTINUE_URL = "https://projectplanner.us/login"

        /** Their own inbox; somebody else's is [StaffPasswordResetSender.UNCONFIRMED]. */
        const val UNCONFIRMED = "The website did not confirm the send, so the email may be on its way. Check your inbox before you try again."

        private val NOT_SENT = AuthResult.Failed(AuthRepository.RESET_FAILED)
    }
}

/**
 * "Send password reset" for somebody else, on Edit user and on a row of Manage users (parity A56, A55): the website's own
 * route for it, as its `userStore.sendPasswordReset`. The website checks that the sender may edit the person, reads the
 * address it has stored for them, writes and sends the app's own email (Firebase's when that fails) and says what came of
 * it, so the phone sends no second one. The iPhone still sends Firebase's own email here.
 * No Firestore write and no business rule here.
 */
class StaffPasswordResetSender(
    /** The sender's Firebase ID token; null when nobody is signed in. */
    private val idToken: suspend () -> String?,
    private val post: suspend (body: String, token: String) -> PasswordResetAnswer,
) {
    suspend fun send(organizationId: String, userId: String): AuthResult {
        val token = try {
            idToken()?.ifBlank { null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: FirebaseNetworkException) {
            return AuthResult.Offline
        } catch (_: Exception) {
            null
        } ?: return NOT_SENT
        val request = JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "userId" to JsonPrimitive(userId)))
        val answer = when (val sent = post(request.toString(), token)) {
            is PasswordResetAnswer.Response -> sent
            PasswordResetAnswer.NoConnection -> return AuthResult.Offline
            PasswordResetAnswer.Unclear -> return AuthResult.Failed(UNCONFIRMED, unconfirmed = true)
        }
        val body = runCatching { Json.parseToJsonElement(answer.body) as? JsonObject }.getOrNull()
        if (answer.status in 200..299) return if ((body?.get("ok") as? JsonPrimitive)?.booleanOrNull == true) AuthResult.Done else NOT_SENT
        // The route's own words, as the website shows them ("You cannot send a password reset to this person.").
        body.routeError()?.let { return AuthResult.Failed(it) }
        // Without them a 5xx is the website's host, which gave up on the route: the email may have gone before that.
        return if (answer.status in 500..599) AuthResult.Failed(UNCONFIRMED, unconfirmed = true) else NOT_SENT
    }

    companion object {
        /** The website's `/api/users/send-password-reset`, on the host that does not redirect. */
        const val ENDPOINT = "https://projectplanner.us/api/users/send-password-reset"

        /**
         * Longer than the website's own steps: it gives the app's email 20 s (`EMAIL_FUNCTION_TIMEOUT_MS`) and only then sends
         * Firebase's, so giving up sooner would call an email that is on its way unsent.
         */
        const val TIMEOUT_MS = 45_000

        /** Said by itself: the email may have gone, and pressing again sends another (as [INVITE_EMAIL_UNCONFIRMED]). */
        const val UNCONFIRMED = "The website did not confirm the send, so the email may be on its way. Ask them to check their inbox before you send it again."

        /** Signed in with [auth], asking the website itself. */
        fun of(auth: FirebaseAuth): StaffPasswordResetSender {
            val route = WebPasswordResetRoute(endpoint = ENDPOINT, timeoutMs = TIMEOUT_MS)
            return StaffPasswordResetSender(
                idToken = { auth.currentUser?.getIdToken(false)?.await()?.token },
                post = { body, token -> route.post(body, token) },
            )
        }

        private val NOT_SENT = AuthResult.Failed(AuthRepository.RESET_FAILED)
    }
}

/**
 * `POST` to one of the website's reset routes ([endpoint]), and the client of its other signed-in routes
 * ([WebComplianceShareWebsite], which reads with [get] too), on the host that does not redirect (as
 * [FirebaseAccountDeletionBackend]: `www.` answers with a redirect), never following one, with one limit for the whole
 * request ([timeoutMs]). [open] is the phone's own HTTP client, a fake in the tests: no test may call the website.
 */
class WebPasswordResetRoute(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val endpoint: String = ENDPOINT,
    private val timeoutMs: Int = TIMEOUT_MS,
) : PasswordResetRoute {
    override suspend fun post(body: String): PasswordResetAnswer = send(body, token = null)

    /** With the sender's sign-in [token], for a route that asks who it is ([StaffPasswordResetSender]). */
    suspend fun post(body: String, token: String): PasswordResetAnswer = send(body, token)

    /** Reads [endpoint] with the reader's sign-in [token]: a `GET`, nothing sent with it. */
    suspend fun get(token: String): PasswordResetAnswer = send(body = null, token)

    private suspend fun send(body: String?, token: String?): PasswordResetAnswer {
        val connection = try {
            open(URL(endpoint))
        } catch (_: IOException) {
            return PasswordResetAnswer.NoConnection
        }
        val work = CoroutineScope(Dispatchers.IO).async { exchange(connection, body, token) }
        return try {
            withTimeoutOrNull(timeoutMs.toLong()) { work.await() } ?: PasswordResetAnswer.Unclear
        } finally {
            work.cancel()
            connection.disconnect()
        }
    }

    private fun exchange(connection: HttpURLConnection, body: String?, token: String?): PasswordResetAnswer = try {
        connection.requestMethod = if (body == null) "GET" else "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = timeoutMs
        connection.useCaches = false
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            connection.doOutput = true
            // Not kept for a second try: the phone's own client would post it again by itself when a connection breaks, and that is a second email.
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(bytes) }
        }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        PasswordResetAnswer.Response(status, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
    } catch (_: UnknownHostException) {
        PasswordResetAnswer.NoConnection
    } catch (_: ConnectException) {
        PasswordResetAnswer.NoConnection
    } catch (_: NoRouteToHostException) {
        PasswordResetAnswer.NoConnection
    } catch (_: IOException) {
        PasswordResetAnswer.Unclear
    }

    companion object {
        /** The public route, on the host web's hand-off note names for the phone apps: no sign-in token. */
        const val ENDPOINT = "https://projectplanner.us/api/auth/password-reset"

        /** As the app's other requests to the website. */
        const val TIMEOUT_MS = 20_000
    }
}
