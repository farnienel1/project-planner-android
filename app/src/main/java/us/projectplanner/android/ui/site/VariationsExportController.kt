package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.VariationExportCell
import us.projectplanner.android.rulebook.currencySymbol
import us.projectplanner.android.rulebook.variationExportFileName
import us.projectplanner.android.rulebook.variationExportRows
import us.projectplanner.android.rulebook.variationWorkbookText
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** What loading the company logo gave. */
sealed interface WorkbookLogoLoad {
    data class Loaded(val logo: WorkbookLogo) : WorkbookLogoLoad

    /** No logo (none set, no link the rulebook accepts, no connection, not a picture): the file is made without one. */
    data object Missing : WorkbookLogoLoad

    /** The rulebook had no answer while reading it: "Couldn't load the rules — try again". */
    data object RulesUnavailable : WorkbookLogoLoad
}

/** Loads the company logo as PNG or JPEG bytes ([VariationWorkbookLogos] in the app; fakes in tests). */
fun interface WorkbookLogoLoader {
    suspend fun load(url: String): WorkbookLogoLoad
}

/** Writes the zip entries as the named `.xlsx` file ([VariationWorkbookFiles] in the app). Null when it could not be written. */
fun interface WorkbookFileWriter {
    suspend fun write(fileName: String, entries: Map<String, ByteArray>): File?
}

/** What the export button shows. */
sealed interface VariationsExportNotice {
    /** "Couldn't load the rules — try again" with Try again. */
    data class RulesUnavailable(val retry: () -> Unit) : VariationsExportNotice

    /** The file could not be written: Android's generic "could not be opened" line. */
    data object Failed : VariationsExportNotice
}

data class VariationsExportUi(
    /** True while the logo loads and the file is written (the button is greyed). */
    val preparing: Boolean = false,
    /** The workbook to hand to the share sheet once. */
    val share: File? = null,
    val notice: VariationsExportNotice? = null,
)

/**
 * One export's inputs, as iOS `VariationsListView.exportWorkbook` gathers them. [variations] are the job's rows as
 * `mergeVariationSources` gave them ([us.projectplanner.android.data.VariationsPage.exportRows]); [includeCost] is
 * `canSeeVariationCosts`; [currency] is `resolveOrganizationCurrency`; [generatedBy] the person's name, else their email.
 */
data class VariationsExportRequest(
    val variations: List<JsonObject>,
    val includeCost: Boolean,
    val currency: String,
    val companyName: String,
    val jobNumber: String,
    val jobName: String,
    val generatedBy: String,
)

/**
 * The variations Excel export (parity A52, wave 7 slice 3), the twin of iOS `VariationsListView.exportWorkbook` +
 * `VariationWorkbookBuilder.writeFile`:
 * 1. `variationExportRows(variations, { timeZone, currency, includeCost })` with `VARIATION_EXPORT_COST_KEYS`.
 * 2. `variationExportFileName(jobNumber)`.
 * 3. The words around the rows: `variationWorkbookText` ("Generated" with the day and time in the organisation's zone, the
 *    job, "Totals (n)") and `VARIATION_WORKBOOK_TEXT`.
 * 4. `currencySymbol(currency)` for the money format.
 * 5. The company logo (at most [LOGO_TIMEOUT_MS] for the organisation document and again for the download); none if it
 *    does not load, as iOS.
 * 6. [VariationWorkbook.entries] → [WorkbookFileWriter] → share.
 *
 * Any missing rulebook answer gives "Couldn't load the rules — try again" with Try again, never a guessed file. Nothing
 * is written to the database. [timeZone] is the organisation's (`organizationTimeZone`); [nowMs] is the moment, never a
 * phone-zone date.
 */
class VariationsExportController(
    private val engine: RulebookEngine,
    private val scope: CoroutineScope,
    private val logos: WorkbookLogoLoader,
    private val writer: WorkbookFileWriter,
    private val timeZone: String,
    /** `companyLogoURL` as `parseCompanyDetails` reads it; null for no answer, `.value` null for none. */
    private val logoUrl: suspend () -> Answered<String>?,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Where the workbook's text is built: off the main thread ([Dispatchers.Default]); the test scheduler in tests. */
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val _ui = MutableStateFlow(VariationsExportUi())
    val ui: StateFlow<VariationsExportUi> = _ui

    fun export(request: VariationsExportRequest) {
        if (_ui.value.preparing) return
        _ui.update { it.copy(preparing = true, share = null, notice = null) }
        scope.launch {
            try {
                val outcome = try {
                    build(request)
                } catch (e: CancellationException) {
                    // A cancel (this scope's or a stray one) is never "Failed"; the finally below frees the button.
                    throw e
                } catch (e: Exception) {
                    // Anything unexpected (a bad cell, a write that throws) ends in the Failed line.
                    Built.Failed
                }
                _ui.update {
                    when (outcome) {
                        is Built.Ready -> it.copy(preparing = false, share = outcome.file)
                        Built.RulesUnavailable -> it.copy(preparing = false, notice = VariationsExportNotice.RulesUnavailable { export(request) })
                        Built.Failed -> it.copy(preparing = false, notice = VariationsExportNotice.Failed)
                    }
                }
            } finally {
                // However the coroutine ends, the button never stays on "Preparing".
                _ui.update { if (it.preparing) it.copy(preparing = false) else it }
            }
        }
    }

    /** The share sheet has the file. */
    fun shared() = _ui.update { it.copy(share = null) }

    private sealed interface Built {
        data class Ready(val file: File) : Built
        data object RulesUnavailable : Built
        data object Failed : Built
    }

    private suspend fun build(request: VariationsExportRequest): Built {
        val rows = engine.variationExportRows(request.variations, timeZone, request.currency, request.includeCost) ?: return Built.RulesUnavailable
        val fileName = engine.variationExportFileName(request.jobNumber) ?: return Built.RulesUnavailable
        val words = engine.variationWorkbookText(
            request.companyName, request.jobNumber, request.jobName, nowMs(), request.generatedBy, timeZone,
            count = (rows.summaryTotals["count"] as? VariationExportCell.Number)?.value ?: return Built.RulesUnavailable,
        ) ?: return Built.RulesUnavailable
        val symbol = engine.currencySymbol(rows.currency) ?: return Built.RulesUnavailable
        val logo = when (val load = loadLogo()) {
            is WorkbookLogoLoad.Loaded -> load.logo
            WorkbookLogoLoad.Missing -> null
            WorkbookLogoLoad.RulesUnavailable -> return Built.RulesUnavailable
        }
        val entries = try {
            withContext(workDispatcher) { VariationWorkbook.entries(rows, words, symbol, logo) }
        } catch (e: OutOfMemoryError) {
            return Built.Failed
        }
        val file = writer.write(fileName, entries) ?: return Built.Failed
        return Built.Ready(file)
    }

    private suspend fun loadLogo(): WorkbookLogoLoad {
        val url = logoUrl() ?: return WorkbookLogoLoad.RulesUnavailable
        val link = url.value?.takeIf(String::isNotBlank) ?: return WorkbookLogoLoad.Missing
        return withTimeoutOrNull(LOGO_TIMEOUT_MS) { logos.load(link) } ?: WorkbookLogoLoad.Missing
    }

    companion object {
        /** How long the logo may take (the site audit report's limit, iOS `CompanyLogoLoader`). */
        const val LOGO_TIMEOUT_MS = 15_000L
    }
}
