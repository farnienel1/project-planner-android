package us.projectplanner.android.data

import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException

/**
 * [AccountDeletionBackend] on Firebase Auth and the web app, as iOS `DeleteMyAccountView` / `AccountDeletionClient`:
 * reauthenticate with the Firebase user's own email (never a stored profile email), mint a fresh ID token, then
 * [WebAccountDeletionRoute].
 */
class FirebaseAccountDeletionBackend(
    private val auth: FirebaseAuth,
    /** [PhoneAppCheck.header]. */
    appCheck: suspend (route: String) -> AppCheckHeader? = { null },
) : AccountDeletionBackend {
    private val route = WebAccountDeletionRoute(appCheck = appCheck)

    override suspend fun checkPassword(password: String): DeletionPasswordCheck {
        val user = auth.currentUser ?: return DeletionPasswordCheck.SignInAgain
        val email = authEmail(user) ?: return DeletionPasswordCheck.SignInAgain
        return try {
            val result = user.reauthenticateAndRetrieveData(EmailAuthProvider.getCredential(email, password)).await()
            // The user Firebase just reauthenticated: the token below is minted for them (iOS `session.user`).
            DeletionPasswordCheck.Accepted(result.user?.uid ?: user.uid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                // iOS: 17014 requires recent login, 17017 invalid token, 17021 token expired.
                AuthRepository.isSessionExpired(e) -> DeletionPasswordCheck.SignInAgain
                // iOS: 17009 wrong password, 17004 invalid credential.
                e is FirebaseAuthInvalidCredentialsException -> DeletionPasswordCheck.WrongPassword
                else -> DeletionPasswordCheck.Unavailable
            }
        }
    }

    override suspend fun idToken(): String? {
        val user = auth.currentUser ?: return null
        return user.getIdToken(true).await().token
    }

    override suspend fun post(token: String, body: String): DeletionHttpAnswer = route.post(token, body)

    /**
     * iOS `sessionAfterFailedDelete` / `sessionAfterFailure(reload:token:)`: a reload that works means the login is still
     * there; one that fails for another reason (no connection) is settled by a fresh token.
     */
    override suspend fun loginIsGone(): Boolean {
        val user = auth.currentUser ?: return true
        return withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            val reload = failureOf { user.reload().await() }
            when {
                auth.currentUser == null -> true
                reload == null -> false
                saysLoginIsGone(reload) -> true
                else -> {
                    val token = failureOf { user.getIdToken(true).await() }
                    auth.currentUser == null || (token != null && saysLoginIsGone(token))
                }
            }
        } ?: false
    }

    private suspend fun failureOf(call: suspend () -> Unit): Exception? = try {
        call()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e
    }

    /** iOS `authEmail(of:)`: the Firebase user's email, else the email/password provider's; trimmed. */
    private fun authEmail(user: FirebaseUser): String? =
        user.email?.trim()?.ifEmpty { null }
            ?: user.providerData.firstOrNull { it.providerId == EmailAuthProvider.PROVIDER_ID }?.email?.trim()?.ifEmpty { null }

    companion object {
        /** The check after an unclear answer never keeps "Deleting…" up for longer than the request itself could. */
        private const val PROBE_TIMEOUT_MS = 20_000L

        /**
         * iOS `sessionEnded(authDomain:code:)`: Firebase's answers for a login that is no longer there (user not found,
         * invalid credential, user token expired). No connection is not one of them.
         */
        fun saysLoginIsGone(e: Exception): Boolean =
            (e as? FirebaseAuthException)?.errorCode in setOf("ERROR_USER_NOT_FOUND", "ERROR_INVALID_CREDENTIAL", "ERROR_USER_TOKEN_EXPIRED")
    }
}

/**
 * `POST /api/account/delete` on the host that does not redirect (iOS `endpointURL`: `www.projectplanner.us` answers with
 * a redirect that drops the bearer token), never following a redirect, with iOS's single 20-second limit for the whole request.
 *
 * The App Check token goes with it when one comes, as with the app's emails ([PhoneAppCheck]). The route does not ask
 * for one today, and answers the same without it (P149; the iPhone does not send it here yet). [open] is the phone's own
 * HTTP client, a fake in the tests. [appCheckWaitMs] is how long a token is waited for; the tests set it shorter.
 */
internal class WebAccountDeletionRoute(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val appCheckWaitMs: Long = APP_CHECK_WAIT_MS,
    private val appCheck: suspend (route: String) -> AppCheckHeader? = { null },
) {
    /**
     * One overall 20-second limit from the first byte to the answer, as iOS `timeoutIntervalForResource` (name lookup,
     * connecting, sending and reading together). The blocking exchange runs on its own IO coroutine; when the limit
     * passes (or the caller is cancelled) the connection is closed and the exchange is abandoned.
     */
    suspend fun post(token: String, body: String): DeletionHttpAnswer {
        val appCheck = appCheckOrNull()
        val connection = try {
            open(URL(ENDPOINT))
        } catch (_: IOException) {
            return DeletionHttpAnswer.Failed
        }
        val work = CoroutineScope(Dispatchers.IO).async { exchange(connection, token, appCheck, body) }
        return try {
            withTimeoutOrNull(TIMEOUT_MS.toLong()) { work.await() } ?: DeletionHttpAnswer.TimedOut
        } finally {
            work.cancel()
            connection.disconnect()
        }
    }

    /** Nothing has been sent while it is waited for: one that is slow, fails or is given up is left out, and the request goes. */
    private suspend fun appCheckOrNull(): AppCheckHeader? = try {
        withTimeoutOrNull(appCheckWaitMs) { appCheck(URL(ENDPOINT).path) }
    } catch (_: CancellationException) {
        // Firebase gave the token up. When it is this request that was cancelled, it stops here.
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Exception) {
        null
    }

    private fun exchange(connection: HttpURLConnection, token: String, appCheck: AppCheckHeader?, body: String): DeletionHttpAnswer = try {
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        // Backstops only: the overall limit in [post] decides.
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.useCaches = false
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Authorization", "Bearer $token")
        if (appCheck != null) connection.setRequestProperty(appCheck.name, appCheck.token)
        // Not kept for a second try: the phone's own client would post it again by itself when a connection breaks, and the
        // answer to that one is for an account that is gone already.
        val bytes = body.toByteArray(Charsets.UTF_8)
        connection.setFixedLengthStreamingMode(bytes.size)
        connection.outputStream.use { it.write(bytes) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        DeletionHttpAnswer.Response(status, text)
    } catch (_: SocketTimeoutException) {
        DeletionHttpAnswer.TimedOut
    } catch (_: IOException) {
        DeletionHttpAnswer.Failed
    }

    companion object {
        /** iOS `AccountDeletionClient.endpointURL(AppBranding.webAppBaseURL)`. */
        const val ENDPOINT = "https://projectplanner.us/api/account/delete"

        /** iOS `AccountDeletionClient.requestTimeout` (20 s), for the whole request. */
        const val TIMEOUT_MS = 20_000

        /** How long the request waits for an App Check token: short, as it is not needed for an answer. */
        const val APP_CHECK_WAIT_MS = 5_000L
    }
}
