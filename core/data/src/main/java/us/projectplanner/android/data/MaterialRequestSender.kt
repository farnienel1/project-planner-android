package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.MaterialRecipientCheck
import us.projectplanner.android.rulebook.MaterialSendRetryStep
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canSendMaterialOrders
import us.projectplanner.android.rulebook.materialOrderIncludesDeliveryRequired
import us.projectplanner.android.rulebook.materialOrderRecipientCheck
import us.projectplanner.android.rulebook.materialOrderSendRefusedMessage
import us.projectplanner.android.rulebook.materialRecipientEmailKeys
import us.projectplanner.android.rulebook.materialSendLineQuantityFields
import us.projectplanner.android.rulebook.materialSendRecordCreateFields
import us.projectplanner.android.rulebook.materialSendRetryStep
import us.projectplanner.android.rulebook.materialSendStatusWriteFields
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.util.UUID

/** One person a quote or order goes to (iOS `WholesalerContact` / `MaterialSendRecipientSnapshot`); a one-off has no [wholesalerName]. */
data class MaterialSendRecipient(val name: String, val email: String, val wholesalerName: String?)

/**
 * One Quote / Order press (iOS `MaterialsSendListSheet.proceedSend`): [requestType] `quote` / `order`; [lines] the
 * ticked rows of the line reader (`parseMaterialLineDocument`); [recipients] the ticked wholesaler contacts then the
 * one-off addresses; [savedContactEmails] every saved wholesaler contact's email (for `materialOrderRecipientCheck`);
 * [dayKey] the Materials day the list was opened on; [deliveryAt] the required delivery (ISO-8601 UTC).
 */
data class MaterialSendInput(
    val requestType: String,
    val jobId: String,
    val jobNumber: String,
    val siteName: String,
    val siteAddress: String,
    val dayKey: String,
    val lines: List<JsonObject>,
    val recipients: List<MaterialSendRecipient>,
    val savedContactEmails: List<String>,
    val sendAsPlainText: Boolean,
    val deliveryAt: String?,
)

/** What a Quote / Order press came to. The screen words each one as iOS does. */
sealed interface MaterialSendResult {
    /**
     * Sent (iOS "Quote sent" / "Order placed", "Sent to N recipients · M items"). [refused]: the addresses the email
     * service refused, which the sender is told and [recipientCount] leaves out (web, owner decision 3 Nov).
     */
    data class Sent(val recipientCount: Int, val itemCount: Int, val refused: List<String> = emptyList()) : MaterialSendResult

    /** Not sent: the rulebook's own sentence (who may send, the recipient check). */
    data class Refused(val message: String) : MaterialSendResult

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE` (quote and order emails are online only, RULEBOOK §2). */
    data class OnlineOnly(val message: String) : MaterialSendResult

    /** The function refused it; [reason] is its text (iOS "Email not sent: …"). */
    data class EmailRefused(val reason: String) : MaterialSendResult

    /** No answer in time, or not confirmed: it may have gone; Send again is safe (iOS `MaterialSendUnconfirmedError`). */
    data object Unconfirmed : MaterialSendResult

    /** An earlier press of this email is still sending (iOS `.stillSending`). */
    data object StillSending : MaterialSendResult

    /** No signed-in user or token (iOS `.notSignedIn`). */
    data object NotSignedIn : MaterialSendResult

    /** No Firebase project (iOS `.notConfigured`). */
    data object NotConfigured : MaterialSendResult

    /** The rulebook did not answer: "Couldn't load the rules — try again". Nothing was sent. */
    data object RulesUnavailable : MaterialSendResult
}

/** The Send list's email part, as the screen sees it (a fake in screen tests). */
interface MaterialEmailSending {
    /** The phone's connection: Quote and Order are online only. */
    val connection: StateFlow<Boolean>

    /** `canSendMaterialOrders(taskViewerRole(users/{uid}))`; null without an answer. */
    suspend fun maySend(session: Session): Boolean?

    /** Whether the email may be sent offline (`offlineAvailability`: online only today); null without an answer. */
    suspend fun offlineAllowed(): Boolean?

    /**
     * The checks iOS `beginSend` makes before its own (one wholesaler per order, the resend review): who may send, online
     * only and the recipient check. Null when the press may go on; otherwise why not, worded as [send] would. [send]
     * makes the same checks again.
     */
    suspend fun check(session: Session, input: MaterialSendInput): MaterialSendResult?

    suspend fun send(session: Session, input: MaterialSendInput): MaterialSendResult
}

/**
 * Sends a materials quote or order email and records it (parity A49), as iOS `MaterialsSendListSheet.beginSend` /
 * `proceedSend` → `MaterialOfflineService.sendMaterialRequest` → `FirebaseBackend.sendMaterialRequest` /
 * `saveMaterialSendRecord`:
 *
 * - **Who**: `canSendMaterialOrders(taskViewerRole(users/{uid}))`; refused with `MATERIAL_ORDER_SEND_REFUSED_MESSAGE`.
 * - **Online only**: `offlineAvailability('materials.send_request')` (iOS `UnlistedOfflineAction.sendMaterialRequest`):
 *   offline nothing is sent or queued, `OFFLINE_ONLINE_ONLY_MESSAGE`.
 * - **To whom**: `materialOrderRecipientCheck({ recipients, savedContactEmails, senderEmail })`: its words when
 *   refused; its `saved` then `typed` addresses are the call's `to` (each once, lower case, never the sender, who is
 *   copied by `ccCaller`).
 * - **Delivery**: sent only when `materialOrderIncludesDeliveryRequired(requestType)`.
 * - **The email**: one `sendEmail` call, template `material_request` ([MaterialEmailTransport]); the function renders it.
 *   The request id is the send record's id, unless an earlier press of the same email was not confirmed: then that
 *   press's id, so the function never emails it twice (iOS `MaterialRequestRetryIds`).
 * - **Trying again by itself**: `materialSendRetryStep` after a dropped connection or an unconfirmed send, with the same
 *   request id (iOS `MaterialRequestSendRetry`); no answer from it stops.
 * - **After a send**: each line's `materialSendStatusWriteFields(status, requestType)` plus `lastSentAt` (this phone's
 *   time, as iOS) as a partial update with `writeMetadataFields(uid, 'android')`, then the send record from
 *   `materialSendRecordCreateFields` written whole on its new id with the write metadata. As iOS, a failed status or
 *   record write does not undo or hide the send (it is logged).
 * - **An address the email service refused** (web `MaterialsSendListSheet.tsx`, owner decision 3 Nov; iOS only logs it):
 *   the sender is told, and the record leaves it out. The lines still move on, as the others got the email. When every
 *   address is refused the function answers an error: nothing is recorded and no line changes.
 *
 * The one-wholesaler rule for orders (`materialOrderWholesalerCheck`) and the review of lines already quoted or ordered
 * (`partitionMaterialsForResend`) come between [check] and [send], in the Send list's controller, as iOS `beginSend`.
 */
class MaterialRequestSender(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val transport: MaterialEmailTransport,
    private val online: StateFlow<Boolean>,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** The phone's log, in the release app too: never an address, a name, an id or a server message. */
    private val log: (String) -> Unit = {},
) : MaterialEmailSending {
    override val connection: StateFlow<Boolean> get() = online

    /** Request ids of emails not confirmed sent yet, by content signature (iOS `MaterialRequestRetryIds`). */
    private val retryIds = HashMap<String, String>()

    override suspend fun maySend(session: Session): Boolean? {
        val role = engine.taskViewerRole(session.userDocument) ?: return null
        return engine.canSendMaterialOrders(role)
    }

    override suspend fun offlineAllowed(): Boolean? =
        engine.offlineAvailability(ACTION)?.let { it == OfflineAvailability.ALLOWED_OFFLINE }

    override suspend fun check(session: Session, input: MaterialSendInput): MaterialSendResult? =
        when (val checked = checkRecipients(session, input)) {
            is Checked.Ok -> null
            is Checked.No -> checked.result
        }

    private sealed interface Checked {
        data class Ok(val check: MaterialRecipientCheck) : Checked
        data class No(val result: MaterialSendResult) : Checked
    }

    /** Who may send, online only, then `materialOrderRecipientCheck` (iOS `beginSend`'s order; offline iOS greys the buttons). */
    private suspend fun checkRecipients(session: Session, input: MaterialSendInput): Checked {
        val unavailable = Checked.No(MaterialSendResult.RulesUnavailable)
        when (maySend(session)) {
            null -> return unavailable
            false -> return Checked.No(MaterialSendResult.Refused(engine.materialOrderSendRefusedMessage() ?: return unavailable))
            true -> Unit
        }
        when (offlineAllowed()) {
            null -> return unavailable
            false -> if (!online.value) return Checked.No(MaterialSendResult.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return unavailable))
            true -> Unit
        }
        val check = engine.materialOrderRecipientCheck(input.recipients.map { it.email }, input.savedContactEmails, session.email)
            ?: return unavailable
        if (!check.ok) return Checked.No(MaterialSendResult.Refused(check.message ?: return unavailable))
        return Checked.Ok(check)
    }

    override suspend fun send(session: Session, input: MaterialSendInput): MaterialSendResult {
        val unavailable = MaterialSendResult.RulesUnavailable
        val check = when (val checked = checkRecipients(session, input)) {
            is Checked.Ok -> checked.check
            is Checked.No -> return checked.result
        }
        val withDelivery = engine.materialOrderIncludesDeliveryRequired(input.requestType) ?: return unavailable
        val delivery = if (withDelivery) input.deliveryAt else null
        // Each line's quantity as the email and the record carry it, and who sent it, before anything goes.
        val quantities = engine.materialSendLineQuantityFields(input.lines) ?: return unavailable
        val lines = input.lines.zip(quantities) { line, quantity -> JsonObject(line + quantity) }
        val sentBy = engine.personSignatureName(session.user) ?: return unavailable

        val recordId = newId()
        val draft = MaterialEmailRequest(
            organizationId = session.organizationId,
            requestType = input.requestType,
            jobId = input.jobId,
            jobNumber = input.jobNumber,
            siteName = input.siteName,
            siteAddress = input.siteAddress,
            lines = lines,
            to = check.to,
            sendAsPlainText = input.sendAsPlainText,
            deliveryRequiredAt = delivery,
            senderPhone = session.user.text("mobileNumber"),
            requestId = recordId,
        )
        val signature = MaterialRequestEmailPayload.contentSignature(draft)
        val request = draft.copy(requestId = synchronized(retryIds) { retryIds.getOrPut(signature) { recordId } })

        // Once the email request leaves, it and the records of it always finish, even if the person leaves the page
        // (the screen's scope is cancelled): otherwise a sent email could have no status, record or message. Because
        // nothing can cancel it, the transport has its own limit ([SEND_LIMIT_MS]): past it the press is "not
        // confirmed" (the request id is kept, so Send again never emails it twice), never a spinner for ever.
        return withContext(NonCancellable) { when (val answer = sendWithRetries(request)) {
            is MaterialEmailAnswer.Sent -> {
                synchronized(retryIds) { retryIds.remove(signature) }
                if (answer.deduped) log("materials/send: already sent earlier with this request id; not sent again")
                if (answer.failed.isNotEmpty()) log("materials/send: addresses refused: ${answer.failed.size}")
                recordStatuses(session, input)
                val reached = reached(input.recipients, answer.failed)
                if (reached == null) log("materials/send: email sent; no rulebook answer for who it reached, so no send record")
                else recordSend(session, input, reached, lines, sentBy, recordId, delivery)
                MaterialSendResult.Sent(
                    recipientCount = if (answer.failed.isEmpty()) input.recipients.size else answer.sentCount,
                    itemCount = input.lines.size,
                    refused = answer.failed,
                )
            }
            MaterialEmailAnswer.StillSending -> MaterialSendResult.StillSending
            MaterialEmailAnswer.Unconfirmed -> MaterialSendResult.Unconfirmed
            MaterialEmailAnswer.NoConnection -> engine.offlineOnlineOnlyMessage()?.let { MaterialSendResult.OnlineOnly(it) } ?: unavailable
            MaterialEmailAnswer.NotSignedIn -> MaterialSendResult.NotSignedIn
            MaterialEmailAnswer.NotConfigured -> MaterialSendResult.NotConfigured
            is MaterialEmailAnswer.Refused -> MaterialSendResult.EmailRefused(answer.reason)
        } }
    }

    /** The call, and the call again while `materialSendRetryStep` says so; each one within [SEND_LIMIT_MS]. */
    private suspend fun sendWithRetries(request: MaterialEmailRequest): MaterialEmailAnswer {
        var retries = 0
        while (true) {
            val answer = withTimeoutOrNull(SEND_LIMIT_MS) { transport.send(request) } ?: MaterialEmailAnswer.Unconfirmed
            val failure = when (answer) {
                MaterialEmailAnswer.NoConnection -> "connection"
                MaterialEmailAnswer.Unconfirmed -> "unconfirmed"
                else -> return answer
            }
            when (val step = engine.materialSendRetryStep(failure, online.value, retries, hasRequestId = true)) {
                is MaterialSendRetryStep.Retry -> delay(step.afterMillis)
                is MaterialSendRetryStep.Stop, null -> return answer
            }
            retries++
        }
    }

    /**
     * Each sent line's next status (iOS `updateMaterialWorkflowStatuses`): the rulebook's fields, `lastSentAt` as a
     * Timestamp of this phone's time and the write metadata. The current status is the line reader's (iOS reads the
     * server copy first; the list is a live listener).
     */
    private suspend fun recordStatuses(session: Session, input: MaterialSendInput) {
        val sentAt = writer.timestamp(nowMs())
        for (line in input.lines) {
            val id = line.text("id") ?: continue
            val fields = engine.materialSendStatusWriteFields(line.text("status"), input.requestType)
            if (fields == null) {
                log("materials/send: email sent; no rulebook answer for a line's status")
                continue
            }
            val write = RulebookWrite(JsonObject(fields + (LAST_SENT_AT to JsonPrimitive(LAST_SENT_AT_TOKEN))))
            val result = writer.update(
                path = "organizations/${session.organizationId}/materials/$id", write = write, uid = session.uid,
                trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true, tokens = mapOf(LAST_SENT_AT_TOKEN to sentAt),
            )
            if (result !is WriteResult.Saved && result !is WriteResult.PendingSync) log("materials/send: email sent; a line's status was not written: ${result.forLog()}")
        }
    }

    /** [recipients] without the ones the email service [refused], compared by `materialRecipientEmailKey` as web does; null without its answer. */
    private suspend fun reached(recipients: List<MaterialSendRecipient>, refused: List<String>): List<MaterialSendRecipient>? {
        if (refused.isEmpty()) return recipients
        val keys = engine.materialRecipientEmailKeys(recipients.map { it.email } + refused) ?: return null
        val refusedKeys = keys.drop(recipients.size).toSet()
        return recipients.filterIndexed { i, _ -> keys[i] !in refusedKeys }
    }

    /**
     * The send record (iOS `saveMaterialSendRecord` / `materialSendRecordPayload`), from `materialSendRecordCreateFields`,
     * naming the [recipients] the email reached.
     */
    private suspend fun recordSend(session: Session, input: MaterialSendInput, recipients: List<MaterialSendRecipient>, lines: List<JsonObject>, sentBy: String, recordId: String, delivery: String?) {
        val materialsDate = engine.organizationDayStartMs(input.dayKey, session.timeZone)
        val deliveryMs = delivery?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        val record = linkedMapOf<String, JsonElement>(
            "id" to JsonPrimitive(recordId),
            "projectId" to JsonPrimitive(input.jobId),
            "requestType" to JsonPrimitive(input.requestType),
            "sentAt" to JsonPrimitive(nowMs()),
            "sentBy" to JsonPrimitive(sentBy),
            "recipients" to JsonArray(recipients.map { r ->
                JsonObject(mapOf("name" to JsonPrimitive(r.name), "email" to JsonPrimitive(r.email), "wholesalerName" to (r.wholesalerName?.let(::JsonPrimitive) ?: JsonNull)))
            }),
            "lines" to JsonArray(lines.map(::recordLine)),
        )
        materialsDate?.let { record["materialsDate"] = JsonPrimitive(it) }
        deliveryMs?.let { record["deliveryRequiredAt"] = JsonPrimitive(it) }
        val fields = engine.materialSendRecordCreateFields(JsonObject(record))
        if (fields == null) {
            log("materials/send: email sent; no rulebook answer for the send record")
            return
        }
        // The builder hands instants back as epoch milliseconds; they are stored as Timestamps (iOS
        // `ScriptFirestoreValue.timestamp`), through the writer's tokens.
        val tokens = LinkedHashMap<String, Any?>()
        val stored = JsonObject(fields.mapValues { (key, value) ->
            val ms = (value as? JsonPrimitive)?.takeIf { key in INSTANT_FIELDS && !it.isString }?.content?.toDoubleOrNull()?.toLong()
                ?: return@mapValues value
            val token = "__material_send_record_${key}__"
            tokens[token] = writer.timestamp(ms)
            JsonPrimitive(token)
        }.filterValues { it !is JsonNull })
        val result = writer.create(
            path = "organizations/${session.organizationId}/materialSendRecords/$recordId", fields = stored, uid = session.uid,
            trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true, tokens = tokens,
        )
        if (result !is WriteResult.Saved && result !is WriteResult.PendingSync) log("materials/send: email sent; the send record was not written: ${result.forLog()}")
    }

    /** What went wrong, without Firestore's message (it can hold the document's path). */
    private fun WriteResult.forLog(): String = (this as? WriteResult.Failed)?.code ?: javaClass.simpleName

    /** One line of the record as iOS `sendLineSnapshot` gives it, from the sent line. */
    private fun recordLine(row: JsonObject): JsonObject = JsonObject(mapOf(
        "materialId" to (row["id"] ?: JsonNull),
        "name" to (row["material"] ?: JsonNull),
        "quantity" to (row["quantity"] ?: JsonNull),
        "unit" to (row["unit"] ?: JsonNull),
        "brand" to (row["brand"] ?: JsonNull),
        "productCode" to (row["productCode"] ?: JsonNull),
        "lengthDisplay" to (row["lengthDisplay"] ?: JsonNull),
        "orderUnit" to (row["orderUnit"] ?: JsonNull),
        "contentAmount" to (row["contentAmount"] ?: JsonNull),
        "contentMeasure" to (row["contentMeasure"] ?: JsonNull),
        "quantityText" to (row["quantityText"] ?: JsonNull),
    ))

    companion object {
        /** RULEBOOK §2 action id (iOS `UnlistedOfflineAction.sendMaterialRequest`): not in `OFFLINE_ACTIONS`, so online only. */
        const val ACTION = "materials.send_request"

        /**
         * The longest one press waits for the transport: the sign-in and App Check tokens and the 20 s call
         * ([MaterialRequestEmailPayload.TIMEOUT_MS], iOS `requestTimeout`) each have their own limit inside it; this is the
         * backstop for the whole, as the send cannot be cancelled. Plumbing, not a rule.
         */
        const val SEND_LIMIT_MS = 3L * MaterialRequestEmailPayload.TIMEOUT_MS
        private const val LAST_SENT_AT = "lastSentAt"
        private const val LAST_SENT_AT_TOKEN = "__material_last_sent_at__"
        /** The record's instants (iOS `materialSendRecordPayload` turns the same three into Timestamps). */
        private val INSTANT_FIELDS = setOf("sentAt", "materialsDate", "deliveryRequiredAt")
    }
}
