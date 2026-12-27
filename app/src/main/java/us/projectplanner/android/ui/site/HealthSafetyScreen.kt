package us.projectplanner.android.ui.site

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LibraryBooks
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.HealthSafetyData
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HealthSafetyUploads
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsNewDocument
import us.projectplanner.android.data.HsOtherView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.IssueRemoveOutcome
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.PendingSignature
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignaturePictureRead
import us.projectplanner.android.data.SignaturePictures
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.ToolboxIssueData
import us.projectplanner.android.data.ToolboxIssuer
import us.projectplanner.android.data.ToolboxJob
import us.projectplanner.android.data.ToolboxRecipientRemover
import us.projectplanner.android.data.ToolboxRemindOutcome
import us.projectplanner.android.data.ToolboxRemindRequest
import us.projectplanner.android.data.ToolboxReminderSender
import us.projectplanner.android.data.ToolboxSignOutcome
import us.projectplanner.android.data.ToolboxSignRequest
import us.projectplanner.android.data.ToolboxSigner
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.keptWhileReadAgain
import us.projectplanner.android.rulebook.RamsSignatureCopy
import us.projectplanner.android.rulebook.fileNameSafeText
import us.projectplanner.android.rulebook.fileNameWithin
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPInkLight
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.StartTitleStyle
import us.projectplanner.android.ui.components.StatusPill
import us.projectplanner.android.ui.components.TitleTileIcon
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.viewer.FileShareOutcome
import us.projectplanner.android.ui.viewer.FileShares
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.ui.filereport.FileReportDialog
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportTarget
import us.projectplanner.android.ui.filereport.rememberFileReports
import us.projectplanner.android.ui.filereport.reportableClickable
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.pickedFacts
import us.projectplanner.android.ui.files.rememberOnceTrue
import us.projectplanner.android.ui.files.whileWanted
import us.projectplanner.android.ui.orgsettings.PhoneLogoRedraw
import java.io.File
import javax.inject.Inject

/** A job's health & safety records, live ([HealthSafetyData]), and the person's toolbox signatures ([ToolboxSigner]). One per page. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HealthSafetyViewModel @Inject constructor(
    private val signer: ToolboxSigner,
    private val issuer: ToolboxIssuer,
    private val reminders: ToolboxReminderSender,
    private val reader: DocumentReader,
    private val uploads: HealthSafetyUploads,
    private val recipients: ToolboxRecipientRemover,
    private val files: StoredFileFetcher,
    private val sends: PageSends,
    @ApplicationContext private val context: Context,
) : ViewModel(), StartsAgain {
    private val data = MutableStateFlow<HealthSafetyData?>(null)

    /** The last signature's outcome the page still has to word (an alert); null when there is nothing to say. */
    private val _signOutcome = MutableStateFlow<ToolboxSignOutcome?>(null)
    val signOutcome: StateFlow<ToolboxSignOutcome?> = _signOutcome

    /**
     * iOS `signTalk` from `HSSignTalkView`'s Submit. The sign page stays open until the signature is kept ([TalkSigning]); the
     * outcome plays its feedback and, when it was not saved, is shown in the page's alert. Saved and kept-for-sync show nothing
     * more: the live page shows the signature.
     */
    val signing = TalkSigning(viewModelScope, signer::sign) { _signOutcome.value = it }

    /** The person's own rows on [issue] signed with [imageBase64]. */
    fun sign(session: Session, jobId: String, kind: String, issue: HsIssueView, imageBase64: String) {
        signing.submit(session, signRequest(jobId, kind, issue, imageBase64) ?: return)
    }

    /** The last removal the page still has to word (an alert); null when there is nothing to say. */
    private val _removeOutcome = MutableStateFlow<IssueRemoveOutcome?>(null)
    val removeOutcome: StateFlow<IssueRemoveOutcome?> = _removeOutcome

    /**
     * iOS `HSTrackIssueView`'s Remove → `removeIssue`: [issue] and its signatures leave the job's H&S document
     * ([ToolboxSigner.removeIssue], which runs to the end once started), once the page has asked. It has already closed (iOS
     * dismisses on Remove); the outcome plays its feedback and, when it was not saved or removed nothing, is shown in the page's
     * alert ([removeOutcomeToWord]).
     */
    fun removeIssue(session: Session, jobId: String, kind: String, issue: HsIssueView) {
        viewModelScope.launch {
            val outcome = signer.removeIssue(session, jobId, kind == "smallWorks", issue.id)
            Feedback.saved(FeedbackOutcomes.issueRemove(outcome))
            removeOutcomeToWord(outcome)?.let { _removeOutcome.value = it }
        }
    }

    fun dismissRemoveOutcome() {
        _removeOutcome.value = null
    }

    private val _takingOff = MutableStateFlow<Set<Pair<String, String>>>(emptySet())

    /** The people being taken off a scheduled talk (issue to person): a second press does nothing. */
    val takingOff: StateFlow<Set<Pair<String, String>>> = _takingOff

    /**
     * iOS `HSScheduledTalkDetailView`'s red cross → `removeRecipient`: [userId] leaves the talk still waiting for its
     * time ([ToolboxRecipientRemover]), once the page has asked. The page stays open; a change that was not
     * saved is shown in the same alert as Remove ([removeOutcomeToWord]).
     */
    fun takeOff(session: Session, jobId: String, kind: String, issue: HsIssueView, userId: String) {
        val key = issue.id to userId
        if (key in _takingOff.value) return
        _takingOff.update { it + key }
        viewModelScope.launch {
            try {
                val outcome = recipients.remove(session, jobId, kind == "smallWorks", issue.id, userId)
                Feedback.saved(FeedbackOutcomes.issueRemove(outcome))
                removeOutcomeToWord(outcome)?.let { _removeOutcome.value = it }
                // The cross stays off until the live page no longer lists the person (a moment after the save).
                if (outcome == IssueRemoveOutcome.Saved) withTimeoutOrNull(5_000) { state.first { !it.lists(issue.id, userId) } }
            } finally {
                _takingOff.update { it - key }
            }
        }
    }

    private fun SiteState<HealthSafetyPage>.lists(issueId: String, userId: String): Boolean =
        (this as? SiteState.Ready)?.value?.scheduled?.talks?.any { talk -> talk.issue.id == issueId && talk.issue.signers.any { it.userId == userId } } == true

    private val _reminding = MutableStateFlow(false)

    /** A reminder is being sent: a second press does nothing. */
    val reminding: StateFlow<Boolean> = _reminding

    /** The last reminder's outcome the page still has to word (an alert); null when there is nothing to say. */
    private val _remindOutcome = MutableStateFlow<ToolboxRemindOutcome?>(null)
    val remindOutcome: StateFlow<ToolboxRemindOutcome?> = _remindOutcome

    /**
     * iOS `HSTrackIssueView`'s Remind pending → `sendReminder`: everybody still to sign [issue] is asked again
     * ([ToolboxReminderSender], which runs to the end once started). The page stays open; every outcome is worded, as
     * iOS's alert ([RemindOutcomeAlert]).
     */
    fun remind(session: Session, shared: SessionDataViewModel, jobId: String, kind: String, issue: HsIssueView) {
        if (!_reminding.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                val outcome = when (val users = shared.organization(session).users.first { it is Live.Rows || it is Live.RulesUnavailable }) {
                    is Live.Rows -> reminders.remind(session, ToolboxRemindRequest(jobId, kind == "smallWorks", issue.id, users.items))
                    else -> ToolboxRemindOutcome.RulesUnavailable
                }
                Feedback.saved(FeedbackOutcomes.toolboxRemind(outcome))
                _remindOutcome.value = outcome
            } finally {
                _reminding.value = false
            }
        }
    }

    fun dismissRemindOutcome() {
        _remindOutcome.value = null
    }

    /** The signatures this phone has sent and the server has not confirmed ([ToolboxSigner.unconfirmed]). */
    val unconfirmed = signer.unconfirmed

    fun dismissSignOutcome() {
        _signOutcome.value = null
    }

    val state: StateFlow<SiteState<HealthSafetyPage>> = data
        .flatMapLatest { it?.page?.keptWhileReadAgain() ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    private val _search = MutableStateFlow<HealthSafetySearch?>(null)

    /** The search boxes over RAMS and Other; kept here so what was typed survives the phone turning. */
    val search: StateFlow<HealthSafetySearch?> = _search

    /** iOS `ProjectHealthSafetyView`: "Issue toolbox talk", an upload's form and the searches are the view's own. */
    override fun startAgain() {
        _search.value?.clear()
        signing.closed()
        _issuing.value?.let {
            it.close()
            it.editBrowse { ToolboxBrowse() }
        }
        // Closing it while it uploads would stop the upload: that one stays until its answer has come.
        _uploading.value?.let { if (!it.saving.value) it.close() }
    }

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        // iOS `queueOfflineSignature`: a signature kept to sync that the server refused later is told on the page.
        viewModelScope.launch { signer.lateFailures(session.uid, jobId).collect { _signOutcome.value = it } }
        // iOS `applyPendingSignatures`: one kept before the app was closed, looked up in the server's copy once it is here.
        viewModelScope.launch {
            val page = state.mapNotNull { (it as? SiteState.Ready)?.value }.first { it.serverCopy }
            signer.checkKept(session, jobId, page.issues.mapNotNull { issue -> issue.mine?.let { PendingSignature(issue.id, it.id) to it.signed } }.toMap())
        }
        val organization = shared.organization(session)
        data.value = HealthSafetyData(shared.engine, organization, shared.listener, session, jobId, kind, viewModelScope)
        _search.value = HealthSafetySearch(shared.engine, state.mapNotNull { (it as? SiteState.Ready)?.value }, viewModelScope)
        val sources = ToolboxIssueData(shared.engine, organization, reader)
        _issuing.value = ToolboxIssueController(
            engine = shared.engine,
            timeZone = session.timeZone,
            scope = viewModelScope,
            job = state.mapNotNull { (it as? SiteState.Ready)?.value }
                .map { ToolboxIssueController.JobTalks(ToolboxJob(jobId, kind == "smallWorks", it.job.siteName), it.storedTalks) }
                .distinctUntilChanged(),
            platformTalks = sources.platformTalks,
            people = sources.people,
            issue = { issuer.issue(session, it) },
            addPeople = { issuer.addPeople(session, it) },
            askToSign = { issuer.askToSign(session, it) },
            filledFor = FilledFor.of(session, jobId),
        )
        val pictures = SignaturePictures(reader, session.organizationId)
        _pictures.value = pictures
        val temporary = { File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER) }
        _pdfs.value = ToolboxTalkPdfs(viewModelScope, { ToolboxTalkPdfFiles.safeTitle(shared.engine, it) }, ToolboxTalkPdfFiles(context.resources, shared.engine, session.timeZone, picture = pictures::read, folder = temporary)::write)
        _shares.value = FileShares(viewModelScope, files::fetch, shared.engine::fileNameSafeText, shared.engine::fileNameWithin, temporary)
        val smallWorks = kind == "smallWorks"
        _uploading.value = HealthSafetyUploadController(
            engine = shared.engine,
            timeZone = session.timeZone,
            scope = viewModelScope,
            uploads = object : HealthSafetyUploadController.Uploads {
                override val picks = uploads.picks
                override suspend fun isPdf(contentType: String) = uploads.isPdf(contentType)
                override suspend fun save(document: HsNewDocument, file: UploadSource?) = uploads.save(session, jobId, smallWorks, document, file)
            },
            redraw = PhoneLogoRedraw({ pickFolder().apply { mkdirs() } }, shrinkPng = false),
            sendScope = sends,
        )
    }

    private val _uploading = MutableStateFlow<HealthSafetyUploadController?>(null)

    /** "Upload RAMS", "Add H&S Document" and "Upload Toolbox Talk"; kept here so the open form survives the phone turning. */
    val uploading: StateFlow<HealthSafetyUploadController?> = _uploading

    private val _pictures = MutableStateFlow<SignaturePictures?>(null)

    /** Reads the signatures' pictures that are documents of their own, in the open company. */
    suspend fun signaturePicture(path: String): SignaturePictureRead = _pictures.value?.read(path) ?: SignaturePictureRead.NotLoaded

    private val _pdfs = MutableStateFlow<ToolboxTalkPdfs?>(null)

    /** The toolbox talk PDFs: signed, from the library, and the blank template. */
    val pdfs: StateFlow<ToolboxTalkPdfs?> = _pdfs

    private val _shares = MutableStateFlow<FileShares?>(null)

    /** "Download / share" on a RAMS or H&S document's own page. */
    val shares: StateFlow<FileShares?> = _shares

    /**
     * The file picked for the open upload page: refused on its size before it is copied (`uploadAllowed`), then copied
     * into the app's cache and handed to the page, which checks its bytes and draws a photo again. Here, so turning the phone never cuts it.
     * It is stopped once the page does not wait for it any more ("Stop waiting", or closed).
     */
    fun uploadPicked(uri: Uri) {
        val page = _uploading.value ?: return
        val pick = page.pickStarted() ?: return
        viewModelScope.launch {
            val facts = whileWanted({ page.wanted(pick) }) { pickedFacts(context, uri) }
            val name = facts?.name.orEmpty()
            when (val early = facts?.size?.let { uploads.checkBeforeCopy(name, facts.type, it) }) {
                is UploadCheckResult.Refused -> return@launch page.pickFailed(pick, HsPickProblem.Refused(early.message))
                UploadCheckResult.RulesUnavailable -> return@launch page.pickFailed(pick, HsPickProblem.RulesUnavailable)
                null, is UploadCheckResult.Allowed -> Unit
            }
            val copy = whileWanted({ page.wanted(pick) }) { copyPicked(context, uri, { pickFolder().apply { mkdirs() } }, "hs", name) }
                ?: return@launch page.pickFailed(pick, HsPickProblem.Unreadable)
            page.picked(pick, UploadSource(copy, name, facts?.type, photo = false))
        }
    }

    private fun pickFolder() = File(context.cacheDir, "health-safety")

    init {
        // Copies the app was stopped with (a page deletes its own).
        viewModelScope.launch(Dispatchers.IO) {
            val dayAgo = System.currentTimeMillis() - 86_400_000L
            pickFolder().listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.delete() }
        }
    }

    override fun onCleared() {
        // The copies still on the page (its own save deletes the one it is using, and goes on).
        _uploading.value?.pageGone()
    }

    private val _issuing = MutableStateFlow<ToolboxIssueController?>(null)

    /** "Issue toolbox talk", "Send to further operatives" and "Send RAMS for signatures"; kept here so the open form survives the phone turning. */
    val issuing: StateFlow<ToolboxIssueController?> = _issuing
}

/** iOS `HS` tokens used here (`HSTheme.swift`), light and dark (Settings → Appearance). */
internal object HS {
    /** iOS `HSMetric.cardRadius`: every card of Health & Safety. */
    val CardRadius = 20.dp
    val Teal: Color get() = ppDynamic(Color(0xFF0FAE9E), Color(0xFF2BD3C1))
    /**
     * iOS `HSPillButton(tone: .teal)`'s label on its pale tint ("Open" on Tracking): the light teal darkened to 4.5:1 on
     * [PPInk.GreenTint]; dark mode is iOS's own dark teal.
     */
    val TealText: Color get() = ppDynamic(Color(0xFF0B7A70), Color(0xFF2BD3C1))
    /** iOS `HS.tealBg`, under a `.brand` badge ("In progress" on a deadline). */
    val TealBg: Color get() = ppDynamic(Color(0xFFE2F6F4), Color(0xFF0E3230))
    /** A filled teal button behind white text (iOS `HSFilledButton(tone: .teal)`), darkened to 4.5:1 for its label. */
    val TealButton: Color get() = Color(0xFF0B7A70)
    /** A filled blue button behind white text (iOS `HSFilledButton(tone: .blue)`), darkened to 4.5:1 in both modes. */
    val BlueButton: Color get() = Color(0xFF1E4FD8)
    val Green: Color get() = ppDynamic(Color(0xFF12A46A), Color(0xFF2ED18D))
    val GreenBg: Color get() = ppDynamic(Color(0xFFE3F6ED), Color(0xFF12321F))
    val Amber: Color get() = ppDynamic(Color(0xFFE08A1E), Color(0xFFF2AE45))
    val AmberBg: Color get() = ppDynamic(Color(0xFFFDF3E3), Color(0xFF382A12))
    val Violet: Color get() = ppDynamic(Color(0xFF6D5AE6), Color(0xFF9585F5))
    /** Near iOS `violetBg` (`#EEEBFC`); dark is iOS's. */
    val VioletBg: Color get() = ppDynamic(Color(0xFFEFE8FC), Color(0xFF241F45))
    val Blue: Color get() = ppDynamic(Color(0xFF2F6BFF), Color(0xFF6B95FF))
    val BlueBg: Color get() = ppDynamic(Color(0xFFE9F0FF), Color(0xFF16244A))
    /** iOS `HS.inkSoft`. */
    val InkSoft: Color get() = ppDynamic(Color(0xFF2A3646), Color(0xFFD6DEE9))
    /**
     * iOS `HS.navy` as an icon colour: its dark value (`#0D1622`) would vanish on the dark tile, so dark mode uses iOS
     * `HS.ink`'s dark value instead.
     */
    val NavyIcon: Color get() = ppDynamic(Color(0xFF12233C), Color(0xFFF2F5F9))
}

@Composable
fun HealthSafetyScreen(viewModel: HealthSafetyViewModel, session: Session, shared: SessionDataViewModel, jobId: String, kind: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf<String?>(null) }
    // iOS `HSRowFileButton` → `InAppRemoteDocumentViewer` (parity A24): the file opens inside the app.
    var viewing by rememberFileViewerRequest()
    // The document whose page is open (iOS `selectedRamsDocument`, `selectedOtherDocument`), by [ramsKey] / [otherKey].
    var documentKey by rememberSaveable { mutableStateOf<String?>(null) }
    // "Report a problem with this file" (A24 / D1): on the document pages as on iOS (a long press on "Preview" and the
    // "…" menu), and on a long press of the row's View.
    val reports = rememberFileReports()
    var reporting by rememberFileReportTarget()
    // The issue whose sign page (iOS `selectedIssueToSign`) or signed page (`selectedIssueToView`) is open, by id, so
    // the live page's newest copy is shown.
    var signingId by rememberSaveable { mutableStateOf<String?>(null) }
    var viewingSignedId by rememberSaveable { mutableStateOf<String?>(null) }
    // The issue whose sign-off tracking page is open (iOS `selectedIssueToTrack`), by id.
    var trackingId by rememberSaveable { mutableStateOf<String?>(null) }
    // iOS `showScheduledTalks`: the talks still waiting for their time.
    var scheduledOpen by rememberSaveable { mutableStateOf(false) }
    // The uploaded talk whose signatures are open (iOS `customSignedTalkIssue`), by id.
    var signaturesId by rememberSaveable { mutableStateOf<String?>(null) }
    val pdfs by viewModel.pdfs.collectAsStateWithLifecycle()
    val shares by viewModel.shares.collectAsStateWithLifecycle()
    val issuing by viewModel.issuing.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val outcome by viewModel.signOutcome.collectAsStateWithLifecycle()
    val unconfirmed by viewModel.unconfirmed.collectAsStateWithLifecycle()
    val reminding by viewModel.reminding.collectAsStateWithLifecycle()
    val takingOff by viewModel.takingOff.collectAsStateWithLifecycle()
    val uploading by viewModel.uploading.collectAsStateWithLifecycle()
    val page = (state as? SiteState.Ready)?.value?.let { ready -> withUnconfirmed(ready, unconfirmed) }
    CompositionLocalProvider(LocalFileReports provides reports, LocalTalkPdfs provides { document, title -> pdfs?.make(document, title) }, LocalSignaturePictures provides viewModel::signaturePicture) {
        HealthSafetyContent(
            state.asPage(), kind, tab, onTab = { tab = it }, onBack = onBack, onOpenFile = { viewing = it }, onReportFile = { reporting = it },
            onSign = { signingId = it.id },
            onViewSigned = { viewingSignedId = it.id },
            onTrack = { trackingId = it.id },
            onDocument = { documentKey = it },
            onIssueTalk = {
                // iOS `managerTab = .library` with the form over it.
                tab = "library"
                issuing?.openIssue()
            },
            onScheduled = { scheduledOpen = true },
            onUpload = { uploading?.open(it) },
            library = issuing?.takeIf { tab == "library" }?.let { libraryTab(it) } ?: HsLibraryTab(),
            ramsSearch = search?.let { ramsSearchTab(it) },
            otherSearch = search?.let { otherSearchTab(it) },
        )
        issuing?.let { LibraryTalkDialog(it, onOpenFile = { file -> viewing = file }, onReportFile = { target -> reporting = target }) }
        if (scheduledOpen && page != null) {
            ScheduledTalksDialog(page.scheduled, onClose = { scheduledOpen = false }, onOpen = { trackingId = it.id }, unread = (state as? SiteState.Ready)?.unread)
        }
        page?.let { it.issues + it.scheduled.talks.map { talk -> talk.issue } }?.firstOrNull { it.id == trackingId }?.let { issue ->
            val close: () -> Unit = { trackingId = null }
            val remove: () -> Unit = {
                trackingId = null
                viewModel.removeIssue(session, jobId, kind, issue)
            }
            val sendFurther: () -> Unit = {
                trackingId = null
                issuing?.openAdd(issue)
            }
            val scheduled = page.scheduled.talks.firstOrNull { it.issue.id == issue.id }
            if (scheduled != null) ScheduledTalkDialog(
                scheduled, onClose = close, onCancelTalk = remove, onAddRecipients = sendFurther,
                onTakeOff = { signer -> viewModel.takeOff(session, jobId, kind, issue, signer.userId) },
                takingOff = takingOff.filter { it.first == issue.id }.map { it.second }.toSet(),
                words = page.takeBack,
            ) else TrackIssueDialog(
                issue,
                onClose = close,
                onRemove = remove,
                onSendFurther = sendFurther,
                reminding = reminding,
                onRemind = { viewModel.remind(session, shared, jobId, kind, issue) },
                // iOS closes the page first, then opens the PDF or, for an uploaded talk, its signatures.
                onViewSigned = ToolboxTalkDocument.toView(page, issue)?.let { document ->
                    {
                        trackingId = null
                        if (document.custom) signaturesId = issue.id else pdfs?.make(document)
                    }
                },
                words = page.takeBack,
            )
        }
        page?.let { it.issues + it.scheduled.talks.map { talk -> talk.issue } }?.firstOrNull { it.id == signaturesId }?.let { issue ->
            val document = ToolboxTalkDocument.signed(page, issue) ?: return@let
            val previewTitle = stringResource(R.string.hsp_signatures_of, issue.title)
            CustomSignedTalkDialog(issue, onClose = { signaturesId = null }, onPreview = { pdfs?.make(document, previewTitle) }, onShare = { pdfs?.make(document) })
        }
        val shownKey = documentKey
        if (page != null && shownKey != null) {
            val copy = ramsSignatureWords(issuing)
            HsDocumentDialog(page, shownKey, HsDocumentActions(
                onClose = { documentKey = null }, onOpen = { viewing = it }, onShare = { shares?.start(it) }, onReport = { reporting = it },
                signLabel = copy?.button,
                // iOS closes the RAMS's page, then opens the people.
                onSign = { rams ->
                    documentKey = null
                    if (copy != null) issuing?.openSign(rams, page.issues, copy)
                },
            ))
        }
        uploading?.let { HealthSafetyUploading(it, mayUpload = page?.operativeMode == false, onPicked = viewModel::uploadPicked) }
        issuing?.let { ToolboxIssuing(it, mayIssue = page?.operativeMode == false, onAlreadySent = { issueId -> trackingId = issueId }) }
        page?.issues?.firstOrNull { it.id == signingId && it.mine != null }?.let { issue ->
            SigningTalk(
                viewModel.signing, issue,
                spec = page.signatureImage ?: return@let,
                onOpenFile = { viewing = it },
                onReportFile = { reporting = it },
                onSubmit = { viewModel.sign(session, jobId, kind, issue, it) },
                onClose = { signingId = null },
            )
        }
        page?.let { ready ->
            ready.issues.firstOrNull { it.id == viewingSignedId && it.mine != null }?.let { issue ->
                SignedTalkDialog(issue, ready.signerName, ready.signedOfflineLabel, onClose = { viewingSignedId = null })
            }
        }
    }
    viewing?.let { FileViewerDialog(it, onClose = { viewing = null }) }
    shares?.let { FileShareOutcome(it) }
    pdfs?.let { ToolboxTalkPdfOutcome(it) }
    reporting?.let { FileReportDialog(it, session, reports, onClose = { reporting = null }) }
    outcome?.let { SignOutcomeAlert(it, onClose = viewModel::dismissSignOutcome) }
    val removeOutcome by viewModel.removeOutcome.collectAsStateWithLifecycle()
    removeOutcome?.let { RemoveOutcomeAlert(it, onClose = viewModel::dismissRemoveOutcome) }
    val remindOutcome by viewModel.remindOutcome.collectAsStateWithLifecycle()
    remindOutcome?.let { RemindOutcomeAlert(it, onClose = viewModel::dismissRemindOutcome) }
}

/** [ToolboxIssueController.ramsCopy]; null while there is none. */
@Composable
private fun ramsSignatureWords(issuing: ToolboxIssueController?): RamsSignatureCopy? {
    val copy by (issuing ?: return null).ramsCopy.collectAsStateWithLifecycle()
    return copy
}

/**
 * The open issuing page and its last outcome ([ToolboxIssueController]); a talk that was already sent opens its own page.
 * [mayIssue]: Health & Safety offers this person to issue one; until then a form kept from before does not come back.
 */
@Composable
internal fun ToolboxIssuing(issuing: ToolboxIssueController, mayIssue: Boolean, onAlreadySent: (issueId: String) -> Unit) {
    if (rememberOnceTrue(mayIssue)) KeepFilledForm(now = issuing::filled, reopen = issuing::reopen)
    val form by issuing.form.collectAsStateWithLifecycle()
    form?.let { open ->
        val page by issuing.page.collectAsStateWithLifecycle()
        val sending by issuing.sending.collectAsStateWithLifecycle()
        ToolboxIssueDialog(open, page, sending, object : ToolboxIssueActions {
            override fun edit(change: (ToolboxIssueForm) -> ToolboxIssueForm) = issuing.edit(change)
            override fun togglePerson(userId: String) = issuing.togglePerson(userId)
            override fun setPeople(userIds: List<String>, on: Boolean) = issuing.setPeople(userIds, on)
            override fun send() = issuing.send(onOutcome = { Feedback.saved(FeedbackOutcomes.toolboxIssue(it)) }) { sent -> sent?.let(onAlreadySent) }
            override fun close() = issuing.close()
        })
    }
    val outcome by issuing.outcome.collectAsStateWithLifecycle()
    outcome?.let { ToolboxIssueOutcomeAlert(it, onClose = issuing::dismissOutcome) }
}

/**
 * [page] with "will sync" kept only on the signatures this phone sent and the server has not confirmed (iOS
 * `pendingSyncSignatureKeys`): the document's unconfirmed write alone would mark every signed talk on it.
 */
internal fun withUnconfirmed(page: HealthSafetyPage, unconfirmed: Set<PendingSignature>): HealthSafetyPage = page.copy(
    issues = page.issues.map { issue ->
        val mine = issue.mine ?: return@map issue
        val waiting = mine.pendingSync && PendingSignature(issue.id, mine.id) in unconfirmed
        if (waiting == mine.pendingSync) issue else issue.copy(mine = mine.copy(pendingSync = waiting))
    },
)

/**
 * The page for one state (tests drive this). Managers get Hub / Library / Tracking / RAMS / Other ([library]: the talks
 * that can be issued, each with its own page), operatives Toolbox / RAMS / Other as on the iPhone (`HSOperativeTab`), with "N toolbox talks to sign"
 * over each operative tab. [tab] null is the first tab. [onSign] / [onViewSigned] open an issue's sign or signed page:
 * from the operative Toolbox tab, and from Tracking's "Assigned to me" for a manager or admin the talk was issued to
 * (iOS `managerTracking` / `assignedTalkCard`).
 */
@Composable
internal fun HealthSafetyContent(
    state: PageState<HealthSafetyPage>,
    kind: String,
    tab: String?,
    onTab: (String) -> Unit,
    onBack: () -> Unit,
    onOpenFile: (FileViewerRequest) -> Unit,
    onReportFile: (FileReportTarget) -> Unit = {},
    onSign: (HsIssueView) -> Unit = {},
    onViewSigned: (HsIssueView) -> Unit = {},
    onTrack: (HsIssueView) -> Unit = {},
    /** A tap on a RAMS or other document's row, by [ramsKey] / [otherKey]: its own page. */
    onDocument: (String) -> Unit = {},
    onIssueTalk: () -> Unit = {},
    onScheduled: () -> Unit = {},
    onUpload: (HsUploadKind) -> Unit = {},
    library: HsLibraryTab = HsLibraryTab(),
    /** The search over RAMS and over Other ([HealthSafetySearch]); null before the page has them. */
    ramsSearch: HsSearchTab<HsRamsView>? = null,
    otherSearch: HsSearchTab<HsOtherView>? = null,
) {
    val page = (state as? PageState.Ready)?.value
    // The job's health & safety was not read: no list here says "none" and no figure 0. What can be sent is still there.
    val unread = (state as? PageState.Ready)?.unread
    // iOS `HSManagerTab`.
    val tabs = if (page?.operativeMode == false) listOf("hub", "library", "tracking", "rams", "other") else listOf("toolbox", "rams", "other")
    val shown = tab?.takeIf { it in tabs } ?: tabs.first()
    // iOS keeps two flags: `showAllAssignedInHub` (the hub's "See all" sets it and opens Tracking) and
    // `showAllAssignedInTracking` (Tracking's own "See all" / "Show less"). Each list shows three until its flag is set.
    var showAllAssignedInHub by rememberSaveable { mutableStateOf(false) }
    var showAllAssignedInTracking by rememberSaveable { mutableStateOf(false) }
    // iOS `operativeWeekFilter`: the week chip tapped; null until one is.
    var week by rememberSaveable { mutableStateOf<String?>(null) }
    val kindLabel = stringResource(if (kind == "smallWorks") R.string.hs_kind_small_work else R.string.hs_kind_project)
    PPPage(
        title = stringResource(R.string.hs_title),
        tag = "healthSafety",
        onBack = onBack,
        startTitle = StartTitleStyle.Bar,
        glassBack = true,
        subtitle = page?.job?.let { jobLine(it.jobNumber, it.siteName) },
        header = {
            // iOS `hsNavyContextTitle` (ProjectHealthSafetyView.swift:926–936): the job and the green shield.
            page?.job?.let { job ->
                NavyPageTitle(
                    job.siteName, "healthSafety", Modifier.padding(top = 4.dp),
                    eyebrow = job.jobNumber.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.hs_eyebrow, it, kindLabel) } ?: kindLabel,
                    tile = TitleTileIcon(Icons.Rounded.Shield, PPFamily.Sites, 40.dp),
                )
            }
            if (page != null) {
                // iOS `HSSegmented` scrolls sideways: four manager tabs do not fit a small phone at the largest text.
                Row(Modifier.padding(top = 14.dp).fillMaxWidth().selectableGroup().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tabs.forEach { key ->
                        val label = stringResource(
                            when (key) {
                                "hub" -> R.string.hs_tab_hub
                                "library" -> R.string.tbs_tab_library
                                "tracking" -> R.string.hs_tab_tracking
                                "toolbox" -> R.string.hs_tab_toolbox
                                "rams" -> R.string.hs_tab_rams
                                else -> R.string.hs_tab_other
                            },
                        )
                        val count = if (unread != null) null else when (key) {
                            "toolbox" -> page.pendingMine
                            "tracking" -> page.stats.awaitingSignatures
                            "rams" -> page.rams.size
                            "other" -> page.others.size
                            else -> null
                        }
                        val selected = key == shown
                        val ink = if (selected) PPInkLight.Ink else Color.White
                        val choose = hsSelect { onTab(key) }
                        Row(
                            Modifier.clip(CircleShape).background(if (selected) Color.White else PPColor.OnNavyFill)
                                .selectable(selected, role = Role.Tab, onClick = choose).padding(horizontal = 15.dp, vertical = 9.dp).testTag("healthSafety.tab.$key"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(tabIcon(key), contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (count != null) "$label ($count)" else label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = ink)
                        }
                    }
                }
            }
        },
    ) {
        stateItems(state, "healthSafety", saysUnread = true) { ready ->
            // iOS `operativeContent`: the person's unsigned talks, over every operative tab.
            if (ready.operativeMode && ready.pendingMine > 0) item { ToSignBanner(ready.pendingMine) }
            when (shown) {
                "hub" -> {
                    // iOS `managerHub`: Manager access, My toolbox talks, this job's figures, then the quick actions.
                    item { ManagerAccessCard() }
                    val mine = assignedTalks(ready)
                    item {
                        HsSectionHeader(
                            stringResource(R.string.hs_my_talks),
                            tag = "healthSafety.hub.mine.header",
                            trailing = if (mine.size > ASSIGNED_PREVIEW) stringResource(R.string.hs_see_all) else null,
                            onTrailing = {
                                showAllAssignedInHub = true
                                onTab("tracking")
                            },
                        )
                    }
                    if (unread != null) {
                        item { NotReadCard(unread, "healthSafety.hub.mine") }
                    } else if (mine.isEmpty()) {
                        item { Empty(stringResource(R.string.hs_nothing_to_sign), stringResource(R.string.hs_nothing_to_sign_message), "healthSafety.hub.mine.empty", Icons.Rounded.Verified, stringResource(R.string.tbi_issue_a_talk), onIssueTalk) }
                    } else {
                        itemsIndexed(assignedShown(mine, showAllAssignedInHub), key = { index, issue -> "hub-$index-${issue.id}" }) { _, issue ->
                            MyTalkCard(
                                issue, ready.signerCopy,
                                onSign = { onSign(issue) },
                                onViewSigned = { onViewSigned(issue) },
                                tagPrefix = "healthSafety.hubMine",
                                signLabel = ready.signerCopy.signNow,
                                showProgress = true,
                                onDetails = { onTrack(issue) },
                            )
                        }
                    }
                    item {
                        HsSectionHeader(
                            stringResource(if (kind == "smallWorks") R.string.hs_this_small_work else R.string.hs_this_project),
                            tag = "healthSafety.hub.figures",
                        )
                    }
                    item { HubStatGrid(hubStats(ready.stats), unread, onOpen = { if (it.opens == OPENS_SCHEDULED) onScheduled() else onTab(it.opens) }) }
                    item { HsSectionHeader(stringResource(R.string.tbi_quick_actions), tag = "healthSafety.hub.actions") }
                    item {
                        HsActionRow(
                            Icons.AutoMirrored.Rounded.Send, HS.Teal, HS.GreenBg, stringResource(R.string.tbi_quick_issue), stringResource(R.string.tbi_quick_issue_detail),
                            tag = "healthSafety.hub.issue", onClick = onIssueTalk,
                        )
                    }
                    uploadActions(onUpload)
                    item {
                        HsActionRow(
                            Icons.Rounded.CalendarMonth, HS.Violet, HS.VioletBg, stringResource(R.string.tbi_quick_scheduled), stringResource(R.string.tbi_quick_scheduled_detail),
                            tag = "healthSafety.hub.scheduled", badge = ready.scheduled.talks.size, onClick = onScheduled,
                        )
                    }
                }
                "library" -> stateItems(library.page, "healthSafety.library") { list ->
                    // iOS `managerLibrary`.
                    toolboxLibraryItems(
                        list.picker, list.incomplete, library.browse.search, library.browse.trade, "healthSafety.library", facts = list.picker.facts,
                        onSearch = { text -> library.onBrowse { it.copy(search = text) } },
                        onTrade = { trade -> library.onBrowse { it.copy(trade = trade) } },
                        onOpen = { talk -> library.onBrowse { it.copy(openTalkId = talk.id) } },
                        belowChips = {
                            val pdfs = LocalTalkPdfs.current
                            val words = LocalContext.current.resources
                            val blank: @Composable (Modifier) -> Unit = { width ->
                                BlueGhostButton(stringResource(R.string.hsp_blank_template), Icons.Rounded.Download, "healthSafety.library.blank", width) { pdfs(ToolboxTalkDocument.blank(words), null) }
                            }
                            val own: @Composable (Modifier) -> Unit = { width -> UploadYourOwn(width) { onUpload(HsUploadKind.Talk) } }
                            // Side by side as the iPhone's; one under the other when the phone's text is large.
                            if (LocalDensity.current.fontScale > 1.3f) Column(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                blank(Modifier.fillMaxWidth())
                                own(Modifier.fillMaxWidth())
                            } else Row(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                blank(Modifier.weight(1f).fillMaxHeight())
                                own(Modifier.weight(1f).fillMaxHeight())
                            }
                        },
                    ) { talk ->
                        HsPillButton(stringResource(R.string.tbs_issue), Icons.AutoMirrored.Rounded.Send, HS.TealButton, "healthSafety.library.issue.${talk.id}") { library.onIssue(talk) }
                    }
                }
                "toolbox" -> {
                    // iOS `operativeToolboxList`: a chip for each week this person has a talk in, then that week's talks.
                    val talks = ready.yourTalks
                    if (talks.weeks.isNotEmpty()) item { WeekChips(talks.weeks, talks.shownWeek(week), onWeek = { week = it }) }
                    val issueById = ready.issues.associateBy { it.id }
                    val mine = talks.issueIds(week).mapNotNull { issueById[it] }
                    item { HsSectionHeader(talks.title, "healthSafety.toolbox.title") }
                    if (unread != null) item { NotReadCard(unread, "healthSafety.toolbox") }
                    else if (mine.isEmpty()) item { Empty(talks.emptyTitle, talks.emptyMessage, "healthSafety.toolbox.empty", Icons.Rounded.Verified) }
                    else itemsIndexed(mine, key = { index, issue -> "mine-$index-${issue.id}" }) { _, issue ->
                        MyTalkCard(issue, ready.signerCopy, onSign = { onSign(issue) }, onViewSigned = { onViewSigned(issue) })
                    }
                }
                "tracking" -> {
                    // iOS `managerTracking`: the sign-off of everything sent, then the talks issued to this person.
                    if (unread == null) item {
                        SignOffHero(stringResource(R.string.hs_all_sent), ready.stats.signedCount, ready.stats.signatureCount, "healthSafety.tracking.hero")
                    }
                    val mine = assignedTalks(ready)
                    if (mine.isNotEmpty()) {
                        item {
                            HsSectionHeader(
                                ready.signerCopy.assignedTitle,
                                tag = "healthSafety.assigned.header",
                                trailing = if (mine.size > ASSIGNED_PREVIEW) stringResource(if (showAllAssignedInTracking) R.string.hs_show_less else R.string.hs_see_all) else null,
                                onTrailing = { showAllAssignedInTracking = !showAllAssignedInTracking },
                            )
                        }
                        val visible = assignedShown(mine, showAllAssignedInTracking)
                        itemsIndexed(visible, key = { index, issue -> "assigned-$index-${issue.id}" }) { _, issue ->
                            MyTalkCard(
                                issue, ready.signerCopy,
                                onSign = { onSign(issue) },
                                onViewSigned = { onViewSigned(issue) },
                                tagPrefix = "healthSafety.assigned",
                                signLabel = ready.signerCopy.signNow,
                                showProgress = true,
                                onDetails = { onTrack(issue) },
                            )
                        }
                    }
                    item { HsSectionHeader(stringResource(R.string.hs_issued_talks), "healthSafety.tracking.title") }
                    if (unread != null) item { NotReadCard(unread, "healthSafety.tracking") }
                    else if (ready.issues.isEmpty()) item { Empty(stringResource(R.string.hs_nothing_sent), stringResource(R.string.hs_nothing_sent_message), "healthSafety.tracking.empty", Icons.AutoMirrored.Rounded.Send, stringResource(R.string.tbi_issue_a_talk), onIssueTalk) }
                    else itemsIndexed(ready.issues, key = { index, issue -> "$index-${issue.id}" }) { _, issue -> IssueCard(issue, onOpen = { onTrack(issue) }) }
                }
                "rams" -> {
                    // iOS `managerRams` / `managerOtherDocs`: the box over the title, for operatives too.
                    documentSearchBox(ramsSearch, "healthSafety.rams")
                    item { HsSectionHeader(stringResource(R.string.hs_rams), "healthSafety.rams.title") }
                    // iOS: a manager's button and empty-state action; an operative reads only (`isOperative`).
                    val upload = { onUpload(HsUploadKind.Rams) }
                    if (!ready.operativeMode) item { UploadButton(R.string.hsu_quick_rams, "healthSafety.rams.upload", upload) }
                    if (unread != null) item { NotReadCard(unread, "healthSafety.rams") }
                    else if (ready.rams.isEmpty()) item {
                        Empty(
                            stringResource(R.string.hs_no_rams), stringResource(R.string.hs_no_rams_message), "healthSafety.rams.empty", Icons.Rounded.Description,
                            if (ready.operativeMode) null else stringResource(R.string.hsu_quick_rams), upload,
                        )
                    }
                    else documentsFound(ramsSearch, ready.rams, "healthSafety.rams", id = { it.id }) { doc ->
                        DocumentRow(
                            tag = "healthSafety.rams.${doc.id}",
                            onDetails = { onDocument(ramsKey(doc)) },
                            icon = Icons.Rounded.Description,
                            tint = HS.Blue,
                            tile = HS.BlueBg,
                            title = doc.title,
                            meta = stringResource(R.string.hs_rams_meta, doc.trade, doc.version),
                            uploaded = doc.uploadedText?.let { stringResource(R.string.hs_uploaded, it) },
                            badge = doc.status,
                            badgeActive = doc.active,
                            url = doc.url,
                            noun = stringResource(R.string.viewer_noun_rams),
                            onOpenFile = onOpenFile,
                            // iOS `HSRamsDocumentDetailView.reportTarget`: surface "health_safety", the document id, its file.
                            report = doc.url?.let { FileReportTarget(HEALTH_SAFETY_SURFACE, doc.id, it, doc.fileName.orEmpty()) },
                            onReportFile = onReportFile,
                        )
                    }
                }
                else -> {
                    documentSearchBox(otherSearch, "healthSafety.other")
                    item { HsSectionHeader(stringResource(R.string.hs_other_title), "healthSafety.other.title") }
                    val upload = { onUpload(HsUploadKind.Other) }
                    if (!ready.operativeMode) item { UploadButton(R.string.hsu_add_trade_doc, "healthSafety.other.upload", upload) }
                    if (unread != null) item { NotReadCard(unread, "healthSafety.other") }
                    else if (ready.others.isEmpty()) item {
                        Empty(
                            stringResource(R.string.hs_no_documents), stringResource(R.string.hs_no_documents_message), "healthSafety.other.empty", Icons.Rounded.Folder,
                            if (ready.operativeMode) null else stringResource(R.string.hsu_add_document), upload,
                        )
                    }
                    else documentsFound(otherSearch, ready.others, "healthSafety.other", id = { it.id }) { doc ->
                        DocumentRow(
                            tag = "healthSafety.other.${doc.id}",
                            onDetails = { onDocument(otherKey(doc)) },
                            icon = Icons.Rounded.Folder,
                            tint = HS.NavyIcon,
                            tile = PPInk.SlateTint,
                            title = doc.title,
                            meta = (doc.trade ?: stringResource(R.string.hs_general)) + " · " + doc.categoryText,
                            uploaded = doc.uploadedText?.let { stringResource(R.string.hs_uploaded, it) },
                            badge = null,
                            url = doc.url,
                            noun = stringResource(R.string.viewer_noun_document),
                            onOpenFile = onOpenFile,
                            // iOS `HSOtherDocumentDetailView.reportTarget`: surface "health_safety", the document id, its file.
                            report = doc.url?.let { FileReportTarget(HEALTH_SAFETY_SURFACE, doc.id, it, doc.fileName.orEmpty()) },
                            onReportFile = onReportFile,
                        )
                    }
                }
            }
        }
    }
}

/** iOS `HSManagerTab.icon` / `HSOperativeTab.icon`. Drawing only. */
private fun tabIcon(key: String): ImageVector = when (key) {
    "hub" -> Icons.Rounded.GridView
    "library" -> Icons.AutoMirrored.Rounded.LibraryBooks
    "tracking", "toolbox" -> Icons.Rounded.Verified
    "rams" -> Icons.Rounded.Description
    else -> Icons.Rounded.Folder
}

/** iOS `assignedTalkCard` lists: three talks until "See all". */
internal const val ASSIGNED_PREVIEW = 3

/** iOS `myAssignedIssueEntries`: the issues this person has a signature row on, newest issued first (the reader's order). */
internal fun assignedTalks(page: HealthSafetyPage): List<HsIssueView> = page.issues.filter { it.mine != null }

/** The assigned talks a list shows: the first [ASSIGNED_PREVIEW] until "See all" ([showAll]). */
internal fun assignedShown(mine: List<HsIssueView>, showAll: Boolean): List<HsIssueView> = if (showAll) mine else mine.take(ASSIGNED_PREVIEW)

/** iOS `HSEmptyState` (HSComponents.swift:945): a grey 54 tile with [icon], the words under it, all in the middle. */
@Composable
internal fun Empty(title: String, message: String, tag: String, icon: ImageVector, action: String? = null, onAction: () -> Unit = {}) {
    PPCard(radius = HS.CardRadius, tag = tag) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.testTag("$tag.icon")) { IconTile(icon, PPInk.Slate, PPInk.SlateTint, size = 54.dp) }
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
            // iOS `HSEmptyState`'s button ("Issue a talk").
            action?.let {
                Text(
                    it, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White,
                    modifier = Modifier.padding(top = 12.dp).clip(CircleShape).background(HS.TealButton).clickable(role = Role.Button, onClick = hsTap(onAction))
                        .padding(horizontal = 18.dp, vertical = 12.dp).testTag("$tag.action"),
                )
            }
        }
    }
}

/**
 * iOS `managerTracking`'s `HSTalkCard`: the status icon, title, "W/C …" (or "Sent …" for RAMS), the rulebook's status,
 * the reference and trade, "N of M operatives signed" and "Open". The whole card opens the sign-off tracking page
 * ([onOpen], iOS `selectedIssueToTrack`). "Overdue" is the rulebook's ([HsIssueView.overdueText]).
 */
@Composable
private fun IssueCard(issue: HsIssueView, onOpen: () -> Unit) {
    val overdue = issue.overdueText
    val (label, colour, tint) = if (overdue != null) Triple(overdue, PPInk.Red, PPInk.RedTint) else when (issue.status) {
        "complete" -> Triple(stringResource(R.string.hs_status_signed), HS.Green, HS.GreenBg)
        "scheduled" -> Triple(stringResource(R.string.hs_status_scheduled), HS.Violet, HS.VioletBg)
        else -> Triple(stringResource(R.string.hs_status_awaiting), HS.Amber, HS.AmberBg)
    }
    val icon = if (overdue != null) Icons.Rounded.Warning else when (issue.status) {
        "complete" -> Icons.Rounded.Verified
        "scheduled" -> Icons.Rounded.EventRepeat
        else -> Icons.Rounded.Description
    }
    val tag = "healthSafety.issue.${issue.id}"
    PPCard(radius = HS.CardRadius, tag = tag, onClick = hsTap(onOpen)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                IconTile(icon, colour, tint, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(issue.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 2)
                    val week = issue.weekText?.let { stringResource(R.string.hs_week, it) }
                        ?: issue.sentText?.let { stringResource(R.string.hs_sent, it) }
                    week?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1) }
                }
                Spacer(Modifier.width(6.dp))
                StatusPill(label, colour, tint, Modifier.testTag("$tag.status"))
            }
            val reference = issue.reference?.takeIf { it.isNotEmpty() }
            val trade = issue.trade?.takeIf { it.isNotEmpty() }
            if (reference != null || trade != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    reference?.let { SiteChip(it) }
                    trade?.let { SitePill(it, HS.Blue, HS.BlueBg) }
                }
            }
            SignedProgress(issue.signedCount, issue.signatureCount, "$tag.progress")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TalkCardButton(stringResource(R.string.hs_open), HS.TealText, PPInk.GreenTint, "$tag.open", onOpen)
            }
        }
    }
}

@Composable
private fun DocumentRow(
    tag: String,
    onDetails: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    tile: Color,
    title: String,
    meta: String,
    uploaded: String?,
    badge: String?,
    /** The [badge]'s colour: green, else amber (iOS `HSBadge` tone `.ok` / `.warn`). */
    badgeActive: Boolean = true,
    url: String?,
    noun: String,
    onOpenFile: (FileViewerRequest) -> Unit,
    report: FileReportTarget?,
    onReportFile: (FileReportTarget) -> Unit,
) {
    val menu = rememberFileReportMenu(report)
    PPCard(radius = HS.CardRadius, tag = tag, onClick = hsTap(onDetails)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, tint, tile, size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 2)
                Text(meta, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1)
                uploaded?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1) }
            }
            Spacer(Modifier.width(6.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                badge?.let { SitePill(it, if (badgeActive) HS.Green else HS.Amber, if (badgeActive) HS.GreenBg else HS.AmberBg) }
                val shape = RoundedCornerShape(12.dp)
                if (url != null) {
                    Box {
                        Text(
                            stringResource(R.string.hs_view),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = PPInk.textFor(HS.Blue),
                            modifier = Modifier.clip(shape).background(HS.BlueBg).reportableClickable(menu) { onOpenFile(FileViewerRequest(url, title, noun)) }
                                .padding(horizontal = 12.dp, vertical = 7.dp).testTag("$tag.view"),
                        )
                        FileReportMenu(menu, tag, onReportFile)
                    }
                } else {
                    Text(
                        stringResource(R.string.hs_no_file),
                        style = MaterialTheme.typography.labelLarge,
                        color = PPInk.Ink2,
                        modifier = Modifier.clip(shape).background(PPInk.SlateTint).padding(horizontal = 12.dp, vertical = 7.dp).testTag("$tag.noFile"),
                    )
                }
            }
        }
    }
}

/** iOS `FileReportTarget(surface: "health_safety", …)`: the rulebook's `FILE_REPORT_SURFACES` code for H&S files. */
private const val HEALTH_SAFETY_SURFACE = "health_safety"

/** The person's own signature on [issue], on every row of theirs: one sent to them under an old login too would stay unsigned. */
internal fun signRequest(jobId: String, kind: String, issue: HsIssueView, imageBase64: String): ToolboxSignRequest? = issue.mine?.let { own ->
    ToolboxSignRequest(jobId, kind == "smallWorks", issue.id, own.id, own.userId, imageBase64, own.others)
}
