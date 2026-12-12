package us.projectplanner.android.ui.deadlines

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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.DeadlineRow
import us.projectplanner.android.data.DeadlinesData
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** One deadline card, copied from `parseDeadlineItem` and `deadlineDisplay`. Display only. */
data class DeadlineCardUi(
    val id: String,
    val title: String,
    /** `deadlineDisplay`: `statusLabel`, `tone`, `group`, `dueText`, `pill`, `progressPercent`, `paceText`. */
    val statusLabel: String,
    val tone: String,
    val group: String,
    val dueText: String,
    val pill: String,
    val progressPercent: Int,
    val paceText: String?,
    /** `deadlineDayText(due, withYear)`. */
    val dueDay: String,
    val startDay: String,
    /** `deadlineMovedNote`: "Moved 1 day from 27 Nov"; empty when it never moved (iOS `DLDeadline.movedNote`). */
    val movedNote: String,
    val critical: Boolean,
    val location: String?,
    val trade: String?,
    val responsible: List<String>,
    val company: String?,
    val reminderDays: Int?,
    val scope: String?,
    /**
     * The attached file (iOS `attachmentCard`), from `parseDeadlineDocument`: [fileRef] is the stored `fileURL` as written
     * (for "Report a problem with this file"), [fileLink] what the viewer may open (`openableStoredFileRefs`; null: no
     * link), [fileName] the stored name. [hasFile] is true when either the link or the name is set, as iOS shows the row.
     */
    val fileRef: String? = null,
    val fileLink: String? = null,
    val fileName: String? = null,
    /** The linked site audit's id and stored title (`siteAuditId`, `siteAuditTitle`). */
    val siteAuditId: String? = null,
    val siteAuditTitle: String? = null,
) {
    val hasFile: Boolean get() = fileRef != null || fileName != null
    val hasAttachment: Boolean get() = hasFile || siteAuditId != null

    companion object {
        private fun JsonObject.int(name: String) = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()
        private fun JsonObject.strings(name: String) = (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

        fun from(row: DeadlineRow): DeadlineCardUi {
            val item = row.item
            val view = row.display
            val floors = item.strings("locations").ifEmpty { listOfNotNull(item.text("location")) }
            return DeadlineCardUi(
                id = item.text("id").orEmpty(),
                title = item.text("title").orEmpty(),
                statusLabel = view.text("statusLabel").orEmpty(),
                tone = view.text("tone").orEmpty(),
                group = view.text("group").orEmpty(),
                dueText = view.text("dueText").orEmpty(),
                pill = view.text("pill").orEmpty(),
                progressPercent = view.int("progressPercent") ?: 0,
                paceText = view.text("paceText"),
                dueDay = row.dueDay,
                startDay = row.startDay,
                movedNote = row.movedNote,
                critical = (item["isCritical"] as? JsonPrimitive)?.booleanOrNull == true,
                location = floors.joinToString(", ").ifBlank { null },
                trade = item.text("trade")?.takeIf { it.isNotBlank() },
                responsible = item.strings("assignees"),
                company = item.text("company")?.takeIf { it.isNotBlank() },
                reminderDays = item.int("reminderDaysBefore"),
                scope = item.text("detail")?.takeIf { it.isNotBlank() },
                fileRef = item.text("fileURL")?.takeIf { it.isNotEmpty() },
                fileLink = row.fileLink,
                fileName = item.text("fileName")?.takeIf { it.isNotEmpty() },
                siteAuditId = item.text("siteAuditId")?.takeIf { it.isNotEmpty() },
                siteAuditTitle = item.text("siteAuditTitle")?.takeIf { it.isNotEmpty() },
            )
        }
    }
}

/** A job's Deadlines (iOS `DLDeadlinesScreen`), read only. */
sealed interface DeadlinesUi {
    data object Loading : DeadlinesUi
    data object RulesUnavailable : DeadlinesUi
    data object NotFound : DeadlinesUi
    data object NotForOperativesYet : DeadlinesUi
    data class Ready(
        val smallWorks: Boolean,
        /** "name · ref" under the title. */
        val subtitle: String,
        val summary: String,
        /** `DEADLINE_TABS` with `deadlineTabCounts`. */
        val tabs: List<Triple<String, String, Int>>,
        val tab: String,
        /** The tab's deadlines under their `DEADLINE_GROUPS` heading, in the groups' order. */
        val groups: List<Pair<String, List<DeadlineCardUi>>>,
        val all: List<DeadlineCardUi>,
        val offline: Boolean,
    ) : DeadlinesUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DeadlinesViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<DeadlinesData?>(null)
    /** Null: the first of `DEADLINE_TABS` (All). */
    private val tab = MutableStateFlow<String?>(null)

    val ui: StateFlow<DeadlinesUi> = data
        .flatMapLatest { it?.state ?: flowOf(DeadlinesState.Loading) }
        .let { state -> combine(state, tab) { s, t -> present(s, t) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DeadlinesUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        data.value = DeadlinesData(shared.engine, shared.organization(session), shared.listener, session, jobId, kind, viewModelScope)
    }

    fun choose(next: String) {
        tab.value = next
    }

    companion object {
        internal fun present(state: DeadlinesState, chosen: String?): DeadlinesUi = when (state) {
            DeadlinesState.Loading -> DeadlinesUi.Loading
            DeadlinesState.RulesUnavailable -> DeadlinesUi.RulesUnavailable
            DeadlinesState.NotFound -> DeadlinesUi.NotFound
            DeadlinesState.NotForOperativesYet -> DeadlinesUi.NotForOperativesYet
            is DeadlinesState.Ready -> {
                val tab = chosen?.takeIf { key -> state.tabs.any { it.first == key } } ?: state.tabs.firstOrNull()?.first.orEmpty()
                val cards = state.rows.map { DeadlineCardUi.from(it) }
                // The tab's members are `deadlineDisplay.tabs`; nothing is decided here.
                val inTab = state.rows.zip(cards).filter { (row, _) ->
                    (row.display["tabs"] as? JsonArray)?.any { (it as? JsonPrimitive)?.content == tab } == true
                }.map { it.second }
                DeadlinesUi.Ready(
                    smallWorks = state.job.text("collection") == "smallWorks",
                    subtitle = listOfNotNull(state.job.text("siteName"), state.job.text("jobNumber")).filter(String::isNotBlank).joinToString(" · "),
                    summary = state.summary,
                    tabs = state.tabs.map { (key, label) -> Triple(key, label, state.counts[key] ?: 0) },
                    tab = tab,
                    groups = state.groups.mapNotNull { (key, label) -> inTab.filter { it.group == key }.takeIf { it.isNotEmpty() }?.let { label to it } },
                    all = cards,
                    offline = state.failedSources > 0,
                )
            }
        }
    }
}
