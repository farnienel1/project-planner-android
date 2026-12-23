package us.projectplanner.android.ui.clients

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.CatalogueState
import us.projectplanner.android.data.ClientEntry
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WorkCatalogueData
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canOpenClients
import us.projectplanner.android.rulebook.canOpenJobTypes
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.OrganizationCreator
import us.projectplanner.android.ui.nav.organizationCreator
import us.projectplanner.android.ui.nav.permissionSubject
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import javax.inject.Inject
import us.projectplanner.android.ui.theme.PPFamily

/** One client card (iOS `ClientCardView`). The address is shown as stored (iOS tidies UK postcodes in Swift, P23). */
data class ClientUi(val id: String, val name: String, val phone: String?, val email: String?, val address: String?)

/** One of the client's works (iOS `ProjectDetailRowView`): opens the job page. */
data class ClientJobUi(val id: String, val kind: String, val title: String, val detail: String?)

data class ClientDetailUi(val client: ClientUi?, val jobs: List<ClientJobUi>)

internal fun <T, R> CatalogueState<T>.page(map: (T) -> R): PageState<R> = when (this) {
    CatalogueState.Loading -> PageState.Loading
    CatalogueState.RulesUnavailable -> PageState.RulesUnavailable
    is CatalogueState.Ready -> PageState.Ready(map(value), failedSources > 0 || offline)
}

internal fun clientUi(c: JsonObject) = ClientUi(
    id = c.text("id").orEmpty(),
    name = c.text("name").orEmpty(),
    phone = c.text("phone")?.trim()?.ifEmpty { null },
    email = c.text("email")?.trim()?.ifEmpty { null },
    address = c.text("address")?.trim()?.ifEmpty { null },
)

internal fun jobUi(job: JsonObject) = ClientJobUi(
    id = job.text("id").orEmpty(),
    kind = job.text("collection") ?: "projects",
    title = listOfNotNull(job.text("jobNumber")?.ifBlank { null }, job.text("siteName")?.ifBlank { null }).joinToString(" · ").ifEmpty { job.text("id").orEmpty() },
    detail = job.text("siteAddress")?.ifBlank { null },
)

/** Whether the person may open a page: still asking, no rulebook answer (asked again), refused, or open. */
enum class PageGate { Asking, Unanswered, Locked, Open }

/** The page for [gate]: [open]'s state once the rulebook lets the person in; a refused page stays loading as it closes. */
internal fun <T> PageGate.page(open: PageState<T>): PageState<T> = when (this) {
    PageGate.Open -> open
    PageGate.Unanswered -> PageState.RulesUnavailable
    PageGate.Asking, PageGate.Locked -> PageState.Loading
}

/** The two pages these screens are, each with its own rulebook gate. */
enum class CataloguePage { Clients, JobTypes }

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
    }
}

/**
 * Clients, a client's details, and Job types: one session's [WorkCatalogueData], read only. Nothing is read until the
 * rulebook lets the person in (an operative never loads every client's phone, email and address); a refused page
 * closes ([clientsLocked], [jobTypesLocked]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ClientsViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<WorkCatalogueData?>(null)
    private val clientId = MutableStateFlow<String?>(null)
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
        d.clients.map { state -> state.page { list -> list.map { clientUi(it.client) } } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /** The client: while they are not listed and the list is cache-only, waits for the server (then "not found", offline). */
    val detail: StateFlow<PageState<ClientDetailUi>> = gated(clientsGate) { d ->
        clientId.flatMapLatest { id -> d.item(d.clients) { list -> list.firstOrNull { it.client.text("id") == id } } }
            .map { state -> state.page(::detailUi) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    val jobTypes: StateFlow<PageState<List<String>>> = gated(jobTypesGate) { d ->
        d.jobTypes.map { state -> state.page { it } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, client: String? = null) {
        clientId.value = client
        if (data.value != null) return
        data.value = WorkCatalogueData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope)
        viewModelScope.launch {
            // Each page asks again until the rulebook answers ("Couldn't load the rules — try again" meanwhile), and
            // again when the organisation's creator changes.
            shared.listener.listenOrganization(session.organizationId)
                .map(::organizationCreator)
                .distinctUntilChanged()
                .collectLatest { creator ->
                    if (creator !is OrganizationCreator.Known) return@collectLatest
                    coroutineScope {
                        launch { ask(clientsGate) { mayOpen(shared.engine, session, creator.id, CataloguePage.Clients) } }
                        launch { ask(jobTypesGate) { mayOpen(shared.engine, session, creator.id, CataloguePage.JobTypes) } }
                    }
                }
        }
    }

    private suspend fun ask(gate: MutableStateFlow<PageGate>, may: suspend () -> Boolean?) {
        val open = askUntilAnswered({ gate.value = PageGate.Unanswered }) { may() }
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
    ClosesWhenLocked(locked, onBack)
    ClientsContent(ui, onBack, onClient)
}

/** A page the rulebook refused closes, as Weekly report's (`WeeklyReportUi.Locked`): no "not allowed" page is drawn. */
@Composable
internal fun ClosesWhenLocked(locked: Boolean, onClose: () -> Unit) {
    LaunchedEffect(locked) { if (locked) onClose() }
}

/** iOS `PPOverviewTitle` on the navy header: eyebrow, the count and its label. */
@Composable
internal fun OverviewTitle(eyebrow: String, count: Int, label: String, subtitle: String?, tag: String) {
    Text(eyebrow.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary, modifier = Modifier.padding(top = 12.dp))
    Row(verticalAlignment = Alignment.Bottom) {
        Text("$count", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.testTag("$tag.count"))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = PPColor.OnNavySecondary, modifier = Modifier.padding(bottom = 6.dp))
    }
    subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPColor.OnNavySecondary) }
}

@Composable
internal fun EmptyState(icon: ImageVector, title: String, body: String, tag: String, footnote: String? = null) {
    PPCard(tag = tag) {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(icon, PPFamily.People, size = 52.dp)
            // iOS empty states: `.title2` rounded bold (ClientsView.swift:30–32, JobTypesManagementView.swift:19–21).
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2, textAlign = TextAlign.Center)
            footnote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, textAlign = TextAlign.Center) }
        }
    }
}

/** The clients list for one state, with no live data (tests). */
@Composable
internal fun ClientsContent(ui: PageState<List<ClientUi>>, onBack: () -> Unit, onClient: (String) -> Unit) {
    val tag = "clients"
    val list = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.clients_title),
        tag = tag,
        onBack = onBack,
        header = {
            if (list != null) OverviewTitle(
                stringResource(R.string.clients_eyebrow), list.size,
                pluralStringResource(R.plurals.clients_count_label, list.size), stringResource(R.string.clients_subtitle), tag,
            )
        },
    ) {
        stateItems(ui, tag) { clients ->
            if (clients.isEmpty()) {
                item { Spacer(Modifier.height(20.dp)) }
                item { EmptyState(Icons.Rounded.Groups, stringResource(R.string.clients_empty_title), stringResource(R.string.clients_empty_body), "$tag.empty") }
            } else {
                item { GroupTitle(stringResource(R.string.clients_group)) }
                items(clients, key = { it.id }) { client -> ClientCard(client, tag) { onClient(client.id) } }
            }
        }
    }
}

@Composable
private fun ClientCard(client: ClientUi, tag: String, onClick: () -> Unit) {
    PPCard(tag = "$tag.row.${client.id}", onClick = onClick, radius = 18.dp) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.Top) {
            IconTile(Icons.Rounded.Apartment, PPFamily.People, size = 38.dp)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(client.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
                    client.phone?.let { IconText(Icons.Rounded.Phone, it, Color(0xFF15803D), Color(0xFF15803D)) }
                }
                client.email?.let { IconText(Icons.Rounded.Email, it, Color(0xFF1D4ED8), PPInk.Ink2) }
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
        Text(text, style = MaterialTheme.typography.bodySmall, color = textColour, maxLines = maxLines)
    }
}

// MARK: Client details (iOS ClientDetailsView)

@Composable
fun ClientDetailScreen(session: Session, shared: SessionDataViewModel, viewModel: ClientsViewModel, id: String, onBack: () -> Unit, onJob: (ClientJobUi) -> Unit) {
    LaunchedEffect(session, id) { viewModel.open(session, shared, id) }
    val ui by viewModel.detail.collectAsStateWithLifecycle()
    val locked by viewModel.clientsLocked.collectAsStateWithLifecycle()
    ClosesWhenLocked(locked, onBack)
    ClientDetailContent(ui, onBack, onJob)
}

/** A client's details for one state, with no live data (tests). */
@Composable
internal fun ClientDetailContent(ui: PageState<ClientDetailUi>, onBack: () -> Unit, onJob: (ClientJobUi) -> Unit) {
    val tag = "clientDetails"
    PPPage(plainBar = true, title = stringResource(R.string.client_details_title), tag = tag, onBack = onBack) {
        stateItems(ui, tag) { detail ->
            val client = detail.client
            if (client == null) {
                item { Text(stringResource(R.string.client_not_found), color = PPInk.Ink2, modifier = Modifier.padding(24.dp).testTag("$tag.notFound")) }
                return@stateItems
            }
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
                item {
                    PPCard {
                        detail.jobs.forEachIndexed { index, job ->
                            if (index > 0) RowDivider(start = 14.dp)
                            Row(
                                Modifier.fillMaxWidth().clickable(role = Role.Button) { onJob(job) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp).testTag("$tag.job.${job.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(job.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                                    job.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                                }
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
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

// MARK: Job types (iOS JobTypesManagementView), read only

@Composable
fun JobTypesScreen(session: Session, shared: SessionDataViewModel, viewModel: ClientsViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.jobTypes.collectAsStateWithLifecycle()
    val locked by viewModel.jobTypesLocked.collectAsStateWithLifecycle()
    ClosesWhenLocked(locked, onBack)
    JobTypesContent(ui, onBack)
}

/** Job types for one state, with no live data (tests). */
@Composable
internal fun JobTypesContent(ui: PageState<List<String>>, onBack: () -> Unit) {
    val tag = "jobTypes"
    val list = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.job_types_title),
        tag = tag,
        onBack = onBack,
        header = {
            if (list != null) OverviewTitle(
                stringResource(R.string.job_types_eyebrow), list.size,
                pluralStringResource(R.plurals.job_types_count_label, list.size), stringResource(R.string.job_types_subtitle), tag,
            )
        },
    ) {
        stateItems(ui, tag) { names ->
            if (names.isEmpty()) {
                item { Spacer(Modifier.height(20.dp)) }
                item {
                    EmptyState(
                        Icons.Rounded.Folder, stringResource(R.string.job_types_empty_title), stringResource(R.string.job_types_empty_body),
                        "$tag.empty", footnote = stringResource(R.string.job_types_empty_footnote),
                    )
                }
            } else {
                item { GroupTitle(stringResource(R.string.job_types_group)) }
                item {
                    PPCard {
                        names.forEachIndexed { index, name ->
                            if (index > 0) RowDivider()
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp).testTag("$tag.row.$name"), verticalAlignment = Alignment.CenterVertically) {
                                IconTile(Icons.Rounded.Folder, PPFamily.People)
                                Spacer(Modifier.width(12.dp))
                                Text(name, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
                            }
                        }
                    }
                }
            }
        }
    }
}
