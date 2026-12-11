package us.projectplanner.android.ui.warnings

import java.util.UUID
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.booking.BookingEditNotice
import us.projectplanner.android.ui.booking.BookingEditRouting
import androidx.compose.foundation.layout.Column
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
import us.projectplanner.android.data.ClashBooking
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
    val notice by viewModel.notice.collectAsStateWithLifecycle()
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
            onRemove = viewModel::removeBooking,
        ),
        message = message,
        onMessageShown = viewModel::messageShown,
        notice = notice,
        onNoticeShown = viewModel::noticeShown,
    )
}

/** The page's buttons: Approve and Un-approve by the clash's key, the trash by the clash's key and the booking's id. */
internal data class WarningsContentActions(
    val onApprove: (String) -> Unit = {},
    val onUnapprove: (String) -> Unit = {},
    val onRemove: (String, String) -> Unit = { _, _ -> },
)

@Composable
internal fun WarningsContent(
    ui: WarningsUi,
    onClose: () -> Unit,
    onSort: (String) -> Unit,
    actions: WarningsContentActions = WarningsContentActions(),
    message: WarningsMessage? = null,
    onMessageShown: (Long) -> Unit = {},
    notice: BookingEditRouting.Notice? = null,
    onNoticeShown: (Long) -> Unit = {},
) {
    val state: PageState<WarningsUi.Ready> = when (ui) {
        is WarningsUi.Ready -> PageState.Ready(ui, ui.offline)
        WarningsUi.RulesUnavailable -> PageState.RulesUnavailable
        else -> PageState.Loading
    }
    val ready = ui as? WarningsUi.Ready
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    // The booking whose trash was tapped: "Delete this booking?" (owner Q22 pattern; iOS deletes at once).
    var removing by remember { mutableStateOf<Pair<String, ClashBooking>?>(null) }
    Box(Modifier.fillMaxSize()) {
        PPPage(
            title = stringResource(R.string.warnings_title),
            tag = "warnings",
            onBack = onClose,
            header = {
                if (ready != null) {
                    val clashes = ready.active.count { it is ClashCard }
                    val qualifications = ready.active.count { it is NoticeRow && it.kind == NoticeRow.QUALIFICATION }
                    Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HeroTile(
                            ready.active.size.toString(),
                            stringResource(R.string.warnings_active_issues),
                            if (ready.active.isEmpty()) PPInk.Green else PPInk.Red,
                            Modifier.weight(1f), tag = "warnings.hero",
                        )
                    }
                    // iOS's filters for the kinds built so far (unbooked, annual leave and materials wait: known issue #23).
                    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HeaderChip(stringResource(R.string.warnings_filter_all, ready.active.size), selected = filter == FILTER_ALL, tag = "warnings.filter.all") { filter = FILTER_ALL }
                        HeaderChip(stringResource(R.string.warnings_filter_clashes, clashes), selected = filter == FILTER_CLASHES, tag = "warnings.filter.clashes") { filter = FILTER_CLASHES }
                        HeaderChip(stringResource(R.string.warnings_filter_qualifications, qualifications), selected = filter == FILTER_QUALIFICATIONS, tag = "warnings.filter.qualifications") { filter = FILTER_QUALIFICATIONS }
                    }
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.warnings_sort_label), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                        HeaderChip(stringResource(R.string.warnings_sort_oldest), selected = ready.direction == "oldest", tag = "warnings.sort.oldest") { onSort("oldest") }
                        HeaderChip(stringResource(R.string.warnings_sort_newest), selected = ready.direction == "newest", tag = "warnings.sort.newest") { onSort("newest") }
                    }
                }
            },
        ) {
            if (ui == WarningsUi.Loading) {
                item {
                    Text(stringResource(R.string.warnings_loading), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink3, modifier = Modifier.padding(20.dp).testTag("warnings.scanning"))
                }
            }
            stateItems(state, "warnings") { r ->
                r.fallbackNotice?.let { text ->
                    item { Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.Amber, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("warnings.fallback")) }
                }
                val rows = r.active.filter { row ->
                    when (filter) {
                        FILTER_CLASHES -> row is ClashCard
                        FILTER_QUALIFICATIONS -> row is NoticeRow && row.kind == NoticeRow.QUALIFICATION
                        else -> true
                    }
                }
                if (rows.isEmpty()) {
                    item { EmptyCard(stringResource(R.string.warnings_empty), "warnings.empty") }
                }
                for (row in rows) {
                    when (row) {
                        is ClashCard -> item(key = "a-${row.key}") {
                            ClashCardView(row, r, onApprove = { actions.onApprove(row.key) }, onRemove = { b -> removing = row.key to b })
                        }
                        is NoticeRow -> item(key = "n-${row.key}") { NoticeRowView(row) }
                    }
                }
                if (r.approved.isNotEmpty() && filter != FILTER_QUALIFICATIONS) {
                    item { SectionTitle(stringResource(R.string.warnings_approved_section)) }
                    item {
                        Text(stringResource(R.string.warnings_approved_caption), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp))
                    }
                    for (card in r.approved) item(key = "ok-${card.key}") { ApprovedRow(card, r, onUnapprove = { actions.onUnapprove(card.key) }) }
                }
            }
        }
        WarningsMessageHost(message, onMessageShown, Modifier.align(Alignment.BottomCenter))
        BookingEditNotice(notice, onNoticeShown, tag = "warnings.notice", modifier = Modifier.align(Alignment.BottomCenter))
    }
    removing?.let { (cardKey, b) ->
        AlertDialog(
            onDismissRequest = { removing = null },
            modifier = Modifier.testTag("warnings.delete.sheet"),
            title = { Text(stringResource(R.string.booking_delete_title)) },
            text = { Text(stringResource(R.string.booking_delete_message)) },
            confirmButton = {
                TextButton(onClick = { removing = null; actions.onRemove(cardKey, b.id) }, modifier = Modifier.testTag("warnings.delete.confirm")) {
                    Text(stringResource(R.string.booking_delete_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }, modifier = Modifier.testTag("warnings.delete.keep")) {
                    Text(stringResource(R.string.booking_delete_keep))
                }
            },
        )
    }
}

/** An approve, un-approve or dismissal message: a snackbar with iOS's words. */
@Composable
private fun WarningsMessageHost(message: WarningsMessage?, onShown: (Long) -> Unit, modifier: Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val text = message?.let { m ->
        when (m.kind) {
            WarningsMessageKind.APPROVE_REFUSED -> stringResource(R.string.warnings_approve_refused)
            WarningsMessageKind.APPROVE_FAILED -> stringResource(R.string.warnings_approve_failed)
            WarningsMessageKind.UNAPPROVE_REFUSED -> stringResource(R.string.warnings_unapprove_refused)
            WarningsMessageKind.UNAPPROVE_FAILED -> stringResource(R.string.warnings_unapprove_failed)
            WarningsMessageKind.DISMISS_FAILED -> stringResource(R.string.warnings_dismiss_failed)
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
        Text(gate.message, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3, modifier = Modifier.padding(top = 4.dp).testTag(tag))
    }
}

/** iOS clash card: title, lede, one line per booking (the trash where the person may delete it), then Approve. */
@Composable
private fun ClashCardView(card: ClashCard, r: WarningsUi.Ready, onApprove: () -> Unit, onRemove: (ClashBooking) -> Unit) {
    StripeCard(PPInk.Red, tag = "warnings.clash.${card.key}") {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Rounded.Warning, Color.White, PPFamily.Alert.bottom)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.warnings_clash_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                    Text(ScheduleFormat.fullDay(card.dayKey), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3)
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
                        Text(if (start != null && end != null) stringResource(R.string.warnings_booking_row, start, end, b.hoursLabel) else b.hoursLabel, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3)
                    }
                    if (b.id in r.removable && r.trashGate !is ActionGate.RulesUnavailable) {
                        val label = stringResource(R.string.booking_edit_delete_a11y)
                        IconButton(
                            onClick = { onRemove(b) },
                            enabled = r.trashGate == ActionGate.Enabled,
                            modifier = Modifier.semantics { contentDescription = label }.testTag("warnings.clash.${card.key}.booking.${b.id}.delete"),
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = null, tint = if (r.trashGate == ActionGate.Enabled) PPInk.Ink3 else PPInk.Line)
                        }
                    }
                }
            }
            if (card.bookings.any { it.id in r.removable }) GateReason(r.trashGate, "warnings.clash.${card.key}.delete.offline")
            if (r.approveGate !is ActionGate.RulesUnavailable) {
                TextButton(
                    onClick = onApprove,
                    enabled = r.approveGate == ActionGate.Enabled,
                    modifier = Modifier.padding(top = 4.dp).testTag("warnings.clash.${card.key}.approve"),
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.warnings_approve), fontWeight = FontWeight.SemiBold)
                }
                GateReason(r.approveGate, "warnings.clash.${card.key}.approve.offline")
            }
        }
    }
}

/** A qualification row: the rulebook's own title and message, and the day. No Dismiss yet (known issue #23). */
@Composable
private fun NoticeRowView(row: NoticeRow) {
    StripeCard(PPInk.Amber, tag = "warnings.notice.${row.key}") {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(Icons.Rounded.Badge, Color.White, PPFamily.Alert.bottom)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                Text(row.message, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(top = 2.dp).testTag("warnings.notice.${row.key}.message"))
                Text(ScheduleFormat.fullDay(row.dayKey), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3)
            }
        }
    }
}

@Composable
private fun ApprovedRow(card: ClashCard, r: WarningsUi.Ready, onUnapprove: () -> Unit) {
    StripeCard(PPInk.Slate, tag = "warnings.approved.${card.key}") {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Slate)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.warnings_approved_row, card.personName, ScheduleFormat.fullDay(card.dayKey)), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.weight(1f))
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
