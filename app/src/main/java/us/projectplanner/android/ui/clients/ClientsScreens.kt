package us.projectplanner.android.ui.clients

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Phone
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.CatalogueState
import us.projectplanner.android.data.ClientEditing
import us.projectplanner.android.data.ClientEntry
import us.projectplanner.android.data.ClientJob
import us.projectplanner.android.data.ClientRow
import us.projectplanner.android.data.JobTypesEditing
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WorkCatalogueData
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canDeleteClient
import us.projectplanner.android.rulebook.canOpenClients
import us.projectplanner.android.rulebook.canOpenJobTypes
import us.projectplanner.android.rulebook.canOpenNavigationPage
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.OverviewTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.TwoSides
import us.projectplanner.android.ui.components.figure
import us.projectplanner.android.ui.components.namedAlertTitle
import us.projectplanner.android.ui.components.keepsMoreThanTheBar
import us.projectplanner.android.ui.components.record
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.standingItem
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.materials.OfflineNote
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.materials.RulesRetry
import us.projectplanner.android.ui.nav.OrganizationCreator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.nav.organizationCreator
import us.projectplanner.android.ui.nav.permissionSubject
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.works.JobCard
import us.projectplanner.android.ui.works.WorkRow
import us.projectplanner.android.ui.works.WorksKind

/** One client card (iOS `ClientCardView`). [address]: as shown, its UK postcode tidied by the rulebook ([ClientRow]). */
data class ClientUi(
    val id: String, val name: String, val phone: String?, val email: String?, val address: String?,
    /** The reader's own row, for Edit Client: the boxes and the save start from it. */
    val row: JsonObject? = null,
)

/** One of the client's works (iOS `ProjectDetailRowView`), drawn as the Projects list's card: opens the job page. */
data class ClientJobUi(val kind: WorksKind, val row: WorkRow)

data class ClientDetailUi(val client: ClientUi?, val jobs: List<ClientJobUi>)

internal fun <T, R> CatalogueState<T>.page(map: (T) -> R): PageState<R> = when (this) {
    CatalogueState.Loading -> PageState.Loading
    CatalogueState.RulesUnavailable -> PageState.RulesUnavailable
    is CatalogueState.Ready -> PageState.Ready(map(value), failedSources > 0 || offline, unread, missing)
}

internal fun clientUi(c: ClientRow) = ClientUi(
    id = c.client.text("id").orEmpty(),
    name = c.client.text("name").orEmpty(),
    phone = c.client.text("phone")?.trim()?.ifEmpty { null },
    email = c.client.text("email")?.trim()?.ifEmpty { null },
    address = c.address,
    row = c.client,
)

internal fun jobUi(job: ClientJob) = ClientJobUi(
    kind = WorksKind.entries.firstOrNull { it.key == job.job.text("collection") } ?: WorksKind.Projects,
    row = WorkRow.from(job.job, job.card, job.address),
)

/** Whether the person may open a page: still asking, no rulebook answer (asked again), refused, or open. */
enum class PageGate { Asking, Unanswered, Locked, Open }

/** The page for [gate]: [open]'s state once the rulebook lets the person in; a refused page stays loading as it closes. */
internal fun <T> PageGate.page(open: PageState<T>): PageState<T> = when (this) {
    PageGate.Open -> open
    PageGate.Unanswered -> PageState.RulesUnavailable
    PageGate.Asking, PageGate.Locked -> PageState.Loading
}

/** The two pages these screens are, and Wholesalers ([us.projectplanner.android.ui.materials]), each with its own rulebook gate. */
enum class CataloguePage { Clients, JobTypes, Wholesalers, SubContractors }

/**
 * Whether the person may open [page] (RULEBOOK §35, 1.141.0, P36): `canOpenClients` / `canOpenJobTypes` for the person
 * as the menu passes them to `navigationPages` ([permissionSubject]). The profile is never loading here: the session
 * exists only once the users document was read. Null without an answer. iOS still gates with Swift
 * (`MainMenuCatalog`: `!isOperativeMode()`, `hasAdminAccess()`).
 */
internal suspend fun mayOpen(engine: RulebookEngine, session: Session, creatorUserId: String?, page: CataloguePage): Boolean? {
    val user = permissionSubject(engine, session, creatorUserId) ?: return null
    return when (page) {
        CataloguePage.Clients -> engine.canOpenClients(user, profileLoading = false)
        CataloguePage.JobTypes -> engine.canOpenJobTypes(user, profileLoading = false)
        // The menu's own answer for the row (`navigationPages`): the page has no gate function of its own.
        CataloguePage.Wholesalers -> engine.canOpenNavigationPage(user, "wholesalers", profileLoading = false)
        // The same, for who reads a firm's Insurance and RAMS documents (1.188.0, point 73).
        CataloguePage.SubContractors -> engine.canOpenNavigationPage(user, "subContractors", profileLoading = false)
    }
}

/** The organisation document's creator ([organizationCreator]); null when the organisation cannot be read in time. */
private suspend fun creatorInTime(listener: PlannedListener, session: Session): OrganizationCreator.Known? = withTimeoutOrNull(5_000) {
    listener.listenOrganization(session.organizationId).map(::organizationCreator).filterIsInstance<OrganizationCreator.Known>().first()
}

/** [mayOpen] once the organisation's creator is known; null also when the organisation cannot be read in time. */
internal suspend fun mayOpen(engine: RulebookEngine, listener: PlannedListener, session: Session, page: CataloguePage): Boolean? =
    creatorInTime(listener, session)?.let { mayOpen(engine, session, it.id, page) }

/**
 * The signed-in person as the page rules take them ([permissionSubject]) once the organisation's creator is known; null
 * without a rulebook answer, or when the organisation cannot be read in time.
 */
internal suspend fun signedInSubject(engine: RulebookEngine, listener: PlannedListener, session: Session): JsonObject? {
    val creator = creatorInTime(listener, session) ?: return null
    return permissionSubject(engine, session, creator.id)
}

/**
 * Clients, a client's details, and Job types: one session's [WorkCatalogueData], with adding, editing and deleting
 * ([ClientEditorController], [JobTypesController]). Nothing is read until the rulebook lets the person in (an operative
 * never loads every client's phone, email and address); a refused page closes ([clientsLocked], [jobTypesLocked]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ClientsViewModel @Inject constructor(private val clientEditor: ClientEditing, private val jobTypesEditor: JobTypesEditing) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<WorkCatalogueData?>(null)
    private val clientId = MutableStateFlow<String?>(null)
    private val _deleteGate = MutableStateFlow(PageGate.Asking)

    /** `canDeleteClient`: Edit Client has "Delete Client" (open), says it could not ask (unanswered), or has neither. */
    val deleteGate: StateFlow<PageGate> = _deleteGate

    private val _editor = MutableStateFlow<ClientEditorController?>(null)
    /** New Client, Edit Client and Delete Client, once the page is open. */
    val editor: StateFlow<ClientEditorController?> = _editor

    private val _jobTypesEditing = MutableStateFlow<JobTypesController?>(null)
    val jobTypesEditing: StateFlow<JobTypesController?> = _jobTypesEditing

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?>
        get() = combine(_editor.flatMapLatest { it?.failed ?: flowOf(null) }, _jobTypesEditing.flatMapLatest { it?.failed ?: flowOf(null) }) { client, type -> client ?: type }

    override fun failedTold() {
        _editor.value?.failedTold()
        _jobTypesEditing.value?.failedTold()
    }

    private val clientsGate = MutableStateFlow(PageGate.Asking)
    private val jobTypesGate = MutableStateFlow(PageGate.Asking)

    /** The rulebook refused Clients (and a client's details): the page closes. */
    val clientsLocked: StateFlow<Boolean> = clientsGate.map { it == PageGate.Locked }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** The rulebook refused Job types: the page closes. */
    val jobTypesLocked: StateFlow<Boolean> = jobTypesGate.map { it == PageGate.Locked }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private fun <T> gated(gate: StateFlow<PageGate>, open: (WorkCatalogueData) -> Flow<PageState<T>>): Flow<PageState<T>> =
        combine(gate, data) { g, d -> g to d }.flatMapLatest { (g, d) ->
            if (g == PageGate.Open && d != null) open(d) else flowOf(g.page(PageState.Loading))
        }

    val clients: StateFlow<PageState<List<ClientUi>>> = gated(clientsGate) { d ->
        d.clients.map { state -> state.page { list -> list.map(::clientUi) } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /** The client: while they are not listed and the list is cache-only, waits for the server (then "not found", offline). */
    val detail: StateFlow<PageState<ClientDetailUi>> = gated(clientsGate) { d ->
        clientId.filterNotNull().flatMapLatest(d::client)
            .map { state -> state.page(::detailUi) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    val jobTypes: StateFlow<PageState<List<String>>> = gated(jobTypesGate) { d ->
        d.jobTypes.map { state -> state.page { it } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /**
     * [fromJobForm]: Job types opened by "Manage job types…" on a job form. The menu page's gate is not that button's
     * (RULEBOOK §35: a manager keeps it there); whoever has the form may open the list, and the server decides who saves.
     */
    fun open(session: Session, shared: SessionDataViewModel, client: String? = null, fromJobForm: Boolean = false, pageOpen: Flow<Boolean> = flowOf(true)) {
        clientId.value = client
        if (data.value != null) return
        val catalogue = WorkCatalogueData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope)
        open(session, shared.engine, shared.listener, catalogue, client, fromJobForm, pageOpen)
    }

    /** [open] on a [catalogue] already made (tests give their own). [pageOpen]: who may open and delete is asked only while it is true. */
    internal fun open(
        session: Session, engine: RulebookEngine, listener: PlannedListener, catalogue: WorkCatalogueData,
        client: String? = null, fromJobForm: Boolean = false, pageOpen: Flow<Boolean> = flowOf(true),
    ) {
        clientId.value = client
        if (data.value != null) return
        data.value = catalogue
        _editor.value = ClientEditorController(clientEditor, viewModelScope, session, user = { signedInSubject(engine, listener, session) })
        _jobTypesEditing.value = JobTypesController(
            jobTypesEditor, viewModelScope, session,
            shown = { (jobTypes.value as? PageState.Ready)?.takeIf { it.unread == null }?.value }, jobs = catalogue::jobsNow,
        )
        if (fromJobForm) {
            jobTypesGate.value = PageGate.Open
            return
        }
        viewModelScope.launch {
            // Each page asks again until the rulebook answers ("Couldn't load the rules — try again" meanwhile), and
            // again when the organisation's creator changes.
            pageOpen
                // A closed page takes its form with it ([startAgain]) and is asked nothing more.
                .onEach { open -> if (!open) startAgain() }
                .flatMapLatest { open -> if (open) listener.listenOrganization(session.organizationId).map(::organizationCreator) else flowOf(OrganizationCreator.Waiting) }
                .distinctUntilChanged()
                .collectLatest { creator ->
                    if (creator !is OrganizationCreator.Known) return@collectLatest
                    coroutineScope {
                        launch { ask(clientsGate, listener.retryAsks) { mayOpen(engine, session, creator.id, CataloguePage.Clients) } }
                        launch { ask(_deleteGate, listener.retryAsks) { permissionSubject(engine, session, creator.id)?.let { engine.canDeleteClient(it) } } }
                        launch { ask(jobTypesGate, listener.retryAsks) { mayOpen(engine, session, creator.id, CataloguePage.JobTypes) } }
                    }
                }
        }
    }

    /** iOS `ClientsView`, `ClientDetailsView` and `JobTypesManagementView`: New Client, Edit Client and Add job type are the view's own sheets. */
    override fun startAgain() {
        _editor.value?.cancel()
        _jobTypesEditing.value?.closeAdd()
    }

    private suspend fun ask(gate: MutableStateFlow<PageGate>, asked: Flow<Unit>?, may: suspend () -> Boolean?) {
        val open = askUntilAnswered({ gate.value = PageGate.Unanswered }, asked) { may() }
        gate.value = if (open) PageGate.Open else PageGate.Locked
    }

    private fun detailUi(entry: ClientEntry?): ClientDetailUi {
        return ClientDetailUi(entry?.client?.let(::clientUi), entry?.jobs.orEmpty().map(::jobUi))
    }
}

// MARK: Clients (iOS ClientsView)

@Composable
fun ClientsScreen(session: Session, shared: SessionDataViewModel, viewModel: ClientsViewModel, onBack: () -> Unit, onClient: (String) -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.clients.collectAsStateWithLifecycle()
    val locked by viewModel.clientsLocked.collectAsStateWithLifecycle()
    val controller by viewModel.editor.collectAsState()
    ClosesWhenLocked(locked, onBack)
    val c = controller ?: return
    ClientsPage(ui, c, onBack, onClient)
}

/** The clients and New Client over them (iOS `.sheet`): after it the list is where it was scrolled to. */
@Composable
internal fun ClientsPage(ui: PageState<List<ClientUi>>, c: ClientEditorController, onBack: () -> Unit, onClient: (String) -> Unit) {
    val offline by c.offline.collectAsStateWithLifecycle(null)
    PageUnderSheet(covered = clientEditorHost(c)) { ClientsContent(ui, onBack, onClient, onNew = c::openNew, offline = offline) }
}

/** A word in the navy bar (iOS toolbar button: semibold, white). */
@Composable
private fun BarAction(text: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(tag)) {
        Text(text, color = if (enabled) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold)
    }
}

/** Over a page's rows, why its buttons are grey without a signal ([why] null: they are not). */
@Composable
private fun OfflineLine(why: String?, tag: String) {
    why?.let { Column(Modifier.padding(horizontal = 20.dp)) { OfflineNote(it, "$tag.offline") } }
}

/** A page the rulebook refused closes, as Weekly report's (`WeeklyReportUi.Locked`): no "not allowed" page is drawn. */
@Composable
internal fun ClosesWhenLocked(locked: Boolean, onClose: () -> Unit) {
    LaunchedEffect(locked) { if (locked) onClose() }
}

@Composable
internal fun EmptyState(icon: ImageVector, title: String, body: String, tag: String, footnote: String? = null, button: (@Composable () -> Unit)? = null) {
    PPCard(tag = tag) {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(icon, PPFamily.People, size = 58.dp, lifted = true)
            // iOS empty states: `.title2` rounded bold (ClientsView.swift:30–32, JobTypesManagementView.swift:19–21).
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2, textAlign = TextAlign.Center)
            footnote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, textAlign = TextAlign.Center) }
            button?.invoke()
        }
    }
}

/** The clients list for one state, with no live data (tests). */
@Composable
internal fun ClientsContent(
    ui: PageState<List<ClientUi>>, onBack: () -> Unit, onClient: (String) -> Unit, onNew: () -> Unit = {},
    /** Why nothing can be added now ([ClientEditorController.offline]). */
    offline: String? = null,
) {
    val tag = "clients"
    val list = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.clients_title),
        tag = tag,
        inlineTitle = true,
        onBack = onBack,
        actions = { if (list != null) BarAction(stringResource(R.string.client_new_title), "$tag.new", enabled = offline == null, onClick = onNew) },
        header = {
            if (list != null) OverviewTitle(
                stringResource(R.string.clients_eyebrow), figure("${list.size}", (ui as? PageState.Ready)?.unread), pluralStringResource(R.plurals.clients_count_label, list.size), tag,
                Modifier.padding(top = 12.dp), note = stringResource(R.string.clients_subtitle),
            )
        },
    ) {
        stateItems(ui, tag, list = R.string.list_clients) { clients ->
            standingItem { OfflineLine(offline, tag) }
            if (clients.isEmpty()) {
                item { Spacer(Modifier.height(20.dp)) }
                item { EmptyState(Icons.Rounded.Groups, stringResource(R.string.clients_empty_title), stringResource(R.string.clients_empty_body), "$tag.empty") {
                    WideButton(stringResource(R.string.client_create), "$tag.createFirst", enabled = offline == null, onClick = onNew)
                } }
            } else {
                item { GroupTitle(stringResource(R.string.clients_group)) }
                items(clients, key = { it.id }) { client -> ClientCard(client, tag) { onClient(client.id) } }
            }
        }
    }
}

@Composable
private fun ClientCard(client: ClientUi, tag: String, onClick: () -> Unit) {
    PPCard(tag = "$tag.row.${client.id}", onClick = onClick, radius = 20.dp) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.Top) {
            IconTile(Icons.Rounded.Apartment, PPFamily.People, size = 38.dp)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val name = @Composable { Text(client.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink) }
                // At large text the number takes more lines before a word of the name is broken, as on the iPhone.
                if (client.phone == null) name() else TwoSides(Modifier.fillMaxWidth(), Alignment.CenterVertically, gap = 4.dp, title = name) {
                    // The light green is 3.4:1 on the dark card; the app's dark-mode green is 8.2:1.
                    val green = ppDynamic(Color(0xFF15803D), PPInk.GreenText)
                    IconText(Icons.Rounded.Phone, client.phone, green, green, maxLines = Int.MAX_VALUE)
                }
                // iOS has no line limit on the email.
                client.email?.let { IconText(Icons.Rounded.Email, it, Color(0xFF1D4ED8), PPInk.Ink2, maxLines = Int.MAX_VALUE) }
                client.address?.let { IconText(Icons.Rounded.LocationOn, it, Color(0xFFC2410C), PPInk.Ink2, maxLines = 2) }
            }
        }
    }
}

@Composable
private fun IconText(icon: ImageVector, text: String, iconTint: Color, textColour: Color, maxLines: Int = 1) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = iconTint, modifier = Modifier.size(13.dp).padding(top = 2.dp))
        Spacer(Modifier.width(5.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = textColour, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

// MARK: Client details (iOS ClientDetailsView)

@Composable
fun ClientDetailScreen(session: Session, shared: SessionDataViewModel, viewModel: ClientsViewModel, id: String, onBack: () -> Unit, onJob: (ClientJobUi) -> Unit, page: Page? = null) {
    LaunchedEffect(session, id) { viewModel.open(session, shared, id, pageOpen = shared.openPages.isOpen(page)) }
    val ui by viewModel.detail.collectAsStateWithLifecycle()
    val locked by viewModel.clientsLocked.collectAsStateWithLifecycle()
    val controller by viewModel.editor.collectAsState()
    val deleteGate by viewModel.deleteGate.collectAsStateWithLifecycle()
    ClosesWhenLocked(locked, onBack)
    controller?.let { ClientDetailPage(ui, it, deleteGate, onBack, onJob) }
}

/** The client's page, or Edit Client over it, for one state (tests). It closes once the client is deleted. */
@Composable
internal fun ClientDetailPage(ui: PageState<ClientDetailUi>, c: ClientEditorController, deleteGate: PageGate, onBack: () -> Unit, onJob: (ClientJobUi) -> Unit) {
    val deleted by c.deleted.collectAsState()
    LaunchedEffect(deleted) { if (deleted) onBack() }
    val offline by c.offline.collectAsStateWithLifecycle(null)
    PageUnderSheet(covered = clientEditorHost(c, deleteGate)) { ClientDetailContent(ui, onBack, onJob, onEdit = c::openEdit, offline = offline) }
}

/** A client's details for one state, with no live data (tests). */
@Composable
internal fun ClientDetailContent(ui: PageState<ClientDetailUi>, onBack: () -> Unit, onJob: (ClientJobUi) -> Unit, onEdit: (JsonObject) -> Unit = {}, offline: String? = null) {
    val tag = "clientDetails"
    val row = (ui as? PageState.Ready)?.value?.client?.row
    PPPage(
        plainBar = true, title = stringResource(R.string.client_details_title), tag = tag, onBack = onBack,
        actions = { row?.let { BarAction(stringResource(R.string.client_details_edit), "$tag.edit", enabled = offline == null) { onEdit(it) } } },
    ) {
        stateItems(ui.record { it.client != null }, tag) { detail ->
            val client = detail.client
            if (client == null) {
                item { Text(stringResource(R.string.client_not_found), color = PPInk.Ink2, modifier = Modifier.padding(24.dp).testTag("$tag.notFound")) }
                return@stateItems
            }
            standingItem { OfflineLine(offline, tag) }
            item {
                PPCard(tag = "$tag.card") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(client.name, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.name"))
                        client.email?.let { DetailLine(Icons.Rounded.Email, it, Color(0xFF2563EB)) }
                        client.phone?.let { DetailLine(Icons.Rounded.Phone, it, Color(0xFF16A34A)) }
                        client.address?.let { DetailLine(Icons.Rounded.LocationOn, it, Color(0xFFEA580C)) }
                    }
                }
            }
            if (detail.jobs.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.client_projects, detail.jobs.size),
                        // iOS: `.title3` rounded bold (ClientsView.swift:275–277).
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink,
                        modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 6.dp).testTag("$tag.projects"),
                    )
                }
                // Whoever opens Clients is never in operative mode (`canOpenClients`), so the card always has the client.
                items(detail.jobs, key = { "${it.kind.key}.${it.row.id}" }) { job ->
                    JobCard(job.kind, job.row, showClient = true, tag = "$tag.job.${job.row.id}") { onJob(job) }
                }
            }
        }
    }
}

@Composable
private fun DetailLine(icon: ImageVector, text: String, tint: Color) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
    }
}

// MARK: Job types (iOS JobTypesManagementView)

@Composable
fun JobTypesScreen(session: Session, shared: SessionDataViewModel, viewModel: ClientsViewModel, onBack: () -> Unit, fromJobForm: Boolean = false) {
    LaunchedEffect(session) { viewModel.open(session, shared, fromJobForm = fromJobForm) }
    val ui by viewModel.jobTypes.collectAsStateWithLifecycle()
    val locked by viewModel.jobTypesLocked.collectAsStateWithLifecycle()
    val controller by viewModel.jobTypesEditing.collectAsState()
    ClosesWhenLocked(locked, onBack)
    controller?.let { JobTypesPage(ui, it, onBack) }
}

/** Job types, or New Job Type over them, for one state (tests). Under the iPhone's sheet the list stays where it was scrolled to. */
@Composable
internal fun JobTypesPage(ui: PageState<List<String>>, c: JobTypesController, onBack: () -> Unit) {
    val editing by c.ui.collectAsState()
    val adding = editing.adding != null
    if (adding) {
        BackHandler(onBack = c::closeAdd)
        AddJobTypeContent(editing, onType = c::type, onCreate = c::add, onDone = c::closeAdd, onRetry = c::retryBlocked)
    }
    PageUnderSheet(covered = adding) {
        JobTypesContent(ui, onBack, editing, onAdd = c::openAdd, onRemove = c::askRemove, onRetry = c::retryBlocked)
    }
    editing.removing?.let { name -> JobTypeDeleteConfirm(name, editing.canChange, onDelete = { c.remove(name) }, onCancel = c::cancelRemove) }
    editing.removeProblem?.let { JobTypeNotDeleted(it, onDismiss = c::dismissRemoveProblem) }
    editing.lateAddProblem?.let { JobTypeNotAddedDialog(it, onDismiss = c::dismissLateAddProblem) }
}

/**
 * Job types for one state, with no live data (tests). Every name has "…" › Delete, the iPhone's swipe and Delete
 * ([JobTypeDeleteConfirm] then asks). A default, or a name a job still holds, is not deleted and an alert says why
 * (RULEBOOK §1, 1.197.0, point 132).
 */
@Composable
internal fun JobTypesContent(
    ui: PageState<List<String>>,
    onBack: () -> Unit,
    editing: JobTypesEditUi = JobTypesEditUi(),
    onAdd: () -> Unit = {},
    onRemove: (String) -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val tag = "jobTypes"
    val list = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.job_types_title),
        tag = tag,
        onBack = onBack,
        // iOS: `jobTypesNavyHeader` is over the list, not in it (JobTypesManagementView.swift:12).
        barStays = true,
        headerStays = keepsMoreThanTheBar(),
        actions = { if (list != null) BarAction(stringResource(R.string.job_types_add), "$tag.add", editing.canChange, onAdd) },
        header = {
            if (list != null) OverviewTitle(
                stringResource(R.string.job_types_eyebrow), figure("${list.size}", (ui as? PageState.Ready)?.unread), pluralStringResource(R.plurals.job_types_count_label, list.size), tag,
                Modifier.padding(top = 12.dp), note = stringResource(R.string.job_types_subtitle),
            )
        },
    ) {
        stateItems(ui, tag) { names ->
            editing.blocked?.let { item { OfflineLine(it, tag) } }
            if (editing.rulesUnavailable) item { RulesRetry(tag, onRetry) }
            if (names.isEmpty()) {
                item { Spacer(Modifier.height(20.dp)) }
                item {
                    EmptyState(
                        Icons.Rounded.Folder, stringResource(R.string.job_types_empty_title), stringResource(R.string.job_types_empty_body),
                        "$tag.empty", footnote = stringResource(R.string.job_types_empty_footnote),
                    ) { WideButton(stringResource(R.string.job_types_add_first), "$tag.addFirst", editing.canChange, onClick = onAdd) }
                }
            } else {
                item { GroupTitle(stringResource(R.string.job_types_group)) }
                item {
                    PPCard {
                        names.forEachIndexed { index, name ->
                            if (index > 0) RowDivider()
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 2.dp).testTag("$tag.row.$name"), verticalAlignment = Alignment.CenterVertically) {
                                IconTile(Icons.Rounded.Folder, PPFamily.People)
                                Spacer(Modifier.width(12.dp))
                                Text(name, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, modifier = Modifier.weight(1f))
                                JobTypeMenu(name, editing.canChange) { onRemove(name) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JobTypeMenu(name: String, enabled: Boolean, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val more = stringResource(R.string.job_types_more, name)
    Box {
        IconButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.testTag("jobTypes.more.$name").semantics { contentDescription = more }) {
            Icon(Icons.Rounded.MoreHoriz, contentDescription = null, tint = if (enabled) PPInk.Ink2 else PPInk.Ink3)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.job_types_delete), color = PPInk.RedText) },
                leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = PPInk.Red) },
                onClick = { open = false; onDelete() },
                modifier = Modifier.testTag("jobTypes.delete.$name"),
            )
        }
    }
}

/** iOS `AddJobTypeView`: "Add New Job Type", the name, "Create New Job Type" (greyed out without one, or offline), Done. */
@Composable
internal fun AddJobTypeContent(ui: JobTypesEditUi, onType: (String) -> Unit = {}, onCreate: () -> Unit = {}, onDone: () -> Unit = {}, onRetry: () -> Unit = {}) {
    val tag = "addJobType"
    PPPage(
        plainBar = true, title = stringResource(R.string.job_type_new_title), tag = tag, onBack = null, inlineTitle = true, barStays = true,
        actions = { BarAction(stringResource(R.string.job_type_done), "$tag.done", true, onDone) },
    ) {
        item {
            Text(
                stringResource(R.string.job_type_new_body), style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
            )
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.job_type_name), style = MaterialTheme.typography.titleMedium, color = PPInk.Ink)
                OutlinedTextField(
                    value = ui.adding.orEmpty(), onValueChange = onType, singleLine = true,
                    placeholder = { Text(stringResource(R.string.job_type_name_hint)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = PPInk.Line),
                    modifier = Modifier.fillMaxWidth().spokenField(stringResource(R.string.job_type_name), ui.adding.orEmpty()).testTag("$tag.name"),
                )
                ui.addProblem?.let { Text((it as? JobTypeProblem.Message)?.said ?: problemText(it), style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("$tag.error")) }
                ui.blocked?.let { OfflineNote(it, "$tag.offline") }
            }
        }
        if (ui.rulesUnavailable) item { RulesRetry(tag, onRetry) }
        item { Spacer(Modifier.height(16.dp)) }
        item { WideButton(stringResource(R.string.job_type_create), "$tag.create", ui.canAdd, ui.busy, onCreate) }
    }
}

@Composable
private fun problemText(problem: JobTypeProblem): String = when (problem) {
    JobTypeProblem.AlreadyThere -> stringResource(R.string.job_type_exists)
    JobTypeProblem.RulesUnavailable -> stringResource(R.string.engine_failed)
    is JobTypeProblem.Message -> problem.text
    is JobTypeProblem.Stays -> problem.text
}

/** Web `JobTypesScreen`'s question before a delete. [mayDelete] false: the connection went meanwhile. */
@Composable
internal fun JobTypeDeleteConfirm(name: String, mayDelete: Boolean, onDelete: () -> Unit, onCancel: () -> Unit) {
    if (LocalAppLockCovering.current) return
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.job_types_delete_question, name), modifier = Modifier.testTag("jobTypes.deleteConfirm")) },
        confirmButton = {
            TextButton(onClick = onDelete, enabled = mayDelete, modifier = Modifier.testTag("jobTypes.deleteConfirm.delete")) {
                Text(stringResource(R.string.job_types_delete), color = if (mayDelete) PPInk.RedText else PPInk.Ink2)
            }
        },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.testTag("jobTypes.deleteConfirm.cancel")) { Text(stringResource(R.string.catalogue_cancel)) } },
    )
}

@Composable
internal fun JobTypeNotDeleted(problem: JobTypeProblem, onDismiss: () -> Unit) =
    JobTypeAlert((problem as? JobTypeProblem.Stays)?.title ?: stringResource(R.string.job_types_not_deleted), problem, onDismiss)

/** A job type not added once its form had closed: the title names it. */
@Composable
internal fun JobTypeNotAddedDialog(late: JobTypeNotAdded, onDismiss: () -> Unit) =
    JobTypeAlert(namedAlertTitle(stringResource(R.string.job_types_not_added), late.name), late.problem, onDismiss)

@Composable
private fun JobTypeAlert(title: String, problem: JobTypeProblem, onDismiss: () -> Unit) {
    if (LocalAppLockCovering.current) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(problemText(problem), modifier = Modifier.testTag("jobTypes.alert.message")) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("jobTypes.alert.ok")) { Text(stringResource(R.string.catalogue_ok)) } },
    )
}
