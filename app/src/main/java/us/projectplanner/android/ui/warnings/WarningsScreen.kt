package us.projectplanner.android.ui.warnings

import java.util.UUID
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.orgsettings.OrgSection
import us.projectplanner.android.ui.theme.PPFont
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.BeachAccess
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Person
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import us.projectplanner.android.data.CardWords
import us.projectplanner.android.data.NoticeCard
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.WarningsData
import us.projectplanner.android.data.WarningsNotChecked
import us.projectplanner.android.data.WarningsWords
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import us.projectplanner.android.data.offline.ActionGate
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import us.projectplanner.android.ui.orgsettings.MODE_WEEK
import us.projectplanner.android.ui.orgsettings.MODE_INVOICING
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.components.iosSpacer
import us.projectplanner.android.ui.components.iosShrinksTo
import us.projectplanner.android.ui.components.IosHStack
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.ClashBooking
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.LeavePageTarget
import us.projectplanner.android.data.ClashOverlap
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.WarningsWaitNote
import us.projectplanner.android.ui.booking.BookingEditNotice
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.StripeCard
import us.projectplanner.android.ui.components.barButtonFontSize
import us.projectplanner.android.ui.components.standingItem
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.schedule.ScheduleFormat
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFamily

@Composable
fun WarningsScreen(session: Session, shared: SessionDataViewModel, viewModel: WarningsViewModel, onClose: () -> Unit) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(session, visit) { viewModel.open(session, shared, visit) }
    val shown by viewModel.visit.collectAsStateWithLifecycle()
    val latest by viewModel.ui.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val question by viewModel.question.collectAsStateWithLifecycle()
    val bookingNotice by viewModel.bookingNotice.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val waiting by viewModel.waiting.collectAsStateWithLifecycle()
    val ui = if (shown == visit) latest else WarningsUi.Loading
    // Not an admin or manager: the page closes (the menu does not offer it to them either).
    LaunchedEffect(ui) { if (ui == WarningsUi.Locked) onClose() }
    val nav = LocalNavigator.current
    WarningsPage(
        ui,
        // Not over another visit's page: [WarningsViewModel.open] forgets the last visit's question.
        question = question?.takeIf { shown == visit },
        message = message,
        commands = viewModel,
        onClose = onClose,
        organisationName = session.organizationName,
        // iOS `warningsNavBar`: the gear only for admin access (`userStore.hasAdminAccess()`, the session's
        // `permissionLevelOf` "admin"), opening Organisation settings' Warnings page; Back, or a save, returns here.
        onSettings = if (session.permissionLevel == ADMIN_LEVEL) {
            { nav.open(Routes.ORGANISATION_SETTINGS_PAGE, "section" to OrgSection.Warnings.id, "from" to Routes.WARNINGS) }
        } else null,
        open = WarningsOpen(
            day = { dayKey -> nav.open(Routes.DAILY_OVERVIEW, "dayKey" to dayKey) },
            bookLabour = { dayKey, people -> nav.open(Routes.BOOK_LABOUR, "dayKey" to dayKey, "focus" to people.joinToString(",").ifEmpty { null }) },
            // iOS `openAnnualLeave`: the Annual leave tab for the viewer's own, that person's leave for anyone else's.
            annualLeave = { target -> target.personId?.let { nav.open(Routes.PERSON_LEAVE, "id" to it) } ?: nav.showTab(LEAVE_TAB) },
            operative = { userId -> nav.open(Routes.EDIT_USER, "id" to userId) },
        ),
        bookingNotice = bookingNotice.takeIf { shown == visit },
        onBookingNoticeShown = viewModel::bookingNoticeShown,
        refreshing = refreshing,
        waiting = waiting,
    )
}

/** Where the cards' buttons go. */
internal class WarningsOpen(
    /** "Open daily overview" on the card's organisation day (`YYYY-MM-DD`). */
    val day: (String) -> Unit = {},
    /** "Book labour for this day" / "Book the PM": the day, and the ids of the people to list first. */
    val bookLabour: (String, List<String>) -> Unit = { _, _ -> },
    val annualLeave: (LeavePageTarget) -> Unit = {},
    /** "Open operative": that person's account. */
    val operative: (String) -> Unit = {},
)

/** `MainTab.AnnualLeave`. */
private const val LEAVE_TAB = "AnnualLeave"

/** What the page's buttons ask for, each with the key of its card ([WarningsViewModel] does it). */
interface WarningsCommands {
    fun refresh()
    fun sort(next: String)
    fun approve(key: String)
    fun unapprove(key: String)
    fun dismiss(key: String)
    /** The trash on the booking [bookingId] of the clash [key]. */
    fun deleteBooking(key: String, bookingId: String)
    fun confirmDismiss()
    fun keepWarning()
    fun messageShown(id: Long)
}

/** The page and the Dismiss question over it, each button joined to its command. */
@Composable
internal fun WarningsPage(
    ui: WarningsUi,
    question: DismissQuestion?,
    message: WarningsMessage?,
    commands: WarningsCommands,
    onClose: () -> Unit,
    organisationName: String,
    onSettings: (() -> Unit)?,
    open: WarningsOpen,
    bookingNotice: BookingEditRouting.Notice? = null,
    onBookingNoticeShown: (Long) -> Unit = {},
    refreshing: Boolean = false,
    waiting: WarningsWaiting = WarningsWaiting(),
) {
    WarningsContent(
        ui,
        onClose = onClose,
        organisationName = organisationName,
        onSettings = onSettings,
        onSort = commands::sort,
        actions = WarningsContentActions(
            onApprove = commands::approve,
            onUnapprove = commands::unapprove,
            open = open,
            onDismiss = commands::dismiss,
            onDeleteBooking = commands::deleteBooking,
        ),
        message = message,
        onMessageShown = commands::messageShown,
        bookingNotice = bookingNotice,
        onBookingNoticeShown = onBookingNoticeShown,
        onRefresh = commands::refresh,
        refreshing = refreshing,
        waiting = waiting,
    )
    question?.let { DismissQuestionSheet(it, onConfirm = commands::confirmDismiss, onKeep = commands::keepWarning) }
}

/** The page's buttons: Approve, Un-approve and a booking's trash, by the clash's key, Dismiss, by the card's, and the links. */
internal data class WarningsContentActions(
    val onApprove: (String) -> Unit = {},
    val onUnapprove: (String) -> Unit = {},
    val open: WarningsOpen = WarningsOpen(),
    /** A card's Dismiss, with [NoticeCard.key] or [ClashCard.cardId]. */
    val onDismiss: (String) -> Unit = {},
    /** The trash: the clash's [ClashCard.cardId] and the booking's id. */
    val onDeleteBooking: (String, String) -> Unit = { _, _ -> },
)

@Composable
internal fun WarningsContent(
    ui: WarningsUi,
    onClose: () -> Unit,
    onSort: (String) -> Unit,
    /** iOS `organisationSubtitle`: the open company's name under the title. */
    organisationName: String? = null,
    /** The admin's gear (iOS `warnings.settings`); null hides it. */
    onSettings: (() -> Unit)? = null,
    actions: WarningsContentActions = WarningsContentActions(),
    message: WarningsMessage? = null,
    onMessageShown: (Long) -> Unit = {},
    bookingNotice: BookingEditRouting.Notice? = null,
    onBookingNoticeShown: (Long) -> Unit = {},
    /** iOS `warnings.refresh`, on the bar for everyone who sees the page. */
    onRefresh: () -> Unit = {},
    refreshing: Boolean = false,
    /** The rulebook's words while the scan has not finished, and its note (`warningsWaitNote`), which stands in place of "Last updated". */
    waiting: WarningsWaiting = WarningsWaiting(),
) {
    val state: PageState<WarningsUi.Ready> = when (ui) {
        is WarningsUi.Ready -> PageState.Ready(ui, ui.offline && waiting.note == null)
        is WarningsUi.RulesUnavailable -> PageState.RulesUnavailable
        else -> PageState.Loading
    }
    val ready = ui as? WarningsUi.Ready
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    Box(Modifier.fillMaxSize()) {
        PPPage(
            title = stringResource(R.string.warnings_title),
            tag = "warnings",
            onBack = null,
            // iOS `warningsNavBar`: "Done", the small title with the company under it, Refresh and the gear, all kept in sight.
            leading = {
                TextButton(onClick = onClose, modifier = Modifier.testTag("warnings.back")) {
                    Text(stringResource(R.string.inbox_done), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = barButtonFontSize(), maxLines = 1)
                }
            },
            inlineUnder = organisationName?.takeIf { it.isNotBlank() },
            barStays = true,
            headerStays = false,
            actions = {
                RefreshButton(refreshing, waiting.words?.refreshing, onRefresh)
                if (onSettings != null) SettingsGear(onSettings)
            },
            // iOS `ppContentSheet()`: the page below the navy is a sheet with rounded top corners (owner ruling 16 Dec;
            // #215 owner question 2; PPHomeComponents.swift:78–92).
            contentSheet = true,
            header = {
                ready?.notChecked?.let { WarningsNotCheckedNote(it) }
                // iOS draws the hero only while there are active warnings (`warningsScroll`); `emptyState` has none.
                if (ready != null && ready.active.isNotEmpty()) WarningsHero(ready)
            },
        ) {
            if (ui == WarningsUi.Loading) {
                item { WarningsLoading(refreshing, waiting) }
            } else stateItems(state, "warnings", readOnlyOffline = true) { r ->
                // iOS: the note above the saved list; with nothing in it the page waits as if nothing was saved.
                standingItem { waiting.note?.takeIf { r.active.isNotEmpty() }?.let { WaitNote(it, Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) } }
                // Checks whose rule had no answer are left out (as iOS), never guessed: the page says so.
                if (r.skipped.isNotEmpty()) item { WarningsSkippedNote(r.skipped) }
                if (r.waiting.isNotEmpty()) item { WarningsWaitingNote(r.waiting) }
                if (r.active.isEmpty()) {
                    // iOS `emptyState`: no hero, chips or sort; the tick, "No active warnings" and the priorities line,
                    // then the approved clashes.
                    // With checks that could not run, "No active warnings" would be a guess: only the note above.
                    // Nor from this phone's copy alone, or with a list that could not be read (Home's chip says "–" then).
                    if (refreshing || (r.offline && waiting.note != null)) item { WarningsLoading(refreshing, waiting) }
                    // iOS `.incomplete`: the reason on the navy and nothing under it.
                    else if (r.notChecked != null) return@stateItems
                    else if (r.skipped.isEmpty() && r.waiting.isEmpty()) item { if (r.offline) WarningsNotKnown() else WarningsEmpty(r.words) }
                    r.fallbackNotice?.let { text ->
                        item { Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("warnings.fallback")) }
                    }
                    approvedItems(r, actions)
                    return@stateItems
                }
                // iOS puts the filter chips, then the sort row, on the page (`WarningsFilterChipsRow` and
                // `warningsSortControl` in the content sheet's `LazyVStack(spacing: 14)`, WarningsDetailView.swift:481–484),
                // not on the navy header.
                item { FilterRow(r, filter) { filter = it } }
                item { SortRow(r.direction, onSort) }
                r.fallbackNotice?.let { text ->
                    item { Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("warnings.fallback")) }
                }
                val rows = r.active.filter { row ->
                    when (filter) {
                        FILTER_CLASHES -> row is ClashCard
                        FILTER_MATERIALS -> row is NoticeRow && row.kind == NoticeRow.MATERIALS
                        FILTER_QUALIFICATIONS -> row is NoticeRow && row.kind in QUALIFICATION_KINDS
                        FILTER_UNBOOKED -> row is NoticeRow && row.kind == NoticeRow.UNBOOKED
                        FILTER_ANNUAL_LEAVE -> row is NoticeRow && row.kind == NoticeRow.LEAVE
                        else -> true
                    }
                }
                if (rows.isEmpty() && !r.offline && SKIPPED_BY_FILTER[filter]?.any { r.notRun(it) } != true) {
                    // A check that could not run is named in the note above; "none" under it would be a guess, and so it would
                    // from this phone's copy alone or with a list that could not be read. The words are about this chip only:
                    // "No active warnings" stood under "3 ACTIVE ISSUES". The iPhone shows nothing here.
                    item { EmptyCard(stringResource(R.string.warnings_empty_filter), "warnings.empty") }
                }
                // A day's unbooked people share one card (`unbookedWarningDays`), drawn where the first of them sorts.
                val drawn = HashSet<String>()
                for (row in rows) {
                    when (row) {
                        is ClashCard -> item(key = "a-${row.cardId}") {
                            ClashCardView(row, r, actions)
                        }
                        is NoticeRow -> {
                            val card = r.cards.byRow[row.key]
                            if (card == null) {
                                // A notice that comes twice is drawn once, as its card is and as it counts: two items with one key stop the app.
                                if (drawn.add("n-${row.key}")) item(key = "n-${row.key}") { NoticeRowView(row) }
                            } else if (drawn.add(card.key)) {
                                item(key = "c-${card.key}") { NoticeCardView(card, r, actions) }
                            }
                        }
                    }
                }
                if (filter == FILTER_ALL || filter == FILTER_CLASHES) approvedItems(r, actions)
            }
            // Under "Couldn't load the rules — try again": which input or rule failed, in developer words.
            (ui as? WarningsUi.RulesUnavailable)?.detail?.let { detail -> item { WarningsFailureDetail(detail) } }
        }
        WarningsMessageHost(message, onMessageShown, Modifier.align(Alignment.BottomCenter))
        BookingEditNotice(bookingNotice, onBookingNoticeShown, tag = "warnings.bookingNotice", modifier = Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * iOS `incompleteDataBanner`: why nothing was checked, on the navy with nothing under it. The iPhone may show its last whole list
 * there; here a list from before is never shown, as an approval or a dismissal made since would be missing from it (known issue #360).
 */
@Composable
private fun WarningsNotCheckedNote(why: WarningsNotChecked) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.padding(top = 8.dp, bottom = 8.dp).fillMaxWidth().background(PPColor.OnNavyFill, shape).border(0.5.dp, PPColor.OnNavyStroke, shape).padding(12.dp)
            .testTag("warnings.incompleteData"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.WifiOff, contentDescription = null, tint = PPColor.WarningAmber, modifier = Modifier.size(16.dp))
        val style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
        val words = when (why) {
            WarningsNotChecked.Bookings -> R.string.warnings_bookings_not_read
            WarningsNotChecked.ManagerSchedules -> R.string.warnings_schedules_not_read
        }
        Text(stringResource(words), style = style, color = Color.White.copy(alpha = 0.9f))
    }
}

/** The small secondary line under "Couldn't load the rules — try again": "Details: organisation document". */
@Composable
private fun WarningsFailureDetail(detail: String) {
    Text(
        stringResource(R.string.warnings_failure_detail, failureDetailWords(detail)),
        style = MaterialTheme.typography.bodySmall,
        color = PPInk.Ink2,
        modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).testTag("warnings.rulesUnavailable.detail"),
    )
}

/**
 * [detail] with each developer name split into its words ("acceptedBookingClashes" → "accepted booking clashes"), so
 * the line wraps between words at the largest text on a small phone instead of splitting a name mid-word (CI, 21 Dec:
 * "acceptedBookingClash|es" at LargeTextSmallScreen). Display only: the device log keeps the names as written.
 */
internal fun failureDetailWords(detail: String): String =
    detail.replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), " ").lowercase()

/**
 * "Some warnings were not checked: material cut-off. Tap Refresh to try again." Over the list, never a guess. It does not say
 * that none are listed: a kind's other checks can still have rows under it (its chip then says "Materials · 1").
 */
@Composable
private fun WarningsSkippedNote(skipped: List<String>) {
    Text(
        stringResource(R.string.warnings_checks_skipped, skipped.joinToString()),
        style = MaterialTheme.typography.bodySmall,
        color = PPInk.AmberText,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("warnings.skipped"),
    )
}

/** "Still checking: annual leave." Android only: iOS waits for every input before it shows the list (review of #373, L1). */
@Composable
private fun WarningsWaitingNote(waiting: List<String>) {
    Text(
        stringResource(R.string.warnings_checks_waiting, waiting.joinToString()),
        style = MaterialTheme.typography.bodySmall,
        color = PPInk.Ink2,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("warnings.waiting"),
    )
}

/** iOS `approvedClashesSection`: the title, its caption and one row per approved clash with Un-approve. */
private fun LazyListScope.approvedItems(r: WarningsUi.Ready, actions: WarningsContentActions) {
    if (r.approved.isEmpty()) return
    item { SectionTitle(stringResource(R.string.warnings_approved_section), rounded = false) }
    item {
        Text(stringResource(R.string.warnings_approved_caption), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp))
    }
    for (card in r.approved) item(key = "ok-${card.cardId}") { ApprovedRow(card, r, onUnapprove = { actions.onUnapprove(card.cardId) }) }
    // Once under them all, as iOS (`offlinePolicy.onlineOnlyMessage`), not under every row.
    if (r.approveGate != ActionGate.Enabled) item { Box(Modifier.padding(horizontal = 20.dp)) { GateReason(r.approveGate, "warnings.approved") } }
}

/**
 * iOS `WarningsHeroCard` (WarningsRevampViews.swift:21–68) on the navy: "ACTIVE ISSUES" (`.caption2` semibold, upper
 * case, tracking 1.1, `onNavySecondary`), the count (`.largeTitle` rounded bold, white, monospaced digits) and "need
 * attention" (`.title3` rounded bold, white at 60 %), and the alert tile (44); then (18 below) High / Medium / Low as
 * iOS `PPStat`s between `PPStatDivider`s, High in `warningAmber`; then (16 below) the legend in `.caption`,
 * `onNavyCaption`. The count and the three figures are `warningSeverityCounts` (RULEBOOK §5 "Priorities", 1.137.0,
 * P380; iOS `WarningsService.warningCount` / `highCount` / `mediumCount` / `lowCount`), the legend is
 * `WARNINGS_PRIORITY_LEGEND_TEXT`. iOS keeps the count line on one line and shrinks it to 70 %; here it wraps instead,
 * so the largest text is never cut (known issue #281 (5)).
 */
@Composable
private fun WarningsHero(r: WarningsUi.Ready) {
    Column(Modifier.padding(top = 8.dp).fillMaxWidth().testTag("warnings.hero")) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.warnings_active_issues).uppercase(),
                    fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp,
                    color = PPColor.OnNavySecondary, modifier = Modifier.testTag("warnings.hero.label"),
                )
                val count = r.activeCount.toString()
                val words = stringResource(R.string.warnings_need_attention)
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontSize = 34.sp, color = Color.White, fontFeatureSettings = "tnum")) { append(count) }
                        append("\u00A0")
                        withStyle(SpanStyle(fontSize = 20.sp, color = Color.White.copy(alpha = 0.6f))) { append(words) }
                    },
                    fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, lineHeight = 41.sp,
                    modifier = Modifier.testTag("warnings.hero.count"),
                )
            }
            IconTile(Icons.Rounded.Warning, PPFamily.Alert, size = 44.dp, lifted = true)
        }
        r.counts?.let { counts -> PriorityStats(counts.high, counts.medium, counts.low) }
        r.words?.legend?.let { legend ->
            Text(
                legend, fontSize = 12.sp, lineHeight = 18.sp, color = PPColor.OnNavyCaption,
                modifier = Modifier.padding(top = 16.dp).testTag("warnings.hero.legend"),
            )
        }
    }
}

/**
 * iOS hero `HStack(spacing: 12) { PPStat · PPStatDivider · PPStat · PPStatDivider · PPStat }`
 * (WarningsRevampViews.swift:55–62): three equal columns. At the largest text on a small phone a column is narrower
 * than "Medium", which Compose would break mid-word ("Mediu" / "m"), where SwiftUI keeps the word whole. So the
 * words are measured at the user's own text size: when any label or figure is wider than its column, the three stats
 * stack one under another, full width, with a hairline between them. Text is never shrunk or cut.
 */
@Composable
private fun PriorityStats(high: Int, medium: Int, low: Int) {
    val stats = listOf(
        Triple(high, stringResource(R.string.warnings_priority_high), "warnings.hero.high"),
        Triple(medium, stringResource(R.string.warnings_priority_medium), "warnings.hero.medium"),
        Triple(low, stringResource(R.string.warnings_priority_low), "warnings.hero.low"),
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.padding(top = 18.dp).fillMaxWidth().testTag("warnings.hero.priorities")) {
        // Five children 12 apart (four gaps) plus two 1-wide hairlines, then three equal columns.
        val column = (maxWidth - 12.dp * 4 - 2.dp) / 3
        val widest = with(density) {
            stats.maxOf { (value, label, _) ->
                maxOf(
                    measurer.measure(label, PriorityLabelStyle).size.width,
                    measurer.measure(value.toString(), PriorityValueStyle).size.width,
                ).toDp()
            }
        }
        if (widest <= column) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                stats.forEachIndexed { i, (value, label, tag) ->
                    if (i > 0) PriorityDivider()
                    PriorityStat(value, label, highlight = i == 0, tag = tag, modifier = Modifier.weight(1f))
                }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                stats.forEachIndexed { i, (value, label, tag) ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.12f)))
                    PriorityStat(value, label, highlight = i == 0, tag = tag, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

private val PriorityValueStyle = TextStyle(
    fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, fontFeatureSettings = "tnum",
)
private val PriorityLabelStyle = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)

/**
 * iOS `PPStat` (PPHomeComponents.swift:191–220): the figure (`.title` rounded bold, monospaced digits; `warningAmber`
 * for High, else white) over its label (`.caption`, `onNavyCaption`, up to two lines). TalkBack reads "3 High".
 */
@Composable
private fun PriorityStat(value: Int, label: String, highlight: Boolean, tag: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}.testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            value.toString(), style = MaterialTheme.typography.titleLarge.merge(PriorityValueStyle),
            color = if (highlight) PPColor.WarningAmber else Color.White,
            modifier = Modifier.testTag("$tag.value"),
        )
        Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = PPColor.OnNavyCaption, maxLines = 2, modifier = Modifier.testTag("$tag.label"))
    }
}

/** iOS `PPStatDivider`: a 1 wide hairline in white at 12 %, as tall as the figures, hidden from TalkBack. */
@Composable
private fun PriorityDivider() {
    Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.12f)))
}

/**
 * iOS `emptyState` (WarningsDetailView.swift:409–464) once the scan has answered: the tick tile (`PPIconTile`
 * checkmark, `.sites`, 64), `WARNINGS_EMPTY_TITLE` (`.title3` rounded bold) and `WARNINGS_EMPTY_PRIORITY_TEXT`
 * (`.subheadline`, muted), centred, 40 from the sheet's top.
 */
@Composable
private fun WarningsEmpty(words: WarningsWords?) {
    Column(
        Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 32.dp).padding(horizontal = 24.dp).testTag("warnings.empty"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        IconTile(Icons.Rounded.Check, PPFamily.Sites, size = 64.dp, lifted = true)
        // `WARNINGS_EMPTY_TITLE` and `WARNINGS_EMPTY_PRIORITY_TEXT` (1.137.0, P380): the iPhone's words, from the rulebook.
        Text(words?.emptyTitle ?: stringResource(R.string.warnings_empty), fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center, modifier = Modifier.testTag("warnings.empty.title"))
        words?.emptyText?.let { text ->
            Text(text, fontSize = 15.sp, lineHeight = 20.sp, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.testTag("warnings.empty.detail"))
        }
    }
}

/**
 * Nothing active in what this phone has, but not every list has come from the server: never the tick and "No active
 * warnings". The iPhone keeps "Loading warnings…" until a scan of loaded data has run (`hasCompletedLiveDetection`); the
 * sentence is the one its Refresh says then (`warnings_still_loading`): the rulebook has none for a phone that is offline or a list
 * that could not be read (P465). Online and only the phone's copy so far: [WarningsLoading] with the rulebook's note.
 */
@Composable
private fun WarningsNotKnown() {
    EmptyCard(stringResource(R.string.warnings_still_loading), "warnings.notKnown")
}

/**
 * iOS `emptyState` while the scan has not answered: a large spinner, `WARNINGS_LOADING_COPY`'s "Loading warnings…" (`.title3`
 * rounded bold) and what it waits for (`.subheadline`, muted), centred, with the weak-signal note under them. "Scanning for
 * warnings…" is said only while Refresh runs, as on the iPhone (known issue #281). Until the words have come the spinner is alone.
 */
@Composable
private fun WarningsLoading(scanning: Boolean, waiting: WarningsWaiting) {
    Column(
        Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 32.dp).padding(horizontal = 24.dp).testTag("warnings.scanning"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(Modifier.padding(top = 32.dp).size(36.dp).testTag("warnings.loading"))
        val words = waiting.words ?: return@Column
        Text(if (scanning) words.refreshing else words.loading, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
        Text(words.body, fontSize = 15.sp, lineHeight = 20.sp, color = PPInk.Ink2, textAlign = TextAlign.Center)
        waiting.note?.let { WaitNote(it) }
    }
}

/** `warningsWaitNote`: "Weak signal" in ink beside the amber triangle, anything else quiet (iOS `weakSignalNote`, `updatingNote`). */
@Composable
private fun WaitNote(note: WarningsWaitNote, modifier: Modifier = Modifier) {
    val weak = note.kind == WEAK_SIGNAL
    Row(modifier.semantics(mergeDescendants = true) {}.testTag("warnings.waitNote"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (weak) Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPInk.Amber, modifier = Modifier.size(16.dp))
        Text(note.text, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = if (weak) FontWeight.Medium else FontWeight.Normal, color = if (weak) PPInk.Ink else PPInk.Ink2)
    }
}

/** [WarningsWaitNote.kind] of the note that has the triangle. */
private const val WEAK_SIGNAL = "weakSignal"

/**
 * iOS `warnings.refresh`: `arrow.clockwise` on the navy bar, left of the gear, "Refresh warnings" to TalkBack; a spinner
 * and no taps while [busy], when TalkBack also says "Scanning for warnings…" ([scanning]).
 */
@Composable
private fun RefreshButton(busy: Boolean, scanning: String?, onClick: () -> Unit) {
    val label = stringResource(R.string.warnings_refresh)
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(enabled = !busy, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; if (busy && scanning != null) stateDescription = scanning }.testTag("warnings.refresh"),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp).testTag("warnings.refresh.spinner"), strokeWidth = 2.dp, color = Color.White)
        else Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

/** iOS `warnings.settings`: the gear on the navy bar, "Warning settings" to TalkBack. */
@Composable
private fun SettingsGear(onClick: () -> Unit) {
    val label = stringResource(R.string.warnings_settings)
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.testTag("warnings.settings"),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.Settings, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp)) }
}

/** `permissionLevelOf`'s answer for admin access (iOS `hasAdminAccess()`). */
private const val ADMIN_LEVEL = "admin"

/** A message's words: iOS's, or the rulebook's ([WarningsMessage.text]). */
@Composable
internal fun warningsMessageText(message: WarningsMessage): String = when (message.kind) {
    WarningsMessageKind.APPROVE_REFUSED -> stringResource(R.string.warnings_approve_refused)
    WarningsMessageKind.APPROVE_FAILED -> stringResource(R.string.warnings_approve_failed)
    WarningsMessageKind.UNAPPROVE_REFUSED -> stringResource(R.string.warnings_unapprove_refused)
    WarningsMessageKind.UNAPPROVE_FAILED -> stringResource(R.string.warnings_unapprove_failed)
    WarningsMessageKind.PENDING_SYNC -> stringResource(R.string.warnings_pending_sync)
    WarningsMessageKind.ONLINE_ONLY, WarningsMessageKind.DISMISS_FAILED -> message.text ?: stringResource(R.string.engine_failed)
    WarningsMessageKind.BOOKING_NOT_DELETED -> message.text ?: stringResource(R.string.booking_not_deleted_fallback)
    WarningsMessageKind.RULES_UNAVAILABLE -> stringResource(R.string.engine_failed)
    WarningsMessageKind.STILL_LOADING -> stringResource(R.string.warnings_still_loading)
    WarningsMessageKind.UPDATED -> message.updated?.let { updated ->
        // iOS `clashLookaheadMode.displayName`, the words of the settings page's three choices.
        val mode = stringResource(
            when (updated.scanned.mode) {
                MODE_INVOICING -> R.string.org_warnings_mode_invoicing
                MODE_WEEK -> R.string.org_warnings_mode_week
                else -> R.string.org_warnings_mode_days
            },
        )
        stringResource(R.string.warnings_updated, updated.active, mode, ScheduleFormat.range(updated.scanned.startDayKey, updated.scanned.endDayKey))
    } ?: stringResource(R.string.engine_failed)
}

/** An approve, un-approve or dismissal message: a snackbar. */
@Composable
private fun WarningsMessageHost(message: WarningsMessage?, onShown: (Long) -> Unit, modifier: Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val text = message?.let { warningsMessageText(it) }
    LaunchedEffect(message) {
        if (message != null && text != null) {
            snackbar.showSnackbar(text)
            onShown(message.id)
        }
    }
    SnackbarHost(snackbar, modifier.padding(16.dp).testTag("warnings.message"))
}

/**
 * Why a control is greyed or not there: the rulebook's reason when offline (`OFFLINE_ONLINE_ONLY_MESSAGE`), and
 * "Couldn't load the rules — try again" when the rulebook did not say whether it may be used.
 */
@Composable
internal fun GateReason(gate: ActionGate, tag: String) {
    when (gate) {
        ActionGate.Enabled -> Unit
        is ActionGate.Disabled -> ControlReason(gate.message, "$tag.offline")
        ActionGate.RulesUnavailable -> RulesUnavailableRow(
            tag, modifier = Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, wordsTag = "$tag.noRules",
        )
    }
}

@Composable
internal fun ControlReason(text: String, tag: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp).testTag(tag))

/**
 * iOS `WarningsFilterChipsRow` (WarningsRevampViews.swift:76–106): a horizontal scroll of `HStack(spacing: 6)` capsules,
 * "Name · count" in `.subheadline.weight(.semibold)` (15 pt) with `.monospacedDigit()`, 14 pt each side, a fixed 34 pt
 * high, white on the brand fill when chosen, primary ink on the card with a 0.5 pt separator line when not. First in the
 * content sheet's `LazyVStack`: its `.padding(.top, 20)` under `PPContentSheet`'s own `.padding(.top, 6)`, so 26
 * (WarningsDetailView.swift:482–494, PPHomeComponents.swift:78–92), inside the 16 pt gutter. All six of iOS's chips in
 * its order (owner ruling 16 Dec, match the iPhone; #215 owner questions 1 and 4). The chosen fill is
 * [WarningsChosenChipFill]: iOS's `PPColor.brand` in light mode; in dark mode iOS's #5A8BFF gives white words only
 * about 3.2:1, so the readability rule wins and it is [PPInk.BrandFill] (#2A69FF, 4.6:1), the nearest iPhone blue that
 * reaches 4.5:1 (known issue #140). The counts are iOS `filterCounts`, by each row's kind as the rulebook built it;
 * Unbooked and Annual leave show "–" when their check could not run, never a 0 it has not counted.
 */
/** The chosen filter chip's fill, under white words: iOS `PPColor.brand` in light mode, [PPInk.BrandFill] in dark mode. */
internal val WarningsChosenChipFill: Color get() = PPInk.BrandFill

@Composable
private fun FilterRow(r: WarningsUi.Ready, filter: String, onFilter: (String) -> Unit) {
    val clashes = r.active.count { it is ClashCard }
    // iOS counts unverified accounts under Qualifications (`filterCounts`).
    val qualifications = r.active.count { it is NoticeRow && it.kind in QUALIFICATION_KINDS }
    val materials = r.active.count { it is NoticeRow && it.kind == NoticeRow.MATERIALS }
    // iOS counts every unbooked row (each person and day), not the day cards (`filterCounts`).
    val unbooked = r.active.count { it is NoticeRow && it.kind == NoticeRow.UNBOOKED }
    // iOS counts every annual-leave row, clash and half-day alike (`filterCounts` `.annualLeave`).
    val onLeave = r.active.count { it is NoticeRow && it.kind == NoticeRow.LEAVE }
    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    Row(
        // 20 under the content sheet's own 6 ([PPPage] `contentSheet`), as iOS.
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp).horizontalScroll(rememberScrollState()).testTag("warnings.filters"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val unknown = stringResource(R.string.warnings_filter_count_unknown)
        listOf(
            FILTER_ALL to stringResource(R.string.warnings_filter_all, r.activeCount),
            FILTER_CLASHES to stringResource(R.string.warnings_filter_clashes, r.chipCount(FILTER_CLASHES, clashes, unknown)),
            // A check that could not run has no count: "–", never a 0 it has not counted.
            FILTER_UNBOOKED to stringResource(R.string.warnings_filter_unbooked, r.chipCount(FILTER_UNBOOKED, unbooked, unknown)),
            FILTER_ANNUAL_LEAVE to stringResource(R.string.warnings_filter_annual_leave, r.chipCount(FILTER_ANNUAL_LEAVE, onLeave, unknown)),
            FILTER_MATERIALS to stringResource(R.string.warnings_filter_materials, r.chipCount(FILTER_MATERIALS, materials, unknown)),
            FILTER_QUALIFICATIONS to stringResource(R.string.warnings_filter_qualifications, r.chipCount(FILTER_QUALIFICATIONS, qualifications, unknown)),
        ).forEach { (key, words) ->
            val on = filter == key
            Text(
                words, style = style, color = if (on) Color.White else PPInk.Ink, maxLines = 1, softWrap = false,
                modifier = Modifier.height(34.dp).testTag("warnings.filter.$key")
                    .background(if (on) WarningsChosenChipFill else PPInk.Card, CircleShape)
                    .then(if (on) Modifier else Modifier.border(0.5.dp, PPSystem.Separator, CircleShape))
                    .clickable(role = Role.Tab) { onFilter(key) }
                    .semantics { selected = on }
                    .padding(horizontal = 14.dp).wrapContentHeight(unbounded = true),
            )
        }
    }
}

/**
 * iOS `warningsSortControl` (WarningsDetailView.swift:524–535): `HStack(spacing: 6)` of "Sort" (`.subheadline`
 * semibold, secondary), the two `sortDirectionButton`s and `Spacer(minLength: 0)`, sharing the width as `HStack` does
 * ([IosHStack]). Each button (:537–558): `.subheadline` semibold, 14 either side, a fixed 32 high capsule (`frame(height:
 * 32)`), the chosen one navy with white words, the other the card colour with a 0.5 separator edge and primary words.
 * No line limit, but the fixed height keeps it to one line, then "…"; at large text the words spill over the 32, as
 * iOS's frame (nothing is clipped).
 */
@Composable
private fun SortRow(direction: String, onSort: (String) -> Unit) {
    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    val ellipsis = with(LocalDensity.current) { measurer.measure("…", style).size.width.toDp() }
    IosHStack(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 9.dp).testTag("warnings.sort"), spacing = 6.dp) {
        Text(stringResource(R.string.warnings_sort_label), style = style, color = PPInk.Ink2)
        listOf("oldest" to R.string.warnings_sort_oldest, "newest" to R.string.warnings_sort_newest).forEach { (key, words) ->
            val on = direction == key
            Text(
                stringResource(words), style = style, color = if (on) Color.White else PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.iosShrinksTo(14.dp + ellipsis + 14.dp).height(32.dp).testTag("warnings.sort.$key")
                    .background(if (on) PPColor.Navy else PPInk.Card, CircleShape)
                    .then(if (on) Modifier else Modifier.border(0.5.dp, PPSystem.Separator, CircleShape))
                    .clickable(role = Role.Tab) { onSort(key) }
                    .semantics { selected = on }
                    .padding(horizontal = 14.dp).wrapContentHeight(unbounded = true),
            )
        }
        Spacer(Modifier.iosSpacer())
    }
}

@Composable
private fun ApprovedRow(card: ClashCard, r: WarningsUi.Ready, onUnapprove: () -> Unit) {
    StripeCard(PPInk.Slate, tag = "warnings.approved.${card.cardId}", radius = 16.dp) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Slate)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.warnings_approved_row, card.personName, ScheduleFormat.fullDay(card.dayKey)), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.weight(1f))
                if (r.approveGate !is ActionGate.RulesUnavailable) {
                    if (r.unapproving == card.cardId) {
                        CircularProgressIndicator(Modifier.size(20.dp).testTag("warnings.approved.${card.cardId}.busy"), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            onClick = onUnapprove,
                            enabled = r.approveGate == ActionGate.Enabled && r.unapproving == null,
                            modifier = Modifier.testTag("warnings.approved.${card.cardId}.unapprove"),
                        ) {
                            Text(stringResource(R.string.warnings_unapprove), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/** The rulebook's `severity` values (RULEBOOK §5 "Priorities"). */

private const val FILTER_ALL = "all"
private const val FILTER_CLASHES = "clashes"
private const val FILTER_QUALIFICATIONS = "qualifications"
private const val FILTER_MATERIALS = "materials"
private const val FILTER_UNBOOKED = "unbooked"
private const val FILTER_ANNUAL_LEAVE = "annualLeave"

/** A check that could not run, in whole or for one job, or is still loading. */
private fun WarningsUi.Ready.notRun(check: String) = check in skipped || check in waiting

/**
 * Each chip's checks: when one of them could not run or is still loading, the chip with nothing listed has no count and no
 * "No active warnings" (review of #382: every chip but All).
 */
private val SKIPPED_BY_FILTER = mapOf(
    FILTER_CLASHES to listOf(WarningsData.CHECK_OPERATIVE_CLASHES, WarningsData.CHECK_MANAGER_CLASHES),
    FILTER_UNBOOKED to listOf(WarningsData.CHECK_UNBOOKED),
    FILTER_ANNUAL_LEAVE to listOf(WarningsData.CHECK_ANNUAL_LEAVE),
    FILTER_MATERIALS to listOf(WarningsData.CHECK_MATERIALS),
    FILTER_QUALIFICATIONS to listOf(WarningsData.CHECK_QUALIFICATIONS, WarningsData.CHECK_UNVERIFIED),
)

/**
 * How many rows the chip lists, as Home counts them (known issue #465). Never "0" while one of its checks has not run, nor
 * from this phone's copy alone or with a list that could not be read: "–" ([unknown]) then.
 */
private fun WarningsUi.Ready.chipCount(filter: String, count: Int, unknown: String): String =
    if (count == 0 && (offline || SKIPPED_BY_FILTER[filter].orEmpty().any { notRun(it) })) unknown else count.toString()

/** The rows under iOS's Qualifications chip: qualification expiries and unverified accounts. */
private val QUALIFICATION_KINDS = setOf(NoticeRow.QUALIFICATION, NoticeRow.UNVERIFIED)
