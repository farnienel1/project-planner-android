package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// The materials "Send via WhatsApp" message (parity A49, RULEBOOK §28; web `lib/canonical/materialWhatsApp.ts`,
// `materialDelivery.ts`). iOS: `MaterialWhatsAppRulebook` (`Core/MaterialWhatsAppRulebook.swift`) and
// `CanonicalBusinessEngine.defaultMaterialDeliveryRequiredAt`. The message text, the wa.me number and link, and the reason a
// number is refused all come from the rulebook; Kotlin builds no text and normalises no phone number.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** One person the message can go to (`MaterialWhatsAppRecipient` in the script). iOS: `MaterialWhatsAppRulebook.Recipient`. */
data class MaterialWhatsAppRecipient(
    val id: String,
    val name: String,
    /** The wholesaler the contact belongs to; null for a one-off recipient. */
    val wholesalerName: String?,
    /** The mobile as typed or stored; the rulebook reads it (`whatsAppNumber`). */
    val phone: String,
)

/**
 * The input of `materialWhatsAppRows` (`MaterialWhatsAppInput` in the script), as iOS `MaterialWhatsAppRulebook.payload`
 * builds it. [requestType] is the script's `quote` or `order`. [deliveryAt] is an ISO-8601 UTC instant (or null).
 * [timeZone] is the organisation's IANA zone (`organizationTimeZone`): the script prints the required delivery with it
 * (iOS leaves it out, so the script falls back to London; known issue #65). [materials] are the lines as
 * [materialWhatsAppLine] picks them from the rulebook's line reader.
 */
data class MaterialWhatsAppInput(
    val requestType: String,
    val organisationName: String,
    val requestingUserName: String,
    val jobNumber: String,
    val projectName: String,
    val projectAddress: String,
    val deliveryAt: String?,
    val countryCode: String?,
    val timeZone: String,
    val materials: List<JsonObject>,
    val recipients: List<MaterialWhatsAppRecipient>,
) {
    fun json(): JsonObject = JsonObject(
        mapOf(
            "requestType" to JsonPrimitive(requestType),
            "organisationName" to JsonPrimitive(organisationName),
            "requestingUserName" to JsonPrimitive(requestingUserName),
            "jobNumber" to JsonPrimitive(jobNumber),
            "projectName" to JsonPrimitive(projectName),
            "projectAddress" to JsonPrimitive(projectAddress),
            "deliveryAt" to str(deliveryAt),
            "countryCode" to str(countryCode),
            "timeZone" to JsonPrimitive(timeZone),
            "materials" to JsonArray(materials),
            "recipients" to JsonArray(
                recipients.map { r ->
                    JsonObject(
                        mapOf(
                            "id" to JsonPrimitive(r.id),
                            "name" to JsonPrimitive(r.name),
                            "wholesalerName" to str(r.wholesalerName),
                            "phone" to JsonPrimitive(r.phone),
                        ),
                    )
                },
            ),
        ),
    )
}

/** The keys of one `MaterialWhatsAppInput.materials` line, as iOS `MaterialWhatsAppRulebook.Line` sends them. */
private val LINE_KEYS = listOf("material", "quantity", "unit", "brand", "productCode", "notes", "orderUnit", "contentAmount", "contentMeasure")

/**
 * One message line from a material line as `parseMaterialLineDocument` read it: the reader's own fields, passed as they
 * are (the script prints them with `materialLineText`, `materialBrandStored`). `lengthDisplay` is null, as iOS sends it.
 */
fun materialWhatsAppLine(row: JsonObject): JsonObject =
    JsonObject(LINE_KEYS.associateWith { row[it] ?: JsonNull } + ("lengthDisplay" to JsonNull))

/** One answer row of `materialWhatsAppRows` (`MaterialWhatsAppRow` in the script). iOS: `MaterialWhatsAppRulebook.Row`. */
data class MaterialWhatsAppRow(
    val recipientId: String,
    /** The message, always given (also when the number is refused). */
    val message: String,
    /** False when the number cannot open WhatsApp; [reason] says why. */
    val ok: Boolean,
    val digits: String?,
    val reason: String?,
    /** `https://wa.me/{digits}?text=…`, only when [ok]. */
    val url: String?,
)

/**
 * `materialWhatsAppRows(input)`: one row per recipient. Null when the engine had no answer (not packed, threw, not
 * ready) or a row could not be read. iOS: `MaterialWhatsAppRulebook.rows(for:)` (which skips unreadable rows; Android
 * treats one as no answer, never a half list).
 */
suspend fun RulebookEngine.materialWhatsAppRows(input: MaterialWhatsAppInput): List<MaterialWhatsAppRow>? {
    val rows = call("materialWhatsAppRows", args(input.json())).valueOrNull() as? JsonArray ?: return null
    return rows.map { element ->
        val row = element as? JsonObject ?: return null
        val recipientId = row["recipientId"].asText() ?: return null
        val message = row["message"].asText() ?: return null
        MaterialWhatsAppRow(
            recipientId = recipientId,
            message = message,
            ok = (row["ok"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: false,
            digits = row["digits"].asText(),
            reason = row["reason"].asText(),
            url = row["url"].asText(),
        )
    }
}

/**
 * `defaultMaterialDeliveryRequiredAt(referenceIso, timeZone)`: the delivery a new send list starts with (the next working
 * day at the rulebook's default time, in the organisation's zone), as an ISO-8601 UTC instant. Null without an answer.
 * iOS: `CanonicalBusinessEngine.defaultMaterialDeliveryRequiredAt(now:timeZone:)` (`MaterialRequiredDeliveryEditor`).
 */
suspend fun RulebookEngine.defaultMaterialDeliveryRequiredAt(referenceIso: String, timeZone: String): String? =
    call("defaultMaterialDeliveryRequiredAt", args(JsonPrimitive(referenceIso), JsonPrimitive(timeZone))).valueOrNull().asText()

// MARK: - The required delivery editor (iOS `MaterialRequiredDeliveryEditor`, RULEBOOK §28, web `materialDelivery.ts`)

/**
 * `materialDeliveryInstant(dayKey, clockMinutes, timeZone)`: the moment the organisation's wall clock reads [clockMinutes]
 * (minutes after midnight) on [dayKey], as an ISO-8601 UTC instant; right on clock-change days since rulebook 1.135.0
 * (P440, known issue #340 (3)). Null without an answer. iOS:
 * `CanonicalBusinessEngine.materialDeliveryInstant(dayKey:clockMinutes:timeZone:)` (the editor's day and time bindings).
 */
suspend fun RulebookEngine.materialDeliveryInstant(dayKey: String, clockMinutes: Int, timeZone: String): String? =
    call("materialDeliveryInstant", args(JsonPrimitive(dayKey), JsonPrimitive(clockMinutes), JsonPrimitive(timeZone))).valueOrNull().asText()

/**
 * `clockMinutesFromDeliveryInstant(new Date(atIso), timeZone)`: the delivery's time of day in the organisation's zone,
 * in minutes after midnight. Null without an answer. iOS: `CanonicalBusinessEngine.clockMinutesFromDeliveryInstant(_:timeZone:)`.
 */
suspend fun RulebookEngine.clockMinutesFromDeliveryInstant(atIso: String, timeZone: String): Int? =
    (callWithDates("clockMinutesFromDeliveryInstant", args(JsonPrimitive(atIso), JsonPrimitive(timeZone)), listOf(0)).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.intOrNull

/**
 * `formatMaterialDeliveryRequired(new Date(atIso), timeZone)`: "Monday 14 December at 08:00". Null without an answer or
 * when blank. iOS: `CanonicalBusinessEngine.formatMaterialDeliveryRequired(_:timeZone:)` (the editor's line under the pickers).
 */
suspend fun RulebookEngine.formatMaterialDeliveryRequired(atIso: String, timeZone: String): String? =
    callWithDates("formatMaterialDeliveryRequired", args(JsonPrimitive(atIso), JsonPrimitive(timeZone)), listOf(0)).valueOrNull().asText()
        ?.trim()?.takeIf { it.isNotEmpty() }
