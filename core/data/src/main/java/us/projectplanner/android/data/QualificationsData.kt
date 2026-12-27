package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.QualificationRowPlan
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.operativeRowDuplicateOf
import us.projectplanner.android.rulebook.parseQualificationDocuments
import us.projectplanner.android.rulebook.personQualifications
import us.projectplanner.android.rulebook.qualificationFilterAll
import us.projectplanner.android.rulebook.qualificationLibraryFilterChips
import us.projectplanner.android.rulebook.qualificationRowPlan
import us.projectplanner.android.rulebook.qualificationSearchRecords
import us.projectplanner.android.rulebook.rankQualificationRecords
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

// MARK: - The organisation's qualification library (iOS `QualificationsManagementView` organisation mode)

/** One library chip (`qualificationLibraryFilterChips`): `key`, `label`, `count`. */
data class QualificationChip(val key: String, val label: String, val count: Int)

/**
 * One library document's id and its `qualificationSearchRecordFromItem` record (the record has no id of its own).
 * [stored] is the document as stored: what adding it to a person reads ([QualificationsEditor.save]).
 */
@Serializable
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
    private val listener: PlannedListener,
    session: Session,
    scope: CoroutineScope,
) {
    /** [ids]: every document's, an entry with no name included. */
    private class Loaded(val rows: List<QualificationRecord>, val chips: List<QualificationChip>, val all: String, val ids: Set<String>)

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
            ReadState.Ready(Loaded(rows, chips, all, live.documents.map { it.id }.toSet()), live.fromCache, live.failedSources, live.notRead())
        }
        .startedAgain(listener.retryAsks) { it == ReadState.RulesUnavailable }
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

    /** Every document's id as the server has them ([QualificationsEditor.fillStarterLibrary]); null while the rows are the phone's own or could not be read. */
    val serverIds: Flow<Set<String>?> = loaded.map { state -> (state as? ReadState.Ready)?.takeIf { !it.fromCache && it.failedSources == 0 }?.value?.ids }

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
                    state.unread,
                )
            }
        }
    }.startedAgain(listener.retryAsks) { it == ReadState.RulesUnavailable }.distinctUntilChanged()
}

// MARK: - My qualifications (iOS `QualificationsManagementView` mine mode, `OperativeQualificationsEditorView`)

/** One of the person's qualifications (`personQualifications`) and the organisation day it expires, if it does. */
data class MyQualification(val row: JsonObject, val expiryDayKey: String?)

sealed interface MyQualifications {
    /**
     * No `operatives` row is this person's and the viewer cannot make one, or the one on their email is a colleague's:
     * [message] is the rulebook's. [loading]: the list of rows has not come from the server yet, so nobody can say.
     */
    data class NotLinked(val message: String, val loading: Boolean = false) : MyQualifications

    /**
     * What the person's row [operativeId] holds: the row a save changes. [newRowFor]: they have no row yet, so the first save
     * makes it ([QualificationsEditor.save]) for this person, as `parseUserDocument` reads them.
     */
    data class Listed(val items: List<MyQualification>, val operativeId: String = "", val newRowFor: JsonObject? = null) : MyQualifications
}

/**
 * One person's qualifications, the signed-in person's unless [personId] says whose (Edit user): `qualificationRowPlan` over
 * the company's `operatives` says which row they are kept on, or that the first save makes one (web `operativeRecordForUser`),
 * then `personQualifications` of it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyQualificationsData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val session: Session,
    private val personId: String = session.uid,
    /** Whether the phone has a signal ([AccountsWait]). */
    private val online: Flow<Boolean> = flowOf(false),
) {
    /** Of this data, not of one reading of [state]: a page that comes back after a while in the background keeps the form it had. */
    private val wait = AccountsWait()

    private class Lists(val users: Live, val operatives: Live, val accounts: PlannedRows, val waits: Boolean, val claims: CompanyClaims)

    val state: Flow<ReadState<MyQualifications>> =
        combine(org.users, org.operatives, org.storedRoster, wait.mayWait(online), org.emailClaims) { users, operatives, roster, waits, claims -> Lists(users, operatives, roster.rows, waits, claims) }
            .mapLatest { lists ->
                val (users, operatives) = lists.users to lists.operatives
                if (users is Live.RulesUnavailable || operatives is Live.RulesUnavailable) return@mapLatest ReadState.RulesUnavailable
                users as Live.Rows
                operatives as Live.Rows
                val mine = engine.qualificationsOf(session, personId, users.items, operatives, lists.accounts, lists.claims) ?: return@mapLatest ReadState.RulesUnavailable
                if (wait.holds(mine, lists.accounts, lists.waits)) ReadState.Loading
                else ReadState.Ready(
                    mine, users.fromCache || operatives.fromCache, users.failedSources + operatives.failedSources,
                    unread = if ((mine as? MyQualifications.Listed)?.items?.isEmpty() == true) operatives.missingNotRead() else null,
                )
            }
            .startedAgain(org.asked) { it == ReadState.RulesUnavailable }
            .distinctUntilChanged()
}

/**
 * An entry that is there is this person's by what the company's accounts say (`qualificationRowPlan`'s `users`): with two people on
 * one email and the colleague's account not read yet, the colleague's entry would open. While the accounts are on their way the page
 * is still loading; without a signal, or after [waitMs] on one that brings nothing (Wi-Fi without internet), it opens from what the
 * phone holds, as before. Once opened it stays open: accounts that are read again never take the form away.
 */
internal class AccountsWait(private val waitMs: Long = ComplianceData.OFFLINE_WAIT_MS) {
    @Volatile private var opened = false

    /** Whether the accounts are worth waiting for: while [online], for the first [waitMs]. */
    fun mayWait(online: Flow<Boolean>): Flow<Boolean> {
        val early = flow {
            emit(true)
            delay(waitMs)
            emit(false)
        }
        return combine(online, early) { on, soon -> on && soon }.distinctUntilChanged()
    }

    fun holds(mine: MyQualifications, accounts: PlannedRows, mayWait: Boolean): Boolean {
        val held = !opened && mayWait && !accounts.serverAnswered && mine is MyQualifications.Listed && mine.newRowFor == null
        if (!held && mine is MyQualifications.Listed) opened = true
        return held
    }
}

/**
 * [personId]'s qualifications over the company's [users], [operatives], stored users documents and email claims ([claims]).
 * Until the claims are read the answer is the one without them, and no new entry is offered. Null: the rules gave no answer.
 */
internal suspend fun RulebookEngine.qualificationsOf(
    session: Session,
    personId: String,
    users: List<JsonObject>,
    operatives: Live.Rows,
    storedUsers: PlannedRows,
    claims: CompanyClaims,
): MyQualifications? {
    val person = users.firstOrNull { it.text("id") == personId } ?: session.user.takeIf { personId == session.uid }
    val email = person?.text("email").orEmpty()
    val asked = JsonObject(mapOf(
        "id" to JsonPrimitive(personId), "email" to JsonPrimitive(email), "formerUserIds" to (person?.get("formerUserIds") ?: JsonArray(emptyList())),
    ))
    // Every account of the company, not folded by email: they say whose an entry under an old login or a shared email is (#658).
    val accounts = storedUsers.documents.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
    val plan = qualificationRowPlan(
        asked, session.permissionLevel, operatives.items, accounts, listLoaded = operatives.serverAnswered && operatives.failedSources == 0,
        emailClaims = claims.byEmail,
    ) ?: return null
    val rowId = plan.rowId
    if (rowId == null) return MyQualifications.NotLinked(plan.message ?: return null, loading = plan.decision == QualificationRowPlan.WAIT)
    if (plan.decision == QualificationRowPlan.CREATE) {
        // An operative with no entry: the rule's own words, in place of the page (1.188.0, point 139).
        plan.message?.let { return MyQualifications.NotLinked(it) }
        if (!plan.viewerMayCreate) return MyQualifications.NotLinked(textConstant("QUALIFICATION_ROW_NOT_LINKED_MESSAGE") ?: return null)
        fun documents(list: List<StoredDocument>) = JsonArray(list.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
        val context = JsonObject(mapOf(
            "organizationId" to JsonPrimitive(session.organizationId), "operatives" to documents(operatives.stored),
            "users" to documents(storedUsers.documents), "matchUsersByEmail" to JsonPrimitive(true),
        ))
        if (claims == CompanyClaims.RulesUnavailable) return null
        // Never a second row for somebody who is on the list under another email or an old login: that needs the accounts too, and
        // the company's email claims (1.199.0).
        if (!storedUsers.serverAnswered || storedUsers.failedSources > 0 || claims == CompanyClaims.Loading) return MyQualifications.NotLinked(textConstant("OPERATIVE_ROWS_NOT_LOADED_MESSAGE") ?: return null, loading = true)
        val duplicate = operativeRowDuplicateOf(context, rowId, email, claims.byEmail) ?: return null
        if (duplicate.value != null) return MyQualifications.NotLinked(textConstant("OPERATIVE_ROW_DUPLICATE_MESSAGE") ?: return null)
        // The company their account names, as it is stored: the reader's person has the open one for somebody signed in to a
        // second company. Of another company's person the row takes neither the pay nor the status of their account (P796).
        val account = storedUsers.documents.firstOrNull { it.id == personId }?.data ?: session.userDocument.takeIf { personId == session.uid }
        val home = account?.let(::homeOrganizationOf) ?: JsonNull
        return MyQualifications.Listed(emptyList(), rowId, newRowFor = person?.let { JsonObject(it + ("homeOrganizationId" to home)) })
    }
    val row = operatives.items.firstOrNull { it.text("id") == rowId } ?: return null
    val items = personQualifications(listOf(row), rowId) ?: return null
    return MyQualifications.Listed(items.map { item ->
        val expiry = item.text("expiryIso")?.let { dayKeyInOrganizationZone(it, session.timeZone) ?: return null }
        MyQualification(item, expiry)
    }, rowId)
}
