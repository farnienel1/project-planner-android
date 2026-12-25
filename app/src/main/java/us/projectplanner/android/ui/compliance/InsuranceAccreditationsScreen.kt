package us.projectplanner.android.ui.compliance

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.UploadFile
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.ComplianceEditor
import us.projectplanner.android.data.ComplianceShareLinkRow
import us.projectplanner.android.data.ComplianceSharer
import us.projectplanner.android.data.ComplianceZipper
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenFor
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.rememberOnceTrue
import us.projectplanner.android.ui.files.rememberPhonePicker
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.pay.claims.stripPhotoLocation
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.pickedFacts
import us.projectplanner.android.ui.materials.sensitiveClip
import us.projectplanner.android.ui.viewer.shareViewerFile
import java.io.File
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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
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
import kotlinx.coroutines.flow.Flow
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
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.ui.components.BesideOrUnder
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
class InsuranceAccreditationsViewModel @Inject constructor(
    private val files: FileLinks,
    private val editor: ComplianceEditor,
    private val zipper: ComplianceZipper,
    private val sharer: ComplianceSharer,
    @ApplicationContext private val context: Context,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<ComplianceData?>(null)
    private val _controller = MutableStateFlow<ComplianceController?>(null)

    /** Upload, Edit details, Replace file, Remove, Download zip and the share links; null until [open]. */
    val controller: StateFlow<ComplianceController?> = _controller.asStateFlow()

    /** Picked files waiting for Save (`cache/compliance-picks`): their own folder, so no sweep removes a pick while its form is open. */
    fun pickFolder(): File = File(context.cacheDir, "compliance-picks").apply { mkdirs() }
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
        val controller = ComplianceController(
            shared.engine, editor, zipper, sharer, session, viewModelScope,
            stripLocation = { file, type -> withContext(Dispatchers.IO) { stripPhotoLocation(file, type) } },
        )
        _controller.value = controller
        // Online only: the buttons follow the connection (`offlineAvailability`).
        viewModelScope.launch { controller.watchGate(editor.online, shared.listener.retryAsks) }
        // Picks and zip work left by a page that was closed mid-way (or a crash): anything older than a day.
        viewModelScope.launch(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - STALE_MS
            listOf("compliance-picks", "compliance-zip").forEach { name ->
                File(context.cacheDir, name).listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
            }
        }
    }

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.failedTold()
    }

    /** iOS `InsuranceAccreditationsView`: its form, its Remove question and `selected` are the view's own. */
    override fun startAgain() {
        _controller.value?.pageClosed()
    }

    /**
     * A picked document (OpenDocument): the picker's size first (a file over the cap is refused before it is copied),
     * then the copy into [pickFolder], then the controller's check and location step. Runs in [viewModelScope], so a
     * rotation does not drop it.
     */
    fun pickFrom(uri: Uri, unreadable: String) {
        val c = _controller.value ?: return
        val form = c.pickStarted() ?: return
        viewModelScope.launch {
            val picked = pickedFacts(context, uri)
            if (picked == null) {
                c.pickFailed(ComplianceProblem.Words(unreadable), form)
                return@launch
            }
            picked.size?.let { size -> c.refusalBeforeCopy(picked.name, picked.type, size) }?.let { return@launch c.pickFailed(it, form) }
            val photo = picked.type?.startsWith("image/") == true
            // A file the picker gives no name keeps an empty name: `orgComplianceFileName` then names it from its stored path.
            val copied = copyPicked(context, uri, ::pickFolder, "compliance", picked.name)
            if (copied == null) c.pickFailed(ComplianceProblem.Words(unreadable), form)
            else c.pick(PickedComplianceFile(UploadSource(copied, picked.name, picked.type, photo), picked.name), form)
        }
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here, so the pick is deleted now, not launched.
        _controller.value?.release()
        super.onCleared()
    }

    private var viewing: Job? = null
    private val _opening = MutableStateFlow<String?>(null)

    /** The stored path of the document whose link is being fetched, which can take [LINK_TIMEOUT_MS]: its row says so. */
    val opening: StateFlow<String?> = _opening.asStateFlow()

    /** Taps while a link is being fetched are ignored. */
    fun view(entry: ComplianceEntryView) {
        val engine = engine ?: return
        if (viewing?.isActive == true) return
        _opening.value = entry.path
        viewing = viewModelScope.launch {
            fetchLink(engine, entry)
            _opening.value = null
        }
    }

    private suspend fun fetchLink(engine: RulebookEngine, entry: ComplianceEntryView) {
        val url = try {
            withTimeoutOrNull(LINK_TIMEOUT_MS) { files.downloadUrl(entry.path) } ?: run {
                _problem.value = OpenProblem.NoConnection
                return
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FileLinkUnreachable) {
            _problem.value = OpenProblem.NoConnection
            return
        } catch (e: Exception) {
            null // Missing, or no access: "This file cannot be opened."
        }
        val accepted = if (url == null) {
            null
        } else {
            val safe = engine.safeExternalUrl(url)
            if (safe == null) {
                _problem.value = OpenProblem.RulesUnavailable
                return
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
    val opening by viewModel.opening.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val closed = remember { MutableStateFlow(ComplianceUi()) }
    val ui by (controller?.ui ?: closed).collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The link of the document asked for, once it is here: the phone's browser would open over the app lock too.
    ShareOnceUnlocked(link) { viewModel.linkHandled(openSafeLink(context, it)) }
    // A ready zip goes to the share sheet once (iOS `HSDocumentActivityView`).
    ShareOnceUnlocked(ui.zip) { file ->
        shareViewerFile(context, file, "application/zip")
        controller?.zipShared()
    }
    val unreadable = stringResource(R.string.compliance_unreadable)
    val page = (state as? SiteState.Ready)?.value
    val allowed = rememberOnceTrue(page?.allowed == true)
    // iOS `.task`: the links are read when an admin opens the page, and here again once the connection is back.
    LaunchedEffect(controller, allowed, ui.linksReachable) { if (allowed) controller?.loadLinks() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val clipLabel = stringResource(R.string.compliance_copy_link)
    // Only once the page is read, is theirs and has a form to give the file to: Android may have closed the app behind the
    // picker (known issue #810).
    val picker = controller?.takeIf { allowed }?.let { c ->
        KeepFilledForm(now = c::filled, reopen = { c.reopen(it, ComplianceProblem.Words(unreadable)) })
        rememberPhonePicker(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { viewModel.pickFrom(it, unreadable) }
        }
    }
    InsuranceAccreditationsContent(
        state.asPage(),
        message = when (problem) {
            OpenProblem.CannotOpen -> stringResource(R.string.compliance_cannot_open)
            OpenProblem.NoConnection -> stringResource(R.string.compliance_no_connection)
            OpenProblem.RulesUnavailable -> stringResource(R.string.engine_failed)
            null -> ui.problem?.let { problemText(it) }
        },
        onBack = onBack,
        onView = viewModel::view,
        opening = opening,
        ui = ui,
        actions = ComplianceActionsUi(
            onUpload = { section -> page?.let { controller?.openAdd(section, it.todayKey) } },
            onEdit = { section, entry -> page?.let { controller?.openEdit(section, entry, it.todayKey) } },
            onReplace = { section, entry -> page?.let { controller?.openReplace(section, entry, it.todayKey) } },
            onRemove = { controller?.askRemove(it) },
            onToggle = { controller?.toggle(it) },
            isTicked = { entry -> controller?.key(entry)?.let { it in ui.selected } == true },
            chosenCount = { p -> controller?.chosen(p)?.size ?: 0 },
            onZip = { page?.let { controller?.downloadZip(it) } },
            onCreateLink = { page?.let { controller?.createLink(it) } },
            onCopyLink = { url -> scope.launch { clipboard.setClipEntry(ClipEntry(sensitiveClip(clipLabel, url))) } },
            onShareLink = { url -> shareLink(context, url) },
            onTurnOffLink = { controller?.turnOffLink(it) },
            onReloadLinks = { controller?.loadLinks() },
        ),
    )
    val labels = page?.labels.orEmpty()
    ui.form?.let { form ->
        ComplianceFormDialog(
            form = form,
            labels = labels,
            saveOffline = ui.saveOffline,
            onEdit = { change -> controller?.edit(change) },
            onChooseFile = { picker?.launch(PICK_TYPES) },
            onSave = { controller?.save() },
            onClose = { controller?.closeForm() },
        )
    }
    ui.removing?.let { entry ->
        AlertDialog(
            onDismissRequest = { controller?.cancelRemove() },
            title = { Text(entry.title) },
            text = { Text(labels["removeConfirm"].orEmpty()) },
            confirmButton = {
                TextButton(onClick = { controller?.confirmRemove() }, modifier = Modifier.testTag("orgCompliance.remove.confirm")) {
                    Text(labels["remove"].orEmpty(), color = PPInk.RedText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { controller?.cancelRemove() }) { Text(labels["cancel"].orEmpty()) } },
        )
    }
}

/** iOS `ShareLink`: the phone's share sheet with the address as text. */
private fun shareLink(context: Context, url: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    try {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // No app can take it: nothing happens, as iOS's share sheet with no targets.
    }
}

/** Picks and zip work older than this are swept when the page opens. */
private const val STALE_MS = 24L * 60 * 60 * 1000

/** The file kinds the picker offers (iOS `allowedTypes`: PDF, JPEG, PNG, HEIC, HEIF, WebP); `uploadAllowed` decides. */
private val PICK_TYPES = arrayOf("application/pdf", "image/jpeg", "image/png", "image/heic", "image/heif", "image/webp")

/** A [ComplianceProblem] in words: the rulebook's own, else the iPhone's (and web's) around them. */
@Composable
internal fun problemText(problem: ComplianceProblem): String = when (problem) {
    is ComplianceProblem.Words -> problem.text
    ComplianceProblem.RulesUnavailable -> stringResource(R.string.engine_failed)
    ComplianceProblem.ChooseFile -> stringResource(R.string.compliance_choose_file_first)
    is ComplianceProblem.SaveFailed -> problem.message?.takeIf { it.isNotBlank() } ?: stringResource(R.string.compliance_not_saved)
    is ComplianceProblem.ZipTooMany -> stringResource(R.string.compliance_zip_too_many, problem.max)
    is ComplianceProblem.ZipNotDownloaded -> stringResource(R.string.compliance_zip_not_downloaded, problem.title)
    is ComplianceProblem.ZipCannotOpen -> stringResource(R.string.compliance_zip_cannot_open, problem.title)
    // One shared wording with the claims form (known issue #71, P126).
    ComplianceProblem.LocationNotRemoved -> stringResource(R.string.pay_claims_location_not_removed)
}

/** The page's change actions (wave 6 slice 3). The defaults do nothing (read-only tests). */
class ComplianceActionsUi(
    val onUpload: (ComplianceSectionView) -> Unit = {},
    val onEdit: (ComplianceSectionView, ComplianceEntryView) -> Unit = { _, _ -> },
    val onReplace: (ComplianceSectionView, ComplianceEntryView) -> Unit = { _, _ -> },
    val onRemove: (ComplianceEntryView) -> Unit = {},
    val onToggle: (ComplianceEntryView) -> Unit = {},
    val isTicked: (ComplianceEntryView) -> Boolean = { false },
    val chosenCount: (CompliancePage) -> Int = { 0 },
    val onZip: () -> Unit = {},
    val onCreateLink: () -> Unit = {},
    /** With the new link's address, as [onShareLink]. */
    val onCopyLink: (String) -> Unit = {},
    val onShareLink: (String) -> Unit = {},
    val onTurnOffLink: (ComplianceShareLinkRow) -> Unit = {},
    val onReloadLinks: () -> Unit = {},
)

/**
 * iOS `InsuranceAccreditationsView` for one state (tests): subtitle, the three stat chips, the tick line with Download
 * zip and Create share link and the link just made, one block per section with Upload and its rows (tick box, title,
 * issuer · reference · cover, the status in its tone, and the actions menu: View, Edit details, Replace file, Remove), and
 * the active share links with Turn off.
 */
@Composable
internal fun InsuranceAccreditationsContent(
    state: PageState<CompliancePage>,
    message: String?,
    onBack: () -> Unit,
    onView: (ComplianceEntryView) -> Unit,
    /** The path of the document being fetched to be opened ([InsuranceAccreditationsViewModel.opening]). */
    opening: String? = null,
    ui: ComplianceUi = ComplianceUi(),
    actions: ComplianceActionsUi = ComplianceActionsUi(),
) {
    val ready = (state as? PageState.Ready)?.value
    PPPage(
        systemBar = true,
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
                    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).spokenWhenItAppears().testTag("orgCompliance.message"))
                }
            }
            item { ShareAndZipBar(page, ui, actions) }
            page.sections.forEach { section ->
                item(key = "section.${section.key}") { SectionHeader(section, page.labels["upload"].orEmpty(), ui.mayChange) { actions.onUpload(section) } }
                item(key = "card.${section.key}") { SectionCard(section, page, ui, actions, opening, onView) }
            }
            if (ui.links.isNotEmpty() || ui.linksProblem != null) item(key = "links") { LinksBlock(ui, actions) }
        }
    }
}

/** iOS `shareAndZipBar`: the tick line, Download zip, Create share link, the link just made, and the greyed reason when offline. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShareAndZipBar(page: CompliancePage, ui: ComplianceUi, actions: ComplianceActionsUi) {
    val count = actions.chosenCount(page)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 12.dp).testTag("orgCompliance.zipBar"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (count == 0) stringResource(R.string.compliance_tick_hint, page.shareLinkDays) else stringResource(R.string.compliance_selected, count),
            style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("orgCompliance.selection"),
        )
        // Side by side as on the iPhone; one under the other where large text or a small phone has no room for both.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = actions.onZip, enabled = count > 0 && ui.mayZip, modifier = Modifier.testTag("orgCompliance.zip")) {
                Icon(Icons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.compliance_download_zip), fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = actions.onCreateLink, enabled = count > 0 && ui.mayShare, modifier = Modifier.testTag("orgCompliance.createLink"),
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
            ) {
                Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.compliance_create_link), fontWeight = FontWeight.SemiBold)
            }
            if (ui.zipping || ui.sharing) CircularProgressIndicator(Modifier.size(20.dp).testTag(if (ui.zipping) "orgCompliance.zipping" else "orgCompliance.sharing"), strokeWidth = 2.dp)
        }
        ui.createdLink?.let { CreatedLinkCard(it.url, page.shareLinkDays, busy = ui.sharing, actions) }
        when {
            ui.gateUnavailable -> RulesUnavailableRow("orgCompliance.offline", modifier = Modifier, style = MaterialTheme.typography.bodySmall, wordsTag = "orgCompliance.offline")
            ui.saveOffline != null -> Text(ui.saveOffline, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("orgCompliance.offline"))
            ui.zipOffline != null -> Text(ui.zipOffline, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("orgCompliance.offline"))
            ui.shareOffline != null -> Text(ui.shareOffline, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("orgCompliance.offline"))
        }
    }
}

/** The link just made (iOS, under the buttons): its address, which can be read only now, with Copy link and Share. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreatedLinkCard(url: String, days: Int, busy: Boolean, actions: ComplianceActionsUi) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.Card).padding(10.dp).testTag("orgCompliance.createdLink"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.compliance_link_heading, days), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
            modifier = Modifier.spokenWhenItAppears(),
        )
        // Not selectable, unlike the iPhone: a long press would copy it without the sensitive mark that Copy link gives it.
        Text(
            url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = PPInk.Ink, maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("orgCompliance.createdLink.url"),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = { actions.onCopyLink(url) }, enabled = !busy, modifier = Modifier.testTag("orgCompliance.createdLink.copy")) {
                Text(stringResource(R.string.compliance_copy_link), fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = { actions.onShareLink(url) }, enabled = !busy, modifier = Modifier.testTag("orgCompliance.createdLink.share")) {
                Text(stringResource(R.string.compliance_share_link), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * iOS `linksBlock`: the links that are on, each with Turn off. A row says how many documents it shares, as the iPhone and
 * the website both do, and the rulebook's `complianceShareLinkStatusText` when it stopped. Until when it works and how often
 * it was opened wait for the owner's words (Q83, known issue #1440).
 */
@Composable
private fun LinksBlock(ui: ComplianceUi, actions: ComplianceActionsUi) {
    Column(Modifier.fillMaxWidth().testTag("orgCompliance.links")) {
        GroupTitle(if (ui.linksRead) stringResource(R.string.compliance_active_links, ui.links.size) else stringResource(R.string.compliance_active_links_unread))
        when (val problem = ui.linksProblem) {
            null -> Unit
            ComplianceProblem.RulesUnavailable -> RulesUnavailableRow("orgCompliance.links", onRetry = actions.onReloadLinks)
            else -> Text(
                problemText(problem), style = MaterialTheme.typography.bodySmall, color = PPInk.RedText,
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp).spokenWhenItAppears().testTag("orgCompliance.links.message"),
            )
        }
        if (ui.links.isNotEmpty()) {
            PPCard(tag = "orgCompliance.links.card") {
                ui.links.forEachIndexed { index, link ->
                    val documents = pluralStringResource(R.plurals.compliance_link_documents, link.documentCount, link.documentCount)
                    val turnOff = spokenFor(stringResource(R.string.compliance_turn_off), documents)
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp).testTag("orgCompliance.link.${link.id}"),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BesideOrUnder(8.dp, Modifier.fillMaxWidth(), atEdge = true) {
                            Column {
                                Text(documents, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
                                link.stopped?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.RedText) }
                            }
                            TextButton(
                                onClick = { actions.onTurnOffLink(link) }, enabled = ui.mayShare,
                                modifier = Modifier.semantics { contentDescription = turnOff }.testTag("orgCompliance.link.${link.id}.turnOff"),
                            ) {
                                Text(
                                    stringResource(R.string.compliance_turn_off), fontWeight = FontWeight.SemiBold, color = if (ui.mayShare) PPInk.RedText else PPInk.Ink2,
                                    modifier = Modifier.spokenByItsRow(),
                                )
                            }
                        }
                    }
                    if (index < ui.links.lastIndex) RowDivider(start = 14.dp)
                }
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
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.textFor(colour))
        Text(label, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
    }
}

@Composable
private fun SectionHeader(section: ComplianceSectionView, uploadLabel: String, enabled: Boolean, onUpload: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag("orgCompliance.section.${section.key}"), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            GroupTitle("${section.title} · ${section.entries.size}")
            Text(section.helper, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(start = 28.dp, end = 16.dp, bottom = 6.dp))
        }
        TextButton(onClick = onUpload, enabled = enabled, modifier = Modifier.padding(end = 12.dp).testTag("orgCompliance.upload.${section.key}")) {
            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(uploadLabel, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SectionCard(section: ComplianceSectionView, page: CompliancePage, ui: ComplianceUi, actions: ComplianceActionsUi, opening: String?, onView: (ComplianceEntryView) -> Unit) {
    PPCard(tag = "orgCompliance.card.${section.key}") {
        if (section.entries.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(14.dp).testTag("orgCompliance.empty.${section.key}")) {
                Text(section.emptyTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(section.emptyBody, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
        } else {
            section.entries.forEachIndexed { index, entry ->
                EntryRow(section, entry, page, ui, actions, opening != null && opening == entry.path, onView)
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
    else -> PPInk.Ink2
}

@Composable
private fun EntryRow(section: ComplianceSectionView, entry: ComplianceEntryView, page: CompliancePage, ui: ComplianceUi, actions: ComplianceActionsUi, opening: Boolean, onView: (ComplianceEntryView) -> Unit) {
    // iOS joins the stored issuer, reference and the rulebook's cover text with " · " (display only).
    val detail = listOfNotNull(entry.issuer, entry.reference, entry.cover).filter { it.isNotEmpty() }.joinToString(" · ")
    val ticked = actions.isTicked(entry)
    val selectLabel = stringResource(R.string.compliance_select, entry.title)
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 8.dp).testTag("orgCompliance.row.${entry.section}.${entry.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = ticked,
            onCheckedChange = { actions.onToggle(entry) },
            modifier = Modifier.semantics { contentDescription = selectLabel }.testTag("orgCompliance.tick.${entry.section}.${entry.id}"),
        )
        Icon(
            if (entry.isPdf) Icons.Rounded.Description else Icons.Rounded.Image,
            contentDescription = null,
            tint = PPColor.Brand,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(entry.statusLabel, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(toneColour(entry.tone)))
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.testTag("orgCompliance.menu.${entry.section}.${entry.id}")) {
                val actionsLabel = stringResource(R.string.compliance_actions, entry.title)
                if (opening) CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = actionsLabel }.testTag("orgCompliance.opening.${entry.section}.${entry.id}"), strokeWidth = 2.dp)
                else Icon(Icons.Rounded.MoreHoriz, contentDescription = actionsLabel, tint = PPColor.Brand)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(page.viewLabel) }, onClick = { menu = false; onView(entry) }, modifier = Modifier.testTag("orgCompliance.view.${entry.section}.${entry.id}"))
                DropdownMenuItem(
                    text = { Text(page.labels["edit"].orEmpty()) }, enabled = ui.mayChange,
                    onClick = { menu = false; actions.onEdit(section, entry) }, modifier = Modifier.testTag("orgCompliance.edit.${entry.section}.${entry.id}"),
                )
                DropdownMenuItem(
                    text = { Text(page.labels["replace"].orEmpty()) }, enabled = ui.mayChange,
                    onClick = { menu = false; actions.onReplace(section, entry) }, modifier = Modifier.testTag("orgCompliance.replace.${entry.section}.${entry.id}"),
                )
                DropdownMenuItem(
                    text = { Text(page.labels["remove"].orEmpty(), color = if (ui.mayChange) PPInk.RedText else PPInk.Ink2) }, enabled = ui.mayChange,
                    onClick = { menu = false; actions.onRemove(entry) }, modifier = Modifier.testTag("orgCompliance.remove.${entry.section}.${entry.id}"),
                )
            }
        }
    }
}
