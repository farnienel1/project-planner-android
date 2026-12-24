package us.projectplanner.android.ui.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountData
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.InboxRow
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.FamilyTile
import us.projectplanner.android.ui.settings.accountData
import us.projectplanner.android.ui.settings.asPageState
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.launch
import us.projectplanner.android.data.NotificationReadWriter
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel

/** The notifications inbox (A14). The rows are [AccountData.inbox]'s; a tap marks a row read. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NotificationsInboxViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    private val reads: NotificationReadWriter,
) : ViewModel() {
    private val data = MutableStateFlow<AccountData?>(null)
    private var session: Session? = null

    // No local "read" overlay: Firestore shows the write to the live inbox at once, and a refused write goes back to
    // the server's copy (iOS's listener does the same), so the inbox and the bell never disagree.
    val inbox: StateFlow<AccountLoad<List<InboxRow>>> = data
        .flatMapLatest { it?.inbox ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    /** The bell dot: `unreadNotificationBadgeCount`; null until it answers (no dot is guessed). */
    val unread: StateFlow<Int?> = data
        .flatMapLatest { it?.unreadCount ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Rows whose mark-as-read is being handed over, so a double tap writes once. */
    private val marking = mutableSetOf<String>()

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        this.session = session
        data.value = accountData(session, shared, config, viewModelScope)
    }

    /** Tapping a row marks it read (`notificationReadWriteFields`), offline too as the rulebook allows (P39). */
    fun markRead(row: InboxRow) {
        val s = session ?: return
        if (row.isRead || !marking.add(row.id)) return
        viewModelScope.launch {
            try {
                reads.markRead(s.organizationId, row.id, wasRead = row.isRead, uid = s.uid)
            } finally {
                marking.remove(row.id)
            }
        }
    }
}

/** Where a row opens: a page, or a main tab (by `MainTab` name). */
sealed interface InboxTarget {
    data class Open(val route: String, val args: Map<String, String> = emptyMap()) : InboxTarget
    data class Tab(val name: String) : InboxTarget

    /** A page the iPhone has and Android does not yet: the inbox stays and says where to look. */
    data object ClientsElsewhere : InboxTarget
}

/**
 * The page for a `notificationDestination` answer, as iOS `NotificationDeepLink.open` maps its kinds to screens. Null:
 * the kind opens nothing here (the inbox itself, or a kind Android has no page for). Navigation only.
 */
internal fun inboxTarget(destination: JsonObject?): InboxTarget? {
    val kind = destination?.text("kind") ?: return null
    val related = destination.text("relatedId")?.trim()?.ifEmpty { null }
    val dayKey = destination.text("dayKey")
    fun job(kind: String?): InboxTarget? = related?.let { id ->
        InboxTarget.Open(Routes.JOB, mapOf("id" to id, "kind" to (kind ?: destination.text("catalogue") ?: "projects")))
    }
    return when (kind) {
        "dailyOverviewDay" -> InboxTarget.Open(Routes.DAILY_OVERVIEW, listOfNotNull(dayKey?.let { "dayKey" to it }).toMap())
        "mySchedule" -> InboxTarget.Open(Routes.MY_SCHEDULE, listOfNotNull(dayKey?.let { "dayKey" to it }).toMap())
        "annualLeave", "annualLeavePending", "annualLeavePerson" -> InboxTarget.Tab("AnnualLeave")
        "projectDetail", "projectScheduling" -> job("projects") ?: InboxTarget.Tab("Projects")
        "smallWorksDetail", "smallWorksScheduling" -> job("smallWorks") ?: InboxTarget.Tab("SmallWorks")
        "jobMaterials", "healthSafety", "variations" -> job(null) ?: InboxTarget.Tab("Projects")
        "variationDetail", "projectsList" -> InboxTarget.Tab("Projects")
        "smallWorksList" -> InboxTarget.Tab("SmallWorks")
        "home" -> InboxTarget.Tab("Home")
        "warnings" -> InboxTarget.Open(Routes.WARNINGS)
        "materialOrders" -> InboxTarget.Open(Routes.WHOLESALERS)
        // Clients is not built on Android ([MenuCatalog.UNBUILT_ROUTES]).
        "clients" -> InboxTarget.ClientsElsewhere
        "manageUsers" -> InboxTarget.Open(Routes.MANAGE_USERS)
        "userEdit" -> InboxTarget.Open(Routes.MANAGE_USERS, listOfNotNull(related?.let { "id" to it }).toMap())
        "tasks" -> InboxTarget.Open(Routes.TASKS)
        "qualifications" -> InboxTarget.Open(Routes.QUALIFICATIONS)
        "timesheetMine", "timesheetTeamAwaiting", "timesheetTeamSigned", "overtimeMine", "overtimeUser" -> InboxTarget.Open(Routes.TIMESHEETS)
        else -> null
    }
}

@Composable
fun NotificationsInboxScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: NotificationsInboxViewModel,
    onBack: () -> Unit,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "notifications.refresh"),
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val inbox by viewModel.inbox.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    // iOS `.refreshable { notificationService.loadNotifications() }`: the inbox is a live listener here and is kept
    // (known issue #85), so a pull sends what is waiting (online only) and the rows stay.
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    var clientsElsewhere by rememberSaveable { mutableStateOf(false) }
    NotificationsInboxContent(inbox, session.timeZone, onBack, PageRefresh(refreshing) { refresher.refresh() }) { row ->
        // iOS `NotificationsView.open`: a tap marks the row read, closes the inbox (`dismiss()`) and routes the row as a
        // tapped push (`openNotificationDeepLink` → `ContentView.routeNotificationTap`: Home first, then the page).
        viewModel.markRead(row)
        val target = inboxTarget(row.destination)
        if (target == InboxTarget.ClientsElsewhere) clientsElsewhere = true
        nav.openFromInbox(target)
    }
    if (clientsElsewhere) ClientsElsewhereDialog { clientsElsewhere = false }
}

/** A "New client" notice on Android, which has no Clients page yet (known issue #37). */
@Composable
internal fun ClientsElsewhereDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.testTag("notifications.clientsElsewhere"),
        title = { Text(stringResource(R.string.inbox_clients_title)) },
        text = { Text(stringResource(R.string.inbox_clients_body), modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = onClose, modifier = Modifier.testTag("notifications.clientsElsewhere.ok")) { Text(stringResource(R.string.inbox_clients_ok)) }
        },
    )
}

/**
 * Where a tapped inbox row goes (iOS `NotificationsView.open`): the inbox closes and the row is routed as a tapped push,
 * Home first, then its page ([Navigator.openPush]), or its tab ([Navigator.showTab]). With no Android page for its kind
 * ([target] null) the inbox stays, as iOS shows the inbox again (`NotificationDeepLink.open`'s default). Navigation only.
 */
internal fun Navigator.openFromInbox(target: InboxTarget?) {
    when (target) {
        is InboxTarget.Open -> openPush(Page(target.route, target.args))
        is InboxTarget.Tab -> showTab(target.name)
        InboxTarget.ClientsElsewhere, null -> Unit
    }
}

/** iOS `NotificationsView` for one state (tests). Dates are shown in the organisation's zone. */
@Composable
internal fun NotificationsInboxContent(
    inbox: AccountLoad<List<InboxRow>>,
    timeZone: String,
    onBack: () -> Unit,
    refresh: PageRefresh? = null,
    onOpen: (InboxRow) -> Unit,
) {
    // iOS `createdAt.formatted(date: .abbreviated, time: .shortened)` in British English ("8 Dec 2026 at 09:00"), in the
    // organisation's zone (never the phone's). Display only.
    val format = DateTimeFormatter.ofPattern(INBOX_DATE_PATTERN, Locale.UK).withZone(ZoneId.of(timeZone))
    // iOS: the inline "Notifications" in the navy bar, the navy band under it and the light sheet over it
    // (`.navigationBarTitleDisplayMode(.inline)`, `notificationsNavyBand`, `.ppContentSheet()`).
    PPPage(
        title = stringResource(R.string.inbox_title), tag = "notifications", onBack = onBack, refresh = refresh,
        inlineTitle = true, contentSheet = true,
    ) {
        stateItems(inbox.asPageState(), "notifications") { rows ->
            if (rows.isEmpty()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 320.dp).padding(top = 56.dp).testTag("notifications.empty"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        FamilyTile(Icons.Rounded.NotificationsOff, PPFamily.System, 58.dp)
                        // iOS: `.title3` rounded semibold (NotificationsView.swift:24–26).
                        Text(stringResource(R.string.inbox_empty_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded, color = PPInk.Ink)
                        Text(stringResource(R.string.inbox_empty_body), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                    }
                }
            } else {
                // iOS: 18 above the first card inside the sheet, 10 between cards (each card has 5 above and below).
                item { Spacer(Modifier.height(13.dp)) }
                rows.forEach { row ->
                    item(key = row.id) { InboxRowCard(row, row.createdAtMs?.let { format.format(Instant.ofEpochMilli(it)) }) { onOpen(row) } }
                }
            }
        }
    }
}

@Composable
private fun InboxRowCard(row: InboxRow, date: String?, onClick: () -> Unit) {
    var expanded by rememberSaveable(row.id) { mutableStateOf(false) }
    val long = row.message.length > 180 || row.message.contains('\n')
    val (icon, family) = notificationLook(row.type)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(PPInk.Card)
            .clickable(role = Role.Button, onClick = onClick).padding(14.dp).testTag("notifications.row.${row.id}"),
        verticalAlignment = Alignment.Top,
    ) {
        FamilyTile(icon, family, 36.dp)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(row.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(row.message, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, maxLines = if (expanded) Int.MAX_VALUE else 6)
            row.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2) }
            if (long) {
                Text(
                    stringResource(if (expanded) R.string.inbox_show_less else R.string.inbox_show_more),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = PPColor.Brand,
                    modifier = Modifier.clickable(role = Role.Button) { expanded = !expanded }.testTag("notificationRow.showLess"),
                )
            }
            // iOS `.caption.weight(.medium)`, `.monospacedDigit()`. Ink2, not iOS's tertiary, so it stays readable (4.5:1).
            date?.let {
                Text(
                    it, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Medium,
                    color = PPInk.Ink2, modifier = Modifier.testTag("notifications.row.${row.id}.date"),
                )
            }
        }
    }
}

/** iOS `.abbreviated` date and `.shortened` time in British English, joined by "at" ("8 Dec 2026 at 09:00"). */
internal const val INBOX_DATE_PATTERN = "d MMM yyyy 'at' HH:mm"
