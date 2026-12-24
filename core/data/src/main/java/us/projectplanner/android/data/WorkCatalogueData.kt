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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.JobTypesWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.canManageSubcontractors
import us.projectplanner.android.rulebook.clientJobs
import us.projectplanner.android.rulebook.clientsListOrder
import us.projectplanner.android.rulebook.jobTypesChangeWriteFields
import us.projectplanner.android.rulebook.jobTypesRecoveredFromJobs
import us.projectplanner.android.rulebook.mergeJobTypeCatalogues
import us.projectplanner.android.rulebook.parseJobTypesDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/** A catalogue page's state: waiting, no rules, or ready. */
sealed interface CatalogueState<out T> {
    data object Loading : CatalogueState<Nothing>

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : CatalogueState<Nothing>

    /** [offline]: the server did not answer within the wait and what shows is the phone's cache (the offline banner). */
    data class Ready<T>(val value: T, val fromCache: Boolean, val failedSources: Int, val offline: Boolean = false) : CatalogueState<T>
}

/** One client (`parseClientDocument`) and the jobs of theirs this person sees (`clientJobs`). */
data class ClientEntry(val client: JsonObject, val jobs: List<JsonObject>)

/**
 * The Job types page. [names]: the stored list, the names still on jobs and the ones always offered
 * (`mergeJobTypeCatalogues`). [removable]: the names that are here only because they are stored. Any other shows again
 * however often it is taken off the stored list (RULEBOOK §21), so the page offers no Delete on it (known issue #633,
 * proposal P655).
 */
data class JobTypesList(val names: List<String>, val removable: Set<String>)

/**
 * The sub contractors page: the firms (`parseSubcontractorDocument`) and `canManageSubcontractors`. [stored] are the
 * firm documents as stored, for a firm's Insurance and RAMS documents (`parseSubcontractorDocuments`).
 */
data class SubcontractorsPage(val firms: List<JsonObject>, val canManage: Boolean, val stored: List<StoredDocument> = emptyList())

/**
 * What Clients, Job types and Sub contractors read (the writes are [ClientEditor] and [JobTypesEditor]). iOS:
 * `ClientsView` / `ClientDetailsView` (`ProjectStore.clients` through `parseClientDocument`; here `clientsListOrder` and `clientJobs`, 1.158.0), `JobTypesManagementView`
 * (`settings/jobTypes` through `parseJobTypesDocument`, `jobTypesRecoveredFromJobs` and `mergeJobTypeCatalogues`), `SubcontractorsView`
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

    /**
     * The session's clients ([OrganizationData.clients]: one listener, held when a snapshot could not be read) in the
     * rulebook's order (`clientsListOrder`), for the Clients page and the job form's client menu.
     */
    internal val clientRows: Flow<Live> = org.clients.mapLatest { rows ->
        if (rows !is Live.Rows) rows else engine.clientsListOrder(rows.items)?.let { rows.copy(items = it) } ?: Live.RulesUnavailable
    }

    /** Every client, in order. */
    val clients: Flow<CatalogueState<List<JsonObject>>> = clientRows
        .map { rows ->
            when (rows) {
                Live.RulesUnavailable -> CatalogueState.RulesUnavailable
                is Live.Rows -> CatalogueState.Ready(rows.items, rows.fromCache, rows.failedSources)
            }
        }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /**
     * One client with their projects and small works this person sees (`clientJobs`, P562). Null: not listed, once the
     * server has answered or the wait is over.
     */
    fun client(id: String): Flow<CatalogueState<ClientEntry?>> =
        item(combine(listOf(clientRows, org.viewer, org.jobs, org.managers, org.operatives, org.bookings, org.managerBookings)) { it.toList() }
            .mapLatest { entry(id, it) }) { it.firstOrNull() }

    private suspend fun entry(id: String, values: List<Any?>): CatalogueState<List<ClientEntry>> {
        val viewer = values[1] as ViewerState
        val lists = (listOf(values[0]) + values.subList(2, 7)).map { it as Live? }
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return CatalogueState.RulesUnavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return CatalogueState.Loading
        val all = lists.map { it as Live.Rows }
        val (clients, jobs, managers, operatives, bookings) = all
        // The visibility context as the works lists pass it (known issue #11: no tasks or deadlines yet).
        val context = JsonObject(mapOf(
            "managers" to JsonArray(managers.items),
            "operatives" to JsonArray(operatives.items),
            "bookings" to JsonArray(bookings.items),
            "managerSiteBookings" to JsonArray(all[5].items),
            "tasks" to JsonArray(emptyList()),
            "deadlineJobIds" to JsonArray(emptyList()),
        ))
        val entries = clients.items.firstOrNull { it.text("id") == id }?.let { client ->
            listOf(ClientEntry(client, engine.clientJobs(client, jobs.items, viewer.viewer.viewer, context) ?: return CatalogueState.RulesUnavailable))
        }.orEmpty()
        return CatalogueState.Ready(entries, all.any { it.fromCache }, all.sumOf { it.failedSources })
    }

    /** `organizations/{org}/settings/{JOB_TYPES_DOCUMENT_ID}`, as iOS `ProjectStore` listens to it. Null: no rules. */
    private val jobTypesDocument: Flow<PlannedRows?> = flow { emit(engine.textConstant("JOB_TYPES_DOCUMENT_ID")) }
        .flatMapLatest { id -> if (id.isNullOrBlank()) flowOf(null) else listener.listenDocument("organizations/${session.organizationId}/settings/$id") }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /** The Job types page (iOS `ProjectStore.jobTypes`: the stored list, names on live jobs, and the restored defaults). */
    val jobTypesList: Flow<CatalogueState<JobTypesList>> = combine(jobTypesDocument, org.jobs, waited()) { doc, jobs, waited -> Triple(doc, jobs, waited) }
        .mapLatest { (doc, jobs, waited) ->
            if (doc == null || jobs is Live.RulesUnavailable) return@mapLatest CatalogueState.RulesUnavailable
            // A cache-only "no document" waits for the server; after the wait it reads as none (the rulebook's list)
            // with the offline banner.
            val cacheMiss = doc.fromCache && doc.documents.isEmpty() && doc.failedSources == 0
            if (jobs == null || (cacheMiss && !waited)) return@mapLatest CatalogueState.Loading
            jobs as Live.Rows
            val stored = engine.parseJobTypesDocument(doc.documents.firstOrNull()?.data, null) ?: return@mapLatest CatalogueState.RulesUnavailable
            val no = CatalogueState.RulesUnavailable
            val recovered = engine.jobTypesRecoveredFromJobs(jobs.stored) ?: return@mapLatest no
            val names = engine.mergeJobTypeCatalogues(stored, recovered) ?: return@mapLatest no
            // The list as it is without the stored names, then what is left of [names] without those.
            val lasting = engine.mergeJobTypeCatalogues(emptyList(), recovered) ?: return@mapLatest no
            val removable = when (val left = engine.jobTypesChangeWriteFields(names, remove = lasting) ?: return@mapLatest no) {
                JobTypesWrite.Nothing -> names
                is JobTypesWrite.Change -> engine.parseJobTypesDocument(left.set, null) ?: return@mapLatest no
            }
            CatalogueState.Ready(JobTypesList(names, removable.toSet()), doc.fromCache || jobs.fromCache, doc.failedSources + jobs.failedSources, offline = cacheMiss)
        }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /** The job types' names (the job form's menu). */
    val jobTypes: Flow<CatalogueState<List<String>>> = jobTypesList.map { state ->
        when (state) {
            CatalogueState.Loading -> CatalogueState.Loading
            CatalogueState.RulesUnavailable -> CatalogueState.RulesUnavailable
            is CatalogueState.Ready -> CatalogueState.Ready(state.value.names, state.fromCache, state.failedSources, state.offline)
        }
    }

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
