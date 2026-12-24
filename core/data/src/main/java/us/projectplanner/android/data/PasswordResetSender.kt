package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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

/** What the website's reset route answered. */
sealed interface PasswordResetAnswer {
    data class Response(val status: Int, val body: String) : PasswordResetAnswer

    /** The website could not be reached, so nothing was asked. */
    data object NoConnection : PasswordResetAnswer

    /** No answer, or a broken one: the email may be on its way. */
    data object Unclear : PasswordResetAnswer
}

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
            PasswordResetAnswer.Unclear -> return NOT_SENT
        }
        val body = runCatching { Json.parseToJsonElement(answer.body) as? JsonObject }.getOrNull()
        return when (answer.status) {
            200 -> if ((body?.get("ok") as? JsonPrimitive)?.booleanOrNull == true) AuthResult.Done else NOT_SENT
            400, 429 -> body?.text("error")?.trim()?.ifEmpty { null }?.let(AuthResult::Failed) ?: NOT_SENT
            503 -> if (body?.text("fallback") == "firebase") firebase(address) else NOT_SENT
            else -> NOT_SENT
        }
    }

    companion object {
        /** Where the email's page leads back to, as the hand-off note gives it; the server picks the path from the email. */
        const val CONTINUE_URL = "https://projectplanner.us/login"

        private val NOT_SENT = AuthResult.Failed(AuthRepository.RESET_FAILED)
    }
}

/**
 * `POST /api/auth/password-reset`, no sign-in token, on the host that does not redirect (as
 * [FirebaseAccountDeletionBackend]: `www.` answers with a redirect), never following one, with one limit for the whole
 * request. [open] is the phone's own HTTP client, a fake in the tests: no test may call the website.
 */
class WebPasswordResetRoute(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : PasswordResetRoute {
    override suspend fun post(body: String): PasswordResetAnswer {
        val connection = try {
            open(URL(ENDPOINT))
        } catch (_: IOException) {
            return PasswordResetAnswer.NoConnection
        }
        val work = CoroutineScope(Dispatchers.IO).async { exchange(connection, body) }
        return try {
            withTimeoutOrNull(TIMEOUT_MS.toLong()) { work.await() } ?: PasswordResetAnswer.Unclear
        } finally {
            work.cancel()
            connection.disconnect()
        }
    }

    private fun exchange(connection: HttpURLConnection, body: String): PasswordResetAnswer = try {
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.useCaches = false
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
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
        /** The route on the host web's hand-off note names for the phone apps. */
        const val ENDPOINT = "https://projectplanner.us/api/auth/password-reset"

        /** As the app's other requests to the website. */
        const val TIMEOUT_MS = 20_000
    }
}
