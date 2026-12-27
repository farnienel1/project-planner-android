package us.projectplanner.android.ui.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import android.text.format.DateFormat
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.CoroutineScope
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
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.leave.AnnualLeaveDeepLink
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.pay.UserTimesheetsTab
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
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel

/** The notifications inbox (A14). The rows are [AccountData.inbox]'s; a tap marks a row read. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NotificationsInboxViewModel internal constructor(
    /** [accountData] with the platform's settings. */
    private val account: (Session, SessionDataViewModel, CoroutineScope) -> AccountData,
    private val reads: NotificationReadWriter,
) : ViewModel(), StartsAgain {
    @Inject constructor(config: PlatformConfigRepository, reads: NotificationReadWriter) :
        this({ session, shared, scope -> accountData(session, shared, config, scope) }, reads)

    private class Lists(val inbox: Flow<AccountLoad<List<InboxRow>>>, val unread: Flow<Int?>)

    private val data = MutableStateFlow<Lists?>(null)
    private var session: Session? = null

    // No local "read" overlay: Firestore shows the write to the live inbox at once, and a refused write goes back to
    // the server's copy (iOS's listener does the same), so the inbox and the bell never disagree.
    val inbox: StateFlow<AccountLoad<List<InboxRow>>> = data
        .flatMapLatest { it?.inbox ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    /** The bell dot: `unreadNotificationBadgeCount`; null until it answers (no dot is guessed). */
    val unread: StateFlow<Int?> = data
        .flatMapLatest { it?.unread ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Rows whose mark-as-read is being handed over, so a double tap writes once. */
    private val marking = mutableSetOf<String>()

    private val noRules = MutableStateFlow(false)
    /** "Mark all read" had no answer from the rules, and wrote nothing. */
    val markAllNoRules: StateFlow<Boolean> = noRules

    /** Counts the visits of the page: an answer that comes once it has closed is not said at the next one. */
    private var visits = 0

    /** Not in [open]: that runs again when the phone is turned or the session is read again, over a line still being read. */
    override fun startAgain() {
        visits++
        noRules.value = false
    }

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        val read = account(session, shared, viewModelScope)
        open(session, read.inbox, read.unreadCount)
    }

    internal fun open(session: Session, inbox: Flow<AccountLoad<List<InboxRow>>>, unread: Flow<Int?>) {
        this.session = session
        data.value = Lists(inbox, unread)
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

    /** "Mark all read": every row the inbox shows that is not read yet, as a tap on it would. */
    fun markAllRead() {
        val s = session ?: return
        val rows = (inbox.value as? AccountLoad.Ready)?.value?.filter { !it.isRead && marking.add(it.id) }.orEmpty()
        if (rows.isEmpty()) return
        val visit = visits
        viewModelScope.launch {
            try {
                val noAnswer = reads.markAllRead(s.organizationId, rows, uid = s.uid) == NotificationReadWriter.Result.RulesUnavailable
                if (visit == visits) noRules.value = noAnswer
            } finally {
                marking.removeAll(rows.map { it.id }.toSet())
            }
        }
    }
}

/**
 * Where a row opens: a page, or a main tab (by `MainTab` name). [Open.over] are the pages the iPhone opens on top of it
 * (Timesheets, then My timesheets), so Back goes through the same pages. [Tab.then] is the page opened on the tab;
 * [Tab.teamLeave] shows Annual leave's Team page (iOS `openHoliday`'s `showRequests`).
 */
sealed interface InboxTarget {
    data class Open(val route: String, val args: Map<String, String> = emptyMap(), val over: List<Page> = emptyList()) : InboxTarget
    data class Tab(val name: String, val then: Page? = null, val teamLeave: Boolean = false) : InboxTarget
}

/**
 * The page for a `notificationDestination` answer, as iOS `NotificationDeepLink.open` maps its kinds to screens. Null:
 * the kind opens nothing here (the inbox itself, or a kind Android has no page for). [weekStartMs]: the week a timesheet
 * notice is about (iOS `deepLinkWeekStart`). Navigation only.
 */
internal fun inboxTarget(destination: JsonObject?, weekStartMs: Long? = null): InboxTarget? {
    val kind = destination?.text("kind") ?: return null
    val related = destination.text("relatedId")?.trim()?.ifEmpty { null }
    val dayKey = destination.text("dayKey")
    val userId = destination.text("userId")?.trim()?.ifEmpty { null }
    // iOS `openJob`: the job, then its section ([JobTile] name) when this person has that tile, and the notice's day.
    fun job(kind: String, section: JobTile? = null): InboxTarget? = related?.let { id ->
        InboxTarget.Open(Routes.JOB, listOfNotNull("id" to id, "kind" to kind, section?.let { "section" to it.name }, dayKey?.let { "dayKey" to it }).toMap())
    }
    // A notice that may not name the job's collection (or names a variation, not a job): the page finds the job first.
    fun findJob(id: Pair<String, String>?, section: JobTile): InboxTarget? = id?.let {
        InboxTarget.Open(Routes.NOTICE_JOB, listOfNotNull(it, destination.text("catalogue")?.let { kind -> "kind" to kind }, "section" to section.name).toMap())
    }
    val jobsTab = InboxTarget.Tab(if (destination.text("catalogue") == "smallWorks") "SmallWorks" else "Projects")
    // iOS opens Timesheets, then the surface on top of it (`InvoicingView.captureTimesheetDeepLink`).
    fun timesheets(route: String, vararg args: Pair<String, String?>) =
        InboxTarget.Open(Routes.TIMESHEETS, over = listOf(Page(route, args.mapNotNull { (name, value) -> value?.let { name to it } }.toMap())))
    // iOS `postTimesheetTeam`: the list, and the person and week whose sheet opens on top of it (`NoticePages.sheet`).
    fun team(list: UserTimesheetsTab) =
        timesheets(Routes.USER_TIMESHEETS, "list" to list.name, "person" to userId, "week" to weekStartMs?.toString(), "dayKey" to dayKey)
    return when (kind) {
        "dailyOverviewDay" -> InboxTarget.Open(Routes.DAILY_OVERVIEW, listOfNotNull(dayKey?.let { "dayKey" to it }).toMap())
        "mySchedule" -> InboxTarget.Open(Routes.MY_SCHEDULE, listOfNotNull(dayKey?.let { "dayKey" to it }).toMap())
        "annualLeave" -> InboxTarget.Tab("AnnualLeave")
        "annualLeavePending" -> InboxTarget.Tab("AnnualLeave", teamLeave = true)
        "annualLeavePerson" -> InboxTarget.Tab("AnnualLeave", then = (userId ?: related)?.let { Page(Routes.PERSON_LEAVE, mapOf("id" to it)) }, teamLeave = true)
        "projectDetail" -> job("projects") ?: InboxTarget.Tab("Projects")
        "projectScheduling" -> job("projects", JobTile.Scheduling) ?: InboxTarget.Tab("Projects")
        "smallWorksDetail" -> job("smallWorks") ?: InboxTarget.Tab("SmallWorks")
        "smallWorksScheduling" -> job("smallWorks", JobTile.Scheduling) ?: InboxTarget.Tab("SmallWorks")
        "jobMaterials" -> findJob(related?.let { "id" to it }, JobTile.Materials) ?: jobsTab
        "healthSafety" -> findJob(related?.let { "id" to it }, JobTile.HealthSafety) ?: jobsTab
        "variations" -> findJob(related?.let { "id" to it }, JobTile.Variations) ?: jobsTab
        // The variation's own job, read from the variation (iOS `FirebaseBackend.variationParent`).
        "variationDetail" -> findJob(related?.let { "variation" to it }, JobTile.Variations) ?: jobsTab
        "projectsList" -> InboxTarget.Tab("Projects")
        "smallWorksList" -> InboxTarget.Tab("SmallWorks")
        "home" -> InboxTarget.Tab("Home")
        "warnings" -> InboxTarget.Open(Routes.WARNINGS)
        "materialOrders" -> InboxTarget.Open(Routes.WHOLESALERS)
        "clients" -> InboxTarget.Open(Routes.CLIENTS)
        "manageUsers" -> InboxTarget.Open(Routes.MANAGE_USERS)
        "userEdit" -> InboxTarget.Open(Routes.MANAGE_USERS, listOfNotNull(related?.let { "id" to it }).toMap())
        "tasks" -> InboxTarget.Open(Routes.TASKS)
        "qualifications" -> InboxTarget.Open(Routes.QUALIFICATIONS)
        // Your own opens the list of your timesheets, whatever week it names, as iOS (`pushMyTimesheets`).
        "timesheetMine" -> timesheets(Routes.MY_TIMESHEETS)
        "timesheetTeamAwaiting" -> team(UserTimesheetsTab.Awaiting)
        "timesheetTeamSigned" -> team(UserTimesheetsTab.Signed)
        // The payrun the notice names (iOS `OvertimeDeepLinkView`). No person: the signed-in one.
        "overtimeMine" -> timesheets(Routes.NOTICE_OVERTIME, "request" to related, "dayKey" to dayKey)
        "overtimeUser" -> userId?.let { timesheets(Routes.NOTICE_OVERTIME, "person" to it, "request" to related, "dayKey" to dayKey) } ?: InboxTarget.Open(Routes.TIMESHEETS)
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
    // iOS `.refreshable { notificationService.loadNotifications() }`: the inbox is asked for again when its live
    // read failed, and kept when it works (known issue #85); what is waiting is sent (online only) and the rows stay.
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    val noRules by viewModel.markAllNoRules.collectAsStateWithLifecycle()
    NotificationsInboxContent(inbox, session.timeZone, onBack, PageRefresh(refreshing) { refresher.refresh() }, onMarkAllRead = viewModel::markAllRead, markAllNoRules = noRules) { row ->
        // iOS `NotificationsView.open`: a tap marks the row read, closes the inbox (`dismiss()`) and routes the row as a
        // tapped push (`openNotificationDeepLink` → `ContentView.routeNotificationTap`: Home first, then the page).
        viewModel.markRead(row)
        nav.openFromInbox(inboxTarget(row.destination, row.weekStartMs))
    }
}

/**
 * Where a tapped inbox row goes (iOS `NotificationsView.open`): the inbox closes and the row is routed as a tapped push,
 * Home first, then its page ([Navigator.openPush]), or its tab ([Navigator.showTab]). With no Android page for its kind
 * ([target] null) the inbox stays, as iOS shows the inbox again (`NotificationDeepLink.open`'s default). Navigation only.
 */
internal fun Navigator.openFromInbox(target: InboxTarget?) {
    when (target) {
        is InboxTarget.Open, is InboxTarget.Tab -> openNotice(target)
        null -> Unit
    }
}

/** Opens a notice's page (Home first, [Navigator.openPush]) with the pages over it, or its tab. Shared by the inbox and a tapped push. */
internal fun Navigator.openNotice(target: InboxTarget) {
    when (target) {
        is InboxTarget.Open -> {
            openPush(Page(target.route, target.args))
            target.over.forEach(::open)
        }
        is InboxTarget.Tab -> {
            if (target.teamLeave) AnnualLeaveDeepLink.showTeam()
            showTab(target.name, target.then)
        }
    }
}

/** iOS `NotificationsView` for one state (tests). Dates are shown in the organisation's zone. */
@Composable
internal fun NotificationsInboxContent(
    inbox: AccountLoad<List<InboxRow>>,
    timeZone: String,
    onBack: () -> Unit,
    refresh: PageRefresh? = null,
    twentyFourHour: Boolean = DateFormat.is24HourFormat(LocalContext.current),
    onMarkAllRead: () -> Unit = {},
    markAllNoRules: Boolean = false,
    onOpen: (InboxRow) -> Unit,
) {
    // iOS `createdAt.formatted(date: .abbreviated, time: .shortened)` in British English ("8 Dec 2026 at 09:00"), in the
    // organisation's zone (never the phone's). 12 or 24 hours as the phone is set, as iOS. Display only.
    val format = DateTimeFormatter.ofPattern(if (twentyFourHour) INBOX_DATE_PATTERN else INBOX_DATE_PATTERN_12, Locale.UK).withZone(ZoneId.of(timeZone))
    // iOS: the inline "Notifications" in the navy bar, the navy band under it and the light sheet over it
    // (`.navigationBarTitleDisplayMode(.inline)`, `notificationsNavyBand`, `.ppContentSheet()`).
    PPPage(
        title = stringResource(R.string.inbox_title), tag = "notifications", onBack = null, refresh = refresh,
        inlineTitle = true, contentSheet = true,
        // iOS: a sheet with "Done" on the right and no back chevron; the phone's Back closes it too.
        actions = {
            TextButton(onClick = onBack, modifier = Modifier.testTag("notifications.done")) {
                Text(stringResource(R.string.inbox_done), color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
            }
        },
    ) {
        stateItems(inbox.asPageState(), "notifications", list = R.string.list_notifications) { rows ->
            if (rows.isEmpty()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 320.dp).padding(top = 56.dp).testTag("notifications.empty"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        IconTile(Icons.Rounded.NotificationsOff, PPFamily.System, size = 58.dp, lifted = true)
                        // iOS: `.title3` rounded semibold (NotificationsView.swift:24–26).
                        Text(stringResource(R.string.inbox_empty_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded, color = PPInk.Ink)
                        Text(stringResource(R.string.inbox_empty_body), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                    }
                }
            } else {
                // iOS: 18 above the first card inside the sheet, 10 between cards (each card has 5 above and below).
                item { Spacer(Modifier.height(13.dp)) }
                // Web `NotificationsPopover`: only while a row is unread. The iPhone has no button for it yet.
                if (rows.any { !it.isRead }) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
                            TextButton(onClick = onMarkAllRead, modifier = Modifier.testTag("notifications.markAllRead")) {
                                Text(stringResource(R.string.inbox_mark_all_read), color = PPInk.BlueText, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (markAllNoRules) item { Text(stringResource(R.string.engine_failed), Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("notifications.markAllNoRules"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                }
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
    // Its words did not fit the six lines: at the largest text that is well under iOS's 180 letters.
    var cut by remember(row.message) { mutableStateOf(false) }
    val long = expanded || cut || row.message.length > 180 || row.message.contains('\n')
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
            Text(
                row.message, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, maxLines = if (expanded) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) cut = it.hasVisualOverflow },
            )
            row.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2) }
            if (long) {
                Text(
                    stringResource(if (expanded) R.string.inbox_show_less else R.string.inbox_show_more),
                    style = MaterialTheme.typography.bodySmall,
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

/** The same on a phone set to the 12-hour clock ("8 Dec 2026 at 9:00 am"). */
internal const val INBOX_DATE_PATTERN_12 = "d MMM yyyy 'at' h:mm a"
