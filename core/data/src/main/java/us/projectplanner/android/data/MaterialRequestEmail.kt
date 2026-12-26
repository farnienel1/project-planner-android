package us.projectplanner.android.data

import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException

/**
 * A material quote or order email, as iOS `MaterialOrderRequest` carries it into `MaterialRequestEmailPayload`: the
 * job, the ticked lines (rows of the rulebook's line reader, `parseMaterialLineDocument`), the recipients' addresses as
 * `materialOrderRecipientCheck` gave them ([to]), and the send's options. [requestType] is `quote` / `order`;
 * [deliveryRequiredAt] an ISO-8601 UTC instant, sent only when the rulebook's `materialOrderIncludesDeliveryRequired`
 * says so (the caller asks it). [names]: each of [to] with the name its email greets.
 */
data class MaterialEmailRequest(
    val organizationId: String,
    /** The signed-in person who pressed Quote or Order; nobody else's sign-in sends it, also not when it is tried again. Never in the call. */
    val senderUid: String,
    val requestType: String,
    val jobId: String,
    val jobNumber: String,
    val siteName: String,
    val siteAddress: String,
    val lines: List<JsonObject>,
    val to: List<String>,
    val sendAsPlainText: Boolean,
    val deliveryRequiredAt: String?,
    val senderPhone: String?,
    /** The `sendEmail` idempotency key (8–128 letters, digits, `-`, `_`): the same id is never emailed twice. */
    val requestId: String,
    val names: Map<String, String> = emptyMap(),
)

/** What the `sendEmail` function answered (iOS `MaterialRequestEmailResult` / `MaterialRequestEmailError`). */
sealed interface MaterialEmailAnswer {
    /** Sent to [sentCount] recipients; [failed] the addresses the provider refused; [deduped]: answered from an earlier send. */
    data class Sent(val sentCount: Int, val failed: List<String>, val deduped: Boolean) : MaterialEmailAnswer

    /** 409 `inProgress`: an earlier call with the same request id is still sending. */
    data object StillSending : MaterialEmailAnswer

    /** No answer in time, or 502 `unconfirmed`: it may have gone. The same request id is kept for Send again. */
    data object Unconfirmed : MaterialEmailAnswer

    /** The connection failed before an answer that could have sent it (nothing went). */
    data object NoConnection : MaterialEmailAnswer

    /** No signed-in user or no ID token, or somebody else is signed in now: nothing went. */
    data object NotSignedIn : MaterialEmailAnswer

    /** No Firebase project to call. */
    data object NotConfigured : MaterialEmailAnswer

    /** The function refused it; [reason] is its `error` text (or iOS's words for a bare status). */
    data class Refused(val status: Int, val reason: String, /** The answer's Retry-After header, as it came. */ val retryAfter: String? = null) : MaterialEmailAnswer
}

/** Sends one `material_request` call. A fake in tests. */
fun interface MaterialEmailTransport {
    suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer
}

/**
 * The `sendEmail` body for template `material_request`, as iOS `MaterialRequestEmailPayload.body` builds it. Plain
 * data: the subject, body, From name, Reply-To, CC and the safe-sender box are the function's (it renders them with the
 * rulebook's `materialRequestEmailEnvelope` and web's builder from the verified caller); nothing here decides them.
 */
object MaterialRequestEmailPayload {
    const val TEMPLATE = "material_request"
    const val FUNCTION = "sendEmail"

    /** iOS `MaterialRequestEmailPayload.requestTimeout` (20 s). */
    const val TIMEOUT_MS = 20_000

    /** The keys of one line as iOS `materialLines` sends them (the function's `parseMaterialLines`). */
    private val LINE_KEYS = listOf("material", "quantity", "unit", "brand", "productCode", "notes", "orderUnit", "contentAmount", "contentMeasure", "lengthDisplay")

    /**
     * One line from a line reader row whose quantity fields are `materialSendLineQuantityFields`' ([MaterialRequestSender]),
     * a missing or null value left out (iOS sends no key for a nil brand, code, notes or `lengthDisplay`).
     */
    fun line(row: JsonObject): JsonObject = JsonObject(LINE_KEYS.mapNotNull { key -> row[key]?.takeUnless { it is JsonNull }?.let { key to it } }.toMap())

    /**
     * `data` of the call (iOS `MaterialRequestEmailPayload.data`). `recipientNames`, `{ "<address as in to>": "<name>" }`, is
     * optional for the function: each address is greeted by its own name, without it all but the saved contacts by the first one's.
     */
    fun data(request: MaterialEmailRequest): JsonObject {
        val out = linkedMapOf<String, JsonElement>(
            "requestType" to JsonPrimitive(request.requestType),
            "jobId" to JsonPrimitive(request.jobId),
            "jobNumber" to JsonPrimitive(request.jobNumber),
            "siteName" to JsonPrimitive(request.siteName),
            "siteAddress" to JsonPrimitive(request.siteAddress),
            "materials" to JsonArray(request.lines.map(::line)),
            "sendAsPlainText" to JsonPrimitive(request.sendAsPlainText),
            "fromCaller" to JsonPrimitive(true),
            "ccCaller" to JsonPrimitive(true),
        )
        request.deliveryRequiredAt?.let { out["deliveryRequiredAt"] = JsonPrimitive(it) }
        request.senderPhone?.trim()?.takeIf { it.isNotEmpty() }?.let { out["senderPhone"] = JsonPrimitive(it) }
        if (request.names.isNotEmpty()) out["recipientNames"] = JsonObject(request.names.mapValues { JsonPrimitive(it.value) })
        return JsonObject(out)
    }

    /** The request body (iOS `MaterialRequestEmailPayload.body`): `requestId` at the top level makes the function send it once. */
    fun body(request: MaterialEmailRequest): JsonObject = JsonObject(
        mapOf(
            "orgId" to JsonPrimitive(request.organizationId),
            "template" to JsonPrimitive(TEMPLATE),
            "to" to JsonArray(request.to.map(::JsonPrimitive)),
            "data" to data(request),
            "requestId" to JsonPrimitive(request.requestId),
        ),
    )

    /**
     * What the email says (its recipients and data, never the request id): two presses with the same signature, for
     * the same lines, are the same email, so the second reuses the first's request id (iOS `MaterialRequestEmailPayload.contentSignature`).
     * The names do not count, as for the function: a typed name put right after a send that was not confirmed is the same order.
     */
    fun contentSignature(request: MaterialEmailRequest): String =
        JsonObject(mapOf("to" to JsonArray(request.to.map(::JsonPrimitive)), "data" to data(request.copy(names = emptyMap())))).toString()

    /**
     * The function's answer (iOS `MaterialRequestEmailPayload.parseResponse`): 200 with at least one message is a send;
     * 409 `inProgress` is still sending; `unconfirmed` may have gone; anything else is refused with the function's
     * `error` text.
     */
    fun answer(status: Int, text: String, retryAfter: String? = null): MaterialEmailAnswer {
        val json = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        fun flag(key: String) = (json[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true
        if (status == 409 && flag("inProgress")) return MaterialEmailAnswer.StillSending
        if (flag("unconfirmed")) return MaterialEmailAnswer.Unconfirmed
        if (status != 200) {
            val raw = ((json["error"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: (json["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content).orEmpty().trim()
            return MaterialEmailAnswer.Refused(status, raw.ifEmpty { "the email service answered $status" }, retryAfter)
        }
        val results = json["results"] as? JsonArray
        val sent = (json["sentCount"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: results?.size ?: 0
        if (sent <= 0) return MaterialEmailAnswer.Refused(status, "the email service did not confirm delivery")
        val failed = (json["failed"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
        return MaterialEmailAnswer.Sent(sent, failed, flag("deduped"))
    }
}

/**
 * The material quote / order email, as iOS `MaterialRequestEmailClient.send`: one authenticated `POST` to the
 * `sendEmail` function (`https://us-central1-{projectId}.cloudfunctions.net/sendEmail`, template `material_request`)
 * with the signed-in person's ID token and, when one is to hand, the App Check token. The same function and transport
 * as the invitation email ([FirebaseInviteEmailSender]); nothing about the function changes here.
 */
class FirebaseMaterialEmailTransport internal constructor(
    private val signedIn: () -> PhoneSignIn?,
    private val projectId: () -> String?,
    /** [PhoneAppCheck.header]. */
    private val appCheck: suspend (route: String) -> AppCheckHeader? = { null },
    /** The phone's own HTTP client; a fake in the tests. */
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : MaterialEmailTransport {
    constructor(auth: FirebaseAuth, projectId: () -> String?, appCheck: suspend (route: String) -> AppCheckHeader? = { null }) :
        this(PhoneSignIn.of(auth), projectId, appCheck)

    override suspend fun send(request: MaterialEmailRequest): MaterialEmailAnswer {
        val project = projectId()?.trim().orEmpty()
        if (project.isEmpty()) return MaterialEmailAnswer.NotConfigured
        val user = signedIn()?.takeIf { it.uid == request.senderUid } ?: return MaterialEmailAnswer.NotSignedIn
        // Each token wait has its own limit: the send runs where nothing can cancel it (MaterialRequestSender).
        // Nothing has been sent yet, so a token that does not come is "not signed in", as iOS's failed `getIDToken`.
        val token = try {
            withTimeoutOrNull(MaterialRequestEmailPayload.TIMEOUT_MS.toLong()) { user.idToken() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return MaterialEmailAnswer.NotSignedIn
        // Not enforced by the function yet; an unavailable token is left out rather than blocking the send (iOS).
        val appCheck = try {
            withTimeoutOrNull(MaterialRequestEmailPayload.TIMEOUT_MS.toLong()) { appCheck(MaterialRequestEmailPayload.FUNCTION) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val body = MaterialRequestEmailPayload.body(request).toString()
        val connection = try {
            open(URL("https://us-central1-$project.cloudfunctions.net/${MaterialRequestEmailPayload.FUNCTION}"))
        } catch (_: IOException) {
            return MaterialEmailAnswer.NoConnection
        }
        val work = CoroutineScope(Dispatchers.IO).async { exchange(connection, token, appCheck, body) }
        val answer = try {
            withTimeoutOrNull(MaterialRequestEmailPayload.TIMEOUT_MS.toLong()) { work.await() }
        } finally {
            work.cancel()
            connection.disconnect()
        } ?: return MaterialEmailAnswer.Unconfirmed
        return answer
    }

    private fun exchange(connection: HttpURLConnection, token: String, appCheck: AppCheckHeader?, body: String): MaterialEmailAnswer {
        var sending = false
        return try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = MaterialRequestEmailPayload.TIMEOUT_MS
            connection.readTimeout = MaterialRequestEmailPayload.TIMEOUT_MS
            connection.useCaches = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (appCheck != null) connection.setRequestProperty(appCheck.name, appCheck.token)
            // Not kept for a second try: the phone's own client would post it again by itself when a connection breaks. When
            // it is tried again is the rulebook's answer (`materialSendRetryStep`).
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use {
                sending = true
                it.write(bytes)
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            MaterialRequestEmailPayload.answer(status, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } catch (_: SocketTimeoutException) {
            // iOS `.timedOut`: it may have been sent.
            MaterialEmailAnswer.Unconfirmed
        } catch (_: IOException) {
            // Before the body was handed over nothing went; after it, it may have (iOS keeps the request id either way).
            if (sending) MaterialEmailAnswer.Unconfirmed else MaterialEmailAnswer.NoConnection
        }
    }
}
