package us.projectplanner.android.ui.leave

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.AnnualLeaveTeamSort
import us.projectplanner.android.ui.components.IosRowChevron
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

/** What "Your team"'s controls call (iOS `teamSearch`, `teamSort`, `teamTradeFilter`). */
internal data class TeamListActions(
    val onSearch: (String) -> Unit = {},
    val onSort: (String) -> Unit = {},
    /** Null: all trades. */
    val onTrade: (String?) -> Unit = {},
)

/**
 * "Your team" (iOS `teamPeopleSection`): the search, the order, the trades, and the people the rulebook leaves
 * (`annualLeaveTeamFilter`), each with their trade and balance.
 */
internal fun LazyListScope.teamPeople(list: TeamListUi, emptyMessage: String, actions: TeamListActions, onPerson: (String) -> Unit) {
    item(key = "team.controls") { TeamListControls(list, actions) }
    if (list.balancesUnavailable) item { NoticeWithRetry("leave.people.balances", "leave.people.balancesUnavailable") }
    else if (list.balancesMissing) item { Notice(stringResource(R.string.leave_team_balances_missing), "leave.people.balancesMissing") }
    val people = list.people
    when {
        list.rulesUnavailable -> item { NoticeWithRetry("leave.people") }
        people == null -> Unit
        people.isEmpty() -> item {
            EmptyCard(if (list.teamIsEmpty) emptyMessage else stringResource(R.string.leave_team_no_match), "leave.people.empty")
        }
        else -> items(people, key = { "person." + it.id }) { TeamPerson(it) { onPerson(it.id) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamListControls(list: TeamListUi, actions: TeamListActions) {
    Column(Modifier.fillMaxWidth()) {
        // The field itself keeps the letters while the list answers. Never kept here as well: on the tab's next visit the
        // list has started again, and an old word in the box would not be what it is searched for.
        SearchField(list.query.search, stringResource(R.string.leave_team_search), "leave.searchNameOrTrade", onChange = actions.onSearch)
        FlowRow(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val sorts = listOf(
                AnnualLeaveTeamSort.FIRST_NAME to stringResource(R.string.leave_team_sort_first_name),
                AnnualLeaveTeamSort.SURNAME to stringResource(R.string.leave_team_sort_surname),
                AnnualLeaveTeamSort.TRADE to stringResource(R.string.leave_team_trade),
            )
            PickerPill(stringResource(R.string.leave_team_sort_by), sorts, list.query.sort, "leave.sortBy", actions.onSort)
            // iOS: no trade picker without a trade to pick.
            if (list.trades.isNotEmpty() || list.query.trade != null) {
                val all = "" to stringResource(R.string.leave_team_all_trades)
                PickerPill(stringResource(R.string.leave_team_trade), listOf(all) + list.trades.map { it to it }, list.query.trade.orEmpty(), "leave.trade") {
                    actions.onTrade(it.ifEmpty { null })
                }
            }
        }
    }
}

/** iOS `Picker(…).pickerStyle(.menu)`: the chosen value with a small arrow; tapping lists the others. [title] is spoken. */
@Composable
private fun PickerPill(title: String, options: List<Pair<String, String>>, chosen: String, tag: String, onChoose: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val value = options.firstOrNull { it.first == chosen }?.second ?: chosen
    Box {
        Row(
            Modifier.heightIn(min = 48.dp).clip(CircleShape).background(LeavePalette.Card).border(1.dp, LeavePalette.Line, CircleShape)
                .clickable(role = Role.Button) { open = true }
                .semantics(mergeDescendants = true) { contentDescription = "$title, $value" }
                .padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink, modifier = Modifier.spokenByItsRow().weight(1f, fill = false))
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = LeavePalette.Ink2, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (key, label) ->
                DropdownMenuItem(
                    text = { Text(label, fontWeight = if (key == chosen) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { open = false; onChoose(key) },
                    modifier = Modifier.testTag("$tag.${key.ifEmpty { "all" }}"),
                )
            }
        }
    }
}

/** iOS `teamPersonRow`: initials, name and trade, then days left out of the allowance (or the days taken), and the chevron. */
@Composable
private fun TeamPerson(person: TeamPersonRow, onClick: () -> Unit) {
    val tag = "leave.person.${person.id}"
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(LeavePalette.Card)
            .border(1.dp, LeavePalette.Line, RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        // iOS: the initials in `.subheadline` bold (15 pt), white, in a fixed 38 pt circle of `PPFamily.people.gradient`,
        // so at the largest text they end in "…" as on the iPhone. iOS's rounded design is drawn in Nunito ([PPFont.Rounded]).
        Box(Modifier.size(38.dp).clip(CircleShape).background(PPFamily.People.gradient), contentAlignment = Alignment.Center) {
            Text(
                initials(person.name), color = Color.White, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp), modifier = Modifier.testTag("$tag.initials"),
            )
        }
        Column(Modifier.weight(1f)) {
            // iOS `.body.weight(.semibold)` (17 pt), no line limit; the trade under it in `.footnote`.
            Text(
                person.name, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = 0.sp), fontWeight = FontWeight.SemiBold,
                color = LeavePalette.Ink, modifier = Modifier.testTag("$tag.name"),
            )
            Text(person.trade, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.trade"))
        }
        person.balance?.let { balance ->
            Column(Modifier.widthIn(max = 120.dp), horizontalAlignment = Alignment.End) {
                Text(
                    balance.figure, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = if (balance.over) PPInk.RedText else LeavePalette.Ink, modifier = Modifier.testTag("$tag.balance"),
                )
                Text(
                    when {
                        !balance.hasAllowance -> stringResource(R.string.leave_balance_days_taken)
                        balance.allowance != null -> stringResource(R.string.leave_team_of_left, balance.allowance)
                        else -> stringResource(R.string.leave_balance_days_left)
                    },
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink2, textAlign = TextAlign.End,
                    modifier = Modifier.testTag("$tag.balanceNote"),
                )
            }
        }
        Box(Modifier.padding(start = 11.dp).testTag("$tag.chevron")) { IosRowChevron() }
    }
}
