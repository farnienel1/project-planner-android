package us.projectplanner.android.ui.pay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.PayeClaimReportCaptions
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.payeClaimReportCaptions
import us.projectplanner.android.rulebook.siteAuditReportPageLabels
import java.io.File
import java.util.UUID

/** What stands round a report's rows: the [captions] of its heading, the company's logo and name, and "Page 1 of 2" on each page. */
class OvertimeReportFrame(val captions: PayeClaimReportCaptions, val brand: PayReportBrand?, val pageLabels: List<String>)

/** A saved overtime report asked for as a PDF: its rows (`overtimeReportRows`) and its days. */
data class OvertimeReportShare(val rows: JsonObject, val start: String, val end: String) {
    /** iOS `OvertimeReportPDFBuilder.makeFile`: "overtime-2026-10-26-2026-11-25.pdf". */
    val fileName: String get() = "overtime-$start-$end.pdf"
}

/** Share PDF on Past PAYE payruns: the [report] asked for, until the share sheet has it, and whether the last one could not be made. */
data class OvertimeReportSharing(val report: OvertimeReportShare? = null, val failed: Boolean = false)

/**
 * A saved overtime report's PDF, the same from its range's page and from Past PAYE payruns (iOS `OvertimeReportPDFBuilder`).
 * [brand]: the company's logo and name ([PayReportBrands]).
 */
class OvertimeReportMaker(
    private val engine: RulebookEngine,
    private val brand: suspend (companyName: String) -> PayReportBrand?,
    /** `cache/overtime`, which the app's share sheet may read. */
    private val folder: () -> File,
) {
    /** The PDF of [report]; null when the rulebook had no answer or it could not be written. */
    suspend fun make(report: OvertimeReportShare): File? {
        val content = OvertimeReportContent.from(report.rows) ?: return null
        val captions = engine.payeClaimReportCaptions() ?: return null
        return try {
            val brand = brand(content.companyName)
            val pages = withContext(Dispatchers.IO) { OvertimeReportPdf.pageCount(content, brand) }
            val labels = engine.siteAuditReportPageLabels(pages) ?: return null
            withContext(Dispatchers.IO) {
                // A folder of its own: a share sheet may still be reading the last one of this name.
                val file = File(File(folder(), UUID.randomUUID().toString()).apply { mkdirs() }, report.fileName)
                OvertimeReportPdf.write(file, content, OvertimeReportFrame(captions, brand, labels))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}
