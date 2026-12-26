package us.projectplanner.android.ui.pay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Info
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.ExportOptions
import us.projectplanner.android.data.ExportSheet
import us.projectplanner.android.data.PayData
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SheetRow
import us.projectplanner.android.data.TimesheetExportPage
import us.projectplanner.android.data.TimesheetExportReads
import us.projectplanner.android.data.TimesheetExportSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.session.SessionDataViewModel

/**
 * Email and export, and Download PDF, on User timesheets (parity A66; iOS `OperativeTimesheetsView`,
 * InvoicingView.swift:5277–5310 and :5124–5133). These parts draw what the page's options ([TimesheetExportPage]) and the
 * last run ([TimesheetExportRunner]) say, and hand the presses on.
 */
internal data class TimesheetExportActions(
    val ui: TimesheetExportUi = TimesheetExportUi(),
    /** Null while it loads: the button is there, grey, as nothing says yet that it may be pressed. */
    val options: ExportOptions? = null,
    val includeTaxIds: Boolean = false,
    val onIncludeTaxIds: (Boolean) -> Unit = {},
    val onExport: (List<SheetRow>) -> Unit = {},
    val onDownload: (SheetRow) -> Unit = {},
    val onRebuild: (ExportSheet) -> Unit = {},
    val onDismissRebuild: () -> Unit = {},
    val onDismissUnfinished: () -> Unit = {},
)

private fun SheetRow.exportSheet() = ExportSheet(documentId, personId, name, startDayKey, endDayKey)

@HiltViewModel
class TimesheetExportViewModel @Inject constructor(
    private val runner: TimesheetExportRunner,
    private val gate: OfflineGate,
) : ViewModel() {
    private var opened: String? = null
    private var session: Session? = null
    private var source: ((CoroutineScope) -> TimesheetExportSource)? = null

    /** By [owner]. */
    val ui: StateFlow<Map<String, TimesheetExportUi>> = runner.state
    lateinit var options: StateFlow<ExportOptions?>
        private set
    val owner: String get() = opened.orEmpty()

    fun open(session: Session, shared: SessionDataViewModel) {
        val key = runner.ownerOf(session)
        if (opened == key) return
        opened = key
        this.session = session
        val engine = shared.engine
        val org = shared.organization(session)
        val listener = shared.listener
        val config = shared.platformConfigSnapshots
        source = { scope -> TimesheetExportReads(engine, org, listener, session, PayData(engine, org, listener, session, scope, platformConfig = config), config) }
        val pay = PayData(engine, org, listener, session, viewModelScope, platformConfig = config)
        options = TimesheetExportPage(engine, gate, session, pay, shared.isOnline).options.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
        runner.opened(key)
    }

    fun export(rows: List<SheetRow>, includeTaxIds: Boolean) {
        runner.export(session ?: return, rows.map { it.exportSheet() }, includeTaxIds, source ?: return)
    }

    fun download(sheet: ExportSheet, includeTaxIds: Boolean, confirmedRebuild: Boolean) {
        runner.download(session ?: return, sheet, includeTaxIds, confirmedRebuild, source ?: return)
    }

    fun taken() = runner.taken(owner)
    fun exportedShown() = runner.exportedShown(owner)
    fun dismissUnfinished() = runner.dismiss(owner)
}

/** The export parts' state for the page: the share sheet when a PDF is ready, and [onExported] after an export. */
@Composable
internal fun rememberTimesheetExport(session: Session, shared: SessionDataViewModel, onExported: () -> Unit): TimesheetExportActions {
    val vm: TimesheetExportViewModel = hiltViewModel()
    vm.open(session, shared)
    val runs by vm.ui.collectAsStateWithLifecycle()
    val options by vm.options.collectAsStateWithLifecycle()
    var includeTaxIds by rememberSaveable { mutableStateOf(false) }
    val ui = runs[vm.owner] ?: TimesheetExportUi()
    val context = LocalContext.current
    ShareOnceUnlocked(ui.share) { file ->
        vm.taken()
        TimesheetExportFiles.share(context, file)
    }
    LaunchedEffect(ui.showExported) {
        if (ui.showExported) { vm.exportedShown(); onExported() }
    }
    // The switch counts only while it is shown; the exporter asks the rule again for each person.
    val taxIds = includeTaxIds && options?.taxIdsLabel != null
    return TimesheetExportActions(
        ui = ui,
        options = options,
        includeTaxIds = taxIds,
        onIncludeTaxIds = { includeTaxIds = it },
        onExport = { rows -> vm.export(rows, taxIds) },
        onDownload = { row -> vm.download(row.exportSheet(), taxIds, confirmedRebuild = false) },
        onRebuild = { sheet -> vm.taken(); vm.download(sheet, taxIds, confirmedRebuild = true) },
        onDismissRebuild = vm::taken,
        onDismissUnfinished = vm::dismissUnfinished,
    )
}

/**
 * The last run's words, above the lists (iOS `exportMessage`), with who was left out and why; while one is sending, that it
 * is. A sheet leaves Signed off the moment it is exported and takes the button with it, before its PDF and email are out.
 * Not while [buttonSaysSo]: the button is on the page and says the same.
 */
internal fun LazyListScope.timesheetExportMessage(export: TimesheetExportActions?, buttonSaysSo: Boolean) {
    val ui = export?.ui ?: return
    if (ui.exporting && !buttonSaysSo) item {
        Text(
            stringResource(R.string.timesheet_export_sending), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("pay.users.export.sending"),
        )
    }
    ui.message?.let { message ->
        item {
            Text(
                message, style = MaterialTheme.typography.bodySmall, color = if (ui.failed) PPInk.RedText else PPInk.GreenText,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).spokenWhenItAppears().testTag("pay.users.export.message"),
            )
        }
    }
    if (ui.unfinished) item {
        TextButton(onClick = export.onDismissUnfinished, modifier = Modifier.padding(horizontal = 8.dp).testTag("pay.users.export.dismiss")) {
            Text(stringResource(R.string.timesheet_export_dismiss))
        }
    }
    ui.left.forEachIndexed { i, line ->
        item {
            Text(
                line, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).testTag("pay.users.export.left.$i"),
            )
        }
    }
}

/** Why the button or the PDFs cannot be pressed (`offlineAvailability`), under them; nothing while they can. */
internal fun LazyListScope.exportHeld(gate: ActionGate) {
    if (gate == ActionGate.Enabled) return
    item(key = "export.held") {
        ReasonOrRetry(
            (gate as? ActionGate.Disabled)?.message ?: stringResource(R.string.engine_failed), "pay.users.export.held",
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Under the Signed off list: the tax-id switch (admins), the button, and the note about the viewer's own sheet. */
internal fun LazyListScope.timesheetExportSection(rows: List<SheetRow>, export: TimesheetExportActions?) {
    export ?: return
    val options = export.options
    if (rows.isNotEmpty()) {
        options?.taxIdsLabel?.let { label ->
            item {
                PPCard(tag = "pay.users.export.taxIds.card") {
                    Row(
                        Modifier.fillMaxWidth().toggleable(export.includeTaxIds, enabled = !export.ui.busy, role = Role.Switch, onValueChange = export.onIncludeTaxIds)
                            .heightIn(min = 48.dp).padding(14.dp).testTag("pay.users.export.taxIds"),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                        PPSwitch(checked = export.includeTaxIds, onCheckedChange = null, enabled = !export.ui.busy)
                    }
                }
            }
        }
        item {
            Button(
                onClick = { export.onExport(rows) },
                enabled = options?.gate == ActionGate.Enabled && !export.ui.busy,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.BlueFill, contentColor = Color.White),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 52.dp).testTag("pay.users.export.button"),
            ) {
                Icon(Icons.Rounded.Email, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(
                    if (export.ui.exporting) stringResource(R.string.timesheet_export_sending)
                    else pluralStringResource(R.plurals.timesheet_export_button, rows.size, rows.size),
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp).testTag("pay.users.export.button.label"),
                )
            }
        }
        options?.let { exportHeld(it.gate) }
    }
    options?.ownSheetNotice?.let { notice ->
        item {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(PPInk.Card).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top,
            ) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(20.dp))
                Text(notice, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink, modifier = Modifier.testTag("pay.users.export.ownSheet"))
            }
        }
    }
}

/** An exported row's "PDF" (iOS `downloadPDFButton`). */
@Composable
internal fun ExportedPdfButton(row: SheetRow, export: TimesheetExportActions, modifier: Modifier = Modifier.fillMaxWidth()) {
    val run = PayFormat.compactRun(row.startDayKey, row.endDayKey)
    val label = if (row.revisionLabel.isBlank()) stringResource(R.string.timesheet_export_pdf_label, row.name, run)
    else stringResource(R.string.timesheet_export_pdf_label_revision, row.name, run, row.revisionLabel)
    val enabled = export.options?.gate == ActionGate.Enabled && !export.ui.busy
    Box(modifier.padding(end = 6.dp, bottom = 4.dp), contentAlignment = Alignment.CenterEnd) {
        TextButton(
            onClick = { export.onDownload(row) }, enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).testTag("pay.users.row.${row.key}.pdf").semantics { contentDescription = label },
            colors = ButtonDefaults.textButtonColors(contentColor = PPInk.BlueText),
        ) {
            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            // The whole sentence is the button's; the short word is only drawn.
            Text(
                stringResource(R.string.timesheet_export_pdf), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 6.dp).clearAndSetSemantics {},
            )
        }
    }
}

/** "Rebuild this PDF?" for an export from before signed copies were kept (`TIMESHEET_EXPORT_REBUILT_CONFIRM`). */
@Composable
internal fun TimesheetRebuildQuestion(export: TimesheetExportActions?) {
    if (LocalAppLockCovering.current) return
    val (sheet, message) = export?.ui?.rebuild ?: return
    AlertDialog(
        onDismissRequest = export.onDismissRebuild,
        title = { Text(stringResource(R.string.timesheet_export_rebuild_title)) },
        text = { Text(message, modifier = Modifier.testTag("pay.users.export.rebuild.message")) },
        confirmButton = {
            TextButton(onClick = { export.onRebuild(sheet) }, modifier = Modifier.testTag("pay.users.export.rebuild")) { Text(stringResource(R.string.timesheet_export_rebuild)) }
        },
        dismissButton = {
            TextButton(onClick = export.onDismissRebuild, modifier = Modifier.testTag("pay.users.export.rebuild.cancel")) { Text(stringResource(R.string.timesheet_export_cancel)) }
        },
    )
}
