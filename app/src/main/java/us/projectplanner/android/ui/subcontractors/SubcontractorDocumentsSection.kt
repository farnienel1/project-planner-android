package us.projectplanner.android.ui.subcontractors

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.runtime.key
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.FirmDocumentRow
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.SubcontractorDocument
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.rememberPhonePicker
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog

/** What the firm page's documents section shows and does (iOS `SubcontractorDocumentsSection`). */
class DocumentsSectionUi(
    val documents: FirmDocumentsState,
    val state: DocumentsUiState,
    /** Upload for a kind: opens the file picker (kind, label). */
    val onUpload: (String, String) -> Unit,
    val onView: (SubcontractorDocument) -> Unit,
    val onEditExpiry: (String, SubcontractorDocument) -> Unit,
    val onRemove: (String, SubcontractorDocument) -> Unit,
    val onRetry: () -> Unit,
)

/** The section's rows inside the firm page's list. Nothing for [FirmDocumentsState.Hidden]. */
internal fun LazyListScope.documentItems(section: DocumentsSectionUi, pageTag: String) {
    val tag = "$pageTag.documents"
    when (val docs = section.documents) {
        FirmDocumentsState.Hidden -> return
        FirmDocumentsState.Loading -> item { LoadingRow("$tag.loading") }
        FirmDocumentsState.RulesUnavailable -> item { RulesUnavailableRow(tag, section.onRetry) }
        is FirmDocumentsState.Ready -> {
            val gate = section.state.gate
            val mayChange = docs.mayChange
            if (mayChange && gate == ActionGate.RulesUnavailable) {
                item { RulesUnavailableRow("$tag.gate", section.onRetry) }
            }
            val enabled = gate == ActionGate.Enabled
            docs.documents.kinds.forEach { block ->
                item(key = "$tag.${block.kind}.header") {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${block.label} · ${block.rows.size}".uppercase(),
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, color = PPInk.Ink2,
                            modifier = Modifier.weight(1f).testTag("$tag.${block.kind}.title"),
                        )
                        if (mayChange && gate != ActionGate.RulesUnavailable) {
                            if (section.state.busyKind == block.kind) {
                                CircularProgressIndicator(Modifier.size(20.dp).testTag("$tag.${block.kind}.busy"), strokeWidth = 2.dp)
                            } else {
                                TextButton(
                                    onClick = { section.onUpload(block.kind, block.label) },
                                    enabled = enabled && section.state.busyKind == null,
                                    modifier = Modifier.testTag("$tag.upload.${block.kind}"),
                                ) {
                                    Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.subdocs_upload), fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
                item(key = "$tag.${block.kind}.card") {
                    PPCard(tag = "$tag.${block.kind}") {
                        if (block.rows.isEmpty()) {
                            Text(docs.documents.emptyText, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(14.dp).testTag("$tag.${block.kind}.empty"))
                        } else block.rows.forEachIndexed { index, row ->
                            if (index > 0) RowDivider(start = 14.dp)
                            DocumentRow(row, block.kind, tag, mayChange, enabled && gate != ActionGate.RulesUnavailable, section)
                        }
                    }
                }
            }
            section.state.message?.let { message ->
                item(key = "$tag.message") {
                    Text(message, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).spokenWhenItAppears().testTag("$tag.message"))
                }
            }
            (gate as? ActionGate.Disabled)?.takeIf { mayChange }?.let { off ->
                item(key = "$tag.offline") {
                    Text(off.message, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("$tag.offline"))
                }
            }
        }
    }
}

@Composable
private fun RulesUnavailableRow(tag: String, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).testTag("$tag.rulesUnavailable"), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.engine_failed), color = PPInk.Ink2, modifier = Modifier.weight(1f))
        TextButton(onClick = onRetry, modifier = Modifier.testTag("$tag.retry")) { Text(stringResource(R.string.try_again)) }
    }
}

/** iOS colours for the rulebook's expiry state (presentation only), as text variants (4.5:1; known issue #23). */
private fun expiryColour(state: String): Color = when (state) {
    "expired", "expiresToday" -> PPInk.RedText
    "expiringSoon" -> PPInk.AmberText
    "valid" -> PPInk.GreenText
    else -> PPInk.Ink2
}

@Composable
private fun DocumentRow(row: FirmDocumentRow, kind: String, tag: String, mayChange: Boolean, enabled: Boolean, section: DocumentsSectionUi) {
    val doc = row.document
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(start = 14.dp, end = 4.dp).testTag("$tag.row.${doc.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (doc.contentType == "application/pdf") Icons.Rounded.PictureAsPdf else Icons.Rounded.Image, null, tint = PPColor.Brand)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(doc.name, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(row.expiry.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = expiryColour(row.expiry.state), modifier = Modifier.testTag("$tag.row.${doc.id}.expiry"))
        }
        Box {
            val actions = stringResource(R.string.subdocs_actions_for, doc.name)
            IconButton(onClick = { menu = true }, modifier = Modifier.testTag("$tag.row.${doc.id}.menu")) {
                Icon(Icons.Rounded.MoreVert, actions)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.subdocs_view)) }, onClick = { menu = false; section.onView(doc) }, modifier = Modifier.testTag("$tag.row.${doc.id}.view"))
                if (mayChange) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.subdocs_edit_expiry)) }, enabled = enabled, onClick = { menu = false; section.onEditExpiry(kind, doc) }, modifier = Modifier.testTag("$tag.row.${doc.id}.editExpiry"))
                    DropdownMenuItem(text = { Text(stringResource(R.string.subdocs_remove), color = if (enabled) PPInk.RedText else Color.Unspecified) }, enabled = enabled, onClick = { menu = false; section.onRemove(kind, doc) }, modifier = Modifier.testTag("$tag.row.${doc.id}.remove"))
                }
            }
        }
    }
}

// MARK: - Picking files

/**
 * The file picker for Upload (iOS `fileImporter`, several files at once). Photos and PDFs are offered; `uploadAllowed`
 * decides each one. The copying runs in the view model's scope ([SubcontractorsViewModel.adoptPicked]), so it outlives
 * the screen.
 */
@Composable
internal fun rememberDocumentPicker(viewModel: SubcontractorsViewModel): (String, String) -> Unit {
    // Files already waiting on the upload sheet when Android closed the app (known issue #810).
    val unreadable = stringResource(R.string.pay_claims_file_unreadable)
    KeepFilledForm(now = viewModel.docs::filled, reopen = { viewModel.docs.reopen(it, unreadable) })
    // The kind and its label, kept while the picker is open (the activity may be recreated).
    var target by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val launcher = rememberPhonePicker(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val picked = target
        target = null
        if (picked == null || uris.isEmpty()) return@rememberPhonePicker
        val (kind, label) = picked
        viewModel.adoptPicked(kind, label, uris)
    }
    return { kind, label ->
        viewModel.docs.pickStarted()
        target = arrayListOf(kind, label)
        launcher.launch(arrayOf("application/pdf", "image/*"))
    }
}

// MARK: - Sheets

/**
 * The two answers the expiry field asks for: today on the organisation's calendar and a day's words ("3 Mar 2027").
 * [SubcontractorsViewModel] in the app (the rulebook's `dayKeyInOrganizationZone` and
 * `subcontractorDocumentExpiryDateText`); canned answers in the screen tests. Null means no rulebook answer.
 */
interface ExpiryDays {
    suspend fun organisationToday(): String?
    suspend fun dayText(dayKey: String): String?
}

/** An optional expiry: the rulebook's label as a switch, and the day when on ("3 Mar 2027", `subcontractorDocumentExpiryDateText`). */
@Composable
private fun ExpiryField(label: String, day: String?, enabled: Boolean, viewModel: ExpiryDays, tag: String, onChange: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var shown by remember(day) { mutableStateOf<String?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(day) { shown = day?.let { viewModel.dayText(it) } }
    // One switch named by its label (as iOS `Toggle(label, isOn:)`): TalkBack reads "Expiry date (optional), Switch, off",
    // and the whole row is the tap target.
    Row(
        // At least 48 dp tall: the switch without its own click no longer reserves Material's touch area.
        Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = day != null,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { on ->
                    if (!on) onChange(null)
                    else scope.launch {
                        val today = viewModel.organisationToday()
                        unavailable = today == null
                        if (today != null) onChange(today)
                    }
                },
            )
            .testTag("$tag.toggle"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        PPSwitch(checked = day != null, enabled = enabled, onCheckedChange = null)
    }
    if (unavailable) Text(stringResource(R.string.engine_failed), color = PPInk.RedText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.spokenWhenItAppears())
    if (day != null) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled) { picking = true }.padding(vertical = 10.dp).testTag("$tag.day"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.subdocs_expiry_date), color = PPInk.Ink2, modifier = Modifier.weight(1f))
            Text(shown ?: "", color = PPInk.Ink, fontWeight = FontWeight.SemiBold)
        }
    }
    if (picking && day != null) {
        // The organisation's calendar (known issue #135; iOS `SubcontractorDocumentsSection.swift` :276/:345 sets its
        // zone). Day keys go in and come out as they are, never through the phone's zone.
        OrganizationDayPickerDialog(
            initialKey = day,
            okText = stringResource(R.string.subdocs_ok),
            cancelText = stringResource(R.string.subdocs_cancel),
            onDismiss = { picking = false },
            onPicked = { key ->
                onChange(key)
                picking = false
            },
            okTag = "$tag.day.ok",
            tag = "$tag.day.calendar",
        )
    }
}

/**
 * Files picked, an optional expiry for all of them ([onDay]), then Upload (iOS `SubcontractorDocumentUploadSheet`). The day is kept
 * with the files ([PendingUpload]): they come back with it after Android ended the app (known issue #810), others never get it (#1542).
 */
@Composable
internal fun UploadDocumentsDialog(
    pending: PendingUpload,
    uploading: Boolean,
    expiryLabel: String,
    viewModel: ExpiryDays,
    onCancel: () -> Unit,
    onDay: (String?) -> Unit,
    onUpload: (String?) -> Unit,
) = key(pending.kind, pending.files.map { it.source.file.path }) {
    val count = pending.files.size
    AlertDialog(
        onDismissRequest = { if (!uploading) onCancel() },
        modifier = Modifier.testTag("subdocs.upload"),
        title = { Text(pluralStringResource(R.plurals.subdocs_upload_title, count, count)) },
        text = {
            // iOS's sheet scrolls: with many files, or in large text, the expiry switch is still reached.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(pending.label.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
                pending.files.forEach { file ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (file.name.lowercase().endsWith(".pdf")) Icons.Rounded.PictureAsPdf else Icons.Rounded.Image, null, tint = PPColor.Brand, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                ExpiryField(expiryLabel, pending.expiresOn, !uploading, viewModel, "subdocs.upload.expiry", onDay)
                if (count > 1) Text(pluralStringResource(R.plurals.subdocs_date_applies_to_all, count, count), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
        },
        confirmButton = {
            if (uploading) CircularProgressIndicator(Modifier.size(24.dp).testTag("subdocs.upload.busy"), strokeWidth = 2.dp)
            else TextButton(onClick = { onUpload(pending.expiresOn) }, modifier = Modifier.testTag("subdocs.upload.confirm")) { Text(stringResource(R.string.subdocs_upload)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !uploading, modifier = Modifier.testTag("subdocs.upload.cancel")) { Text(stringResource(R.string.subdocs_cancel)) }
        },
    )
}

/**
 * "Edit expiry": set, change or clear one document's expiry (iOS `SubcontractorDocumentExpirySheet`). What is set is kept under
 * its document and the date it had, so after Android ended the app it is never another one's, nor over a newer date (known issue #1542).
 */
@Composable
internal fun EditExpiryDialog(edit: ExpiryEdit, expiryLabel: String, viewModel: ExpiryDays, onCancel: () -> Unit, onSave: (String?) -> Unit) =
    key(edit.kind, edit.document.id, edit.document.expiresOn) {
    var day by rememberSaveable { mutableStateOf(edit.document.expiresOn) }
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("subdocs.editExpiry"),
        title = { Text(stringResource(R.string.subdocs_edit_expiry)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(edit.document.name, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                ExpiryField(expiryLabel, day, !edit.saving, viewModel, "subdocs.editExpiry.expiry") { day = it }
                edit.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("subdocs.editExpiry.error")) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(day) }, enabled = !edit.saving, modifier = Modifier.testTag("subdocs.editExpiry.save")) { Text(stringResource(R.string.subdocs_save)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("subdocs.editExpiry.cancel")) { Text(stringResource(R.string.subdocs_cancel)) }
        },
    )
}
