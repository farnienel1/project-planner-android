package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Qualifications (RULEBOOK §5, §21; web `lib/canonical/qualificationSearch.ts`, `personQualifications.ts`).
// iOS: the `CanonicalBusinessEngine` wrappers of the same names (`CanonicalBusinessEngine.swift` "Qualification library
// search", `Rulebook+Qualifications.swift`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/** `QUALIFICATION_FILTER_ALL`: the "All" chip's key. iOS: `qualificationFilterAll`. */
suspend fun RulebookEngine.qualificationFilterAll(): String? =
    (constant("QUALIFICATION_FILTER_ALL").valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `qualificationSearchRecordFromItem(item)` for each library document, in trips of [READ_EACH_PER_TRIP]: `{ name, code, awardingBody,
 * section, subsection, notes }`. iOS builds the same record in `QualificationLibraryBrowser.searchRecords`.
 */
suspend fun RulebookEngine.qualificationSearchRecords(items: List<JsonObject>): List<JsonObject>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("qualificationSearchRecordFromItem", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/** `qualificationLibraryFilterChips(records)`: `{ key, label, count }` per chip, "All" first. iOS: same name. */
suspend fun RulebookEngine.qualificationLibraryFilterChips(records: List<JsonObject>): List<JsonObject>? =
    call("qualificationLibraryFilterChips", args(JsonArray(records))).valueOrNull().objects()

/**
 * `rankQualificationRecords(query, records, undefined, section)`: the indexes of [records] in [section] that match,
 * best first. iOS: `CanonicalBusinessEngine.rankQualificationRecords`.
 */
suspend fun RulebookEngine.rankQualificationRecords(query: String, records: List<JsonObject>, section: String): List<Int>? =
    call("rankQualificationRecords", args(JsonPrimitive(query), JsonArray(records), JsonNull, JsonPrimitive(section))).valueOrNull().objects()
        ?.map { (it["index"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null }

/**
 * `operativeRowsForPerson({ person, operatives, roster })`: the person's `operatives` rows (placeholders left out).
 * [person] is `{ id, email }`; [roster] rows are `{ id, email, formerUserIds, sameEmailUserIds, ghost }`.
 * iOS: `CanonicalBusinessEngine.operativeRowsForPerson`.
 */
suspend fun RulebookEngine.operativeRowsForPerson(person: JsonObject, operatives: List<JsonObject>, roster: List<JsonObject>): List<JsonObject>? =
    call(
        "operativeRowsForPerson",
        args(JsonObject(mapOf("person" to person, "operatives" to JsonArray(operatives), "roster" to JsonArray(roster)))),
    ).valueOrNull().objects()

/**
 * `personQualifications({ rows, preferredRowId })`: one entry per qualification id (without case) across the person's
 * rows, `{ id, name, expiryIso, certificateUrl, operativeId }`. iOS: `CanonicalBusinessEngine.personQualifications`. The
 * only wrapper of this rule (known issue #110); a null [preferredRowId] is sent as JSON `null`.
 */
suspend fun RulebookEngine.personQualifications(rows: List<JsonObject>, preferredRowId: String?): List<JsonObject>? =
    call(
        "personQualifications",
        args(JsonObject(mapOf("rows" to JsonArray(rows), "preferredRowId" to (preferredRowId?.let(::JsonPrimitive) ?: JsonNull)))),
    ).valueOrNull().objects()
