package us.projectplanner.android.ui.warnings

import java.util.UUID
import androidx.compose.foundation.layout.Arrangement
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
    val ui = if (shown == visit) latest else WarningsUi.Loading
    // Not an admin or manager: the page closes (the menu does not offer it to them either).
    LaunchedEffect(ui) { if (ui == WarningsUi.Locked) onClose() }
    WarningsContent(ui, onClose = onClose, onSort = viewModel::sort)
}

@Composable
internal fun WarningsContent(ui: WarningsUi, onClose: () -> Unit, onSort: (String) -> Unit) {
    val state: PageState<WarningsUi.Ready> = when (ui) {
        is WarningsUi.Ready -> PageState.Ready(ui, ui.offline)
        WarningsUi.RulesUnavailable -> PageState.RulesUnavailable
        else -> PageState.Loading
    }
    val ready = ui as? WarningsUi.Ready
    var filter by rememberSaveable { mutableStateOf("all") }
    PPPage(
        title = stringResource(R.string.warnings_title),
        tag = "warnings",
        onBack = onClose,
        header = {
            if (ready != null) {
                Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HeroTile(
                        ready.active.size.toString(),
                        stringResource(R.string.warnings_active_issues),
                        if (ready.active.isEmpty()) PPInk.Green else PPInk.Red,
                        Modifier.weight(1f), tag = "warnings.hero",
                    )
                }
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Clashes are the only kind built yet, so both filters list the same cards.
                    HeaderChip(stringResource(R.string.warnings_filter_all, ready.active.size), selected = filter == "all", tag = "warnings.filter.all") { filter = "all" }
                    HeaderChip(stringResource(R.string.warnings_filter_clashes, ready.active.size), selected = filter == "clashes", tag = "warnings.filter.clashes") { filter = "clashes" }
                }
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            r.fallbackNotice?.let { notice ->
                item { Text(notice, style = MaterialTheme.typography.bodySmall, color = PPInk.Amber, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("warnings.fallback")) }
            }
            if (r.active.isEmpty()) {
                item { EmptyCard(stringResource(R.string.warnings_empty), "warnings.empty") }
            }
            for (card in r.active) item(key = "a-${card.key}") { ClashCardView(card) }
            if (r.approved.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.warnings_approved_section)) }
                item {
                    Text(stringResource(R.string.warnings_approved_caption), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp))
                }
                for (card in r.approved) item(key = "ok-${card.key}") { ApprovedRow(card) }
            }
        }
    }
}

/** iOS clash card, read only: title, lede, one line per booking (no approve or dismiss). */
@Composable
private fun ClashCardView(card: ClashCard) {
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
                Column(Modifier.padding(vertical = 8.dp).testTag("warnings.clash.${card.key}.booking.${b.id}")) {
                    Text(b.place, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    val (start, end) = b.start to b.end
                    Text(if (start != null && end != null) stringResource(R.string.warnings_booking_row, start, end, b.hoursLabel) else b.hoursLabel, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3)
                }
            }
        }
    }
}

@Composable
private fun ApprovedRow(card: ClashCard) {
    StripeCard(PPInk.Slate, tag = "warnings.approved.${card.key}") {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Slate)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.warnings_approved_row, card.personName, ScheduleFormat.fullDay(card.dayKey)), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
        }
    }
}
