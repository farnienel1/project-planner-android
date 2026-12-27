package us.projectplanner.android.ui.pay

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.ExportedFilter
import us.projectplanner.android.data.ExportedSort
import us.projectplanner.android.data.ExportedVersion
import us.projectplanner.android.data.RunChoice
import us.projectplanner.android.data.SheetRow
import us.projectplanner.android.data.UserTimesheets
import us.projectplanner.android.data.exportedRowsShown
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedControl
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.cardRows
import us.projectplanner.android.ui.theme.PPSystem

/** What the viewer typed, picked and opened on the Exported list (iOS keeps the same while the app is open). */
internal class ExportedListUi(
    val filter: ExportedFilter = ExportedFilter(),
    /** The rows whose versions are open, by [SheetRow.key]. */
    val open: Set<String> = emptySet(),
    val onFilter: (ExportedFilter) -> Unit = {},
    val onToggle: (String) -> Unit = {},
)

@Composable
internal fun rememberExportedListUi(): ExportedListUi {
    var search by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(ExportedSort.DateNewest) }
    var run by rememberSaveable { mutableStateOf<String?>(null) }
    var open by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    return ExportedListUi(
        filter = ExportedFilter(search, sort, run),
        open = open.toSet(),
        onFilter = { search = it.search; sort = it.sort; run = it.run },
        onToggle = { key -> open = ArrayList(if (key in open) open - key else open + key) },
    )
}

private fun runTitle(row: SheetRow) = PayFormat.compactRun(row.startDayKey, row.endDayKey)

/**
 * The Exported tab (parity A66; iOS `OperativeTimesheetsView`'s Exported list, InvoicingView.swift:5010–5165): the
 * search, sort and payment run, then the rows, each with its versions and PDF. [row] draws a list row.
 */
internal fun LazyListScope.exportedList(users: UserTimesheets, ui: ExportedListUi, timeZone: String, export: TimesheetExportActions?, row: @Composable (SheetRow) -> Unit) {
    val shown = exportedRowsShown(users.exported, ui.filter, ::runTitle)
    item(key = "exported.filter") { ExportedFilterCard(ui, users.exportedRuns) }
    when {
        users.exported.isEmpty() -> item {
            PPCard { UnavailableNotice(Icons.Rounded.Inbox, stringResource(R.string.pay_empty_exported_title), "pay.users.empty", detail = stringResource(R.string.pay_empty_exported_body)) }
        }
        shown.isEmpty() -> item {
            PPCard { UnavailableNotice(Icons.Rounded.Search, stringResource(R.string.exported_none_match_title), "pay.users.exported.noMatch", detail = stringResource(R.string.exported_none_match_body)) }
        }
        else -> {
            // Over the list, which can be long: every row's PDF is off for this one reason.
            export?.options?.let { exportHeld(it.gate) }
            // Every sheet the company ever exported: only what is on the screen is drawn.
            cardRows(shown, "exported", { it.key }, tag = "pay.users.list", divider = { RowDivider(66.dp) }) { _, sheet ->
                row(sheet)
                ExportedRowActions(sheet, sheet.key in ui.open, ui.onToggle, export)
                if (sheet.key in ui.open) ExportedVersions(sheet, timeZone, users.todayKey, export)
            }
        }
    }
}

/** iOS `exportedFilterCard`: "Name or payment run", the four sorts and the payment run. */
@Composable
private fun ExportedFilterCard(ui: ExportedListUi, runs: List<RunChoice>) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    PPCard(tag = "pay.users.exported.filter") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = ui.filter.search,
                onValueChange = { ui.onFilter(ui.filter.copy(search = it)) },
                label = { Text(stringResource(R.string.exported_search)) },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                trailingIcon = if (ui.filter.search.isEmpty()) null else {
                    {
                        IconButton(onClick = { ui.onFilter(ui.filter.copy(search = "")) }, modifier = Modifier.testTag("pay.users.exported.search.clear")) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.exported_search_clear), tint = PPInk.Ink2)
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
                modifier = Modifier.fillMaxWidth().testTag("pay.users.exported.search"),
            )
            PPSegmentedControl(
                segments = ExportedSort.entries.map { PPSegment("pay.users.exported.sort.${it.name}") },
                selectedIndex = ui.filter.sort.ordinal,
                onSelect = { ui.onFilter(ui.filter.copy(sort = ExportedSort.entries[it])) },
                modifier = Modifier.fillMaxWidth(),
            ) { i, selected ->
                Text(
                    stringResource(when (ExportedSort.entries[i]) {
                        ExportedSort.FirstName -> R.string.exported_sort_first
                        ExportedSort.LastName -> R.string.exported_sort_last
                        ExportedSort.DateNewest -> R.string.exported_sort_newest
                        ExportedSort.DateOldest -> R.string.exported_sort_oldest
                    }),
                    fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = PPSystem.Label, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, autoSize = IosLineLimitShrink(13.sp, minScale = 0.5f),
                )
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { choosing = true }.heightIn(min = 48.dp)
                    .padding(horizontal = 4.dp, vertical = 6.dp).testTag("pay.users.exported.run"),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                // The largest text leaves no room for both side by side: the chosen run then goes under its label.
                val stacked = LocalDensity.current.fontScale > 1.3f
                val label = @Composable { modifier: Modifier ->
                    Text(stringResource(R.string.exported_run), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = modifier)
                }
                val value = @Composable { modifier: Modifier ->
                    Text(
                        runs.firstOrNull { it.key == ui.filter.run }?.let { PayFormat.compactRun(it.startDayKey, it.endDayKey) } ?: stringResource(R.string.exported_run_all),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.BlueText,
                        textAlign = if (stacked) TextAlign.Start else TextAlign.End, modifier = modifier.testTag("pay.users.exported.run.value"),
                    )
                }
                if (stacked) Column(Modifier.weight(1f)) { label(Modifier); value(Modifier) }
                else { label(Modifier.weight(1f)); value(Modifier.weight(1.4f)) }
                Icon(Icons.Rounded.UnfoldMore, contentDescription = null, tint = PPInk.BlueText, modifier = Modifier.size(18.dp))
            }
        }
    }
    if (choosing) RunChoiceSheet(runs, ui.filter.run, onDismiss = { choosing = false }) { ui.onFilter(ui.filter.copy(run = it)); choosing = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RunChoiceSheet(runs: List<RunChoice>, chosen: String?, onDismiss: () -> Unit, onChoose: (String?) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = BottomSheetDefaults.ContainerColor) {
        RunChoiceContent(runs, chosen, onChoose)
    }
}

/** Every payment run the rulebook says a timesheet list may show, newest first, under "All payment runs". */
@Composable
internal fun RunChoiceContent(runs: List<RunChoice>, chosen: String?, onChoose: (String?) -> Unit) {
    LazyColumn(Modifier.fillMaxWidth().testTag("pay.users.exported.runs")) {
        item {
            Text(
                stringResource(R.string.exported_run), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
            )
        }
        item { RunChoiceRow(stringResource(R.string.exported_run_all), chosen == null, "pay.users.exported.runs.all") { onChoose(null) } }
        items(runs, key = { it.key }) { run ->
            RunChoiceRow(PayFormat.compactRun(run.startDayKey, run.endDayKey), chosen == run.key, "pay.users.exported.runs.${run.key}") { onChoose(run.key) }
        }
    }
}

@Composable
private fun RunChoiceRow(text: String, chosen: Boolean, tag: String, onChoose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onChoose).heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 10.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, color = PPInk.Ink, modifier = Modifier.weight(1f))
        if (chosen) Icon(Icons.Rounded.Check, contentDescription = null, tint = PPInk.BlueText, modifier = Modifier.size(20.dp))
    }
}

/** Under an exported row: "Versions · N" on the left when the pay run has more than one, "PDF" on the right. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportedRowActions(row: SheetRow, open: Boolean, onToggle: (String) -> Unit, export: TimesheetExportActions?) {
    val count = row.versions.size
    if (count <= 1) {
        if (export != null) ExportedPdfButton(row, export)
        return
    }
    FlowRow(Modifier.fillMaxWidth().padding(start = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        val spoken = stringResource(R.string.exported_versions_spoken, count)
        val state = stringResource(if (open) R.string.exported_versions_open else R.string.exported_versions_closed)
        TextButton(
            onClick = { onToggle(row.key) },
            colors = ButtonDefaults.textButtonColors(contentColor = PPInk.Ink2),
            modifier = Modifier.heightIn(min = 48.dp).testTag("pay.users.row.${row.key}.versions").semantics { contentDescription = spoken; stateDescription = state },
        ) {
            Text(stringResource(R.string.exported_versions, count), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics {})
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.padding(start = 3.dp).size(18.dp).rotate(if (open) 90f else 0f))
        }
        if (export != null) ExportedPdfButton(row, export, Modifier)
    }
}

/** iOS `TimesheetExportedVersionsList`: every exported version, oldest first, each with its own PDF. */
@Composable
internal fun ExportedVersions(row: SheetRow, timeZone: String, todayKey: String, export: TimesheetExportActions?) {
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, bottom = 10.dp).testTag("pay.users.row.${row.key}.versionList"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.exported_versions_title, row.versions.size), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
            color = PPInk.Ink2, modifier = Modifier.semantics { heading() },
        )
        row.versions.forEach { version -> ExportedVersionRow(row, version, timeZone, todayKey, export) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportedVersionRow(row: SheetRow, version: ExportedVersion, timeZone: String, todayKey: String, export: TimesheetExportActions?) {
    val tag = "pay.users.version.${version.documentId}"
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.semantics(mergeDescendants = true) {}.testTag(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(version.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                if (version.latest) Text(
                    stringResource(R.string.exported_version_latest), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.GreenText,
                    modifier = Modifier.clip(CircleShape).background(PPInk.Green.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
            if (version.invoiceNumber.isNotBlank()) Text(version.invoiceNumber, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
            version.signedAtMs?.let {
                Text(stringResource(R.string.exported_version_signed, PayFormat.stamp(it, timeZone, todayKey)), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // A date of a version could not be read: "—", as web.
                Text(version.total ?: "—", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                version.difference?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
            }
        }
        if (export != null) {
            val spoken = stringResource(R.string.exported_version_pdf_spoken, version.label)
            TextButton(
                // The sheet itself is downloaded by its own stored id, so an earlier version's PDF is that version's.
                onClick = { export.onDownload(row.copy(documentId = version.documentId, revisionLabel = version.revisionLabel)) },
                enabled = export.options?.gate == ActionGate.Enabled && !export.ui.busy,
                colors = ButtonDefaults.textButtonColors(contentColor = PPInk.BlueText),
                contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp).testTag("$tag.pdf").semantics { contentDescription = spoken },
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.exported_version_pdf), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
}
