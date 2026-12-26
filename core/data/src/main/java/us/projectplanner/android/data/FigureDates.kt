package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.KeptReads
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.employmentTypeChangeUnread
import us.projectplanner.android.rulebook.overlayPayProfiles
import us.projectplanner.android.rulebook.recordDatesOffCalendar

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
 * For each person with their pay profile (null: none, or private pay off), whether their pay cannot be known: they have a
 * change of employment type whose day no calendar has. Null: no rulebook answer.
 */
internal suspend fun RulebookEngine.payTypeUnread(people: List<Pair<JsonObject, JsonObject?>>): List<Boolean>? {
    val laid = (overlayPayProfiles(people.filter { it.second != null }) ?: return null).iterator()
    return employmentTypeChangeUnread(people.map { (person, profile) -> if (profile == null) person else laid.next() })
}
