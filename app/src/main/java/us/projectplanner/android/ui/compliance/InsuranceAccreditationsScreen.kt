package us.projectplanner.android.ui.compliance

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.data.FileLinkUnreachable
import us.projectplanner.android.R
import us.projectplanner.android.data.ComplianceData
import us.projectplanner.android.data.ComplianceEntryView
import us.projectplanner.android.data.CompliancePage
import us.projectplanner.android.data.ComplianceSectionView
import us.projectplanner.android.data.FileLinks
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.site.asPage
import us.projectplanner.android.ui.site.openSafeLink
import us.projectplanner.android.ui.theme.PPColor
import javax.inject.Inject

/** Why a document could not be opened: no safe link (or no app), no connection (or no answer in time), or no rulebook answer. */
enum class OpenProblem { CannotOpen, NoConnection, RulesUnavailable }

/**
 * Insurance & accreditations (A47), read only, over [ComplianceData]. "View" asks Storage for the file's link (iOS
 * `orgComplianceDownloadURL`) and opens it only when the rulebook's `safeExternalUrl` accepts it; otherwise "This file
 * cannot be opened." Offline, or with no answer in 15 s, it says "Couldn't get the file — check your connection".
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class InsuranceAccreditationsViewModel @Inject constructor(private val files: FileLinks) : ViewModel() {
    private val data = MutableStateFlow<ComplianceData?>(null)
    private var engine: RulebookEngine? = null
    private val _link = MutableStateFlow<String?>(null)
    private val _problem = MutableStateFlow<OpenProblem?>(null)

    /** A link `safeExternalUrl` accepted, waiting to be opened once. */
    val link: StateFlow<String?> = _link.asStateFlow()

    /** The last "View" problem, shown under the stats as iOS shows its message. */
    val problem: StateFlow<OpenProblem?> = _problem.asStateFlow()

    val state: StateFlow<SiteState<CompliancePage>> = data
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        engine = shared.engine
        data.value = ComplianceData(shared.engine, shared.listener, session, viewModelScope)
    }

    private var viewing: Job? = null

    /** Taps while a link is being fetched are ignored. */
    fun view(entry: ComplianceEntryView) {
        val engine = engine ?: return
        if (viewing?.isActive == true) return
        viewing = viewModelScope.launch {
            val url = try {
                withTimeoutOrNull(LINK_TIMEOUT_MS) { files.downloadUrl(entry.path) } ?: run {
                    _problem.value = OpenProblem.NoConnection
                    return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FileLinkUnreachable) {
                _problem.value = OpenProblem.NoConnection
                return@launch
            } catch (e: Exception) {
                null // Missing, or no access: "This file cannot be opened."
            }
            val accepted = if (url == null) {
                null
            } else {
                val safe = engine.safeExternalUrl(url)
                if (safe == null) {
                    _problem.value = OpenProblem.RulesUnavailable
                    return@launch
                }
                safe.value
            }
            if (accepted == null) {
                _problem.value = OpenProblem.CannotOpen
            } else {
                _problem.value = null
                _link.value = accepted
            }
        }
    }

    private companion object {
        const val LINK_TIMEOUT_MS = 15_000L
    }

    /** The link was handed to the phone; [opened] false when no app could open it. */
    fun linkHandled(opened: Boolean) {
        _link.value = null
        if (!opened) _problem.value = OpenProblem.CannotOpen
    }
}

@Composable
fun InsuranceAccreditationsScreen(session: Session, shared: SessionDataViewModel, viewModel: InsuranceAccreditationsViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val link by viewModel.link.collectAsStateWithLifecycle()
    val problem by viewModel.problem.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(link) {
        link?.let { viewModel.linkHandled(openSafeLink(context, it)) }
    }
    InsuranceAccreditationsContent(
        state.asPage(),
        message = when (problem) {
            OpenProblem.CannotOpen -> stringResource(R.string.compliance_cannot_open)
            OpenProblem.NoConnection -> stringResource(R.string.compliance_no_connection)
            OpenProblem.RulesUnavailable -> stringResource(R.string.engine_failed)
            null -> null
        },
        onBack = onBack,
        onView = viewModel::view,
    )
}

/**
 * iOS `InsuranceAccreditationsView` for one state (tests): subtitle, the three stat chips, one block per section with
 * its rows (title, issuer · reference · cover, the status in its tone) and a View button. Left out (writes and server
 * calls, known issue #33): the tick boxes, Download zip, Create share link, Upload, Edit details, Replace file, Remove
 * and the active share links.
 */
@Composable
internal fun InsuranceAccreditationsContent(
    state: PageState<CompliancePage>,
    message: String?,
    onBack: () -> Unit,
    onView: (ComplianceEntryView) -> Unit,
) {
    val ready = (state as? PageState.Ready)?.value
    PPPage(
        title = ready?.title ?: stringResource(R.string.compliance_title),
        tag = "orgCompliance",
        onBack = onBack,
        subtitle = ready?.takeIf { it.allowed }?.subtitle,
    ) {
        stateItems(state, "orgCompliance") { page ->
            if (!page.allowed) {
                item {
                    Text(page.noAccess, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(20.dp).testTag("orgCompliance.noAccess"))
                }
                return@stateItems
            }
            item { Stats(page) }
            message?.let { text ->
                item {
                    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.Red, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("orgCompliance.message"))
                }
            }
            page.sections.forEach { section ->
                item(key = "section.${section.key}") { SectionHeader(section) }
                item(key = "card.${section.key}") { SectionCard(section, page.viewLabel, onView) }
            }
        }
    }
}

@Composable
private fun Stats(page: CompliancePage) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp).testTag("orgCompliance.stats"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatChip(page.counts.total.toString(), stringResource(R.string.compliance_stat_documents), PPInk.Green, "orgCompliance.stat.documents", Modifier.weight(1f))
        StatChip(page.counts.expiringSoon.toString(), stringResource(R.string.compliance_stat_expiring), PPColor.WarningAmber, "orgCompliance.stat.expiringSoon", Modifier.weight(1f))
        StatChip(page.counts.expired.toString(), stringResource(R.string.compliance_stat_expired), PPInk.Red, "orgCompliance.stat.expired", Modifier.weight(1f))
    }
}

@Composable
private fun StatChip(value: String, label: String, colour: Color, tag: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(PPInk.Card).padding(10.dp).testTag(tag)) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colour)
        Text(label, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3)
    }
}

@Composable
private fun SectionHeader(section: ComplianceSectionView) {
    Column(Modifier.testTag("orgCompliance.section.${section.key}")) {
        GroupTitle("${section.title} · ${section.entries.size}")
        Text(section.helper, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3, modifier = Modifier.padding(start = 28.dp, end = 16.dp, bottom = 6.dp))
    }
}

@Composable
private fun SectionCard(section: ComplianceSectionView, viewLabel: String, onView: (ComplianceEntryView) -> Unit) {
    PPCard(tag = "orgCompliance.card.${section.key}") {
        if (section.entries.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(14.dp).testTag("orgCompliance.empty.${section.key}")) {
                Text(section.emptyTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(section.emptyBody, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3)
            }
        } else {
            section.entries.forEachIndexed { index, entry ->
                EntryRow(entry, viewLabel, onView)
                if (index < section.entries.lastIndex) RowDivider(start = 50.dp)
            }
        }
    }
}

/** The rulebook's tone names as the iPhone colours them (red, amber = orange, green, else secondary). */
private fun toneColour(tone: String): Color = when (tone) {
    "red" -> PPInk.Red
    "amber" -> PPColor.WarningAmber
    "green" -> PPInk.Green
    else -> PPInk.Ink3
}

@Composable
private fun EntryRow(entry: ComplianceEntryView, viewLabel: String, onView: (ComplianceEntryView) -> Unit) {
    // iOS joins the stored issuer, reference and the rulebook's cover text with " · " (display only).
    val detail = listOfNotNull(entry.issuer, entry.reference, entry.cover).filter { it.isNotEmpty() }.joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 14.dp, vertical = 8.dp).testTag("orgCompliance.row.${entry.section}.${entry.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (entry.isPdf) Icons.Rounded.Description else Icons.Rounded.Image,
            contentDescription = null,
            tint = PPColor.BrandLight,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(entry.statusLabel, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = toneColour(entry.tone))
        }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { onView(entry) }, modifier = Modifier.testTag("orgCompliance.view.${entry.section}.${entry.id}")) {
            Text(viewLabel, fontWeight = FontWeight.SemiBold, color = PPColor.BrandLight)
        }
    }
}
