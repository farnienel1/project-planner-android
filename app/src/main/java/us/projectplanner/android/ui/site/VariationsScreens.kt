package us.projectplanner.android.ui.site

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import android.content.Context
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.AttachmentUploader
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.MaterialCatalogueData
import us.projectplanner.android.data.MaterialSuggestions
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.VariationEditor
import us.projectplanner.android.data.VariationFile
import us.projectplanner.android.data.VariationView
import us.projectplanner.android.data.VariationsData
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.organizationLogoUrl
import us.projectplanner.android.rulebook.materialOrderUnitDetails
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPSegmentedControl
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.NavyPill
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.figure
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.files.rememberAttachmentPicker
import us.projectplanner.android.ui.files.rememberFilledForm
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest
import us.projectplanner.android.ui.viewer.shareViewerFile
import us.projectplanner.android.ui.xlsx.XlsxParts
import us.projectplanner.android.data.FileReportPeople
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.ui.filereport.FileReportDialog
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportTarget
import us.projectplanner.android.ui.filereport.rememberFileReports
import us.projectplanner.android.ui.filereport.reportableClickable
import java.io.File
import javax.inject.Inject
import us.projectplanner.android.ui.theme.PPFamily

/**
 * A job's variations, live (RULEBOOK §22, [VariationsData]), and the Excel export ([VariationsExportController]). One per
 * page (keyed by the page).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class VariationsViewModel @Inject constructor(
    private val fetcher: StoredFileFetcher,
    private val saving: VariationEditor,
    private val uploads: AttachmentUploader,
    @ApplicationContext private val context: Context,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<VariationsData?>(null)
    private val _export = MutableStateFlow<VariationsExportController?>(null)
    private val _editor = MutableStateFlow<VariationEditorController?>(null)

    /** Add, Edit and the status control ([VariationEditorController]), once [open] has run. */
    val editor: StateFlow<VariationEditorController?> = _editor

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]), under the alert's own title. */
    override val failed: Flow<LateReason?>
        get() = _editor.flatMapLatest { it?.alert ?: flowOf(null) }.map { alert ->
            when {
                alert == null || alert.about == VariationAlert.About.EDIT -> null
                alert.error == VariationEditorError.Rules -> LateReason.NoRules(context.getString(alert.title))
                else -> LateReason.Words(context.resources.variationErrorText(alert.error), context.getString(alert.title))
            }
        }

    override fun failedTold() {
        _editor.value?.dismissAlert()
    }

    /** The Excel export's controller, once [open] has run. */
    val export: StateFlow<VariationsExportController?> = _export

    /** The export button's state ([VariationsExportController.ui]). */
    val exportUi: StateFlow<VariationsExportUi> = _export
        .flatMapLatest { it?.ui ?: flowOf(VariationsExportUi()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VariationsExportUi())

    val state: StateFlow<SiteState<VariationsPage>> = data
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        data.value = VariationsData(shared.engine, shared.organization(session), shared.listener, session, jobId, kind, viewModelScope)
        val evidence = VariationEvidenceTools(saving, uploads, uploads, AttachmentIntake.forApp(context, uploads, AttachmentPlace.Variation(jobId).kind))
        val controller = VariationEditorController(shared.engine, saving, MaterialSuggestions(shared.engine), viewModelScope, session, evidence)
        _editor.value = controller
        feed(controller, session, shared)
        _export.value = VariationsExportController(
            engine = shared.engine,
            scope = viewModelScope,
            logos = VariationWorkbookLogos(shared.engine, fetcher),
            writer = VariationWorkbookFiles { File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER) },
            timeZone = session.timeZone,
            logoUrl = { organizationLogoUrl(shared.engine, shared.listener, session.organizationId, VariationsExportController.LOGO_TIMEOUT_MS) },
        )
    }

    /** iOS `VariationsListView`, `VariationDetailView`: `VariationEditorSheet` is theirs. A save on its way carries on without its form. */
    override fun startAgain() {
        _editor.value?.cancel()
    }

    /**
     * What the form offers to pick from, read only while it is open (iOS `loadCatalogue`, `loadFirms`): the material
     * catalogue's names and, for people who see costs, the organisation's subcontractors, A to Z.
     */
    private fun feed(controller: VariationEditorController, session: Session, shared: SessionDataViewModel) {
        val isOpen = controller.editor.map { it != null }.distinctUntilChanged()
        val suggestions = MaterialSuggestions(shared.engine)
        val catalogue = MaterialCatalogueData(shared.engine, shared.listener, session, viewModelScope)
        viewModelScope.launch {
            isOpen.flatMapLatest { if (it) catalogue.state("") else emptyFlow() }.collectLatest { read ->
                val items = (read as? ReadState.Ready)?.value?.items ?: return@collectLatest
                controller.setPool(shared.engine.materialOrderUnitDetails()?.let { suggestions.pool(items, emptyList(), it) })
            }
        }
        viewModelScope.launch {
            controller.editor.map { it?.canSeeCosts == true }.distinctUntilChanged()
                .flatMapLatest { if (it) shared.organization(session).subcontractors else emptyFlow() }
                .collect { live ->
                    val firms = (live as? Live.Rows)?.items.orEmpty().mapNotNull { row -> row.text("id")?.let { it to row.text("name").orEmpty() } }
                    controller.setFirms(firms.sortedBy { it.second.lowercase() })
                }
        }
    }

    /**
     * Exports [page] as iOS `VariationsListView.exportWorkbook`: every variation as read, `canSeeVariationCosts`, the
     * organisation's currency and name, the job, and the person's name (else their email) for "Generated … by …".
     */
    fun exportWorkbook(session: Session, page: VariationsPage) {
        val name = session.user.text("displayName")?.trim()?.ifEmpty { null }
            ?: session.user.text("email")?.trim()?.ifEmpty { null }
            ?: session.email.orEmpty()
        _export.value?.export(
            VariationsExportRequest(
                variations = page.exportRows,
                includeCost = page.canSeeCosts,
                currency = page.currency,
                companyName = session.organizationName,
                jobNumber = page.job.jobNumber,
                jobName = page.job.siteName,
                generatedBy = name,
            ),
        )
    }
}

/** iOS system colours of the three statuses (orange, green, red), light or dark with the app. */
internal object VariationColors {
    val Open: Color get() = PPSystem.Orange
    val Submitted: Color get() = PPSystem.Green
    val Closed: Color get() = PPSystem.Red
    val Blue: Color get() = PPInk.Blue
    val Purple: Color get() = PPSystem.Purple

    fun of(status: String) = when (status) {
        "submitted" -> Submitted
        "closed" -> Closed
        else -> Open
    }
}

@Composable
internal fun statusTitle(status: String) = stringResource(
    when (status) {
        "submitted" -> R.string.variations_status_submitted
        "closed" -> R.string.variations_status_closed
        else -> R.string.variations_status_open
    },
)

@Composable
private fun statusDefinition(status: String) = stringResource(
    when (status) {
        "submitted" -> R.string.variations_definition_submitted
        "closed" -> R.string.variations_definition_closed
        else -> R.string.variations_definition_open
    },
)

// MARK: - List (iOS VariationsListView)

@Composable
fun VariationsListScreen(
    viewModel: VariationsViewModel,
    session: Session,
    shared: SessionDataViewModel,
    jobId: String,
    kind: String,
    onBack: () -> Unit,
    onTracker: () -> Unit = {},
    onOpen: (String) -> Unit,
) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val exportUi by viewModel.exportUi.collectAsStateWithLifecycle()
    val controller by viewModel.export.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var filter by rememberSaveable { mutableStateOf("all") }
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    UnderVariationForm(editor, state) {
        VariationsListContent(
            state.asPage(),
            filter,
            onFilter = { filter = it },
            onBack = onBack,
            onOpen = onOpen,
            export = exportUi,
            onExport = { viewModel.exportWorkbook(session, it) },
            onTracker = onTracker,
            onAdd = { editor?.openNew() },
        )
        // iOS `.sheet(item: $exportFile) { HSDocumentActivityView(activityItems: [file.url]) }`: the workbook, once.
        ShareOnceUnlocked(exportUi.share) { file ->
            shareViewerFile(context, file, XlsxParts.MIME_TYPE)
            controller?.shared()
        }
    }
}

/** [page] and the variation form over it ([variationEditorPage]): under the iPhone's sheet the page stays where it was scrolled to. */
@Composable
internal fun UnderVariationForm(controller: VariationEditorController?, state: SiteState<VariationsPage>, page: @Composable () -> Unit) =
    PageUnderSheet(covered = variationEditorPage(controller, state), page)

/**
 * The form over the page while it is open (iOS `.sheet { VariationEditorSheet }`), and what went wrong; true while it is open. It
 * is kept with the page for when Android closes the app behind the camera or a file picker ([rememberFilledForm]).
 */
@Composable
internal fun variationEditorPage(controller: VariationEditorController?, state: SiteState<VariationsPage>): Boolean {
    val filled = rememberFilledForm { controller?.filled() }
    val unreadable = stringResource(R.string.pay_claims_file_unreadable)
    val c = controller ?: return false
    val form by c.editor.collectAsStateWithLifecycle()
    val alert by c.alert.collectAsStateWithLifecycle()
    LaunchedEffect(state) {
        (state as? SiteState.Ready)?.let {
            c.setPage(it.value)
            if (it.value.allowed) filled.take()?.let { kept -> c.reopen(kept, unreadable) }
        }
    }
    val open = form
    if (open != null) {
        BackHandler(onBack = c::cancel)
        val picker = rememberAttachmentPicker(c::bringEvidence, c::mayPickEvidence, c::pickEvidence, c::evidenceFailed, several = c::evidenceRoom)
        VariationEditorContent(open, c, picker)
    }
    alert?.let { VariationAlertDialog(it, onDismiss = c::dismissAlert) }
    return open != null
}

/**
 * The list for one state (tests drive this). [filter] is `all`, `open`, `submitted` or `closed`; the segments group the
 * rulebook's own status of each variation (display only).
 */
@Composable
internal fun VariationsListContent(
    state: PageState<VariationsPage>,
    filter: String,
    onFilter: (String) -> Unit,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    export: VariationsExportUi = VariationsExportUi(),
    onExport: (VariationsPage) -> Unit = {},
    onTracker: () -> Unit = {},
    onAdd: () -> Unit = {},
) = Column(Modifier.fillMaxSize()) {
    Box(Modifier.weight(1f)) { VariationsListPage(state, filter, onFilter, onBack, onOpen, export, onExport, onTracker) }
    // iOS: "Add variation" stays at the foot of the list for everyone who may see the page (`WorkAccess.canAccessVariations`).
    (state as? PageState.Ready)?.value?.takeIf { it.allowed }?.let { AddVariationBar(VariationEditorController.canAdd(it), onAdd) }
}

@Composable
private fun VariationsListPage(
    state: PageState<VariationsPage>,
    filter: String,
    onFilter: (String) -> Unit,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    export: VariationsExportUi,
    onExport: (VariationsPage) -> Unit,
    onTracker: () -> Unit,
) {
    val page = (state as? PageState.Ready)?.value
    // "Open" is the rulebook's `openVariationCount`; the other segments group each variation's own (rulebook) status.
    val count = { status: String -> if (status == "open") page?.openCount ?: 0 else page?.variations?.count { it.status == status } ?: 0 }
    PPPage(
        title = stringResource(R.string.variations_title),
        tag = "variations",
        onBack = onBack,
        actions = {
            // iOS toolbar "square.and.arrow.up" ("Export variations to Excel"), greyed with no variations shown.
            if (page != null && page.allowed) ExportButton(export, enabled = page.variations.isNotEmpty()) { onExport(page) }
            // iOS toolbar "Tracker" (`VariationsListView`), while the tracker is on.
            if (page != null && page.allowed && page.trackerEnabled) {
                TextButton(onClick = onTracker, modifier = Modifier.testTag("variations.tracker")) {
                    Text(stringResource(R.string.variation_tracker_button), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        header = {
            // iOS `summaryCard` (VariationsListView.swift:204–208).
            NavyPageTitle(
                stringResource(R.string.variations_title), "variations", Modifier.padding(top = 12.dp),
                eyebrow = page?.job?.let { jobLine(it.jobNumber, it.siteName) }, subtitle = stringResource(R.string.variations_subtitle),
            )
            if (page != null && page.allowed) {
                val unread = (state as? PageState.Ready)?.unread
                HeaderStats(
                    listOfNotNull(
                        Triple(figure(page.variations.size.toString(), unread), stringResource(R.string.variations_stat_count), false),
                        Triple(figure(SiteText.hours(page.hours), unread), stringResource(R.string.variations_stat_hours), false),
                        page.cost?.let { Triple(it, stringResource(R.string.variations_stat_cost), false) },
                    ),
                    tag = "variations.stats",
                )
                if (unread == null) StatusBar(count("open"), count("submitted"), count("closed"))
            }
        },
    ) {
        stateItems(state, "variations") { ready ->
            if (!ready.allowed) {
                item { EmptyCard(stringResource(R.string.variations_not_allowed), "variations.notAllowed") }
                return@stateItems
            }
            export.notice?.let { notice -> item { ExportNotice(notice) } }
            item {
                FilterControl(
                    listOf(
                        "all" to stringResource(R.string.variations_filter_all, ready.variations.size),
                        "open" to stringResource(R.string.variations_filter_open, count("open")),
                        "submitted" to stringResource(R.string.variations_filter_submitted, count("submitted")),
                        "closed" to stringResource(R.string.variations_filter_closed, count("closed")),
                    ),
                    filter, onFilter,
                )
            }
            if (filter != "all") item {
                Text(
                    statusDefinition(filter),
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.Ink2,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PPInk.Card).padding(12.dp).testTag("variations.definition"),
                )
            }
            val shown = if (filter == "all") ready.variations else ready.variations.filter { it.status == filter }
            if (shown.isEmpty()) {
                item { UnavailableNotice(Icons.Rounded.CreateNewFolder, stringResource(R.string.variations_empty), "variations.empty", detail = stringResource(R.string.variations_subtitle)) }
            } else {
                itemsIndexed(shown, key = { index, variation -> "$index-${variation.id}" }) { _, variation -> VariationCard(variation) { onOpen(variation.id) } }
            }
        }
    }
}

@Composable
private fun ExportButton(export: VariationsExportUi, enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (export.preparing) R.string.variations_export_preparing else R.string.variations_export)
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .clickable(enabled = enabled && !export.preparing, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.testTag("variations.export"),
        contentAlignment = Alignment.Center,
    ) {
        if (export.preparing) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp).testTag("variations.export.preparing"))
        } else {
            Icon(Icons.Rounded.IosShare, contentDescription = null, tint = if (enabled) Color.White else PPColor.OnNavySecondary, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ExportNotice(notice: VariationsExportNotice) {
    when (notice) {
        is VariationsExportNotice.RulesUnavailable -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.engine_failed), color = PPInk.Ink2, modifier = Modifier.weight(1f).testTag("variations.export.rulesUnavailable"))
            TextButton(onClick = notice.retry, modifier = Modifier.testTag("variations.export.retry")) { Text(stringResource(R.string.try_again)) }
        }
        VariationsExportNotice.Failed -> Text(
            stringResource(R.string.viewer_cannot_open),
            color = PPInk.RedText,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp).padding(top = 12.dp).spokenWhenItAppears().testTag("variations.export.failed"),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusBar(open: Int, submitted: Int, closed: Int) {
    val total = maxOf(open + submitted + closed, 1).toFloat()
    Row(Modifier.fillMaxWidth().padding(top = 16.dp).height(6.dp).clip(CircleShape).background(PPColor.OnNavyFill)) {
        if (open > 0) Box(Modifier.weight(open / total).height(6.dp).background(VariationColors.Open))
        if (submitted > 0) Box(Modifier.weight(submitted / total).height(6.dp).background(VariationColors.Submitted))
        if (closed > 0) Box(Modifier.weight(closed / total).height(6.dp).background(VariationColors.Closed))
        val rest = 1f - (open + submitted + closed) / total
        if (rest > 0f) Spacer(Modifier.weight(rest))
    }
    // On to a second line where they do not fit beside each other (large text, a small phone): no count is cut.
    FlowRow(
        Modifier.padding(top = 10.dp).testTag("variations.counts"),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Legend(VariationColors.Open, stringResource(R.string.variations_filter_open, open))
        Legend(VariationColors.Submitted, stringResource(R.string.variations_filter_submitted, submitted))
        Legend(VariationColors.Closed, stringResource(R.string.variations_filter_closed, closed))
    }
}

@Composable
private fun Legend(colour: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = PPColor.OnNavySecondary)
    }
}

/** iOS `filterSegments`: one segmented control over the list, each status with its count. */
@Composable
private fun FilterControl(filters: List<Pair<String, String>>, filter: String, onFilter: (String) -> Unit) {
    PPSegmentedControl(
        filters.map { (id, _) -> PPSegment("variations.filter.$id") },
        selectedIndex = filters.indexOfFirst { it.first == filter },
        onSelect = { onFilter(filters[it].first) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 8.dp).testTag("variations.filter"),
    ) { index, selected -> SegmentWords(filters[index].second, selected) }
}

/**
 * A segment's words: one line, smaller where the phone has no room. The iPhone's control keeps its 13 pt whatever the
 * text size, so whatever that is these may shrink to 9 dp, never smaller: "Submitted 12" stays whole on the smallest phone.
 */
@Composable
private fun SegmentWords(text: String, selected: Boolean) = Text(
    text, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = PPSystem.Label,
    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
    autoSize = IosLineLimitShrink(13.sp, minScale = with(LocalDensity.current) { 9.dp.toSp().value } / 13f),
)

/** iOS `.saturation(0.85)` with `.opacity` on a card that is not open any more. */
private fun Modifier.quieter(opacity: Float): Modifier = if (opacity == 1f) this else alpha(opacity).drawWithContent {
    drawIntoCanvas { canvas ->
        val paint = Paint().apply { colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.85f) }) }
        canvas.saveLayer(Rect(Offset.Zero, size), paint)
        drawContent()
        canvas.restore()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VariationCard(variation: VariationView, onClick: () -> Unit) {
    val opacity = when (variation.status) {
        "submitted" -> 0.74f
        "closed" -> 0.54f
        else -> 1f
    }
    PPCard(Modifier.quieter(opacity), tag = "variations.row.${variation.id}", onClick = onClick, radius = 20.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SitePill(variation.voNumber, VariationColors.Blue, VariationColors.Blue.copy(alpha = 0.12f))
                if (variation.fromTracker) {
                    Spacer(Modifier.width(6.dp))
                    SitePill(stringResource(R.string.variations_from_tracker), VariationColors.Purple, VariationColors.Purple.copy(alpha = 0.12f))
                }
                Spacer(Modifier.weight(1f))
                val colour = VariationColors.of(variation.status)
                SitePill(statusTitle(variation.status), colour, colour.copy(alpha = 0.16f), tag = "variations.row.${variation.id}.status")
            }
            // iOS: `.headline` rounded (semibold) (VariationsListView.swift:283–285).
            Text(variation.heading.ifEmpty { stringResource(R.string.variations_untitled) }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded, color = PPInk.Ink)
            if (variation.previousNumbers.isNotEmpty()) {
                Text(stringResource(R.string.variations_was, variation.previousNumbers.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
            if (variation.description.isNotEmpty()) {
                Text(variation.description, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            // On to a second line where they do not fit beside each other (large text, a small phone): the cost and the files are not cut.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                SiteChip(stringResource(R.string.variations_hrs_chip, SiteText.hours(variation.hours)))
                SiteChip(pluralStringResource(R.plurals.variation_editor_materials, variation.materialsCount, variation.materialsCount))
                variation.cost?.let { SiteChip(it) }
                val files = pluralStringResource(R.plurals.variation_editor_evidence_files, variation.evidenceCount, variation.evidenceCount)
                Row(
                    Modifier.clip(CircleShape).background(PPInk.SlateTint)
                        .clearAndSetSemantics { contentDescription = files; testTag = "variations.row.${variation.id}.files" }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(13.dp))
                    Text(variation.evidenceCount.toString(), style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2)
                }
            }
            Text(stringResource(R.string.variations_raised_by, variation.raisedBy, variation.raisedOn), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
        }
    }
}

// MARK: - Detail (iOS VariationDetailView)

@Composable
fun VariationDetailScreen(viewModel: VariationsViewModel, session: Session, shared: SessionDataViewModel, variationId: String, jobId: String, kind: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    UnderVariationForm(editor, state) {
        val statusBusy = editor?.statusBusy?.collectAsStateWithLifecycle()?.value == true
        val opening = editor?.opening?.collectAsStateWithLifecycle()?.value == variationId
        // iOS `VariationEvidenceViewer`: `InAppRemoteDocumentViewer(title: "Evidence")`, noun "document" (parity A24).
        var viewing by rememberFileViewerRequest()
        val title = stringResource(R.string.viewer_evidence_title)
        val noun = stringResource(R.string.viewer_noun_document)
        // iOS `evidenceThumb`'s `.contextMenu { FileReportMenuButton(surface: "variation_evidence", …) }` (A24 / D1).
        val reports = rememberFileReports()
        var reporting by rememberFileReportTarget()
        CompositionLocalProvider(LocalFileReports provides reports) {
            VariationDetailContent(
                state.asPage(), variationId, session.timeZone, onBack = onBack,
                onOpenFile = { file -> file.url?.let { viewing = FileViewerRequest(it, title, noun) } },
                onReportFile = { reporting = it },
                onEdit = { editor?.openEdit(variationId) },
                onStatus = { editor?.setStatus(variationId, it) },
                statusBusy = statusBusy,
                opening = opening,
                viewerUserId = session.uid,
            )
        }
        viewing?.let { FileViewerDialog(it, onClose = { viewing = null }) }
        reporting?.let { FileReportDialog(it, session, reports, onClose = { reporting = null }) }
    }
}

/** One variation for one state (tests drive this). A variation that is gone (or removed) says "Variation not found". */
@Composable
internal fun VariationDetailContent(
    state: PageState<VariationsPage>,
    variationId: String,
    timeZone: String,
    onBack: () -> Unit,
    onOpenFile: (VariationFile) -> Unit,
    onReportFile: (FileReportTarget) -> Unit = {},
    onEdit: () -> Unit = {},
    onStatus: (String) -> Unit = {},
    statusBusy: Boolean = false,
    opening: Boolean = false,
    /** Who looks at it: evidence they uploaded themselves is not theirs to report. */
    viewerUserId: String? = null,
) {
    val ready = (state as? PageState.Ready)?.value
    val variation = ready?.variations?.firstOrNull { it.id == variationId }
    PPPage(
        title = variation?.voNumber?.takeIf { it.isNotEmpty() } ?: stringResource(R.string.variation_title),
        tag = "variation",
        onBack = onBack,
        // iOS toolbar "Edit", for everyone who may see the page.
        actions = {
            if (variation != null && ready.allowed) {
                TextButton(onClick = onEdit, enabled = !opening, modifier = Modifier.testTag("variation.edit")) {
                    // The variation is read first, which can take a moment on a slow connection.
                    if (opening) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp).testTag("variation.edit.busy"), color = Color.White, strokeWidth = 2.dp)
                    Text(stringResource(R.string.variation_edit), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        header = { if (variation != null) DetailHeader(variation) },
    ) {
        stateItems(state, "variation") { ready ->
            val shown = ready.variations.firstOrNull { it.id == variationId }
            if (shown == null || !ready.allowed) {
                item { UnavailableNotice(Icons.Rounded.Folder, stringResource(R.string.variation_not_found), "variation.notFound") }
                return@stateItems
            }
            item {
                PPCard(tag = "variation.status") {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.variation_status).uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
                        Spacer(Modifier.height(8.dp))
                        StatusControl(shown, enabled = !statusBusy && !opening, onStatus)
                        Text(stringResource(R.string.variation_status_who), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 8.dp).testTag("variation.status.who"))
                    }
                }
                Text(statusDefinition(shown.status), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            }
            item { SectionTitle(stringResource(R.string.variation_labour, SiteText.hours(shown.hours))) }
            item {
                PPCard(tag = "variation.labour") {
                    if (shown.labour.isEmpty()) EmptyLine(stringResource(R.string.variation_no_labour))
                    shown.labour.forEachIndexed { index, line ->
                        if (index > 0) RowDivider()
                        LineRow(Icons.Rounded.Person, PPFamily.People, line.trade, null, line.text, null)
                    }
                }
            }
            item { SectionTitle(stringResource(R.string.variation_materials)) }
            item {
                PPCard(tag = "variation.materials") {
                    if (shown.materials.isEmpty()) EmptyLine(stringResource(R.string.variation_no_materials))
                    shown.materials.forEachIndexed { index, line ->
                        if (index > 0) RowDivider()
                        LineRow(Icons.Rounded.Inventory2, PPFamily.Trade, line.name, null, line.quantity, null)
                    }
                }
            }
            val cost = shown.cost
            if (cost != null && shown.costLines.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.variation_costs, cost)) }
                item {
                    PPCard(tag = "variation.costs") {
                        shown.costLines.forEachIndexed { index, line ->
                            if (index > 0) RowDivider()
                            LineRow(if (line.subcontractor) Icons.Rounded.Groups else Icons.Rounded.EditNote, PPFamily.Trade, line.title, line.detail.ifEmpty { null }, line.total, line.each, valueColour = PPInk.Ink)
                        }
                    }
                }
            }
            item { SectionTitle(stringResource(R.string.variation_evidence)) }
            if (shown.evidence.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.variation_evidence_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = PPColor.Danger,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(PPInk.Card).padding(16.dp).testTag("variation.noEvidence"),
                    )
                }
            } else {
                item {
                    EvidenceGrid(shown.evidence) { file, tile ->
                        // Not on the person's own uploads, as iOS (`fileReportAllowed`).
                        val report = FileReportTarget(VARIATION_EVIDENCE_SURFACE, shown.id, file.storagePath, file.name)
                        // While the form is about to come over the page nothing opens under it, to be there again once it closes.
                        EvidenceTile(file, report, FileReportPeople(viewerUserId, uploadedByUserId = file.uploadedByUid), { if (!opening) onReportFile(it) }, tile, enabled = !opening) { onOpenFile(file) }
                    }
                }
            }
            val removedHeading = shown.removedHeading
            if (removedHeading != null) {
                item { SectionTitle(removedHeading) }
                item {
                    PPCard(tag = "variation.removedEvidence") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            shown.removed.forEach { entry ->
                                Column {
                                    Text(entry.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                                    // iOS `.textSelection(.enabled)`: where the kept file is can be copied.
                                    SelectionContainer { Text(entry.path, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                                    Text(
                                        if (entry.removedAtMs == null) stringResource(R.string.variation_removed_by, entry.removedBy)
                                        else stringResource(R.string.variation_removed_by_on, entry.removedBy, SiteText.moment(entry.removedAtMs, timeZone)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PPInk.Ink2,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item { SectionTitle(stringResource(R.string.variation_history)) }
            item {
                PPCard(tag = "variation.history") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HistoryLine(stringResource(R.string.variation_history_raised, shown.raisedBy, SiteText.moment(shown.createdAtMs, timeZone)))
                        shown.statusHistory.filter { it.status != "open" }.forEach { step ->
                            val label = if (step.status in listOf("submitted", "closed")) statusTitle(step.status) else step.status
                            HistoryLine(stringResource(R.string.variation_history_status, label, step.byName, SiteText.moment(step.atMs, timeZone)))
                        }
                        shown.numberHistory.forEach { (from, to) -> HistoryLine("$from → $to") }
                    }
                }
            }
        }
    }
}

/** iOS `statusControl`: Open | Submitted | Closed; the current one again does nothing, Submitted asks "Submit to client?" first. */
@Composable
private fun StatusControl(variation: VariationView, enabled: Boolean, onStatus: (String) -> Unit) {
    var submitting by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.variation_status_of, variation.voNumber)
    PPSegmentedControl(
        STATUSES.map { PPSegment("variation.status.$it", enabled) },
        selectedIndex = STATUSES.indexOf(variation.status),
        onSelect = { index ->
            val status = STATUSES[index]
            when {
                status == variation.status -> Unit
                status == "submitted" -> submitting = true
                else -> onStatus(status)
            }
        },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }.testTag("variation.status.control"),
    ) { index, selected ->
        SegmentWords(statusTitle(STATUSES[index]), selected)
    }
    if (submitting) SubmitVariationDialog(onSubmit = { submitting = false; onStatus("submitted") }, onCancel = { submitting = false })
}

/** `VARIATION_STATUSES`' order, as the filters above and iOS's picker show them. */
private val STATUSES = listOf("open", "submitted", "closed")

@Composable
private fun DetailHeader(variation: VariationView) {
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        NavyPill(variation.voNumber)
        if (variation.fromTracker) {
            Spacer(Modifier.width(8.dp))
            NavyPill(stringResource(R.string.variations_from_tracker), icon = Icons.AutoMirrored.Rounded.ListAlt)
        }
        Spacer(Modifier.weight(1f))
        val colour = VariationColors.of(variation.status)
        Row(Modifier.clip(CircleShape).background(colour.copy(alpha = 0.28f)).border(0.5.dp, colour.copy(alpha = 0.6f), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(colour))
            Spacer(Modifier.width(5.dp))
            Text(statusTitle(variation.status), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.testTag("variation.header.status"))
        }
    }
    if (variation.heading.isNotEmpty()) {
        // iOS: `.title2` rounded bold (VariationDetailView.swift:213–215).
        Text(variation.heading, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, modifier = Modifier.padding(top = 14.dp))
    }
    if (variation.description.isNotEmpty()) {
        Text(variation.description, style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary, modifier = Modifier.padding(top = 6.dp))
    }
    HeaderStats(
        listOfNotNull(
            Triple(SiteText.hours(variation.hours), stringResource(R.string.variation_stat_hours), false),
            Triple(variation.materialsCount.toString(), stringResource(R.string.variation_stat_materials), false),
            Triple(variation.evidenceCount.toString(), stringResource(R.string.variation_stat_evidence), variation.evidenceCount == 0),
            variation.cost?.let { Triple(it, stringResource(R.string.variations_stat_cost), false) },
        ),
        tag = "variation.stats",
    )
}

@Composable
private fun EmptyLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp))
}

@Composable
private fun LineRow(icon: androidx.compose.ui.graphics.vector.ImageVector, family: PPFamily, title: String, detail: String?, value: String, valueDetail: String?, valueColour: Color = PPInk.Ink2) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, family, size = 31.dp)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColour)
            valueDetail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        }
    }
}

/** iOS `LazyVGrid(columns: [GridItem(.adaptive(minimum: 90), spacing: 8)])`: as many tiles of one width as fit in the row. */
@Composable
private fun EvidenceGrid(files: List<VariationFile>, tile: @Composable (VariationFile, Modifier) -> Unit) {
    BoxWithConstraints(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        val across = ((maxWidth + 8.dp) / 98.dp).toInt().coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            files.chunked(across).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    row.forEach { tile(it, Modifier.weight(1f)) }
                    repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun EvidenceTile(file: VariationFile, report: FileReportTarget, people: FileReportPeople, onReport: (FileReportTarget) -> Unit, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    val menu = rememberFileReportMenu(report, people)
    Box(modifier) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 80.dp).clip(RoundedCornerShape(16.dp)).background(PPInk.Card)
                .then(if (enabled) Modifier.reportableClickable(menu, if (file.url != null) onClick else null) else Modifier)
                .padding(8.dp).testTag("variation.evidence.${file.id}"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconTile(if (file.pdf) Icons.Rounded.Description else Icons.Rounded.Image, PPFamily.Plan, size = 36.dp)
            Spacer(Modifier.height(6.dp))
            Text(file.name, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (file.url == null) Text(stringResource(R.string.variation_file_unavailable), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2, maxLines = 2)
        }
        FileReportMenu(menu, "variation.evidence.${file.id}", onReport)
    }
}

/** iOS `FileReportTarget(surface: "variation_evidence", …)`: the rulebook's `FILE_REPORT_SURFACES` code for evidence. */
private const val VARIATION_EVIDENCE_SURFACE = "variation_evidence"

@Composable
private fun HistoryLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink, modifier = Modifier.fillMaxWidth())
}
