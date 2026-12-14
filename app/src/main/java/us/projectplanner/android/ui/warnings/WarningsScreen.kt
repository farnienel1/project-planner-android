package us.projectplanner.android.ui.warnings

import java.util.UUID
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Badge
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
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.offline.ActionGate
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.HeaderChip
import us.projectplanner.android.ui.components.HeroTile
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
    val ui = if (shown == visit) latest else WarningsUi.Loading
    // Not an admin or manager: the page closes (the menu does not offer it to them either).
    LaunchedEffect(ui) { if (ui == WarningsUi.Locked) onClose() }
    WarningsContent(
        ui,
        onClose = onClose,
        onSort = viewModel::sort,
        actions = WarningsContentActions(
            onApprove = viewModel::approve,
            onUnapprove = viewModel::unapprove,
        ),
        message = message,
        onMessageShown = viewModel::messageShown,
    )
}

/**
 * The page's buttons: Approve and Un-approve, by the clash's key. No trash on a clash row yet (iOS's booking delete
 * sends the overtime reopen notice: owner Q14, P72, known issue #55).
 */
internal data class WarningsContentActions(
    val onApprove: (String) -> Unit = {},
    val onUnapprove: (String) -> Unit = {},
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WarningsContent(
    ui: WarningsUi,
    onClose: () -> Unit,
    onSort: (String) -> Unit,
    actions: WarningsContentActions = WarningsContentActions(),
    message: WarningsMessage? = null,
    onMessageShown: (Long) -> Unit = {},
) {
    val state: PageState<WarningsUi.Ready> = when (ui) {
        is WarningsUi.Ready -> PageState.Ready(ui, ui.offline)
        WarningsUi.RulesUnavailable -> PageState.RulesUnavailable
        else -> PageState.Loading
    }
    val ready = ui as? WarningsUi.Ready
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    Box(Modifier.fillMaxSize()) {
        PPPage(
            title = stringResource(R.string.warnings_title),
            tag = "warnings",
            onBack = onClose,
            header = {
                if (ready != null) {
                    val clashes = ready.active.count { it is ClashCard }
                    // iOS counts unverified accounts under Qualifications (`filterCounts`).
                    val qualifications = ready.active.count { it is NoticeRow && it.kind in QUALIFICATION_KINDS }
                    val materials = ready.active.count { it is NoticeRow && it.kind == NoticeRow.MATERIALS }
                    Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HeroTile(
                            ready.active.size.toString(),
                            stringResource(R.string.warnings_active_issues),
                            if (ready.active.isEmpty()) PPInk.Green else PPInk.Red,
                            Modifier.weight(1f), tag = "warnings.hero",
                        )
                    }
                    // iOS's filters for the kinds built so far, in iOS's order (unbooked and annual leave wait: known issue #108).
                    Row(Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HeaderChip(stringResource(R.string.warnings_filter_all, ready.active.size), selected = filter == FILTER_ALL, tag = "warnings.filter.all") { filter = FILTER_ALL }
                        HeaderChip(stringResource(R.string.warnings_filter_clashes, clashes), selected = filter == FILTER_CLASHES, tag = "warnings.filter.clashes") { filter = FILTER_CLASHES }
                        HeaderChip(stringResource(R.string.warnings_filter_materials, materials), selected = filter == FILTER_MATERIALS, tag = "warnings.filter.materials") { filter = FILTER_MATERIALS }
                        HeaderChip(stringResource(R.string.warnings_filter_qualifications, qualifications), selected = filter == FILTER_QUALIFICATIONS, tag = "warnings.filter.qualifications") { filter = FILTER_QUALIFICATIONS }
                    }
                    // iOS `warningsSortControl` (WarningsDetailView.swift:524–534): "Sort", Oldest, Newest in one row.
                    // Launch checklist 6.7: at the largest text on a small phone a chip that doesn't fit wraps to the next
                    // line whole, instead of being squeezed until "Newest" splits.
                    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.warnings_sort_label), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                        HeaderChip(stringResource(R.string.warnings_sort_oldest), selected = ready.direction == "oldest", tag = "warnings.sort.oldest") { onSort("oldest") }
                        HeaderChip(stringResource(R.string.warnings_sort_newest), selected = ready.direction == "newest", tag = "warnings.sort.newest") { onSort("newest") }
                    }
                }
            },
        ) {
            if (ui == WarningsUi.Loading) {
                item {
                    Text(stringResource(R.string.warnings_loading), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(20.dp).testTag("warnings.scanning"))
                }
            }
            stateItems(state, "warnings") { r ->
                r.fallbackNotice?.let { text ->
                    item { Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("warnings.fallback")) }
                }
                val rows = r.active.filter { row ->
                    when (filter) {
                        FILTER_CLASHES -> row is ClashCard
                        FILTER_MATERIALS -> row is NoticeRow && row.kind == NoticeRow.MATERIALS
                        FILTER_QUALIFICATIONS -> row is NoticeRow && row.kind in QUALIFICATION_KINDS
                        else -> true
                    }
                }
                if (rows.isEmpty()) {
                    item { EmptyCard(stringResource(R.string.warnings_empty), "warnings.empty") }
                }
                for (row in rows) {
                    when (row) {
                        is ClashCard -> item(key = "a-${row.key}") {
                            ClashCardView(row, r, onApprove = { actions.onApprove(row.key) })
                        }
                        is NoticeRow -> item(key = "n-${row.key}") { NoticeRowView(row) }
                    }
                }
                if (r.approved.isNotEmpty() && (filter == FILTER_ALL || filter == FILTER_CLASHES)) {
                    item { SectionTitle(stringResource(R.string.warnings_approved_section)) }
                    item {
                        Text(stringResource(R.string.warnings_approved_caption), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp))
                    }
                    for (card in r.approved) item(key = "ok-${card.key}") { ApprovedRow(card, r, onUnapprove = { actions.onUnapprove(card.key) }) }
                }
            }
        }
        WarningsMessageHost(message, onMessageShown, Modifier.align(Alignment.BottomCenter))
    }
}

/** An approve or un-approve message: a snackbar with iOS's words. */
@Composable
private fun WarningsMessageHost(message: WarningsMessage?, onShown: (Long) -> Unit, modifier: Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val text = message?.let { m ->
        when (m.kind) {
            WarningsMessageKind.APPROVE_REFUSED -> stringResource(R.string.warnings_approve_refused)
            WarningsMessageKind.APPROVE_FAILED -> stringResource(R.string.warnings_approve_failed)
            WarningsMessageKind.UNAPPROVE_REFUSED -> stringResource(R.string.warnings_unapprove_refused)
            WarningsMessageKind.UNAPPROVE_FAILED -> stringResource(R.string.warnings_unapprove_failed)
            WarningsMessageKind.PENDING_SYNC -> stringResource(R.string.warnings_pending_sync)
            WarningsMessageKind.ONLINE_ONLY -> m.text ?: stringResource(R.string.engine_failed)
            WarningsMessageKind.RULES_UNAVAILABLE -> stringResource(R.string.engine_failed)
        }
    }
    LaunchedEffect(message) {
        if (message != null && text != null) {
            snackbar.showSnackbar(text)
            onShown(message.id)
        }
    }
    SnackbarHost(snackbar, modifier.padding(16.dp).testTag("warnings.message"))
}

/** The rulebook's greyed-out reason under a control, when offline (`OFFLINE_ONLINE_ONLY_MESSAGE`). */
@Composable
private fun GateReason(gate: ActionGate, tag: String) {
    if (gate is ActionGate.Disabled) {
        Text(gate.message, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp).testTag(tag))
    }
}

/** iOS clash card: title, lede, one line per booking, then Approve. */
@Composable
private fun ClashCardView(card: ClashCard, r: WarningsUi.Ready, onApprove: () -> Unit) {
    StripeCard(PPInk.Red, tag = "warnings.clash.${card.key}") {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Rounded.Warning, Color.White, PPFamily.Alert.bottom)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.warnings_clash_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                    Text(ScheduleFormat.fullDay(card.dayKey), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                }
            }
            Text(
                stringResource(R.string.warnings_clash_lede, card.personName, card.bookings.size, ScheduleFormat.fullDay(card.dayKey)),
                style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(top = 10.dp).testTag("warnings.clash.${card.key}.lede"),
            )
            card.bookings.forEachIndexed { i, b ->
                if (i > 0) RowDivider(start = 0.dp)
                Row(Modifier.padding(vertical = 8.dp).testTag("warnings.clash.${card.key}.booking.${b.id}"), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(b.place, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                        val (start, end) = b.start to b.end
                        Text(if (start != null && end != null) stringResource(R.string.warnings_booking_row, start, end, b.hoursLabel) else b.hoursLabel, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                    }
                }
            }
            if (r.approveGate !is ActionGate.RulesUnavailable) {
                val busy = card.key in r.approving
                TextButton(
                    onClick = onApprove,
                    enabled = r.approveGate == ActionGate.Enabled && !busy,
                    modifier = Modifier.padding(top = 4.dp).testTag("warnings.clash.${card.key}.approve"),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp).testTag("warnings.clash.${card.key}.approve.busy"), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.warnings_approve), fontWeight = FontWeight.SemiBold)
                }
                GateReason(r.approveGate, "warnings.clash.${card.key}.approve.offline")
            }
        }
    }
}

/**
 * A qualification, unverified-account or material cut-off row: the rulebook's own title and message, a material row's
 * job (`projectLabel`), and the day when the row has one (an unverified account has none). No Dismiss yet (known issue
 * #23); iOS's other card words are Swift (P64). TalkBack reads the card as one item.
 */
@Composable
private fun NoticeRowView(row: NoticeRow) {
    val icon = when (row.kind) {
        NoticeRow.MATERIALS -> Icons.Rounded.Inventory2
        NoticeRow.UNVERIFIED -> Icons.Rounded.Person
        else -> Icons.Rounded.Badge
    }
    StripeCard(PPInk.Amber, tag = "warnings.notice.${row.key}") {
        Row(Modifier.semantics(mergeDescendants = true) {}.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, Color.White, PPFamily.Alert.bottom)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                Text(row.message, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(top = 2.dp).testTag("warnings.notice.${row.key}.message"))
                row.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                    Text(detail, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.padding(top = 2.dp).testTag("warnings.notice.${row.key}.detail"))
                }
                if (row.dayKey.isNotEmpty()) {
                    Text(ScheduleFormat.fullDay(row.dayKey), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("warnings.notice.${row.key}.day"))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApprovedRow(card: ClashCard, r: WarningsUi.Ready, onUnapprove: () -> Unit) {
    StripeCard(PPInk.Slate, tag = "warnings.approved.${card.key}") {
        Column(Modifier.padding(14.dp)) {
            // iOS `approvedClashesSection` (WarningsDetailView.swift:1361–1384): the words, then Un-approve on the right.
            // Launch checklist 6.7: when both don't fit on one line (the largest text, a small phone), Un-approve goes to
            // the next line whole instead of squeezing the words until they split.
            FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Slate)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.warnings_approved_row, card.personName, ScheduleFormat.fullDay(card.dayKey)), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                }
                if (r.approveGate !is ActionGate.RulesUnavailable) {
                    if (r.unapproving == card.key) {
                        CircularProgressIndicator(Modifier.size(20.dp).testTag("warnings.approved.${card.key}.busy"), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            onClick = onUnapprove,
                            enabled = r.approveGate == ActionGate.Enabled && r.unapproving == null,
                            modifier = Modifier.testTag("warnings.approved.${card.key}.unapprove"),
                        ) {
                            Text(stringResource(R.string.warnings_unapprove), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            GateReason(r.approveGate, "warnings.approved.${card.key}.offline")
        }
    }
}

private const val FILTER_ALL = "all"
private const val FILTER_CLASHES = "clashes"
private const val FILTER_QUALIFICATIONS = "qualifications"
private const val FILTER_MATERIALS = "materials"

/** The rows under iOS's Qualifications chip: qualification expiries and unverified accounts. */
private val QUALIFICATION_KINDS = setOf(NoticeRow.QUALIFICATION, NoticeRow.UNVERIFIED)
