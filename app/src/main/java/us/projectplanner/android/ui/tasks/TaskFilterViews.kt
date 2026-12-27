package us.projectplanner.android.ui.tasks

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.SwapVert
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.TaskFilterChoice
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenByItsRow

/**
 * Filters (n), the sort menu, and the active filter chips with ✕ and Clear all (iOS `TaskFilterSortBar`). [tag] is the
 * screen's prefix (`tasks` on the hub, `jobTasks` on a job's tab), as iOS `identifierPrefix`.
 */
@Composable
internal fun TaskFilterSortBar(ui: TaskFilterUi, tag: String, onShowFilters: () -> Unit, onSort: (String) -> Unit, onFilters: (TaskFilterSet) -> Unit) {
    var sorting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onShowFilters).padding(horizontal = 6.dp, vertical = 6.dp).testTag("$tag.filters"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.FilterList, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (ui.count > 0) stringResource(R.string.task_filter_button_count, ui.count) else stringResource(R.string.task_filter_button),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Blue,
                )
            }
            Spacer(Modifier.weight(1f))
            Box {
                Row(
                    Modifier.clip(CircleShape).clickable(role = Role.Button) { sorting = true }.padding(horizontal = 6.dp, vertical = 6.dp)
                        .semantics { contentDescription = ui.sortLabel }.testTag("$tag.sort"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.SwapVert, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(ui.sortLabel, style = MaterialTheme.typography.bodyMedium, color = PPInk.Blue, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.spokenByItsRow())
                }
                DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) {
                    ui.sorts.forEach { (key, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = { sorting = false; onSort(key) },
                            trailingIcon = { if (key == ui.sort) Icon(Icons.Rounded.Check, contentDescription = null) },
                            modifier = Modifier.testTag("$tag.sort.$key"),
                        )
                    }
                }
            }
        }
        if (ui.count > 0) {
            Row(
                Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                taskFilterChips(ui).forEach { chip ->
                    val name = chip.name ?: stringResource(R.string.task_filter_selected)
                    val text = chip.prefix?.let { stringResource(R.string.task_filter_chip, stringResource(it), name) } ?: name
                    val remove = stringResource(R.string.task_filter_remove, text)
                    Row(
                        Modifier.clip(CircleShape).background(PPInk.BlueTint).clickable(role = Role.Button) { onFilters(chip.clear) }
                            .semantics(mergeDescendants = true) { contentDescription = remove }
                            .padding(horizontal = 10.dp, vertical = 6.dp).testTag("$tag.chip.${chip.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.BlueText, modifier = Modifier.spokenByItsRow())
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(12.dp))
                    }
                }
                Text(
                    stringResource(R.string.task_filter_clear_all),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Blue,
                    modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { onFilters(ui.none) }.padding(6.dp).testTag("taskFilter.chips.clearAll"),
                )
            }
        }
    }
}

/** iOS `TaskFilterSheet` presented as a sheet over the list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskFilterSheetHost(ui: TaskFilterUi, onFilters: (TaskFilterSet) -> Unit, onDone: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // iOS's form sheet sits on the grey grouped background, so the white choice cards stand apart from it.
    ModalBottomSheet(onDismissRequest = onDone, sheetState = state, containerColor = PPInk.Page, modifier = Modifier.testTag("taskFilter")) {
        TaskFilterSheetContent(ui, onFilters, onDone)
    }
}

/**
 * The Filters sheet (iOS `TaskFilterSheet`): project and small works (not on a job's own tab), who assigned it, assigned
 * to, priority, due, and Clear all while a filter is on. Each choice is the rulebook's, with its count.
 */
@Composable
internal fun TaskFilterSheetContent(ui: TaskFilterUi, onFilters: (TaskFilterSet) -> Unit, onDone: () -> Unit) {
    val f = ui.filters
    fun counted(choices: List<TaskFilterChoice>) = choices.map { it.value to (it.label to it.count) }
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.task_filter_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onDone, modifier = Modifier.testTag("taskFilter.done")) {
                Text(stringResource(R.string.task_filter_done), fontWeight = FontWeight.SemiBold)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (ui.showsJobFilters) {
                CountedChoice(R.string.task_filter_project, "taskFilter.project", f.projectId, R.string.task_filter_all_projects, counted(ui.options.projects)) { onFilters(f.copy(projectId = it)) }
                CountedChoice(R.string.task_filter_small_works, "taskFilter.smallWorks", f.smallWorksId, R.string.task_filter_all_small_works, counted(ui.options.smallWorks)) { onFilters(f.copy(smallWorksId = it)) }
            }
            CountedChoice(R.string.task_filter_assigned_by, "taskFilter.creator", f.creatorKey, R.string.task_filter_anyone, counted(ui.options.creators)) { onFilters(f.copy(creatorKey = it)) }
            CountedChoice(R.string.task_filter_assigned_to, "taskFilter.assignee", f.assigneeKey, R.string.task_filter_anyone, counted(ui.assignees)) { onFilters(f.copy(assigneeKey = it)) }
            ChoiceField(R.string.task_filter_priority, "taskFilter.priority", f.priority, R.string.task_filter_any_priority, ui.priorities) { onFilters(f.copy(priority = it)) }
            ChoiceField(R.string.task_filter_due, "taskFilter.due", f.due, R.string.task_filter_any_time, ui.dues) { onFilters(f.copy(due = it)) }
            if (ui.count > 0) {
                TextButton(onClick = { onFilters(ui.none) }, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp).testTag("taskFilter.clearAll")) {
                    Text(stringResource(R.string.task_filter_clear_all), color = PPInk.RedText, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * A choice with counts: "Label (n)" each, and a remembered value that is still set but has no task in view listed as
 * "Selected (0)", never shown as the "any" choice (iOS `choicePicker`).
 */
@Composable
private fun CountedChoice(
    @StringRes title: Int,
    tag: String,
    selected: String,
    @StringRes any: Int,
    choices: List<Pair<String, Pair<String, Int>>>,
    onPick: (String) -> Unit,
) {
    val listed = choices.map { (value, labelCount) -> value to stringResource(R.string.task_filter_choice_count, labelCount.first, labelCount.second) }
    val extra = if (selected.isNotEmpty() && choices.none { it.first == selected }) listOf(selected to stringResource(R.string.task_filter_selected_none)) else emptyList()
    ChoiceField(title, tag, selected, any, extra + listed, onPick)
}

/** One section of the sheet: its title and the current choice; a tap lists the choices ("any" first). */
@Composable
private fun ChoiceField(@StringRes title: Int, tag: String, selected: String, @StringRes any: Int, choices: List<Pair<String, String>>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val anyLabel = stringResource(any)
    val current = if (selected.isEmpty()) anyLabel else choices.firstOrNull { it.first == selected }?.second ?: selected
    Text(
        stringResource(title).uppercase(),
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink2,
        modifier = Modifier.padding(start = 28.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
    )
    Box(Modifier.padding(horizontal = 16.dp)) {
        PPCard(onClick = { open = true }, tag = tag, radius = 12.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(current, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.weight(1f).testTag("$tag.value"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = PPInk.Ink3)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(anyLabel) }, onClick = { open = false; onPick("") }, modifier = Modifier.testTag("$tag.any"))
            choices.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { open = false; onPick(value) },
                    trailingIcon = { if (value == selected) Icon(Icons.Rounded.Check, contentDescription = null) },
                    modifier = Modifier.testTag("$tag.option.$value"),
                )
            }
        }
    }
}
