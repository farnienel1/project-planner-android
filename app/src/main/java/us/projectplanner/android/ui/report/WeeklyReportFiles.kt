package us.projectplanner.android.ui.report

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.WeeklyReport
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.ui.xlsx.XlsxParts
import java.io.File
import java.io.OutputStream
import java.util.UUID

/** One of the report's two files: made, or the rulebook's words for why it could not be. */
sealed interface ReportFile {
    /** [failed]: the words when the copy is no longer on the phone at Share or Open. */
    data class Made(val file: File, val mimeType: String, val failed: String) : ReportFile
    data class Failed(val message: String) : ReportFile
}

/** Hands the file to [open], the phone's own app for it (`openViewerFile`), unless its copy is no longer on the phone. */
internal fun ReportFile.Made.openWith(open: (File, String) -> Boolean): ReportOpened = when {
    !file.exists() -> ReportOpened.Gone
    open(file, mimeType) -> ReportOpened.Yes
    else -> ReportOpened.NoApp
}

/** What tapping Open on a made file came to. */
enum class ReportOpened {
    /** The phone's own app has it. */
    Yes,

    /** The copy is no longer on the phone. */
    Gone,

    /** No app on the phone can open it. */
    NoApp,
}

/** Both files of one report (iOS `WeeklyReportExportBuilder.ExportURLs`). */
data class ReportFiles(val excel: ReportFile, val pdf: ReportFile)

/** Makes the files of a report. */
fun interface WeeklyReportFileMaker {
    suspend fun make(report: WeeklyReport): ReportFiles
}

/**
 * Writes both files into a folder of their own in the viewer's temporary folder (`cache/viewer/weekly-report-{random}/`,
 * shared read-only through `ViewerFileProvider`), so each keeps the rulebook's name in the share sheet. One that cannot be
 * made says so in the rulebook's words; the other is still offered. They hold pay: what is older than an hour goes before
 * new ones are made, and all of them when nobody is signed in ([clearWhenSignedOut]).
 */
class CacheWeeklyReportFiles(
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** The company logo for the PDF ([WeeklyReportLogo]); null: the heading has the company name only. */
    private val brand: suspend (WeeklyReport) -> WeeklyReportBrand? = { null },
    private val folder: () -> File,
) : WeeklyReportFileMaker {
    override suspend fun make(report: WeeklyReport): ReportFiles = withContext(Dispatchers.IO) {
        StoredFileFetcher.sweepStale(folder(), nowMs())
        val dir = File(folder(), "$PREFIX${UUID.randomUUID()}")
        val logo = brand(report)
        fun written(name: String, mimeType: String, failed: WeeklyReportWords, write: (OutputStream) -> Unit): ReportFile {
            val file = File(dir, name)
            return try {
                dir.mkdirs()
                file.outputStream().use(write)
                ReportFile.Made(file, mimeType, report.words.getValue(failed))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                file.delete()
                ReportFile.Failed(report.words.getValue(failed))
            }
        }
        ReportFiles(
            excel = written(report.excelName, XlsxParts.MIME_TYPE, WeeklyReportWords.ExcelFailed) { XlsxParts.writeZip(WeeklyReportWorkbook.entries(report.workbook, report.moneyFormat), it) },
            pdf = written(report.pdfName, PDF, WeeklyReportWords.PdfFailed) { it.write(WeeklyReportPdf.draw(report, logo).bytes) },
        )
    }

    companion object {
        private const val PDF = "application/pdf"
        private const val PREFIX = "weekly-report-"

        /** Deletes every Weekly report file in [folder] each time [uid] says nobody is signed in, also at app start. */
        suspend fun clearWhenSignedOut(uid: Flow<String?>, folder: () -> File) = uid.distinctUntilChanged().collect { signedIn ->
            if (signedIn == null) withContext(Dispatchers.IO) {
                folder().listFiles()?.forEach { if (it.name.startsWith(PREFIX)) it.deleteRecursively() }
            }
        }
    }
}
