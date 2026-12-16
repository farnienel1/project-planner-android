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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.JobVisibilityData
import us.projectplanner.android.data.JobVisibilityPage
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.VisibilityPerson
import us.projectplanner.android.ui.components.HeaderChip
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.site.Eyebrow
import us.projectplanner.android.ui.site.asPage
import us.projectplanner.android.ui.site.jobLine
import us.projectplanner.android.ui.theme.PPColor
import javax.inject.Inject

/** A job's View page (A41, read only) over [JobVisibilityData]. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobVisibilityViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<JobVisibilityData?>(null)

    val state: StateFlow<SiteState<JobVisibilityPage>> = data
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        data.value = JobVisibilityData(shared.engine, shared.organization(session), jobId, kind, viewModelScope)
    }
}

@Composable
fun JobVisibilityScreen(session: Session, shared: SessionDataViewModel, viewModel: JobVisibilityViewModel, jobId: String, kind: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    JobVisibilityContent(state.asPage(), onBack)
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
 * Pending filter (default Active, as iOS) and each operative with a blue tick when the job is visible to them. Read
 * only: ticking is a write and comes later; the search field is left out (Swift-only filter, known issue #31).
 */
@Composable
internal fun JobVisibilityContent(state: PageState<JobVisibilityPage>, onBack: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf(VisibilityFilter.Active) }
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
                }
            }
            if (!page.allowed) return@stateItems
            val shown = page.people.filter { filter.segment == null || it.segment == filter.segment }
            if (shown.isNotEmpty()) item {
                PPCard(tag = "projectVisibilitySettings.list") {
                    shown.forEachIndexed { index, person ->
                        PersonRow(person)
                        if (index < shown.lastIndex) RowDivider(start = 16.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonRow(person: VisibilityPerson) {
    val state = stringResource(if (person.canSee) R.string.job_view_can_see else R.string.job_view_hidden)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).testTag("projectVisibilitySettings.row.${person.id}")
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
