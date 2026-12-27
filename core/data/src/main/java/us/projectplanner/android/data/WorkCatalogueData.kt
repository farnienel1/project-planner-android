package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.WorksCard
import us.projectplanner.android.rulebook.WorksListAnswerCache
import us.projectplanner.android.rulebook.canManageSubcontractors
import us.projectplanner.android.rulebook.clientJobs
import us.projectplanner.android.rulebook.clientsListOrder
import us.projectplanner.android.rulebook.jobManagerRoster
import us.projectplanner.android.rulebook.jobTypesRecoveredFromJobs
import us.projectplanner.android.rulebook.mergeJobTypeCatalogues
import us.projectplanner.android.rulebook.parseJobTypesDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.tidyUkPostcodesInTexts
import us.projectplanner.android.rulebook.worksCards

/** A catalogue page's state: waiting, no rules, or ready. */
sealed interface CatalogueState<out T> {
    data object Loading : CatalogueState<Nothing>

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : CatalogueState<Nothing>

    /**
     * [offline]: the server did not answer within the wait and what shows is the phone's cache (the offline banner).
     * [unread]: the list (clients, firms) has nothing in it and was not read ([NotRead]). [missing]: what is not in [value] was not
     * read ([missingNotRead]), so a page of one of them never says that it is not there.
     */
    data class Ready<T>(
        val value: T, val fromCache: Boolean, val failedSources: Int, val offline: Boolean = false, val unread: NotRead? = null, val missing: NotRead? = null,
    ) : CatalogueState<T>
}

/** One client (`parseClientDocument`) and their address as the pages show it (`tidyUkPostcodesInText`); null when blank. */
data class ClientRow(val client: JsonObject, val address: String?)

/** One of a client's jobs with its Projects list card (`worksCards`) and address (`tidyUkPostcodesInText`, null when blank). */
data class ClientJob(val job: JsonObject, val card: WorksCard, val address: String?)

/** Each of [rows]' [key] as a page shows it: through `tidyUkPostcodesInText` (iOS `UKPostcodeText.tidyAddress`), null for a blank one. Null without an answer. */
internal suspend fun RulebookEngine.addressesAsShown(rows: List<JsonObject>, key: String): List<String?>? {
    val stored = rows.map { row -> row.text(key)?.trim()?.ifEmpty { null } }
    val texts = stored.filterNotNull().distinct()
    val shown = texts.zip(tidyUkPostcodesInTexts(texts) ?: return null).toMap()
    return stored.map { text -> text?.let(shown::getValue) }
}

/** One client and the jobs of theirs this person sees (`clientJobs`). */
data class ClientEntry(val client: ClientRow, val jobs: List<ClientJob>)

/**
 * The sub contractors page: the firms (`parseSubcontractorDocument`) and `canManageSubcontractors`. [stored] are the
 * firm documents as stored, for a firm's Insurance and RAMS documents (`parseSubcontractorDocuments`).
 */
data class SubcontractorsPage(val firms: List<JsonObject>, val canManage: Boolean, val stored: List<StoredDocument> = emptyList())

/**
 * What Clients, Job types and Sub contractors read (the writes are [ClientEditor] and [JobTypesEditor]). iOS:
 * `ClientsView` / `ClientDetailsView` (`ProjectStore.clients` through `parseClientDocument`; here `clientsListOrder` and
 * `clientJobs`, 1.158.0), `JobTypesManagementView` (`settings/jobTypes` through `parseJobTypesDocument`,
 * `jobTypesRecoveredFromJobs` and `mergeJobTypeCatalogues`), `SubcontractorsView` (`SubcontractorStore` through
 * `parseSubcontractorDocument`, `canManageSubcontractors`). Kotlin decides nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkCatalogueData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    scope: CoroutineScope,
    /** How long a cache-only "no document" or "not listed" waits for the server before the page shows offline. */
    private val waitMs: Long = 5_000,
    /** The clock for "today" (tests pass a fixed one). */
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    /** The job cards' day moves on at the organisation's midnight, as the Projects list's ([WorksListData]). */
    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
    private val cardAnswers = WorksListAnswerCache()

    /** False, then true once [waitMs] has passed. */
    private fun waited(): Flow<Boolean> = flow { emit(false); delay(waitMs); emit(true) }

    /**
     * One item of a list page (a client, a firm): [find] its entry. While it is not listed and the list is the phone's
     * cache only, waits up to [waitMs] for the server; after that answers "not listed" (null) with the offline flag, and with why
     * nobody can say so ([CatalogueState.Ready.missing]) while the server has not answered or the read failed.
     */
    fun <T, R : Any> item(source: Flow<CatalogueState<T>>, find: (T) -> R?): Flow<CatalogueState<R?>> =
        combine(source, waited()) { state, waited ->
            when (state) {
                CatalogueState.Loading -> CatalogueState.Loading
                CatalogueState.RulesUnavailable -> CatalogueState.RulesUnavailable
                is CatalogueState.Ready -> {
                    val found = find(state.value)
                    when {
                        found != null -> CatalogueState.Ready(found, state.fromCache, state.failedSources, state.offline)
                        state.fromCache && state.failedSources == 0 && !waited -> CatalogueState.Loading
                        else -> CatalogueState.Ready(null, state.fromCache, state.failedSources, state.offline || state.fromCache, missing = state.missing?.after(waited))
                    }
                }
            }
        }.distinctUntilChanged()

    /**
     * The session's clients ([OrganizationData.clients]: one listener, held when a snapshot could not be read) in the
     * rulebook's order (`clientsListOrder`), for the Clients page and the job form's client menu.
     */
    internal val clientRows: Flow<Live> = org.clients.mapLatest { rows ->
        if (rows !is Live.Rows) rows else engine.clientsListOrder(rows.items)?.let { rows.copy(items = it) } ?: Live.RulesUnavailable
    }

    /** The clients with their addresses as shown; null without an answer. */
    private suspend fun shown(clients: List<JsonObject>): List<ClientRow>? =
        engine.addressesAsShown(clients, "address")?.let { clients.zip(it, ::ClientRow) }

    /** Every client, in order. */
    val clients: Flow<CatalogueState<List<ClientRow>>> = clientRows
        .mapLatest { rows ->
            when (rows) {
                Live.RulesUnavailable -> CatalogueState.RulesUnavailable
                is Live.Rows -> shown(rows.items)?.let { CatalogueState.Ready(it, rows.fromCache, rows.failedSources, unread = rows.notRead(), missing = rows.missingNotRead()) } ?: CatalogueState.RulesUnavailable
            }
        }
        .startedAgain(org.asked) { it == CatalogueState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /**
     * One client with their projects and small works this person sees (`clientJobs`, P561). Null: not listed, once the
     * server has answered or the wait is over.
     */
    fun client(id: String): Flow<CatalogueState<ClientEntry?>> =
        item(combine(listOf(clientRows, org.viewer, org.jobs, org.managers, org.operatives, org.bookings, org.managerBookings, org.users, midnight)) { it.toList() }
            .mapLatest { entry(id, it) }) { it.firstOrNull() }

    private suspend fun entry(id: String, values: List<Any?>): CatalogueState<List<ClientEntry>> {
        val viewer = values[1] as ViewerState
        val lists = (listOf(values[0]) + values.subList(2, 8)).map { it as Live? }
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return CatalogueState.RulesUnavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return CatalogueState.Loading
        val all = lists.map { it as Live.Rows }
        val (clients, jobs, managers, operatives, bookings) = all
        // The visibility context as the works lists pass it, without tasks or deadlines: only staff open a client, and they
        // see every job.
        val context = JsonObject(mapOf(
            "managers" to JsonArray(managers.items),
            "operatives" to JsonArray(operatives.items),
            "bookings" to JsonArray(bookings.items),
            "managerSiteBookings" to JsonArray(all[5].items),
            "tasks" to JsonArray(emptyList()),
            "deadlineJobIds" to JsonArray(emptyList()),
        ))
        val entries = clients.items.firstOrNull { it.text("id") == id }?.let { client ->
            // RULEBOOK §21 (P561): their projects, then their small works, so a job stored in both collections is both.
            val theirs = engine.clientJobs(client, jobs.everyJob, viewer.viewer.viewer, context) ?: return CatalogueState.RulesUnavailable
            val roster = jobManagerRoster(managers.items, all[6].items, session.organizationId)
            listOf(ClientEntry(
                client = shown(listOf(client))?.single() ?: return CatalogueState.RulesUnavailable,
                jobs = cards(theirs, DailyOverviewInput.iso(values[8] as Long), roster) ?: return CatalogueState.RulesUnavailable,
            ))
        }.orEmpty()
        return CatalogueState.Ready(entries, all.any { it.fromCache }, all.sumOf { it.failedSources }, missing = clients.missingNotRead())
    }

    /** Each job as the Projects list draws it (iOS `ProjectDetailRowView`): `worksCards` with this [roster]'s managers. */
    private suspend fun cards(jobs: List<JsonObject>, now: String, roster: JsonObject): List<ClientJob>? {
        val cards = engine.worksCards(jobs, now, session.timeZone, roster, cardAnswers) ?: return null
        val addresses = engine.addressesAsShown(jobs, "siteAddress") ?: return null
        return jobs.mapIndexed { index, job -> ClientJob(job, cards[index], addresses[index]) }
    }

    /** `organizations/{org}/settings/{JOB_TYPES_DOCUMENT_ID}`, as iOS `ProjectStore` listens to it. Null: no rules. */
    private val jobTypesDocument: Flow<PlannedRows?> = flow { emit(engine.textConstant("JOB_TYPES_DOCUMENT_ID")) }
        .flatMapLatest { id -> if (id.isNullOrBlank()) flowOf(null) else listener.listenDocument("organizations/${session.organizationId}/settings/$id") }
        .startedAgain(org.asked) { it == null }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /** The Job types page and the job form's menu (iOS `ProjectStore.jobTypes`: the stored list, names on live jobs, and the restored defaults). */
    val jobTypes: Flow<CatalogueState<List<String>>> = combine(jobTypesDocument, org.jobs, waited()) { doc, jobs, waited -> Triple(doc, jobs, waited) }
        .mapLatest { (doc, jobs, waited) ->
            if (doc == null || jobs is Live.RulesUnavailable) return@mapLatest CatalogueState.RulesUnavailable
            // A cache-only "no document" waits for the server; after the wait it reads as none (the rulebook's list), and
            // `unread` tells the page that the company's own list is not in it (known issue 1410).
            val cacheMiss = doc.fromCache && doc.documents.isEmpty() && doc.failedSources == 0
            if (jobs == null || (cacheMiss && !waited)) return@mapLatest CatalogueState.Loading
            jobs as Live.Rows
            val stored = engine.parseJobTypesDocument(doc.documents.firstOrNull()?.data, null) ?: return@mapLatest CatalogueState.RulesUnavailable
            val recovered = engine.jobTypesRecoveredFromJobs(jobs.stored) ?: return@mapLatest CatalogueState.RulesUnavailable
            val names = engine.mergeJobTypeCatalogues(stored, recovered) ?: return@mapLatest CatalogueState.RulesUnavailable
            CatalogueState.Ready(names, doc.fromCache || jobs.fromCache, doc.failedSources + jobs.failedSources, offline = cacheMiss, unread = doc.notRead())
        }
        .startedAgain(org.asked) { it == CatalogueState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /**
     * The jobs as the server has them now, for the job type names still on them (`jobTypeDeleteRefusal`); null when it has
     * not answered within [waitMs].
     */
    suspend fun jobsNow(): Live? = withTimeoutOrNull(waitMs) {
        org.jobs.filterNotNull().first { it !is Live.Rows || it.serverAnswered || it.failedSources > 0 }
    }

    /** The firms, in the reader's order, and whether this person manages them. */
    val subcontractors: Flow<CatalogueState<SubcontractorsPage>> = org.subcontractors
        .mapLatest { firms ->
            if (firms is Live.RulesUnavailable) return@mapLatest CatalogueState.RulesUnavailable
            firms as Live.Rows
            val manage = engine.canManageSubcontractors(session.userDocument) ?: return@mapLatest CatalogueState.RulesUnavailable
            CatalogueState.Ready(SubcontractorsPage(firms.items, manage, firms.stored), firms.fromCache, firms.failedSources, unread = firms.notRead(), missing = firms.missingNotRead())
        }
        .startedAgain(org.asked) { it == CatalogueState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)
}
