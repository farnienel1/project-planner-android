package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.operativeRowsForPerson
import us.projectplanner.android.rulebook.parseQualificationDocuments
import us.projectplanner.android.rulebook.personQualifications
import us.projectplanner.android.rulebook.preferredOperativeRow
import us.projectplanner.android.rulebook.qualificationFilterAll
import us.projectplanner.android.rulebook.qualificationLibraryFilterChips
import us.projectplanner.android.rulebook.qualificationSearchRecords
import us.projectplanner.android.rulebook.rankQualificationRecords
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text

// MARK: - The organisation's qualification library (iOS `QualificationsManagementView` organisation mode)

/** One library chip (`qualificationLibraryFilterChips`): `key`, `label`, `count`. */
data class QualificationChip(val key: String, val label: String, val count: Int)

/**
 * One library document's id and its `qualificationSearchRecordFromItem` record (the record has no id of its own).
 * [stored] is the document as stored: what adding it to a person reads ([QualificationsEditor.save]).
 */
data class QualificationRecord(val id: String, val record: JsonObject, val stored: JsonObject = JsonObject(emptyMap()))

data class QualificationLibrary(
    /** Every template in the library. */
    val total: Int,
    val chips: List<QualificationChip>,
    /** The chip in use (its key). */
    val section: String,
    /** `rankQualificationRecords(query, records, section)`: the records shown, best first, each with its document id. */
    val rows: List<QualificationRecord>,
)

/**
 * The organisation's `qualifications` library. Each document is read by the rulebook's `parseQualificationDocument` and
 * turned into its `qualificationSearchRecordFromItem`, the record its search, chips and rows use; nothing is read in Kotlin.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QualificationLibraryData(
    private val engine: RulebookEngine,
    listener: PlannedListener,
    session: Session,
    scope: CoroutineScope,
) {
    private class Loaded(val rows: List<QualificationRecord>, val chips: List<QualificationChip>, val all: String)

    private val loaded: Flow<ReadState<Loaded>> = listener.listen(session.organizationId, listOf(PlannedQuery.All("qualifications")))
        .distinctUntilChanged()
        .mapLatest { live ->
            // `parseQualificationDocument`: an entry with no name is not one (iOS `qualifications(fromDocuments:)`).
            val read = engine.parseQualificationDocuments(live.documents) ?: return@mapLatest ReadState.RulesUnavailable
            val docs = live.documents.filterIndexed { i, _ -> read[i] != null }
            val records = engine.qualificationSearchRecords(read.filterNotNull()) ?: return@mapLatest ReadState.RulesUnavailable
            // Each record keeps its document's id. As iOS lists the library: by name (display order; the search's own
            // order is the rulebook's).
            val rows = docs.zip(records) { doc, record -> QualificationRecord(doc.id, record, doc.data) }.sortedBy { it.record.text("name").orEmpty() }
            val chips = chips(rows) ?: return@mapLatest ReadState.RulesUnavailable
            val all = engine.qualificationFilterAll() ?: return@mapLatest ReadState.RulesUnavailable
            ReadState.Ready(Loaded(rows, chips, all), live.fromCache, live.failedSources)
        }
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun chips(rows: List<QualificationRecord>): List<QualificationChip>? = engine.qualificationLibraryFilterChips(rows.map { it.record })?.map { chip ->
        QualificationChip(
            chip.text("key") ?: return null,
            chip.text("label") ?: return null,
            (chip["count"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null,
        )
    }

    /** Every entry, for the name check and the edit form; null while the library has not been read or the rules gave no answer. */
    val entries: Flow<List<QualificationRecord>?> = loaded.map { (it as? ReadState.Ready)?.value?.rows }

    /**
     * The library searched for [query] in chip [section] (null: "All"). [without]: the ids left out of the rows, the
     * chips and the search (the picker leaves out what the person already has, as iOS).
     */
    fun state(query: String, section: String?, without: Set<String> = emptySet()): Flow<ReadState<QualificationLibrary>> = loaded.mapLatest { state ->
        when (state) {
            ReadState.Loading -> ReadState.Loading
            ReadState.RulesUnavailable -> ReadState.RulesUnavailable
            is ReadState.Ready -> {
                val loaded = state.value
                val rows = if (without.isEmpty()) loaded.rows else loaded.rows.filterNot { it.id in without }
                val chips = if (without.isEmpty()) loaded.chips else chips(rows) ?: return@mapLatest ReadState.RulesUnavailable
                val chosen = section?.takeIf { s -> chips.any { it.key == s } } ?: loaded.all
                val hits = engine.rankQualificationRecords(query, rows.map { it.record }, chosen) ?: return@mapLatest ReadState.RulesUnavailable
                ReadState.Ready(
                    QualificationLibrary(loaded.rows.size, chips, chosen, hits.mapNotNull { rows.getOrNull(it) }),
                    state.fromCache,
                    state.failedSources,
                )
            }
        }
    }.distinctUntilChanged()
}

// MARK: - My qualifications (iOS `QualificationsManagementView` mine mode, `OperativeQualificationsEditorView`)

/** One of the person's qualifications (`personQualifications`) and the organisation day it expires, if it does. */
data class MyQualification(val row: JsonObject, val expiryDayKey: String?)

sealed interface MyQualifications {
    /** No `operatives` row is this person (`operativeRowsForPerson` gave none): iOS "Profile not linked". */
    data object NotLinked : MyQualifications

    /** What the person's row [operativeId] holds: the row a save changes. */
    data class Listed(val items: List<MyQualification>, val operativeId: String = "") : MyQualifications
}

/**
 * One person's qualifications, the signed-in person's unless [personId] says whose (Edit user): their `operatives` rows
 * (`operativeRowsForPerson` over the roster with same-email ids from `rosterPeople`), the one of them their
 * qualifications are kept on (`preferredOperativeRow`; iOS and web edit one row too), then `personQualifications` of it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyQualificationsData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val session: Session,
    private val personId: String = session.uid,
) {
    val state: Flow<ReadState<MyQualifications>> = combine(org.users, org.operatives) { users, operatives -> users to operatives }
        .mapLatest { (users, operatives) ->
            if (users is Live.RulesUnavailable || operatives is Live.RulesUnavailable) return@mapLatest ReadState.RulesUnavailable
            users as Live.Rows
            operatives as Live.Rows
            build(users.items, operatives.items)?.let { ReadState.Ready(it, users.fromCache || operatives.fromCache, users.failedSources + operatives.failedSources) }
                ?: ReadState.RulesUnavailable
        }
        .distinctUntilChanged()

    private suspend fun build(users: List<JsonObject>, operatives: List<JsonObject>): MyQualifications? {
        val people = engine.rosterPeople(users)?.people ?: return null
        val sameEmail = people.associate { (it.text("id") ?: "") to (it["sameEmailUserIds"] ?: JsonArray(emptyList())) }
        // The roster as iOS `operativeRowsForPerson` passes it: `{ id, email, formerUserIds, sameEmailUserIds, ghost }`.
        val roster = users.map { user ->
            JsonObject(mapOf(
                "id" to (user["id"] ?: JsonNull),
                "email" to (user["email"] ?: JsonPrimitive("")),
                "formerUserIds" to (user["formerUserIds"] ?: JsonArray(emptyList())),
                "sameEmailUserIds" to (sameEmail[user.text("id")] ?: JsonArray(emptyList())),
                "ghost" to (user["ghost"] ?: JsonPrimitive(false)),
            ))
        }
        val email = if (personId == session.uid) session.user.text("email") else users.firstOrNull { it.text("id") == personId }?.text("email")
        val person = JsonObject(mapOf("id" to JsonPrimitive(personId), "email" to JsonPrimitive(email.orEmpty())))
        val rows = engine.operativeRowsForPerson(person, operatives, roster) ?: return null
        if (rows.isEmpty()) return MyQualifications.NotLinked
        val row = engine.preferredOperativeRow(rows) ?: return null
        val rowId = row.text("id") ?: return null
        val items = engine.personQualifications(listOf(row), rowId) ?: return null
        return MyQualifications.Listed(items.map { item ->
            val expiry = item.text("expiryIso")?.let { engine.dayKeyInOrganizationZone(it, session.timeZone) ?: return null }
            MyQualification(item, expiry)
        }, rowId)
    }
}
