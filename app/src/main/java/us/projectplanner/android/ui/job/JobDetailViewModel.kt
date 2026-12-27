package us.projectplanner.android.ui.job

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.data.JobDetailData
import us.projectplanner.android.data.JobDetailState
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.PostcodeLookup
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.TasksData
import us.projectplanner.android.data.VariationsData
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.jobPlace
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.jobedit.JobEditFlags
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** One Manage tile: its badge (`jobTileBadges`; Variations: `openVariationCount`), red for Scheduling as on the iPhone. */
data class JobTileUi(val tile: JobTile, val badge: Int?, val danger: Boolean)

/** What a job's page shows. Display only: every answer is the rulebook's ([JobDetailData]). */
sealed interface JobUi {
    data object Loading : JobUi
    data object RulesUnavailable : JobUi
    data object NotFound : JobUi
    /** It could not be read, so nobody can say that it is not there. */
    data class Unread(val why: NotRead) : JobUi
    data class Ready(
        val smallWorks: Boolean,
        val jobNumber: String,
        val siteName: String,
        /** Shown to everyone, as the iPhone and the website (only the iPhone's list cards leave it out for operatives). */
        val client: String?,
        /** `active`, `upcoming`, `completed` or `inactive`. */
        val status: String,
        val typeLabel: String?,
        /** Null: the tasks were not read, so nobody knows. */
        val openTasks: Int?,
        /** `worksCardProgress`, 0–100: the hero's bar and "% Complete". */
        val progress: Int,
        /** `worksCardDeadline`'s `days` when its kind is `remaining` (the "Days left" stat); null shows "—". */
        val daysLeft: Int?,
        /** `worksCardDeadline`'s label under "—" ("Completed", "Inactive"); null shows "Days left". */
        val daysCaption: String?,
        val tiles: List<JobTileUi>,
        val managers: String?,
        val timeline: String?,
        val description: String?,
        /** The address, or the pin as "lat, lng" when only a pin is stored; null when neither. */
        val location: String?,
        val offline: Boolean,
        /** `canEditJob`: the bar's Edit button (A40). */
        val canEdit: Boolean = false,
        /** `openMapsForProject`: the link the Location page's Maps buttons open; null hides them (P49, known issue #44). */
        val mapsUrl: String? = null,
    ) : JobUi
}

/** A job's page (iOS `ProjectDetailView`), read only, for the job [open] names. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobDetailViewModel @Inject constructor(private val lookup: PostcodeLookup) : ViewModel() {
    /** The job, and how many of its variations are open (null until known, so the page never waits for it). */
    private class Sources(val job: JobDetailData, val openVariations: Flow<Int?>)

    private val data = MutableStateFlow<Sources?>(null)

    val ui: StateFlow<JobUi> = data
        .flatMapLatest { sources ->
            if (sources == null) flowOf(JobUi.Loading) else combine(sources.job.state, sources.openVariations) { state, open -> present(state, open) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobUi.Loading)

    private val engine = MutableStateFlow<RulebookEngine?>(null)
    private val online = MutableStateFlow<Flow<Boolean>>(flowOf(false))

    /** Where the job goes on the Location page's small map ([jobPlace]). Worked out only while that page shows. */
    val place: StateFlow<MapPoint?> = engine
        .flatMapLatest { engine ->
            if (engine == null) return@flatMapLatest flowOf(null)
            val job = data.flatMapLatest { it?.job?.state ?: flowOf(JobDetailState.Loading) }.map { (it as? JobDetailState.Ready)?.job }
            jobPlace(engine, lookup, job, online.flatMapLatest { it }, viewModelScope)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** [withTiles]: the page with the Manage tiles, whose Variations tile shows a number; the Location page has none. */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String, withTiles: Boolean = true) {
        if (data.value != null) return
        online.value = shared.isOnline
        engine.value = shared.engine
        val org = shared.organization(session)
        val tasks = TasksData(shared.engine, org, session, viewModelScope)
        // Asks `canSeeVariations` before it reads anything, so an operative's page reads no variations.
        val openCount: Flow<Int?> = if (!withTiles) flowOf(null) else VariationsData(shared.engine, org, shared.listener, session, jobId, kind, viewModelScope)
            .page.map(::openVariations).onStart { emit(null) }.distinctUntilChanged()
        data.value = Sources(JobDetailData(shared.engine, org, tasks, session, jobId, kind, viewModelScope, online = shared.isOnline), openCount)
    }

    companion object {
        private val timelineFormat = DateTimeFormatter.ofPattern("dd MMM yy", Locale.UK)

        private fun day(key: String?): String? =
            key?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it).format(timelineFormat) }.getOrNull() }

        private fun number(job: JsonObject, name: String): Double? = (job[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

        /**
         * iOS `locationDisplayText`: the address as shown ([address], the rulebook's `tidyUkPostcodesInText` of the
         * stored `siteAddress`), else the stored pin to 5 decimals.
         */
        internal fun location(job: JsonObject, address: String?): String? {
            address?.takeIf { it.isNotBlank() }?.let { return it }
            val lat = number(job, "latitude") ?: return null
            val lng = number(job, "longitude") ?: return null
            return String.format(Locale.UK, "%.5f, %.5f", lat, lng)
        }

        /** The rulebook's `openVariationCount` (iOS `countOpenVariations`); null when it isn't known or they may not be seen. */
        internal fun openVariations(state: SiteState<VariationsPage>): Int? =
            (state as? SiteState.Ready)?.takeIf { it.unread == null }?.value?.takeIf { it.allowed }?.openCount

        internal fun present(state: JobDetailState, openVariations: Int? = null): JobUi = when (state) {
            JobDetailState.Loading -> JobUi.Loading
            JobDetailState.RulesUnavailable -> JobUi.RulesUnavailable
            JobDetailState.NotFound -> JobUi.NotFound
            is JobDetailState.Unread -> JobUi.Unread(state.why)
            is JobDetailState.Ready -> {
                val job = state.job
                val start = day(job.text("startDayKey"))
                val end = day(job.text("endDayKey"))
                JobUi.Ready(
                    smallWorks = state.collection == "smallWorks",
                    jobNumber = job.text("jobNumber").orEmpty(),
                    siteName = job.text("siteName").orEmpty(),
                    client = (job["client"] as? JsonObject)?.text("name")?.takeIf { it.isNotBlank() },
                    status = state.status,
                    typeLabel = state.typeLabel,
                    openTasks = state.badges["openTasks"],
                    progress = state.progress,
                    // Display only: the stat shows the rulebook's day count when it gives one, else its label.
                    daysLeft = if (state.deadline.text("kind") == "remaining") (state.deadline["days"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull else null,
                    daysCaption = state.deadline.text("label")?.takeIf { it.isNotBlank() && state.deadline.text("kind") != "remaining" },
                    tiles = state.tiles.map { tile ->
                        when (tile) {
                            JobTile.Scheduling -> JobTileUi(tile, state.badges["tentativeBookings"], danger = true)
                            JobTile.Tasks -> JobTileUi(tile, state.badges["openTasks"], danger = false)
                            JobTile.ActiveUsers -> JobTileUi(tile, state.badges["activeUsers"], danger = false)
                            JobTile.Variations -> JobTileUi(tile, openVariations, danger = false)
                            else -> JobTileUi(tile, null, danger = false)
                        }
                    },
                    managers = state.managerNames.joinToString(", ").ifBlank { null },
                    timeline = if (start != null && end != null) "$start – $end" else start ?: end,
                    description = job.text("description")?.takeIf { it.isNotBlank() },
                    location = location(job, state.siteAddress),
                    offline = state.failedSources > 0,
                    canEdit = state.canEdit && JobEditFlags.ENABLED,
                    mapsUrl = state.mapsUrl,
                )
            }
        }
    }
}
