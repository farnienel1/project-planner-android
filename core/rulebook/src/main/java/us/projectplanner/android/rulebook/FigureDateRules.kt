package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Stored dates no calendar has (RULEBOOK §7, §27, 1.190.0; web `lib/canonical/figureDates.ts`). A date the readers cannot
// place reads as none, so the lists stay up, but no pay is worked out from the record: its read counts as failed, in the
// words the page has for that. Which dates count for which collection is the rule's. iOS: the `CanonicalBusinessEngine`
// wrappers of the same names.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/**
 * `recordDatesOffCalendar(collection, data)` for each of [documents], in order: whether a date its figures are worked out
 * from is on no calendar. [StoredDocument.data] is the whole document as stored. Null when any had no answer. A document
 * answered before and unchanged is not asked again ([memo]).
 */
suspend fun RulebookEngine.recordDatesOffCalendarEach(collection: String, documents: List<StoredDocument>, memo: KeptReads = KeptReads()): List<Boolean>? {
    if (documents.isEmpty()) return emptyList()
    val trailing = listOf(JsonPrimitive(collection))
    val held = memo.answersTo(DATES_OFF_CALENDAR, documents, trailing)
    val asked = documents.indices.filter { held[it] == null }
    val answers = batchInTrips(asked.map { RuleCall(DATES_OFF_CALENDAR, args(JsonPrimitive(collection), documents[it].data)) })
    if (answers.any { it.valueOrNull().asBool() == null }) return null
    val fresh = asked.zip(answers).toMap()
    val all = documents.indices.map { held[it] ?: fresh.getValue(it) }
    memo.keep(DATES_OFF_CALENDAR, documents, trailing, all)
    return all.map { it.valueOrNull().asBool() ?: return null }
}

/** Whether any of [documents] has such a date ([recordDatesOffCalendarEach]). Null: no answer. */
suspend fun RulebookEngine.recordDatesOffCalendar(collection: String, documents: List<StoredDocument>, memo: KeptReads = KeptReads()): Boolean? =
    recordDatesOffCalendarEach(collection, documents, memo)?.any { it }

private const val DATES_OFF_CALENDAR = "recordDatesOffCalendar"

/**
 * `employmentTypeChangeUnread(person)` for each of [people] (`parseUserDocument`'s rows), in order: they have a change of
 * employment type whose day is on no calendar, so which pay type counts on a day is not known. Null when any had no answer.
 */
suspend fun RulebookEngine.employmentTypeChangeUnread(people: List<JsonObject?>): List<Boolean>? =
    batchInTrips(people.map { RuleCall("employmentTypeChangeUnread", args(it ?: JsonNull)) }).map { it.valueOrNull().asBool() ?: return null }
