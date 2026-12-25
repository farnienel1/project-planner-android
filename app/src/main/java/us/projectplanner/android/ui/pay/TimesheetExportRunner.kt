package us.projectplanner.android.ui.pay

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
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
import us.projectplanner.android.data.UnfinishedExports
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes

/**
 * Runs an export or a download outside the page (parity A66), so leaving User timesheets neither stops a run nor loses
 * what it came to. One at a time. The work and every decision are [TimesheetExporter]'s.
 */
@Singleton
class TimesheetExportRunner @Inject constructor(
    private val exporter: TimesheetExporter,
    unfinished: UnfinishedExports,
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val states = TimesheetExportStates(unfinished) { context.getString(R.string.timesheet_export_interrupted, it.joinToString()) }

    /** By [ownerOf]. */
    val state: StateFlow<Map<String, TimesheetExportUi>> = states.all

    fun ownerOf(session: Session) = UnfinishedExports.owner(session)

    /** Reads for one run; [source] gets a scope that ends with it. */
    fun export(session: Session, sheets: List<ExportSheet>, includeTaxIds: Boolean, source: (CoroutineScope) -> TimesheetExportSource) {
        if (sheets.isEmpty() || !states.begin(ownerOf(session), TimesheetExportUi(exporting = true), ::held)) return
        run(session, source) { reads ->
            when (val done = exporter.export(session, sheets, includeTaxIds, reads, words()).also { Feedback.saved(FeedbackOutcomes.timesheetExport(it)) }) {
                is ExportOutcome.Stopped -> TimesheetExportUi(message = done.message, failed = true)
                ExportOutcome.RulesUnavailable -> TimesheetExportUi(message = context.getString(R.string.engine_failed), failed = true)
                ExportOutcome.AlreadyRunning -> TimesheetExportUi(message = held(), failed = true)
                is ExportOutcome.Done -> TimesheetExportUi(
                    message = done.message ?: context.resources.getQuantityString(R.plurals.timesheet_export_no_summary, done.stamped, done.stamped),
                    failed = !done.allSent,
                    left = done.left,
                    showExported = done.stamped > 0,
                )
            }
        }
    }

    fun download(session: Session, sheet: ExportSheet, includeTaxIds: Boolean, confirmedRebuild: Boolean, source: (CoroutineScope) -> TimesheetExportSource) {
        if (!states.begin(ownerOf(session), TimesheetExportUi(downloading = sheet.documentId), ::held)) return
        run(session, source) { reads ->
            when (val done = exporter.download(session, sheet, includeTaxIds, confirmedRebuild, reads, words())) {
                is ExportDownload.Ready -> TimesheetExportUi.downloaded(
                    withContext(Dispatchers.IO) { TimesheetExportFiles.writeOrNull(context.cacheDir, done.fileName, done.bytes) },
                    notKept = context.getString(R.string.timesheet_export_download_failed, sheet.personName),
                )
                is ExportDownload.ConfirmRebuild -> TimesheetExportUi(rebuild = sheet to done.message)
                is ExportDownload.Stopped -> TimesheetExportUi(message = done.message, failed = true)
                ExportDownload.RulesUnavailable -> TimesheetExportUi(message = context.getString(R.string.engine_failed), failed = true)
            }
        }
    }

    /** The page took the PDF, or closed the question. */
    fun taken(owner: String) = states.changeIfIdle(owner) { it.copy(share = null, rebuild = null) }

    /** The page went to Exported. */
    fun exportedShown(owner: String) = states.changeIfIdle(owner) { it.copy(showExported = false) }

    /** The page opened again: a PDF or a question from before is not brought back, and an export the app was closed in is told. */
    fun opened(owner: String) {
        states.changeIfIdle(owner) { it.copy(share = null, rebuild = null, showExported = false) }
        scope.launch(Dispatchers.IO) {
            TimesheetExportFiles.clean(context.cacheDir)
            states.tellInterrupted(owner)
        }
    }

    /** "Dismiss" under the words about an export the app was closed in. */
    fun dismiss(owner: String) = states.dismiss(owner)

    private fun held() = context.getString(R.string.timesheet_export_other_running)

    private fun run(session: Session, source: (CoroutineScope) -> TimesheetExportSource, work: suspend (TimesheetExportSource) -> TimesheetExportUi) {
        scope.launch {
            val reads = CoroutineScope(coroutineContext + Job(coroutineContext.job))
            val owner = ownerOf(session)
            val end = try {
                work(source(reads))
            } catch (e: Exception) {
                // Nothing above named this failure. Before the first stamp nothing was exported, and the read's sentence says to try
                // again. From the first stamp on the run is still among the unfinished ones: sheets may be exported, their PDFs unsent.
                states.interrupted(owner) ?: TimesheetExportUi(message = context.getString(R.string.timesheet_export_read_failed), failed = true)
            } finally {
                reads.cancel()
            }
            states.end(owner, end)
        }
    }

    private fun words(): TimesheetExportWords {
        fun text(id: Int) = context.getString(id)
        return TimesheetExportWords(
            rules = text(R.string.engine_failed),
            readFailed = text(R.string.timesheet_export_read_failed),
            notSignedOff = text(R.string.timesheet_export_not_signed_off),
            payUnknown = text(R.string.timesheet_export_pay_unknown),
            payUnread = { name -> context.getString(R.string.timesheet_export_pay_unread, name) },
            stampFailed = { name, reason -> context.getString(R.string.timesheet_export_stamp_failed, name, reason) },
            unconfirmed = text(R.string.timesheet_export_unconfirmed),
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
