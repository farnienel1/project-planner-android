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
// `materialSendRecordCreateFields` (`Rulebook+OperationsDocuments.swift`). Who may send, which addresses go, the line's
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
 * `materialRecipientEmailKey(email)` of each of [emails], in order: what a send compares addresses by, also the ones the
 * email function answers with (RULEBOOK §16, 1.147.0). Null without an answer. iOS has no wrapper yet; web:
 * `MaterialsSendListSheet.tsx`.
 */
suspend fun RulebookEngine.materialRecipientEmailKeys(emails: List<String>): List<String>? {
    if (emails.isEmpty()) return emptyList()
    return batchInTrips(emails.map { RuleCall("materialRecipientEmailKey", args(JsonPrimitive(it))) }).map { it.valueOrNull().asText() ?: return null }
}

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
 * `materialSendStatusWriteFields(currentStatus, requestType)` → `{ status, lastSentRequestType }`: an order makes the
 * line `ordered`, a quote `sentForQuote` (an ordered line stays ordered). [requestType] is `quote` / `order` (the
 * rulebook reads either case). Null without an answer. iOS: `CanonicalBusinessEngine.materialSendStatusWriteFields`.
 */
suspend fun RulebookEngine.materialSendStatusWriteFields(currentStatus: String?, requestType: String): JsonObject? {
    val row = call("materialSendStatusWriteFields", args(str(currentStatus), JsonPrimitive(requestType))).valueOrNull() as? JsonObject
        ?: return null
    if (row["status"].asText() == null || row["lastSentRequestType"].asText() == null) return null
    return row
}

/**
 * `materialSendRecordCreateFields(input)`: the stored shape of a new `materialSendRecords` document (written once;
 * `requestType` Quote / Order; `deliveryRequiredAt` only on an order; each line's `quantityText`). Instants go in and
 * come back as epoch milliseconds. Null without an answer. iOS: `CanonicalBusinessEngine.materialSendRecordCreateFields`
 * (`FirebaseBackend.materialSendRecordPayload`).
 */
suspend fun RulebookEngine.materialSendRecordCreateFields(input: JsonObject): JsonObject? =
    call("materialSendRecordCreateFields", args(input)).valueOrNull() as? JsonObject
