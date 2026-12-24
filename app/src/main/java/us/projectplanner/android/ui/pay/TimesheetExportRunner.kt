package us.projectplanner.android.ui.pay

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.ExportDownload
import us.projectplanner.android.data.ExportOutcome
import us.projectplanner.android.data.ExportSheet
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TimesheetExportSource
import us.projectplanner.android.data.TimesheetExportWords
import us.projectplanner.android.data.TimesheetExporter

/** What the export parts of User timesheets show, for the session [owner] only ([forOwner]). */
data class TimesheetExportUi(
    val owner: String = "",
    val exporting: Boolean = false,
    /** The document whose PDF is being made. */
    val downloading: String? = null,
    /** The last export's or download's words; [failed] draws them red. */
    val message: String? = null,
    val failed: Boolean = false,
    /** Who was left out of the last export, and why. */
    val left: List<String> = emptyList(),
    /** "Rebuild this PDF?" is open: the row and the rulebook's words. */
    val rebuild: Pair<ExportSheet, String>? = null,
    /** A PDF ready for the share sheet; taken once. */
    val share: File? = null,
    /** Sheets were just exported: the page goes to Exported once, as iOS does. */
    val showExported: Boolean = false,
) {
    val busy: Boolean get() = exporting || downloading != null

    fun forOwner(key: String): TimesheetExportUi = if (owner == key) this else TimesheetExportUi()
}

/**
 * Runs an export or a download outside the page (parity A66), so leaving User timesheets neither stops a run nor loses
 * what it came to. One at a time. The work and every decision are [TimesheetExporter]'s.
 */
@Singleton
class TimesheetExportRunner @Inject constructor(
    private val exporter: TimesheetExporter,
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ui = MutableStateFlow(TimesheetExportUi())
    val state: StateFlow<TimesheetExportUi> = ui.asStateFlow()

    fun ownerOf(session: Session) = "${session.uid}/${session.organizationId}"

    /** Reads for one run; [source] gets a scope that ends with it. */
    fun export(session: Session, sheets: List<ExportSheet>, includeTaxIds: Boolean, source: (CoroutineScope) -> TimesheetExportSource) {
        if (sheets.isEmpty() || !begin(TimesheetExportUi(ownerOf(session), exporting = true))) return
        run(session, source) { reads ->
            when (val done = exporter.export(session, sheets, includeTaxIds, reads, words())) {
                is ExportOutcome.Stopped -> TimesheetExportUi(ownerOf(session), message = done.message, failed = true)
                ExportOutcome.RulesUnavailable -> TimesheetExportUi(ownerOf(session), message = context.getString(R.string.engine_failed), failed = true)
                ExportOutcome.AlreadyRunning -> TimesheetExportUi(ownerOf(session))
                is ExportOutcome.Done -> TimesheetExportUi(
                    ownerOf(session),
                    message = done.message ?: context.resources.getQuantityString(R.plurals.timesheet_export_no_summary, done.stamped, done.stamped),
                    failed = !done.allSent,
                    left = done.left,
                    showExported = done.stamped > 0,
                )
            }
        }
    }

    fun download(session: Session, sheet: ExportSheet, includeTaxIds: Boolean, confirmedRebuild: Boolean, source: (CoroutineScope) -> TimesheetExportSource) {
        if (!begin(TimesheetExportUi(ownerOf(session), downloading = sheet.documentId))) return
        run(session, source) { reads ->
            when (val done = exporter.download(session, sheet, includeTaxIds, confirmedRebuild, reads, words())) {
                is ExportDownload.Ready -> TimesheetExportUi(
                    ownerOf(session), share = withContext(Dispatchers.IO) { TimesheetExportFiles.write(context, done.fileName, done.bytes) },
                )
                is ExportDownload.ConfirmRebuild -> TimesheetExportUi(ownerOf(session), rebuild = sheet to done.message)
                is ExportDownload.Stopped -> TimesheetExportUi(ownerOf(session), message = done.message, failed = true)
                ExportDownload.RulesUnavailable -> TimesheetExportUi(ownerOf(session), message = context.getString(R.string.engine_failed), failed = true)
            }
        }
    }

    /** The page took the PDF, or closed the question. */
    fun taken() = ui.update { it.copy(share = null, rebuild = null) }

    /** The page went to Exported. */
    fun exportedShown() = ui.update { it.copy(showExported = false) }

    /** The page opened again: a PDF or a question from before is not brought back. */
    fun opened() {
        ui.update { if (it.busy) it else it.copy(share = null, rebuild = null, showExported = false) }
        scope.launch(Dispatchers.IO) { TimesheetExportFiles.clean(context) }
    }

    private fun begin(next: TimesheetExportUi): Boolean {
        while (true) {
            val now = ui.value
            if (now.busy) return false
            if (ui.compareAndSet(now, next)) return true
        }
    }

    private fun run(session: Session, source: (CoroutineScope) -> TimesheetExportSource, work: suspend (TimesheetExportSource) -> TimesheetExportUi) {
        scope.launch {
            val reads = CoroutineScope(coroutineContext + Job(coroutineContext.job))
            val end = try {
                work(source(reads))
            } catch (e: Exception) {
                // The app's own sentence for a failure nothing above named; the lists show what was exported.
                TimesheetExportUi(ownerOf(session), message = context.getString(R.string.timesheet_export_read_failed), failed = true)
            } finally {
                reads.cancel()
            }
            ui.value = end
        }
    }

    private fun words(): TimesheetExportWords {
        fun text(id: Int) = context.getString(id)
        return TimesheetExportWords(
            rules = text(R.string.engine_failed),
            readFailed = text(R.string.timesheet_export_read_failed),
            notSignedOff = text(R.string.timesheet_export_not_signed_off),
            taxIdsFailed = text(R.string.timesheet_export_tax_ids_failed),
            taxIdsUnread = { name -> context.getString(R.string.timesheet_export_tax_ids_unread, name) },
            stampFailed = { name, reason -> context.getString(R.string.timesheet_export_stamp_failed, name, reason) },
            stampUnconfirmed = { name -> context.getString(R.string.timesheet_export_stamp_unconfirmed, name) },
            stoppedUnconfirmed = { name -> context.getString(R.string.timesheet_export_stopped_unconfirmed, name) },
            exportedAlready = text(R.string.timesheet_export_exported_already),
            pdfFailed = text(R.string.timesheet_export_pdf_failed),
            downloadFailed = { name -> context.getString(R.string.timesheet_export_download_failed, name) },
            emailUnconfirmed = text(R.string.timesheet_export_email_unconfirmed),
            emailStillSending = text(R.string.timesheet_export_email_still_sending),
            emailNoConnection = text(R.string.timesheet_export_email_no_connection),
            emailNotSignedIn = text(R.string.timesheet_export_email_not_signed_in),
            emailNotConfigured = text(R.string.timesheet_export_email_not_configured),
            personGone = text(R.string.timesheet_export_person_gone),
        )
    }
}
