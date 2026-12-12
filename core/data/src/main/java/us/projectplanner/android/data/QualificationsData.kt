package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
import us.projectplanner.android.rulebook.personQualifications
import us.projectplanner.android.rulebook.qualificationFilterAll
import us.projectplanner.android.rulebook.qualificationLibraryFilterChips
import us.projectplanner.android.rulebook.qualificationSearchRecords
import us.projectplanner.android.rulebook.rankQualificationRecords
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text

// MARK: - The organisation's qualification library (iOS `QualificationsManagementView` organisation mode)

/** One library chip (`qualificationLibraryFilterChips`): `key`, `label`, `count`. */
data class QualificationChip(val key: String, val label: String, val count: Int)

/** One library document's id and its `qualificationSearchRecordFromItem` record (the record has no id of its own). */
data class QualificationRecord(val id: String, val record: JsonObject)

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
 * The organisation's `qualifications` library, read only. The rulebook has no reader for these documents yet (iOS reads
 * them in Swift, `FirebaseBackend.qualifications(fromDocuments:)`), so each document goes straight to the rulebook's
 * `qualificationSearchRecordFromItem`, the record its search, chips and rows use; nothing is read in Kotlin.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QualificationLibraryData(
    private val engine: RulebookEngine,
    listener: PlannedListener,
    session: Session,
    scope: CoroutineScope,
) {
    private class Loaded(val rows: List<QualificationRecord>, val chips: List<QualificationChip>, val all: String) {
        val records = rows.map { it.record }
    }

    private val loaded: Flow<ReadState<Loaded>> = listener.listen(session.organizationId, listOf(PlannedQuery.All("qualifications")))
        .distinctUntilChanged()
        .mapLatest { live ->
            val docs = live.documents
            val records = engine.qualificationSearchRecords(docs.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) })
                ?: return@mapLatest ReadState.RulesUnavailable
            // Each record keeps its document's id. As iOS lists the library: by name (display order; the search's own
            // order is the rulebook's).
            val rows = docs.zip(records) { doc, record -> QualificationRecord(doc.id, record) }.sortedBy { it.record.text("name").orEmpty() }
            val chips = engine.qualificationLibraryFilterChips(rows.map { it.record })?.map { chip ->
                QualificationChip(
                    chip.text("key") ?: return@mapLatest ReadState.RulesUnavailable,
                    chip.text("label") ?: return@mapLatest ReadState.RulesUnavailable,
                    (chip["count"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return@mapLatest ReadState.RulesUnavailable,
                )
            } ?: return@mapLatest ReadState.RulesUnavailable
            val all = engine.qualificationFilterAll() ?: return@mapLatest ReadState.RulesUnavailable
            ReadState.Ready(Loaded(rows, chips, all), live.fromCache, live.failedSources)
        }
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The library searched for [query] in chip [section] (null: "All"). */
    fun state(query: String, section: String?): Flow<ReadState<QualificationLibrary>> = loaded.mapLatest { state ->
        when (state) {
            ReadState.Loading -> ReadState.Loading
            ReadState.RulesUnavailable -> ReadState.RulesUnavailable
            is ReadState.Ready -> {
                val loaded = state.value
                val chosen = section?.takeIf { s -> loaded.chips.any { it.key == s } } ?: loaded.all
                val hits = engine.rankQualificationRecords(query, loaded.records, chosen) ?: return@mapLatest ReadState.RulesUnavailable
                ReadState.Ready(
                    QualificationLibrary(loaded.rows.size, loaded.chips, chosen, hits.mapNotNull { loaded.rows.getOrNull(it) }),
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

    data class Listed(val items: List<MyQualification>) : MyQualifications
}

/**
 * The signed-in person's qualifications, read only: their `operatives` rows (`operativeRowsForPerson` over the roster
 * with same-email ids from `rosterPeople`), then `personQualifications` across those rows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyQualificationsData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val session: Session,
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
        val person = JsonObject(mapOf("id" to JsonPrimitive(session.uid), "email" to JsonPrimitive(session.user.text("email").orEmpty())))
        val rows = engine.operativeRowsForPerson(person, operatives, roster) ?: return null
        if (rows.isEmpty()) return MyQualifications.NotLinked
        val items = engine.personQualifications(rows, null) ?: return null
        return MyQualifications.Listed(items.map { item ->
            val expiry = item.text("expiryIso")?.let { engine.dayKeyInOrganizationZone(it, session.timeZone) ?: return null }
            MyQualification(item, expiry)
        })
    }
}
