package us.projectplanner.android.ui.subcontractors

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.CatalogueState
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.FirmDocuments
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorDocumentEditor
import us.projectplanner.android.data.SubcontractorFirmEditing
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.WorkCatalogueData
import us.projectplanner.android.data.firmDocuments
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.subcontractorDocumentExpiryDateText
import us.projectplanner.android.rulebook.subcontractorFirmsPage
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.tidyUkPostcodesInText
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.NavyEyebrow
import us.projectplanner.android.ui.components.NavyPill
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.figure
import us.projectplanner.android.ui.components.record
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.pickedFacts
import us.projectplanner.android.ui.materials.NavyCircleAction
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.orgsettings.PhoneLogoRedraw
import us.projectplanner.android.ui.people.TradeInventory
import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest
import java.io.File
import javax.inject.Inject
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.ui.clients.CataloguePage
import us.projectplanner.android.ui.clients.mayOpen
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel

/** One firm operative (contact) as the reader gives it. Names only: no logins. */
data class FirmPersonUi(val id: String, val name: String, val trade: String?, val email: String?)

/** One firm (`parseSubcontractorDocument`), display only. */
data class FirmUi(
    val id: String,
    val name: String,
    val trade: String,
    val website: String?,
    val address: String?,
    val people: List<FirmPersonUi>,
    /** The reader's own row (`parseSubcontractorDocument`), what the editors open; null in tests of the page alone. */
    val row: JsonObject? = null,
)

/**
 * The list page: every firm ([firms], what the header counts), and under the trade chips and the search [shown]
 * (`subcontractorFirmList`). [trades] are `subcontractorTrades`, [trade] the chip picked (null: [allTrades], "All").
 */
data class SubcontractorsUi(
    val firms: List<FirmUi>,
    val canManage: Boolean,
    val shown: List<FirmUi> = firms,
    val trades: List<String> = emptyList(),
    val trade: String? = null,
    val allTrades: String = "",
)

internal fun firmUi(f: JsonObject) = FirmUi(
    row = f,
    id = f.text("id").orEmpty(),
    name = f.text("name").orEmpty(),
    trade = f.text("subcontractorType").orEmpty(),
    website = f.text("website")?.trim()?.ifEmpty { null },
    address = f.text("address")?.trim()?.ifEmpty { null },
    people = (f["contacts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { c ->
        FirmPersonUi(
            id = c.text("id").orEmpty(),
            name = c.text("name").orEmpty(),
            trade = c.text("tradeType")?.trim()?.ifEmpty { null } ?: c.text("position")?.trim()?.ifEmpty { null },
            email = c.text("email")?.trim()?.ifEmpty { null },
        )
    },
)

/** iOS initials: the first letters of the first two words, "SC" when none. */
internal fun firmInitials(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().toString() }.ifEmpty { "SC" }

/** A firm's documents section: not shown, loading, no rulebook answer, or the documents. */
sealed interface FirmDocumentsState {
    /** Not shown: the rulebook gives this person no Sub contractors page, or the firm is not listed. */
    data object Hidden : FirmDocumentsState
    data object Loading : FirmDocumentsState
    data object RulesUnavailable : FirmDocumentsState
    /** [mayChange]: `canManageSubcontractors`. Without it they are only read: no Upload, Edit expiry or Remove. */
    data class Ready(val documents: FirmDocuments, val mayChange: Boolean = true) : FirmDocumentsState
}

/**
 * What of the [stored] firm's documents the person sees (RULEBOOK §35, 1.188.0, point 73): whoever has the page reads them,
 * the company's creator with no admin mark included, and [manage] (`canManageSubcontractors`, who has the page too) changes
 * them. [mayOpenPage] is asked only of somebody who may not change them.
 */
internal suspend fun firmDocumentsState(
    engine: RulebookEngine, session: Session, stored: StoredDocument, manage: Boolean, nowMs: Long, mayOpenPage: suspend () -> Boolean?,
): FirmDocumentsState {
    if (!manage && !(mayOpenPage() ?: return FirmDocumentsState.RulesUnavailable)) return FirmDocumentsState.Hidden
    return engine.firmDocuments(stored.id, stored.data, session.organizationId, nowMs, session.timeZone)
        ?.let { FirmDocumentsState.Ready(it, mayChange = manage) } ?: FirmDocumentsState.RulesUnavailable
}

/**
 * Sub contractors and a firm's details: one session's [WorkCatalogueData], the firm and operative editors
 * ([SubcontractorFirmEditorController]), and the firm's Insurance and RAMS documents (wave 6 slice 4a): shown and changed only through the rulebook ([SubcontractorDocumentEditor],
 * [firmDocuments]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SubcontractorsViewModel @Inject constructor(
    editor: SubcontractorDocumentEditor,
    private val firmEditing: SubcontractorFirmEditing,
    sends: PageSends,
    @ApplicationContext private val context: Context,
) : ViewModel(), ExpiryDays, StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<WorkCatalogueData?>(null)
    private val firmId = MutableStateFlow<String?>(null)
    private var engine: RulebookEngine? = null
    private var listener: PlannedListener? = null
    private var session: Session? = null
    private val retry = MutableStateFlow(0)

    private val page = data.flatMapLatest { it?.subcontractors ?: flowOf(CatalogueState.Loading) }

    private val _query = MutableStateFlow("")
    /** The search box as typed (iOS "Search firms or trades…"). */
    val query: StateFlow<String> = _query
    private val trade = MutableStateFlow<String?>(null)

    fun search(text: String) {
        _query.value = text
    }

    /** A trade chip; null: "All". */
    fun chooseTrade(value: String?) {
        trade.value = value
    }

    /** The firms by name under the chip and the search (`subcontractorFirmList`), with the company's trades (`subcontractorTrades`). */
    val list: StateFlow<PageState<SubcontractorsUi>> = combine(page, _query, trade) { state, query, trade -> Triple(state, query, trade) }
        .mapLatest { (state, query, trade) ->
            val ready = state as? CatalogueState.Ready ?: return@mapLatest state.toPage { SubcontractorsUi(emptyList(), false) }
            controller.value?.firms = ready.value.firms
            val shown = engine?.subcontractorFirmsPage(ready.value.firms, trade, query) ?: return@mapLatest PageState.RulesUnavailable
            ready.toPage {
                SubcontractorsUi(it.firms.map(::firmUi), it.canManage, shown.firms.map(::firmUi), shown.trades, trade, shown.allTrades)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    private val _controller = MutableStateFlow<SubcontractorFirmEditorController?>(null)
    /** The firm and operative sheets of this session. */
    val controller: StateFlow<SubcontractorFirmEditorController?> = _controller

    /** Whether this person may add and change firms and operatives (`canManageSubcontractors`), on a firm's page. */
    val mayManage: StateFlow<Boolean> = page.map { state ->
        val ready = state as? CatalogueState.Ready
        ready?.let { controller.value?.firms = it.value.firms }
        ready?.value?.canManage == true
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** The firm, or null when it is not (or no longer) listed. */
    /** While it is not listed and the list is cache-only, waits for the server (then "not found", offline). */
    val firm: StateFlow<PageState<FirmUi?>> = combine(data, firmId) { d, id -> d to id }
        .flatMapLatest { (d, id) -> d?.item(d.subcontractors) { p -> p.firms.firstOrNull { it.text("id") == id } } ?: flowOf(CatalogueState.Loading) }
        .mapLatest { state ->
            // iOS shows the address through `UKPostcodeText.tidyAddress`; as stored without an answer.
            val address = ((state as? CatalogueState.Ready)?.value)?.text("address")?.let { engine?.tidyUkPostcodesInText(it) }
            state.toPage { row -> row?.let(::firmUi)?.let { if (address == null) it else it.copy(address = address.trim().ifEmpty { null }) } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /**
     * The firm's documents (iOS `SubcontractorDocumentsSection`), from its stored document: `parseSubcontractorDocuments`
     * and each expiry's words on the organisation's day ([firmDocuments]). Who sees them: [firmDocumentsState].
     */
    val documents: StateFlow<FirmDocumentsState> = combine(data, firmId, retry) { d, id, _ -> d to id }
        .flatMapLatest { (d, id) ->
            d?.item(d.subcontractors) { p -> p.stored.firstOrNull { it.id == id }?.let { stored -> stored to p.canManage } } ?: flowOf(CatalogueState.Loading)
        }
        .mapLatest { state ->
            when (state) {
                CatalogueState.Loading -> FirmDocumentsState.Loading
                CatalogueState.RulesUnavailable -> FirmDocumentsState.RulesUnavailable
                is CatalogueState.Ready -> {
                    val (stored, manage) = state.value ?: return@mapLatest FirmDocumentsState.Hidden
                    val (s, rules) = (session ?: return@mapLatest FirmDocumentsState.Loading) to (engine ?: return@mapLatest FirmDocumentsState.Loading)
                    firmDocumentsState(rules, s, stored, manage, System.currentTimeMillis()) {
                        listener?.let { mayOpen(rules, it, s, CataloguePage.SubContractors) }
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FirmDocumentsState.Loading)

    /** The documents section's sheets, messages and actions. */
    val docs = SubcontractorDocumentsController(
        editor, viewModelScope,
        DocumentWords(
            notUploadedPrefix = context.getString(R.string.subdocs_not_uploaded_prefix),
            notSaved = context.getString(R.string.subdocs_not_saved),
            rulesUnavailable = context.getString(R.string.engine_failed),
            photoUnreadable = context.getString(R.string.upload_photo_unreadable),
        ),
        redraw = PhoneLogoRedraw(::pickFolder, shrinkPng = false),
        sendScope = sends,
    )

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]): a firm or an operative, else a document. */
    override val failed: Flow<LateReason?> get() = combine(_controller.flatMapLatest { it?.failed ?: flowOf(null) }, docs.failed) { firm, document -> firm ?: document }

    override fun failedTold() {
        val firms = _controller.value
        if (firms?.failed?.value != null) firms.dismissNotSaved() else docs.failedTold()
    }

    /** The firm's alert, until its OK; a document's line stays under its section. */
    override val unread: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }

    fun open(session: Session, shared: SessionDataViewModel, firm: String? = null) {
        firmId.value = firm
        this.session = session
        engine = shared.engine
        listener = shared.listener
        if (firm != null) {
            docs.open(session, firm)
            sweepPickFolder()
        }
        if (data.value != null) return
        _controller.value = SubcontractorFirmEditorController(shared.engine, firmEditing, viewModelScope, session) { company, trades ->
            TradeInventory.remember(context, company, trades)
        }.also { it.pageOpened() }
        data.value = WorkCatalogueData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope)
    }

    /** iOS `SubcontractorsView`: `searchText`, `selectedTradeFilter` and every sheet of it and of a firm's page are the views' own. */
    override fun startAgain() {
        search("")
        chooseTrade(null)
        // An operative's sheet over the firm's, then the firm's; a save on its way carries on.
        repeat(2) { _controller.value?.cancel() }
        docs.pageClosed()
    }

    /** Try again after no rulebook answer: the documents and the gate are asked again. */
    fun retryDocuments() {
        retry.value++
        docs.refreshGate()
    }

    /** Today on the organisation's calendar (`dayKeyInOrganizationZone`), the date pickers' first day. Null without an answer. */
    override suspend fun organisationToday(): String? {
        val s = session ?: return null
        return engine?.dayKeyInOrganizationZone(DailyOverviewInput.iso(System.currentTimeMillis()), s.timeZone)
    }

    /** `subcontractorDocumentExpiryDateText(day)`: "3 Mar 2027". Null without an answer. */
    override suspend fun dayText(dayKey: String): String? = engine?.subcontractorDocumentExpiryDateText(dayKey)

    /** Where picked files are copied before upload (deleted once uploaded or dropped). */
    private val pickDir: File get() = File(context.cacheDir, "subcontractor-documents")

    /** The picked copies' folder, made if missing. Call it off the main thread ([copyPicked] does). */
    fun pickFolder(): File = pickDir.apply { mkdirs() }

    /**
     * Copies the picked [uris] for [kind] into [pickFolder] and hands them to [docs] (which checks each and draws a
     * photo again). Runs in the view model's scope, so a rotation or leaving the page does not leave half-copied files.
     * A file over the cap is refused before it is copied (the picker's size). Once the page has closed the rest is not copied.
     */
    fun adoptPicked(kind: String, label: String, uris: List<Uri>) {
        val pick = docs.copying(kind)
        viewModelScope.launch {
            val files = mutableListOf<PendingFile>()
            val refusals = mutableListOf<String>()
            for (uri in uris) {
                if (!docs.wanted(pick)) break
                val facts = pickedFacts(context, uri)
                val name = facts?.name.orEmpty()
                val refusal = facts?.size?.let { size -> docs.refusalBeforeCopy(name, facts?.type, size) }
                if (refusal != null) {
                    refusals += docs.line(name, refusal)
                    continue
                }
                val copy = copyPicked(context, uri, ::pickFolder, "subdoc", name)
                if (copy == null) {
                    refusals += docs.line(name, context.getString(R.string.pay_claims_file_unreadable))
                    continue
                }
                files += PendingFile(UploadSource(copy, name, facts?.type, photo = false), name)
            }
            docs.picked(kind, label, files, refusals, pick)
        }
    }

    /** Deletes picked copies over a day old that a crash or a killed process left behind (not ones in use now). */
    private fun sweepPickFolder() {
        viewModelScope.launch(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - PICK_COPY_MAX_AGE_MS
            pickFolder().listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        }
    }

    private companion object {
        /** How long a leftover picked copy is kept (a housekeeping limit for the app's cache, not a rule). */
        const val PICK_COPY_MAX_AGE_MS = 24L * 60 * 60 * 1000
    }

    private fun <T, R> CatalogueState<T>.toPage(map: (T) -> R): PageState<R> = when (this) {
        CatalogueState.Loading -> PageState.Loading
        CatalogueState.RulesUnavailable -> PageState.RulesUnavailable
        is CatalogueState.Ready -> PageState.Ready(map(value), failedSources > 0 || offline, unread, missing)
    }
}

/** iOS `searchBar`, on the navy header. */
@Composable
private fun FirmSearch(query: String, onSearch: (String) -> Unit, tag: String) {
    OutlinedTextField(
        value = query,
        onValueChange = onSearch,
        placeholder = { Text(stringResource(R.string.subcontractors_search)) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = PPColor.OnNavySecondary) },
        singleLine = true,
        // iOS `.textInputAutocapitalization(.never)` and `.autocorrectionDisabled()`: a firm's name is searched as typed.
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Color.White,
            focusedContainerColor = PPColor.OnNavyFill, unfocusedContainerColor = PPColor.OnNavyFill,
            focusedBorderColor = PPColor.OnNavyStroke, unfocusedBorderColor = PPColor.OnNavyStroke,
            focusedPlaceholderColor = PPColor.OnNavySecondary, unfocusedPlaceholderColor = PPColor.OnNavySecondary,
        ),
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp).spokenHint(stringResource(R.string.subcontractors_search), query).testTag(tag),
    )
}

/** iOS `tradeFilterRow`: "All", then the company's trades. */
@Composable
private fun TradeChips(ui: SubcontractorsUi, tag: String, onTrade: (String?) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp).horizontalScroll(rememberScrollState()).testTag("$tag.trades"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf<String?>(null) + ui.trades).forEach { trade ->
            val selected = trade == ui.trade
            Text(
                trade ?: ui.allTrades, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = if (selected) PPColor.Navy else Color.White,
                modifier = Modifier.clip(CircleShape).background(if (selected) Color.White else PPColor.OnNavyFill)
                    .selectable(selected, role = Role.Tab) { onTrade(trade) }.padding(horizontal = 12.dp, vertical = 7.dp).testTag("$tag.trade.${trade ?: ui.allTrades}"),
            )
        }
    }
}

/** iOS trade colours (presentation): electrical, plumbing, carpentry, drylining, bricklaying, mechanical, else violet. */
private data class TradeColours(val foreground: Color, val background: Color, val gradient: List<Color>)

private fun rgb(r: Double, g: Double, b: Double) = Color(r.toFloat(), g.toFloat(), b.toFloat())

private fun tradeColours(trade: String): TradeColours = when (trade.trim().lowercase()) {
    "electrical", "electrician" -> TradeColours(rgb(0.09, 0.37, 0.65), rgb(0.90, 0.94, 0.99), listOf(rgb(0.09, 0.37, 0.65), rgb(0.15, 0.55, 0.92)))
    "plumbing", "plumbing & hvac", "hvac" -> TradeColours(rgb(0.06, 0.43, 0.34), rgb(0.88, 0.97, 0.93), listOf(rgb(0.06, 0.43, 0.34), rgb(0.12, 0.62, 0.48)))
    "carpentry", "carpenter" -> TradeColours(rgb(0.55, 0.32, 0.08), rgb(0.99, 0.93, 0.85), listOf(rgb(0.71, 0.33, 0.04), rgb(0.85, 0.47, 0.10)))
    "drylining", "dryliner" -> TradeColours(rgb(0.45, 0.28, 0.58), rgb(0.95, 0.91, 0.98), listOf(rgb(0.45, 0.28, 0.58), rgb(0.58, 0.38, 0.72)))
    "bricklaying", "bricklayer" -> TradeColours(rgb(0.60, 0.21, 0.34), rgb(0.99, 0.91, 0.94), listOf(rgb(0.60, 0.21, 0.34), rgb(0.78, 0.30, 0.42)))
    "mechanical", "ac engineer", "ventilation" -> TradeColours(rgb(0.05, 0.52, 0.55), rgb(0.88, 0.97, 0.98), listOf(rgb(0.05, 0.52, 0.55), rgb(0.10, 0.68, 0.72)))
    // iOS picks one of three by Swift's per-launch hash, which is not stable; Android always shows the first.
    else -> TradeColours(rgb(0.33, 0.29, 0.72), rgb(0.92, 0.91, 0.98), listOf(rgb(0.33, 0.29, 0.72), rgb(0.50, 0.47, 0.87)))
}

private val contactColours = listOf(rgb(0.09, 0.37, 0.65), rgb(0.06, 0.43, 0.34), rgb(0.60, 0.21, 0.34), rgb(0.33, 0.29, 0.72))

// MARK: Sub contractors list (iOS SubcontractorsView)

@Composable
fun SubcontractorsScreen(session: Session, shared: SessionDataViewModel, viewModel: SubcontractorsViewModel, onBack: () -> Unit, onFirm: (String) -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.list.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val mayManage = (ui as? PageState.Ready)?.value?.canManage == true
    underFirmEditor(controller) {
        SubcontractorsContent(
            ui, onBack, onFirm, query = query, onSearch = viewModel::search, onTrade = viewModel::chooseTrade,
            onAdd = controller?.takeIf { mayManage }?.let { c -> c::openNew },
        )
    }
}

/** The firms list for one state, with no live data (tests). */
@Composable
internal fun SubcontractorsContent(
    ui: PageState<SubcontractorsUi>,
    onBack: () -> Unit,
    onFirm: (String) -> Unit,
    query: String = "",
    onSearch: (String) -> Unit = {},
    onTrade: (String?) -> Unit = {},
    onAdd: (() -> Unit)? = null,
) {
    val tag = "subcontractors"
    val ready = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.subcontractors_title),
        tag = tag,
        onBack = onBack,
        actions = { onAdd?.let { NavyCircleAction(Icons.Rounded.Add, stringResource(R.string.firm_new_title), "$tag.add", it) } },
        header = {
            if (ready != null) {
                NavyEyebrow(stringResource(R.string.subcontractors_eyebrow), Modifier.padding(top = 12.dp, bottom = 14.dp))
                val unread = (ui as? PageState.Ready)?.unread
                val firms = ready.firms.size
                val people = ready.firms.sumOf { it.people.size }
                NavyStats(
                    listOf(
                        NavyStat(figure("$firms", unread), pluralStringResource(R.plurals.subcontractors_firms, firms), "$tag.stat.firms"),
                        NavyStat(figure("$people", unread), pluralStringResource(R.plurals.subcontractors_operatives, people), "$tag.stat.operatives"),
                    ),
                )
                FirmSearch(query, onSearch, "$tag.search")
                if (ready.trades.isNotEmpty()) TradeChips(ready, tag, onTrade)
            }
        },
    ) {
        stateItems(ui, tag) { value ->
            item { GroupTitle(stringResource(R.string.subcontractors_group)) }
            if (value.shown.isEmpty() && value.firms.isNotEmpty()) item { EmptyCard(stringResource(R.string.subcontractors_search_none), "$tag.noMatch") }
            else if (value.shown.isEmpty()) item {
                PPCard(tag = "$tag.empty") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconTile(Icons.Rounded.Engineering, PPFamily.Trade, size = 58.dp, lifted = true)
                        Text(stringResource(R.string.subcontractors_empty_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded, color = PPInk.Ink)
                        Text(stringResource(if (onAdd == null) R.string.subcontractors_empty_body else R.string.subcontractors_empty_add), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                    }
                }
            } else items(value.shown, key = { it.id }) { firm -> FirmCard(firm, tag) { onFirm(firm.id) } }
        }
    }
}

/** At most half of the room left in its row, so a long name leaves the email its place; a short one takes only what it needs. */
private fun Modifier.atMostHalf(): Modifier = layout { measurable, constraints ->
    val placed = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth / 2))
    layout(placed.width, placed.height) { placed.placeRelative(0, 0) }
}

@Composable
private fun FirmCard(firm: FirmUi, tag: String, onClick: () -> Unit) {
    val colours = tradeColours(firm.trade)
    PPCard(tag = "$tag.row.${firm.id}", onClick = onClick, radius = 20.dp) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(Brush.verticalGradient(colours.gradient)), contentAlignment = Alignment.Center) {
                    Text(firmInitials(firm.name), color = Color.White, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, fontSize = 15.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(firm.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(firm.trade, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = colours.foreground, modifier = Modifier.clip(CircleShape).background(colours.background).padding(horizontal = 8.dp, vertical = 3.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(pluralStringResource(R.plurals.subcontractors_operatives_count, firm.people.size, firm.people.size), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                    }
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3)
            }
            if (firm.people.isNotEmpty()) {
                Column(Modifier.padding(start = 56.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    firm.people.take(3).forEachIndexed { index, person ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(20.dp).clip(CircleShape).background(contactColours[index % 4]), contentAlignment = Alignment.Center) {
                                Text(firmInitials(person.name), color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                person.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = if (person.email == null) Modifier else Modifier.atMostHalf(),
                            )
                            person.email?.let {
                                Spacer(Modifier.width(8.dp))
                                Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.subcontractors_more), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPColor.Brand)
                        if (firm.people.size > 3) Text(" " + stringResource(R.string.subcontractors_more_count, firm.people.size - 3), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPColor.Brand)
                        // iOS's small chevron at the end of "More".
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPColor.Brand, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

// MARK: Firm details (iOS SubcontractorFirmDetailView)

@Composable
fun FirmScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: SubcontractorsViewModel,
    id: String,
    onBack: () -> Unit,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "firm.refresh"),
) {
    LaunchedEffect(session, id) { viewModel.open(session, shared, id) }
    val ui by viewModel.firm.collectAsStateWithLifecycle()
    val documents by viewModel.documents.collectAsStateWithLifecycle()
    val docState by viewModel.docs.state.collectAsStateWithLifecycle()
    var viewing by rememberFileViewerRequest()
    val pickFiles = rememberDocumentPicker(viewModel)
    val mayManage by viewModel.mayManage.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val row = (ui as? PageState.Ready)?.value?.row
    val edit = controller.takeIf { mayManage && row != null }
    val covered = underFirmEditor(controller) {
        FirmContent(
            ui, onBack, onEdit = edit?.let { c -> { c.openFirm(row) } }, onAddOperative = edit?.let { c -> { c.openNewOperative(row) } },
            onOperative = edit?.let { c -> { id -> firmInput(row!!).contacts.firstOrNull { it.text("id") == id }?.let { c.openOperative(row, it) } } },
            documents = DocumentsSectionUi(
                documents = documents,
                state = docState,
                onUpload = { kind, label -> pickFiles(kind, label) },
                onView = { doc -> viewing = FileViewerRequest(doc.path, doc.name) },
                onEditExpiry = viewModel.docs::editExpiry,
                onRemove = viewModel.docs::remove,
                onRetry = { refresher.refresh(viewModel::retryDocuments) },
            ),
        )
    }
    if (covered) return
    // The rulebook's expiry label, kept once known: the sheets stay open if the documents drop to "Couldn't load the
    // rules" (or reload) while files are picked or an expiry is being edited.
    val readyLabel = (documents as? FirmDocumentsState.Ready)?.documents?.expiryLabel
    var lastLabel by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(readyLabel) { if (readyLabel != null) lastLabel = readyLabel }
    val label = readyLabel ?: lastLabel
    docState.pending?.let { pending ->
        if (label != null) {
            UploadDocumentsDialog(
                pending, docState.uploading, label, viewModel, onCancel = viewModel.docs::cancelPending, onDay = viewModel.docs::expiryChosen, onUpload = viewModel.docs::upload,
            )
        } else if (documents != FirmDocumentsState.Loading) {
            // Never had the label (no rulebook answer since the page opened): drop the picks and their copies. Not while
            // the page is still being read: files picked before Android closed the app come back first (known issue #810).
            LaunchedEffect(pending) { viewModel.docs.cancelPending() }
        }
    }
    docState.editing?.let { edit ->
        if (label != null) EditExpiryDialog(edit, label, viewModel, onCancel = viewModel.docs::cancelEdit, onSave = viewModel.docs::saveExpiry)
        else LaunchedEffect(edit) { viewModel.docs.cancelEdit() }
    }
    viewing?.let { FileViewerDialog(it, onClose = { viewing = null }) }
}

/** A firm's details for one state, with no live data (tests). */
@Composable
internal fun FirmContent(
    ui: PageState<FirmUi?>,
    onBack: () -> Unit,
    documents: DocumentsSectionUi? = null,
    /** The pencil, "Add" and an operative's row, for whom `canManageSubcontractors` allows; null leaves them out. */
    onEdit: (() -> Unit)? = null,
    onAddOperative: (() -> Unit)? = null,
    onOperative: ((String) -> Unit)? = null,
) {
    val tag = "firm"
    val firm = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.firm_title),
        tag = tag,
        onBack = onBack,
        actions = { if (firm != null) onEdit?.let { NavyCircleAction(Icons.Rounded.Edit, stringResource(R.string.firm_edit_title), "$tag.edit", it) } },
        header = {
            if (firm != null) Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(Brush.verticalGradient(listOf(rgb(0.85, 0.47, 0.10), rgb(0.71, 0.33, 0.04)))), contentAlignment = Alignment.Center) {
                    Text(firmInitials(firm.name), color = Color.White, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, fontSize = 22.sp)
                }
                Text(firm.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.testTag("$tag.name"))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NavyPill(firm.trade, icon = Icons.Rounded.Construction)
                    NavyPill(pluralStringResource(R.plurals.subcontractors_operatives_count, firm.people.size, firm.people.size), icon = Icons.Rounded.Groups)
                }
            }
        },
    ) {
        stateItems(ui.record { it != null }, tag) { value ->
            if (value == null) {
                item { UnavailableNotice(Icons.Rounded.WarningAmber, stringResource(R.string.firm_not_found), "$tag.notFound", Modifier.padding(top = 48.dp)) }
                return@stateItems
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { GroupTitle(stringResource(R.string.firm_operatives_section, value.people.size)) }
                    onAddOperative?.let {
                        TextButton(onClick = it, modifier = Modifier.padding(end = 8.dp).testTag("$tag.addOperative")) {
                            Text(stringResource(R.string.firm_add), fontWeight = FontWeight.SemiBold, color = PPColor.Brand)
                        }
                    }
                }
            }
            item {
                PPCard(tag = "$tag.operatives") {
                    if (value.people.isEmpty()) {
                        Text(stringResource(R.string.firm_no_operatives), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(14.dp))
                    } else value.people.forEachIndexed { index, person ->
                        if (index > 0) RowDivider()
                        val open = onOperative?.let { Modifier.clickable(role = Role.Button) { it(person.id) } } ?: Modifier
                        Row(open.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 14.dp).testTag("$tag.person.${person.id}"), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(34.dp).clip(CircleShape).background(Brush.verticalGradient(listOf(Color(0xFF8B5CF6), Color(0xFF6D3FD6)))), contentAlignment = Alignment.Center) {
                                Text(firmInitials(person.name), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded)
                            }
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f)) {
                                Text(person.name, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
                                person.trade?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                            }
                            if (onOperative != null) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3)
                        }
                    }
                }
            }
            item { GroupTitle(stringResource(R.string.firm_contact_section)) }
            item {
                PPCard(tag = "$tag.contact") {
                    ContactRow(Icons.Rounded.Language, PPFamily.Plan, stringResource(R.string.firm_website), value.website ?: stringResource(R.string.firm_not_set), "$tag.website")
                    RowDivider()
                    ContactRow(Icons.Rounded.LocationOn, PPFamily.Sites, stringResource(R.string.firm_address), value.address ?: stringResource(R.string.firm_not_set), "$tag.address")
                }
            }
            // RULEBOOK 1.80.0 §30, §35: Insurance and RAMS documents, for whoever has the page ([firmDocumentsState]), iOS `SubcontractorDocumentsSection`.
            documents?.let { documentItems(it, tag) }
        }
    }
}

@Composable
private fun ContactRow(icon: androidx.compose.ui.graphics.vector.ImageVector, family: PPFamily, title: String, value: String, tag: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, family, 34.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        }
    }
}
