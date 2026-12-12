package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.canManageSubcontractors
import us.projectplanner.android.rulebook.mergeJobTypeCatalogues
import us.projectplanner.android.rulebook.parseClients
import us.projectplanner.android.rulebook.parseJobTypesDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.visibleJobs

/** A catalogue page's state: waiting, no rules, or ready. */
sealed interface CatalogueState<out T> {
    data object Loading : CatalogueState<Nothing>

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : CatalogueState<Nothing>

    /** [offline]: the server did not answer within the wait and what shows is the phone's cache (the offline banner). */
    data class Ready<T>(val value: T, val fromCache: Boolean, val failedSources: Int, val offline: Boolean = false) : CatalogueState<T>
}

/** One client (`parseClientDocument`) and the jobs of theirs this person sees (`visibleJobs`). */
data class ClientEntry(val client: JsonObject, val jobs: List<JsonObject>)

/**
 * The sub contractors page: the firms (`parseSubcontractorDocument`) and `canManageSubcontractors`. [stored] are the
 * firm documents as stored, for a firm's Insurance and RAMS documents (`parseSubcontractorDocuments`).
 */
data class SubcontractorsPage(val firms: List<JsonObject>, val canManage: Boolean, val stored: List<StoredDocument> = emptyList())

/**
 * Clients, Job types and Sub contractors, read only. iOS: `ClientsView` / `ClientDetailsView` (`ProjectStore.clients`
 * through `parseClientDocument`, the client's works through `WorkAccess.visibleWorks`), `JobTypesManagementView`
 * (`settings/jobTypes` through `parseJobTypesDocument` and `mergeJobTypeCatalogues`), `SubcontractorsView`
 * (`SubcontractorStore` through `parseSubcontractorDocument`, `canManageSubcontractors`). Kotlin decides nothing.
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
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    /** False, then true once [waitMs] has passed. */
    private fun waited(): Flow<Boolean> = flow { emit(false); delay(waitMs); emit(true) }

    /**
     * One item of a list page (a client, a firm): [find] its entry. While it is not listed and the list is the phone's
     * cache only, waits up to [waitMs] for the server; after that answers "not listed" (null) with the offline flag.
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
                        else -> CatalogueState.Ready(null, state.fromCache, state.failedSources, state.offline || state.fromCache)
                    }
                }
            }
        }.distinctUntilChanged()

    private val clientQueries = listOf<PlannedQuery>(PlannedQuery.All("clients"))

    // Recorded for the data check (RULEBOOK §27). Client documents that arrived but none could be read keep the clients
    // held (iOS ProjectStore.swift:564-568 passes `rowCount`; known issue #85).
    internal val clientRows: Flow<Live> = org.parity
        .track("clients", ParityQuery.Plan(session.organizationId, clientQueries, null)) { listener.listen(session.organizationId, clientQueries) }
        .distinctUntilChanged()
        .readLive(
            refuseUnread = true,
            rowCount = { LiveSnapshotMerge.readableRowCount(engine, it.map(StoredDocument::id)) },
            parse = { engine.parseClients(it) },
        ) { rows, items -> Live.Rows(items, rows.fromCache, rows.failedSources) }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /** Every client, each with the works this person may see (iOS `ClientDetailsView.clientProjects`). */
    val clients: Flow<CatalogueState<List<ClientEntry>>> =
        combine(listOf(clientRows, org.viewer, org.jobs, org.managers, org.operatives, org.bookings, org.managerBookings)) { it.toList() }
            .mapLatest { buildClients(it) }
            .distinctUntilChanged()
            .shareIn(scope, sharing, 1)

    private suspend fun buildClients(values: List<Any?>): CatalogueState<List<ClientEntry>> {
        val viewer = values[1] as ViewerState
        val lists = (listOf(values[0]) + values.subList(2, 7)).map { it as Live? }
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return CatalogueState.RulesUnavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return CatalogueState.Loading
        val (clients, jobs, managers, operatives, bookings) = lists.map { it as Live.Rows }
        val managerBookings = lists[5] as Live.Rows
        // The visibility context as the works lists pass it (known issue #11: no tasks or deadlines yet).
        val context = JsonObject(mapOf(
            "managers" to JsonArray(managers.items),
            "operatives" to JsonArray(operatives.items),
            "bookings" to JsonArray(bookings.items),
            "managerSiteBookings" to JsonArray(managerBookings.items),
            "tasks" to JsonArray(emptyList()),
            "deadlineJobIds" to JsonArray(emptyList()),
        ))
        val visible = engine.visibleJobs(jobs.items, viewer.viewer.viewer, context) ?: return CatalogueState.RulesUnavailable
        val entries = clients.items.map { client ->
            val id = client.text("id")
            // iOS `$0.client.id == client.id`: the job's client as its reader gave it, compared exactly.
            ClientEntry(client, visible.filter { job -> id != null && (job["client"] as? JsonObject)?.text("id") == id })
        }
        val all = lists.map { it as Live.Rows }
        return CatalogueState.Ready(entries, all.any { it.fromCache }, all.sumOf { it.failedSources })
    }

    /** `organizations/{org}/settings/{JOB_TYPES_DOCUMENT_ID}`, as iOS `ProjectStore` listens to it. Null: no rules. */
    private val jobTypesDocument: Flow<PlannedRows?> = flow { emit(engine.textConstant("JOB_TYPES_DOCUMENT_ID")) }
        .flatMapLatest { id -> if (id.isNullOrBlank()) flowOf(null) else listener.listenDocument("organizations/${session.organizationId}/settings/$id") }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /** The job types (iOS `ProjectStore.jobTypes`: the stored list, names on live jobs, and the restored defaults). */
    val jobTypes: Flow<CatalogueState<List<String>>> = combine(jobTypesDocument, org.jobs, waited()) { doc, jobs, waited -> Triple(doc, jobs, waited) }
        .mapLatest { (doc, jobs, waited) ->
            if (doc == null || jobs is Live.RulesUnavailable) return@mapLatest CatalogueState.RulesUnavailable
            // A cache-only "no document" waits for the server; after the wait it reads as none (the rulebook's list)
            // with the offline banner.
            val cacheMiss = doc.fromCache && doc.documents.isEmpty() && doc.failedSources == 0
            if (jobs == null || (cacheMiss && !waited)) return@mapLatest CatalogueState.Loading
            jobs as Live.Rows
            val stored = engine.parseJobTypesDocument(doc.documents.firstOrNull()?.data, null) ?: return@mapLatest CatalogueState.RulesUnavailable
            // iOS `jobTypesRecoveredFromWorks`: each live job's custom type and stored type, as they are.
            val recovered = jobs.items.flatMap { job -> listOfNotNull(job.text("customJobType"), job.text("jobType")) }
                .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val merged = engine.mergeJobTypeCatalogues(stored, recovered) ?: return@mapLatest CatalogueState.RulesUnavailable
            CatalogueState.Ready(merged, doc.fromCache || jobs.fromCache, doc.failedSources + jobs.failedSources, offline = cacheMiss)
        }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /** The firms, in the reader's order, and whether this person manages them. */
    val subcontractors: Flow<CatalogueState<SubcontractorsPage>> = org.subcontractors
        .mapLatest { firms ->
            if (firms is Live.RulesUnavailable) return@mapLatest CatalogueState.RulesUnavailable
            firms as Live.Rows
            val manage = engine.canManageSubcontractors(session.userDocument) ?: return@mapLatest CatalogueState.RulesUnavailable
            CatalogueState.Ready(SubcontractorsPage(firms.items, manage, firms.stored), firms.fromCache, firms.failedSources)
        }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)
}
