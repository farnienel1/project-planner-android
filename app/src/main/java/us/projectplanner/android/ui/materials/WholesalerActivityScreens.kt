package us.projectplanner.android.ui.materials

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.WholesalerHistoryFilter
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedControl
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

// A wholesaler's figures, "Recent activity" and quote and order history (parity A51): iOS `WholesalerDetailView`'s hero
// stats and `activitySection`, and `WholesalerSendHistoryView`. Words as iOS; what is listed, and every figure, is the
// rulebook's ([WholesalerActivityUi]).

/**
 * iOS `statTile` (WholesalersRevampViews.swift:469–485): the figure in `.title2` rounded bold on one line, shrinking to 55 %,
 * over its label on at most two lines. [divided]: iOS's `PPStatDivider` before it.
 */
@Composable
internal fun RowScope.WholesalerStat(value: String, label: String, tag: String, divided: Boolean = false) {
    if (divided) Box(Modifier.padding(horizontal = 12.dp).width(1.dp).fillMaxHeight().background(PPColor.OnNavyStroke))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val figure = MaterialTheme.typography.headlineSmall
        Text(
            value, style = figure, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White,
            maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = IosLineLimitShrink(figure.fontSize, minScale = 0.55f),
            modifier = Modifier.testTag(tag),
        )
        Text(label, style = MaterialTheme.typography.labelMedium, color = PPColor.OnNavyCaption, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** iOS `quickActions`: "Quote & order history", opening [WholesalerHistoryContent]. */
@Composable
internal fun WholesalerHistoryRow(onOpen: () -> Unit) {
    PPCard(tag = "wholesaler.historyCard") {
        MenuRow(
            stringResource(R.string.wholesaler_history_row), Icons.Rounded.History, "wholesaler.history", onOpen,
            subtitle = stringResource(R.string.wholesaler_history_row_detail), family = PPFamily.Trade, titleWeight = FontWeight.Normal,
        )
    }
}

/** iOS `activitySection`: the last few quotes and orders. */
@Composable
internal fun WholesalerRecentCard(sends: List<WholesalerSendUi>) {
    PPCard(tag = "wholesaler.recent") {
        sends.forEachIndexed { i, send ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp).testTag("wholesaler.recent.${send.id}"), verticalAlignment = Alignment.CenterVertically) {
                IconTile(if (send.isQuote) Icons.Rounded.Description else Icons.AutoMirrored.Rounded.Send, if (send.isQuote) PPFamily.Sites else PPFamily.Plan)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(send.title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                    Text(send.summary, fontSize = 11.5.sp, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (send.delivery.isNotEmpty()) Text(stringResource(R.string.wholesaler_required_delivery, send.delivery), fontSize = 11.sp, color = PPInk.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Text(sentText(send.ago), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2)
            }
            if (i < sends.lastIndex) RowDivider(58.dp)
        }
    }
}

/**
 * iOS `WholesalerSendHistoryView`: Quotes | Orders, the filters (Job, Ordered by, the materials day, the material
 * search, Clear) and the sends, each opening to its lines. The two menus are [activity]'s. [today] is the
 * organisation's today, the day the day filter starts on.
 */
@Composable
internal fun WholesalerHistoryContent(
    name: String,
    activity: WholesalerActivityUi.Shown,
    ui: WholesalerHistoryUi,
    today: String?,
    onClose: () -> Unit,
    onFilter: (WholesalerHistoryFilter) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var pickingDay by rememberSaveable { mutableStateOf(false) }
    val filter = ui.filter
    val kinds = listOf(WholesalerHistoryFilter.QUOTE to R.string.wholesaler_history_quotes, WholesalerHistoryFilter.ORDER to R.string.wholesaler_history_orders)
    PPPage(
        title = stringResource(R.string.wholesaler_history_title, name),
        tag = "wholesalerHistory",
        onBack = null,
        inlineTitle = true,
        plainBar = true,
        leading = {
            TextButton(onClick = onClose, modifier = Modifier.testTag("wholesalerHistory.close")) {
                Text(stringResource(R.string.wholesaler_history_close), color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        },
    ) {
        item {
            PPSegmentedControl(
                segments = kinds.map { (kind, _) -> PPSegment("wholesalerHistory.type.$kind") },
                selectedIndex = kinds.indexOfFirst { it.first == filter.requestType },
                onSelect = { i -> onFilter(filter.copy(requestType = kinds[i].first)) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
            ) { i, selected ->
                Text(stringResource(kinds[i].second), fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = PPInk.Ink)
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.wholesaler_history_filters), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.weight(1f))
                    if (filter.isSet) {
                        TextButton(onClick = { onFilter(WholesalerHistoryFilter(filter.requestType)) }, modifier = Modifier.testTag("wholesalerHistory.clear")) {
                            Text(stringResource(R.string.wholesaler_history_clear), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.BlueText)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterMenu(stringResource(R.string.wholesaler_history_job), stringResource(R.string.wholesaler_history_all_jobs), filter.job, activity.jobs, "wholesalerHistory.job") { onFilter(filter.copy(job = it)) }
                    FilterMenu(stringResource(R.string.wholesaler_history_ordered_by), stringResource(R.string.wholesaler_history_anyone), filter.sender, activity.senders, "wholesalerHistory.orderedBy") { onFilter(filter.copy(sender = it)) }
                }
                if (today != null) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(filter.dayKey != null, role = Role.Switch) { on -> onFilter(filter.copy(dayKey = if (on) today else null)) }
                            .testTag("wholesalerHistory.byDay"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.wholesaler_history_by_day), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                        Switch(checked = filter.dayKey != null, onCheckedChange = null)
                    }
                    filter.dayKey?.let { day ->
                        val shown = MaterialsFormat.medium(day)
                        val label = stringResource(R.string.wholesaler_history_change_day, shown)
                        TextButton(onClick = { pickingDay = true }, modifier = Modifier.testTag("wholesalerHistory.day").semantics { contentDescription = label }) {
                            Text(shown, fontSize = 15.sp, color = PPInk.BlueText)
                        }
                    }
                }
            }
        }
        item { SearchField(filter.query, stringResource(R.string.wholesaler_history_search), "wholesalerHistory.search") { onFilter(filter.copy(query = it)) } }
        stateItems(ui.sends, "wholesalerHistory") { sends ->
            if (sends.isEmpty()) {
                item {
                    Text(
                        stringResource(if (filter.requestType == WholesalerHistoryFilter.ORDER) R.string.wholesaler_history_no_orders else R.string.wholesaler_history_no_quotes),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink2, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp).testTag("wholesalerHistory.none"),
                    )
                }
            } else {
                items(sends, key = { it.id }) { send ->
                    val open = send.id in expanded
                    HistoryCard(send, open) { expanded = if (open) expanded - send.id else expanded + send.id }
                }
            }
        }
    }
    if (pickingDay && filter.dayKey != null) {
        OrganizationDayPickerDialog(
            initialKey = filter.dayKey,
            okText = stringResource(R.string.materials_delivery_ok),
            cancelText = stringResource(R.string.materials_delivery_cancel),
            onDismiss = { pickingDay = false },
            onPicked = { pickingDay = false; onFilter(filter.copy(dayKey = it)) },
            okTag = "wholesalerHistory.day.ok",
            cancelTag = "wholesalerHistory.day.cancel",
            tag = "wholesalerHistory.day.picker",
        )
    }
}

/** iOS `filterChip` in a `Menu`: the title in small capitals over what is picked; [all] is the first choice (null). */
@Composable
private fun RowScope.FilterMenu(title: String, all: String, picked: String?, choices: List<String>, tag: String, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PPInk.Card).clickable(role = Role.DropdownList) { open = true }
                .padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag),
        ) {
            Text(title.uppercase(), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink2)
            Text(picked ?: all, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.value"))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(all) }, onClick = { open = false; onPick(null) }, modifier = Modifier.testTag("$tag.all"))
            choices.forEachIndexed { i, choice ->
                DropdownMenuItem(text = { Text(choice) }, onClick = { open = false; onPick(choice) }, modifier = Modifier.testTag("$tag.$i"))
            }
        }
    }
}

/** iOS `wholesalerHistoryCard`: closed it names the materials, open it lists each line with what was sent. */
@Composable
private fun HistoryCard(send: WholesalerSendUi, open: Boolean, onToggle: () -> Unit) {
    val tag = "wholesalerHistory.send.${send.id}"
    PPCard(tag = tag, onClick = onToggle) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (send.isQuote) R.string.materials_history_quote else R.string.materials_history_order),
                    fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (send.isQuote) PPInk.GreenText else PPInk.BlueText,
                    modifier = Modifier.clip(CircleShape).background(if (send.isQuote) PPInk.GreenTint else PPInk.BlueTint).padding(horizontal = 8.dp, vertical = 3.dp),
                )
                Spacer(Modifier.weight(1f))
                Text(send.sentAt, fontSize = 11.sp, color = PPInk.Ink2)
            }
            send.job?.let { Text(it, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink) }
            Text(stringResource(R.string.wholesaler_history_day_by, send.materialsDay, send.sentBy), fontSize = 12.sp, color = PPInk.Ink2)
            if (send.delivery.isNotEmpty()) Text(stringResource(R.string.wholesaler_required_delivery, send.delivery), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            if (!open && send.lines.isNotEmpty()) {
                Text(send.lines.joinToString(" · ") { it.name }, fontSize = 12.sp, color = PPInk.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.names"))
            }
            if (open) {
                send.lines.forEachIndexed { i, line ->
                    Text(stringResource(R.string.wholesaler_history_line, line.name, line.text), fontSize = 12.sp, color = PPInk.Ink, modifier = Modifier.testTag("$tag.line.$i"))
                }
            }
        }
    }
}
