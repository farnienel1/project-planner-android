package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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

/** Hands a CSV to the system share sheet (iOS `MaterialTemplateShareSheet`). Throws when the file could not be written. */
fun interface CsvShare {
    fun share(fileName: String, text: String)
}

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
 * @param io where a picked file is read.
 */
class CatalogueCsvController(
    private val csv: MaterialCatalogueCsv,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val items: () -> List<JsonObject>?,
) {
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
    fun download(kind: CsvDownload, share: CsvShare) {
        _alert.value = null
        if (_busy.value) return
        // The catalogue is still loading: the button is greyed out then, so nothing to do.
        val catalogue = if (kind == CsvDownload.Catalogue) items() ?: return else null
        _busy.value = true
        scope.launch {
            val text = try {
                if (catalogue != null) csv.export(catalogue) else csv.template()
            } finally {
                _busy.value = false
            }
            if (text == null) {
                _alert.value = CsvAlert.RulesUnavailable { download(kind, share) }
                return@launch
            }
            val name = if (kind == CsvDownload.Catalogue) CATALOGUE_FILE_NAME else TEMPLATE_FILE_NAME
            try {
                share.share(name, text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // iOS shows the file error's own words in "Import error".
                _alert.value = CsvAlert.ImportError(e.localizedMessage?.ifBlank { null } ?: e.toString())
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
        val bytes = try {
            withContext(io) { source.read(limit) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _alert.value = CsvAlert.CannotRead
            return
        }
        val name = source.name.orEmpty()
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
