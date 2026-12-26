package us.projectplanner.android.ui.site

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material.icons.rounded.Warning
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import android.content.Context
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.PersonalAuditItemView
import us.projectplanner.android.data.PersonalAuditView
import us.projectplanner.android.data.PersonalAuditsPage
import us.projectplanner.android.data.PersonalSiteAuditData
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteAuditBrowse
import us.projectplanner.android.data.SiteAuditData
import us.projectplanner.android.data.SiteAuditDraft
import us.projectplanner.android.data.SiteAuditItemView
import us.projectplanner.android.data.SiteAuditJobsData
import us.projectplanner.android.data.SiteAuditSendState
import us.projectplanner.android.data.SiteAuditSender
import us.projectplanner.android.data.SiteAuditView
import us.projectplanner.android.data.SiteAuditsPage
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.keptWhileReadAgain
import us.projectplanner.android.data.organizationLogoUrl
import us.projectplanner.android.data.siteAuditJob
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canOpenSiteAudit
import us.projectplanner.android.rulebook.personalSiteAuditSectionLabel
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GradientIconTile
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.IosRowChevron
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.NavyPill
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.OvertimeTile
import us.projectplanner.android.ui.components.OverviewTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.figure
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.filereport.FileReportDialog
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportTarget
import us.projectplanner.android.ui.filereport.rememberFileReports
import us.projectplanner.android.ui.filereport.reportableClickable
import us.projectplanner.android.ui.materials.MaterialsFormat
import us.projectplanner.android.ui.materials.SentAgo
import us.projectplanner.android.ui.materials.sentText
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.pay.claims.AuditCopyPdf
import us.projectplanner.android.ui.pay.claims.personalAuditPdfFile
import us.projectplanner.android.ui.pay.claims.PdfPages
import us.projectplanner.android.ui.pay.claims.fetchAuditPhoto
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.ViewerStyle
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest
import us.projectplanner.android.ui.viewer.shareViewerFile
import java.io.File
import javax.inject.Inject

/**
 * A job's submitted site audits, live ([SiteAuditData]), and the report PDF of the one open ([SiteAuditReportController]).
 * One per page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobSiteAuditsViewModel @Inject constructor(
    private val fetcher: StoredFileFetcher,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val data = MutableStateFlow<SiteAuditData?>(null)
    private val _report = MutableStateFlow<SiteAuditReportController?>(null)

    private val adding = MutableStateFlow<Flow<Boolean>?>(null)

    /** The pictures on a saved audit's page (iOS `AsyncImage`), fetched and let go as a personal audit's are. */
    private val loader = PersonalAuditPhotos(
        viewModelScope,
        fetch = { fetcher.fetchAuditPhoto(it) },
        decode = { file -> withContext(Dispatchers.IO) { PdfPages.decode(file, PersonalAuditPhotos.PHOTO_EDGE_PX)?.asImageBitmap() } },
    )
    internal val photos: StateFlow<Map<String, AuditPhoto<ImageBitmap>>> = loader.photos
    internal fun showPhoto(link: String) = loader.show(link)
    internal fun releasePhoto(link: String) = loader.release(link)

    /** This person may add an audit on this job: it is one of the jobs [SiteAuditJobsData.create] gives them. */
    val canAdd: StateFlow<Boolean> = adding
        .flatMapLatest { it ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** The report PDF's controller, once [open] has run. */
    val report: StateFlow<SiteAuditReportController?> = _report

    /** The report button's state ([SiteAuditReportController.ui]). */
    val reportUi: StateFlow<SiteAuditReportUi> = _report
        .flatMapLatest { it?.ui ?: flowOf(SiteAuditReportUi()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteAuditReportUi())

    val state: StateFlow<SiteState<SiteAuditsPage>> = data
        .flatMapLatest { it?.page?.keptWhileReadAgain() ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        data.value = SiteAuditData(shared.engine, shared.organization(session), shared.listener, session, jobId, kind, viewModelScope)
        adding.value = SiteAuditJobsData(shared.engine, shared.organization(session), shared.listener, session, kind, viewModelScope).create
            .mapLatest { choice -> choice is SiteState.Ready && shared.engine.siteAuditJob(choice.value, jobId) != null }
        _report.value = SiteAuditReportController(
            engine = shared.engine,
            scope = viewModelScope,
            pictures = SiteAuditReportImages(shared.engine, fetcher),
            writer = SiteAuditPdfFiles { File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER) },
            timeZone = session.timeZone,
            organizationName = session.organizationName,
            logoUrl = { organizationLogoUrl(shared.engine, shared.listener, session.organizationId, SiteAuditReportController.LOGO_TIMEOUT_MS) },
        )
    }
}

/**
 * The person's own site audits, live ([PersonalSiteAuditData]), Share PDF of the one open
 * ([PersonalAuditShareController], the frozen copy `AuditCopyPdf` draws into the viewer folder) and its photos
 * ([PersonalAuditPhotos], fetched as the PDF fetches them). One per page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PersonalSiteAuditsViewModel @Inject constructor(
    private val fetcher: StoredFileFetcher,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val data = MutableStateFlow<PersonalSiteAuditData?>(null)
    private val _share = MutableStateFlow<PersonalAuditShareController?>(null)
    private val _photos = MutableStateFlow<PersonalAuditPhotos<ImageBitmap>?>(null)

    /** The page's photos' loader, once [open] has run. */
    val photoLoader: StateFlow<PersonalAuditPhotos<ImageBitmap>?> = _photos

    /** Each photo's state by reference ([PersonalAuditPhotos.photos]). */
    val photos: StateFlow<Map<String, AuditPhoto<ImageBitmap>>> = _photos
        .flatMapLatest { it?.photos ?: flowOf(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val state: StateFlow<SiteState<PersonalAuditsPage>> = data
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    /** Share PDF's controller, once [open] has run. */
    val share: StateFlow<PersonalAuditShareController?> = _share

    /** Share PDF's state ([PersonalAuditShareController.ui]). */
    val shareUi: StateFlow<PersonalAuditShareUi> = _share
        .flatMapLatest { it?.ui ?: flowOf(PersonalAuditShareUi()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PersonalAuditShareUi())

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = PersonalSiteAuditData(shared.engine, shared.listener, session, viewModelScope)
        val copies = AuditCopyPdf(
            shared.engine, fetcher, session.timeZone,
            folder = { File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER) }, copyFile = ::personalAuditPdfFile,
        )
        _share.value = PersonalAuditShareController(viewModelScope, copies::makeChecked)
        // The photos on the page: the PDF's own fetch (`fetchAuditPhoto`) and decoder (`PdfPages.decode`), drawn small.
        _photos.value = PersonalAuditPhotos(
            viewModelScope,
            fetch = { fetcher.fetchAuditPhoto(it) },
            decode = { file -> withContext(Dispatchers.IO) { PdfPages.decode(file, PersonalAuditPhotos.PHOTO_EDGE_PX)?.asImageBitmap() } },
        )
    }
}

/**
 * The Site audit hub's Projects / Small works browser ([SiteAuditJobsData.browse]): the jobs this person sees, and in
 * operative mode also the jobs of audits they wrote (`siteAuditAuthoredJobIds`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SiteAuditJobsViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<SiteAuditJobsData?>(null)

    val state: StateFlow<SiteState<SiteAuditBrowse>> = data
        .flatMapLatest { it?.browse ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, kind: String) {
        if (data.value != null) return
        data.value = SiteAuditJobsData(shared.engine, shared.organization(session), shared.listener, session, kind, viewModelScope)
    }
}

// MARK: - Hub (iOS SiteAuditHubView)

/** The hub's own part: whether this person may start an audit (`canOpenSiteAudit`), and the ones kept on this phone. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SiteAuditHubViewModel @Inject constructor(private val engine: RulebookEngine, private val sender: SiteAuditSender) : ViewModel() {
    private val session = MutableStateFlow<Session?>(null)

    /** False too while the rulebook has not answered: it is asked again when it is ready. */
    val canCreate: StateFlow<Boolean> = combine(session, engine.state) { open, _ -> open }
        .mapLatest { open -> open != null && engine.canOpenSiteAudit(open.userDocument) == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** The name of the person's own audits (`PERSONAL_SITE_AUDIT_SECTION_LABEL`), asked again when the rulebook is ready. */
    val personal: StateFlow<PageState<String>> = engine.state
        .mapLatest<EngineState, PageState<String>> { now ->
            if (now == EngineState.Starting) PageState.Loading
            else engine.personalSiteAuditSectionLabel()?.let { PageState.Ready(it) } ?: PageState.RulesUnavailable
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    val drafts: StateFlow<List<SiteAuditDraft>> = session
        .flatMapLatest { open -> open?.let(sender::drafts) ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Each submitted audit's state ([SiteAuditSender.states]). */
    val states: StateFlow<Map<String, SiteAuditSendState>> = sender.states

    fun open(session: Session) {
        this.session.value = session
    }

    fun delete(id: String) {
        val open = session.value ?: return
        viewModelScope.launch { sender.discard(open, id) }
    }
}

@Composable
fun SiteAuditHubScreen(viewModel: SiteAuditHubViewModel, session: Session, onBack: () -> Unit, onBrowse: (String) -> Unit, onPersonal: () -> Unit, onCreate: (draft: String?) -> Unit) {
    LaunchedEffect(session) { viewModel.open(session) }
    val canCreate by viewModel.canCreate.collectAsStateWithLifecycle()
    val personal by viewModel.personal.collectAsStateWithLifecycle()
    val drafts by viewModel.drafts.collectAsStateWithLifecycle()
    val states by viewModel.states.collectAsStateWithLifecycle()
    SiteAuditHubContent(onBack, onBrowse, onPersonal, personal, session.timeZone, drafts, states, onCreate = if (canCreate) ({ onCreate(null) }) else null, onDraft = onCreate, onDelete = viewModel::delete)
}

/** The Site audit hub: start an audit ([onCreate], null for somebody who may not), browse, one's own, and [drafts]. */
@Composable
internal fun SiteAuditHubContent(
    onBack: () -> Unit,
    onBrowse: (String) -> Unit,
    onPersonal: () -> Unit,
    /** `PERSONAL_SITE_AUDIT_SECTION_LABEL`. */
    personal: PageState<String>,
    timeZone: String,
    drafts: List<SiteAuditDraft> = emptyList(),
    states: Map<String, SiteAuditSendState> = emptyMap(),
    onCreate: (() -> Unit)? = null,
    onDraft: (String) -> Unit = {},
    onDelete: (String) -> Unit = {},
) {
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    PPPage(
        title = stringResource(R.string.site_audit_hub_title), tag = "siteAudit", onBack = onBack,
        header = { NavyPageTitle(stringResource(R.string.site_audit_hub_title), "siteAudit", Modifier.padding(top = 12.dp), subtitle = stringResource(R.string.site_audit_hub_subtitle)) },
    ) {
        if (onCreate != null) {
            item { GroupTitle(stringResource(R.string.site_audit_start)) }
            item {
                PPCard {
                    MenuRow(stringResource(R.string.site_audit_new), Icons.Rounded.Add, "siteAudit.new", onClick = onCreate, subtitle = stringResource(R.string.site_audit_new_subtitle), family = PPFamily.Plan, titleWeight = FontWeight.Normal)
                }
            }
        }
        if (drafts.isNotEmpty()) {
            item { GroupTitle(stringResource(R.string.site_audit_drafts)) }
            item {
                PPCard {
                    drafts.forEachIndexed { index, draft ->
                        if (index > 0) RowDivider()
                        DraftRow(draft, states[draft.id], timeZone, onOpen = { onDraft(draft.id) }, onDelete = { deleting = draft.id })
                    }
                }
            }
            item { Text(stringResource(R.string.site_audit_drafts_note), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
        }
        item { GroupTitle(stringResource(R.string.site_audit_browse)) }
        item {
            PPCard {
                MenuRow(stringResource(R.string.site_audit_projects), Icons.Rounded.Folder, "siteAudit.projects", onClick = { onBrowse("projects") }, subtitle = stringResource(R.string.site_audit_projects_subtitle), family = PPFamily.Sites, titleWeight = FontWeight.Normal)
                RowDivider()
                MenuRow(stringResource(R.string.site_audit_small_works), Icons.Rounded.Construction, "siteAudit.smallWorks", onClick = { onBrowse("smallWorks") }, subtitle = stringResource(R.string.site_audit_small_works_subtitle), family = PPFamily.Trade, titleWeight = FontWeight.Normal)
                RowDivider()
                val personalName = when (personal) {
                    PageState.Loading -> ""
                    PageState.RulesUnavailable -> stringResource(R.string.engine_failed)
                    is PageState.Ready -> personal.value
                }
                MenuRow(personalName, Icons.Rounded.Person, "siteAudit.personal", onClick = onPersonal, subtitle = stringResource(R.string.site_audit_personal_subtitle), family = PPFamily.Plan, titleWeight = FontWeight.Normal)
            }
        }
    }
    drafts.firstOrNull { it.id == deleting }?.let { draft ->
        SiteAuditDeleteQuestion(draft.submitted, onCancel = { deleting = null }) {
            deleting = null
            onDelete(draft.id)
        }
    }
}

/** iOS "Drafts on this phone": "Snags · Plant room · J-104 Acme House", "3 items · saved 11 Dec 2026, 14:05". */
@Composable
private fun DraftRow(draft: SiteAuditDraft, state: SiteAuditSendState?, timeZone: String, onOpen: () -> Unit, onDelete: () -> Unit) {
    val sending = state is SiteAuditSendState.Uploading || state == SiteAuditSendState.Saving
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).testTag("siteAudit.draft.${draft.id}").heightIn(min = 64.dp).padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(if (draft.submitted) Icons.Rounded.CloudUpload else Icons.Rounded.Description, PPFamily.Plan)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            val job = draft.job?.let { jobLine(it.jobNumber, it.siteName) } ?: stringResource(R.string.site_audit_no_job)
            Text(listOf(draft.type, draft.customTitle.trim(), job).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
            Text(
                if (draft.submitted) siteAuditSendText(state)
                else stringResource(R.string.site_audit_draft_saved, pluralStringResource(R.plurals.site_audit_item_total, draft.items.size, draft.items.size), SiteText.moment(draft.updatedAtMs, timeZone)),
                style = MaterialTheme.typography.bodySmall, color = if (state is SiteAuditSendState.NotSent) PPInk.RedText else PPInk.Ink2,
            )
        }
        if (!sending) IconButton(onClick = onDelete, modifier = Modifier.testTag("siteAudit.draft.${draft.id}.delete")) {
            Icon(Icons.Rounded.Delete, contentDescription = stringResource(if (draft.submitted) R.string.site_audit_discard else R.string.site_audit_delete_draft), tint = PPInk.RedText)
        }
    }
}

@Composable
fun SiteAuditJobsScreen(viewModel: SiteAuditJobsViewModel, session: Session, shared: SessionDataViewModel, kind: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    LaunchedEffect(session, kind) { viewModel.open(session, shared, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    SiteAuditJobsContent(state.asPage(), kind, onBack, onOpen)
}

@Composable
internal fun SiteAuditJobsContent(state: PageState<SiteAuditBrowse>, kind: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val small = kind == "smallWorks"
    // iOS starts on All (`selectedFilter`).
    var tab by rememberSaveable { mutableStateOf(ALL_JOBS) }
    val browse = (state as? PageState.Ready)?.value
    PPPage(
        title = stringResource(if (small) R.string.site_audit_small_works else R.string.site_audit_projects), tag = "siteAuditJobs", onBack = onBack,
        header = { if (browse != null) SiteAuditJobsHeader(browse, small, (state as? PageState.Ready)?.unread) },
    ) {
        stateItems(state, "siteAuditJobs") { ready ->
            item { Chips { JOB_TABS.forEach { (id, name) -> Chip(stringResource(R.string.site_audits_chip, stringResource(name), ready.counts[id] ?: 0), tab == id, "siteAuditJobs.tab.$id") { tab = id } } } }
            val jobs = if (tab == ALL_JOBS) ready.jobs else ready.jobs.filter { it.id in ready.tabs[tab].orEmpty() }
            if (jobs.isEmpty()) item {
                // iOS `emptyStateView` (SiteAuditView.swift:645–673): what an operative's list holds, else the way out of the filter.
                EmptyAudits(
                    if (small) Icons.Rounded.Construction else Icons.Rounded.Folder, if (small) PPFamily.Trade else PPFamily.Sites,
                    stringResource(if (small) R.string.site_audit_browse_no_small_works else R.string.site_audit_browse_no_projects),
                    stringResource(
                        when {
                            !ready.operative -> R.string.site_audit_browse_try_all
                            small -> R.string.site_audit_browse_own_small_works
                            else -> R.string.site_audit_browse_own_projects
                        },
                    ),
                    "siteAuditJobs.empty",
                )
            }
            else item {
                PPCard {
                    jobs.forEachIndexed { index, job ->
                        if (index > 0) RowDivider()
                        MenuRow(
                            title = jobLine(job.jobNumber, job.siteName),
                            icon = if (kind == "smallWorks") Icons.Rounded.Construction else Icons.Rounded.Folder,
                            tag = "siteAuditJobs.row.${job.id}",
                            onClick = { onOpen(job.id) },
                            subtitle = job.address,
                            family = if (kind == "smallWorks") PPFamily.Trade else PPFamily.Sites,
                            // iOS `ProjectDetailRowView` (ProjectsView.swift:704): the job number is 16 medium.
                            titleWeight = FontWeight.Medium,
                            titleSize = 16.sp,
                        )
                    }
                }
            }
        }
    }
}

/** iOS `browserNavyHeader` (SiteAuditView.swift:584–604): how many jobs, then how many of them are in each filter. */
@Composable
private fun SiteAuditJobsHeader(browse: SiteAuditBrowse, small: Boolean, unread: NotRead?) {
    OverviewTitle(
        stringResource(R.string.site_audit_eyebrow), figure("${browse.counts[ALL_JOBS] ?: 0}", unread),
        stringResource(if (small) R.string.site_audit_count_small_works else R.string.site_audit_count_projects), "siteAuditJobs", Modifier.padding(top = 12.dp),
    )
    NavyStats(
        JOB_TABS.filter { (id, _) -> id != ALL_JOBS }.map { (id, name) -> NavyStat(figure("${browse.counts[id] ?: 0}", unread), stringResource(name), "siteAuditJobs.stat.$id") },
        Modifier.padding(top = 16.dp),
    )
}

// MARK: - A job's audits (iOS SiteAuditProjectListView)

@Composable
fun JobSiteAuditsScreen(viewModel: JobSiteAuditsViewModel, session: Session, shared: SessionDataViewModel, jobId: String, kind: String, onBack: () -> Unit, onOpen: (String) -> Unit, onAdd: () -> Unit) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val canAdd by viewModel.canAdd.collectAsStateWithLifecycle()
    JobSiteAuditsContent(state.asPage(), onBack, onOpen, onAdd = onAdd.takeIf { canAdd })
}

@Composable
internal fun JobSiteAuditsContent(state: PageState<SiteAuditsPage>, onBack: () -> Unit, onOpen: (String) -> Unit, onAdd: (() -> Unit)? = null) {
    // Null: All (iOS `selectedType`).
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    PPPage(
        title = stringResource(R.string.site_audits_title),
        tag = "siteAudits",
        onBack = onBack,
        header = { (state as? PageState.Ready)?.let { JobAuditsHeader(it.value.job, it.value, it.unread) } },
        actions = { if (onAdd != null) BarPill(stringResource(R.string.site_audit_add), "siteAudits.add", label = stringResource(R.string.site_audit_add_label), onClick = onAdd) },
    ) {
        stateItems(state, "siteAudits") { page ->
            val stats = page.stats
            if (stats != null) item {
                Chips {
                    Chip(stringResource(R.string.site_audits_chip, stringResource(R.string.site_audits_all), stats.auditCount), chosen == null, "siteAudits.chip.all") { chosen = null }
                    stats.chips.forEach { (type, count) -> Chip(stringResource(R.string.site_audits_chip, type, count), chosen == type, "siteAudits.chip.$type") { chosen = type } }
                }
            }
            val shown = page.audits.filter { chosen == null || it.chip == chosen }
            if (shown.isEmpty()) item {
                EmptyAudits(
                    Icons.Rounded.FindInPage, PPFamily.System, stringResource(R.string.site_audits_empty),
                    // To somebody who can add one (iOS says it to everybody).
                    if (onAdd != null) stringResource(R.string.site_audits_empty_note) else null, "siteAudits.empty",
                )
            } else itemsIndexed(shown, key = { index, audit -> "$index-${audit.id}" }) { _, audit -> AuditCard(audit) { onOpen(audit.id) } }
        }
    }
}

/** iOS `SiteAuditProjectHero` (SiteAuditDesignSystem.swift:393–428): the job, its audits and photos, and who submitted last. */
@Composable
private fun JobAuditsHeader(job: SiteJob, page: SiteAuditsPage, unread: NotRead?) {
    NavyPageTitle(job.jobNumber.ifEmpty { job.siteName }, "siteAudits", Modifier.padding(top = 12.dp), eyebrow = stringResource(R.string.site_audits_eyebrow), subtitle = job.siteName.takeIf { job.jobNumber.isNotEmpty() })
    page.stats?.let { stats ->
        NavyStats(
            listOf(
                NavyStat(figure("${stats.auditCount}", unread), stringResource(R.string.site_audits_stat_audits), "siteAudits.stat.audits"),
                NavyStat(figure("${stats.photoCount}", unread), stringResource(R.string.site_audits_stat_photos), "siteAudits.stat.photos"),
            ),
            Modifier.padding(top = 16.dp),
        )
    }
    val last = page.lastSubmitted ?: return
    val ago = MaterialsFormat.sentAgo(last.atMs, System.currentTimeMillis(), last.dayKey, last.daysAgo)
    // In the middle of a sentence: "Last submitted yesterday by Bo Boss".
    val time = if (ago == SentAgo.Yesterday) sentText(ago).lowercase() else sentText(ago)
    Row(Modifier.padding(top = 14.dp).testTag("siteAudits.lastSubmitted"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Schedule, contentDescription = null, tint = PPColor.OnNavySecondary, modifier = Modifier.size(15.dp))
        Text(
            stringResource(R.string.site_audits_last_submitted, time, page.audits.firstOrNull()?.authorName.orEmpty()),
            style = MaterialTheme.typography.bodySmall, color = PPColor.OnNavySecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An empty list of audits or jobs, as iOS draws it (SiteAuditRevampViews.swift:101–116): the big icon, then the words, in a card. */
@Composable
private fun EmptyAudits(icon: ImageVector, family: PPFamily, title: String, note: String?, tag: String) {
    PPCard(tag = tag) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconTile(icon, family, size = 56.dp, lifted = true)
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
            note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center) }
        }
    }
}

/** iOS `SiteAuditTypeStyle.icon` on its colour. */
@Composable
internal fun AuditTypeTile(type: String, size: Dp) = GradientIconTile(
    when (type.lowercase()) {
        "pre-start", "prestart" -> Icons.Rounded.Verified
        "variations" -> Icons.AutoMirrored.Rounded.MenuBook
        "snags" -> Icons.Rounded.Warning
        else -> Icons.Rounded.Description
    },
    SolidColor(auditTypeColour(type).first), size,
)

/** iOS `SiteAuditTypeStyle` accents: Pre-Start amber, General blue, Variations purple, Snags red. Display only. */
internal fun auditTypeColour(type: String): Pair<Color, Color> = when (type.lowercase()) {
    "pre-start", "prestart" -> PPInk.Amber to PPInk.AmberTint
    "variations" -> PPInk.Violet to PPInk.VioletTint
    "snags" -> PPInk.Red to PPInk.RedTint
    else -> PPInk.Blue to PPInk.BlueTint
}

/**
 * iOS `SiteAuditAuditListCard`: the type's tile, its name and pill, the job, who made it and how many photos; [onClick] null
 * on the audit's own page, where the card has its chevron only for who may change it ([onEdit]). In the list Android adds
 * the audit's title and its day, so two audits of one type can be told apart (known issue #900).
 */
@Composable
private fun AuditCard(audit: SiteAuditView, onEdit: (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    val (colour, tint) = auditTypeColour(audit.chip)
    PPCard(radius = 20.dp, tag = if (onClick == null) "siteAuditDetail.card" else "siteAudits.row.${audit.id}", onClick = onClick ?: onEdit) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            AuditTypeTile(audit.chip, 40.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(audit.chip, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    SitePill(audit.chip, colour, tint)
                }
                if (onClick != null && audit.customTitle.isNotEmpty()) Text(audit.customTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(listOf(audit.jobNumber, audit.jobName).filter { it.isNotEmpty() }.joinToString(" "), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconWords(Icons.Rounded.Person, audit.authorName)
                    IconWords(Icons.Rounded.ViewInAr, pluralStringResource(R.plurals.site_audit_item_total, audit.items.size, audit.items.size))
                    if (onClick != null) IconWords(Icons.Rounded.CalendarToday, audit.dayText)
                }
            }
            if (onClick != null) IosRowChevron()
            if (onEdit != null) {
                // iOS `.accessibilityLabel("Edit audit details")`.
                val label = stringResource(R.string.site_audit_change_label)
                Box(Modifier.semantics { contentDescription = label }) { IosRowChevron() }
            }
        }
    }
}

@Composable
private fun IconWords(icon: ImageVector, words: String) {
    if (words.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(13.dp))
        Text(words, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
    }
}

/** iOS `PPDetailRowLabel`: a family tile, what it is and its value. */
@Composable
private fun IconInfoRow(icon: ImageVector, family: PPFamily, label: String, value: String, tag: String? = null) {
    // With very large text the words have the whole row.
    val tile = LocalDensity.current.fontScale <= SIDE_BY_SIDE_MAX_SCALE
    Row(Modifier.fillMaxWidth().padding(start = if (tile) 14.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
        if (tile) IconTile(icon, family)
        Box(Modifier.weight(1f)) { InfoRow(label, value, tag) }
    }
}

// MARK: - A submitted audit (iOS SiteAuditDetailView)

@Composable
fun SiteAuditDetailScreen(viewModel: JobSiteAuditsViewModel, session: Session, shared: SessionDataViewModel, auditId: String, jobId: String, kind: String, onBack: () -> Unit, onEdit: () -> Unit) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // iOS `SiteAuditView`: each item photo's `.fileReportContextMenu(photoReportTarget(url))` (A24 / D1).
    val reports = rememberFileReports()
    var reporting by rememberFileReportTarget()
    var viewing by rememberFileViewerRequest()
    val controller by viewModel.report.collectAsStateWithLifecycle()
    val report by viewModel.reportUi.collectAsStateWithLifecycle()
    val pictures by viewModel.photos.collectAsStateWithLifecycle()
    // iOS `buildPDFPreviewOnce` as the audit opens, and again once it has changed: "Share" has its PDF ready.
    val page = (state as? SiteState.Ready)?.value
    val audit = page?.audits?.firstOrNull { it.id == auditId }?.audit
    LaunchedEffect(controller, audit, page?.reportJob) { if (audit != null) controller?.prepare(audit, page.reportJob) }
    CompositionLocalProvider(LocalFileReports provides reports) {
        SiteAuditDetailContent(
            state.asPage(),
            auditId,
            onBack,
            onOpenPhoto = { viewing = it },
            onReportFile = { reporting = it },
            report = report,
            onShare = { audit, job -> controller?.share(audit, job) },
            onShareAnyway = { controller?.shareAnyway() },
            onCancelShare = { controller?.cancelShare() },
            photos = AuditPagePhotos(pictures, viewModel::showPhoto, viewModel::releasePhoto),
            onEdit = onEdit,
        )
        // Before the report sheet, which opens over it from its "…" (iOS `.fileReportSheet($viewerReportTarget)`).
        viewing?.let { FileViewerDialog(it, onReport = { target -> reporting = target }) { viewing = null } }
    }
    reporting?.let { FileReportDialog(it, session, reports, onClose = { reporting = null }) }
    // iOS `ShareSheet(activityItems: [pdfURL])`: the drawn PDF, once.
    ShareOnceUnlocked(report.share) { file ->
        shareViewerFile(context, file, "application/pdf")
        controller?.shared()
    }
}

@Composable
internal fun SiteAuditDetailContent(
    state: PageState<SiteAuditsPage>,
    auditId: String,
    onBack: () -> Unit,
    onOpenPhoto: (FileViewerRequest) -> Unit,
    onReportFile: (FileReportTarget) -> Unit = {},
    report: SiteAuditReportUi = SiteAuditReportUi(),
    onShare: (JsonObject, JsonObject?) -> Unit = { _, _ -> },
    onShareAnyway: () -> Unit = {},
    onCancelShare: () -> Unit = {},
    photos: AuditPagePhotos = AuditPagePhotos(),
    /** Opens the audit's form; offered on the card and beside "Share" to who may change it ([SiteAuditView.mayChange]). */
    onEdit: () -> Unit = {},
) {
    val audit = (state as? PageState.Ready)?.value?.audits?.firstOrNull { it.id == auditId }
    PPPage(
        title = stringResource(R.string.site_audit_detail_title),
        tag = "siteAuditDetail",
        onBack = onBack,
        header = { if (audit != null) AuditHeader(audit) },
    ) {
        stateItems(state, "siteAuditDetail") { page ->
            val shown = page.audits.firstOrNull { it.id == auditId }
            if (shown == null) {
                item { EmptyCard(stringResource(R.string.site_audit_not_found), "siteAuditDetail.notFound") }
                return@stateItems
            }
            val edit = onEdit.takeIf { shown.mayChange }
            item { AuditCard(shown, onEdit = edit) }
            // iOS `SiteAuditDetailView`: "Share" ("Preparing…" while the PDF is made) and "Edit Site Audit" above the summary.
            item { ShareReportRow(report, onShare = { onShare(shown.audit, page.reportJob) }, onEdit = edit) }
            item { SectionTitle(stringResource(R.string.site_audit_summary)) }
            item {
                PPCard(tag = "siteAuditDetail.summary") {
                    IconInfoRow(Icons.Rounded.Person, PPFamily.People, stringResource(R.string.site_audit_author), shown.authorName)
                    if (shown.customTitle.isNotEmpty()) {
                        RowDivider()
                        IconInfoRow(Icons.Rounded.TextFields, PPFamily.Plan, stringResource(R.string.site_audit_custom_title), shown.customTitle)
                    }
                    RowDivider()
                    IconInfoRow(Icons.Rounded.CalendarToday, PPFamily.Plan, stringResource(R.string.site_audit_date), shown.dayText)
                    page.reportJob?.text("clientName")?.takeIf { it.isNotBlank() }?.let { client ->
                        RowDivider()
                        IconInfoRow(Icons.Rounded.Business, PPFamily.Sites, stringResource(R.string.site_audit_client), client, "siteAuditDetail.client")
                    }
                    if (shown.reference.isNotEmpty()) {
                        RowDivider()
                        IconInfoRow(Icons.Rounded.Tag, PPFamily.System, stringResource(R.string.site_audit_reference), shown.reference, "siteAuditDetail.reference")
                    }
                }
            }
            item { SectionTitle(stringResource(R.string.site_audit_items), detail = shown.items.size.toString()) }
            itemsIndexed(shown.items, key = { index, item -> "$index-${item.id}" }) { index, item ->
                // iOS `photoReportTarget(url)`: surface "site_audit", the audit's id, the photo's stored `imageURL` as written
                // (SiteAuditView.swift passes the raw link; `fileReportStoragePath` decides whether it names a Storage file).
                val report = item.photoUrl?.let { FileReportTarget(SITE_AUDIT_SURFACE, shown.id, item.photoRef.ifEmpty { it }) }
                AuditItemCard(index + 1, item, onOpenPhoto, report, onReportFile, photos)
            }
        }
    }
    report.missingPhotos?.let { MissingPhotosQuestion(it, onShareAnyway, onCancelShare) }
}

/** iOS's alert before a PDF with grey boxes is shared: [message] is `siteAuditPdfPhotosNotice`. It opens once the PDF is made: after the unlock. */
@Composable
internal fun MissingPhotosQuestion(message: String, onShareAnyway: () -> Unit, onCancel: () -> Unit) {
    if (LocalAppLockCovering.current) return
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.site_audit_photos_missing)) },
        text = { Text(message, modifier = Modifier.testTag("siteAuditMissingPhotos.message")) },
        confirmButton = {
            TextButton(onClick = onShareAnyway, modifier = Modifier.testTag("siteAuditMissingPhotos.share")) { Text(stringResource(R.string.site_audit_share_anyway)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("siteAuditMissingPhotos.cancel")) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** iOS `SiteAuditDetailView`'s navy header (SiteAuditView.swift:2337–2356): the type, the job, then who, when and how many items. */
@Composable
private fun AuditHeader(audit: SiteAuditView) {
    NavyPageTitle(
        audit.jobNumber.ifEmpty { audit.jobName }, "siteAuditDetail", Modifier.padding(top = 12.dp), eyebrow = audit.chip,
        subtitle = audit.jobName.takeIf { it.isNotEmpty() && audit.jobNumber.isNotEmpty() },
    )
    Row(Modifier.fillMaxWidth().padding(top = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (audit.authorName.isNotEmpty()) NavyPill(audit.authorName, Modifier.testTag("siteAuditDetail.pill.author"), Icons.Rounded.Person)
        if (audit.dayText.isNotEmpty()) NavyPill(audit.dayText, Modifier.testTag("siteAuditDetail.pill.date"), Icons.Rounded.CalendarToday)
        NavyPill(pluralStringResource(R.plurals.site_audit_item_total, audit.items.size, audit.items.size), Modifier.testTag("siteAuditDetail.pill.items"), Icons.Rounded.ViewInAr)
    }
}

@Composable
private fun ShareReportRow(report: SiteAuditReportUi, onShare: () -> Unit, onEdit: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        val share: @Composable (Modifier) -> Unit = { place ->
            Button(onClick = onShare, enabled = !report.preparing, contentPadding = IconButtonPadding, modifier = place.testTag("siteAuditDetail.share")) {
                Icon(Icons.Rounded.IosShare, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (report.preparing) R.string.site_audit_preparing else R.string.site_audit_share))
            }
        }
        val edit: @Composable (Modifier) -> Unit = { place ->
            if (onEdit != null) FilledTonalButton(onClick = onEdit, contentPadding = IconButtonPadding, modifier = place.testTag("siteAuditDetail.edit")) {
                ButtonIcon(Icons.Rounded.Edit)
                Text(stringResource(R.string.site_audit_change), textAlign = TextAlign.Center)
            }
        }
        if (onEdit == null) share(Modifier.fillMaxWidth())
        else if (LocalDensity.current.fontScale <= SIDE_BY_SIDE_MAX_SCALE) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                share(Modifier.weight(1f))
                edit(Modifier.weight(1f))
            }
        } else {
            share(Modifier.fillMaxWidth())
            edit(Modifier.fillMaxWidth())
        }
        when (val notice = report.notice) {
            is SiteAuditReportNotice.RulesUnavailable -> Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.engine_failed), color = PPInk.Ink2, modifier = Modifier.weight(1f).testTag("siteAuditDetail.share.rulesUnavailable"))
                TextButton(onClick = notice.retry, modifier = Modifier.testTag("siteAuditDetail.share.retry")) { Text(stringResource(R.string.try_again)) }
            }
            SiteAuditReportNotice.Failed -> Text(
                stringResource(R.string.hsp_failed),
                color = PPInk.RedText,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp).spokenWhenItAppears().testTag("siteAuditDetail.share.failed"),
            )
            null -> Unit
        }
    }
}

/** The pictures of a saved audit, by link ([PersonalAuditPhotos]: a few at a time, let go off the screen). */
internal class AuditPagePhotos(val held: Map<String, AuditPhoto<ImageBitmap>> = emptyMap(), val shown: (String) -> Unit = {}, val gone: (String) -> Unit = {})

/**
 * iOS's picture on an audit's item: 160 high, filled, corners 14, opened by a tap; tinted until it is there. Android writes
 * "View photo" on the tint, so a picture still on its way, or one that did not load, can be opened too.
 */
@Composable
private fun SavedAuditPhoto(url: String, photos: AuditPagePhotos, tag: String, tap: Modifier) {
    val shown by rememberUpdatedState(photos.shown)
    val gone by rememberUpdatedState(photos.gone)
    DisposableEffect(url) {
        shown(url)
        onDispose { gone(url) }
    }
    val words = stringResource(R.string.site_audit_view_photo)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 160.dp).clip(RoundedCornerShape(14.dp)).background(PPInk.BlueTint).then(tap).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        when (val photo = photos.held[url]) {
            is AuditPhoto.Shown -> Image(photo.image, contentDescription = words, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(160.dp).testTag("$tag.image"))
            else -> Text(words, color = PPInk.BlueText, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun AuditItemCard(number: Int, item: SiteAuditItemView, onOpenPhoto: (FileViewerRequest) -> Unit, report: FileReportTarget?, onReportFile: (FileReportTarget) -> Unit, photos: AuditPagePhotos) {
    val menu = rememberFileReportMenu(report)
    PPCard(tag = "siteAuditDetail.item.${item.id}") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$number. ${item.title.ifEmpty { stringResource(R.string.site_audit_untitled) }}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            if (item.location.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Place, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(item.location, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                }
            }
            if (item.comments.isNotEmpty()) Text(item.comments, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink)
            if (item.annotations.isNotEmpty()) Text(item.annotations, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
            if (item.takenText.isNotEmpty()) Text(stringResource(R.string.site_audit_photo_taken, item.takenText), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("siteAuditDetail.item.${item.id}.taken"))
            item.photoUrl?.let { url ->
                // iOS's own sheet (SiteAuditView.swift:2297–2326): the picture, "Close" and "…", and no title.
                val photo = FileViewerRequest(url, title = "", style = ViewerStyle.Attachment, report = report)
                Box {
                    SavedAuditPhoto(url, photos, "siteAuditDetail.item.${item.id}.photo", Modifier.reportableClickable(menu) { onOpenPhoto(photo) })
                    FileReportMenu(menu, "siteAuditDetail.item.${item.id}", onReportFile)
                }
            }
        }
    }
}

// MARK: - Personal site audits (iOS PersonalSiteAuditViews)

@Composable
fun PersonalSiteAuditsScreen(
    viewModel: PersonalSiteAuditsViewModel,
    session: Session,
    shared: SessionDataViewModel,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onOpen: (String) -> Unit,
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    PersonalSiteAuditsContent(state.asPage(), onBack, onOpen, onCreate)
}

@Composable
internal fun PersonalSiteAuditsContent(state: PageState<PersonalAuditsPage>, onBack: () -> Unit, onOpen: (String) -> Unit, onCreate: (() -> Unit)? = null) {
    val page = (state as? PageState.Ready)?.value
    PPPage(plainBar = true, title = page?.label.orEmpty(), tag = "personalAudits", onBack = onBack, subtitle = page?.note) {
        val unread = (state as? PageState.Ready)?.unread
        stateItems(state, "personalAudits", saysUnread = true) { ready ->
            // iOS `PersonalSiteAuditsView`: "Create Personal Site Audit" (`PERSONAL_SITE_AUDIT_CREATE_LABEL`) above the list.
            if (onCreate != null && ready.createLabel.isNotBlank()) item {
                Button(onClick = onCreate, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("personalAudits.create")) {
                    Text(ready.createLabel)
                }
            }
            if (unread != null) item { NotReadCard(unread, "personalAudits") }
            else if (ready.audits.isEmpty()) item { EmptyCard(stringResource(R.string.site_audit_personal_empty), "personalAudits.empty") }
            // No keys: `parsePersonalSiteAuditDocument` does not dedupe ids.
            else items(ready.audits.size) { i ->
                val audit = ready.audits[i]
                // iOS `OvertimeTile` with how many items it has (PersonalSiteAuditViews.swift:59–62).
                OvertimeTile(
                    audit.title, "personalAudits.row.${audit.id}", { onOpen(audit.id) },
                    subtitle = pluralStringResource(R.plurals.site_audit_item_total, audit.items.size, audit.items.size),
                )
            }
        }
    }
}

@Composable
fun PersonalSiteAuditScreen(viewModel: PersonalSiteAuditsViewModel, session: Session, shared: SessionDataViewModel, auditId: String, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val controller by viewModel.share.collectAsStateWithLifecycle()
    val share by viewModel.shareUi.collectAsStateWithLifecycle()
    val loader by viewModel.photoLoader.collectAsStateWithLifecycle()
    val photos by viewModel.photos.collectAsStateWithLifecycle()
    val context = LocalContext.current
    PersonalSiteAuditContent(
        state.asPage(), auditId, onBack,
        share = share,
        onShare = { controller?.share(it) },
        onRetryShare = { controller?.retry() },
        photos = photos,
        onPhoto = { loader?.request(it) },
        onRetryPhoto = { loader?.retry(it) },
        onPhotoShown = { loader?.show(it) },
        onPhotoGone = { loader?.release(it) },
    )
    // iOS `HSDocumentActivityView(activityItems: [url])`: the drawn PDF, once.
    ShareOnceUnlocked(share.share) { file ->
        shareViewerFile(context, file, "application/pdf")
        controller?.shared()
    }
}

@Composable
internal fun PersonalSiteAuditContent(
    state: PageState<PersonalAuditsPage>,
    auditId: String,
    onBack: () -> Unit,
    share: PersonalAuditShareUi = PersonalAuditShareUi(),
    onShare: (JsonObject) -> Unit = {},
    onRetryShare: () -> Unit = {},
    photos: Map<String, AuditPhoto<ImageBitmap>> = emptyMap(),
    onPhoto: (String) -> Unit = {},
    onRetryPhoto: (String) -> Unit = {},
    onPhotoShown: (String) -> Unit = {},
    onPhotoGone: (String) -> Unit = {},
) {
    val audit: PersonalAuditView? = (state as? PageState.Ready)?.value?.audits?.firstOrNull { it.id == auditId }
    PPPage(systemBar = true, systemBarTitle = stringResource(R.string.site_audit_personal_bar_title), title = audit?.title ?: stringResource(R.string.site_audit_detail_title), tag = "personalAudit", onBack = onBack, header = { if (audit != null) Eyebrow(audit.type) }) {
        stateItems(state, "personalAudit") { page ->
            val shown = page.audits.firstOrNull { it.id == auditId }
            if (shown == null) {
                item { EmptyCard(stringResource(R.string.site_audit_not_found), "personalAudit.notFound") }
                return@stateItems
            }
            // iOS `PersonalSiteAuditDetailView`: "Share PDF" ("Making PDF…" while it is drawn) above the items.
            item { SharePersonalPdfRow(share, onShare = { onShare(shown.audit) }, onRetry = onRetryShare) }
            // iOS `PersonalSiteAuditDetailView` draws its headers in the system font, not rounded.
            item { SectionTitle(stringResource(R.string.site_audit_summary), rounded = false) }
            item {
                PPCard(tag = "personalAudit.summary") {
                    InfoRow(stringResource(R.string.site_audit_author), shown.authorName)
                    RowDivider(14.dp)
                    InfoRow(stringResource(R.string.site_audit_date), shown.dayText)
                }
            }
            item { SectionTitle(stringResource(R.string.site_audit_items), detail = shown.items.size.toString(), rounded = false) }
            itemsIndexed(shown.items, key = { index, item -> "$index-${item.id}" }) { index, item ->
                PPCard(tag = "personalAudit.item.${item.id}") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${index + 1}. ${item.title.ifEmpty { stringResource(R.string.site_audit_untitled) }}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                        if (item.takenText.isNotBlank()) Text(stringResource(R.string.site_audit_photo_taken, item.takenText), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("personalAudit.item.${item.id}.taken"))
                        if (item.location.isNotEmpty()) Text(item.location, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                        if (item.comments.isNotEmpty()) Text(item.comments, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink)
                        PersonalAuditPhoto(item, photos, onPhoto, onRetryPhoto, onPhotoShown, onPhotoGone)
                    }
                }
            }
        }
    }
}

/**
 * An item's photo under its words (iOS `PersonalSiteAuditDetailView`: `Image(uiImage:)` scaled to fit, at most 240 high,
 * corners 10). Fetched when the row is on screen; nothing is drawn while it comes, as iOS. A photo the rulebook refused,
 * or one that could not be fetched or read, says iOS's words "This photo could not be read." (iOS draws nothing then:
 * known issue #78 (8)). No tap and no "Report a problem with this file": iOS offers neither here.
 */
@Composable
private fun PersonalAuditPhoto(
    item: PersonalAuditItemView,
    photos: Map<String, AuditPhoto<ImageBitmap>>,
    onPhoto: (String) -> Unit,
    onRetry: (String) -> Unit,
    onShown: (String) -> Unit,
    onGone: (String) -> Unit,
) {
    val tag = "personalAudit.item.${item.id}"
    if (item.photoRefused) {
        PhotoFailed(tag)
        return
    }
    val ref = item.photoRef ?: return
    val photo = photos[ref]
    // Held while the row is on screen; a fetch still waiting or under way is cancelled when the row leaves.
    val shown by rememberUpdatedState(onShown)
    val gone by rememberUpdatedState(onGone)
    DisposableEffect(ref) {
        shown(ref)
        onDispose { gone(ref) }
    }
    // Asked again if it was let go (only a few decoded photos are held at once).
    LaunchedEffect(ref, photo == null) { if (photo == null) onPhoto(ref) }
    when (photo) {
        is AuditPhoto.Shown -> Image(
            photo.image,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(RoundedCornerShape(10.dp)).testTag("$tag.photo"),
        )
        AuditPhoto.Failed -> PhotoFailed(tag)
        AuditPhoto.RulesUnavailable -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.engine_failed), color = PPInk.Ink2, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).testTag("$tag.photo.rulesUnavailable"))
            TextButton(onClick = { onRetry(ref) }, modifier = Modifier.testTag("$tag.photo.retry")) { Text(stringResource(R.string.try_again)) }
        }
        AuditPhoto.Loading, null -> Box(Modifier.testTag("$tag.photo.loading"))
    }
}

@Composable
private fun PhotoFailed(tag: String) {
    Text(
        stringResource(R.string.personal_audit_photo_failed),
        color = PPInk.RedText,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.spokenWhenItAppears().testTag("$tag.photo.failed"),
    )
}

@Composable
private fun SharePersonalPdfRow(share: PersonalAuditShareUi, onShare: () -> Unit, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        Button(onClick = onShare, enabled = !share.busy, modifier = Modifier.fillMaxWidth().testTag("personalAudit.share")) {
            Icon(Icons.Rounded.IosShare, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (share.busy) R.string.personal_audit_making_pdf else R.string.personal_audit_share_pdf))
        }
        if (share.rulesUnavailable) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.engine_failed), color = PPInk.Ink2, modifier = Modifier.weight(1f).testTag("personalAudit.share.rulesUnavailable"))
                TextButton(onClick = onRetry, modifier = Modifier.testTag("personalAudit.share.retry")) { Text(stringResource(R.string.try_again)) }
            }
        }
        if (share.failed) {
            Text(
                stringResource(R.string.personal_audit_pdf_failed),
                color = PPInk.RedText,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp).spokenWhenItAppears().testTag("personalAudit.share.failed"),
            )
        }
    }
}

/** iOS `FileReportTarget(surface: "site_audit", …)`: the rulebook's `FILE_REPORT_SURFACES` code for audit photos. */
private const val SITE_AUDIT_SURFACE = "site_audit"
