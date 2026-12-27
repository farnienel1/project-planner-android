package us.projectplanner.android.ui.materials

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.UploadFile
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.CatalogueStopReason
import us.projectplanner.android.data.CatalogueUploadCounts
import us.projectplanner.android.data.CatalogueUploadMode
import us.projectplanner.android.data.CatalogueUploadOutcome
import us.projectplanner.android.data.CatalogueUploadPhase
import us.projectplanner.android.data.CatalogueUploadProgress
import us.projectplanner.android.data.CatalogueUploadRunner
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.dashedEdge
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.rememberPhonePicker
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

    override fun read(limit: Long, moreCame: () -> Unit): ByteArray {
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
                moreCame()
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
    val manage by viewModel.manage.collectAsStateWithLifecycle()
    val limit by viewModel.limit.collectAsStateWithLifecycle()
    val alert by c.alert.collectAsState()
    val busy by c.busy.collectAsState()
    val run by c.upload.collectAsState()
    val context = LocalContext.current
    // Each finished download is shared by the screen showing now; the view model keeps no screen. One finished while the app
    // is locked stays there, as [ShareOnceUnlocked]'s do.
    val covering = LocalAppLockCovering.current
    LaunchedEffect(c, covering) { if (!covering) c.share.collect { openShareSheet(context, it) } }
    // Which button the picker was opened by, for a file that arrives after Android closed the app (known issue #810).
    KeepFilledForm(now = { c.mode.name }, reopen = { name -> CatalogueUploadMode.entries.firstOrNull { it.name == name }?.let { c.mode = it } })
    val picker = rememberPhonePicker(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) c.picked(PickedCsv(context.applicationContext, uri))
    }
    CatalogueCsvContent(
        catalogueReady = catalogue != null,
        busy = busy,
        manage = manage,
        limit = limit,
        // The app's one upload, shown only to who started it, in that company.
        upload = run?.takeIf { it.isOf(session) },
        alert = alert,
        onBack = onBack,
        onDownload = c::askDownload,
        onConfirmDownload = c::download,
        onUpload = {
            c.chooseUpdate()
            picker.launch(CSV_TYPES)
        },
        onReplace = c::askReplace,
        onConfirmReplace = {
            c.confirmReplace()
            picker.launch(CSV_TYPES)
        },
        onImportOtherRows = c::importOtherRows,
        onCancelRowErrors = c::cancelRowErrors,
        onCloseResult = c::closeResult,
        onRetryUpload = c::retryUpload,
        onRetryManage = viewModel::retryManage,
        onDismissAlert = c::dismissAlert,
        onRetry = c::retryAlert,
        replaceShown = c.replaceShown,
    )
}

/**
 * iOS `MaterialCatalogueBulkImportView`: the info banner, Step 1 (Download Material Catalogue, Download blank template,
 * each after the CSV warning), Step 2 (upload the updated catalogue) and Step 3 (Replace entire catalogue, asked first),
 * then the row errors alert, the progress overlay and the result. Steps 2 and 3 are for people
 * `canManageMaterialCatalogue` allows, online only ([manage]); Step 3 only when [replaceShown]
 * ([CatalogueUploadFlags.REPLACE_ENTIRE_CATALOGUE], on since rulebook 1.127.0). While an upload runs every button waits
 * (iOS `isBusy`); Back leaves the page, and the run, which is the app's, goes on (known issue #201 (a)).
 */
@Composable
internal fun CatalogueCsvContent(
    catalogueReady: Boolean,
    busy: Boolean,
    manage: CatalogueManage,
    limit: CsvLimit,
    upload: CatalogueUploadRunner.Run?,
    alert: CsvAlert?,
    onBack: () -> Unit,
    onDownload: (CsvDownload) -> Unit,
    onConfirmDownload: (CsvDownload) -> Unit,
    onUpload: () -> Unit,
    onReplace: () -> Unit,
    onConfirmReplace: () -> Unit,
    onImportOtherRows: () -> Unit,
    onCancelRowErrors: () -> Unit,
    onCloseResult: () -> Unit,
    onRetryUpload: () -> Unit,
    onRetryManage: () -> Unit,
    onDismissAlert: () -> Unit,
    onRetry: () -> Unit,
    replaceShown: Boolean = CatalogueUploadFlags.REPLACE_ENTIRE_CATALOGUE,
) {
    val running = upload is CatalogueUploadRunner.Run.Running
    // iOS disables Close while it runs (`.interactiveDismissDisabled(isBusy)`). Android lets Back leave the page
    // (known issue #201 (a)): the run is the app's, so it goes on, and the overlay is back when the page is opened again.
    // Without this a dropped connection (each batch waits for the server) would hold the person on the page.
    BackHandler(enabled = running) { onBack() }
    val idle = !busy && !running
    val allowed = manage as? CatalogueManage.Allowed
    val uploadEnabled = idle && allowed != null && allowed.blocked == null
    val limitText = (limit as? CsvLimit.Text)?.value
    PPPage(plainBar = true, title = stringResource(R.string.catalogue_csv_title), tag = "catalogueCsv", onBack = onBack, inlineTitle = true) {
        item { InfoBanner() }
        item { Step(stringResource(R.string.catalogue_csv_step_download)) }
        item {
            DownloadCard(
                title = stringResource(R.string.catalogue_csv_download),
                detail = stringResource(R.string.catalogue_csv_download_detail),
                primary = true,
                enabled = idle && catalogueReady,
                tag = "catalogueCsv.download",
            ) { onDownload(CsvDownload.Catalogue) }
        }
        item {
            DownloadCard(
                title = stringResource(R.string.catalogue_csv_template),
                detail = stringResource(R.string.catalogue_csv_template_detail),
                primary = false,
                enabled = idle,
                tag = "catalogueCsv.template",
            ) { onDownload(CsvDownload.Template) }
        }
        when (manage) {
            CatalogueManage.ReadOnly -> Unit
            CatalogueManage.RulesUnavailable -> item { RulesRetry("catalogueCsv.manage", onRetryManage) }
            CatalogueManage.Loading, is CatalogueManage.Allowed -> {
                item { Step(stringResource(R.string.catalogue_csv_step_upload)) }
                item {
                    UploadZone(
                        title = stringResource(R.string.catalogue_csv_upload_title),
                        detail = stringResource(R.string.catalogue_csv_upload_detail),
                        icon = Icons.Rounded.UploadFile,
                        accent = MaterialsTheme.Primary,
                        edge = MaterialsTheme.Primary.copy(alpha = 0.45f),
                        limit = limitText,
                        enabled = uploadEnabled,
                        tag = "catalogueCsv.upload",
                        onClick = onUpload,
                    )
                }
                if (replaceShown) item { Step(stringResource(R.string.catalogue_csv_step_replace)) }
                if (replaceShown) item {
                    UploadZone(
                        title = stringResource(R.string.catalogue_csv_replace_title),
                        detail = stringResource(R.string.catalogue_csv_replace_detail),
                        icon = Icons.Rounded.Autorenew,
                        accent = PPInk.Amber,
                        edge = PPInk.Amber.copy(alpha = 0.55f),
                        limit = limitText,
                        enabled = uploadEnabled,
                        tag = "catalogueCsv.replace",
                        onClick = onReplace,
                    )
                }
                if (limit == CsvLimit.RulesUnavailable) item { RulesRetry("catalogueCsv.limit", onRetryManage) }
                allowed?.blocked?.let { item { Column(Modifier.padding(horizontal = 20.dp)) { OfflineNote(it, "catalogueCsv.offline") } } }
            }
        }
        item {
            Text(
                stringResource(R.string.catalogue_csv_footer), fontSize = 11.sp, color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            )
        }
    }
    when (upload) {
        is CatalogueUploadRunner.Run.Running -> ProgressOverlay(upload.progress, onLeave = onBack)
        is CatalogueUploadRunner.Run.Finished -> UploadResult(upload.outcome, onClose = onCloseResult, onRetry = onRetryUpload, onDone = {
            onCloseResult()
            // iOS "Done" closes the page (`dismiss()`).
            onBack()
        })
        null -> alert?.let { CsvAlertDialog(it, onConfirmDownload, onConfirmReplace, onImportOtherRows, onCancelRowErrors, onDismissAlert, onRetry) }
    }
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
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape)
            .background(if (primary) PPInk.BrandFill else PPInk.Card)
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
            Text(detail, fontSize = 11.sp, color = if (primary) Color.White else PPInk.Ink2)
        }
    }
}

/**
 * iOS `csvDropZone`: an icon, the title, "Drop CSV or tap to browse" in the accent colour, the detail, then [limit]
 * (`MATERIAL_CATALOGUE_CSV_LIMIT_TEXT`, 10 pt; none while it is loading or without an answer).
 */
@Composable
private fun UploadZone(
    title: String,
    detail: String,
    icon: ImageVector,
    accent: Color,
    /** The dashed edge's (iOS `dashedColor`). */
    edge: Color,
    limit: String?,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .dashedEdge(14.dp, edge, width = 1.8.dp, dash = 7.dp, gap = 7.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 22.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) accent else PPInk.Ink3, modifier = Modifier.size(26.dp))
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.Center)
        Text(stringResource(R.string.catalogue_csv_browse), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (enabled) PPInk.textFor(accent) else PPInk.Ink3) // ink3-ok: disabled control
        Text(detail, fontSize = 11.sp, color = if (enabled) PPInk.Ink2 else PPInk.Ink3, textAlign = TextAlign.Center) // ink3-ok: disabled control
        if (limit != null) {
            // iOS `MaterialsOrderingTheme.muted` (4.8:1 on the white card, 7:1 on dark).
            Text(limit, fontSize = 10.sp, color = if (enabled) MaterialsTheme.Muted else PPInk.Ink3, textAlign = TextAlign.Center, modifier = Modifier.testTag("$tag.limit")) // ink3-ok: disabled control
        }
    }
}

/**
 * iOS `importProgressOverlay`: the phase, the bar, "N of M" and the percentage, "Keep this screen open…". A tap outside
 * does nothing; Back leaves the page ([onLeave]) while the app's run goes on (known issue #201 (a)).
 */
@Composable
private fun ProgressOverlay(progress: CatalogueUploadProgress, onLeave: () -> Unit) {
    // It opens once the picked file is read, which may be after the app has locked behind the file picker.
    if (LocalAppLockCovering.current) return
    Dialog(onDismissRequest = onLeave, properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false)) {
        Column(
            Modifier.clip(RoundedCornerShape(18.dp)).background(PPInk.Card).padding(20.dp).testTag("catalogueCsv.progress"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val phase = when (progress.phase) {
                CatalogueUploadPhase.Preparing -> R.string.catalogue_csv_phase_preparing
                CatalogueUploadPhase.Saving -> R.string.catalogue_csv_phase_saving
                CatalogueUploadPhase.Uploading -> R.string.catalogue_csv_phase_uploading
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Inventory2, contentDescription = null, tint = MaterialsTheme.Primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(phase), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("catalogueCsv.progress.phase"))
            }
            val fraction = if (progress.total > 0) (progress.completed.toFloat() / progress.total).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(progress = { fraction }, color = MaterialsTheme.Primary, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.catalogue_csv_progress_count, progress.completed, progress.total), fontSize = 12.sp,
                    fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.weight(1f).testTag("catalogueCsv.progress.count"),
                )
                Text(
                    stringResource(R.string.catalogue_csv_progress_percent, Math.round(fraction * 100)), fontSize = 12.sp,
                    fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.testTag("catalogueCsv.progress.percent"),
                )
            }
            Text(stringResource(R.string.catalogue_csv_keep_open), fontSize = 11.sp, color = PPInk.Ink2)
        }
    }
}

/** Why an upload stopped part way and how far it came, on the page and over the app; [text]: a string of the app's. */
internal inline fun CatalogueUploadOutcome.Stopped.words(text: (Int, Array<Any>) -> String): String = listOf(
    message ?: text(
        when (reason) {
            CatalogueStopReason.RulesUnavailable -> R.string.engine_failed
            CatalogueStopReason.NotConfirmed -> R.string.catalogue_csv_not_confirmed
            CatalogueStopReason.Refused, CatalogueStopReason.NotAllowed -> R.string.catalogue_csv_retry
        },
        emptyArray(),
    ),
    text(R.string.catalogue_csv_stopped_detail, arrayOf(written, total, total - written)),
).joinToString("\n\n")

/**
 * What the page says of an upload that did not go through, for the app to say; null: it did. Under the page's "Import error",
 * as part of it can have been saved; without the rules, which have no title there, under the [page]'s name.
 */
internal inline fun CatalogueUploadOutcome.lateReason(page: String, text: (Int, Array<Any>) -> String): LateReason? = when (this) {
    is CatalogueUploadOutcome.Done -> null
    is CatalogueUploadOutcome.Stopped -> LateReason.Warning(R.string.catalogue_csv_import_error, words(text))
    is CatalogueUploadOutcome.NothingWritten -> LateReason.Warning(R.string.catalogue_csv_import_error, message)
    is CatalogueUploadOutcome.OnlineOnly -> LateReason.Warning(R.string.catalogue_csv_import_error, message)
    is CatalogueUploadOutcome.NotAllowed -> LateReason.Warning(R.string.catalogue_csv_import_error, message)
    CatalogueUploadOutcome.RulesUnavailable -> LateReason.NoRules(page)
}

/** What a finished upload came to: iOS's summary overlay, or "Import error" with the reason. */
@Composable
private fun UploadResult(outcome: CatalogueUploadOutcome, onClose: () -> Unit, onRetry: () -> Unit, onDone: () -> Unit) {
    if (LocalAppLockCovering.current) return
    when (outcome) {
        is CatalogueUploadOutcome.Done -> Summary(outcome.counts, onDone)
        is CatalogueUploadOutcome.Stopped -> ImportError(outcome.words { id, args -> stringResource(id, *args) }, onClose)
        is CatalogueUploadOutcome.NothingWritten -> ImportError(outcome.message, onClose)
        is CatalogueUploadOutcome.OnlineOnly -> ImportError(outcome.message, onClose)
        is CatalogueUploadOutcome.NotAllowed -> ImportError(outcome.message, onClose)
        CatalogueUploadOutcome.RulesUnavailable -> AlertDialog(
            onDismissRequest = onClose,
            text = { Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("catalogueCsv.rulesUnavailable")) },
            confirmButton = { TextButton(onClick = onRetry, modifier = Modifier.testTag("catalogueCsv.retry")) { Text(stringResource(R.string.try_again)) } },
            dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.catalogue_cancel)) } },
        )
    }
}

/** iOS `importSummaryOverlay`: "Catalogue updated" (or "No changes needed"), the four counts, Done. */
@Composable
private fun Summary(counts: CatalogueUploadCounts, onDone: () -> Unit) {
    Dialog(onDismissRequest = onDone) {
        Column(
            Modifier.clip(RoundedCornerShape(18.dp)).background(PPInk.Card).verticalScroll(rememberScrollState()).padding(20.dp).testTag("catalogueCsv.summary"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialsTheme.Success, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(if (counts.touched == 0) R.string.catalogue_csv_no_changes else R.string.catalogue_csv_updated),
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("catalogueCsv.summary.title"),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Count(stringResource(R.string.catalogue_csv_added), counts.added, MaterialsTheme.Success, "catalogueCsv.summary.added")
                Count(stringResource(R.string.catalogue_csv_updated_count), counts.updated, MaterialsTheme.Primary, "catalogueCsv.summary.updated")
                Count(stringResource(R.string.catalogue_csv_removed), counts.removed, PPInk.Red, "catalogueCsv.summary.removed")
                Count(stringResource(R.string.catalogue_csv_duplicates), counts.duplicatesSkipped, PPInk.Amber, "catalogueCsv.summary.duplicates")
            }
            Button(
                onClick = onDone,
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("catalogueCsv.summary.done"),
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
private fun CsvAlertDialog(
    alert: CsvAlert,
    onConfirmDownload: (CsvDownload) -> Unit,
    onConfirmReplace: () -> Unit,
    onImportOtherRows: () -> Unit,
    onCancelRowErrors: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    if (LocalAppLockCovering.current) return
    when (alert) {
        // iOS `MaterialCatalogueReplaceConfirm`: Continue (green) then the file picker; Cancel (red).
        CsvAlert.ReplaceConfirm -> AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPInk.Amber) },
            title = { Text(stringResource(R.string.catalogue_csv_replace_confirm_title)) },
            text = { Text(stringResource(R.string.catalogue_csv_replace_confirm), modifier = Modifier.testTag("catalogueCsv.replaceConfirm")) },
            confirmButton = {
                TextButton(onClick = onConfirmReplace, modifier = Modifier.testTag("catalogueCsv.replaceConfirm.continue")) {
                    Text(stringResource(R.string.catalogue_csv_continue), color = MaterialsTheme.SuccessText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("catalogueCsv.replaceConfirm.cancel")) {
                    Text(stringResource(R.string.catalogue_cancel), color = PPInk.RedText, fontWeight = FontWeight.SemiBold)
                }
            },
        )
        // iOS "Some rows cannot be imported": the first 8 sentences, then "…and N more".
        is CsvAlert.RowErrors -> AlertDialog(
            onDismissRequest = onCancelRowErrors,
            title = { Text(stringResource(R.string.catalogue_csv_row_errors)) },
            text = {
                val more = alert.errors.size - CatalogueCsvController.ERRORS_SHOWN
                val shown = alert.errors.take(CatalogueCsvController.ERRORS_SHOWN).joinToString("\n") +
                    if (more > 0) "\n" + stringResource(R.string.catalogue_csv_more_errors, more) else ""
                Text(shown, modifier = Modifier.testTag("catalogueCsv.rowErrors"))
            },
            confirmButton = {
                if (alert.importable > 0) {
                    TextButton(onClick = onImportOtherRows, modifier = Modifier.testTag("catalogueCsv.rowErrors.import")) {
                        Text(stringResource(R.string.catalogue_csv_import_other_rows))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelRowErrors, modifier = Modifier.testTag("catalogueCsv.rowErrors.cancel")) { Text(stringResource(R.string.catalogue_cancel)) }
            },
        )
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
        is CsvAlert.NotStarted -> ImportError(
            stringResource(
                when (alert.reason) {
                    NotStartedReason.NoSession -> R.string.catalogue_csv_not_started_session
                    NotStartedReason.AlreadyRunning -> R.string.catalogue_csv_not_started_running
                },
            ),
            onDismiss,
        )
        CsvAlert.NotMade -> ImportError(stringResource(R.string.catalogue_csv_retry), onDismiss)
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
