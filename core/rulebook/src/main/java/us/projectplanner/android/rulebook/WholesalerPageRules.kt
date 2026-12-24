package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// The Wholesalers page (parity A51; RULEBOOK §28 "The Wholesalers page", 1.156.0, P27; web `lib/canonical/
// wholesalerScreen.ts`): the list and its search, the town, what was sent to a wholesaler and the history's filters.
// iOS has no wrapper yet: `WholesalersListContent.filtered`, `WholesalerFormatting.city`, `WholesalerActivity` and
// `WholesalerSendHistoryView.filteredRecords` still decide in Swift. Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asLong(): Long? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toLong()

/**
 * `wholesalerList(rows, query)`: the wholesalers by name without case, those that match the search (name, trade, town or
 * a contact's name, email or phone; every one for a blank search). [rows] as `parseWholesalerDocument` reads them; the
 * same rows come back. iOS: `WholesalersListContent.filtered`, in Swift.
 */
suspend fun RulebookEngine.wholesalerList(rows: List<JsonObject>, query: String): List<JsonObject>? =
    (call("wholesalerList", args(JsonArray(rows), JsonPrimitive(query))).valueOrNull() as? JsonArray)
        ?.map { it as? JsonObject ?: return null }

/** The town and the address of one wholesaler, as they are shown ('' for none). */
data class WholesalerPlace(val city: String, val address: String)

/**
 * `wholesalerCity(address)` (the part before the last comma, else the whole address) and `tidyUkPostcodesInText(address)`
 * for each address (null for none), in trips of [READ_EACH_PER_TRIP]. iOS: `Wholesaler.cityFromAddress` and
 * `UKPostcodeText.tidyAddress`, in Swift.
 */
suspend fun RulebookEngine.wholesalerPlaces(addresses: List<String?>): List<WholesalerPlace>? {
    if (addresses.isEmpty()) return emptyList()
    val calls = addresses.flatMap { address ->
        listOf(
            RuleCall("wholesalerCity", args(address?.let(::JsonPrimitive) ?: JsonNull)),
            RuleCall("tidyUkPostcodesInText", args(JsonPrimitive(address.orEmpty()))),
        )
    }
    val answers = batchInTrips(calls).map { it.valueOrNull().asText() ?: return null }
    return answers.chunked(2).map { (city, address) -> WholesalerPlace(city, address) }
}

/**
 * `wholesalerActivity(wholesaler, records)`: what was sent to one wholesaler.
 *
 * @param recordIds every quote and order sent to it (a recipient on one of its contacts' emails, or stored under its
 *   name), newest first.
 * @param recentRecordIds the first of them that "Recent activity" shows (`WHOLESALER_RECENT_SENDS`).
 * @param totalOrders how many were orders.
 * @param lastOrderMs the newest order's moment (epoch milliseconds), null for none.
 */
data class WholesalerActivityAnswer(val recordIds: List<String>, val recentRecordIds: List<String>, val totalOrders: Int, val lastOrderMs: Long?)

/**
 * [WholesalerActivityAnswer] for [wholesaler] (a `parseWholesalerDocument` row) from the organisation's send records
 * ([records], `parseMaterialSendRecordDocument` rows). iOS: `WholesalerActivity.stats` / `.recent` and
 * `MaterialSendRecord.involves(wholesaler:)`, in Swift. Null without an answer.
 */
suspend fun RulebookEngine.wholesalerActivity(wholesaler: JsonObject, records: List<JsonObject>): WholesalerActivityAnswer? {
    val answer = call("wholesalerActivity", args(wholesaler, JsonArray(records))).valueOrNull() as? JsonObject ?: return null
    fun ids(key: String): List<String>? = (answer[key] as? JsonArray)?.map { it.asText() ?: return null }
    return WholesalerActivityAnswer(
        recordIds = ids("recordIds") ?: return null,
        recentRecordIds = ids("recentRecordIds") ?: return null,
        totalOrders = answer["totalOrders"].asLong()?.toInt() ?: return null,
        lastOrderMs = answer["lastOrderMs"].asLong(),
    )
}

/** One sent record's words ([title] "Order · 2 items", [lines] "Cable × 2 · Pipe × 1") and an order's delivery ("" for none). */
data class WholesalerSendWords(val title: String, val lines: String, val delivery: String)

/** For each send record its `wholesalerSendSummary(record)` and its delivery ([materialSendDeliveries]). iOS: `requestTypeLabel` / `itemCountLabel`, in Swift. */
suspend fun RulebookEngine.wholesalerSendWords(records: List<JsonObject>, timeZone: String): List<WholesalerSendWords>? {
    if (records.isEmpty()) return emptyList()
    val deliveries = materialSendDeliveries(records, timeZone) ?: return null
    return batchInTrips(records.map { RuleCall("wholesalerSendSummary", args(it)) }).zip(deliveries) { summary, delivery ->
        val words = summary.valueOrNull() as? JsonObject ?: return null
        WholesalerSendWords(words["title"].asText() ?: return null, words["lines"].asText() ?: return null, delivery)
    }
}

/**
 * For each send record its `formatMaterialDeliveryRequired(deliveryRequiredAtMs, zone)` ("Monday 14 December at 08:00")
 * when its kind carries a delivery (`materialOrderIncludesDeliveryRequired`: orders), else ''. In trips of
 * [READ_EACH_PER_TRIP]. iOS: `CanonicalBusinessEngine.orderDeliveryRequiredLabel(requestType:at:)`.
 */
suspend fun RulebookEngine.materialSendDeliveries(records: List<JsonObject>, timeZone: String): List<String>? {
    if (records.isEmpty()) return emptyList()
    val calls = records.flatMap { record ->
        listOf(
            RuleCall("materialOrderIncludesDeliveryRequired", args(record["requestType"] ?: JsonNull)),
            RuleCall("formatMaterialDeliveryRequired", args(record["deliveryRequiredAtMs"] ?: JsonNull, JsonPrimitive(timeZone))),
        )
    }
    return batchInTrips(calls).chunked(2).map { (includes, delivery) ->
        val carries = (includes.valueOrNull() as? JsonPrimitive)?.booleanOrNull ?: return null
        val required = delivery.valueOrNull().asText() ?: return null
        if (carries) required.trim() else ""
    }
}

/**
 * `wholesalerHistoryMatches(record, { requestType, dayKey, query, timeZone })` for each record: whether it shows in the
 * quote and order history for the kind ([requestType] `quote` / `order`), the materials day ([dayKey], null for any) and
 * the material search. iOS: `WholesalerSendHistoryView.filteredRecords`, in Swift. Null without an answer.
 */
suspend fun RulebookEngine.wholesalerHistoryMatches(
    records: List<JsonObject>,
    requestType: String,
    dayKey: String?,
    query: String,
    timeZone: String,
): List<Boolean>? {
    if (records.isEmpty()) return emptyList()
    val filter = JsonObject(mapOf(
        "requestType" to JsonPrimitive(requestType),
        "dayKey" to (dayKey?.let(::JsonPrimitive) ?: JsonNull),
        "query" to JsonPrimitive(query),
        "timeZone" to JsonPrimitive(timeZone),
    ))
    return batchInTrips(records.map { RuleCall("wholesalerHistoryMatches", args(it, filter)) })
        .map { (it.valueOrNull() as? JsonPrimitive)?.takeUnless { p -> p.isString }?.booleanOrNull ?: return null }
}
