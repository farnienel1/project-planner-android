package us.projectplanner.android.data

import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException

/** One PDF attached to the export email. */
class TimesheetEmailFile(val fileName: String, val bytes: ByteArray)

/**
 * One pay run's export email. [data] is `timesheetExportEmailData`'s answer as the function takes it ([TimesheetExportEmailPayload]);
 * [to] the one address `timesheetExportRecipientCheck` allows. [requestId] is the `sendEmail` idempotency key: the retry
 * sends this very object again, so an email that went but was not confirmed is never sent twice.
 */
class TimesheetExportEmail(
    val organizationId: String,
    /** The signed-in person who runs the export; nobody else's sign-in sends it. */
    val senderUid: String,
    val to: String,
    val data: JsonObject,
    val files: List<TimesheetEmailFile>,
    val requestId: String,
)

/** Sends one `timesheet_export` call. A fake in tests. */
fun interface TimesheetExportEmailTransport {
    suspend fun send(email: TimesheetExportEmail): MaterialEmailAnswer
}

/**
 * The `sendEmail` body for template `timesheet_export` (web `docs/EMAIL_FUNCTION.md`; iOS `AppEmailPayload.timesheetExportData`
 * and `AppEmailClient.send`). Plain data: the subject, the body and the From name are the function's.
 */
object TimesheetExportEmailPayload {
    const val TEMPLATE = "timesheet_export"

    /** iOS `AppEmailClient`: 90 s with attachments, 20 s without. */
    const val TIMEOUT_WITH_FILES_MS = 90_000
    const val TIMEOUT_MS = 20_000

    /** `data` of the call from `timesheetExportEmailData`'s answer; null when it is not that shape. */
    fun data(rule: JsonObject): JsonObject? {
        val out = linkedMapOf<String, JsonElement>()
        for (key in listOf("weekTitle", "paymentRunStamp", "timesheetCount")) out[key] = rule[key] as? JsonPrimitive ?: return null
        val links = rule["downloadLinks"] as? JsonArray ?: return null
        if (links.isNotEmpty()) out["downloadLinks"] = links
        return JsonObject(out)
    }

    /** The request body. Attachments are strict base64 without line breaks, as the function reads them. */
    fun body(email: TimesheetExportEmail): JsonObject = JsonObject(buildMap {
        put("orgId", JsonPrimitive(email.organizationId))
        put("template", JsonPrimitive(TEMPLATE))
        put("to", JsonArray(listOf(JsonPrimitive(email.to))))
        put("data", email.data)
        if (email.files.isNotEmpty()) {
            put("attachments", JsonArray(email.files.map { file ->
                JsonObject(mapOf(
                    "filename" to JsonPrimitive(file.fileName),
                    "content" to JsonPrimitive(Base64.getEncoder().encodeToString(file.bytes)),
                ))
            }))
        }
        put("requestId", JsonPrimitive(email.requestId))
    })
}

/**
 * The export email's call, as iOS `AppEmailClient.send`: one authenticated `POST` to the `sendEmail` function with the
 * signed-in person's ID token and, when one is to hand, the App Check token. The same function as the quote emails
 * ([FirebaseMaterialEmailTransport]), whose answers it is read with ([MaterialRequestEmailPayload.answer]); nothing about
 * the function changes here.
 */
class FirebaseTimesheetExportEmailTransport(
    private val auth: FirebaseAuth,
    private val projectId: () -> String?,
    /** [PhoneAppCheck.header]. */
    private val appCheck: suspend (route: String) -> AppCheckHeader? = { null },
) : TimesheetExportEmailTransport {
    override suspend fun send(email: TimesheetExportEmail): MaterialEmailAnswer {
        val project = projectId()?.trim().orEmpty()
        if (project.isEmpty()) return MaterialEmailAnswer.NotConfigured
        val user = auth.currentUser?.takeIf { it.uid == email.senderUid } ?: return MaterialEmailAnswer.NotSignedIn
        val token = tokenOrNull { user.getIdToken(false).await().token?.takeIf(String::isNotBlank) } ?: return MaterialEmailAnswer.NotSignedIn
        // Not enforced by the function yet; an unavailable token is left out rather than blocking the send (iOS).
        val appCheck = tokenOrNull { appCheck(MaterialRequestEmailPayload.FUNCTION) }
        val timeout = if (email.files.isEmpty()) TimesheetExportEmailPayload.TIMEOUT_MS else TimesheetExportEmailPayload.TIMEOUT_WITH_FILES_MS
        val body = TimesheetExportEmailPayload.body(email).toString().toByteArray(Charsets.UTF_8)
        val connection = try {
            URL("https://us-central1-$project.cloudfunctions.net/${MaterialRequestEmailPayload.FUNCTION}").openConnection() as HttpURLConnection
        } catch (_: IOException) {
            return MaterialEmailAnswer.NoConnection
        }
        val work = CoroutineScope(Dispatchers.IO).async { exchange(connection, token, appCheck, body, timeout) }
        return try {
            // Out of time: the function may still be sending it.
            withTimeoutOrNull(timeout.toLong()) { work.await() } ?: MaterialEmailAnswer.Unconfirmed
        } finally {
            work.cancel()
            connection.disconnect()
        }
    }

    /** Nothing has been sent while a token is waited for, so one that does not come is simply missing. */
    private suspend fun <T : Any> tokenOrNull(read: suspend () -> T?): T? = try {
        withTimeoutOrNull(TimesheetExportEmailPayload.TIMEOUT_MS.toLong()) { read() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun exchange(connection: HttpURLConnection, token: String, appCheck: AppCheckHeader?, body: ByteArray, timeout: Int): MaterialEmailAnswer {
        var sending = false
        return try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = TimesheetExportEmailPayload.TIMEOUT_MS
            connection.readTimeout = timeout
            connection.useCaches = false
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.size)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (appCheck != null) connection.setRequestProperty(appCheck.name, appCheck.token)
            connection.outputStream.use {
                sending = true
                it.write(body)
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            MaterialRequestEmailPayload.answer(status, stream?.bufferedReader()?.use { it.readText() }.orEmpty(), connection.getHeaderField("Retry-After"))
        } catch (_: SocketTimeoutException) {
            // While connecting nothing went; after that it may have (iOS `.timedOut`).
            if (sending) MaterialEmailAnswer.Unconfirmed else MaterialEmailAnswer.NoConnection
        } catch (_: IOException) {
            if (sending) MaterialEmailAnswer.Unconfirmed else MaterialEmailAnswer.NoConnection
        }
    }
}
