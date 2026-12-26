package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// The Send list's one-off addresses, each sent line's quantity fields and what to do when a send fails (parity A49;
// RULEBOOK §28 "The send sheet and what a send writes" and "When a send fails", 1.147.0 / 1.160.0, P79, P402, P403,
// P405; web `lib/canonical/materialSend.ts`). iOS decides these in Swift and has no wrapper yet:
// `MaterialsSendListSheet.pendingOneOff` / `oneOffNeedsName` / `effectiveOneOffRecipients`,
// `formattedLengthSpecification` and `MaterialRequestSendRetry`.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** What a typed name and email come to: [recipient] when they may be sent to, or [needsName]: an email with no name. */
data class TypedRecipient(val recipient: Pair<String, String>?, val needsName: Boolean)

/** `materialOneOffRecipient(name, email)` and `materialOneOffNeedsName(name, email)`. Null without an answer. */
suspend fun RulebookEngine.materialOneOffRecipient(name: String, email: String): TypedRecipient? {
    val typed = args(JsonPrimitive(name), JsonPrimitive(email))
    val (recipient, needsName) = batch(listOf(RuleCall("materialOneOffRecipient", typed), RuleCall("materialOneOffNeedsName", typed))).map { it.valueOrNull() ?: return null }
    val needs = (needsName as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    if (recipient is JsonNull) return TypedRecipient(null, needs)
    val row = recipient as? JsonObject ?: return null
    return TypedRecipient((row["name"].asText() ?: return null) to (row["email"].asText() ?: return null), needs)
}

/** `MATERIAL_ONE_OFF_NEEDS_NAME_MESSAGE` ("Add a name to include this email."). */
suspend fun RulebookEngine.materialOneOffNeedsNameMessage(): String? = constant("MATERIAL_ONE_OFF_NEEDS_NAME_MESSAGE").valueOrNull().asText()

/** The one-off rows with a typed one in; [message]: refused (a fourth typed address), the rows as they were. */
data class OneOffRecipientRows(val rows: List<JsonObject>, val message: String?)

/**
 * `materialOneOffRecipientsWith(rows, recipient, { savedContactEmails, senderEmail })`: [rows] with [recipient] last,
 * in place of a row with the same address. A saved wholesaler contact and the sender take none of the three places.
 * Each row has at least an `email` and comes back as given. Null without an answer.
 */
suspend fun RulebookEngine.materialOneOffRecipientsWith(
    rows: List<JsonObject>,
    recipient: JsonObject,
    savedContactEmails: List<String>,
    senderEmail: String?,
): OneOffRecipientRows? {
    val known = JsonObject(mapOf(
        "savedContactEmails" to JsonArray(savedContactEmails.map(::JsonPrimitive)),
        "senderEmail" to (senderEmail?.let(::JsonPrimitive) ?: JsonNull),
    ))
    val answer = call("materialOneOffRecipientsWith", args(JsonArray(rows), recipient, known)).valueOrNull() as? JsonObject ?: return null
    val given = (answer["rows"] as? JsonArray ?: return null).map { it as? JsonObject ?: return null }
    return OneOffRecipientRows(given, answer["message"].asText())
}

/**
 * `materialSendLineQuantityFields(line)` for each line reader row: the quantity fields the email and the send record
 * carry (`quantity`, `unit`, `lengthDisplay` "50 m" for m and mm only, `orderUnit`, `contentAmount`, `contentMeasure`,
 * `quantityText`), in trips of [READ_EACH_PER_TRIP]. Null without an answer.
 */
suspend fun RulebookEngine.materialSendLineQuantityFields(lines: List<JsonObject>): List<JsonObject>? {
    if (lines.isEmpty()) return emptyList()
    val quantities = lines.map { line ->
        JsonObject(listOf("quantity", "unit", "orderUnit", "contentAmount", "contentMeasure", "quantityText").associateWith { line[it] ?: JsonNull })
    }
    return batchInTrips(quantities.map { RuleCall("materialSendLineQuantityFields", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/** `materialDraftSend`'s answer: [show] the banner, and the day ([dayKey]) it goes to with only its drafts ([lineIds]) ticked. */
data class MaterialDraftSend(val show: Boolean, val dayKey: String, val lineIds: List<String>)

/**
 * `materialDraftSend({ lines, selectedDayKey })` (1.169.0, P692): a job's "Draft ready to send" shows while any line of
 * the job is a draft, on any day. From 1.187.0 it goes to the nearest day with a draft (the earlier of two as near; the
 * first with no day chosen) and only that day's drafts are ticked; a draft without a day is in no day's list. [lines] is
 * every line of the job as its reader gives it. Null without an answer. iOS: none yet (`MaterialsDraftSendBanner`,
 * `materialsForSend`).
 */
suspend fun RulebookEngine.materialDraftSend(lines: List<JsonObject>, selectedDayKey: String?): MaterialDraftSend? {
    val rows = lines.map { line -> JsonObject(listOf("id", "dayKey", "status").associateWith { line[it] ?: JsonNull }) }
    val input = JsonObject(mapOf("lines" to JsonArray(rows), "selectedDayKey" to (selectedDayKey?.let(::JsonPrimitive) ?: JsonNull)))
    val answer = call("materialDraftSend", args(input)).valueOrNull() as? JsonObject ?: return null
    return MaterialDraftSend(
        show = (answer["show"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null,
        dayKey = answer["dayKey"].asText() ?: return null,
        lineIds = (answer["lineIds"] as? JsonArray)?.map { it.asText() ?: return null } ?: return null,
    )
}

/** `MATERIAL_NO_DATE_TEXT` (1.187.0): "No date", the heading of the lines with no day at all, below the days. iOS: none yet. */
suspend fun RulebookEngine.materialNoDateText(): String? = constant("MATERIAL_NO_DATE_TEXT").valueOrNull().asText()

/** `materialSendRetryStep`'s answer: try again after [Retry.afterMillis], or stop (`offline`: the online-only words). */
sealed interface MaterialSendRetryStep {
    data class Retry(val afterMillis: Long) : MaterialSendRetryStep
    data class Stop(val reason: String) : MaterialSendRetryStep
}

/**
 * `materialSendRetryStep({ failure, isOnline, retriesSoFar, hasRequestId })`: what to do after a failed send. [failure]
 * is `connection`, `unconfirmed`, `stillSending` or `refused`; [retriesSoFar] counts this press's own retries. Null
 * without an answer. iOS: `MaterialRequestSendRetry.action(after:isOnline:retriesSoFar:canRetry:)`.
 */
suspend fun RulebookEngine.materialSendRetryStep(failure: String, isOnline: Boolean, retriesSoFar: Int, hasRequestId: Boolean): MaterialSendRetryStep? {
    val input = JsonObject(mapOf(
        "failure" to JsonPrimitive(failure),
        "isOnline" to JsonPrimitive(isOnline),
        "retriesSoFar" to JsonPrimitive(retriesSoFar),
        "hasRequestId" to JsonPrimitive(hasRequestId),
    ))
    val step = call("materialSendRetryStep", args(input)).valueOrNull() as? JsonObject ?: return null
    return when (step["action"].asText()) {
        "retry" -> {
            val seconds = (step["afterSeconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
            MaterialSendRetryStep.Retry((seconds * 1_000).toLong())
        }
        "stop" -> MaterialSendRetryStep.Stop(step["reason"].asText() ?: return null)
        else -> null
    }
}
