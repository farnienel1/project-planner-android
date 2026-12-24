package us.projectplanner.android.ui.pay.claims

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import androidx.exifinterface.media.ExifInterface
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.payeClaimEvidencePages
import us.projectplanner.android.rulebook.payeClaimEvidencePagesText
import us.projectplanner.android.rulebook.payeClaimReportCaptions
import us.projectplanner.android.rulebook.payeClaimReportRows
import us.projectplanner.android.rulebook.siteAuditReportPageLabels
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.pay.PayReportBrand
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min

/**
 * A4 pages drawn with Android's [PdfDocument] (owner Q33): text that wraps, a page footer, images fitted to a box.
 * Draws the personal site audit copy; the claim report ([ClaimReportPages]) and the pages that show a photo share its
 * colours and its picture and PDF reading. Sizes are PDF points, as iOS draws them.
 */
internal class PdfPages(private val footer: String) {
    val document = PdfDocument()
    private var page: PdfDocument.Page? = null
    var canvas: Canvas? = null
        private set
    var y = MARGIN
    var number = 0
        private set

    fun newPage() {
        finish()
        number += 1
        val next = document.startPage(PdfDocument.PageInfo.Builder(WIDTH.toInt(), HEIGHT.toInt(), number).create())
        page = next
        canvas = next.canvas
        y = MARGIN
    }

    /** Room left above the footer. */
    val room: Float get() = HEIGHT - MARGIN - FOOTER - y

    fun finish() {
        val open = page ?: return
        val c = open.canvas
        val paint = text(8f, SLATE)
        c.drawText(footer, MARGIN, HEIGHT - MARGIN / 2, paint)
        val n = number.toString()
        c.drawText(n, WIDTH - MARGIN - paint.measureText(n), HEIGHT - MARGIN / 2, paint)
        document.finishPage(open)
        page = null
        canvas = null
    }

    /** Draws [value] wrapped to [width] at ([x], [y]); returns its height. Starts a new page first when it does not fit. */
    fun paragraph(value: String, size: Float, colour: Int, bold: Boolean = false, x: Float = MARGIN, width: Float = CONTENT, advance: Boolean = true): Float {
        if (value.isBlank()) return 0f
        val layout = layout(value, text(size, colour, bold), width)
        if (advance && layout.height > room && y > MARGIN) newPage()
        val c = canvas ?: return 0f
        c.save()
        c.translate(x, y)
        layout.draw(c)
        c.restore()
        if (advance) y += layout.height
        return layout.height.toFloat()
    }

    /** Draws [bitmap] fitted inside the rest of the page, centred. */
    fun image(bitmap: Bitmap) {
        val c = canvas ?: return
        val boxW = CONTENT
        val boxH = room
        if (boxH <= 0f) return
        val scale = min(boxW / bitmap.width, boxH / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        val left = MARGIN + (boxW - w) / 2
        c.drawBitmap(bitmap, null, RectF(left, y, left + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
        y += h
    }

    fun write(file: File) {
        finish()
        file.outputStream().use { document.writeTo(it) }
        document.close()
    }

    companion object {
        const val WIDTH = 595.28f
        const val HEIGHT = 841.89f
        const val MARGIN = 28f
        const val FOOTER = 14f
        const val CONTENT = WIDTH - 2 * MARGIN
        val NAVY = Color.rgb(14, 31, 51)
        val CYAN = Color.rgb(43, 187, 239)
        val SLATE = Color.rgb(92, 107, 128)
        val HAIRLINE = Color.rgb(237, 237, 237)
        val PANEL = Color.rgb(246, 246, 246)
        val WARN = Color.rgb(153, 77, 0)
        val WARN_FILL = Color.rgb(255, 246, 232)

        fun text(size: Float, colour: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            color = colour
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        fun layout(value: String, paint: TextPaint, width: Float): StaticLayout =
            StaticLayout.Builder.obtain(value, 0, value.length, paint, width.toInt().coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .build()

        /**
         * Decodes an image no larger than [maxSide] on its longer side (sampled), turned upright by its EXIF orientation
         * (as iOS draws a `UIImage`), or null.
         */
        fun decode(file: File, maxSide: Int = 1600): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            return upright(file, bitmap)
        }

        /** [bitmap] turned and mirrored as [file]'s EXIF orientation says; the same bitmap when it needs nothing. */
        fun upright(file: File, bitmap: Bitmap): Bitmap {
            val exif = runCatching { ExifInterface(file.path) }.getOrNull() ?: return bitmap
            val degrees = exif.rotationDegrees
            val flipped = exif.isFlipped
            if (degrees == 0 && !flipped) return bitmap
            val matrix = Matrix().apply {
                if (flipped) postScale(-1f, 1f)
                postRotate(degrees.toFloat())
            }
            val turned = runCatching { Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true) }.getOrNull() ?: return bitmap
            if (turned !== bitmap) bitmap.recycle()
            return turned
        }

        /** Whether [file] looks like a picture the phone can read ([decode] may still fail on a damaged one). */
        fun isPicture(file: File): Boolean = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeFile(file.path, it) }.let { it.outWidth > 0 && it.outHeight > 0 }

        /** How many pages the PDF [file] has; 0 when it cannot be read. */
        fun pdfPageCount(file: File): Int = try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor -> PdfRenderer(descriptor).use { it.pageCount } }
        } catch (e: Exception) {
            0
        }

        /**
         * Renders the pages of the PDF [file] one at a time (about 150 dpi, at most [MAX_PDF_PAGE_PX] on the longer
         * side, as the in-app viewer caps them) and hands each to [draw] with its own width and height in points,
         * recycling it after: only one page bitmap is held at once. False when the file cannot be read or has no pages.
         */
        fun eachPdfPage(file: File, draw: (Bitmap, Int, Int) -> Unit): Boolean = try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    if (renderer.pageCount == 0) return false
                    for (index in 0 until renderer.pageCount) {
                        renderer.openPage(index).use { page ->
                            val scale = min(150f / 72f, MAX_PDF_PAGE_PX.toFloat() / maxOf(page.width, page.height, 1))
                            val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                draw(bitmap, page.width, page.height)
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    true
                }
            }
        } catch (e: Exception) {
            false
        }

        /** The in-app viewer's cap on a rendered PDF page (`FileViewer`'s `MAX_PDF_PAGE_PX`). */
        const val MAX_PDF_PAGE_PX = 1440
    }
}

/**
 * The price work / expenses claim report PDF (iOS `PayeClaimReportPDF.makeFile`), drawn by [ClaimReportPages]. Every word on
 * it is the rulebook's: `payeClaimReportRows`, `PAYE_CLAIM_REPORT_CAPTIONS`, `payeClaimEvidencePages` (one page per piece of
 * evidence), `payeClaimEvidencePagesText`, `siteAuditReportPageLabel` and the two evidence notes. [brand]: the company logo
 * and name ([PayReportBrands]); null when there is no answer, and the company is then under "Company" only.
 */
class ClaimReportPdf(
    private val engine: RulebookEngine,
    private val timeZone: String,
    private val fetch: suspend (path: String) -> FetchOutcome,
    private val brand: suspend (companyName: String) -> PayReportBrand?,
    private val folder: () -> File,
) : ClaimPdfMaker {
    override suspend fun make(report: JsonObject, generatedByName: String?, words: ClaimWords): ClaimPdf? {
        val rows = engine.payeClaimReportRows(report, timeZone, generatedByName) ?: return null
        val pages = engine.payeClaimEvidencePages(report) ?: return null
        val captions = engine.payeClaimReportCaptions() ?: return null
        val content = ClaimReportContent.of(report.text("kind").orEmpty(), rows, captions)
        val files = HashMap<String, File>()
        return try {
            // The logo loads beside the evidence, which is read before anything is drawn (as iOS).
            val logo = coroutineScope {
                val loading = async { brand(content.company) }
                for (page in pages) {
                    val path = page.text("path") ?: continue
                    if (page.text("drawAs") == "listed" || path in files) continue
                    (fetch(path) as? FetchOutcome.Fetched)?.let { files[path] = it.file }
                }
                loading.await()
            }
            var listed = 0
            fun unread(text: String) = ClaimEvidenceContent.Note(text).also { listed += 1 }
            val evidence = pages.map { page ->
                val file = files[page.text("path")]
                ClaimReportContent.heading(page) to when {
                    page.text("drawAs") == "listed" -> unread(words.notDrawnNote)
                    file == null -> unread(words.unreadableNote)
                    page.text("drawAs") == "image" -> if (withContext(Dispatchers.IO) { PdfPages.isPicture(file) }) ClaimEvidenceContent.Image(file) else unread(words.notDrawnNote)
                    else -> {
                        val count = withContext(Dispatchers.IO) { PdfPages.pdfPageCount(file) }
                        if (count == 0) unread(words.unreadableNote)
                        else ClaimEvidenceContent.Pdf(file, count, engine.payeClaimEvidencePagesText(count) ?: return null)
                    }
                }
            }
            val total = withContext(Dispatchers.IO) { ClaimReportPages(content, logo, emptyList(), words) { _, _, _ -> null }.apply { draw(evidence) }.number }
            val labels = engine.siteAuditReportPageLabels(total) ?: return null
            withContext(Dispatchers.IO) { write(report, content, logo, labels, words, evidence, listed) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            files.values.forEach { it.delete() }
        }
    }

    private fun write(
        report: JsonObject, content: ClaimReportContent, logo: PayReportBrand?, labels: List<String>, words: ClaimWords,
        evidence: List<Pair<ClaimEvidenceHeading, ClaimEvidenceContent>>, listed: Int,
    ): ClaimPdf {
        val document = PdfDocument()
        try {
            var open: PdfDocument.Page? = null
            val pages = ClaimReportPages(content, logo, labels, words) { number, width, height ->
                open?.let(document::finishPage)
                document.startPage(PdfDocument.PageInfo.Builder(width, height, number).create()).also { open = it }.canvas
            }
            pages.draw(evidence)
            open?.let(document::finishPage)
            // iOS `makeFile`'s file name: kind, the person's name dashed, the range.
            val kind = if (content.priceWork) "price-work" else "expenses"
            val name = report.text("userName").orEmpty().replace(" ", "-").replace("/", "-").ifEmpty { "report" }
            val file = File(folder().apply { mkdirs() }, "$kind-$name-${report.text("rangeStart").orEmpty()}-${report.text("rangeEnd").orEmpty()}.pdf")
            file.outputStream().use(document::writeTo)
            return ClaimPdf(file, listed + pages.failed)
        } finally {
            document.close()
        }
    }
}
