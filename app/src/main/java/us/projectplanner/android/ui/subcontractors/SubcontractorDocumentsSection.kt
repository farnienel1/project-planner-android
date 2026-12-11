package us.projectplanner.android.ui.subcontractors

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.FirmDocumentRow
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.SubcontractorDocument
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.pay.claims.stripPhotoLocation
import us.projectplanner.android.ui.theme.PPColor
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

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
            if (gate == ActionGate.RulesUnavailable) {
                item { RulesUnavailableRow("$tag.gate", section.onRetry) }
            }
            val enabled = gate == ActionGate.Enabled
            docs.documents.kinds.forEach { block ->
                item(key = "$tag.${block.kind}.header") {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${block.label} · ${block.rows.size}".uppercase(),
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, color = PPInk.Ink3,
                            modifier = Modifier.weight(1f).testTag("$tag.${block.kind}.title"),
                        )
                        if (gate != ActionGate.RulesUnavailable) {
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
                            Text(docs.documents.emptyText, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink3, modifier = Modifier.padding(14.dp).testTag("$tag.${block.kind}.empty"))
                        } else block.rows.forEachIndexed { index, row ->
                            if (index > 0) RowDivider(start = 14.dp)
                            DocumentRow(row, block.kind, tag, enabled && gate != ActionGate.RulesUnavailable, section)
                        }
                    }
                }
            }
            section.state.message?.let { message ->
                item(key = "$tag.message") {
                    Text(message, style = MaterialTheme.typography.bodySmall, color = PPInk.Red, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("$tag.message"))
                }
            }
            (gate as? ActionGate.Disabled)?.let { off ->
                item(key = "$tag.offline") {
                    Text(off.message, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("$tag.offline"))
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

/** iOS colours for the rulebook's expiry state (presentation only). */
private fun expiryColour(state: String): Color = when (state) {
    "expired", "expiresToday" -> PPInk.Red
    "expiringSoon" -> PPInk.Amber
    "valid" -> PPInk.Green
    else -> PPInk.Ink3
}

@Composable
private fun DocumentRow(row: FirmDocumentRow, kind: String, tag: String, enabled: Boolean, section: DocumentsSectionUi) {
    val doc = row.document
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(start = 14.dp, end = 4.dp).testTag("$tag.row.${doc.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (doc.contentType == "application/pdf") Icons.Rounded.PictureAsPdf else Icons.Rounded.Image, null, tint = PPColor.BrandLight)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(doc.name, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, maxLines = 2)
            Text(row.expiry.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = expiryColour(row.expiry.state), modifier = Modifier.testTag("$tag.row.${doc.id}.expiry"))
        }
        Box {
            val actions = stringResource(R.string.subdocs_actions_for, doc.name)
            IconButton(onClick = { menu = true }, modifier = Modifier.testTag("$tag.row.${doc.id}.menu")) {
                Icon(Icons.Rounded.MoreVert, actions)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.subdocs_view)) }, onClick = { menu = false; section.onView(doc) }, modifier = Modifier.testTag("$tag.row.${doc.id}.view"))
                DropdownMenuItem(text = { Text(stringResource(R.string.subdocs_edit_expiry)) }, enabled = enabled, onClick = { menu = false; section.onEditExpiry(kind, doc) }, modifier = Modifier.testTag("$tag.row.${doc.id}.editExpiry"))
                DropdownMenuItem(text = { Text(stringResource(R.string.subdocs_remove), color = if (enabled) PPInk.Red else Color.Unspecified) }, enabled = enabled, onClick = { menu = false; section.onRemove(kind, doc) }, modifier = Modifier.testTag("$tag.row.${doc.id}.remove"))
            }
        }
    }
}

// MARK: - Picking files

/** What the picker says of a picked file: its display name, its size when known, and its type. */
private class PickedFacts(val name: String, val size: Long?, val type: String?)

private fun pickedFacts(context: Context, uri: Uri): PickedFacts? = try {
    val resolver = context.contentResolver
    var name: String? = null
    var size: Long? = null
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getString)
            size = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getLong)
        }
    }
    PickedFacts(name?.takeIf(String::isNotBlank) ?: "file", size?.takeIf { it >= 0 }, resolver.getType(uri))
} catch (e: Exception) {
    null
}

/**
 * Copies a picked document into [folder]; a photo loses its location tags (`stripPhotoLocation`, as the claim evidence
 * does). A file that cannot be read gives a copy that is not there: the upload's `uploadAllowed` check then refuses it
 * with the rulebook's words.
 */
private fun copyPicked(context: Context, uri: Uri, folder: File, facts: PickedFacts?): File {
    val safe = (facts?.name ?: "file").replace('/', '-').replace('\\', '-').takeLast(60)
    val file = File(folder, "subdoc-${UUID.randomUUID()}-$safe")
    try {
        context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
        if (facts?.type?.startsWith("image/") == true) stripPhotoLocation(file)
    } catch (e: Exception) {
        file.delete()
    }
    return file
}

/**
 * The file picker for Upload (iOS `fileImporter`, several files at once). Photos and PDFs are offered; `uploadAllowed`
 * decides each one. A file over the cap is refused before it is copied (the picker's size); the rest are copied and
 * the upload sheet opens.
 */
@Composable
internal fun rememberDocumentPicker(viewModel: SubcontractorsViewModel): (String, String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The kind and its label, kept while the picker is open (the activity may be recreated).
    var target by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val picked = target
        target = null
        if (picked == null || uris.isEmpty()) return@rememberLauncherForActivityResult
        val (kind, label) = picked
        scope.launch {
            val files = mutableListOf<PendingFile>()
            val refusals = mutableListOf<String>()
            for (uri in uris) {
                val facts = withContext(Dispatchers.IO) { pickedFacts(context, uri) }
                val name = facts?.name ?: "file"
                val size = facts?.size
                val refusal = if (size != null) viewModel.docs.refusalBeforeCopy(name, facts?.type, size) else null
                if (refusal != null) {
                    refusals += "$name: $refusal"
                    continue
                }
                val copy = withContext(Dispatchers.IO) { copyPicked(context, uri, viewModel.pickFolder(), facts) }
                files += PendingFile(UploadSource(copy, name, facts?.type, photo = false), name)
            }
            viewModel.docs.picked(kind, label, files, refusals)
        }
    }
    return { kind, label ->
        viewModel.docs.pickStarted()
        target = arrayListOf(kind, label)
        launcher.launch(arrayOf("application/pdf", "image/*"))
    }
}

// MARK: - Sheets

/** An optional expiry: the rulebook's label as a switch, and the day when on ("3 Mar 2027", `subcontractorDocumentExpiryDateText`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpiryField(label: String, day: String?, enabled: Boolean, viewModel: SubcontractorsViewModel, tag: String, onChange: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var shown by remember(day) { mutableStateOf<String?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(day) { shown = day?.let { viewModel.dayText(it) } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(
            checked = day != null,
            enabled = enabled,
            onCheckedChange = { on ->
                if (!on) onChange(null)
                else scope.launch {
                    val today = viewModel.organisationToday()
                    unavailable = today == null
                    if (today != null) onChange(today)
                }
            },
            modifier = Modifier.testTag("$tag.toggle"),
        )
    }
    if (unavailable) Text(stringResource(R.string.engine_failed), color = PPInk.Red, style = MaterialTheme.typography.bodySmall)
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
        // A day on the calendar: UTC midnights only, never the phone's zone (as `WeeklyReportScreen`).
        val initial = runCatching { LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
        val picker = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let { ms -> onChange(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    picking = false
                }, modifier = Modifier.testTag("$tag.day.ok")) { Text(stringResource(R.string.subdocs_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.subdocs_cancel)) } },
        ) { DatePicker(picker) }
    }
}

/** Files picked, an optional expiry for all of them, then Upload (iOS `SubcontractorDocumentUploadSheet`). */
@Composable
internal fun UploadDocumentsDialog(
    pending: PendingUpload,
    uploading: Boolean,
    expiryLabel: String,
    viewModel: SubcontractorsViewModel,
    onCancel: () -> Unit,
    onUpload: (String?) -> Unit,
) {
    var day by rememberSaveable(pending) { mutableStateOf<String?>(null) }
    val count = pending.files.size
    AlertDialog(
        onDismissRequest = { if (!uploading) onCancel() },
        modifier = Modifier.testTag("subdocs.upload"),
        title = { Text(pluralStringResource(R.plurals.subdocs_upload_title, count, count)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(pending.label.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink3)
                pending.files.forEach { file ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (file.name.lowercase().endsWith(".pdf")) Icons.Rounded.PictureAsPdf else Icons.Rounded.Image, null, tint = PPColor.BrandLight, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                    }
                }
                ExpiryField(expiryLabel, day, !uploading, viewModel, "subdocs.upload.expiry") { day = it }
                if (count > 1) Text(pluralStringResource(R.plurals.subdocs_date_applies_to_all, count, count), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3)
            }
        },
        confirmButton = {
            if (uploading) CircularProgressIndicator(Modifier.size(24.dp).testTag("subdocs.upload.busy"), strokeWidth = 2.dp)
            else TextButton(onClick = { onUpload(day) }, modifier = Modifier.testTag("subdocs.upload.confirm")) { Text(stringResource(R.string.subdocs_upload)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !uploading, modifier = Modifier.testTag("subdocs.upload.cancel")) { Text(stringResource(R.string.subdocs_cancel)) }
        },
    )
}

/** "Edit expiry": set, change or clear one document's expiry (iOS `SubcontractorDocumentExpirySheet`). */
@Composable
internal fun EditExpiryDialog(edit: ExpiryEdit, expiryLabel: String, viewModel: SubcontractorsViewModel, onCancel: () -> Unit, onSave: (String?) -> Unit) {
    var day by rememberSaveable(edit.kind, edit.document.id) { mutableStateOf(edit.document.expiresOn) }
    AlertDialog(
        onDismissRequest = { if (!edit.saving) onCancel() },
        modifier = Modifier.testTag("subdocs.editExpiry"),
        title = { Text(stringResource(R.string.subdocs_edit_expiry)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(edit.document.name, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink3)
                ExpiryField(expiryLabel, day, !edit.saving, viewModel, "subdocs.editExpiry.expiry") { day = it }
                edit.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Red, modifier = Modifier.testTag("subdocs.editExpiry.error")) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(day) }, enabled = !edit.saving, modifier = Modifier.testTag("subdocs.editExpiry.save")) { Text(stringResource(R.string.subdocs_save)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !edit.saving) { Text(stringResource(R.string.subdocs_cancel)) }
        },
    )
}
