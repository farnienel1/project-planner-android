package us.projectplanner.android.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.KeptReads
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.employmentTypeChangeUnread
import us.projectplanner.android.rulebook.overlayPayProfile
import us.projectplanner.android.rulebook.overlayPayProfiles
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.recordDatesOffCalendar
import us.projectplanner.android.rulebook.text

// RULEBOOK §7, §8 (1.190.0): a list is read past a stored date no calendar has, but no pay figure is worked out from it. The
// rulebook says which records have one (`recordDatesOffCalendar`, `employmentTypeChangeUnread`); every page then does what it
// does for a read that failed, in its words for that. Web: `reportReads.ts`, `ownPayRecord.ts`, `timesheetInputs.ts`.

/** A page's reads for a pay figure, with what was answered about each document before: a live list asks about its changes only. */
internal class FigureReads(private val engine: RulebookEngine) {
    private val kept = HashMap<String, KeptReads>()

    /**
     * [reads] (the rows and the collection they are of), which one figure is worked out from. As they are, or every one a
     * failed read with nothing in it when a record of any has a stored date no calendar has. Null: no rulebook answer.
     */
    suspend fun of(vararg reads: Pair<String, PlannedRows>): List<PlannedRows>? {
        val odd = reads.map { (collection, rows) -> engine.recordDatesOffCalendar(collection, rows.documents, memo(collection)) ?: return null }
        if (true !in odd) return reads.map { it.second }
        return reads.map { (_, rows) -> rows.copy(documents = emptyList(), failedSources = rows.failedSources + 1) }
    }

    /** Whether a record of one of [lists] ([Live.Rows.stored]) has such a date. Null: no rulebook answer. */
    suspend fun datesUnread(vararg lists: Pair<String, Live?>): Boolean? = lists.map { (collection, list) ->
        engine.recordDatesOffCalendar(collection, (list as? Live.Rows)?.stored.orEmpty(), memo(collection)) ?: return null
    }.any { it }

    private fun memo(collection: String) = synchronized(kept) { kept.getOrPut(collection) { KeptReads() } }
}

/**
 * For each person (`parseUserDocument`'s row) with their pay profile (null: none, or private pay off), whether their pay cannot
 * be known: they have a change of employment type whose day no calendar has. Null: no rulebook answer.
 */
internal suspend fun RulebookEngine.payTypeUnread(people: List<Pair<JsonObject, JsonObject?>>, timeZone: String): List<Boolean>? {
    val laid = (overlayPayProfiles(people.filter { it.second != null }) ?: return null).iterator()
    val unread = employmentTypeChangeUnread(people.map { (person, profile) -> if (profile == null) person else laid.next() }) ?: return null
    return people.mapIndexed { i, (person, profile) ->
        if (profile == null || !unread[i]) unread[i] else profileChangeUnread(person, profile, timeZone) ?: return null
    }
}

/**
 * The same of one [person] whose [profile] seems to hold such a change, read back by the users reader as web reads it: an old
 * type with no day at all beside it is no change (`parseUserDocument`), so their pay type is known. A day on [person]'s own
 * document that no calendar has is not on the row any more; one stands in for it, so that a profile that says nothing about the
 * day leaves it unread.
 */
private suspend fun RulebookEngine.profileChangeUnread(person: JsonObject, profile: JsonObject, timeZone: String): Boolean? {
    val own = employmentTypeChangeUnread(listOf(person))?.single() ?: return null
    val stored = if (own) storedEmployment(person, day = JsonPrimitive(NO_CALENDAR_DAY_MS)) else storedEmployment(person)
    val laid = overlayPayProfile(stored, profile) ?: return null
    val row = parseUserDocument(person.text("id").orEmpty(), laid, null, timeZone) ?: return null
    return employmentTypeChangeUnread(listOf(row))?.single()
}

/** Past the last day of the year 9999: a stored date like this is on no calendar (`dateOffCalendar`). */
private const val NO_CALENDAR_DAY_MS = Long.MAX_VALUE

/**
 * The employment fields of [person] (`parseUserDocument`'s row) in the stored shape `overlayPayProfile` lays a pay profile over
 * (iOS `payProfileFieldsJSON`), to be read back by the users reader.
 */
internal fun storedEmployment(person: JsonObject, day: JsonElement? = person["employmentTypeEffectiveAtMs"]) = JsonObject(mapOf(
    "employmentType" to (person["employmentType"] ?: JsonNull),
    "employmentTypeTransitionFrom" to (person["employmentTypeTransitionFrom"] ?: JsonNull),
    "employmentTypeEffectiveAt" to (day ?: JsonNull),
))
