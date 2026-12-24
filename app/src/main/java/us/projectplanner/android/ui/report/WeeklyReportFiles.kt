package us.projectplanner.android.ui.report

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.WeeklyReport
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.ui.xlsx.XlsxParts
import java.io.File
import java.io.OutputStream
import java.util.UUID

/** One of the report's two files: made, or the rulebook's words for why it could not be. */
sealed interface ReportFile {
    /** [failed]: the words when the copy is no longer on the phone at Share. */
    data class Made(val file: File, val mimeType: String, val failed: String) : ReportFile
    data class Failed(val message: String) : ReportFile
}

/** Both files of one report (iOS `WeeklyReportExportBuilder.ExportURLs`). */
data class ReportFiles(val excel: ReportFile, val pdf: ReportFile)

/** Makes the files of a report. */
fun interface WeeklyReportFileMaker {
    suspend fun make(report: WeeklyReport): ReportFiles
}

/**
 * Writes both files into a folder of their own in the viewer's temporary folder (`cache/viewer/weekly-report-{random}/`,
 * shared read-only through `ViewerFileProvider` and swept with it), so each keeps the rulebook's name in the share sheet.
 * One that cannot be made says so in the rulebook's words; the other is still offered.
 */
class CacheWeeklyReportFiles(private val folder: () -> File) : WeeklyReportFileMaker {
    override suspend fun make(report: WeeklyReport): ReportFiles = withContext(Dispatchers.IO) {
        val dir = File(folder(), "weekly-report-${UUID.randomUUID()}")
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
            excel = written(report.excelName, XlsxParts.MIME_TYPE, WeeklyReportWords.ExcelFailed) { XlsxParts.writeZip(WeeklyReportWorkbook.entries(report.sheetRows), it) },
            pdf = written(report.pdfName, PDF, WeeklyReportWords.PdfFailed) { it.write(WeeklyReportPdf.draw(report).bytes) },
        )
    }

    private companion object {
        const val PDF = "application/pdf"
    }
}
