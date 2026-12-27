package us.projectplanner.android.ui.schedulewizard

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.remember
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PersonOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.ui.booking.CheckDaysUi
import us.projectplanner.android.ui.booking.InlineConflictRows
import us.projectplanner.android.ui.booking.TextThenControls
import us.projectplanner.android.ui.booking.MultiPersonBlocks
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedControl
import us.projectplanner.android.ui.components.StatusPill
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenFor
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.theme.PPSystem

/*
 * Select people (iOS SelectOperativesView.swift), pushed from Schedule booking's "Add people": the search, the filter,
 * the people with a tick each, the "remove them" blocks, and each person's rows for the chosen days (✓ ✕ Replace).
 * Save keeps the ticked people, and so does Back, as on the iPhone.
 */

@Composable
internal fun SelectPeopleContent(
    picker: PickerUi,
    /** The main screen's words for the rows (heading, Replace); null while it loads. */
    check: CheckDaysUi?,
    /** `MULTI_PERSON_ALREADY_BOOKED_REMOVE_LABEL`. */
    removeLabel: String,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onSearch: (String) -> Unit,
    onFilter: (PeopleFilter) -> Unit,
    onToggle: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDecide: (String, BookingConflictAnswer) -> Unit,
    onTrade: (String) -> Unit = {},
) {
    // Whose days are open. Somebody ticked with a clash or leave opens at once, because Save waits for an answer to each day,
    // and folds again when unticked (iOS `toggleSelection`). Whoever is ticked already opens with the page, once its bookings
    // are here (until then nobody has a day to answer) and the list is whole: a search typed meanwhile leaves out who they are.
    var expanded by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var opened by rememberSaveable { mutableStateOf(false) }
    val known = !picker.loading && !picker.planUnavailable && picker.search.isBlank() && picker.filter == PeopleFilter.ALL && picker.trade.isEmpty()
    LaunchedEffect(known) {
        if (!known || opened) return@LaunchedEffect
        opened = true
        expanded = ArrayList((expanded + picker.rows.filter { it.selected && it.rows.isNotEmpty() }.map { it.person.key }).distinct())
    }
    PPPage(
        title = stringResource(R.string.select_people_title),
        tag = "selectOperatives",
        onBack = onBack,
        // iOS SelectOperativesView has only `.ppNavyNavigationBar()` (flat navy, no grid or glow).
        plainBar = true,
        barStays = true,
        actions = {
            TextButton(onClick = onSave, enabled = picker.canSave, modifier = Modifier.testTag("selectOperatives.save")) {
                Text(stringResource(R.string.select_people_save), fontWeight = FontWeight.SemiBold, color = if (picker.canSave) Color.White else Color.White.copy(alpha = 0.5f))
            }
        },
    ) {
        item {
            // The words being typed live here: the list answers a moment later, and must not take a letter back.
            var typed by remember { mutableStateOf(picker.search) }
            OutlinedTextField(
                value = typed,
                onValueChange = {
                    typed = it
                    onSearch(it)
                },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                placeholder = { Text(stringResource(R.string.select_people_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).spokenHint(stringResource(R.string.select_people_search), typed).testTag("selectOperatives.search"),
            )
        }
        item {
            val filters = PeopleFilter.entries
            // iOS's segmented control (`Picker` `.segmented`, SelectOperativesView.swift:111): each name on its own and
            // shrunk to fit before a word would break (four segments on a 320 dp phone at large text).
            PPSegmentedControl(
                segments = filters.map { PPSegment("selectOperatives.filter.${it.name}") },
                selectedIndex = filters.indexOf(picker.filter),
                onSelect = { i -> onFilter(filters[i]) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) { i, selected ->
                val size = 13.sp
                Text(
                    filterName(filters[i]),
                    fontSize = size,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = PPSystem.Label,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = IosLineLimitShrink(size, minScale = 0.5f),
                )
            }
        }
        if (picker.trades.isNotEmpty()) item { TradePicker(picker, onTrade) }
        picker.blocks?.takeIf { it.isNotEmpty() }?.let { blocks ->
            item { MultiPersonBlocks(blocks.map { blockUi(it) }, removeLabel, onRemove, Modifier.padding(16.dp)) }
        }
        if (picker.planUnavailable) item {
            Text(stringResource(R.string.schedule_booking_plan_unavailable), color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp).spokenWhenItAppears().testTag("selectOperatives.planUnavailable"))
        }
        when {
            picker.loading -> item { LoadingRow("selectOperatives") }
            picker.unread != null -> item { NotReadCard(picker.unread, "selectOperatives") }
            picker.rows.isEmpty() -> item {
                // iOS `emptyState` (SelectOperativesView.swift:219–233).
                Column(Modifier.fillMaxWidth().padding(24.dp).testTag("selectOperatives.empty"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(Icons.Rounded.PersonOff, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(48.dp).testTag("selectOperatives.empty.icon"))
                    Text(stringResource(R.string.select_people_empty_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, textAlign = TextAlign.Center)
                    Text(stringResource(R.string.select_people_empty_message), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                }
            }
            else -> for (row in picker.rows) item(key = row.person.key) {
                PersonRow(row, check, open = row.person.key in expanded, onToggle = { key ->
                    expanded = ArrayList(if (!row.selected && row.rows.isNotEmpty()) expanded - key + key else expanded - key)
                    onToggle(key)
                }, onDecide = onDecide, onExpand = {
                    val key = row.person.key
                    expanded = ArrayList(if (key in expanded) expanded - key else expanded + key)
                })
            }
        }
    }
}

/** iOS's "Trade" menu: "All trades", then the rulebook's trades (`STAFF_TRADE_TYPES`). */
@Composable
private fun TradePicker(picker: PickerUi, onTrade: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val all = stringResource(R.string.select_people_all_trades)
    val current = picker.trades.firstOrNull { it.value == picker.trade }?.label ?: all
    val spoken = stringResource(R.string.select_people_trade, current)
    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.DropdownList) { open = true }
                .semantics(mergeDescendants = true) { contentDescription = spoken }
                .heightIn(min = 48.dp).padding(horizontal = 8.dp).testTag("selectOperatives.trade"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(current, style = MaterialTheme.typography.bodyLarge, color = PPInk.BlueText, modifier = Modifier.spokenByItsRow().weight(1f, fill = false))
            Icon(Icons.Rounded.KeyboardArrowDown, null, tint = PPInk.BlueText)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((value, label) in listOf("" to all) + picker.trades.map { it.value to it.label }) {
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { open = false; onTrade(value) },
                    trailingIcon = { if (value == picker.trade) Icon(Icons.Rounded.Check, null) },
                    modifier = Modifier.testTag("selectOperatives.trade.${value.ifEmpty { "all" }}"),
                )
            }
        }
    }
}

@Composable
private fun filterName(f: PeopleFilter): String = stringResource(
    when (f) {
        PeopleFilter.ALL -> R.string.select_people_all
        PeopleFilter.AVAILABLE -> R.string.select_people_available
        PeopleFilter.ON_JOB -> R.string.select_people_on_job
        PeopleFilter.ANNUAL_LEAVE -> R.string.select_people_leave
    },
)

@Composable
private fun PersonRow(
    row: PickerPersonUi,
    check: CheckDaysUi?,
    open: Boolean,
    onToggle: (String) -> Unit,
    onDecide: (String, BookingConflictAnswer) -> Unit,
    onExpand: () -> Unit,
) {
    val person = row.person
    val state = stringResource(if (row.selected) R.string.select_people_selected else R.string.select_people_not_selected)
    PPCard(radius = 20.dp, tag = "selectOperatives.row.${person.key}") {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { onToggle(person.key) }
                .semantics { selected = row.selected; stateDescription = state }
                .padding(12.dp).testTag("selectOperatives.row.${person.key}.toggle"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(if (row.selected) PPInk.Blue else Color.Transparent)
                    .then(if (row.selected) Modifier else Modifier.border(1.5.dp, PPInk.Ink2, CircleShape)),
                contentAlignment = Alignment.Center,
            ) { if (row.selected) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                // The role pill and triangle go under the name when the name's longest word would not fit beside
                // them (large text on a small phone); the name wraps at its spaces rather than being cut.
                TextThenControls(Modifier.fillMaxWidth(), text = {
                    Text(person.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(6.dp))
                        StatusPill(person.role, PPInk.Blue, PPInk.BlueTint, maxLines = 1)
                        if (row.rows.isNotEmpty()) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                Icons.Rounded.Warning,
                                stringResource(R.string.schedule_booking_has_clash),
                                tint = if (row.rows.any { !it.resolved }) PPInk.Red else PPInk.Amber,
                                modifier = Modifier.size(16.dp).testTag("selectOperatives.row.${person.key}.triangle"),
                            )
                        }
                    }
                }
                person.email?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                person.trade?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                if (row.dropped.isNotEmpty()) {
                    Text(stringResource(R.string.select_people_dropped, row.dropped.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText)
                }
            }
            if (row.rows.isNotEmpty()) {
                IconButton(onClick = onExpand, modifier = Modifier.testTag("selectOperatives.row.${person.key}.expand")) {
                    Icon(
                        if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        spokenFor(stringResource(if (open) R.string.schedule_booking_hide_clashes else R.string.schedule_booking_show_clashes), person.name),
                        tint = PPInk.Ink2,
                    )
                }
            }
        }
        if (open && check != null && row.rows.isNotEmpty()) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                InlineConflictRows(check.copy(rows = row.rows.map { conflictRowUi(it) }), onDecide)
            }
        }
    }
}
