package us.projectplanner.android.data

import com.google.android.gms.tasks.Task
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
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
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

    /** Too many emails just now: nothing was sent. */
    private const val BUSY = 429

    /** Web `EXPORT_EMAIL_RETRY_MAX_WAIT_MS` and `EXPORT_EMAIL_RETRY_DEFAULT_WAIT_MS`. */
    private const val LONGEST_WAIT_MS = 120_000L
    private const val WAIT_NOT_SAID_MS = 5_000L

    /** A `Retry-After` header as milliseconds from [nowMs]: seconds, or a date (web `retryAfterMs`). Null: none, or not to be read. */
    fun retryAfterMs(header: String?, nowMs: Long): Long? {
        val text = header?.trim().orEmpty()
        text.toDoubleOrNull()?.let { seconds -> return if (seconds.isFinite() && seconds >= 0) (seconds * 1000).toLong() else null }
        val at = try {
            ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            return null
        }
        return maxOf(0, at - nowMs)
    }

    /**
     * How long to wait before an email refused as [answer] is sent once more, as web's `sendExportEmailWithRetry`: only a busy
     * service, and only when it asks for two minutes at most. Null: that answer is final.
     */
    fun busyWaitMs(answer: MaterialEmailAnswer): Long? =
        (answer as? MaterialEmailAnswer.Refused)?.takeIf { it.status == BUSY }?.let { it.retryAfterMs ?: WAIT_NOT_SAID_MS }?.takeIf { it <= LONGEST_WAIT_MS }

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
    private val appCheckToken: () -> Task<String>? = { null },
) : TimesheetExportEmailTransport {
    override suspend fun send(email: TimesheetExportEmail): MaterialEmailAnswer {
        val project = projectId()?.trim().orEmpty()
        if (project.isEmpty()) return MaterialEmailAnswer.NotConfigured
        val user = auth.currentUser?.takeIf { it.uid == email.senderUid } ?: return MaterialEmailAnswer.NotSignedIn
        val token = tokenOrNull { user.getIdToken(false).await().token } ?: return MaterialEmailAnswer.NotSignedIn
        // Not enforced by the function yet; an unavailable token is left out rather than blocking the send (iOS).
        val appCheck = tokenOrNull { appCheckToken()?.await() }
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
    private suspend fun tokenOrNull(read: suspend () -> String?): String? = try {
        withTimeoutOrNull(TimesheetExportEmailPayload.TIMEOUT_MS.toLong()) { read() }?.takeIf(String::isNotBlank)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun exchange(connection: HttpURLConnection, token: String, appCheck: String?, body: ByteArray, timeout: Int): MaterialEmailAnswer {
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
            if (appCheck != null) connection.setRequestProperty(MaterialRequestEmailPayload.APP_CHECK_HEADER, appCheck)
            connection.outputStream.use {
                sending = true
                it.write(body)
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val answer = MaterialRequestEmailPayload.answer(status, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
            val wait = TimesheetExportEmailPayload.retryAfterMs(connection.getHeaderField("Retry-After"), System.currentTimeMillis())
            if (answer is MaterialEmailAnswer.Refused) answer.copy(retryAfterMs = wait) else answer
        } catch (_: SocketTimeoutException) {
            // While connecting nothing went; after that it may have (iOS `.timedOut`).
            if (sending) MaterialEmailAnswer.Unconfirmed else MaterialEmailAnswer.NoConnection
        } catch (_: IOException) {
            if (sending) MaterialEmailAnswer.Unconfirmed else MaterialEmailAnswer.NoConnection
        }
    }
}
