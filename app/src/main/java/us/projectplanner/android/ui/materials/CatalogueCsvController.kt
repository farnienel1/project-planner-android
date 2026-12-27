package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.CatalogueCsvRead
import us.projectplanner.android.data.CatalogueUploadMode
import us.projectplanner.android.data.CatalogueUploadRunner
import us.projectplanner.android.data.MaterialCatalogueCsv
import us.projectplanner.android.data.Session
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.first
import us.projectplanner.android.data.CatalogueUploadOutcome
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.files.unlessItHangs

/** Which file Download gives (iOS `CatalogueDownloadKind`). */
enum class CsvDownload { Catalogue, Template }

/** A picked file, read by the screen through the system file picker (`ACTION_OPEN_DOCUMENT`). */
interface CsvSource {
    /** The file's name as the picker gives it (`OpenableColumns.DISPLAY_NAME`), or null when it has none. */
    val name: String?

    /** At most [limit] bytes of the file; [moreCame] is told each time some of it has come. Throws when it cannot be read. */
    fun read(limit: Long, moreCame: () -> Unit): ByteArray
}

/**
 * Writes a CSV where the share sheet can read it (the app's cache, through a FileProvider) and returns its content link.
 * Holds only the application, never a screen. Throws when the file could not be written.
 */
fun interface CsvFiles {
    fun write(fileName: String, text: String): String
}

/** A written CSV for the current screen to hand to the share sheet (iOS `MaterialTemplateShareSheet`): its content link. */
data class CsvShared(val fileName: String, val uri: String)

/**
 * The limit line under each upload (iOS `csvDropZone`: `CanonicalBusinessEngine.materialCatalogueCsvLimitText`), the
 * rulebook's `MATERIAL_CATALOGUE_CSV_LIMIT_TEXT` (1.132.0, row 3).
 */
sealed interface CsvLimit {
    data object Loading : CsvLimit

    /** No answer: "Couldn't load the rules — try again" under the uploads (iOS falls back to its own copy). */
    data object RulesUnavailable : CsvLimit

    data class Text(val value: String) : CsvLimit
}

/** The page's question or message (iOS alerts on `MaterialCatalogueBulkImportView`). */
sealed interface CsvAlert {
    /** iOS "⚠️ CSV Warning" before a download (Cancel / Download CSV). */
    data class DownloadWarning(val kind: CsvDownload) : CsvAlert

    /** iOS "Import error" with the reason (OK). */
    data class ImportError(val message: String) : CsvAlert

    /** The file of a download could not be made: "Import error", "Please try again.". */
    data object NotMade : CsvAlert

    /** iOS's "Could not access the selected file." (Swift words): the picked file could not be read. */
    data object CannotRead : CsvAlert

    /** iOS's "No material rows found in the CSV." (Swift words). */
    data object NoRows : CsvAlert

    /** No rulebook answer: "Couldn't load the rules — try again", Try again repeats the action. */
    data class RulesUnavailable(val retry: () -> Unit) : CsvAlert

    /** iOS `MaterialCatalogueReplaceConfirm`: "Replace entire catalogue?" (Continue / Cancel), before the file is picked. */
    data object ReplaceConfirm : CsvAlert

    /**
     * iOS "Some rows cannot be imported": the rulebook's sentences for the refused rows ([errors]), with Cancel and, when
     * [importable] rows are left, "Import the other rows".
     */
    data class RowErrors(val errors: List<String>, val importable: Int) : CsvAlert

    /** The upload did not start (Android-only words, known issue #201): no session yet, or one is already running. */
    data class NotStarted(val reason: NotStartedReason) : CsvAlert
}

/** Why an upload did not start ([CsvAlert.NotStarted]). */
enum class NotStartedReason { NoSession, AlreadyRunning }

/**
 * Switches for the catalogue upload. **Replace entire catalogue** is on: since rulebook 1.127.0 (P83,
 * `materialCatalogueImportPlan`) a row without a Catalogue ID keeps the stored item of its name and product code, and
 * Update and Replace do the same thing (RULEBOOK §28 "Uploading a catalogue file"). Set it false to hide Step 3 again.
 */
object CatalogueUploadFlags {
    const val REPLACE_ENTIRE_CATALOGUE: Boolean = true
}

/** A picked file's rows to save: [rows] as the parser gave them, [unreadRows] how many it refused, [duplicates] skipped. */
private data class PendingUpload(val rows: List<JsonObject>, val unreadRows: Int, val duplicates: Int)

/**
 * The "Catalogue CSV" page (iOS `MaterialCatalogueBulkImportView`): Download (the catalogue or the blank template,
 * through the CSV warning and the share sheet), Step 2 Upload and Step 3 "Replace entire catalogue". A picked file is
 * read and checked by the rulebook ([MaterialCatalogueCsv]); refused rows are shown first ("Import the other rows"); the
 * rest go to [uploads], which saves them on the app's scope (`materialCatalogueImportPlan` after a full server read,
 * [us.projectplanner.android.data.MaterialCatalogueUpload]). This class keeps only the page's state; the run, its
 * progress and its result are [upload] (the runner's, so they outlive the page and a turn of the phone).
 *
 * @param items the catalogue as read now (`parseMaterialCatalogueDocument` rows), null while it is loading. Used for
 *   the download only, never for an upload.
 * @param io where a picked file is read and a download is written.
 * @param files writes a download for the share sheet.
 * @param uploads the app's one upload runner.
 * @param session the signed-in session, null before the page is open.
 */
class CatalogueCsvController(
    private val csv: MaterialCatalogueCsv,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val files: CsvFiles,
    private val uploads: CatalogueUploadRunner,
    private val session: () -> Session?,
    private val items: () -> List<JsonObject>?,
    /** Whether Step 3 "Replace entire catalogue" is offered ([CatalogueUploadFlags.REPLACE_ENTIRE_CATALOGUE]). */
    val replaceShown: Boolean = CatalogueUploadFlags.REPLACE_ENTIRE_CATALOGUE,
) {
    private val _share = Channel<CsvShared>(Channel.BUFFERED)
    /**
     * One event per finished download: the screen showing now opens the share sheet with it. An event, not a callback,
     * so the controller (kept by the view model) never holds a screen; one sent while no screen is showing waits.
     */
    val share: Flow<CsvShared> = _share.receiveAsFlow()

    private val _alert = MutableStateFlow<CsvAlert?>(null)
    val alert: StateFlow<CsvAlert?> = _alert

    private val _busy = MutableStateFlow(false)
    /** A download is being made or a file read: the buttons are greyed out (iOS `isBusy`). */
    val busy: StateFlow<Boolean> = _busy

    /**
     * The upload under way or just finished (the progress overlay, the result, or the reason it stopped). The app's
     * runner: the screen shows it only to who started it, in that company ([CatalogueUploadRunner.Run.isOf]).
     */
    val upload: StateFlow<CatalogueUploadRunner.Run?> = uploads.run

    /** Which upload the next picked file is for (iOS `pendingImportMode`). */
    var mode: CatalogueUploadMode = CatalogueUploadMode.Update

    /** The picked file's rows waiting behind "Some rows cannot be imported" (iOS `pendingRows`). */
    private var pendingRows: PendingUpload? = null

    /** The last upload started, for Try again after "Couldn't load the rules — try again". */
    private var lastStart: Pair<PendingUpload, CatalogueUploadMode>? = null

    /** "Download Material Catalogue" / "Download blank template": the CSV warning first. */
    fun askDownload(kind: CsvDownload) {
        if (_busy.value || running()) return
        _alert.value = CsvAlert.DownloadWarning(kind)
    }

    /** "Download CSV" on the warning: the file to the share sheet. */
    fun download(kind: CsvDownload) {
        _alert.value = null
        if (_busy.value || running()) return
        // The catalogue is still loading: the button is greyed out then, so nothing to do.
        val catalogue = if (kind == CsvDownload.Catalogue) items() ?: return else null
        _busy.value = true
        scope.launch {
            try {
                val text = if (catalogue != null) csv.export(catalogue) else csv.template()
                if (text == null) {
                    _alert.value = CsvAlert.RulesUnavailable { download(kind) }
                    return@launch
                }
                val name = if (kind == CsvDownload.Catalogue) CATALOGUE_FILE_NAME else TEMPLATE_FILE_NAME
                val uri = try {
                    withContext(io) { files.write(name, text) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // iOS shows the file error's own words in "Import error"; they are for developers.
                    _alert.value = CsvAlert.NotMade
                    return@launch
                }
                _share.send(CsvShared(name, uri))
            } finally {
                _busy.value = false
            }
        }
    }

    /** Step 2, "Use this to upload your updated catalogue": the next picked file updates the catalogue. */
    fun chooseUpdate() {
        mode = CatalogueUploadMode.Update
    }

    /** Step 3: "Replace entire catalogue?" first (iOS shows it before the file picker). Nothing while it is switched off. */
    fun askReplace() {
        if (!replaceShown || _busy.value || running()) return
        _alert.value = CsvAlert.ReplaceConfirm
    }

    /** "Continue" on "Replace entire catalogue?": the next picked file replaces the catalogue. */
    fun confirmReplace() {
        _alert.value = null
        if (!replaceShown) return
        mode = CatalogueUploadMode.Replace
    }

    /** A file picked for upload: read on the phone only, checked and parsed by the rulebook, then saved. */
    fun picked(source: CsvSource) {
        if (_busy.value || running()) return
        _busy.value = true
        scope.launch {
            try {
                read(source)
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun read(source: CsvSource) {
        val limit = csv.readLimit() ?: run {
            _alert.value = CsvAlert.RulesUnavailable { picked(source) }
            return
        }
        // The name and the bytes both come from the content resolver, so both are read off the main thread, and given up when a
        // cloud drive stops answering: the page's model lives until sign-out, so its buttons would stay grey until then.
        val (name, bytes) = unlessItHangs(io = io) { moreCame ->
            try {
                source.name.orEmpty() to source.read(limit, moreCame)
            } catch (e: Exception) {
                null
            }
        } ?: run {
            _alert.value = CsvAlert.CannotRead
            return
        }
        when (val result = csv.read(name, bytes)) {
            CatalogueCsvRead.RulesUnavailable -> _alert.value = CsvAlert.RulesUnavailable { picked(source) }
            is CatalogueCsvRead.Refused -> _alert.value = CsvAlert.ImportError(result.message)
            CatalogueCsvRead.NoRows -> _alert.value = CsvAlert.NoRows
            is CatalogueCsvRead.Preview -> if (result.errors.isNotEmpty()) {
                // iOS: the refused rows are shown first; the others are imported only after "Import the other rows".
                // With any refused row the rulebook removes nothing (`unreadRows`).
                pendingRows = PendingUpload(result.rows, result.errors.size, result.duplicateRows.size)
                _alert.value = CsvAlert.RowErrors(result.errors, result.rows.size)
            } else {
                start(PendingUpload(result.rows, 0, result.duplicateRows.size), mode)
            }
        }
    }

    /** "Import the other rows" on "Some rows cannot be imported". */
    fun importOtherRows() {
        val pending = pendingRows ?: return
        pendingRows = null
        _alert.value = null
        if (pending.rows.isNotEmpty()) start(pending, mode)
    }

    /** Cancel on "Some rows cannot be imported": nothing is saved. */
    fun cancelRowErrors() {
        pendingRows = null
        _alert.value = null
    }

    /**
     * Hands the rows to the app's runner; a second start while one runs is refused there (a double tap). Neither case is
     * silent: with no session yet, or an upload already running, the page says so and nothing is saved.
     */
    private fun start(upload: PendingUpload, mode: CatalogueUploadMode) {
        if (mode == CatalogueUploadMode.Replace && !replaceShown) return
        val s = session() ?: run {
            _alert.value = CsvAlert.NotStarted(NotStartedReason.NoSession)
            return
        }
        lastStart = upload to mode
        if (!uploads.start(s, upload.rows, upload.unreadRows, upload.duplicates, mode)) {
            _alert.value = CsvAlert.NotStarted(NotStartedReason.AlreadyRunning)
            return
        }
        // iOS `importRows`: `Feedback.saved(true / false)` as the upload ends, for the person still on the page.
        scope.launch {
            val finished = uploads.run.first { it !is CatalogueUploadRunner.Run.Running } as? CatalogueUploadRunner.Run.Finished ?: return@launch
            Feedback.saved(finished.outcome is CatalogueUploadOutcome.Done)
        }
    }

    /** True while an upload runs: the page's buttons and Back wait for it (iOS `isBusy`, Close disabled). */
    fun running(): Boolean = uploads.run.value is CatalogueUploadRunner.Run.Running

    /** Done or OK on the result: the result is forgotten. */
    fun closeResult() {
        uploads.dismiss()
    }

    /** Try again after an upload had no rulebook answer before anything was written. */
    fun retryUpload() {
        val (upload, mode) = lastStart ?: run { uploads.dismiss(); return }
        uploads.dismiss()
        start(upload, mode)
    }

    /** The page has closed: a question nobody answered goes with it. What a finished step said stays until it is read. */
    fun dropQuestion() {
        when (_alert.value) {
            is CsvAlert.DownloadWarning, CsvAlert.ReplaceConfirm, is CsvAlert.RowErrors -> dismissAlert()
            else -> Unit
        }
    }

    fun dismissAlert() {
        if (_alert.value is CsvAlert.RowErrors) pendingRows = null
        _alert.value = null
    }

    /** Try again on "Couldn't load the rules — try again". */
    fun retryAlert() {
        val alert = _alert.value as? CsvAlert.RulesUnavailable ?: return
        _alert.value = null
        alert.retry()
    }

    companion object {
        /** iOS `MaterialCatalogCSV.catalogueFileName`. */
        const val CATALOGUE_FILE_NAME = "material_catalogue.csv"

        /** iOS `MaterialCatalogCSV.templateFileName`. */
        const val TEMPLATE_FILE_NAME = "material_catalogue_upload_template.csv"

        /** iOS shows at most 8 refused rows, then "…and N more". */
        const val ERRORS_SHOWN = 8
    }
}

/** What the last upload came to, for the one who started it in the company open now ([CatalogueUploadRunner.Run.isOf]); null for anybody else. */
internal fun outcomeFor(session: Flow<Session?>, run: Flow<CatalogueUploadRunner.Run?>): Flow<CatalogueUploadOutcome?> =
    combine(run, session) { now, s -> (now as? CatalogueUploadRunner.Run.Finished)?.takeIf { it.isOf(s) }?.outcome }
