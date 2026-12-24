package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Who may change a job's material line, the day the list opens on, and adding to the catalogue (parity A48, A50;
// RULEBOOK §28 "A job's material lines" and "Adding to the catalogue", 1.156.0, P27, P68, P82, P340, P342; web
// `lib/canonical/materialLines.ts`). iOS decides these in Swift and has no wrapper yet: `materialCanBeManagedByCurrentUser`,
// `syncWeekSelectionToLoadedMaterialsIfNothingForCurrentDay`, `MaterialCatalogDuplicateDetection`, `categorySuggestions`
// and `upsertMaterialCatalogueFromMaterial`.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.textsOrNull(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/**
 * `canManageMaterialLine(viewer, line)` for each of [lines], in trips of [READ_EACH_PER_TRIP]: whether this person may
 * edit or delete it. Above operative level any line; an operative only one they added. [person] is the signed-in
 * person's `users/{uid}` document, [lines] the lines as read or as stored (their `addedByUserId` and `addedBy`). Null
 * without an answer.
 */
suspend fun RulebookEngine.canManageMaterialLines(userId: String, person: JsonObject, accountEmail: String?, lines: List<JsonObject>): List<Boolean>? {
    if (lines.isEmpty()) return emptyList()
    val viewer = JsonObject(mapOf(
        "userId" to JsonPrimitive(userId),
        "person" to person,
        "accountEmail" to (accountEmail?.let(::JsonPrimitive) ?: JsonNull),
    ))
    val owners = lines.map { line -> JsonObject(listOf("addedByUserId", "addedBy").associateWith { line[it] ?: JsonNull }) }
    return batchInTrips(owners.map { RuleCall("canManageMaterialLine", args(viewer, it)) })
        .map { (it.valueOrNull() as? JsonPrimitive)?.takeUnless { p -> p.isString }?.booleanOrNull ?: return null }
}

/**
 * `materialsNearestDayWithLines({ dayKeys, selectedDayKey })`: [selectedDayKey] when it has a line, else the nearest day
 * that has one (the earlier of two as near); an answer of none when no day has a line. Null without an answer.
 */
suspend fun RulebookEngine.materialsNearestDayWithLines(dayKeys: List<String>, selectedDayKey: String): Answered<String>? {
    val input = JsonObject(mapOf("dayKeys" to JsonArray(dayKeys.map(::JsonPrimitive)), "selectedDayKey" to JsonPrimitive(selectedDayKey)))
    return when (val answer = call("materialsNearestDayWithLines", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.asText()?.let { Answered(it) }
    }
}

/**
 * `materialCatalogueDuplicate(item, catalogue)`: the catalogue item that already is this material (the same name and
 * product code, leaving out the one being edited), or none. [catalogue] as the server holds it: with one that did not
 * load the rulebook says nothing about a duplicate, so it is never asked with one. Null without an answer.
 */
suspend fun RulebookEngine.materialCatalogueDuplicate(name: String, productCode: String, catalogue: List<JsonObject>): Answered<JsonObject>? =
    when (val answer = call("materialCatalogueDuplicate", args(typed(name, productCode), JsonArray(catalogue))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonObject)?.let { Answered(it) }
    }

/** `materialCatalogueDuplicateMessage(item)`: what the app asks before a second one is saved. */
suspend fun RulebookEngine.materialCatalogueDuplicateMessage(name: String, productCode: String): String? =
    call("materialCatalogueDuplicateMessage", args(typed(name, productCode))).valueOrNull().asText()

private fun typed(name: String, productCode: String) = JsonObject(mapOf("name" to JsonPrimitive(name), "productCode" to JsonPrimitive(productCode)))

/**
 * `materialCategoryChips(used, typed)`: up to six of the categories already [used], the first ones when nothing is
 * [typed], else those that contain it.
 */
suspend fun RulebookEngine.materialCategoryChips(used: List<String>, typed: String): List<String>? =
    call("materialCategoryChips", args(JsonArray(used.map(::JsonPrimitive)), JsonPrimitive(typed))).valueOrNull().textsOrNull()

/** The new catalogue item a typed line becomes: its document id, its fields and which of them are moments. */
data class CatalogueItemFromLine(val documentId: String, val set: JsonObject, val timestampFields: List<String>)

/**
 * `materialCatalogueItemFromLine(input)`: the catalogue item the line [line] (`materialLineFields`' answer) becomes, or
 * none: picked from the catalogue, already there by name or by code, or a person who does not keep the catalogue. The
 * order unit is the line's own (Reel, Coil and Pack stay themselves). [catalogue] as the server holds it; with one that
 * did not load nothing is ever added, so it is never asked with one. Null without an answer.
 */
suspend fun RulebookEngine.materialCatalogueItemFromLine(
    line: JsonObject,
    catalogue: List<JsonObject>,
    viewerRole: JsonObject,
    newId: String,
    nowMs: Long,
    createdByUserId: String,
    createdByName: String,
): Answered<CatalogueItemFromLine>? {
    val input = JsonObject(mapOf(
        "line" to line,
        "catalogue" to JsonArray(catalogue),
        "viewer" to viewerRole,
        "newId" to JsonPrimitive(newId),
        "nowMs" to JsonPrimitive(nowMs),
        "createdByUserId" to JsonPrimitive(createdByUserId),
        "createdByName" to JsonPrimitive(createdByName),
    ))
    return when (val answer = call("materialCatalogueItemFromLine", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> {
            val item = answer as? JsonObject ?: return null
            Answered(CatalogueItemFromLine(
                documentId = item["documentId"].asText() ?: return null,
                set = item["set"] as? JsonObject ?: return null,
                timestampFields = item["timestampFields"].textsOrNull() ?: return null,
            ))
        }
    }
}
