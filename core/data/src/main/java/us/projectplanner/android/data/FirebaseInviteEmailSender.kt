package us.projectplanner.android.data

import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException

/**
 * The invitation's set-up email, as iOS `FirebaseBackend.sendInvitationEmail` → `AppEmailClient.send(template:
 * .inviteSetup)`: one authenticated `POST` to the `sendEmail` function (`https://us-central1-{projectId}.cloudfunctions.net/sendEmail`,
 * iOS `MaterialRequestEmailPayload.functionURL`) with `{ orgId, template: "invite_setup", to: [email], data: { invitationId } }`
 * and the signed-in person's ID token, plus the App Check token when one is to hand (iOS
 * `AppEmailClient`: `AppCheck.appCheck().token(forcingRefresh: false)`, sent only when it succeeds). The function renders and sends the welcome pack only to the email stored on the
 * invitation. Nothing about the function changes here. A failed send is reported in iOS's words; the invitation stays.
 */
class FirebaseInviteEmailSender internal constructor(
    private val signedIn: () -> PhoneSignIn?,
    private val projectId: () -> String?,
    /** [PhoneAppCheck.header]; null: the request goes without it, as iOS. */
    private val appCheck: suspend (route: String) -> AppCheckHeader? = { null },
    /** The phone's own HTTP client; a fake in the tests. */
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : InviteEmailSender {
    constructor(auth: FirebaseAuth, projectId: () -> String?, appCheck: suspend (route: String) -> AppCheckHeader? = { null }) :
        this(PhoneSignIn.of(auth), projectId, appCheck)

    override suspend fun send(invite: UnsentInvite): String? {
        val orgId = invite.organizationId.trim()
        if (orgId.isEmpty()) return "no organisation is open"
        val project = projectId()?.trim().orEmpty()
        if (project.isEmpty()) return "the email service is not configured"
        // Looking the person up and saving took a while: a colleague signed in on this phone meanwhile does not send it.
        val user = signedIn()?.takeIf { it.uid == invite.senderUid } ?: return SIGN_IN_AGAIN
        val token = try {
            user.idToken()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return SIGN_IN_AGAIN
        val appCheck = try {
            withTimeoutOrNull(TIMEOUT_MS.toLong()) { appCheck(FUNCTION) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val body = JsonObject(
            mapOf(
                "orgId" to JsonPrimitive(orgId),
                "template" to JsonPrimitive(TEMPLATE),
                "to" to JsonArray(listOf(JsonPrimitive(invite.email.trim().lowercase()))),
                "data" to JsonObject(mapOf("invitationId" to JsonPrimitive(invite.invitationId.trim()))),
            ),
        ).toString()
        val connection = try {
            open(URL("https://us-central1-$project.cloudfunctions.net/$FUNCTION"))
        } catch (_: IOException) {
            return UNCONFIRMED
        }
        val work = CoroutineScope(Dispatchers.IO).async { exchange(connection, token, appCheck, body) }
        val answer = try {
            withTimeoutOrNull(TIMEOUT_MS.toLong()) { work.await() }
        } finally {
            work.cancel()
            connection.disconnect()
        } ?: return UNCONFIRMED
        return inviteEmailProblem(answer.first, answer.second)
    }

    private fun exchange(connection: HttpURLConnection, token: String, appCheck: AppCheckHeader?, body: String): Pair<Int, String>? = try {
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.useCaches = false
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Authorization", "Bearer $token")
        if (appCheck != null) connection.setRequestProperty(appCheck.name, appCheck.token)
        // Not kept for a second try: the phone's own client would post it again by itself when a connection breaks, and that is a second email.
        val bytes = body.toByteArray(Charsets.UTF_8)
        connection.setFixedLengthStreamingMode(bytes.size)
        connection.outputStream.use { it.write(bytes) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    } catch (_: SocketTimeoutException) {
        null
    } catch (_: IOException) {
        null
    }

    companion object {
        const val FUNCTION = "sendEmail"
        const val TEMPLATE = "invite_setup"

        /** iOS `MaterialRequestEmailPayload.requestTimeout`. */
        const val TIMEOUT_MS = 20_000

        const val SIGN_IN_AGAIN = "sign in again and retry"
        const val UNCONFIRMED = INVITE_EMAIL_UNCONFIRMED
    }
}
