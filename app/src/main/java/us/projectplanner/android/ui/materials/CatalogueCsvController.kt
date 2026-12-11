package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.CatalogueCsvRead
import us.projectplanner.android.data.MaterialCatalogueCsv
import kotlin.coroutines.cancellation.CancellationException

/** Which file Download gives (iOS `CatalogueDownloadKind`). */
enum class CsvDownload { Catalogue, Template }

/** A picked file, read by the screen through the system file picker (`ACTION_OPEN_DOCUMENT`). */
interface CsvSource {
    /** The file's name as the picker gives it (`OpenableColumns.DISPLAY_NAME`), or null when it has none. */
    val name: String?

    /** At most [limit] bytes of the file. Throws when it cannot be read. */
    fun read(limit: Long): ByteArray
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

/** The page's question or message (iOS alerts on `MaterialCatalogueBulkImportView`). */
sealed interface CsvAlert {
    /** iOS "⚠️ CSV Warning" before a download (Cancel / Download CSV). */
    data class DownloadWarning(val kind: CsvDownload) : CsvAlert

    /** iOS "Import error" with the reason (OK). */
    data class ImportError(val message: String) : CsvAlert

    /** iOS's "Could not access the selected file." (Swift words): the picked file could not be read. */
    data object CannotRead : CsvAlert

    /** iOS's "No material rows found in the CSV." (Swift words). */
    data object NoRows : CsvAlert

    /** No rulebook answer: "Couldn't load the rules — try again", Try again repeats the action. */
    data class RulesUnavailable(val retry: () -> Unit) : CsvAlert
}

/**
 * What a picked file holds, before anything is saved: [rows] the rulebook would import, the refused rows' sentences
 * ([errors]) and the rows left out as repeats ([duplicates]). Saving it waits for the batch writer.
 */
data class CsvPreview(val fileName: String, val rows: Int, val errors: List<String>, val duplicates: Int)

/**
 * The "Catalogue CSV" page (iOS `MaterialCatalogueBulkImportView`): Download (the catalogue or the blank template,
 * through the CSV warning and the share sheet) and Upload's read and preview. Every cell and refusal is the rulebook's
 * ([MaterialCatalogueCsv]); this class keeps the page's state. It writes nothing to Firestore: saving an upload
 * (`materialCatalogueWrites`, "Replace entire catalogue") waits for the batch writer (wave 4 slice 2).
 *
 * @param items the catalogue as read now (`parseMaterialCatalogueDocument` rows), null while it is loading.
 * @param io where a picked file is read and a download is written.
 * @param files writes a download for the share sheet.
 */
class CatalogueCsvController(
    private val csv: MaterialCatalogueCsv,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val files: CsvFiles,
    private val items: () -> List<JsonObject>?,
) {
    private val _share = Channel<CsvShared>(Channel.BUFFERED)
    /**
     * One event per finished download: the screen showing now opens the share sheet with it. An event, not a callback,
     * so the controller (kept by the view model) never holds a screen; one sent while no screen is showing waits.
     */
    val share: Flow<CsvShared> = _share.receiveAsFlow()

    private val _alert = MutableStateFlow<CsvAlert?>(null)
    val alert: StateFlow<CsvAlert?> = _alert

    private val _preview = MutableStateFlow<CsvPreview?>(null)
    /** The last picked file's preview, until Done. */
    val preview: StateFlow<CsvPreview?> = _preview

    private val _busy = MutableStateFlow(false)
    /** A download is being made or a file read: the buttons are greyed out (iOS `isBusy`). */
    val busy: StateFlow<Boolean> = _busy

    /** "Download Material Catalogue" / "Download blank template": the CSV warning first. */
    fun askDownload(kind: CsvDownload) {
        if (_busy.value) return
        _alert.value = CsvAlert.DownloadWarning(kind)
    }

    /** "Download CSV" on the warning: the file to the share sheet. */
    fun download(kind: CsvDownload) {
        _alert.value = null
        if (_busy.value) return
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
                } catch (e: Exception) {
                    // iOS shows the file error's own words in "Import error".
                    _alert.value = CsvAlert.ImportError(e.localizedMessage?.ifBlank { null } ?: e.toString())
                    return@launch
                }
                _share.send(CsvShared(name, uri))
            } finally {
                _busy.value = false
            }
        }
    }

    /** A file picked for upload: read on the phone only, checked and parsed by the rulebook, then shown. */
    fun picked(source: CsvSource) {
        if (_busy.value) return
        _busy.value = true
        _preview.value = null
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
        // The name and the bytes both come from the content resolver, so both are read off the main thread.
        val (name, bytes) = try {
            withContext(io) { source.name.orEmpty() to source.read(limit) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _alert.value = CsvAlert.CannotRead
            return
        }
        when (val result = csv.read(name, bytes)) {
            CatalogueCsvRead.RulesUnavailable -> _alert.value = CsvAlert.RulesUnavailable { picked(source) }
            is CatalogueCsvRead.Refused -> _alert.value = CsvAlert.ImportError(result.message)
            CatalogueCsvRead.NoRows -> _alert.value = CsvAlert.NoRows
            is CatalogueCsvRead.Preview ->
                _preview.value = CsvPreview(name, result.rows.size, result.errors, result.duplicateRows.size)
        }
    }

    /** Done on the preview. */
    fun closePreview() {
        _preview.value = null
    }

    fun dismissAlert() {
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
