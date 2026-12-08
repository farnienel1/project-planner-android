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
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WorksListData
import us.projectplanner.android.data.WorksListState
import us.projectplanner.android.rulebook.text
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
        /** The tab's jobs; null for `mine` while the saved list is not known yet. */
        val rows: List<WorkRow>?,
        val showClient: Boolean,
        val offline: Boolean,
    ) : WorksUi
}

/**
 * One job card, copied from the rulebook's reader row (`parseJobDocument`) and `jobWorkStatus`. Display only.
 * [dates] writes the job's organisation day keys as the iPhone does ("1 Dec 2026 – 20 Dec 2026"): no zone, no maths.
 */
data class WorkRow(
    val id: String,
    val jobNumber: String,
    val type: String,
    val siteName: String,
    val client: String?,
    val address: String?,
    val manager: String?,
    val dates: String?,
    /** `active`, `upcoming`, `completed` or `inactive`. */
    val status: String,
) {
    companion object {
        private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

        private fun day(key: String?): String? = key?.takeIf { it.isNotBlank() }?.let {
            runCatching { LocalDate.parse(it).format(dayFormat) }.getOrNull()
        }

        fun from(job: JsonObject, status: String): WorkRow {
            val start = day(job.text("startDayKey"))
            val end = day(job.text("endDayKey"))
            return WorkRow(
                id = job.text("id").orEmpty(),
                jobNumber = job.text("jobNumber").orEmpty(),
                // As the iPhone's card: the custom type when there is one, else the type, in capitals.
                type = (job.text("customJobType")?.takeIf { it.isNotBlank() } ?: job.text("jobType").orEmpty()).uppercase(Locale.UK),
                siteName = job.text("siteName").orEmpty(),
                client = (job["client"] as? JsonObject)?.text("name")?.takeIf { it.isNotBlank() },
                address = job.text("siteAddress")?.takeIf { it.isNotBlank() },
                manager = job.text("managerName")?.takeIf { it.isNotBlank() },
                dates = if (start != null && end != null) "$start – $end" else start ?: end,
                status = status,
            )
        }
    }
}

/**
 * A Projects (`projects`) or Small works (`smallWorks`) list for the session. Which jobs, which tab, the counts, each
 * job's status and the My list are the rulebook's ([WorksListData]); the tab picked is the person's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WorksListViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<WorksListData?>(null)
    /** The tab the person picked; null = the rulebook's default (`defaultWorksListTab`). */
    private val picked = MutableStateFlow<String?>(null)

    val ui: StateFlow<WorksUi> = data
        .flatMapLatest { it?.list ?: flowOf(WorksListState.Loading) }
        .let { list -> combine(list, picked) { state, tab -> present(state, tab) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorksUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel, kind: String) {
        if (data.value != null) return
        data.value = WorksListData(shared.engine, shared.organization(session), shared.listener, session, kind, viewModelScope)
    }

    fun choose(tab: String) {
        picked.value = tab
    }

    private fun present(state: WorksListState, chosen: String?): WorksUi = when (state) {
        WorksListState.Loading -> WorksUi.Loading
        WorksListState.RulesUnavailable -> WorksUi.RulesUnavailable
        is WorksListState.Ready -> {
            val hasMine = state.defaultTab == "mine"
            val tab = (chosen ?: state.defaultTab).takeUnless { it == "mine" && !hasMine } ?: "all"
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
                rows = jobs?.map { job ->
                    val id = (job["id"] as? JsonPrimitive)?.content.orEmpty()
                    WorkRow.from(job, state.statuses[id].orEmpty())
                },
                showClient = !state.operativeMode,
                offline = state.failedSources > 0,
            )
        }
    }
}
