package us.projectplanner.android.ui.works

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.ui.components.PPInkLight
import us.projectplanner.android.R
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OwnSave
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears

/** One job in the ⚙ My list picker: its id, and what the row shows (iOS: the site name, else the job number). */
data class PickerRow(val id: String, val title: String, val jobNumber: String, val job: JsonObject) {
    companion object {
        fun from(row: JsonObject): PickerRow? {
            val job = row["job"] as? JsonObject ?: return null
            val id = job.text("id")?.takeIf { it.isNotEmpty() } ?: return null
            val number = job.text("jobNumber").orEmpty()
            val site = job.text("siteName").orEmpty()
            return PickerRow(id, site.ifEmpty { number }, number, job)
        }
    }
}

/**
 * The ⚙ My list picker while open (A38, iOS `MyWorksPickerSheet`). [rows] are `myWorksPickerRows` taken once when the
 * ⚙ was opened; [ids] start from `myWorksIds` (the whole stored list, hidden and deleted jobs' ids kept) and change only
 * through the rulebook's `myWorksPicksAfterToggle`; [toggles] are the person's own ticks, replayed on the server's list
 * when it arrives after opening (iOS `MyWorksPickerGate.ids`).
 */
data class PickerSheet(
    val kind: String,
    /** Which opening of the ⚙ this is: an answer that belongs to one closed since is not for this sheet. */
    val opened: Int = 0,
    /** False until the saved list is known (iOS `ready`): Save waits; Cancel never does. */
    val ready: Boolean = false,
    val rows: List<PickerRow> = emptyList(),
    val ids: List<String> = emptyList(),
    val toggles: List<Pair<String, Boolean>> = emptyList(),
    /** Ticks the rulebook gave no answer to: not in [ids] yet, asked for again before the rows show and before anything is saved. */
    val waiting: List<Pair<String, Boolean>> = emptyList(),
    val startsFromPrefill: Boolean = false,
    /** The chip picked: `all`, `active`, `upcoming` or `completed`. Never changes [ids]. */
    val chip: String = "all",
    val search: String = "",
    /** `worksTabCounts` of the rows. */
    val counts: Map<String, Int> = emptyMap(),
    /** `worksInTab` ids (lower-cased) per chip; `all` keeps every row. */
    val tabIds: Map<String, Set<String>> = emptyMap(),
    /** There is no row because the jobs were not read: the sheet says so instead of "none", and there is nothing to save. */
    val unread: NotRead? = null,
    /** The rows the chip and `worksListSearch` keep; null when the rules gave no answer, to these or to a tick ([waiting]). */
    val shown: List<PickerRow>? = emptyList(),
    /**
     * The rulebook's online-only message while offline, when `offlineAvailability("works.my_list")` says online only
     * (from 1.124.0 it is allowed offline, P59).
     */
    val blocked: String? = null,
    /** Save was tapped and nothing has taken the list yet: a second tap does nothing. */
    val saving: Boolean = false,
    /** Why the last Save could not be handed over at all; the sheet stays open and says it (iOS `errorMessage`). */
    val error: OwnSave? = null,
) {
    /** iOS: a row is ticked when its id is in [ids], compared lower-cased as `MyWorksPickerSheet` does. */
    fun isPicked(id: String): Boolean = ids.any { it.lowercase() == id.lowercase() }

    /** The rows the chip keeps, in order, before the search (iOS `MyWorksPickerFilter.shownJobs`). */
    fun inChip(): List<PickerRow> =
        if (chip == "all") rows else rows.filter { tabIds[chip]?.contains(it.id.lowercase()) == true }
}

/** What the picker's controls call. */
data class PickerActions(
    val onToggle: (String, Boolean) -> Unit = { _, _ -> },
    val onChip: (String) -> Unit = {},
    val onSearch: (String) -> Unit = {},
    val onSave: () -> Unit = {},
    val onCancel: () -> Unit = {},
)

/** iOS `MyWorksPickerSheet` presented as a sheet over the list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyWorksPickerSheetHost(kind: WorksKind, sheet: PickerSheet, title: String, actions: PickerActions) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = actions.onCancel, sheetState = state, modifier = Modifier.testTag("myWorksPicker")) {
        MyWorksPickerContent(kind, sheet, title, actions)
    }
}

/** The picker for one state (tests). */
@Composable
internal fun MyWorksPickerContent(kind: WorksKind, sheet: PickerSheet, title: String, actions: PickerActions = PickerActions()) {
    val projects = kind == WorksKind.Projects
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = actions.onCancel, modifier = Modifier.testTag("myWorksPicker.cancel")) {
                Text(stringResource(R.string.works_picker_cancel))
            }
            // iOS `.navigationBarTitleDisplayMode(.inline)`: the title in the middle of the bar.
            Text(
                title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).semantics { heading() }.testTag("myWorksPicker.title"), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = actions.onSave,
                enabled = sheet.ready && sheet.blocked == null && sheet.unread == null,
                modifier = Modifier.testTag("myWorksPicker.save"),
            ) { Text(stringResource(R.string.works_picker_save), fontWeight = FontWeight.SemiBold) }
        }
        // iOS `.searchable(placement: .navigationBarDrawer(displayMode: .always))`: the search field stays under the bar,
        // and the explanation, the chips and the rows scroll together in one list (iOS `List`).
        PickerSearch(projects, sheet.search, actions.onSearch)
        // Over the list, not in it as on the iPhone: Save stays in sight, so why it did not go through does too.
        sheet.error?.let { error ->
            Text(
                pickerErrorText(error),
                style = MaterialTheme.typography.bodySmall,
                color = PPInk.RedText,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("myWorksPicker.error"),
            )
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("myWorksPicker.list")) {
            item(key = "intro") {
                Text(
                    stringResource(if (projects) R.string.works_picker_intro_projects else R.string.works_picker_intro_small_works),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("myWorksPicker.intro"),
                )
            }
            when {
                !sheet.ready -> item(key = "loading") {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("myWorksPicker.loading"), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.works_my_list_loading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                sheet.startsFromPrefill -> item(key = "prefill") {
                    Text(
                        stringResource(R.string.works_picker_prefill),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("myWorksPicker.prefillNote"),
                    )
                }
            }
            sheet.blocked?.let { message ->
                item(key = "offline") {
                    Text(message, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).spokenWhenItAppears().testTag("myWorksPicker.offline"))
                }
            }
            item(key = "chips") {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "all" to R.string.works_all,
                        "active" to R.string.works_active,
                        "upcoming" to R.string.works_upcoming,
                        "completed" to R.string.works_completed,
                    ).forEach { (tab, label) ->
                        val selected = sheet.chip == tab
                        Text(
                            if (sheet.unread == null) stringResource(R.string.works_chip, stringResource(label), sheet.counts[tab] ?: 0) else stringResource(label),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            // iOS `WorksRevampFilterChip`: the card colour with a hairline when not picked, the words in ink.
                            color = if (selected) PPInkLight.Ink else PPInk.Ink,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (selected) kind.accent else PPInk.Card)
                                .border(0.5.dp, if (selected) Color.Transparent else WorksPalette.Line, CircleShape)
                                .clickable(role = Role.Tab) { actions.onChip(tab) }
                                .semantics { this.selected = selected }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                                .testTag("myWorksPicker.filter.$tab"),
                        )
                    }
                }
            }
            val shown = sheet.shown
            when {
                shown == null -> item(key = "rules") {
                    RulesUnavailableRow("myWorksPicker", modifier = Modifier.padding(16.dp))
                }
                sheet.unread != null -> item(key = "notRead") { NotReadCard(sheet.unread, "myWorksPicker") }
                shown.isEmpty() -> item(key = "empty") {
                    Text(
                        stringResource(if (projects) R.string.works_picker_none_projects else R.string.works_picker_none_small_works),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 16.dp).testTag("myWorksPicker.empty"),
                    )
                }
                else -> items(shown, key = { "row:${it.id}" }) { row ->
                    val on = sheet.isPicked(row.id)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Checkbox) { actions.onToggle(row.id, !on) }
                            .semantics { this.selected = on }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("myWorksPicker.row.${row.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = if (on) kind.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(row.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(row.jobNumber, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** A Save that was never handed over, in the words the list uses for the same answer. */
@Composable
private fun pickerErrorText(error: OwnSave): String = when (error) {
    OwnSave.RulesUnavailable -> stringResource(R.string.engine_failed)
    is OwnSave.OnlineOnly -> stringResource(R.string.works_picker_not_saved, error.message)
    is OwnSave.Failed -> stringResource(R.string.works_picker_not_saved, error.message)
    else -> stringResource(R.string.works_picker_not_saved_plain)
}

@Composable
private fun PickerSearch(projects: Boolean, query: String, onSearch: (String) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (query.isEmpty()) {
            Text(
                stringResource(if (projects) R.string.works_picker_search_projects else R.string.works_picker_search_small_works),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        BasicTextField(
            value = query,
            onValueChange = onSearch,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.fillMaxWidth().spokenField(stringResource(if (projects) R.string.works_picker_search_projects else R.string.works_picker_search_small_works), query).testTag("myWorksPicker.search"),
        )
    }
}
