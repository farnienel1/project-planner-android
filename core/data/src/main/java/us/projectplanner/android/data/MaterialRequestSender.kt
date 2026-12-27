package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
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
import us.projectplanner.android.data.write.afterwardsScope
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
import us.projectplanner.android.rulebook.MaterialSendWrite
import us.projectplanner.android.rulebook.materialSendRecordCreateDocument
import us.projectplanner.android.rulebook.materialSendRetryStep
import us.projectplanner.android.rulebook.materialSendStatusUpdate
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.syncWriteAllowed
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.writeMetadataFields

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
     * service refused, which the sender is told and [recipientCount] leaves out (web, owner decision 3 Nov). Not [recorded]:
     * the server refused the record of it or the new status of a line, so the list or the history does not show the send.
     */
    data class Sent(val recipientCount: Int, val itemCount: Int, val refused: List<String> = emptyList(), val recorded: Boolean = true) : MaterialSendResult

    /** Not sent: the rulebook's own sentence (who may send, the recipient check). */
    data class Refused(val message: String) : MaterialSendResult

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE` (quote and order emails are online only, RULEBOOK §2). */
    data class OnlineOnly(val message: String) : MaterialSendResult

    /** The function refused it; [reason] is its text (iOS "Email not sent: …"). */
    data class EmailRefused(val reason: String) : MaterialSendResult

    /**
     * No answer in time, or not confirmed: it may have gone; Send again is safe (iOS `MaterialSendUnconfirmedError`).
     * [message]: `MATERIAL_SEND_UNCONFIRMED_SAFE_MESSAGE`; null without an answer, and the screen still says it may have gone.
     */
    data class Unconfirmed(val message: String?) : MaterialSendResult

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
 *   The request id is the send record's id. While an earlier press of the same email is not confirmed, or is still being
 *   recorded, it is that press's id: the function never emails it twice (iOS `MaterialRequestRetryIds`), and one email
 *   has one record, also when Quote or Order is pressed, the page left, opened again and the button pressed again
 *   (iOS gives each press its own record). The same email is the same words for the same lines: two days' lists of a job
 *   can read alike and are two emails (iOS compares the words only).
 * - **Trying again by itself**: `materialSendRetryStep` after a dropped connection or an unconfirmed send, with the same
 *   request id (iOS `MaterialRequestSendRetry`); no answer from it stops.
 * - **After a send**: the send record from `materialSendRecordCreateDocument`, written whole on its new id with
 *   `writeMetadataFields(uid, 'android')`, and each line's `materialSendStatusUpdate(status, requestType, now)` (this phone's
 *   time, as iOS) as a partial update with the same metadata. Both are asked before the email goes as well: without an
 *   answer nothing is sent, and one that fails only afterwards leaves that first one to be stored, so a sent order is never
 *   in no history. All of it is handed to Firestore at once, the record first, and waited for once ([storeSend]): what the
 *   phone holds by then goes out later, also when the app is closed. As iOS, a failed status or record write does not undo
 *   or hide the send; unlike iOS and web, which only log it, the sender is told ([MaterialSendResult.Sent.recorded],
 *   [lateRefused]).
 * - **An address the email service refused** (web `MaterialsSendListSheet.tsx`, owner decision 3 Nov; iOS only logs it):
 *   the sender is told which, and how many it went to, as the function answered, and the record leaves that address out
 *   (owner, 26 Dec 2026, for all three apps). When every address is refused the function answers an error: nothing is
 *   recorded and no line changes.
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
    /** The server refused what a send stores only after the wait for it: the page has said "sent" by then. */
    private val lateRefused: (Session, MaterialSendInput) -> Unit = { _, _ -> },
    /** Outlives the page, for an answer that comes after the wait. */
    private val later: CoroutineScope = afterwardsScope { log("materials/send: a late answer was not dealt with: ${it.javaClass.simpleName}") },
    /** [engine] as the page asks it ([maySend], [offlineAllowed]). A send never waits for the rules: the email may have gone, and must be recorded. */
    private val pages: RulebookEngine = engine,
) : MaterialEmailSending {
    override val connection: StateFlow<Boolean> get() = online

    /** One email's request id, and the presses of it in the order they were made: the last one's answer says whether the id is still wanted. */
    private class Kept(val requestId: String) {
        val presses = mutableListOf<Any>()

        /** Whom the email greets, and how many presses are sending it now. */
        var names = emptyMap<String, String>()
        var sending = 0

        /** One of the presses was not confirmed: the email may have gone. */
        var unconfirmed = false
    }

    /** Emails not confirmed and recorded yet, by their lines' ids and content signature (iOS `MaterialRequestRetryIds`). */
    private val retryIds = HashMap<String, Kept>()

    override suspend fun maySend(session: Session): Boolean? {
        val role = pages.taskViewerRole(session.userDocument) ?: return null
        return pages.canSendMaterialOrders(role)
    }

    override suspend fun offlineAllowed(): Boolean? =
        pages.offlineAvailability(ACTION)?.let { it == OfflineAvailability.ALLOWED_OFFLINE }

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
        // Each address's own name, as the call names the address; the first of two recipients with one address, as on web.
        val keys = engine.materialRecipientEmailKeys(input.recipients.map { it.email }) ?: return unavailable
        val materialsDate = engine.organizationDayStartMs(input.dayKey, session.timeZone) ?: return unavailable
        val names = keys.zip(input.recipients) { key, recipient -> key to recipient.name }.asReversed().toMap()

        val freshId = newId()
        val draft = MaterialEmailRequest(
            organizationId = session.organizationId,
            senderUid = session.uid,
            requestType = input.requestType,
            jobId = input.jobId,
            jobNumber = input.jobNumber,
            siteName = input.siteName,
            siteAddress = input.siteAddress,
            lines = lines,
            to = check.to,
            sendAsPlainText = input.sendAsPlainText,
            deliveryRequiredAt = delivery,
            // Of somebody whose own company is another one this company's number (1.195.0), which [Session.user] holds.
            senderPhone = session.user.text("mobileNumber"),
            requestId = freshId,
            names = check.to.mapNotNull { address -> names[address]?.let { address to it } }.toMap(),
        )
        val signature = input.lines.map { it.text("id") }.toString() + MaterialRequestEmailPayload.contentSignature(draft)
        val press = Any()
        val kept = synchronized(retryIds) {
            retryIds.getOrPut(signature) { Kept(freshId) }.also {
                it.presses += press
                // While it is being sent or may have gone it stays word for word the same, a name put right since included:
                // with other names it could reach the supplier twice.
                if (it.sending++ == 0 && !it.unconfirmed) it.names = draft.names
            }
        }
        val requestId = kept.requestId
        val request = draft.copy(requestId = requestId, names = kept.names)

        // Once the email request leaves, it and the records of it always finish, even if the person leaves the page
        // (the screen's scope is cancelled): otherwise a sent email could have no status, record or message. Because
        // nothing can cancel it, the transport has its own limit ([SEND_LIMIT_MS]): past it the press is "not
        // confirmed" (the request id is kept, so Send again never emails it twice), never a spinner for ever.
        return withContext(NonCancellable) {
            val record = SendRecord(input, lines, sentBy, requestId, materialsDate, delivery)
            val before = whatIsStored(session, record)
            if (before == null) {
                // This press counts, as one without a connection does: an earlier one may still be sending this email, and pressed
                // again after that ended it must still be the same email, never a second one to the supplier.
                synchronized(retryIds) { kept.sending-- }
                return@withContext unavailable
            }
            when (val answer = sendWithRetries(request).also { ended(kept, it) }) {
                is MaterialEmailAnswer.Sent -> {
                    if (answer.deduped) log("materials/send: already sent earlier with this request id; not sent again")
                    if (answer.failed.isNotEmpty()) log("materials/send: addresses refused: ${answer.failed.size}")
                    val recorded = try {
                        storeSend(session, record, before, keys, refused = answer.failed)
                    } finally {
                        // Only now is the same email a new one, unless it was pressed again meanwhile: that press may end as
                        // not confirmed, and its Send again is still this email.
                        synchronized(retryIds) {
                            kept.sending--
                            if (retryIds[signature] === kept && kept.presses.lastOrNull() === press) retryIds.remove(signature)
                        }
                    }
                    MaterialSendResult.Sent(
                        recipientCount = if (answer.failed.isEmpty()) input.recipients.size else answer.sentCount,
                        itemCount = input.lines.size,
                        refused = answer.failed,
                        recorded = recorded,
                    )
                }
                MaterialEmailAnswer.StillSending -> {
                    // The press that is sending it says how it ended, not this one. After a press that was not confirmed there may be
                    // none: the function answers this for some minutes more, so it is still not confirmed.
                    if (synchronized(retryIds) { kept.unconfirmed.also { kept.presses -= press } }) unconfirmed() else MaterialSendResult.StillSending
                }
                MaterialEmailAnswer.Unconfirmed -> unconfirmed()
                MaterialEmailAnswer.NoConnection -> engine.offlineOnlineOnlyMessage()?.let { MaterialSendResult.OnlineOnly(it) } ?: unavailable
                MaterialEmailAnswer.NotSignedIn -> MaterialSendResult.NotSignedIn
                MaterialEmailAnswer.NotConfigured -> MaterialSendResult.NotConfigured
                is MaterialEmailAnswer.Refused -> MaterialSendResult.EmailRefused(answer.reason)
            }
        }
    }

    /** What a send's record is made of ([document]). */
    private class SendRecord(
        val input: MaterialSendInput, val lines: List<JsonObject>, val sentBy: String, val id: String, val materialsDate: Long, val delivery: String?,
    )

    /** What a send stores, as the rulebook gave it before the email went: each line's new status by the one it has, and the record of everybody. */
    private class Stored(val statuses: Map<String?, MaterialSendWrite>, val record: MaterialSendWrite)

    /** [Stored] for [record], and what every write needs, which the engine then holds; null without an answer: nothing is sent. */
    private suspend fun whatIsStored(session: Session, record: SendRecord): Stored? {
        if (engine.syncWriteAllowed(SyncWriteTrigger.USER_ACTION) == null || engine.writeMetadataFields(session.uid) == null) return null
        val at = nowMs()
        val statuses = record.input.lines.map { it.text("status") }.distinct()
            .associateWith { engine.materialSendStatusUpdate(it, record.input.requestType, at) ?: return null }
        return Stored(statuses, document(record, record.input.recipients, at) ?: return null)
    }

    /** One that was sent counts as being sent until its records are written: pressed again before that, it is still this email. */
    private fun ended(kept: Kept, answer: MaterialEmailAnswer) = synchronized(retryIds) {
        if (answer !is MaterialEmailAnswer.Sent) kept.sending--
        if (answer == MaterialEmailAnswer.Unconfirmed) kept.unconfirmed = true
    }

    private suspend fun unconfirmed() = MaterialSendResult.Unconfirmed(engine.textConstant("MATERIAL_SEND_UNCONFIRMED_SAFE_MESSAGE"))

    /** The call, and the call again while `materialSendRetryStep` says so; each one within [SEND_LIMIT_MS]. */
    private suspend fun sendWithRetries(request: MaterialEmailRequest): MaterialEmailAnswer {
        var retries = 0
        // The first try may have gone, whatever the second one says (signed out, no connection, refused): never "not sent", and
        // never "being sent" either. The function answers that as long as it remembers the first, and nothing checks it again.
        var maybeSent = false
        while (true) {
            val answer = withTimeoutOrNull(SEND_LIMIT_MS) { transport.send(request) } ?: MaterialEmailAnswer.Unconfirmed
            val failure = when (answer) {
                MaterialEmailAnswer.NoConnection -> "connection"
                MaterialEmailAnswer.Unconfirmed -> "unconfirmed".also { maybeSent = true }
                is MaterialEmailAnswer.Sent -> return answer
                else -> return if (maybeSent) MaterialEmailAnswer.Unconfirmed else answer
            }
            when (val step = engine.materialSendRetryStep(failure, online.value, retries, hasRequestId = true)) {
                is MaterialSendRetryStep.Retry -> delay(step.afterMillis)
                is MaterialSendRetryStep.Stop, null -> return if (maybeSent) MaterialEmailAnswer.Unconfirmed else answer
            }
            retries++
        }
    }

    /**
     * Hands the send record and then every line's status to Firestore, without waiting in between, and waits once for the
     * server; false when it refused one of them. Each is a write of its own: in one batch all would be refused together, for a
     * line deleted meanwhile, and for a manager's second press of the same email (the security rules let a record be added
     * but changed by an admin only; [FirestoreWriter.create] looks whether it is there).
     */
    private suspend fun storeSend(session: Session, record: SendRecord, before: Stored, keys: List<String>, refused: List<String>): Boolean = coroutineScope {
        val handedOver = CompletableDeferred<Unit>()
        val refusals = Refusals(session, record.input)
        val history = async {
            recordSend(session, record, before, keys, refused, refusals) { handedOver.complete(Unit) }.also { if (!it) refusals.known(); handedOver.complete(Unit) }
        }
        handedOver.await()
        val statuses = recordStatuses(session, record.input, before, refusals)
        history.await() && statuses
    }

    /** That a send could not be stored is said once: beside "sent" when something of it is refused by then ([known]), else over the app ([late]). */
    private inner class Refusals(private val session: Session, private val input: MaterialSendInput) {
        private val said = AtomicBoolean()

        fun known() = said.set(true)

        fun late() {
            if (said.compareAndSet(false, true)) lateRefused(session, input)
        }
    }

    /**
     * Each sent line's next status (iOS `updateMaterialWorkflowStatuses`): the rulebook's fields for a send at this
     * phone's time ([before]'s without an answer now), and the write metadata. The current status is the line reader's (iOS
     * reads the server copy first; the list is a live listener). Each line is an update of its own, all of them handed over at
     * once, as web does: one deleted meanwhile is refused alone, also when the others go out after the app was closed.
     */
    private suspend fun recordStatuses(session: Session, input: MaterialSendInput, before: Stored, refusals: Refusals): Boolean = coroutineScope {
        val sentAt = nowMs()
        val updates = before.statuses.mapValues { (status, asked) -> engine.materialSendStatusUpdate(status, input.requestType, sentAt) ?: asked }
        input.lines.mapNotNull { line ->
            val id = line.text("id") ?: return@mapNotNull null
            val (fields, tokens) = stored(updates.getValue(line.text("status")))
            async {
                written("a line's status", refusals) { late ->
                    writer.update(
                        path = "organizations/${session.organizationId}/materials/$id", write = RulebookWrite(fields), uid = session.uid,
                        trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true, tokens = tokens, onSettledAfterTimeout = late,
                    )
                }
            }
        }.awaitAll().all { it }
    }

    /**
     * Whether [write] is stored, or held by Firestore to go out later. A line that is gone has no status to change (iOS
     * passes over it). A refusal that comes after the wait is taken the same way. Both go to [refusals].
     */
    private suspend fun written(what: String, refusals: Refusals, write: suspend (late: (Throwable?) -> Unit) -> WriteResult): Boolean {
        fun WriteResult.isStored(): Boolean {
            if (this is WriteResult.Saved || this is WriteResult.PendingSync) return true
            log("materials/send: email sent; $what was not written: ${forLog()}")
            return this is WriteResult.Refused
        }
        return write { error -> if (error != null) later.launch { if (!writer.outcomeOf(error).isStored()) refusals.late() } }.isStored().also { if (!it) refusals.known() }
    }

    /**
     * The send record (iOS `saveMaterialSendRecord` / `materialSendRecordPayload`), from `materialSendRecordCreateDocument`.
     * It names those the email reached: the addresses the email function answered as [refused] are left out (owner, 26 Dec
     * 2026; web `MaterialsSendListSheet.proceedSend`), so no history and no wholesaler's last order holds them. Without an
     * answer now it is [before]'s, unless that one names somebody refused. [keys]: `materialRecipientEmailKey` of each recipient.
     * [handedOver]: Firestore has it. False when there is no record of the send.
     */
    private suspend fun recordSend(
        session: Session, record: SendRecord, before: Stored, keys: List<String>, refused: List<String>, refusals: Refusals, handedOver: () -> Unit,
    ): Boolean {
        val reached = reached(record.input.recipients, keys, refused)
        if (reached == null) {
            log("materials/send: email sent; no rulebook answer for the refused addresses")
            return false
        }
        if (reached.isEmpty()) {
            log("materials/send: every address refused; no send record")
            return true
        }
        val document = document(record, reached, nowMs()) ?: before.record.takeIf { reached.size == record.input.recipients.size }
        if (document == null) {
            log("materials/send: email sent; no rulebook answer for the send record")
            return false
        }
        val (fields, tokens) = stored(document)
        return written("the send record", refusals) { late ->
            writer.create(
                path = "organizations/${session.organizationId}/materialSendRecords/${record.id}", fields = JsonObject(fields.filterValues { it !is JsonNull }), uid = session.uid,
                trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true, tokens = tokens, onSettledAfterTimeout = late, onSending = handedOver,
            )
        }
    }

    /** `materialSendRecordCreateDocument` of [record] sent [at] to [recipients]; null without an answer. */
    private suspend fun document(record: SendRecord, recipients: List<MaterialSendRecipient>, at: Long): MaterialSendWrite? {
        val input = record.input
        val fields = linkedMapOf<String, JsonElement>(
            "id" to JsonPrimitive(record.id),
            "projectId" to JsonPrimitive(input.jobId),
            "requestType" to JsonPrimitive(input.requestType),
            "sentAt" to JsonPrimitive(at),
            "sentBy" to JsonPrimitive(record.sentBy),
            "recipients" to JsonArray(recipients.map { r ->
                JsonObject(mapOf("name" to JsonPrimitive(r.name), "email" to JsonPrimitive(r.email), "wholesalerName" to (r.wholesalerName?.let(::JsonPrimitive) ?: JsonNull)))
            }),
            "lines" to JsonArray(record.lines.map(::recordLine)),
            "materialsDate" to JsonPrimitive(record.materialsDate),
        )
        record.delivery?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }?.let { fields["deliveryRequiredAt"] = JsonPrimitive(it) }
        return engine.materialSendRecordCreateDocument(JsonObject(fields))
    }

    /** [recipients] without the [refused] addresses, compared by `materialRecipientEmailKey` ([keys]: the recipients' own); null without its answer. */
    private suspend fun reached(recipients: List<MaterialSendRecipient>, keys: List<String>, refused: List<String>): List<MaterialSendRecipient>? {
        if (refused.isEmpty()) return recipients
        val out = (engine.materialRecipientEmailKeys(refused) ?: return null).toSet()
        return recipients.zip(keys).filterNot { (_, key) -> key in out }.map { (recipient, _) -> recipient }
    }

    /**
     * [write]'s fields with the instants the rulebook names (epoch milliseconds) as Timestamps (iOS
     * `ScriptFirestoreValue.timestamp`), through the writer's tokens.
     */
    private fun stored(write: MaterialSendWrite): Pair<JsonObject, Map<String, Any?>> {
        val tokens = LinkedHashMap<String, Any?>()
        val fields = write.set.mapValues { (key, value) ->
            val ms = (value as? JsonPrimitive)?.takeIf { key in write.timestampFields && !it.isString }?.content?.toDoubleOrNull()?.toLong()
                ?: return@mapValues value
            val token = "__material_send_${key}__"
            tokens[token] = writer.timestamp(ms)
            JsonPrimitive(token)
        }
        return JsonObject(fields) to tokens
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
    }
}
