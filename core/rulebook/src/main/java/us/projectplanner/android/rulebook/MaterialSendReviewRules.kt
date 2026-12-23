package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Sending a quote or an order (parity A49, RULEBOOK 1.135.0 "Sending a quote or an order", P400, P401; web
// `lib/canonical/materialSendReview.ts`). iOS twin: `MaterialsSendListSheet.beginSend` and the "Review materials" sheet
// (`MaterialsResendIncludeExcludeSheet`), which still decide these in Swift (iOS `cd9b924` has no `CanonicalBusinessEngine`
// wrapper for them yet; the rulebook moved iOS's behaviour and words into these exports). One wholesaler per order,
// which ticked lines need the resend review and the review's words are the rulebook's; Kotlin passes the values in and
// returns the answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asStrings(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/** `materialOrderWholesalerCheck`'s answer: [ok], else [message] (`MATERIAL_ORDER_ONE_WHOLESALER_MESSAGE`). */
data class MaterialWholesalerCheck(val ok: Boolean, val message: String?)

/**
 * `materialOrderWholesalerCheck({ requestType, wholesalerIds })` (P400): an `order` whose ticked contacts belong to more
 * than one wholesaler is refused; a quote never is, and one-off addresses only (no wholesaler) are fine. [wholesalerIds]
 * are the wholesalers of the ticked contacts (the rulebook trims them, ignores case and blanks). Null without an answer,
 * or a refusal without its message. iOS: `beginSend`'s `wholesalerIds.count > 1` (Swift).
 */
suspend fun RulebookEngine.materialOrderWholesalerCheck(requestType: String, wholesalerIds: List<String>): MaterialWholesalerCheck? {
    val input = JsonObject(mapOf("requestType" to JsonPrimitive(requestType), "wholesalerIds" to JsonArray(wholesalerIds.map(::JsonPrimitive))))
    val row = call("materialOrderWholesalerCheck", args(input)).valueOrNull() as? JsonObject ?: return null
    val ok = row["ok"].asBool() ?: return null
    val message = row["message"].asText()
    if (!ok && message == null) return null
    return MaterialWholesalerCheck(ok, message)
}

/** `MATERIAL_ORDER_ONE_WHOLESALER_TITLE` ("Multiple wholesalers"), the alert's title. iOS: the "Multiple wholesalers" alert (Swift text). */
suspend fun RulebookEngine.materialOrderOneWholesalerTitle(): String? =
    constant("MATERIAL_ORDER_ONE_WHOLESALER_TITLE").valueOrNull().asText()

/** `MATERIAL_ORDER_ONE_WHOLESALER_MESSAGE` ("Orders can only go to one wholesaler at a time."). iOS: the alert's message (Swift text). */
suspend fun RulebookEngine.materialOrderOneWholesalerMessage(): String? =
    constant("MATERIAL_ORDER_ONE_WHOLESALER_MESSAGE").valueOrNull().asText()

/** One ticked line for [partitionMaterialsForResend]: its id and its stored status (the rulebook reads any spelling). */
data class ResendLine(val id: String, val status: String?)

/**
 * `partitionMaterialsForResend`'s answer: the line ids already sent for quote, already ordered and new, each in the
 * order given, and whether the "Review materials" sheet shows ([needsDialog]).
 */
data class ResendPartition(
    val alreadyQuoted: List<String>,
    val alreadyOrdered: List<String>,
    val fresh: List<String>,
    val needsDialog: Boolean,
)

/**
 * `partitionMaterialsForResend(lines: [{ id, status }], requestType)` (P401). `needsDialog`: a quote when a line was
 * already sent for quote; an order when a line was already sent for quote or ordered. Null without an answer. iOS:
 * `beginSend`'s `alreadyQuoted` / `alreadyOrdered` / `fresh` / `needsDialog` (Swift).
 */
suspend fun RulebookEngine.partitionMaterialsForResend(lines: List<ResendLine>, requestType: String): ResendPartition? {
    val rows = JsonArray(lines.map { line -> JsonObject(mapOf("id" to JsonPrimitive(line.id), "status" to JsonPrimitive(line.status.orEmpty()))) })
    val row = call("partitionMaterialsForResend", args(rows, JsonPrimitive(requestType))).valueOrNull() as? JsonObject ?: return null
    return ResendPartition(
        alreadyQuoted = row["alreadyQuoted"].asStrings() ?: return null,
        alreadyOrdered = row["alreadyOrdered"].asStrings() ?: return null,
        fresh = row["fresh"].asStrings() ?: return null,
        needsDialog = row["needsDialog"].asBool() ?: return null,
    )
}

/** `resendHeadline(quotedCount, orderedCount)`: the review's first line. Null without an answer. iOS: `MaterialsResendIncludeExcludeSheet.headline` (Swift). */
suspend fun RulebookEngine.resendHeadline(quotedCount: Int, orderedCount: Int): String? =
    call("resendHeadline", args(JsonPrimitive(quotedCount), JsonPrimitive(orderedCount))).valueOrNull().asText()

/** `resendSubheadline(requestType)`: the review's second line. Null without an answer. iOS: `MaterialsResendIncludeExcludeSheet.subheadline` (Swift). */
suspend fun RulebookEngine.resendSubheadline(requestType: String): String? =
    call("resendSubheadline", args(JsonPrimitive(requestType))).valueOrNull().asText()

/** `MATERIAL_RESEND_REVIEW_COPY`: the "Review materials" sheet's title, section titles, hint and buttons. */
data class ResendReviewCopy(
    val title: String,
    val alreadyQuotedTitle: String,
    val alreadyOrderedTitle: String,
    val newItemsTitle: String,
    val excludeHint: String,
    val cancelLabel: String,
    val continueLabel: String,
)

/** `MATERIAL_RESEND_REVIEW_COPY`. Null without an answer or a missing word. iOS: the sheet's Swift texts. */
suspend fun RulebookEngine.materialResendReviewCopy(): ResendReviewCopy? {
    val row = constant("MATERIAL_RESEND_REVIEW_COPY").valueOrNull() as? JsonObject ?: return null
    return ResendReviewCopy(
        title = row["title"].asText() ?: return null,
        alreadyQuotedTitle = row["alreadyQuotedTitle"].asText() ?: return null,
        alreadyOrderedTitle = row["alreadyOrderedTitle"].asText() ?: return null,
        newItemsTitle = row["newItemsTitle"].asText() ?: return null,
        excludeHint = row["excludeHint"].asText() ?: return null,
        cancelLabel = row["cancelLabel"].asText() ?: return null,
        continueLabel = row["continueLabel"].asText() ?: return null,
    )
}
