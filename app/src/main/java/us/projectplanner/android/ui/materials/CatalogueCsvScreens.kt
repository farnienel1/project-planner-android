package us.projectplanner.android.ui.materials

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.io.File

/**
 * The catalogue CSV's own FileProvider (manifest authority `{applicationId}.cataloguefiles`), reading only
 * `cache/catalogue` (`res/xml/catalogue_file_paths.xml`): the downloaded CSV handed to the share sheet. A sibling of the
 * viewers' `ViewerFileProvider`, so neither's files are swept by the other. No storage permission is needed.
 */
class CatalogueFileProvider : FileProvider(R.xml.catalogue_file_paths)

/**
 * Writes a download as `cache/catalogue/{fileName}` (the one file there; an earlier download is removed) and returns its
 * content link (`{applicationId}.cataloguefiles`). Holds only the application (the view model keeps it), never a screen.
 * Runs off the main thread ([CatalogueCsvController] calls it on its IO dispatcher).
 */
internal class CatalogueFiles(private val app: Context) : CsvFiles {
    override fun write(fileName: String, text: String): String {
        val dir = File(app.cacheDir, "catalogue").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, fileName)
        file.writeText(text, Charsets.UTF_8)
        return FileProvider.getUriForFile(app, "${app.packageName}.cataloguefiles", file).toString()
    }
}

/** iOS `MaterialTemplateShareSheet`: the written file handed to the system share sheet, read only. */
private fun openShareSheet(context: Context, shared: CsvShared) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/csv")
        .putExtra(Intent.EXTRA_STREAM, Uri.parse(shared.uri))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (_: ActivityNotFoundException) {
        // No app can take it: nothing happens, as iOS's share sheet with no targets.
    }
}

/** A file the system picker returned: its display name and at most `limit` bytes, read through the content resolver. */
internal class PickedCsv(private val context: Context, private val uri: Uri) : CsvSource {
    override val name: String? by lazy {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    override fun read(limit: Long): ByteArray {
        val stream = context.contentResolver.openInputStream(uri) ?: error("no stream for the picked file")
        return stream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (total < limit) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total).toInt())
                if (n < 0) break
                out.write(buffer, 0, n)
                total += n
            }
            out.toByteArray()
        }
    }
}

/**
 * The types the picker offers (iOS `allowedContentTypes: [.commaSeparatedText]`). Phones name CSV files several ways;
 * whatever is picked, `materialCatalogueCsvFileError` refuses a name that is not `.csv`.
 */
private val CSV_TYPES = arrayOf("text/csv", "text/comma-separated-values", "application/csv", "text/plain", "application/vnd.ms-excel")

@Composable
fun CatalogueCsvScreen(session: Session, shared: SessionDataViewModel, viewModel: CatalogueCsvViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val c = viewModel.controller
    val catalogue by viewModel.catalogue.collectAsStateWithLifecycle()
    val alert by c.alert.collectAsState()
    val preview by c.preview.collectAsState()
    val busy by c.busy.collectAsState()
    val context = LocalContext.current
    // Each finished download is shared by the screen showing now; the view model keeps no screen.
    LaunchedEffect(c) { c.share.collect { openShareSheet(context, it) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) c.picked(PickedCsv(context.applicationContext, uri))
    }
    CatalogueCsvContent(
        catalogueReady = catalogue != null,
        busy = busy,
        preview = preview,
        alert = alert,
        onBack = onBack,
        onDownload = c::askDownload,
        onConfirmDownload = c::download,
        onUpload = { picker.launch(CSV_TYPES) },
        onClosePreview = c::closePreview,
        onDismissAlert = c::dismissAlert,
        onRetry = c::retryAlert,
    )
}

/**
 * iOS `MaterialCatalogueBulkImportView` without its third step: the info banner, Step 1 (Download Material Catalogue,
 * Download blank template, each after the CSV warning) and Step 2 (pick a CSV: read and checked by the rulebook, then
 * shown). "Replace entire catalogue" and saving an upload are not offered until the batch writer is in (wave 4 slice 2;
 * known issue #68). Nothing on this page writes.
 */
@Composable
internal fun CatalogueCsvContent(
    catalogueReady: Boolean,
    busy: Boolean,
    preview: CsvPreview?,
    alert: CsvAlert?,
    onBack: () -> Unit,
    onDownload: (CsvDownload) -> Unit,
    onConfirmDownload: (CsvDownload) -> Unit,
    onUpload: () -> Unit,
    onClosePreview: () -> Unit,
    onDismissAlert: () -> Unit,
    onRetry: () -> Unit,
) {
    PPPage(title = stringResource(R.string.catalogue_csv_title), tag = "catalogueCsv", onBack = onBack, inlineTitle = true) {
        item { InfoBanner() }
        item { Step(stringResource(R.string.catalogue_csv_step_download)) }
        item {
            DownloadCard(
                title = stringResource(R.string.catalogue_csv_download),
                detail = stringResource(R.string.catalogue_csv_download_detail),
                primary = true,
                enabled = !busy && catalogueReady,
                tag = "catalogueCsv.download",
            ) { onDownload(CsvDownload.Catalogue) }
        }
        item {
            DownloadCard(
                title = stringResource(R.string.catalogue_csv_template),
                detail = stringResource(R.string.catalogue_csv_template_detail),
                primary = false,
                enabled = !busy,
                tag = "catalogueCsv.template",
            ) { onDownload(CsvDownload.Template) }
        }
        item { Step(stringResource(R.string.catalogue_csv_step_upload)) }
        item { UploadZone(enabled = !busy, onUpload) }
        preview?.let { p -> item { PreviewCard(p, onClosePreview) } }
        item {
            Text(
                stringResource(R.string.catalogue_csv_footer), fontSize = 11.sp, color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            )
        }
    }
    alert?.let { CsvAlertDialog(it, onConfirmDownload, onDismissAlert, onRetry) }
}

@Composable
private fun InfoBanner() {
    Row(
        Modifier.padding(horizontal = 16.dp).padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(MaterialsTheme.PrimaryTint).padding(12.dp).testTag("catalogueCsv.info"),
    ) {
        Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialsTheme.Primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(9.dp))
        Column {
            Text(stringResource(R.string.catalogue_csv_info), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.textFor(MaterialsTheme.Primary))
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.catalogue_csv_info_matching), fontSize = 11.sp, color = PPInk.textFor(MaterialsTheme.Primary))
        }
    }
}

@Composable
private fun Step(text: String) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun DownloadCard(title: String, detail: String, primary: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape)
            .background(if (primary) MaterialsTheme.Primary else PPInk.Card)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(if (primary) 16.dp else 14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (primary) Icons.Rounded.Download else Icons.Rounded.Description, contentDescription = null,
            tint = if (primary) Color.White else MaterialsTheme.Primary, modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, fontSize = if (primary) 14.sp else 13.sp, fontWeight = FontWeight.SemiBold, color = if (primary) Color.White else PPInk.Ink)
            Text(detail, fontSize = 11.sp, color = if (primary) Color.White.copy(alpha = 0.9f) else PPInk.Ink2)
        }
    }
}

@Composable
private fun UploadZone(enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .border(1.8.dp, MaterialsTheme.Primary.copy(alpha = 0.45f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 22.dp).testTag("catalogueCsv.upload"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = MaterialsTheme.Primary, modifier = Modifier.size(26.dp))
        Text(stringResource(R.string.catalogue_csv_upload_title), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.Center)
        Text(stringResource(R.string.catalogue_csv_browse), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.Primary)
        Text(stringResource(R.string.catalogue_csv_upload_detail), fontSize = 11.sp, color = PPInk.Ink2, textAlign = TextAlign.Center)
    }
}

/** What the picked file holds, from the rulebook's parse; nothing is saved. */
@Composable
private fun PreviewCard(preview: CsvPreview, onDone: () -> Unit) {
    PPCard(tag = "catalogueCsv.preview") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preview.fileName.isNotEmpty()) {
                Text(preview.fileName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("catalogueCsv.preview.file"))
            }
            Count(stringResource(R.string.catalogue_csv_rows_ready), preview.rows, MaterialsTheme.Success, "catalogueCsv.preview.rows")
            Count(stringResource(R.string.catalogue_csv_rows_refused), preview.errors.size, PPInk.Red, "catalogueCsv.preview.refused")
            Count(stringResource(R.string.catalogue_csv_duplicates), preview.duplicates, PPInk.Amber, "catalogueCsv.preview.duplicates")
            if (preview.errors.isNotEmpty()) {
                Text(stringResource(R.string.catalogue_csv_row_errors), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.padding(top = 4.dp))
                // iOS shows the first 8 refused rows, then "…and N more".
                val shown = preview.errors.take(CatalogueCsvController.ERRORS_SHOWN).joinToString("\n")
                val more = preview.errors.size - CatalogueCsvController.ERRORS_SHOWN
                Text(shown, fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.testTag("catalogueCsv.preview.errors"))
                if (more > 0) Text(stringResource(R.string.catalogue_csv_more_errors, more), fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.testTag("catalogueCsv.preview.more"))
            }
            Text(stringResource(R.string.catalogue_csv_not_saved), fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.testTag("catalogueCsv.preview.notSaved"))
            Button(
                onClick = onDone,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialsTheme.Primary),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("catalogueCsv.preview.done"),
            ) { Text(stringResource(R.string.catalogue_csv_done), fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun Count(label: String, value: Int, tint: Color, tag: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PPInk.Page).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = PPInk.Ink2, modifier = Modifier.weight(1f))
        Text("$value", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(tint), modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun CsvAlertDialog(alert: CsvAlert, onConfirmDownload: (CsvDownload) -> Unit, onDismiss: () -> Unit, onRetry: () -> Unit) {
    when (alert) {
        is CsvAlert.DownloadWarning -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.catalogue_csv_warning_title)) },
            text = { Text(stringResource(R.string.catalogue_csv_warning), modifier = Modifier.testTag("catalogueCsv.warning")) },
            confirmButton = {
                TextButton(onClick = { onConfirmDownload(alert.kind) }, modifier = Modifier.testTag("catalogueCsv.warning.download")) {
                    Text(stringResource(R.string.catalogue_csv_download_button))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("catalogueCsv.warning.cancel")) { Text(stringResource(R.string.catalogue_cancel)) }
            },
        )
        is CsvAlert.ImportError -> ImportError(alert.message, onDismiss)
        CsvAlert.CannotRead -> ImportError(stringResource(R.string.catalogue_csv_cannot_access), onDismiss)
        CsvAlert.NoRows -> ImportError(stringResource(R.string.catalogue_csv_no_rows), onDismiss)
        is CsvAlert.RulesUnavailable -> AlertDialog(
            onDismissRequest = onDismiss,
            text = { Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("catalogueCsv.rulesUnavailable")) },
            confirmButton = { TextButton(onClick = onRetry, modifier = Modifier.testTag("catalogueCsv.retry")) { Text(stringResource(R.string.try_again)) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.catalogue_cancel)) } },
        )
    }
}

/** iOS "Import error" (OK). */
@Composable
private fun ImportError(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.catalogue_csv_import_error)) },
        text = { Text(message, modifier = Modifier.testTag("catalogueCsv.importError")) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("catalogueCsv.importError.ok")) { Text(stringResource(R.string.catalogue_ok)) } },
    )
}
