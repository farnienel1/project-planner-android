package us.projectplanner.android.data

import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException

/**
 * [AccountDeletionBackend] on Firebase Auth and the web app, as iOS `DeleteMyAccountView` / `AccountDeletionClient`:
 * reauthenticate with the Firebase user's own email (never a stored profile email), mint a fresh ID token, then
 * `POST /api/account/delete` on the host that does not redirect (iOS `endpointURL`: `www.projectplanner.us` answers with
 * a redirect that drops the bearer token), never following a redirect, with iOS's 20-second limit.
 */
class FirebaseAccountDeletionBackend(
    private val auth: FirebaseAuth,
    private val endpoint: String = ENDPOINT,
) : AccountDeletionBackend {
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

    override suspend fun post(token: String, body: String): DeletionHttpAnswer = withContext(Dispatchers.IO) {
        val connection = try {
            URL(endpoint).openConnection() as HttpURLConnection
        } catch (_: IOException) {
            return@withContext DeletionHttpAnswer.Failed
        }
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            DeletionHttpAnswer.Response(status, text)
        } catch (_: SocketTimeoutException) {
            DeletionHttpAnswer.TimedOut
        } catch (_: IOException) {
            DeletionHttpAnswer.Failed
        } finally {
            connection.disconnect()
        }
    }

    /** iOS `authEmail(of:)`: the Firebase user's email, else the email/password provider's; trimmed. */
    private fun authEmail(user: FirebaseUser): String? =
        user.email?.trim()?.ifEmpty { null }
            ?: user.providerData.firstOrNull { it.providerId == EmailAuthProvider.PROVIDER_ID }?.email?.trim()?.ifEmpty { null }

    companion object {
        /** iOS `AccountDeletionClient.endpointURL(AppBranding.webAppBaseURL)`. */
        const val ENDPOINT = "https://projectplanner.us/api/account/delete"

        /** iOS `AccountDeletionClient.requestTimeout` (20 s). */
        const val TIMEOUT_MS = 20_000
    }
}
