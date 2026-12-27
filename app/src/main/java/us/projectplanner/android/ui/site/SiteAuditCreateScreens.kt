package us.projectplanner.android.ui.site

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowCircleUp
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteAuditDraft
import us.projectplanner.android.data.SiteAuditDraftItem
import us.projectplanner.android.data.SiteAuditDraftJob
import us.projectplanner.android.data.SiteAuditForReport
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.data.SiteAuditJobChoice
import us.projectplanner.android.data.SiteAuditJobsData
import us.projectplanner.android.data.SiteAuditOpened
import us.projectplanner.android.data.SiteAuditSendState
import us.projectplanner.android.data.SiteAuditSender
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.organizationInitials
import us.projectplanner.android.data.organizationLogoUrl
import us.projectplanner.android.data.siteAuditJob
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.NavyEyebrow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.SaidUnderThePage
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.clearOfTheSides
import us.projectplanner.android.ui.components.keepsMoreThanTheBar
import us.projectplanner.android.ui.components.ppNavyBackdrop
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.pickedFacts
import us.projectplanner.android.ui.files.rememberFilledForm
import us.projectplanner.android.ui.files.rememberPhonePicker
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.pay.claims.fetchAuditPhoto
import us.projectplanner.android.ui.people.Pill
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.viewer.shareViewerFile

/**
 * A new site audit's form ([SiteAuditCreateController]) and the jobs it may be made on ([SiteAuditJobsData]), kept here so
 * they outlive a rotation or the camera recreating the activity. One per page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SiteAuditCreateViewModel @Inject constructor(
    private val sender: SiteAuditSender,
    private val fetcher: StoredFileFetcher,
    @ApplicationContext private val context: Context,
) : ViewModel(), SaysWhatFailed {
    private var form: SiteAuditCreateController? = null
    private val _failed = MutableStateFlow<LateReason?>(null)

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]): a push that is tapped closes it while it saves. */
    override val failed: StateFlow<LateReason?> = _failed

    override fun failedTold() {
        _failed.value = null
        form?.failedTold()
    }

    private val sources = MutableStateFlow<Map<String, SiteAuditJobsData>>(emptyMap())

    /** The jobs to pick from, by kind (`projects`, `smallWorks`). */
    val projects: StateFlow<SiteState<SiteAuditJobChoice>> = choice("projects")
    val smallWorks: StateFlow<SiteState<SiteAuditJobChoice>> = choice("smallWorks")

    private val _report = MutableStateFlow<SiteAuditReportController?>(null)

    /** The submitted audit's PDF. */
    val report: StateFlow<SiteAuditReportController?> = _report

    private val _initials = MutableStateFlow("")

    /** The company's mark on the preview ([organizationInitials]); empty until it is known. */
    val initials: StateFlow<String> = _initials

    /** Each submitted audit's state ([SiteAuditSender.states]). */
    val states: StateFlow<Map<String, SiteAuditSendState>> = sender.states

    private fun choice(kind: String) = sources
        .flatMapLatest { it[kind]?.create ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    init {
        // Picks left by a process that was killed before they were kept (a day old or more).
        viewModelScope.launch(Dispatchers.IO) {
            val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            folder().listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.delete() }
        }
    }

    /** [SiteAuditCreateController.filled] of this page's form. */
    fun filled(): String? = form?.filled()

    /**
     * The form of this page: a new audit (on the job [jobId] of [kind] when opened from one), the kept draft [draftId], or the
     * saved audit [auditId] of a job of [kind] to be changed; [filled] when Android closed the app with it open.
     */
    internal fun form(session: Session, shared: SessionDataViewModel, jobId: String?, kind: String?, draftId: String?, auditId: String?, filled: String?): SiteAuditCreateController {
        form?.let { return it }
        val jobs = listOf("projects", "smallWorks")
            .associateWith { SiteAuditJobsData(shared.engine, shared.organization(session), shared.listener, session, it, viewModelScope) }
        sources.value = jobs
        val made = SiteAuditCreateController(
            engine = shared.engine, sender = sender, store = sender.store, session = session, scope = viewModelScope,
            persistIn = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            redraw = { file, spec, stamp -> withContext(Dispatchers.IO) { redrawSiteAuditPhoto(file, spec, stamp) } },
            unreadable = context.getString(R.string.pay_claims_file_unreadable),
            photoNotKept = context.getString(R.string.site_audit_photo_not_kept),
            photoTitle = context.getString(R.string.site_audit_photo_item),
            savedPhoto = { link -> (fetcher.fetchAuditPhoto(link) as? FetchOutcome.Fetched)?.file },
            failed = { _failed.value = it },
        )
        form = made
        val images = SiteAuditReportImages(shared.engine, fetcher)
        _report.value = SiteAuditReportController(
            engine = shared.engine,
            scope = viewModelScope,
            // The photos are copies of the phone's own files ([SiteAuditSender.forReport]); the logo is fetched.
            pictures = { ref -> File(ref).takeIf { it.parentFile == folder() }?.let { images.load(it) } ?: images.load(ref) },
            writer = SiteAuditPdfFiles { File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER) },
            timeZone = session.timeZone,
            organizationName = session.organizationName,
            logoUrl = { organizationLogoUrl(shared.engine, shared.listener, session.organizationId, SiteAuditReportController.LOGO_TIMEOUT_MS) },
        )
        if (auditId != null) return made.apply { openSaved(auditId, kind.orEmpty(), filled) }
        viewModelScope.launch {
            organizationInitials(shared.engine, shared.listener, session.organizationId, session.organizationName, SiteAuditReportController.LOGO_TIMEOUT_MS)?.let { _initials.value = it }
        }
        viewModelScope.launch {
            // A job this person may not add an audit on is left out, so they pick one of theirs instead.
            val job = if (jobId == null || kind == null || filled != null) null
            else (withTimeoutOrNull(JOB_LIMIT_MS) { jobs[kind]?.create?.first { it !is SiteState.Loading } } as? SiteState.Ready)
                ?.let { shared.engine.siteAuditJob(it.value, jobId) }
            made.open(job?.let { SiteAuditDraftJob(it.id, it.kind, it.jobNumber, it.siteName) }, draftId, filled)
            if (draftId == null && filled == null) return@launch
            // A kept draft whose job they no longer see is given another one (iOS `bootstrapFromDraft`).
            val kept = made.ui.first { it.draft != null }.draft?.takeIf { !it.submitted }?.job ?: return@launch
            val seen = jobs[kept.kind]?.create?.first { it is SiteState.Ready && !it.offline } as? SiteState.Ready ?: return@launch
            if (shared.engine.siteAuditJob(seen.value, kept.id) == null) made.jobGone()
        }
        return made
    }

    /**
     * The submitted audit [id] and its job, for its PDF; [changed]: a saved one that was changed, as the server has it now. A
     * job not among the ones they may pick is drawn without its client, as iOS without a job.
     */
    internal suspend fun forReport(session: Session, shared: SessionDataViewModel, id: String, changed: SiteAuditDraft?): SiteAuditReportAsk {
        if (changed != null) return when (val saved = sender.openSaved(session, changed.id, changed.job?.kind.orEmpty())) {
            is SiteAuditOpened.Ready -> SiteAuditReportAsk.Ready(saved.audit, changed.job?.let { reportJob(shared, it) })
            SiteAuditOpened.RulesUnavailable -> SiteAuditReportAsk.RulesUnavailable
            SiteAuditOpened.Gone, SiteAuditOpened.NotAllowed, SiteAuditOpened.NotRead -> SiteAuditReportAsk.Failed
        }
        return when (val made = sender.forReport(session, id) { File(folder(), "pdf-${UUID.randomUUID()}.photo") }) {
            SiteAuditForReport.Gone -> SiteAuditReportAsk.Failed
            SiteAuditForReport.RulesUnavailable -> SiteAuditReportAsk.RulesUnavailable
            is SiteAuditForReport.Ready -> SiteAuditReportAsk.Ready(made.audit, reportJob(shared, made.job))
        }
    }

    private suspend fun reportJob(shared: SessionDataViewModel, job: SiteAuditDraftJob): JsonObject? {
        val jobs = withTimeoutOrNull(JOB_LIMIT_MS) { sources.value[job.kind]?.create?.first { it is SiteState.Ready } } as? SiteState.Ready
        return jobs?.let { choice -> shared.engine.siteAuditJob(choice.value, job.id)?.let { choice.value.reportJobs[it.id] } }
    }

    fun retry(session: Session, id: String) = sender.retry(session, id)

    fun discard(session: Session, id: String, done: () -> Unit) {
        viewModelScope.launch {
            sender.discard(session, id)
            done()
        }
    }

    /** Photos picked and not kept yet (`cache/siteAudits`): out of the viewer folder, which is swept every hour. */
    fun folder(): File = File(context.cacheDir, "siteAudits").apply { mkdirs() }

    private companion object {
        const val JOB_LIMIT_MS = 10_000L
    }
}

/** What the create pages can ask for; the controller in the app, a recorder in screen tests. */
internal interface SiteAuditCreateActions {
    fun next()
    fun back(): Boolean
    fun edit(change: (SiteAuditDraft) -> SiteAuditDraft)
    fun newItem()
    fun openItem(id: String)
    fun editItem(change: (SiteAuditDraftItem) -> SiteAuditDraftItem)
    fun saveItem()
    fun closeItem()
    fun removeItem(id: String)

    /** Waits no longer for the open item's photo. */
    fun stopPhoto()

    /** Opens the kept draft without the photos still being added to it. */
    fun openWithoutPhotos()
    fun submit()
    fun photo(item: SiteAuditDraftItem): File?
}

/** The camera and the photo library. */
internal class SiteAuditPickers(val take: () -> Unit = {}, val library: () -> Unit = {}, val many: () -> Unit = {})

/** What a submitted audit's page offers. */
internal class SiteAuditSendActions(
    val retry: () -> Unit = {}, val discard: () -> Unit = {}, val open: () -> Unit = {}, val sharePdf: () -> Unit = {},
    /** "Some photos are missing": share the PDF as it is, or not. */
    val shareAnyway: () -> Unit = {}, val cancelShare: () -> Unit = {},
)

/** The most photos one Multi-add takes (iOS `maxSelectionCount: 20`). A phone without Android's photo picker lets any number be picked. */
internal const val MOST_PHOTOS_AT_ONCE = 20

/** "New site audit" (parity A53), from the hub, a job's "+ Add" or a kept draft; "Edit audit" for the saved audit [auditId]. */
@Composable
fun SiteAuditCreateScreen(
    viewModel: SiteAuditCreateViewModel,
    session: Session,
    shared: SessionDataViewModel,
    jobId: String?,
    kind: String?,
    draftId: String?,
    auditId: String?,
    onClose: () -> Unit,
    onOpenAudit: (audit: String, job: SiteAuditDraftJob) -> Unit,
) {
    val filled = rememberFilledForm { viewModel.filled() }
    val form = remember(viewModel) { viewModel.form(session, shared, jobId, kind, draftId, auditId, filled.take()) }
    val ui by form.ui.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val smallWorks by viewModel.smallWorks.collectAsStateWithLifecycle()
    val states by viewModel.states.collectAsStateWithLifecycle()
    val initials by viewModel.initials.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val noCamera = stringResource(R.string.pay_claims_no_camera)
    // The camera's file is kept across the activity being recreated while the camera is open.
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    // The item the camera or library was opened for: another one may be open by the time the photo is ready.
    var photoFor by rememberSaveable { mutableStateOf<String?>(null) }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val shot = cameraPath?.let(::File)
        val itemId = photoFor
        cameraPath = null
        if (shot == null) return@rememberLauncherForActivityResult
        if (!taken) {
            shot.delete()
            return@rememberLauncherForActivityResult
        }
        // Out of the viewer's swept folder; then checked, drawn again, and kept with the draft.
        form.cameraPhoto(itemId) {
            withContext(Dispatchers.IO) {
                if (shot.length() <= 0) null
                else File(viewModel.folder(), shot.name).takeIf { shot.renameTo(it) || runCatching { shot.copyTo(it, overwrite = true); shot.delete() }.isSuccess }
            }
        }
    }

    // The copy may outlast this page.
    val app = context.applicationContext

    /** Copies a picked photo out of the library; null (with the reason given to [refused]) when it could not be, or is too big. */
    suspend fun adopt(uri: Uri, unreadable: () -> Unit, refused: (String) -> Unit): UploadSource? {
        val picked = pickedFacts(app, uri)
        if (picked == null) {
            unreadable()
            return null
        }
        val size = picked.size
        if (size != null && !form.mayCopy(picked.name, picked.type, size, refused)) return null
        val copied = copyPicked(app, uri, viewModel::folder, "audit", picked.name)
        if (copied == null) unreadable()
        return copied?.let { UploadSource(it, picked.name, picked.type, photo = true) }
    }
    val library = rememberPhonePicker(ActivityResultContracts.PickVisualMedia()) { uri ->
        val itemId = photoFor
        if (uri != null) form.itemPhoto(itemId) { adopt(uri, { form.photoRefused(itemId) }, { form.photoRefused(itemId, it) }) }
    }
    val many = rememberPhonePicker(ActivityResultContracts.PickMultipleVisualMedia(MOST_PHOTOS_AT_ONCE)) { uris ->
        form.multiAdd(uris.map { uri -> suspend { adopt(uri, form::addRefused, form::addRefused) } }) { more ->
            context.resources.getQuantityString(R.plurals.variation_evidence_not_added, more, more)
        }
    }
    val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    val draft = ui.draft
    val maker by viewModel.report.collectAsStateWithLifecycle()
    val report by remember(maker) { maker?.ui ?: MutableStateFlow(SiteAuditReportUi()) }.collectAsStateWithLifecycle()
    // iOS "Submit & generate PDF": made at once, from the photos on the phone, while they upload; not once they have gone.
    // A changed audit is saved by then: from what the server has.
    val submitted = draft?.takeIf { !it.personal }?.id?.takeIf { ui.step == SiteAuditStep.Submitted && (!ui.sent || ui.opened != null) }
    LaunchedEffect(submitted, maker) {
        if (submitted != null && report == SiteAuditReportUi()) maker?.make { viewModel.forReport(session, shared, submitted, ui.opened) }
    }
    // iOS `ShareSheet(activityItems: [pdfURL])`: the drawn PDF, once.
    ShareOnceUnlocked(report.share) { file ->
        shareViewerFile(context, file, "application/pdf")
        maker?.shared()
    }
    BackHandler { if (!form.back()) onClose() }
    SiteAuditCreateContent(
        ui = ui,
        actions = form,
        onClose = onClose,
        projects = projects.asPage(),
        smallWorks = smallWorks.asPage(),
        pickers = SiteAuditPickers(
            take = {
                // The camera writes into the viewer folder (its FileProvider); the photo is moved out once taken.
                val file = File(File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER).apply { mkdirs() }, "audit-photo-${UUID.randomUUID()}.jpg")
                cameraPath = file.path
                photoFor = ui.item?.id
                try {
                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.viewerfiles", file))
                } catch (_: ActivityNotFoundException) {
                    cameraPath = null
                    form.photoRefused(photoFor, noCamera)
                }
            },
            library = {
                photoFor = ui.item?.id
                library.launch(images)
            },
            many = { many.launch(images) },
        ),
        sending = ui.sending(states),
        send = SiteAuditSendActions(
            retry = { draft?.let { viewModel.retry(session, it.id) } },
            discard = { draft?.let { viewModel.discard(session, it.id, onClose) } },
            open = { draft?.job?.let { onOpenAudit(draft.id, it) } },
            sharePdf = { draft?.let { maker?.shareMade { viewModel.forReport(session, shared, it.id, ui.opened) } } },
            shareAnyway = { maker?.shareAnyway() },
            cancelShare = { maker?.cancelShare() },
        ),
        report = report,
        initials = initials,
    )
}

@Composable
internal fun SiteAuditCreateContent(
    ui: SiteAuditCreateUi,
    actions: SiteAuditCreateActions,
    onClose: () -> Unit,
    projects: PageState<SiteAuditJobChoice> = PageState.Loading,
    smallWorks: PageState<SiteAuditJobChoice> = PageState.Loading,
    pickers: SiteAuditPickers = SiteAuditPickers(),
    sending: SiteAuditSendState? = null,
    send: SiteAuditSendActions = SiteAuditSendActions(),
    report: SiteAuditReportUi = SiteAuditReportUi(),
    initials: String = "",
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    // iOS starts on Active, and keeps what was chosen for as long as the audit is open (`selectedProjectFilter`).
    var jobTab by rememberSaveable { mutableStateOf("active") }
    val draft = ui.draft
    val item = ui.item
    when {
        draft == null -> PPPage(createTitle(ui), "siteAuditCreate", onClose) {
            if (ui.retry != null || ui.notice != null) lines(ui) else stateItems(PageState.Loading, "siteAuditCreate") { _: Unit -> }
            if (ui.opensAfterPhotos) item {
                WaitingLine(stringResource(R.string.site_audit_opens_after_photos), stringResource(R.string.site_audit_open_without_photos), "siteAuditCreate.photosComing", actions::openWithoutPhotos)
            }
        }
        ui.step == SiteAuditStep.Submitted -> SubmittedPage(draft, sending, send, report, changed = ui.opened != null, ui.dropped, onClose)
        else -> {
            val choosing = item == null && picking && !ui.jobLocked
            if (item != null) ItemPage(ui, item, actions, pickers)
            if (choosing) {
                BackHandler { picking = false }
                JobPickerPage(projects, smallWorks, jobTab, onTab = { jobTab = it }, onClose = { picking = false }) { job ->
                    actions.edit { it.copy(job = SiteAuditDraftJob(job.id, job.kind, job.jobNumber, job.siteName)) }
                    picking = false
                }
            }
            // iOS opens both as sheets: the step under them stays where it was scrolled to.
            PageUnderSheet(covered = item != null || choosing) {
                when (ui.step) {
                    SiteAuditStep.Details -> DetailsPage(ui, draft, actions, onClose) { picking = true }
                    SiteAuditStep.Items -> ItemsPage(ui, draft, actions, pickers)
                    else -> {
                        val kept = (if (draft.job?.kind == "smallWorks") smallWorks else projects) as? PageState.Ready
                        PreviewPage(ui, draft, actions, initials, client = draft.job?.let { kept?.value?.reportJobs?.get(it.id)?.text("clientName") })
                    }
                }
            }
        }
    }
}

@Composable
private fun createTitle(ui: SiteAuditCreateUi) = stringResource(if (ui.changing) R.string.site_audit_change_title else R.string.site_audit_create_title)

/** The bar's "Next", "Preview", "Save" (iOS `SiteAuditToolbarPill`). */
@Composable
internal fun BarPill(text: String, tag: String, enabled: Boolean = true, label: String? = null, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(tag).then(if (label == null) Modifier else Modifier.semantics { contentDescription = label })) {
        Text(text, color = if (enabled) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold, modifier = if (label == null) Modifier else Modifier.spokenByItsRow())
    }
}

/** What the page waits for, and the way to wait no longer: a photo out of the cloud may never come. */
@Composable
private fun WaitingLine(text: String, stop: String, tag: String, onStop: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { AuditLine(text, tag, PPInk.Ink2) }
        TextButton(onClick = onStop, modifier = Modifier.testTag("$tag.stop")) { Text(stop) }
    }
}

/** What stops the page, under its content: a photo, the phone, or the rulebook. */
private fun LazyListScope.lines(ui: SiteAuditCreateUi) = item { Column { StopLines(ui) } }

@Composable
private fun StopLines(ui: SiteAuditCreateUi) {
    (if (ui.item != null) ui.photoError else ui.addError)?.let { AuditLine(it, "siteAuditCreate.photoError", PPInk.Red) }
    ui.retry?.let { retry ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.engine_failed), color = PPInk.Ink2, modifier = Modifier.weight(1f).testTag("siteAuditCreate.rulesUnavailable"))
            TextButton(onClick = retry, modifier = Modifier.testTag("siteAuditCreate.retryRules")) { Text(stringResource(R.string.try_again)) }
        }
    }
    when (val notice = ui.notice) {
        is SiteAuditNotice.Text -> AuditLine(notice.message, "siteAuditCreate.notice", PPInk.Red)
        SiteAuditNotice.NotAllowed -> AuditLine(stringResource(R.string.personal_audit_cannot_save), "siteAuditCreate.notice", PPInk.Red)
        SiteAuditNotice.NotKept -> AuditLine(stringResource(R.string.site_audit_not_kept), "siteAuditCreate.notice", PPInk.Red)
        is SiteAuditNotice.NotSaved -> {
            AuditLine(stringResource(R.string.personal_audit_failed), "siteAuditCreate.notice", PPInk.Red)
            notice.message?.let { AuditLine(stringResource(R.string.site_audit_last_error, it), "siteAuditCreate.error", PPInk.Red) }
        }
        is SiteAuditNotice.NotOpened -> AuditLine(stringResource(if (notice.gone) R.string.site_audit_not_found else R.string.site_audit_not_read), "siteAuditCreate.notice", PPInk.Red)
        null -> Unit
    }
}

// MARK: - Details (iOS SiteAuditDetailsStepView)

/** The four types, one chosen (iOS `SiteAuditTypeTile`); also on the personal audit's form. */
@Composable
internal fun SiteAuditTypeTiles(types: List<String>, chosen: String, tag: String, enabled: Boolean = true, onPick: (String) -> Unit) {
    val across = if (LocalDensity.current.fontScale <= SIDE_BY_SIDE_MAX_SCALE) 2 else 1
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        types.chunked(across).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { type -> SiteAuditTypeTile(type, type == chosen, "$tag.$type", enabled, Modifier.weight(1f).fillMaxHeight()) { onPick(type) } }
                repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** One type: its tile, its name and what it is for; the chosen one tinted with an edge of its colour. */
@Composable
private fun SiteAuditTypeTile(type: String, on: Boolean, tag: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val (colour, tint) = auditTypeColour(type)
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.clip(shape).background(if (on) tint else PPInk.Card).border(1.5.dp, if (on) colour else Color.Transparent, shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick).semantics { selected = on }.padding(12.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AuditTypeTile(type, 31.dp)
        Text(type, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (on) PPInk.textFor(colour) else PPInk.Ink)
        auditTypeNote(type)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = if (on) PPInk.textFor(colour) else PPInk.Ink2) }
    }
}

/** iOS `SiteAuditTypeStyle.subtitle`; a type this app does not know has none. */
private fun auditTypeNote(type: String): Int? = when (type.lowercase()) {
    "pre-start", "prestart" -> R.string.site_audit_type_pre_start
    "general" -> R.string.site_audit_type_general
    "variations" -> R.string.site_audit_type_variations
    "snags" -> R.string.site_audit_type_snags
    else -> null
}

/** Two buttons share a row: with an icon each, Material's own 24 at the sides would break "Choose photo" on a small phone. */
internal val IconButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/** The small icon before a button's words. */
@Composable
internal fun ButtonIcon(icon: ImageVector, tag: String = "") {
    // With very large text the words need its room.
    if (LocalDensity.current.fontScale > SIDE_BY_SIDE_MAX_SCALE) return
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp).then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag)))
    Spacer(Modifier.width(6.dp))
}

@Composable
private fun DetailsPage(ui: SiteAuditCreateUi, draft: SiteAuditDraft, actions: SiteAuditCreateActions, onClose: () -> Unit, onPickJob: () -> Unit) {
    PPPage(
        title = createTitle(ui), tag = "siteAuditCreate", onBack = onClose, barStays = true,
        actions = { BarPill(stringResource(R.string.site_audit_next), "siteAuditCreate.next", ui.canGoToItems, onClick = actions::next) },
    ) {
        item { SectionTitle(stringResource(R.string.site_audit_type)) }
        item { SiteAuditTypeTiles(ui.types, draft.type, "siteAuditCreate.type") { type -> actions.edit { it.copy(type = type) } } }
        item { SectionTitle(stringResource(R.string.site_audit_details)) }
        item {
            PPCard(radius = 20.dp, tag = "siteAuditCreate.details") {
                Column(Modifier.padding(vertical = 6.dp)) {
                    val job = draft.job
                    val name = job?.let { jobLine(it.jobNumber, it.siteName) }
                    AuditIconRow(Icons.Rounded.Folder, PPInk.Green) {
                        if (ui.jobLocked) {
                            LabelledValue(stringResource(kindName(job?.kind.orEmpty())), name.orEmpty(), "siteAuditCreate.job")
                        } else {
                            Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onPickJob).padding(horizontal = 16.dp, vertical = 8.dp).testTag("siteAuditCreate.job")) {
                                Text(stringResource(R.string.site_audit_job_field), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                                Text(
                                    if (name == null) stringResource(R.string.site_audit_job_pick) else "${stringResource(kindName(job.kind))} · $name",
                                    color = if (name == null) PPColor.Brand else PPInk.Ink, fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    AuditIconRow(Icons.Rounded.Edit, PPInk.Blue) { AuditField(ui.labels["customTitle"].orEmpty(), draft.customTitle, stringResource(R.string.personal_audit_title_hint), ui.counters["customTitle"], "siteAuditCreate.customTitle", true) { text -> actions.edit { it.copy(customTitle = text) } } }
                    AuditIconRow(Icons.Rounded.Person, AuditRowPink) {
                        // `siteAuditEditFields` leaves the author of a saved audit alone.
                        if (ui.opened != null) LabelledValue(stringResource(R.string.site_audit_author), draft.authorName, "siteAuditCreate.author")
                        else AuditField(stringResource(R.string.site_audit_author), draft.authorName, null, null, "siteAuditCreate.author", true) { text -> actions.edit { it.copy(authorName = text) } }
                    }
                    AuditIconRow(Icons.Rounded.CalendarToday, PPInk.Violet) { AuditDayField(stringResource(R.string.site_audit_date), draft.date, ui.dateText, "siteAuditCreate.date", true) { day -> actions.edit { it.copy(date = day) } } }
                }
            }
        }
        // iOS shows this only to who may turn it off (`canManageSiteAuditOperativeVisibility`).
        if (ui.mayHide) {
            item { SectionTitle(stringResource(R.string.site_audit_visibility)) }
            item {
                PPCard(radius = 20.dp, tag = "siteAuditCreate.visibility") {
                    AuditIconRow(Icons.Rounded.Visibility, PPInk.Green) {
                        Row(
                            Modifier.fillMaxWidth().toggleable(value = draft.visibleToOperatives, role = Role.Switch) { on -> actions.edit { it.copy(visibleToOperatives = on) } }
                                .padding(horizontal = 16.dp, vertical = 12.dp).testTag("siteAuditCreate.visible"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.site_audit_visible), color = PPInk.Ink)
                                Text(stringResource(R.string.site_audit_visible_note), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                            }
                            PPSwitch(checked = draft.visibleToOperatives, onCheckedChange = null)
                        }
                    }
                }
            }
        }
        lines(ui)
    }
}

private fun kindName(kind: String) = if (kind == "smallWorks") R.string.site_audit_small_works else R.string.site_audit_project

// MARK: - The job (iOS SiteAuditProjectPickerView)

@Composable
internal fun JobPickerPage(
    projects: PageState<SiteAuditJobChoice>,
    smallWorks: PageState<SiteAuditJobChoice>,
    tab: String,
    onTab: (String) -> Unit,
    onClose: () -> Unit,
    pageTag: String = "siteAuditJob",
    onPick: (SiteAuditJob) -> Unit,
) {
    var small by rememberSaveable { mutableStateOf(false) }
    PPPage(title = stringResource(if (small) R.string.site_audit_small_works else R.string.site_audit_projects), tag = pageTag, onBack = onClose) {
        item {
            Chips {
                Chip(stringResource(R.string.site_audit_projects), !small, "$pageTag.projects") { small = false }
                Chip(stringResource(R.string.site_audit_small_works), small, "$pageTag.smallWorks") { small = true }
            }
        }
        item { Chips { JOB_TABS.forEach { (id, name) -> Chip(stringResource(name), tab == id, "$pageTag.tab.$id") { onTab(id) } } } }
        stateItems(if (small) smallWorks else projects, pageTag) { choice ->
            val jobs = if (tab == ALL_JOBS) choice.jobs else choice.jobs.filter { it.id in choice.tabs[tab].orEmpty() }
            if (jobs.isEmpty()) item {
                UnavailableNotice(
                    Icons.Rounded.FolderOpen, stringResource(if (small) R.string.site_audit_no_small_works else R.string.site_audit_no_projects), "$pageTag.empty",
                    // iOS names the chosen filter: "Nothing is upcoming in this list. Try another filter."
                    detail = stringResource(R.string.site_audit_no_jobs_in_filter, stringResource(JOB_TABS.first { it.first == tab }.second).lowercase()),
                )
            }
            else itemsIndexed(jobs, key = { index, job -> "$index-${job.id}" }) { _, job ->
                PPCard {
                    MenuRow(
                        jobLine(job.jobNumber, job.siteName), if (small) Icons.Rounded.Construction else Icons.Rounded.Folder, "$pageTag.row.${job.id}",
                        onClick = { onPick(job) }, subtitle = job.address, family = if (small) PPFamily.Trade else PPFamily.Sites, titleWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

internal const val ALL_JOBS = "all"

/** `worksInTab`'s chips in iOS's order (`SiteAuditProjectFilter`). */
internal val JOB_TABS = listOf(ALL_JOBS to R.string.works_all, "active" to R.string.works_active, "upcoming" to R.string.works_upcoming, "completed" to R.string.works_completed)

/** A row of chips that scrolls sideways. */
@Composable
internal fun Chips(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
internal fun Chip(text: String, chosen: Boolean, tag: String, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = if (chosen) Color.White else PPInk.Ink,
        modifier = Modifier.clip(CircleShape).background(if (chosen) PPInk.BrandFill else PPInk.Card).border(1.dp, if (chosen) PPInk.BrandFill else PPInk.Line, CircleShape)
            .clickable(role = Role.Tab, onClick = onClick).semantics { selected = chosen }.padding(horizontal = 15.dp, vertical = 14.dp).testTag(tag),
    )
}

// MARK: - Items (iOS SiteAuditItemsStepView)

@Composable
private fun ItemsPage(ui: SiteAuditCreateUi, draft: SiteAuditDraft, actions: SiteAuditCreateActions, pickers: SiteAuditPickers) {
    // A saved audit's Save is in the bar: what stopped it stays in sight under the items. A new one says it over Submit, a step on.
    val stopped = ui.opened != null && (ui.addError != null || ui.retry != null || ui.notice != null)
    SaidUnderThePage(if (stopped) ({ Column { StopLines(ui) } }) else null) { ItemsList(ui, draft, actions, pickers, saysWhatStops = !stopped) }
}

@Composable
private fun ItemsList(ui: SiteAuditCreateUi, draft: SiteAuditDraft, actions: SiteAuditCreateActions, pickers: SiteAuditPickers, saysWhatStops: Boolean) {
    val rows = ui.rows
    PPPage(
        title = stringResource(R.string.site_audits_chip, stringResource(R.string.site_audit_items), rows.size), tag = "siteAuditItems", onBack = { actions.back() }, barStays = true,
        // iOS: "General ›" in small letters over "Items · 3".
        inlineOver = "${draft.type} ›",
        actions = {
            // iOS: a saved audit has no preview step, so Save is here.
            if (ui.opened != null) BarPill(stringResource(if (ui.submitting) R.string.own_saving else R.string.site_audit_save_item), "siteAuditItems.save", ui.canSubmit, onClick = actions::submit)
            else BarPill(stringResource(R.string.site_audit_preview), "siteAuditItems.preview", ui.canPreview, onClick = actions::next)
        },
    ) {
        item {
            PPCard(radius = 20.dp, tag = "siteAuditItems.audit") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    AuditTypeTile(draft.type, 31.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            // iOS `SiteAuditItemsStepView`: "General · J-1 High Street", no dot between the number and the name.
                            listOfNotNull(draft.type, draft.job?.let { listOf(it.jobNumber, it.siteName).filter(String::isNotBlank).joinToString(" ") }).joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                        )
                        Text(
                            if (rows.isEmpty() && ui.opened == null) stringResource(R.string.site_audit_started_by, draft.authorName)
                            else stringResource(if (ui.opened == null) R.string.site_audit_saved_here else R.string.site_audit_not_saved_yet, pluralStringResource(R.plurals.site_audit_item_total, rows.size, rows.size)),
                            style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("siteAuditItems.count"),
                        )
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = actions::newItem, enabled = !ui.submitting, contentPadding = IconButtonPadding, modifier = Modifier.weight(1f).testTag("siteAuditItems.add")) { ButtonIcon(Icons.Rounded.Add); Text(stringResource(R.string.site_audit_add_item)) }
                OutlinedButton(onClick = pickers.many, enabled = !ui.submitting, contentPadding = IconButtonPadding, modifier = Modifier.weight(1f).testTag("siteAuditItems.multiAdd")) { ButtonIcon(Icons.Rounded.PhotoLibrary); Text(stringResource(R.string.site_audit_multi_add)) }
            }
        }
        if (ui.adding > 0) item { AuditLine(pluralStringResource(R.plurals.site_audit_loading_photos, ui.adding, ui.adding), "siteAuditItems.loading", PPInk.Ink2) }
        if (saysWhatStops) lines(ui)
        if (rows.isEmpty()) {
            item {
                // iOS `emptyState` (SiteAuditRevampViews.swift:550–564): on the page itself, not in a card.
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp).testTag("siteAuditItems.empty"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.testTag("siteAuditItems.empty.icon").padding(bottom = 8.dp), contentAlignment = Alignment.BottomEnd) {
                        IconTile(Icons.Rounded.PhotoLibrary, PPFamily.Plan, size = 56.dp, lifted = true)
                        PlusBadge()
                    }
                    Text(stringResource(R.string.site_audit_no_items), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
                    Text(stringResource(R.string.site_audit_no_items_note), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                    // iOS's Tip (:565–578). The PDF prints each photo's `siteAuditItemTakenMs`.
                    Row(
                        Modifier.fillMaxWidth().background(PPInk.Card, RoundedCornerShape(20.dp)).padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(13.dp),
                    ) {
                        Box(Modifier.testTag("siteAuditItems.tip")) { IconTile(Icons.Rounded.Lightbulb, PPFamily.Trade, size = 31.dp) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.site_audit_tip), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                            Text(stringResource(R.string.site_audit_tip_photos), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                        }
                    }
                }
            }
        } else {
            // What still stops Submit, in the rulebook's words (an item with no title after Multi-add).
            ui.problem?.takeIf { draft.items.isNotEmpty() }?.let { item { AuditLine(it, "siteAuditItems.problem", PPInk.Amber) } }
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                // iOS lists every photo picked at once; one still loading cannot be opened, only deleted, which lets the rest go on.
                val item = row.item ?: SiteAuditDraftItem(row.id, photo = "", fileName = "", takenAtMs = 0, place = 0, title = stringResource(R.string.site_audit_photo_item))
                val open = { actions.openItem(row.id) }
                ItemCard(index + 1, item, actions.photo(item), onClick = open.takeIf { row.item != null }, loading = row.item == null || ui.photoOnItsWay(item)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(onClick = { actions.removeItem(row.id) }, modifier = Modifier.testTag("siteAuditItems.row.${row.id}.delete")) {
                            Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.site_audit_delete_item, index + 1), tint = PPInk.RedText)
                        }
                        // iOS `line.3.horizontal` under the bin: a picture only, nothing to drag there either.
                        Icon(Icons.Rounded.Menu, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(15.dp).testTag("siteAuditItems.row.${row.id}.lines"))
                    }
                }
            }
        }
    }
}

/**
 * One photo. [preview]: as iOS's preview has it ("1 · Door", three lines of comments, no person); else as its items list ("#1 Door", two lines).
 * [loading]: a photo of Multi-add still on its way.
 */
@Composable
private fun ItemCard(number: Int, item: SiteAuditDraftItem, photo: File?, onClick: (() -> Unit)? = null, preview: Boolean = false, loading: Boolean = false, trailing: @Composable () -> Unit = {}) {
    PPCard(radius = 20.dp, tag = "siteAuditItems.row.${item.id}", onClick = onClick) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // iOS `SiteAuditBoundedThumbnail`, filled: 56 square with corners 10 on the items list, 70 with corners 12 on
            // the preview (SiteAuditRevampViews.swift:595, 827); tinted until there is a picture.
            Box(Modifier.size(if (preview) 70.dp else 56.dp).testTag("siteAuditItems.row.${item.id}.picture").clip(RoundedCornerShape(if (preview) 12.dp else 10.dp)).background(PPInk.BlueTint), contentAlignment = Alignment.Center) {
                photo?.let { PhotoPreview(it, "siteAuditItems.row.${item.id}.photo", Modifier.fillMaxSize(), ContentScale.Crop) }
                if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val words = if (preview) stringResource(R.string.site_audit_preview_item_number, number, item.title.ifBlank { stringResource(R.string.site_audit_untitled) })
                else stringResource(R.string.site_audit_item_number, number, item.title.ifBlank { stringResource(R.string.site_audit_untitled_item) })
                Text(
                    // iOS `SiteAuditDraftItemCard`: "#1" small and grey before the title, and one line; its preview's wraps.
                    if (preview) AnnotatedString(words) else buildAnnotatedString {
                        append(words)
                        addStyle(SpanStyle(color = PPInk.Ink2, fontSize = 13.sp), 0, words.indexOf(' '))
                    },
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                    maxLines = if (preview) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("siteAuditItems.row.${item.id}.title"),
                )
                if (item.comments.isNotBlank()) Text(item.comments, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = if (preview) 3 else 2, overflow = TextOverflow.Ellipsis)
                if (loading) SitePill(stringResource(R.string.site_audit_loading_photo), PPInk.Ink2, PPInk.Page, tag = "siteAuditItems.row.${item.id}.loading")
                if (!preview && item.assignee.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.Person, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(13.dp))
                    Text(item.assignee, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                }
            }
            trailing()
        }
    }
}

// MARK: - One item (iOS SiteAuditAddItemView)

@Composable
private fun ItemPage(ui: SiteAuditCreateUi, item: SiteAuditDraftItem, actions: SiteAuditCreateActions, pickers: SiteAuditPickers) {
    PPPage(
        title = stringResource(R.string.site_audit_new_item), tag = "siteAuditItem", onBack = null, barStays = true,
        leading = { BarPill(stringResource(R.string.cancel), "siteAuditItem.cancel", onClick = actions::closeItem) },
        // iOS: Save is in the bar, across from Cancel (SiteAuditView.swift:2019).
        actions = { BarPill(stringResource(R.string.site_audit_save_item), "siteAuditItem.save", ui.canSaveItem, onClick = actions::saveItem) },
    ) {
        val photo = actions.photo(item)
        // One photo at a time: with two on their way the slower one would win, not the one taken last.
        val mayPick = !ui.photoComing
        item { SectionTitle(stringResource(R.string.site_audit_photo)) }
        if (photo != null) item {
            PPCard {
                Box(Modifier.fillMaxWidth().padding(14.dp)) { PhotoPreview(photo, "siteAuditItem.photo") }
            }
        }
        // A saved audit's own photo, before it is here: it has one, so nothing asks for it.
        if (ui.photoOnItsWay(item)) item { AuditLine(stringResource(R.string.site_audit_loading_photo), "siteAuditItem.photoLoading", PPInk.Ink2) }
        if (ui.photoUnread(item)) item { AuditLine(stringResource(R.string.personal_audit_photo_failed), "siteAuditItem.photoUnread", PPInk.Red) }
        if (photo == null && item.imageUrl == null) item {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).aspectRatio(4f / 3f).clip(RoundedCornerShape(20.dp)).background(PPInk.BlueTint)
                    .clickable(enabled = mayPick, role = Role.Button, onClick = pickers.take).testTag("siteAuditItem.addPhoto"),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            ) {
                val ink = if (mayPick) PPInk.BlueText else PPInk.Ink2
                Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = ink, modifier = Modifier.size(26.dp))
                Text(stringResource(R.string.site_audit_add_photo), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = ink)
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = pickers.take, enabled = mayPick, contentPadding = IconButtonPadding, modifier = Modifier.weight(1f).testTag("siteAuditItem.take")) {
                    ButtonIcon(Icons.Rounded.CameraAlt)
                    // iOS says "Retake" before the first photo too (SiteAuditView.swift:1969).
                    Text(stringResource(R.string.site_audit_retake))
                }
                OutlinedButton(onClick = pickers.library, enabled = mayPick, contentPadding = IconButtonPadding, modifier = Modifier.weight(1f).testTag("siteAuditItem.library")) { ButtonIcon(Icons.Rounded.PhotoLibrary); Text(stringResource(R.string.site_audit_library)) }
            }
        }
        if (ui.photoComing) item { WaitingLine(stringResource(R.string.site_audit_preparing), stringResource(R.string.site_audit_stop_waiting), "siteAuditItem.photoComing", actions::stopPhoto) }
        lines(ui)
        item { SectionTitle(stringResource(R.string.site_audit_details)) }
        item {
            PPCard {
                Column(Modifier.padding(vertical = 6.dp)) {
                    ItemField(ui, "title", item.title, R.string.site_audit_item_title_hint) { text -> actions.editItem { it.copy(title = text) } }
                    ItemField(ui, "comments", item.comments, null, singleLine = false) { text -> actions.editItem { it.copy(comments = text) } }
                    ItemField(ui, "assignee", item.assignee, R.string.site_audit_item_assignee_hint) { text -> actions.editItem { it.copy(assignee = text) } }
                    ItemField(ui, "location", item.location, R.string.site_audit_item_location_hint) { text -> actions.editItem { it.copy(location = text) } }
                    ItemField(ui, "annotations", item.annotations, null, singleLine = false) { text -> actions.editItem { it.copy(annotations = text) } }
                }
            }
        }
    }
}

@Composable
private fun ItemField(ui: SiteAuditCreateUi, name: String, value: String, hint: Int?, singleLine: Boolean = true, onChange: (String) -> Unit) =
    AuditField(ui.labels[name].orEmpty(), value, hint?.let { stringResource(it) }, ui.counters[name], "siteAuditItem.field.$name", true, singleLine, clearable = true, required = name == "title", onChange = onChange)

// MARK: - Preview (iOS SiteAuditPreviewStepView)

@Composable
private fun PreviewPage(ui: SiteAuditCreateUi, draft: SiteAuditDraft, actions: SiteAuditCreateActions, initials: String, client: String?) {
    // iOS keeps Edit and Submit at the foot of the screen (SiteAuditRevampViews.swift:723).
    val footStays = keepsMoreThanTheBar()
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) {
            PPPage(title = stringResource(R.string.site_audit_preview_title), tag = "siteAuditPreview", onBack = { actions.back() }) {
                item { PreviewHero(draft, ui.dateText, initials) }
                item { SectionTitle(stringResource(R.string.site_audit_summary)) }
                item {
                    PPCard(radius = 20.dp, tag = "siteAuditPreview.summary") {
                        // iOS's word for whoever writes a job's audit; a personal one is anybody's.
                        SummaryLine(stringResource(R.string.site_audit_author), draft.authorName, "siteAuditPreview.author", stringResource(R.string.site_audit_author_manager).takeIf { !draft.personal })
                        if (!client.isNullOrBlank()) {
                            RowDivider(14.dp)
                            SummaryLine(stringResource(R.string.site_audit_client), client, "siteAuditPreview.client")
                        }
                        RowDivider(14.dp)
                        SummaryLine(
                            stringResource(R.string.site_audit_items), pluralStringResource(R.plurals.site_audit_photo_items, draft.items.size, draft.items.size),
                            "siteAuditPreview.items", stringResource(R.string.site_audit_items_ready), PPInk.GreenText,
                        )
                    }
                }
                item { SectionTitle(stringResource(R.string.site_audit_items), detail = draft.items.size.toString()) }
                itemsIndexed(draft.items, key = { _, item -> item.id }) { index, item -> ItemCard(index + 1, item, actions.photo(item), preview = true) }
                if (!footStays) item { Column { PreviewFoot(ui, actions) } }
            }
        }
        if (footStays) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(PPInk.Line))
            Column(Modifier.fillMaxWidth().background(PPInk.Card).clearOfTheSides().navigationBarsPadding()) { PreviewFoot(ui, actions) }
        }
    }
}

/**
 * iOS `previewHero`: a navy card with the audit's type and title and the company's [initials] in its corner, then its job and
 * day side by side (one under the other in large text).
 */
@Composable
private fun PreviewHero(draft: SiteAuditDraft, day: String, initials: String) {
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).ppNavyBackdrop().padding(18.dp).testTag("siteAuditPreview.hero"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NavyEyebrow(stringResource(R.string.site_audit_report))
                Text(draft.type, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, modifier = Modifier.spokenAsHeading().testTag("siteAuditPreview.type"))
                if (draft.customTitle.isNotBlank()) Text(draft.customTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPColor.OnNavySecondary)
            }
            if (initials.isNotEmpty()) CompanyMark(initials)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(PPColor.OnNavyStroke))
        val job = draft.job
        val facts = listOf(
            stringResource(kindName(job?.kind.orEmpty())) to job?.let { jobLine(it.jobNumber, it.siteName) }.orEmpty().ifEmpty { "—" },
            stringResource(R.string.site_audit_date) to day,
        )
        if (LocalDensity.current.fontScale <= SIDE_BY_SIDE_MAX_SCALE) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { facts.forEach { (name, value) -> HeroFact(name, value, Modifier.weight(1f)) } }
        } else facts.forEach { (name, value) -> HeroFact(name, value) }
    }
}

/** iOS `orgBadge` (SiteAuditRevampViews.swift:798): 46 by 40, corners 12, on the blue gradient. Its letters shrink until they are whole. */
@Composable
private fun CompanyMark(initials: String) {
    val shape = RoundedCornerShape(12.dp)
    val spoken = stringResource(R.string.org_initials, initials)
    Box(
        Modifier.size(46.dp, 40.dp).clip(shape).background(PPFamily.Plan.gradient).border(0.5.dp, PPColor.OnNavyStroke, shape).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        val size = if (initials.length >= 3) 10.sp else 11.sp
        Text(
            initials, fontSize = size, lineHeight = 1.2.em, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, autoSize = IosLineLimitShrink(size, minScale = 0.5f),
            modifier = Modifier.testTag("siteAuditPreview.initials").semantics { contentDescription = spoken },
        )
    }
}

@Composable
private fun HeroFact(name: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(name.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, color = PPColor.OnNavyCaption)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color.White)
    }
}

/** iOS `summaryRow`: the label over its value, and a small capsule at the right. */
@Composable
private fun SummaryLine(label: String, value: String, tag: String, pill: String? = null, pillColour: Color = PPInk.Ink2) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).semantics(mergeDescendants = true) {}.testTag(tag).padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
        }
        if (pill != null) Pill(pill, pillColour, shape = CircleShape)
    }
}

/** What stops the audit from being sent, then Edit and Submit: together, so a grey Submit always has its reason beside it. */
@Composable
private fun PreviewFoot(ui: SiteAuditCreateUi, actions: SiteAuditCreateActions) {
    ui.problem?.let { AuditLine(it, "siteAuditPreview.problem", PPInk.Amber) }
    StopLines(ui)
    val edit: @Composable (Modifier) -> Unit = {
        OutlinedButton(onClick = { actions.back() }, enabled = !ui.submitting, modifier = it.testTag("siteAuditPreview.edit")) {
            ButtonIcon(Icons.Rounded.Edit)
            Text(stringResource(R.string.site_audit_edit))
        }
    }
    val submit: @Composable (Modifier) -> Unit = {
        Button(onClick = actions::submit, enabled = ui.canSubmit, contentPadding = IconButtonPadding, modifier = it.testTag("siteAuditPreview.submit")) {
            // iOS `arrow.up.circle.fill` (SiteAuditRevampViews.swift:738).
            ButtonIcon(Icons.Rounded.ArrowCircleUp, "siteAuditPreview.submit.icon")
            Text(stringResource(if (ui.submitting) R.string.site_audit_working else R.string.site_audit_submit), textAlign = TextAlign.Center)
        }
    }
    if (LocalDensity.current.fontScale <= SIDE_BY_SIDE_MAX_SCALE) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            edit(Modifier.weight(1f))
            submit(Modifier.weight(1.6f))
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            submit(Modifier.fillMaxWidth())
            edit(Modifier.fillMaxWidth())
        }
    }
}

/** iOS `PPPlusBadge` (PPIconTile.swift:51): a small plus on a card-coloured circle, over an icon tile's corner. */
@Composable
private fun PlusBadge() {
    Box(
        Modifier.offset(4.dp, 4.dp).size(16.dp).background(PPInk.Card, CircleShape).border(0.5.dp, PPInk.Line, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.Add, contentDescription = null, tint = PPInk.Ink, modifier = Modifier.size(11.dp)) }
}

// MARK: - Submitted (iOS SiteAuditSubmitSuccessView)

/** Where a submitted audit is, in one line. Null [state]: it waits its turn. */
@Composable
internal fun siteAuditSendText(state: SiteAuditSendState?): String = when (state) {
    // iOS `SiteAuditUploadState.uploading`: its photos and the save.
    is SiteAuditSendState.Uploading, SiteAuditSendState.Saving -> stringResource(R.string.site_audit_uploading)
    is SiteAuditSendState.NotSent -> stringResource(R.string.site_audit_not_uploaded)
    SiteAuditSendState.Saved -> stringResource(R.string.site_audit_saved)
    SiteAuditSendState.Waiting, null -> stringResource(R.string.site_audit_waiting)
}

@Composable
private fun SubmittedPage(draft: SiteAuditDraft, state: SiteAuditSendState?, send: SiteAuditSendActions, report: SiteAuditReportUi, changed: Boolean, dropped: String?, onDone: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val saved = state == SiteAuditSendState.Saved
    val busy = state is SiteAuditSendState.Uploading || state == SiteAuditSendState.Saving
    val sent = if (changed) stringResource(R.string.site_audit_changes_saved) else siteAuditSendText(state)
    // iOS "Saved · PDF ready", "Changes saved · PDF ready".
    val words = if ((saved || changed) && report.made != null && report.notice == null && !report.preparing) stringResource(R.string.site_audit_pdf_ready, sent) else sent
    PPPage(
        title = stringResource(if (changed) R.string.site_audit_changed else R.string.site_audit_submitted), tag = "siteAuditSubmitted", onBack = onDone,
        subtitle = draft.job?.let { jobLine(it.jobNumber, it.siteName) },
    ) {
        item {
            // iOS's big icon over the words: a tick once it is saved, a cloud until then (SiteAuditView.swift:1657).
            Box(Modifier.fillMaxWidth().testTag("siteAuditSubmitted.icon").padding(top = 28.dp, bottom = 14.dp), contentAlignment = Alignment.Center) {
                IconTile(if (saved) Icons.Rounded.Check else Icons.Rounded.CloudUpload, PPFamily.Sites, size = 78.dp, lifted = true)
            }
        }
        item {
            PPCard(tag = "siteAuditSubmitted.status") {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(words, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("siteAuditSubmitted.text"))
                    }
                    if (state is SiteAuditSendState.NotSent) {
                        val why = if (state.rulesUnavailable) stringResource(R.string.engine_failed) else state.message?.let { stringResource(R.string.site_audit_last_error, it) }
                        if (why != null) Text(why, style = MaterialTheme.typography.bodyMedium, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("siteAuditSubmitted.error"))
                    }
                    if (dropped != null) Text(dropped, style = MaterialTheme.typography.bodyMedium, color = PPInk.RedText, modifier = Modifier.testTag("siteAuditSubmitted.dropped"))
                    if (!changed && (!saved || report.made == null) && !(saved && draft.personal)) Text(stringResource(if (saved) R.string.site_audit_open_note else R.string.site_audit_kept_note), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                }
            }
        }
        report.made?.let { file -> item { ReportFileCard(file, report.madeItems ?: draft.items.size) } }
        item {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Once it is saved and its photos have left the phone, a PDF that was not made here is shared from the audit's page.
                if (!draft.personal && (changed || !saved || report.made != null || report.preparing)) SharePdfButton(report, if (changed) R.string.hsp_failed else R.string.site_audit_pdf_failed, send.sharePdf)
                // iOS `ShareLink`: the same sheet as "Share PDF", where the phone offers to keep the file.
                if (report.made != null) OutlinedButton(onClick = send.sharePdf, enabled = !report.preparing, modifier = Modifier.fillMaxWidth().testTag("siteAuditSubmitted.download")) { Text(stringResource(R.string.site_audit_download)) }
                // Done goes back to the changed audit's own page.
                // A personal one is under Site audits > Personal, with its PDF.
                if (saved && !changed && !draft.personal) Button(onClick = send.open, modifier = Modifier.fillMaxWidth().testTag("siteAuditSubmitted.open")) { Text(stringResource(R.string.site_audit_open)) }
                if (state is SiteAuditSendState.NotSent) {
                    Button(onClick = send.retry, modifier = Modifier.fillMaxWidth().testTag("siteAuditSubmitted.retry")) { Text(stringResource(R.string.site_audit_retry_upload)) }
                }
                OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth().testTag("siteAuditSubmitted.done")) { Text(stringResource(R.string.done)) }
                if (!saved && !busy) TextButton(onClick = { asking = true }, modifier = Modifier.fillMaxWidth().testTag("siteAuditSubmitted.discard")) {
                    Text(stringResource(R.string.site_audit_discard), color = PPInk.RedText)
                }
                if (!changed && !draft.personal) Text(
                    stringResource(R.string.site_audit_done_note), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("siteAuditSubmitted.doneNote"),
                )
            }
        }
    }
    if (asking) SiteAuditDeleteQuestion(submitted = true, onCancel = { asking = false }) {
        asking = false
        send.discard()
    }
    report.missingPhotos?.let { MissingPhotosQuestion(it, send.shareAnyway, send.cancelShare) }
}

/** The PDF made of a submitted audit: its name, how many items and its size (iOS `SiteAuditSubmitSuccessView`). */
@Composable
private fun ReportFileCard(file: File, items: Int) {
    val size = remember(file) { fileSizeText(file.length()) }
    PPCard(radius = 20.dp, tag = "siteAuditSubmitted.pdf") {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, tint = PPInk.RedText, modifier = Modifier.size(32.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(file.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(pluralStringResource(R.plurals.site_audit_item_total, items, items), size).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag("siteAuditSubmitted.pdf.size"),
                )
            }
        }
    }
}

/** A file's size as iOS writes it on this page ("240KB", "1.4MB"); empty for none. */
internal fun fileSizeText(bytes: Long): String {
    val kb = bytes / 1024.0
    return when {
        bytes <= 0 -> ""
        kb < 1024 -> String.format(Locale.UK, "%.0fKB", kb)
        else -> String.format(Locale.UK, "%.1fMB", kb / 1024.0)
    }
}

@Composable
private fun SharePdfButton(report: SiteAuditReportUi, failed: Int, onShare: () -> Unit) {
    Button(onClick = onShare, enabled = !report.preparing, modifier = Modifier.fillMaxWidth().testTag("siteAuditSubmitted.share")) {
        Icon(Icons.Rounded.IosShare, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (report.preparing) R.string.site_audit_preparing else R.string.personal_audit_share_pdf))
    }
    when (val notice = report.notice) {
        is SiteAuditReportNotice.RulesUnavailable -> RulesUnavailableRow("siteAuditSubmitted.share", onRetry = notice.retry, modifier = Modifier, style = MaterialTheme.typography.bodyMedium)
        SiteAuditReportNotice.Failed -> Text(stringResource(failed), color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.spokenWhenItAppears().testTag("siteAuditSubmitted.share.failed"))
        null -> Unit
    }
}

/** "Delete this draft?", or for a [submitted] audit that was not saved "Discard this audit?". */
@Composable
internal fun SiteAuditDeleteQuestion(submitted: Boolean, onCancel: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(if (submitted) R.string.site_audit_discard_question else R.string.site_audit_delete_draft_question)) },
        text = { Text(stringResource(if (submitted) R.string.site_audit_discard_body else R.string.site_audit_delete_draft_body)) },
        confirmButton = {
            TextButton(onClick = onDelete, modifier = Modifier.testTag("siteAudit.delete.confirm")) {
                Text(stringResource(if (submitted) R.string.site_audit_discard else R.string.site_audit_delete_draft), color = PPInk.RedText)
            }
        },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.testTag("siteAudit.delete.cancel")) { Text(stringResource(R.string.cancel)) } },
    )
}
