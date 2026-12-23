package us.projectplanner.android.ui.jobactive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import us.projectplanner.android.data.JobActiveUsersData
import us.projectplanner.android.data.JobActiveUsersPage
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.rulebook.JobActiveUser
import us.projectplanner.android.rulebook.JobActiveUserDay
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.schedule.ScheduleFormat
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.site.Eyebrow
import us.projectplanner.android.ui.site.asPage
import us.projectplanner.android.ui.site.jobLine
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import javax.inject.Inject

/** A job's Active users (A41) over [JobActiveUsersData]; the list and one person's page each open their own. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobActiveUsersViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<JobActiveUsersData?>(null)

    val state: StateFlow<SiteState<JobActiveUsersPage>> = data
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        val sources = ScheduleSources(shared.engine, shared.organization(session), shared.listener, session, viewModelScope)
        data.value = JobActiveUsersData(shared.engine, sources, jobId, kind)
    }
}

@Composable
fun JobActiveUsersScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: JobActiveUsersViewModel,
    jobId: String,
    kind: String,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    JobActiveUsersContent(state.asPage(), onBack, onOpen)
}

@Composable
fun JobActiveUserScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: JobActiveUsersViewModel,
    jobId: String,
    kind: String,
    personId: String,
    onBack: () -> Unit,
) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    JobActiveUserContent(state.asPage(), personId, onBack)
}

/** iOS shows the people no one is linked to in the same list: the rulebook's people, then its `unlinked` rows. */
private fun JobActiveUsersPage.rows(): List<JobActiveUser> = users?.let { it.people + it.unlinked }.orEmpty()

/** Why the page has no list to show, or null when it has one to look at. */
@Composable
private fun JobActiveUsersPage.refusal(): String? = when {
    !found -> stringResource(R.string.job_active_not_found)
    !allowed -> stringResource(R.string.job_active_not_allowed)
    else -> null
}

/**
 * iOS `ProjectActiveOperativesView` for one state (tests): the job over how many people were booked on it, then a card
 * per person: initials in their kind's colour, name, what they are, days and hours, first and last day. [onOpen] opens
 * their days (iOS `ProjectBookedPersonHistoryView`).
 */
@Composable
internal fun JobActiveUsersContent(state: PageState<JobActiveUsersPage>, onBack: () -> Unit, onOpen: (String) -> Unit = {}) {
    val ready = (state as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.job_active_title),
        tag = "projectActiveOperatives",
        onBack = onBack,
        inlineTitle = true,
        contentSheet = true,
        header = {
            ready?.job?.let { job ->
                Spacer(Modifier.size(6.dp))
                Eyebrow(job.jobNumber)
                if (job.siteName.isNotBlank()) {
                    Text(
                        job.siteName, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White,
                        modifier = Modifier.testTag("projectActiveOperatives.siteName"),
                    )
                }
                // How many is said only once every booking is here: this phone's copy alone may miss people.
                if (ready.users != null && ready.complete) {
                    val count = ready.rows().size
                    Text(
                        pluralStringResource(R.plurals.job_active_count, count, count), style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary,
                        modifier = Modifier.padding(top = 2.dp).testTag("projectActiveOperatives.count"),
                    )
                }
            }
        },
    ) {
        stateItems(state, "projectActiveOperatives") { page ->
            if (page.users == null) {
                item { EmptyCard(page.refusal().orEmpty(), "projectActiveOperatives.unavailable") }
                return@stateItems
            }
            val rows = page.rows()
            when {
                rows.isEmpty() && !page.complete -> item { EmptyCard(stringResource(R.string.job_active_not_loaded), "projectActiveOperatives.notLoaded") }
                rows.isEmpty() -> item { NoHistory(page.job.siteName) }
                else -> items(rows, key = { it.id }) { PersonCard(it) { onOpen(it.id) } }
            }
        }
    }
}

/** iOS `ContentUnavailableView("No booking history", systemImage: "person.3", …)`. */
@Composable
private fun NoHistory(siteName: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp).testTag("projectActiveOperatives.empty"), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.Groups, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(48.dp))
        Text(
            stringResource(R.string.job_active_empty), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp),
        )
        Text(
            stringResource(R.string.job_active_empty_body, siteName), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** iOS `rowFamily(for:)`: the initials' colour per kind. Colours only. */
private fun family(kind: String): PPFamily = when (kind) {
    "staff" -> PPFamily.People
    "subcontractor" -> PPFamily.Trade
    else -> PPFamily.Plan
}

@Composable
private fun PersonCard(person: JobActiveUser, onOpen: () -> Unit) {
    PPCard(tag = "projectActiveOperatives.row.${person.id}", radius = 20.dp, onClick = onOpen) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Initials(person)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(person.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(person.subtitle, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                Text(
                    pluralStringResource(R.plurals.job_active_days_hours, person.days, person.days, person.hoursText),
                    style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 3.dp),
                )
                Text(
                    stringResource(R.string.job_active_day_range, ScheduleFormat.fullDay(person.firstDayKey), ScheduleFormat.fullDay(person.lastDayKey)),
                    style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 3.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(20.dp))
        }
    }
}

/** The rulebook's initials in a 44 circle; iOS draws them at a fixed 15, so they never grow out of it. */
@Composable
private fun Initials(person: JobActiveUser) {
    val size = with(LocalDensity.current) { 15.dp.toSp() }
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(family(person.kind).gradient).border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(person.initials, fontSize = size, lineHeight = size, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, maxLines = 1)
    }
}

/** iOS `ProjectBookedPersonHistoryView` for one state (tests): total hours, days booked, the job, then each booking, newest first. */
@Composable
internal fun JobActiveUserContent(state: PageState<JobActiveUsersPage>, personId: String, onBack: () -> Unit) {
    val person = (state as? PageState.Ready)?.value?.rows()?.firstOrNull { it.id == personId }
    PPPage(
        title = person?.name ?: stringResource(R.string.job_active_person_title),
        tag = "projectActiveOperative",
        onBack = onBack,
        plainBar = true,
        inlineTitle = true,
    ) {
        stateItems(state, "projectActiveOperative") { page ->
            if (page.users == null) {
                item { EmptyCard(page.refusal().orEmpty(), "projectActiveOperative.unavailable") }
                return@stateItems
            }
            if (person == null) {
                item { EmptyCard(stringResource(if (page.complete) R.string.job_active_no_bookings else R.string.job_active_not_loaded), "projectActiveOperative.empty") }
                return@stateItems
            }
            item {
                PPCard(modifier = Modifier.padding(top = 12.dp), tag = "projectActiveOperative.summary") {
                    InfoRow(stringResource(R.string.job_active_total_hours), stringResource(R.string.job_active_hours, person.hoursText), "projectActiveOperative.hours")
                    RowDivider(start = 14.dp)
                    InfoRow(stringResource(R.string.job_active_days_booked), person.days.toString(), "projectActiveOperative.days")
                    RowDivider(start = 14.dp)
                    InfoRow(stringResource(R.string.job_active_job), jobLine(page.job.jobNumber, page.job.siteName), "projectActiveOperative.job")
                }
            }
            item { SectionTitle(stringResource(R.string.job_active_day_by_day), rounded = false) }
            items(person.dayRows, key = { it.bookingId }) { DayCard(it) }
        }
    }
}

@Composable
private fun DayCard(day: JobActiveUserDay) {
    PPCard(tag = "projectActiveOperative.day.${day.bookingId}", radius = 14.dp) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(ScheduleFormat.completeDay(day.dayKey), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(day.timeText, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp))
            Text(
                stringResource(R.string.job_active_hours, day.hoursText), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.BlueText,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
