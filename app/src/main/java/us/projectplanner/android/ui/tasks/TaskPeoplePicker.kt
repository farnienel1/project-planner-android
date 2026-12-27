package us.projectplanner.android.ui.tasks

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.CardLook
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.cardRows
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenFor

// Who a task is for (iOS `assigneePickerRow` and `TaskPeoplePickerSheet`): one line on the form that opens the list of people.

/** The people of [this] who are on the task, by name. */
private fun List<PersonChoice>.on(picked: List<String>): List<PersonChoice> =
    filter { person -> picked.any { it.equals(person.id, ignoreCase = true) } }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

/**
 * "Assign to" on the form: the line that opens the list, with how many are on the task (iOS `assigneePickerRow`), then
 * everybody who is, each with a cross to take them off (iOS `EditProjectTaskView`).
 */
@Composable
internal fun AssigneesCard(ui: TaskFormUi, onOpen: () -> Unit, onTogglePerson: (manager: Boolean, id: String) -> Unit) {
    val managers = ui.managers.on(ui.draft.managerIds)
    val operatives = ui.operatives.on(ui.draft.operativeIds)
    PPCard(radius = 16.dp, tag = "taskForm.assignees") {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !ui.busy, role = Role.Button, onClick = onOpen).padding(14.dp).testTag("taskForm.people.open"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(PPInk.BlueTint), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.GroupAdd, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.task_edit_people), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(
                    if (managers.isEmpty() && operatives.isEmpty()) stringResource(R.string.task_edit_people_none)
                    else stringResource(R.string.task_edit_people_count, managers.size, operatives.size),
                    fontSize = 12.sp, color = PPInk.Ink2,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3)
        }
        PickedRows(managers, "taskForm.picked.manager", enabled = !ui.busy) { onTogglePerson(true, it) }
        PickedRows(operatives, "taskForm.picked.operative", enabled = !ui.busy) { onTogglePerson(false, it) }
    }
}

@Composable
private fun PickedRows(people: List<PersonChoice>, tag: String, enabled: Boolean, onRemove: (String) -> Unit) = people.forEachIndexed { index, person ->
    RowDivider(start = 14.dp)
    Row(Modifier.fillMaxWidth().padding(start = 14.dp).testTag("$tag.$index"), verticalAlignment = Alignment.CenterVertically) {
        Text(person.name, fontSize = 14.sp, color = PPInk.Ink, autoSize = WholeWordsAutoSize(14.sp, minScale = 1f, lines = Int.MAX_VALUE), modifier = Modifier.weight(1f))
        IconButton(onClick = { onRemove(person.id) }, enabled = enabled, modifier = Modifier.testTag("$tag.$index.remove")) {
            Icon(Icons.Rounded.Close, contentDescription = spokenFor(stringResource(R.string.task_edit_remove_item), person.name), tint = PPInk.RedText)
        }
    }
}

/**
 * The list of people as a page over the form (iOS `TaskPeoplePickerSheet`): who is chosen, the search, the Trade filter,
 * then Managers and Operatives with a box to tick. Done and back both keep what is ticked, as on the iPhone.
 */
@Composable
internal fun TaskPeopleContent(ui: TaskFormUi, onTogglePerson: (manager: Boolean, id: String) -> Unit, onDone: () -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var trade by rememberSaveable { mutableStateOf<String?>(null) }
    val trades = remember(ui.managers, ui.operatives) { tradeChoices(ui.managers + ui.operatives) }
    val draft = ui.draft
    PPPage(
        plainBar = true,
        title = stringResource(R.string.task_edit_people),
        tag = "taskPeople",
        onBack = null,
        inlineTitle = true,
        barStays = true,
        actions = {
            TextButton(onClick = onDone, modifier = Modifier.testTag("taskPeople.done")) {
                Text(stringResource(R.string.task_edit_people_done), color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        },
    ) {
        item {
            PPCard(Modifier.padding(top = 8.dp), radius = 16.dp, tag = "taskPeople.chosen") {
                ChosenChips(ui.managers.on(draft.managerIds), ui.operatives.on(draft.operativeIds), onTogglePerson)
            }
        }
        item {
            PPCard(radius = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        FormField(search, stringResource(R.string.task_edit_search_people), null, "taskForm.people.search", singleLine = true, onChange = { search = it })
                    }
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }, modifier = Modifier.testTag("taskForm.people.search.clear")) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.task_edit_clear_search), tint = PPInk.Ink2)
                        }
                    }
                }
            }
        }
        if (trades.isNotEmpty()) item { PPCard(radius = 16.dp) { TradeFilter(trade, trades) { trade = it } } }
        if ((ui.managers + ui.operatives).none { it.matches(search, trade) }) item {
            Text(
                stringResource(R.string.task_edit_no_one_matches), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp).testTag("taskForm.people.none"),
            )
        }
        peopleGroup(R.string.task_edit_managers, ui.managers.shownFor(search, trade, draft.managerIds), draft.managerIds, "taskForm.manager") { onTogglePerson(true, it) }
        peopleGroup(R.string.task_edit_operatives, ui.operatives.shownFor(search, trade, draft.operativeIds), draft.operativeIds, "taskForm.operative") { onTogglePerson(false, it) }
    }
}

/** iOS `selectedChipsSection`: everybody on the task with a cross to take them off, or what the boxes below are for. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChosenChips(managers: List<PersonChoice>, operatives: List<PersonChoice>, onTogglePerson: (manager: Boolean, id: String) -> Unit) {
    if (managers.isEmpty() && operatives.isEmpty()) {
        Text(stringResource(R.string.task_edit_people_hint), fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.padding(14.dp).testTag("taskPeople.hint"))
        return
    }
    FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        managers.forEachIndexed { index, person -> ChosenChip(person, "taskPeople.chosen.manager.$index") { onTogglePerson(true, person.id) } }
        operatives.forEachIndexed { index, person -> ChosenChip(person, "taskPeople.chosen.operative.$index") { onTogglePerson(false, person.id) } }
    }
}

@Composable
private fun ChosenChip(person: PersonChoice, tag: String, onRemove: () -> Unit) {
    // 48 dp to touch, the iPhone's small capsule to look at.
    Box(
        Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = stringResource(R.string.task_edit_remove_item), onClick = onRemove).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.clip(CircleShape).background(PPInk.BlueTint).border(0.5.dp, PPInk.Line, CircleShape).padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                person.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink,
                autoSize = WholeWordsAutoSize(12.sp, minScale = 1f, lines = Int.MAX_VALUE), modifier = Modifier.weight(1f, fill = false),
            )
            Icon(Icons.Rounded.Close, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(14.dp))
        }
    }
}

/** "Trade" and the trade chosen; a tap lists the trades of the people offered (iOS `tradeFilterCard`). */
@Composable
private fun TradeFilter(trade: String?, trades: List<String>, onTrade: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val all = stringResource(R.string.task_edit_all_trades)
    Box {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { open = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("taskForm.people.trade"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.task_edit_trade), fontSize = 12.sp, color = PPInk.Ink2)
                Text(trade ?: all, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            }
            Icon(Icons.Rounded.UnfoldMore, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (listOf<String?>(null) + trades).forEachIndexed { index, choice ->
                DropdownMenuItem(
                    text = { Text(choice ?: all) },
                    onClick = { open = false; onTrade(choice) },
                    modifier = Modifier.testTag("taskForm.people.trade.$index"),
                )
            }
        }
    }
}

/** "MANAGERS" with how many are shown (iOS `pickerSectionHeader`), then a row for each, drawn as it comes into sight. */
private fun LazyListScope.peopleGroup(title: Int, people: List<PersonChoice>, picked: List<String>, tag: String, onToggle: (String) -> Unit) {
    item(key = "$tag.heading") {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp).testTag("$tag.heading"),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(title).uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
                modifier = Modifier.weight(1f).spokenAsHeading(),
            )
            Text("${people.size}", style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2)
        }
    }
    cardRows(people, tag, { it.id }, CardLook(radius = 16.dp), divider = { RowDivider(start = 50.dp) }) { index, person ->
        PersonRow(person, picked.any { it.equals(person.id, ignoreCase = true) }, "$tag.$index") { onToggle(person.id) }
    }
}

/** iOS `managerRow` / `operativeRow`: the tick box, the name, and "trade · email" under it. */
@Composable
private fun PersonRow(person: PersonChoice, on: Boolean, tag: String, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Checkbox) { onToggle() }.padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (on) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
            contentDescription = null, tint = if (on) PPInk.Blue else PPInk.Ink3, modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // A surname wider than the line at the largest text is drawn smaller, never split.
            Text(
                person.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink,
                autoSize = WholeWordsAutoSize(14.sp, minScale = 1f, lines = Int.MAX_VALUE),
            )
            val detail = person.detail()
            if (detail.isNotEmpty()) Text(detail, fontSize = 12.sp, color = PPInk.Ink2)
        }
    }
}
