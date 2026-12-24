package us.projectplanner.android.ui.jobview

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.JobEditor
import us.projectplanner.android.data.JobSaveOutcome
import us.projectplanner.android.data.JobVisibilityData
import us.projectplanner.android.data.JobVisibilityPage
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.VisibilityPerson
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.HeaderChip
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.site.Eyebrow
import us.projectplanner.android.ui.site.asPage
import us.projectplanner.android.ui.site.jobLine
import us.projectplanner.android.ui.theme.PPColor
import javax.inject.Inject

/** Why a tick was not saved, worded by the screen. */
sealed interface VisibilityError {
    /** The rulebook's words (`OFFLINE_ONLINE_ONLY_MESSAGE`, a refusal). */
    data class Message(val text: String) : VisibilityError
    data object RulesUnavailable : VisibilityError
    data class Failed(val message: String?) : VisibilityError
}

/**
 * A job's View page (A41) over [JobVisibilityData]; a tick is saved by [JobEditor.setOperativeSees] (iOS
 * `ProjectVisibilitySettingsView.toggleVisibility` through `ProjectStore.updateProject`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobVisibilityViewModel @Inject constructor(private val editor: JobEditor) : ViewModel() {
    private val data = MutableStateFlow<JobVisibilityData?>(null)
    private var session: Session? = null
    private var kind: String? = null

    val state: StateFlow<SiteState<JobVisibilityPage>> = data
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    private val _pending = MutableStateFlow<Set<String>>(emptySet())

    /** The operatives whose tick is being saved: their rows wait. */
    val pending: StateFlow<Set<String>> = _pending.asStateFlow()

    private val _error = MutableStateFlow<VisibilityError?>(null)
    val error: StateFlow<VisibilityError?> = _error.asStateFlow()

    /** `OFFLINE_ONLINE_ONLY_MESSAGE` while offline (`works.edit` is online only, P225); null online. */
    val offlineMessage: StateFlow<String?> = editor.online
        .mapLatest { (editor.gate(creating = false) as? ActionGate.Disabled)?.message }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        this.session = session
        this.kind = kind
        data.value = JobVisibilityData(shared.engine, shared.organization(session), jobId, kind, viewModelScope)
    }

    /** A tap on [person]'s row: shows the job to them when it is hidden, else hides it (one save at a time: each save starts from the loaded hide list, so a second tap waits for the first). */
    fun toggle(person: VisibilityPerson) {
        val who = session ?: return
        val collection = kind ?: return
        val row = (state.value as? SiteState.Ready)?.value?.row ?: return
        if (_pending.value.isNotEmpty()) return
        _pending.update { it + person.id }
        _error.value = null
        viewModelScope.launch {
            val outcome = try {
                editor.setOperativeSees(who, row, collection, person.ids, sees = !person.canSee)
            } finally {
                _pending.update { it - person.id }
            }
            when (outcome) {
                // iOS plays `Feedback.saved(true)` once `updateProject` returns.
                JobSaveOutcome.Saved, is JobSaveOutcome.PendingSync -> Feedback.saved(true)
                JobSaveOutcome.NothingChanged, is JobSaveOutcome.Incomplete -> Unit
                is JobSaveOutcome.Offline -> _error.value = VisibilityError.Message(outcome.message)
                JobSaveOutcome.RulesUnavailable -> _error.value = VisibilityError.RulesUnavailable
                is JobSaveOutcome.Refused -> {
                    _error.value = VisibilityError.Message(outcome.message)
                    Feedback.saved(false)
                }
                is JobSaveOutcome.Failed -> {
                    _error.value = VisibilityError.Failed(outcome.message)
                    Feedback.saved(false)
                }
            }
        }
    }
}

@Composable
fun JobVisibilityScreen(session: Session, shared: SessionDataViewModel, viewModel: JobVisibilityViewModel, jobId: String, kind: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val offlineMessage by viewModel.offlineMessage.collectAsStateWithLifecycle()
    JobVisibilityContent(state.asPage(), onBack, pending = pending, offlineMessage = offlineMessage, error = error, onToggle = viewModel::toggle)
}

/** The filter menu's choices (iOS `VisibilityFilterMode`); each but All keeps one `userRosterSegment` answer. */
internal enum class VisibilityFilter(val segment: String?, val label: Int) {
    All(null, R.string.job_view_filter_all),
    Active("active", R.string.job_view_filter_active),
    Inactive("inactive", R.string.job_view_filter_inactive),
    Pending("pending", R.string.job_view_filter_pending),
}

/**
 * iOS `ProjectVisibilitySettingsView` for one state (tests): the heading and explanation, the All / Active / Inactive /
 * Pending filter (default Active, as iOS) and each operative with a blue tick when the job is visible to them. Tapping
 * anywhere on a row ([onToggle]) hides or shows the job for them (iOS 1.39.0: the whole row toggles); every row waits
 * while a save is in flight ([pending]) and while offline ([offlineMessage], shown under the explanation) wait. Search
 * shows and hides the "Search user" field, which narrows the rows shown ([matching]).
 */
@Composable
internal fun JobVisibilityContent(
    state: PageState<JobVisibilityPage>,
    onBack: () -> Unit,
    pending: Set<String> = emptySet(),
    offlineMessage: String? = null,
    error: VisibilityError? = null,
    onToggle: (VisibilityPerson) -> Unit = {},
) {
    var filter by rememberSaveable { mutableStateOf(VisibilityFilter.Active) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    val ready = (state as? PageState.Ready)?.value
    PPPage(
        systemBar = true,
        title = stringResource(R.string.job_view_title),
        tag = "projectVisibilitySettings",
        onBack = onBack,
        header = {
            ready?.job?.let { Eyebrow(jobLine(it.jobNumber, it.siteName)) }
            if (ready?.allowed == true && ready.found) {
                Row(
                    Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState()).testTag("projectVisibilitySettings.filter"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VisibilityFilter.entries.forEach { f ->
                        HeaderChip(stringResource(f.label), selected = f == filter, tag = "projectVisibilitySettings.filter.${f.name.lowercase()}") { filter = f }
                    }
                }
            }
        },
    ) {
        stateItems(state, "projectVisibilitySettings") { page ->
            if (!page.found) {
                item { EmptyCard(stringResource(R.string.job_view_not_found), "projectVisibilitySettings.notFound") }
                return@stateItems
            }
            item {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Text(stringResource(R.string.job_view_heading), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                    Text(stringResource(R.string.job_view_explanation), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp))
                    if (page.allowed && offlineMessage != null) {
                        Text(offlineMessage, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(top = 8.dp).testTag("projectVisibilitySettings.offline"))
                    }
                    if (page.allowed && error != null) {
                        val text = when (error) {
                            is VisibilityError.Message -> error.text
                            VisibilityError.RulesUnavailable -> stringResource(R.string.engine_failed)
                            is VisibilityError.Failed -> stringResource(R.string.job_view_save_failed, error.message.orEmpty())
                        }
                        Text(text, style = MaterialTheme.typography.bodyMedium, color = PPInk.RedText, modifier = Modifier.padding(top = 8.dp).testTag("projectVisibilitySettings.error"))
                    }
                }
            }
            if (!page.allowed) return@stateItems
            item {
                OutlinedButton(
                    // iOS: closing the field clears it, so a hidden search never hides anyone.
                    onClick = { searching = !searching; if (!searching) search = "" },
                    modifier = Modifier.padding(horizontal = 20.dp).testTag("projectVisibilitySettings.button"),
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.job_view_search))
                }
            }
            if (searching) item {
                SearchField(search, stringResource(R.string.job_view_search_user), "projectVisibilitySettings.searchUser") { search = it }
            }
            val shown = page.people.filter { filter.segment == null || it.segment == filter.segment }.matching(search)
            if (shown.isNotEmpty()) item {
                PPCard(tag = "projectVisibilitySettings.list") {
                    shown.forEachIndexed { index, person ->
                        PersonRow(person, enabled = offlineMessage == null && pending.isEmpty()) { onToggle(person) }
                        if (index < shown.lastIndex) RowDivider(start = 16.dp)
                    }
                }
            }
        }
    }
}

/**
 * The rows whose name or email holds [search], whatever its case; every row while it is blank (iOS `filteredUsers`). A
 * display filter of the rows shown, not a rule: who is listed and who can see the job are the rulebook's.
 */
internal fun List<VisibilityPerson>.matching(search: String): List<VisibilityPerson> =
    if (search.isBlank()) this else filter { it.name.contains(search, ignoreCase = true) || it.email.contains(search, ignoreCase = true) }

@Composable
private fun PersonRow(person: VisibilityPerson, enabled: Boolean, onToggle: () -> Unit) {
    val state = stringResource(if (person.canSee) R.string.job_view_can_see else R.string.job_view_hidden)
    Row(
        Modifier.fillMaxWidth().testTag("projectVisibilitySettings.row.${person.id}")
            .toggleable(value = person.canSee, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics { contentDescription = "${person.name}, $state" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(person.name, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(person.email, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            if (person.canSee) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (person.canSee) PPColor.Brand else PPInk.Ink3,
            modifier = Modifier.size(24.dp).testTag(if (person.canSee) "projectVisibilitySettings.visible.${person.id}" else "projectVisibilitySettings.hidden.${person.id}"),
        )
    }
}
