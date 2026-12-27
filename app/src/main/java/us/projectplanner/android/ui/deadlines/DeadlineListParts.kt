package us.projectplanner.android.ui.deadlines

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Domain
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Report
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.StripeCard
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.ppDynamic

// The parts of the Deadlines list (iOS `DLComponents.swift`), drawn from `deadlineList`'s answer. Nothing is decided here.

/** The rulebook's tone names as colours: red, amber, primary (brand), green, grey. Display only. */
internal fun toneColour(tone: String): Pair<Color, Color> = when (tone) {
    "red" -> PPInk.Red to PPInk.RedTint
    "amber" -> PPInk.Amber to PPInk.AmberTint
    "green" -> PPInk.Green to PPInk.GreenTint
    "primary" -> PPColor.Brand to PPInk.BlueTint
    else -> PPInk.Slate to PPInk.SlateTint
}

/**
 * iOS `DLDetailHero.heroGradient(for:)`: a deadline page's card, top left to bottom right. Display only.
 *
 * iOS's hues, deeper where its white words could not be read on them (its light amber is 2.1:1 and its light green 2.6:1
 * under white): white is at least 4.5:1 on every stop, in both modes (known issue #23, `InkContrastTest`).
 */
internal fun deadlineHeroColours(tone: String): List<Color> = when (tone) {
    "red" -> listOf(ppDynamic(Color(0xFFD13B31), Color(0xFFC3453B)), ppDynamic(Color(0xFFB02F27), Color(0xFF8E2C25)))
    "amber" -> listOf(ppDynamic(Color(0xFFA86514), Color(0xFFA1681C)), Color(0xFF8E5A12))
    "green" -> listOf(ppDynamic(Color(0xFF0F8556), Color(0xFF168559)), Color(0xFF0E6B46))
    "grey" -> listOf(ppDynamic(Color(0xFF667488), Color(0xFF5A6676)), ppDynamic(Color(0xFF525F70), Color(0xFF434D5B)))
    // iOS `HS.heroBlue`, from its middle shade on.
    else -> listOf(ppDynamic(Color(0xFF2E69FB), Color(0xFF3A6FE0)), ppDynamic(Color(0xFF265DE8), Color(0xFF2A55C4)), ppDynamic(Color(0xFF1E4FD8), Color(0xFF1B3A93)))
}

/** Under the header: the search, Filter with how many are on, and the grouping (iOS `segments`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeadlineToolbar(filters: DeadlineFiltersUi, search: String, words: Map<String, String>, onChoose: (DeadlineListChoices) -> Unit, onFilter: () -> Unit) {
    var grouping by remember { mutableStateOf(false) }
    Column {
        SearchField(search, words["searchPlaceholder"].orEmpty(), "deadlines.search", searchKey = true) { onChoose(filters.choices.copy(search = it)) }
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val on = filters.count
            val described = if (on > 0) stringResource(R.string.deadlines_filter_on, on) else stringResource(R.string.deadlines_filter)
            ToolPill(Icons.Rounded.FilterList, "deadlines.filter", described, onFilter) {
                PillText(stringResource(R.string.deadlines_filter))
                if (on > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text("$on", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.ExtraBold, color = Color.White, modifier = Modifier.clip(CircleShape).background(PPInk.BrandFill).padding(horizontal = 6.dp, vertical = 1.dp).testTag("deadlines.filter.count"))
                }
            }
            Box {
                val label = filters.groupings.firstOrNull { it.first == filters.grouping }?.second.orEmpty()
                ToolPill(groupingIcon(filters.grouping), "deadlines.grouping", stringResource(R.string.deadlines_group_by, label), { grouping = true }) {
                    PillText(label)
                    Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = grouping, onDismissRequest = { grouping = false }) {
                    filters.groupings.forEach { (key, name) ->
                        DropdownMenuItem(
                            text = { Text(name) },
                            onClick = { grouping = false; onChoose(filters.choices.copy(grouping = key)) },
                            leadingIcon = { Icon(groupingIcon(key), contentDescription = null) },
                            trailingIcon = { if (key == filters.grouping) Icon(Icons.Rounded.Check, contentDescription = null) },
                            modifier = Modifier.testTag("deadlines.grouping.$key"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PillText(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.BlueText)

/** iOS `DLGrouping.icon`, by the rulebook's key (`DEADLINE_GROUPINGS`). Drawing only. */
private fun groupingIcon(key: String): ImageVector = when (key) {
    "location" -> Icons.Rounded.Domain
    "trade" -> Icons.Rounded.Build
    "assignee" -> Icons.Rounded.Groups
    else -> Icons.Rounded.CalendarToday
}

@Composable
private fun ToolPill(icon: ImageVector, tag: String, described: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(PPInk.BlueTint).clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = described }.padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        content()
    }
}

/** A section's title with its count (iOS `DLGroupHeader`), and Hide / Show where the rulebook lets it close. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeadlineGroupHeader(group: DeadlineGroupUi, closed: Boolean, words: Map<String, String>, onToggle: () -> Unit) {
    val colour = group.tone?.let { toneColour(it).first }
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 28.dp, end = 20.dp, top = 20.dp, bottom = 6.dp).testTag("deadlines.group.${group.id}"),
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (colour != null) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(colour))
                Spacer(Modifier.width(7.dp))
            }
            Text(group.title.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colour?.let(PPInk::textFor) ?: PPInk.Ink2, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(7.dp))
            Text("${group.cards.size}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink2, modifier = Modifier.clip(CircleShape).background(PPInk.SlateTint).padding(horizontal = 7.dp, vertical = 2.dp))
        }
        if (group.canCollapse) {
            TextButton(onClick = onToggle, modifier = Modifier.testTag("deadlines.group.${group.id}.toggle")) {
                Text(words[if (closed) "showCompleted" else "hideCompleted"].orEmpty(), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * One deadline (iOS `DLDeadlineCard`): what flags it, the title with its countdown, where and which trade, how it is
 * going (or why it is held), then its day, who is on it and Update for whoever may change it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeadlineListCard(card: DeadlineListCardUi, showFloors: Boolean, words: Map<String, String>, canManage: Boolean, onOpen: () -> Unit) {
    val (ink, tint) = toneColour(card.tone)
    val tag = "deadlines.row.${card.id}"
    val gap = Arrangement.spacedBy(6.dp)
    StripeCard(card.edge?.let { toneColour(it).first } ?: Color.Transparent, Modifier.alpha(if (card.done) 0.8f else 1f), tag, onOpen) {
        val behind = card.status == "behindPace"
        if (card.critical || behind || card.movedText != null) {
            FlowRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = gap, verticalArrangement = gap) {
                if (card.critical) CriticalFlag(words["criticalPath"].orEmpty(), "$tag.critical")
                if (behind) Chip(Icons.Rounded.Speed, card.statusLabel, PPInk.AmberText, PPInk.AmberTint, "$tag.status")
                card.movedText?.let { Chip(Icons.Rounded.EventBusy, it, PPInk.Ink2, PPInk.SlateTint, "$tag.moved") }
            }
        }
        Row(verticalAlignment = Alignment.Top) {
            Text(card.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.weight(1f).testTag("$tag.title"))
            Spacer(Modifier.width(8.dp))
            Text(card.pill, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = PPInk.textFor(ink), modifier = Modifier.clip(CircleShape).background(tint).border(0.5.dp, ink.copy(alpha = 0.22f), CircleShape).padding(horizontal = 9.dp, vertical = 4.dp).testTag("$tag.pill"))
        }
        val floors = card.floors.joinToString(", ").takeIf { showFloors && it.isNotEmpty() }
        if (floors != null || card.trade != null) {
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = gap, verticalArrangement = gap) {
                floors?.let { Chip(Icons.Rounded.Domain, it, PPInk.Ink2, PPInk.SlateTint, "$tag.floors") }
                card.trade?.let { Chip(Icons.Rounded.Build, it, PPInk.Ink2, PPInk.SlateTint, "$tag.trade") }
            }
        }
        if (card.blockedReason != null) {
            Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PPInk.VioletTint).padding(9.dp)) {
                Icon(Icons.Rounded.Report, contentDescription = null, tint = PPInk.Violet, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text(card.blockedReason, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink, modifier = Modifier.testTag("$tag.blocked"))
            }
        } else if (!card.done) {
            DeadlineBar(card.progressPercent, card.expectedPercent, ink, Modifier.padding(top = 12.dp))
            Text(
                card.paceText ?: stringResource(R.string.deadlines_percent_complete, card.progressPercent),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                color = if (card.paceText != null) PPInk.AmberText else PPInk.Ink2, modifier = Modifier.padding(top = 5.dp).testTag("$tag.pace"),
            )
        }
        Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(1.dp).background(PPInk.Line))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = gap, itemVerticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (card.done) Icons.Rounded.CheckCircle else Icons.Rounded.CalendarToday, contentDescription = null, tint = if (card.done) ink else PPInk.Ink3, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(listOf(card.dueText, card.dayText).filter(String::isNotEmpty).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.due"))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                InitialsStack(card.initials, "$tag.people")
                if (canManage && !card.done) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.deadlines_update), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.BlueText,
                        modifier = Modifier.clip(CircleShape).background(PPInk.BlueTint).clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 12.dp, vertical = 6.dp).testTag("$tag.update"),
                    )
                }
            }
        }
    }
}

/** iOS `DLCriticalFlag`: the page's ink on its own ground, a different axis from the urgency colours. */
@Composable
internal fun CriticalFlag(text: String, tag: String, modifier: Modifier = Modifier, ink: Color = PPInk.Card, ground: Color = PPInk.Ink) {
    Row(modifier.clip(CircleShape).background(ground).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Flag, contentDescription = null, tint = ink, modifier = Modifier.size(11.dp))
        Spacer(Modifier.width(4.dp))
        Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, color = ink, modifier = Modifier.testTag(tag))
    }
}

/** iOS `DLMetaChip` / `HSBadge`. */
@Composable
private fun Chip(icon: ImageVector, text: String, ink: Color, tint: Color, tag: String) {
    Row(Modifier.clip(RoundedCornerShape(8.dp)).background(tint).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = ink, modifier = Modifier.testTag(tag))
    }
}

/** iOS `DLPacingBar`: how far it is, with a mark where the rulebook expects it to be by today. */
@Composable
internal fun DeadlineBar(percent: Int, expected: Int?, colour: Color, modifier: Modifier = Modifier) {
    val track = PPInk.Line
    val mark = PPInk.Ink.copy(alpha = 0.6f)
    Canvas(modifier.fillMaxWidth().height(13.dp)) {
        val bar = 8.dp.toPx()
        val top = (size.height - bar) / 2
        val round = CornerRadius(bar / 2)
        drawRoundRect(track, Offset(0f, top), Size(size.width, bar), round)
        drawRoundRect(colour, Offset(0f, top), Size(size.width * percent.coerceIn(0, 100) / 100f, bar), round)
        if (expected != null) {
            val wide = 2.5.dp.toPx()
            val at = (size.width * expected.coerceIn(0, 100) / 100f - wide / 2).coerceIn(0f, size.width - wide)
            drawRoundRect(mark, Offset(at, 0f), Size(wide, size.height), CornerRadius(1.dp.toPx()))
        }
    }
}

/** iOS `DLAssigneeStack`: three sets of initials, then how many more. */
@Composable
private fun InitialsStack(initials: List<String>, tag: String) {
    if (initials.isEmpty()) return
    // A fixed size, as the iPhone's: the circles don't grow with the phone's text.
    val size = with(LocalDensity.current) { 9.dp.toSp() }
    Row(Modifier.testTag(tag), horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
        val shown = initials.take(3).map { it to true } + if (initials.size > 3) listOf(stringResource(R.string.deadlines_more_people, initials.size - 3) to false) else emptyList()
        shown.forEach { (text, person) ->
            Box(Modifier.size(24.dp).clip(CircleShape).background(if (person) PPInk.BrandFill else PPInk.SlateTint).border(1.5.dp, PPInk.Card, CircleShape), contentAlignment = Alignment.Center) {
                Text(text, fontSize = size, lineHeight = size, fontWeight = FontWeight.Bold, color = if (person) Color.White else PPInk.Ink2)
            }
        }
    }
}

/** What the list or the timeline says when it is empty, under its symbol (iOS `HSEmptyState`), with the rulebook's button when it names one. */
@Composable
internal fun DeadlineEmptyCard(empty: DeadlineEmptyUi, icon: ImageVector, tag: String, onAdd: () -> Unit, onClear: () -> Unit) {
    PPCard(radius = 20.dp, tag = tag, modifier = Modifier.padding(top = 12.dp)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(bottom = 12.dp).testTag("$tag.icon")) { IconTile(if (empty.action == "clearFilters") Icons.Rounded.FilterList else icon, PPInk.Slate, PPInk.SlateTint, size = 54.dp) }
            Text(empty.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.Center, modifier = Modifier.testTag("$tag.title"))
            Text(empty.message, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp).testTag("$tag.message"))
            val act = when (empty.action) { "add" -> onAdd; "clearFilters" -> onClear; else -> null }
            if (act != null && empty.actionLabel != null) {
                TextButton(onClick = act, modifier = Modifier.padding(top = 8.dp).testTag("$tag.action")) { Text(empty.actionLabel, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

// MARK: - Filter sheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeadlineFilterSheet(filters: DeadlineFiltersUi, words: Map<String, String>, onChoose: (DeadlineListChoices) -> Unit, onDone: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = PPInk.Page, modifier = Modifier.testTag("deadlineFilter")) {
        DeadlineFilterContent(filters, words, onChoose, onDone)
    }
}

/** Trade, Location, Responsible, Critical path only and Sort (iOS `DLFilterSheet`). It narrows the list and the timeline; the summary and the tabs' counts stay whole. */
@Composable
internal fun DeadlineFilterContent(filters: DeadlineFiltersUi, words: Map<String, String>, onChoose: (DeadlineListChoices) -> Unit, onDone: () -> Unit) {
    val now = filters.choices
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.deadlines_filter), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
            TextButton(onClick = onDone, modifier = Modifier.testTag("deadlineFilter.done")) { Text(stringResource(R.string.deadlines_filter_done), fontWeight = FontWeight.SemiBold) }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            FilterChoice(stringResource(R.string.deadlines_filter_trade), "deadlineFilter.trade", filters.tradeValue, filters.trades.map { it to it }) { onChoose(now.copy(trade = it)) }
            FilterChoice(stringResource(R.string.deadlines_filter_location), "deadlineFilter.location", now.location.orEmpty(), filters.locations.map { it to it }) { onChoose(now.copy(location = it)) }
            FilterChoice(stringResource(R.string.deadlines_filter_responsible), "deadlineFilter.responsible", filters.responsibleValue, filters.responsible) { onChoose(now.copy(responsible = it)) }
            PPCard(radius = 12.dp, modifier = Modifier.padding(top = 12.dp)) {
                Row(
                    Modifier.fillMaxWidth().toggleable(now.criticalOnly, role = Role.Switch) { onChoose(now.copy(criticalOnly = it)) }.padding(horizontal = 14.dp, vertical = 8.dp).testTag("deadlineFilter.criticalOnly"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(words["criticalOnly"].orEmpty(), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                    PPSwitch(checked = now.criticalOnly, onCheckedChange = null)
                }
            }
            FilterTitle(stringResource(R.string.deadlines_filter_sort))
            PPCard(radius = 12.dp) {
                filters.sorts.forEachIndexed { index, (key, label) ->
                    if (index > 0) RowDivider(start = 14.dp)
                    val on = key == filters.sort
                    Row(
                        Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton) { onChoose(now.copy(sort = key)) }.padding(horizontal = 14.dp, vertical = 13.dp).testTag("deadlineFilter.sort.$key"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                        if (on) Icon(Icons.Rounded.Check, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (filters.active) {
                TextButton(onClick = { onChoose(filters.cleared()) }, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp).testTag("deadlineFilter.clear")) {
                    Text(words["clearFilters"].orEmpty(), color = PPInk.RedText, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** `DEADLINE_NO_FILTERS`, on the tab, grouping and order the person is on. */
internal fun DeadlineFiltersUi.cleared(): DeadlineListChoices = none.copy(tab = choices.tab, grouping = choices.grouping, sort = choices.sort)

@Composable
private fun FilterTitle(text: String) = Text(
    text.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink2,
    modifier = Modifier.padding(start = 28.dp, end = 16.dp, top = 14.dp, bottom = 6.dp).spokenAsHeading(),
)

/** One choice of the sheet. A value still chosen that no deadline has any more stays listed, as the iPhone. */
@Composable
private fun FilterChoice(title: String, tag: String, chosen: String, choices: List<Pair<String, String>>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    FilterTitle(title)
    Box(Modifier.padding(horizontal = 0.dp)) {
        PPCard(onClick = { open = true }, tag = tag, radius = 12.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(choices.firstOrNull { it.first == chosen }?.second ?: chosen, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.weight(1f).testTag("$tag.value"))
                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = PPInk.Ink3)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val listed = if (choices.any { it.first == chosen }) choices else choices + (chosen to chosen)
            listed.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { open = false; onPick(value) },
                    trailingIcon = { if (value == chosen) Icon(Icons.Rounded.Check, contentDescription = null) },
                    modifier = Modifier.testTag("$tag.option.$value"),
                )
            }
        }
    }
}

// MARK: - Six week view (iOS `timelineBody`)

private val TodayLine: Color get() = Color(0xFF14A3A0)

/** One row per deadline on a shared six week scale. One outside the six weeks is listed with no bar, its day beside it. */
@Composable
internal fun DeadlineTimeline(timeline: DeadlineTimelineUi, words: Map<String, String>, onOpen: (String) -> Unit) {
    Column {
        PPCard(radius = 20.dp, tag = "deadlines.timeline", modifier = Modifier.padding(top = 4.dp)) {
            val today = words["timelineToday"].orEmpty()
            Column(
                Modifier.fillMaxWidth().semantics { contentDescription = today }.drawBehind {
                    val inset = 12.dp.toPx()
                    val x = inset + (size.width - 2 * inset) * timeline.todayAt / timeline.days
                    drawLine(TodayLine, Offset(x, 34.dp.toPx()), Offset(x, size.height), 1.5.dp.toPx())
                },
            ) {
                // The ruler keeps one size, as the iPhone's: six dates share the width of the phone.
                val small = with(LocalDensity.current) { 10.dp.toSp() }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 10.dp, bottom = 4.dp)) {
                    timeline.weeks.forEachIndexed { index, week ->
                        Text(week, fontSize = small, lineHeight = small * 1.2f, fontWeight = FontWeight.Bold, color = PPInk.Ink2, modifier = Modifier.weight(1f).testTag("deadlines.timeline.week.$index"))
                    }
                }
                timeline.rows.forEachIndexed { index, row ->
                    if (index > 0) RowDivider(start = 12.dp)
                    TimelineRow(row, timeline.days, timeline.todayAt) { onOpen(row.id) }
                }
            }
        }
        Text(words["timelineNote"].orEmpty(), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("deadlines.timeline.note"))
    }
}

@Composable
private fun TimelineRow(row: DeadlineTimelineRowUi, days: Int, todayAt: Float, onOpen: () -> Unit) {
    val ink = toneColour(row.tone).first
    val tag = "deadlines.timeline.row.${row.id}"
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 12.dp, vertical = 9.dp).testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (row.done) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = stringResource(R.string.deadlines_timeline_complete), tint = PPInk.Green, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
            } else if (row.critical) {
                Icon(Icons.Rounded.Flag, contentDescription = null, tint = PPInk.Ink, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(row.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(6.dp))
            Text(row.whenText, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.textFor(ink), modifier = Modifier.testTag("$tag.when"))
        }
        if (row.barFrom != null && row.barDays != null) {
            val track = PPInk.SlateTint
            val pale = ink.copy(alpha = 0.35f)
            val mark = PPInk.Ink
            Canvas(Modifier.padding(top = 7.dp).fillMaxWidth().height(18.dp).testTag("$tag.bar")) {
                val day = size.width / days
                val round = CornerRadius(5.dp.toPx())
                drawRoundRect(track, size = size, cornerRadius = round)
                val from = row.barFrom * day
                val wide = row.barDays * day
                drawRoundRect(pale, Offset(from, 0f), Size(wide, size.height), round)
                drawRoundRect(ink, Offset(from, 0f), Size(wide * row.progressPercent.coerceIn(0, 100) / 100f, size.height), round)
                // The line runs behind the words and over the bars.
                drawLine(TodayLine, Offset(todayAt * day, 0f), Offset(todayAt * day, size.height), 1.5.dp.toPx())
                row.dueAt?.let { at ->
                    val x = at * day
                    val half = 5.dp.toPx()
                    drawPath(Path().apply { moveTo(x, center.y - half); lineTo(x + half, center.y); lineTo(x, center.y + half); lineTo(x - half, center.y); close() }, mark)
                }
            }
        }
    }
}
