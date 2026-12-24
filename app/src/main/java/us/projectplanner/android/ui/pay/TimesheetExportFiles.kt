package us.projectplanner.android.ui.pay

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import us.projectplanner.android.R

/**
 * An exported timesheet PDF's own FileProvider (manifest authority `{applicationId}.timesheetfiles`), reading only
 * `cache/timesheets` (`res/xml/timesheet_file_paths.xml`): the PDF handed to the share sheet. No storage permission.
 */
class TimesheetFileProvider : FileProvider(R.xml.timesheet_file_paths)

/** Download PDF's file (parity A66): written to `cache/timesheets`, handed to the share sheet, removed later. */
object TimesheetExportFiles {
    private const val CLEAN_AFTER_MS = 10 * 60 * 1000L

    private fun folder(context: Context) = File(context.cacheDir, "timesheets")

    fun write(context: Context, fileName: String, bytes: ByteArray): File {
        val dir = folder(context).apply { mkdirs() }
        return File(dir, File(fileName).name).apply { writeBytes(bytes) }
    }

    /** Removes PDFs older than ten minutes: a share sheet may still be reading a newer one. */
    fun clean(context: Context, nowMs: Long = System.currentTimeMillis()) {
        folder(context).listFiles()?.filter { nowMs - it.lastModified() > CLEAN_AFTER_MS }?.forEach { it.delete() }
    }

    /** The share sheet with a read-only copy of [file] (iOS `InvoicingShareSheet`). */
    fun share(context: Context, file: File) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, "${context.packageName}.timesheetfiles", file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // No app can take it: nothing happens, as iOS's share sheet with no targets.
        }
    }
}
