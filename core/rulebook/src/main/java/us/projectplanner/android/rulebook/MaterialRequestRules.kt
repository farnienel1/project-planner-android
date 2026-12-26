package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// The materials quote and order emails (parity A49, RULEBOOK §16 "Material quotes and orders", §1 "Partial writes
// only"; web `lib/canonical/materialOrderAccess.ts`, `operationsDocuments.ts`). iOS: `CanonicalBusinessEngine`
// `canSendMaterialOrders`, `materialOrderRecipientCheck`, `materialOrderTypedRecipientsMax` /
// `materialOrderTypedRecipientsMessage` (`Rulebook+MaterialOrderAccess.swift`), `materialSendStatusWriteFields` and
// `materialSendRecordCreateFields` (`Rulebook+OperationsDocuments.swift`; here inside `materialSendStatusUpdate` and
// `materialSendRecordCreateDocument`, web `materialSend.ts`). Who may send, which addresses go, the line's
// next status and the stored send record are the rulebook's; Kotlin passes the values in and returns the answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asStrings(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/**
 * `canSendMaterialOrders(role)`: admins and super admins outside operative mode, and managers (RULEBOOK 1.15.0 §16).
 * [role] is the rulebook's role (`taskViewerRole(users/{uid})`, iOS `UserStore.staffAccountRole`). Null without an
 * answer. iOS: `CanonicalBusinessEngine.canSendMaterialOrders`.
 */
suspend fun RulebookEngine.canSendMaterialOrders(role: JsonElement): Boolean? =
    call("canSendMaterialOrders", args(role)).valueOrNull().asBool()

/**
 * `materialOrderRecipientCheck`'s answer. When [ok]: [saved] (saved wholesaler contacts) and [typed] (addresses not
 * saved on a wholesaler), each trimmed, lower case and once, never the sender ([self] says the sender was in the list:
 * the function copies them by `ccCaller`). When not: [message] is the rulebook's sentence and [reason] its key
 * (`invalid`, `too_many_typed`, `none`).
 */
data class MaterialRecipientCheck(
    val ok: Boolean,
    val reason: String?,
    val message: String?,
    val saved: List<String>,
    val typed: List<String>,
    val self: Boolean,
) {
    /** The `to` of the `material_request` call: the saved contacts, then the typed addresses, as the check gave them. */
    val to: List<String> get() = saved + typed
}

/**
 * `materialOrderRecipientCheck({ recipients, savedContactEmails, senderEmail })`. Null without an answer. iOS:
 * `CanonicalBusinessEngine.materialOrderRecipientCheck(recipients:savedContactEmails:senderEmail:)`.
 */
suspend fun RulebookEngine.materialOrderRecipientCheck(
    recipients: List<String>,
    savedContactEmails: List<String>,
    senderEmail: String?,
): MaterialRecipientCheck? {
    val input = JsonObject(
        mapOf(
            "recipients" to JsonArray(recipients.map(::JsonPrimitive)),
            "savedContactEmails" to JsonArray(savedContactEmails.map(::JsonPrimitive)),
            "senderEmail" to str(senderEmail),
        ),
    )
    val row = call("materialOrderRecipientCheck", args(input)).valueOrNull() as? JsonObject ?: return null
    val ok = row["ok"].asBool() ?: return null
    return MaterialRecipientCheck(
        ok = ok,
        reason = row["reason"].asText(),
        message = row["message"].asText(),
        saved = if (ok) row["saved"].asStrings() ?: return null else emptyList(),
        typed = row["typed"].asStrings() ?: if (ok) return null else emptyList(),
        self = row["self"].asBool() ?: false,
    )
}

/**
 * `materialRecipientEmailKey(email)` (1.147.0, P403) of each of [emails]: two addresses are one recipient when their keys
 * are equal. Null when any has no answer. iOS has no wrapper; web: `MaterialsSendListSheet.tsx`.
 */
suspend fun RulebookEngine.materialRecipientEmailKeys(emails: List<String>): List<String>? =
    emails.map { call("materialRecipientEmailKey", args(JsonPrimitive(it))).valueOrNull().asText() ?: return null }

/** `MATERIAL_ORDER_TYPED_RECIPIENTS_MAX` (3): one-off addresses per send. iOS: `materialOrderTypedRecipientsMax`. */
suspend fun RulebookEngine.materialOrderTypedRecipientsMax(): Int? =
    (constant("MATERIAL_ORDER_TYPED_RECIPIENTS_MAX").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

/** `MATERIAL_ORDER_TYPED_RECIPIENTS_MESSAGE`. iOS: `materialOrderTypedRecipientsMessage`. */
suspend fun RulebookEngine.materialOrderTypedRecipientsMessage(): String? =
    constant("MATERIAL_ORDER_TYPED_RECIPIENTS_MESSAGE").valueOrNull().asText()

/** `MATERIAL_ORDER_SEND_REFUSED_MESSAGE` ("Only admins and managers can send quotes and orders."). */
suspend fun RulebookEngine.materialOrderSendRefusedMessage(): String? =
    constant("MATERIAL_ORDER_SEND_REFUSED_MESSAGE").valueOrNull().asText()

/**
 * `MATERIAL_ORDER_NO_RECIPIENT_MESSAGE` ("Choose a wholesaler contact or add an email address."), which
 * `materialOrderRecipientCheck` also answers for no recipient. iOS has no wrapper: its Quote and Order only go grey.
 */
suspend fun RulebookEngine.materialOrderNoRecipientMessage(): String? =
    constant("MATERIAL_ORDER_NO_RECIPIENT_MESSAGE").valueOrNull().asText()

/**
 * What a send stores (1.147.0, P404): the fields ([set]), and which of them ([timestampFields]) are instants, given as
 * epoch milliseconds and stored as Timestamps.
 */
data class MaterialSendWrite(val set: JsonObject, val timestampFields: List<String>)

private fun JsonElement?.asSendWrite(): MaterialSendWrite? {
    val row = this as? JsonObject ?: return null
    return MaterialSendWrite(row["set"] as? JsonObject ?: return null, row["timestampFields"].asStrings() ?: return null)
}

/**
 * `materialSendStatusUpdate(currentStatus, requestType, sentAtMs)`: a sent line's partial update: an order makes the line
 * `ordered`, a quote `sentForQuote` (an ordered line stays ordered), with what was sent and when. [requestType] is
 * `quote` / `order` (the rulebook reads either case). Null without an answer. iOS: `materialSendStatusWriteFields`, with
 * `lastSentAt` added in Swift (`FirebaseBackend.updateMaterialWorkflowStatuses`).
 */
suspend fun RulebookEngine.materialSendStatusUpdate(currentStatus: String?, requestType: String, sentAtMs: Long): MaterialSendWrite? =
    call("materialSendStatusUpdate", args(str(currentStatus), JsonPrimitive(requestType), JsonPrimitive(sentAtMs))).valueOrNull().asSendWrite()

/**
 * `materialSendRecordCreateDocument(input)`: a new `materialSendRecords` document (written once; `requestType` Quote /
 * Order; `deliveryRequiredAt` only on an order; each line's `quantityText`). Instants go in as epoch milliseconds. Null
 * without an answer, and without an id, a job or `sentAt`. iOS: `CanonicalBusinessEngine.materialSendRecordCreateFields`,
 * with the instants named in Swift (`FirebaseBackend.materialSendRecordPayload`).
 */
suspend fun RulebookEngine.materialSendRecordCreateDocument(input: JsonObject): MaterialSendWrite? =
    call("materialSendRecordCreateDocument", args(input)).valueOrNull().asSendWrite()
