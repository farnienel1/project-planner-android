package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteMapData
import us.projectplanner.android.data.SiteMapJobView
import us.projectplanner.android.data.SiteMapPage
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.StatusPill
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.PPColor
import java.time.Instant
import javax.inject.Inject

/**
 * The site map's jobs for a day ([SiteMapData]), starting on the organisation's today (`dayKeyInOrganizationZone`),
 * moved a day at a time by `addCalendarDayKeys`. The day's bookings are asked for through the shared data (`need`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SiteMapViewModel @Inject constructor() : ViewModel(), StartsAgain {
    private val data = MutableStateFlow<SiteMapData?>(null)
    private val day = MutableStateFlow<String?>(null)
    private val noDay = MutableStateFlow(false)
    private var shared: SessionDataViewModel? = null
    private val days = Mutex()

    val state: StateFlow<SiteState<SiteMapPage>> = combine(data, noDay) { d, failed -> d to failed }
        .flatMapLatest { (d, failed) -> if (failed) flowOf(SiteState.RulesUnavailable) else d?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    /** This visit has been taken to today. */
    private var placed = false

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value == null) {
            this.shared = shared
            data.value = SiteMapData(shared.engine, shared.organization(session), session, day, viewModelScope)
        }
        if (placed) return
        placed = true
        viewModelScope.launch {
            days.withLock {
                val today = shared.engine.dayKeyInOrganizationZone(Instant.now().toString(), session.timeZone)
                noDay.value = today == null
                today?.let(::show)
            }
        }
    }

    /** iOS `OrgSitesMapView`: `selectedDate` is the view's own; each visit opens on today. */
    override fun startAgain() {
        placed = false
    }

    /** The day before (−1) or after (+1) the one shown. */
    fun shift(by: Int) {
        val engine = shared?.engine ?: return
        viewModelScope.launch {
            days.withLock {
                val current = day.value ?: return@withLock
                show(engine.addCalendarDayKeys(current, by) ?: return@withLock)
            }
        }
    }

    private fun show(key: String) {
        day.value = key
        shared?.need("siteMap", listOf(key))
    }
}

@Composable
fun SiteMapScreen(viewModel: SiteMapViewModel, session: Session, shared: SessionDataViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    SiteMapContent(state.asPage(), onBack, onShift = viewModel::shift)
}

/** iOS system `.blue` / `.red` (light or dark with the app). */
private val ProjectBlue: Color get() = PPSystem.Blue
private val SmallWorksRed: Color get() = PPSystem.Red

/** The page for one state (tests drive this): the day, its jobs as the iPhone's info cards, and a note that the map comes later. */
@Composable
internal fun SiteMapContent(state: PageState<SiteMapPage>, onBack: () -> Unit, onShift: (Int) -> Unit) {
    val page = (state as? PageState.Ready)?.value
    PPPage(
        plainBar = true,
        title = stringResource(R.string.site_map_title),
        tag = "siteMap",
        onBack = onBack,
        subtitle = page?.dayText,
        header = {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Legend(ProjectBlue, stringResource(R.string.site_map_project))
                Legend(SmallWorksRed, stringResource(R.string.site_map_small_works))
            }
            if (page != null) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    TextButton(onClick = { onShift(-1) }, modifier = Modifier.testTag("siteMap.previous")) { Text(stringResource(R.string.site_map_previous), color = Color.White) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { onShift(1) }, modifier = Modifier.testTag("siteMap.next")) { Text(stringResource(R.string.site_map_next), color = Color.White) }
                }
            }
        },
    ) {
        item {
            Text(stringResource(R.string.site_map_list_note), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).testTag("siteMap.note"))
        }
        stateItems(state, "siteMap") { ready ->
            if (ready.jobs.isEmpty()) item { EmptyCard(stringResource(R.string.site_map_empty), "siteMap.empty") }
            else itemsIndexed(ready.jobs, key = { index, job -> "$index-${job.id}" }) { _, job -> JobCard(job) }
        }
    }
}

@Composable
private fun Legend(colour: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(5.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = PPColor.OnNavySecondary)
    }
}

@Composable
private fun JobCard(job: SiteMapJobView) {
    val smallWorks = job.kind == "smallWorks"
    val na = stringResource(R.string.site_map_na)
    PPCard(tag = "siteMap.job.${job.id}") {
        Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (smallWorks) SmallWorksRed else ProjectBlue))
            Spacer(Modifier.width(8.dp))
            // iOS `infoCard`: `.headline` rounded bold (OrgSitesMapView.swift:112–114).
            Text(job.siteName.ifEmpty { job.jobNumber }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, modifier = Modifier.weight(1f))
            val (label, colour, tint) = when (job.status) {
                "active" -> Triple(stringResource(R.string.site_map_status_active), PPInk.Green, PPInk.GreenTint)
                "upcoming" -> Triple(stringResource(R.string.site_map_status_upcoming), PPInk.Blue, PPInk.BlueTint)
                "completed" -> Triple(stringResource(R.string.site_map_status_completed), PPInk.Slate, PPInk.SlateTint)
                else -> Triple(stringResource(R.string.site_map_status_inactive), PPInk.Slate, PPInk.SlateTint)
            }
            StatusPill(label, colour, tint, Modifier.testTag("siteMap.job.${job.id}.status"))
        }
        Text(
            stringResource(if (smallWorks) R.string.site_map_small_works else R.string.site_map_project),
            style = MaterialTheme.typography.labelMedium,
            color = PPInk.textFor(if (smallWorks) SmallWorksRed else ProjectBlue),
            modifier = Modifier.padding(start = 32.dp, top = 2.dp),
        )
        InfoRow(stringResource(R.string.site_map_job_number), job.jobNumber.ifEmpty { na })
        RowDivider(14.dp)
        InfoRow(stringResource(R.string.site_map_job_name), job.siteName.ifEmpty { na })
        RowDivider(14.dp)
        InfoRow(stringResource(R.string.site_map_client), job.client.ifEmpty { na })
        RowDivider(14.dp)
        InfoRow(stringResource(R.string.site_map_manager), job.manager.ifEmpty { na })
        RowDivider(14.dp)
        InfoRow(stringResource(R.string.site_map_address), job.address.ifEmpty { na })
        RowDivider(14.dp)
        InfoRow(stringResource(R.string.site_map_on_site), job.peopleOnSite.toString(), tag = "siteMap.job.${job.id}.onSite")
    }
}
