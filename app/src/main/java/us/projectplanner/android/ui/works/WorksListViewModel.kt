package us.projectplanner.android.ui.works

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WorksListData
import us.projectplanner.android.data.WorksListState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.WorksCard
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.worksListSearch
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** What a Projects or Small works list shows. */
sealed interface WorksUi {
    data object Loading : WorksUi
    data object RulesUnavailable : WorksUi
    data class Ready(
        /** The tab shown: `mine`, `all`, `active`, `upcoming` or `completed`. */
        val tab: String,
        val hasMine: Boolean,
        val myTabLabel: String,
        val myEmptyTitle: String,
        /** My list's length; null while the saved list is not known yet. */
        val mineCount: Int?,
        val counts: Map<String, Int>,
        /** The tab's jobs the search keeps (`worksListSearch`); null for `mine` while the saved list is not known yet. */
        val rows: List<WorkRow>?,
        /** The search text, as typed. */
        val query: String,
        /** The tab has jobs before the search (an empty [rows] then reads "No projects match your search."). */
        val tabHasJobs: Boolean,
        val showClient: Boolean,
        val offline: Boolean,
    ) : WorksUi
}

/**
 * One job card, copied from the rulebook's reader row (`parseJobDocument`) and its [WorksCard] (`jobWorkStatus`,
 * `worksCardProgress`, `worksCardDeadline`, `jobTypeDisplay`, `jobManagerDisplayName`). Display only.
 * [dates] writes the job's organisation day keys as the iPhone does ("1 Dec 2026 – 20 Dec 2026"): no zone, no maths.
 */
data class WorkRow(
    val id: String,
    val jobNumber: String,
    /** `jobTypeDisplay`'s label, in capitals as the iPhone styles it; blank shows no chip. */
    val type: String,
    /** `jobTypeDisplay`'s swatch: `proj`, `blue`, `teal`, `amber`, `violet`, `sw` or `slate`. */
    val swatch: String,
    val siteName: String,
    val client: String?,
    val address: String?,
    /** `jobManagerDisplayName`; null hides the row. */
    val manager: String?,
    val dates: String?,
    /** `active`, `upcoming`, `completed` or `inactive`. */
    val status: String,
    /** `worksCardProgress`, 0–100. */
    val progress: Int,
    /** `worksCardDeadline`'s label (null shows no chip) and tone (`ok`, `soon`, `over`, `done`). */
    val deadline: String?,
    val deadlineTone: String,
) {
    companion object {
        private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

        private fun day(key: String?): String? = key?.takeIf { it.isNotBlank() }?.let {
            runCatching { LocalDate.parse(it).format(dayFormat) }.getOrNull()
        }

        fun from(job: JsonObject, card: WorksCard): WorkRow {
            val start = day(job.text("startDayKey"))
            val end = day(job.text("endDayKey"))
            return WorkRow(
                id = job.text("id").orEmpty(),
                jobNumber = job.text("jobNumber").orEmpty(),
                // The rulebook's label; capitals are the iPhone card's styling only.
                type = card.typeLabel.uppercase(Locale.UK),
                swatch = card.typeSwatch,
                siteName = job.text("siteName").orEmpty(),
                client = (job["client"] as? JsonObject)?.text("name")?.takeIf { it.isNotBlank() },
                address = job.text("siteAddress")?.takeIf { it.isNotBlank() },
                manager = card.manager.takeIf { it.isNotEmpty() },
                dates = if (start != null && end != null) "$start – $end" else start ?: end,
                status = card.status,
                progress = card.progress,
                deadline = card.deadlineLabel.takeIf { it.isNotEmpty() },
                deadlineTone = card.deadlineTone,
            )
        }
    }
}

/**
 * A Projects (`projects`) or Small works (`smallWorks`) list for the session. Which jobs, which tab, the counts, each
 * job's card, the My list and what the search keeps (`worksListSearch`) are the rulebook's ([WorksListData]); the tab
 * picked and the search text are the person's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WorksListViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<Pair<RulebookEngine, WorksListData>?>(null)
    /** The tab the person picked; null = the rulebook's default (`defaultWorksListTab`). */
    private val picked = MutableStateFlow<String?>(null)
    private val query = MutableStateFlow("")

    val ui: StateFlow<WorksUi> = data
        .flatMapLatest { opened ->
            if (opened == null) flowOf(WorksUi.Loading)
            else combine(opened.second.list, picked, query) { state, tab, text -> Triple(state, tab, text) }
                .mapLatest { (state, tab, text) -> present(opened.first, state, tab, text) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorksUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel, kind: String) {
        if (data.value != null) return
        data.value = shared.engine to WorksListData(shared.engine, shared.organization(session), shared.listener, session, kind, viewModelScope)
    }

    fun choose(tab: String) {
        picked.value = tab
    }

    fun search(text: String) {
        query.value = text
    }

    private suspend fun present(engine: RulebookEngine, state: WorksListState, chosen: String?, text: String): WorksUi = when (state) {
        WorksListState.Loading -> WorksUi.Loading
        WorksListState.RulesUnavailable -> WorksUi.RulesUnavailable
        is WorksListState.Ready -> {
            val hasMine = state.hasMine
            val tab = (chosen ?: state.defaultTab).takeUnless { it == "mine" && !hasMine } ?: state.defaultTab
            val jobs: List<JsonObject>? = when (tab) {
                "mine" -> state.mine
                "all" -> state.visible
                else -> state.tabs[tab].orEmpty()
            }
            WorksUi.Ready(
                tab = tab,
                hasMine = hasMine,
                myTabLabel = state.myTabLabel,
                myEmptyTitle = state.myEmptyTitle,
                mineCount = state.mine?.size,
                counts = state.counts,
                rows = jobs?.let { all ->
                    val kept = engine.worksListSearch(all, text) ?: return WorksUi.RulesUnavailable
                    kept.map { job ->
                        val id = (job["id"] as? JsonPrimitive)?.content.orEmpty()
                        WorkRow.from(job, state.cards[id] ?: return WorksUi.RulesUnavailable)
                    }
                },
                query = text,
                tabHasJobs = !jobs.isNullOrEmpty(),
                showClient = !state.operativeMode,
                offline = state.failedSources > 0,
            )
        }
    }
}
