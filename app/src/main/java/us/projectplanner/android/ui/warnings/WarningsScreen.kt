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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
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
import us.projectplanner.android.data.ClashOverlap
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.Avatar
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.StripeCard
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
        // `permissionLevelOf` "admin"), opening Organisation settings' Warnings page; Back returns here.
        onSettings = if (session.permissionLevel == ADMIN_LEVEL) {
            { nav.open(Routes.ORGANISATION_SETTINGS_PAGE, "section" to OrgSection.Warnings.id) }
        } else null,
        // iOS `BookingClashWarningCard` footer "Open daily overview": Daily Overview on the clash's day.
        onOpenDay = { dayKey -> nav.open(Routes.DAILY_OVERVIEW, "dayKey" to dayKey) },
    )
}

/** What the page's buttons ask for, each with the key of its card ([WarningsViewModel] does it). */
interface WarningsCommands {
    fun sort(next: String)
    fun approve(key: String)
    fun unapprove(key: String)
    fun dismiss(key: String)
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
    onOpenDay: (String) -> Unit,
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
            onOpenDay = onOpenDay,
            onDismiss = commands::dismiss,
        ),
        message = message,
        onMessageShown = commands::messageShown,
    )
    question?.let { DismissQuestionSheet(it, onConfirm = commands::confirmDismiss, onKeep = commands::keepWarning) }
}

/**
 * The page's buttons: Approve and Un-approve, by the clash's key, and Dismiss, by the card's. No trash on a clash row yet (the booking
 * delete it needs is ready; known issue #67).
 */
internal data class WarningsContentActions(
    val onApprove: (String) -> Unit = {},
    val onUnapprove: (String) -> Unit = {},
    /** A card's "Open daily overview", with its organisation day (`YYYY-MM-DD`). */
    val onOpenDay: (String) -> Unit = {},
    /** A card's Dismiss, with [NoticeCard.key] or [ClashCard.cardId]. */
    val onDismiss: (String) -> Unit = {},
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
) {
    val state: PageState<WarningsUi.Ready> = when (ui) {
        is WarningsUi.Ready -> PageState.Ready(ui, ui.offline)
        is WarningsUi.RulesUnavailable -> PageState.RulesUnavailable
        else -> PageState.Loading
    }
    val ready = ui as? WarningsUi.Ready
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    Box(Modifier.fillMaxSize()) {
        PPPage(
            title = stringResource(R.string.warnings_title),
            tag = "warnings",
            onBack = onClose,
            subtitle = organisationName?.takeIf { it.isNotBlank() },
            actions = { if (onSettings != null) SettingsGear(onSettings) },
            // iOS `ppContentSheet()`: the page below the navy is a sheet with rounded top corners (owner ruling 16 Dec;
            // #215 owner question 2; PPHomeComponents.swift:78–92).
            contentSheet = true,
            header = {
                // iOS draws the hero only while there are active warnings (`warningsScroll`); `emptyState` has none.
                if (ready != null && ready.active.isNotEmpty()) WarningsHero(ready)
            },
        ) {
            if (ui == WarningsUi.Loading) {
                item { WarningsLoading() }
            } else stateItems(state, "warnings") { r ->
                // Checks whose rule had no answer are left out (as iOS), never guessed: the page says so.
                if (r.skipped.isNotEmpty()) item { WarningsSkippedNote(r.skipped) }
                if (r.waiting.isNotEmpty()) item { WarningsWaitingNote(r.waiting) }
                if (r.active.isEmpty()) {
                    // iOS `emptyState`: no hero, chips or sort; the tick, "No active warnings" and the priorities line,
                    // then the approved clashes.
                    // With checks that could not run, "No active warnings" would be a guess: only the note above.
                    if (r.skipped.isEmpty() && r.waiting.isEmpty()) item { WarningsEmpty(r.words) }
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
                if (rows.isEmpty() && SKIPPED_BY_FILTER[filter]?.any { r.notRun(it) } != true) {
                    // A check that could not run is named in the note above; "No active warnings" under it would be a guess.
                    item { EmptyCard(stringResource(R.string.warnings_empty), "warnings.empty") }
                }
                // A day's unbooked people share one card (`unbookedWarningDays`), drawn where the first of them sorts.
                val drawn = HashSet<String>()
                for (row in rows) {
                    when (row) {
                        is ClashCard -> item(key = "a-${row.cardId}") {
                            ClashCardView(row, r, onApprove = { actions.onApprove(row.cardId) }, onOpenDay = { actions.onOpenDay(row.dayKey) }, onDismiss = { actions.onDismiss(row.cardId) })
                        }
                        is NoticeRow -> {
                            val card = r.cards.byRow[row.key]
                            if (card == null) {
                                item(key = "n-${row.key}") { NoticeRowView(row) }
                            } else if (drawn.add(card.key)) {
                                item(key = "c-${card.key}") {
                                    NoticeCardView(card, r, onOpenDay = { actions.onOpenDay(card.dayKey) }, onDismiss = { actions.onDismiss(card.key) })
                                }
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

/** "Some checks could not run: material cut-off. Their warnings are not listed." Over the list, never a guess. */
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
            IconTile(Icons.Rounded.Warning, PPFamily.Alert, size = 44.dp)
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
 * iOS `WarningPriorityBadge` (WarningsRevampViews.swift:109–138): the row's priority in capitals beside the card's
 * title, from the row's own `severity` (RULEBOOK §5 "Priorities"). iOS draws it white on the card's coloured header;
 * here the card keeps its coloured edge and the badge is that colour's readable ink on the card, with a hairline of
 * the same colour. A row with no `severity` has no badge.
 */
@Composable
private fun PriorityBadge(severity: String?, tag: String) {
    val (words, ink) = when (severity) {
        SEVERITY_HIGH -> stringResource(R.string.warnings_badge_high) to PPInk.RedText
        SEVERITY_MEDIUM -> stringResource(R.string.warnings_badge_medium) to PPInk.AmberText
        SEVERITY_LOW -> stringResource(R.string.warnings_badge_low) to PPInk.Ink2
        else -> return
    }
    Row(
        // iOS `.frame(height: 24)` around `.caption2`. At larger text the words outgrow 24, so 4 above and below keep
        // them off the capsule's hairline (24 still at normal text: 14 + 8).
        Modifier.heightIn(min = 24.dp).border(0.5.dp, ink.copy(alpha = 0.5f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = ink, modifier = Modifier.size(12.dp))
        Text(words, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, color = ink)
    }
}

/**
 * A warning card's icon, words and priority badge, on one line. With the phone's text well above standard the [words] go
 * under the icon and the badge, at the card's full width: beside the badge a small phone left them about 90 dp, so
 * "Booked" split mid-word (CI 23 Dec, LargeTextSmallScreen). Layout only.
 */
@Composable
private fun WarningCardTop(icon: ImageVector, severity: String?, badgeTag: String, modifier: Modifier, words: @Composable ColumnScope.() -> Unit) {
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(modifier) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconTile(icon, PPFamily.Alert)
                PriorityBadge(severity, badgeTag)
            }
            Spacer(Modifier.height(8.dp))
            Column(content = words)
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, PPFamily.Alert)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), content = words)
            Spacer(Modifier.width(8.dp))
            PriorityBadge(severity, badgeTag)
        }
    }
}

/** The card's coloured edge by priority, as iOS's header colours: red (high), orange (medium), graphite (low). */
private fun severityStripe(severity: String?): Color = when (severity) {
    SEVERITY_HIGH -> PPInk.Red
    SEVERITY_MEDIUM -> PPInk.Amber
    else -> PPInk.Slate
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
        IconTile(Icons.Rounded.Check, PPFamily.Sites, size = 64.dp)
        // `WARNINGS_EMPTY_TITLE` and `WARNINGS_EMPTY_PRIORITY_TEXT` (1.137.0, P380): the iPhone's words, from the rulebook.
        Text(words?.emptyTitle ?: stringResource(R.string.warnings_empty), fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center, modifier = Modifier.testTag("warnings.empty.title"))
        words?.emptyText?.let { text ->
            Text(text, fontSize = 15.sp, lineHeight = 20.sp, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.testTag("warnings.empty.detail"))
        }
    }
}

/**
 * iOS `emptyState` while the scan has not answered: a large spinner, "Loading warnings…" (`.title3` rounded bold) and
 * "Warnings appear once bookings, people, annual leave and settings have loaded." (`.subheadline`, muted), centred.
 * iOS says "Scanning for warnings…" only during its manual refresh, which Android does not have (known issue #281).
 */
@Composable
private fun WarningsLoading() {
    Column(
        Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 32.dp).padding(horizontal = 24.dp).testTag("warnings.scanning"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(Modifier.padding(top = 32.dp).size(36.dp).testTag("warnings.loading"))
        Text(stringResource(R.string.warnings_loading), fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
        Text(stringResource(R.string.warnings_loading_detail), fontSize = 15.sp, lineHeight = 20.sp, color = PPInk.Ink2, textAlign = TextAlign.Center)
    }
}

/** iOS `warnings.settings`: the gear on the navy bar, "Warning settings" to TalkBack. */
@Composable
private fun SettingsGear(onClick: () -> Unit) {
    val label = stringResource(R.string.warnings_settings)
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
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
    WarningsMessageKind.RULES_UNAVAILABLE -> stringResource(R.string.engine_failed)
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
private fun GateReason(gate: ActionGate, tag: String) {
    when (gate) {
        ActionGate.Enabled -> Unit
        is ActionGate.Disabled -> ControlReason(gate.message, "$tag.offline")
        ActionGate.RulesUnavailable -> ControlReason(stringResource(R.string.engine_failed), "$tag.noRules")
    }
}

@Composable
private fun ControlReason(text: String, tag: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp).testTag(tag))

/**
 * iOS `BookingClashWarningCard`, every word the rulebook's (`operativeClashCards` / `managerClashCards`, 1.159.0 P544):
 * the title and priority, who is booked in how many places on which day, the approve note, the person with the day, how
 * long the bookings overlap, each booking with its time and its own share of the clash, then Approve, and "Open daily
 * overview" beside Dismiss. Not here: the timeline and iOS's coloured header (known issue #395) and the trash on a
 * booking (known issue #67).
 */
@Composable
private fun ClashCardView(card: ClashCard, r: WarningsUi.Ready, onApprove: () -> Unit, onOpenDay: () -> Unit, onDismiss: () -> Unit) {
    val tag = "warnings.clash.${card.cardId}"
    StripeCard(severityStripe(card.severity), tag = tag) {
        Column(Modifier.padding(14.dp)) {
            WarningCardTop(Icons.Rounded.Warning, card.severity, "$tag.priority", Modifier.testTag("$tag.top")) {
                Text(card.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.title"))
            }
            Text(cardWords(card.sentence), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.padding(top = 10.dp).testTag("$tag.sentence"))
            card.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp).testTag("$tag.note")) }
            CardPersonRow(card.personName, badge = null, tag = "$tag.person", day = card.dayText)
            card.overlap?.let { ClashOverlapLine(it, "$tag.overlap") }
            card.bookings.forEachIndexed { i, booking ->
                if (i > 0) RowDivider(start = 0.dp)
                ClashBookingRow(booking, "$tag.booking.${booking.id}")
            }
            if (r.approveGate !is ActionGate.RulesUnavailable) {
                val busy = card.cardId in r.approving
                TextButton(
                    onClick = onApprove,
                    enabled = r.approveGate == ActionGate.Enabled && !busy,
                    modifier = Modifier.padding(top = 4.dp).testTag("$tag.approve"),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp).testTag("$tag.approve.busy"), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.warnings_approve), fontWeight = FontWeight.SemiBold)
                }
            }
            GateReason(r.approveGate, "$tag.approve")
            // Not for a clash with no day (iOS `occurrenceDate` nil opens nothing).
            CardFooter(
                r, tag, opensDay = card.dayKey.isNotEmpty(), dismissible = card.dismiss != null, busy = false,
                onOpenDay = onOpenDay, onDismiss = onDismiss, reasonGiven = r.approveGate,
            )
        }
    }
}

/** iOS `summaryRow`: "3h overlap · 13:00–16:00 · up to 3 at once", the first part bold, on red. */
@Composable
private fun ClashOverlapLine(overlap: ClashOverlap, tag: String) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = PPInk.RedText)) { append(overlap.text) }
            listOfNotNull(overlap.window, overlap.peak).forEach { append(" · $it") }
        },
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = PPInk.Ink,
        modifier = Modifier.fillMaxWidth().background(PPInk.RedTint, RoundedCornerShape(9.dp)).padding(horizontal = 11.dp, vertical = 8.dp).testTag(tag),
    )
}

/** iOS `bookingRow`: the job's number and site name, else the place; its time and how much of it clashes. */
@Composable
private fun ClashBookingRow(booking: ClashBooking, tag: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}.testTag(tag)) {
        Text(
            buildAnnotatedString {
                booking.jobNumber?.takeIf { it.isNotBlank() }?.let { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$it ") } }
                append(booking.title)
            },
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.place"),
        )
        Text(
            buildAnnotatedString {
                append("${booking.time} · ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = PPInk.RedText)) { append(booking.clashing) }
            },
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = PPInk.Ink2, modifier = Modifier.testTag("$tag.time"),
        )
    }
}

/** The icon of a card other than a clash's, by [NoticeRow.kind]. */
private fun noticeIcon(kind: String): ImageVector = when (kind) {
    NoticeRow.MATERIALS -> Icons.Rounded.Inventory2
    NoticeRow.UNVERIFIED -> Icons.Rounded.Person
    NoticeRow.UNBOOKED -> Icons.Rounded.EventBusy
    NoticeRow.LEAVE -> Icons.Rounded.BeachAccess
    else -> Icons.Rounded.Badge
}

/**
 * The rulebook's card for a row other than a clash ([NoticeCard], `warningCard` / `unbookedWarningDays`), laid out as
 * the iPhone's `unbookedCard`, `annualLeaveCard`, `materialsCard`, `qualificationCard` and `legacyCard`: the title and
 * priority, the sentence, a day's unbooked people with their missing hours, the lines and the quiet note, then
 * "Open daily overview" (unbooked and leave) and Dismiss. The leave card's person is in its sentence, as on the iPhone.
 * Not here: "Book labour for this day" / "Book the PM", "Annual leave" and "Open operative" (known issue #571).
 */
@Composable
private fun NoticeCardView(card: NoticeCard, r: WarningsUi.Ready, onOpenDay: () -> Unit, onDismiss: () -> Unit) {
    val tag = "warnings.card.${card.key}"
    StripeCard(severityStripe(card.severity), tag = tag) {
        Column(Modifier.padding(14.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) {}.testTag("$tag.words")) {
                WarningCardTop(noticeIcon(card.kind), card.severity, "$tag.priority", Modifier) {
                    Text(card.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.title"))
                }
                Text(cardWords(card.sentence), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.padding(top = 10.dp).testTag("$tag.sentence"))
                card.lines.forEachIndexed { i, line ->
                    Text(cardWords(line), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.padding(top = 6.dp).testTag("$tag.line.$i"))
                }
                card.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 6.dp).testTag("$tag.note")) }
            }
            if (card.kind == NoticeRow.UNBOOKED) {
                card.people.forEachIndexed { i, person ->
                    if (i > 0) RowDivider(start = 0.dp)
                    CardPersonRow(person.name, person.badge, "$tag.person.$i")
                }
            }
            CardFooter(
                r, tag, opensDay = card.kind in OPENS_DAY && card.dayKey.isNotEmpty(), dismissible = card.dismiss != null,
                busy = card.key in r.dismissing, onOpenDay = onOpenDay, onDismiss = onDismiss,
            )
        }
    }
}

/** The rulebook's words with their bold runs. */
private fun cardWords(runs: List<CardWords>) = buildAnnotatedString {
    runs.forEach { run -> if (run.strong) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(run.text) } else append(run.text) }
}

/**
 * iOS `unbookedCard`'s person: initials, name and the missing hours on red ([badge]); a clash's person has the [day]
 * there instead (iOS `BookingClashWarningCard.personRow`). With the phone's text well above standard the name goes under
 * the other two, at the card's full width, so a surname is never split mid-word. Layout only.
 */
@Composable
private fun CardPersonRow(name: String, badge: String?, tag: String, day: String? = null) {
    val nameText: @Composable (Modifier) -> Unit = { modifier ->
        Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = modifier.testTag("$tag.name"))
    }
    val badgeText: @Composable () -> Unit = {
        badge?.let {
            Text(
                it, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold, color = PPInk.RedText, maxLines = 1,
                modifier = Modifier.background(PPInk.RedTint, RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 3.dp).testTag("$tag.badge"),
            )
        }
        day?.let { Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = PPInk.Ink2, modifier = Modifier.testTag("$tag.day")) }
    }
    val row = Modifier.fillMaxWidth().padding(vertical = 9.dp).semantics(mergeDescendants = true) {}.testTag(tag)
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(row, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Avatar(name, size = 34.dp, shrink = true)
                badgeText()
            }
            nameText(Modifier)
        }
    } else {
        Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Avatar(name, size = 34.dp, shrink = true)
            nameText(Modifier.weight(1f))
            badgeText()
        }
    }
}

/**
 * iOS's card footer: "Open daily overview" ([opensDay]: clash, unbooked and leave cards) beside Dismiss, a hairline
 * between them; one under the other when the phone's text is well above standard. Dismiss only where the rulebook gives
 * one ([dismissible]) and its action is known; greyed with the rulebook's words offline, and "Couldn't load the rules —
 * try again" in its place when the rulebook had no answer for it. The reason is not said again when it is the
 * one just above ([reasonGiven], a clash's Approve). [busy]: "Dismissing…" (a qualification, which asks no question).
 */
@Composable
private fun CardFooter(
    r: WarningsUi.Ready,
    tag: String,
    opensDay: Boolean,
    dismissible: Boolean,
    busy: Boolean,
    onOpenDay: () -> Unit,
    onDismiss: () -> Unit,
    reasonGiven: ActionGate? = null,
) {
    // Without the question's words there is nothing to ask with, as with no answer for the action itself.
    val gate = if (r.cards.copy == null) ActionGate.RulesUnavailable else r.dismissGate
    val copy = r.cards.copy?.takeIf { dismissible && gate !is ActionGate.RulesUnavailable }
    if (!opensDay && !dismissible) return
    val open: @Composable (Modifier) -> Unit = { modifier ->
        TextButton(onClick = onOpenDay, modifier = modifier.heightIn(min = 46.dp).testTag("$tag.openDailyOverview")) {
            Text(stringResource(R.string.warnings_open_daily_overview), fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        }
    }
    val dismiss: @Composable (Modifier) -> Unit = { modifier ->
        copy?.let {
            TextButton(
                onClick = onDismiss, enabled = r.dismissGate == ActionGate.Enabled && !busy,
                modifier = modifier.heightIn(min = 46.dp).testTag("$tag.dismiss"),
            ) {
                Text(
                    if (busy) it.confirming else it.button, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                    color = if (r.dismissGate == ActionGate.Enabled && !busy) PPInk.Ink2 else Color.Unspecified,
                )
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    RowDivider(start = 0.dp)
    if (!opensDay && copy == null) Unit
    else if (LocalDensity.current.fontScale > 1.3f) {
        if (opensDay) open(Modifier.fillMaxWidth())
        if (opensDay && copy != null) RowDivider(start = 0.dp)
        dismiss(Modifier.fillMaxWidth())
    } else {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            if (opensDay) open(Modifier.weight(1f))
            if (opensDay && copy != null) Box(Modifier.padding(vertical = 8.dp).width(1.dp).fillMaxHeight().background(PPInk.Line))
            if (copy != null) dismiss(Modifier.weight(1f))
        }
    }
    if (dismissible && gate != reasonGiven) GateReason(gate, "$tag.dismiss")
}

/** The cards other than a clash's with "Open daily overview", as on the iPhone. */
private val OPENS_DAY = setOf(NoticeRow.UNBOOKED, NoticeRow.LEAVE)

/**
 * A row whose card the rulebook did not answer for: the row's own title (an unbooked row has none) and message, a
 * material row's job (`projectLabel`), the day when it has one, and "Couldn't load the rules — try again" where Dismiss
 * would be. TalkBack reads the card as one item.
 */
@Composable
private fun NoticeRowView(row: NoticeRow) {
    StripeCard(severityStripe(row.severity), tag = "warnings.notice.${row.key}") {
        WarningCardTop(noticeIcon(row.kind), row.severity, "warnings.notice.${row.key}.priority", Modifier.semantics(mergeDescendants = true) {}.padding(14.dp)) {
            val titled = row.title.isNotBlank()
            if (titled) {
                Text(row.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
            }
            Text(
                row.message,
                style = if (titled) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                fontWeight = if (titled) null else FontWeight.SemiBold,
                color = if (titled) PPInk.Ink2 else PPInk.Ink,
                modifier = Modifier.padding(top = if (titled) 2.dp else 0.dp).testTag("warnings.notice.${row.key}.message"),
            )
            row.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                Text(detail, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.padding(top = 2.dp).testTag("warnings.notice.${row.key}.detail"))
            }
            if (row.dayKey.isNotEmpty()) {
                Text(ScheduleFormat.fullDay(row.dayKey), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("warnings.notice.${row.key}.day"))
            }
            if (row.rule != null) ControlReason(stringResource(R.string.engine_failed), "warnings.notice.${row.key}.noRules")
        }
    }
}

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
    StripeCard(PPInk.Slate, tag = "warnings.approved.${card.cardId}") {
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
            GateReason(r.approveGate, "warnings.approved.${card.cardId}")
        }
    }
}

/** The rulebook's `severity` values (RULEBOOK §5 "Priorities"). */
private const val SEVERITY_HIGH = "high"
private const val SEVERITY_MEDIUM = "medium"
private const val SEVERITY_LOW = "low"

private const val FILTER_ALL = "all"
private const val FILTER_CLASHES = "clashes"
private const val FILTER_QUALIFICATIONS = "qualifications"
private const val FILTER_MATERIALS = "materials"
private const val FILTER_UNBOOKED = "unbooked"
private const val FILTER_ANNUAL_LEAVE = "annualLeave"

/** A check that could not run or is still loading: its chip has no count yet. */
private fun WarningsUi.Ready.notRun(check: String) = check in skipped || check in waiting

/**
 * Each chip's checks: when one of them could not run or is still loading, the chip has no count and no "No active
 * warnings" (review of #382: every chip but All).
 */
private val SKIPPED_BY_FILTER = mapOf(
    FILTER_CLASHES to listOf(WarningsData.CHECK_OPERATIVE_CLASHES, WarningsData.CHECK_MANAGER_CLASHES),
    FILTER_UNBOOKED to listOf(WarningsData.CHECK_UNBOOKED),
    FILTER_ANNUAL_LEAVE to listOf(WarningsData.CHECK_ANNUAL_LEAVE),
    FILTER_MATERIALS to listOf(WarningsData.CHECK_MATERIALS),
    FILTER_QUALIFICATIONS to listOf(WarningsData.CHECK_QUALIFICATIONS, WarningsData.CHECK_UNVERIFIED),
)

/** The chip's count, or "–" ([unknown]) while one of its checks has not run. */
private fun WarningsUi.Ready.chipCount(filter: String, count: Int, unknown: String): String =
    if (SKIPPED_BY_FILTER[filter].orEmpty().any { notRun(it) }) unknown else count.toString()

/** The rows under iOS's Qualifications chip: qualification expiries and unverified accounts. */
private val QUALIFICATION_KINDS = setOf(NoticeRow.QUALIFICATION, NoticeRow.UNVERIFIED)
