package us.projectplanner.android.ui.pay

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.UnfinishedExports
import us.projectplanner.android.ui.files.storableFileName

/**
 * An exported timesheet PDF's own FileProvider (manifest authority `{applicationId}.timesheetfiles`), reading only
 * `cache/timesheets` (`res/xml/timesheet_file_paths.xml`): the PDF handed to the share sheet. No storage permission.
 */
class TimesheetFileProvider : FileProvider(R.xml.timesheet_file_paths)

/**
 * The timesheet PDFs that pass through the app's temporary folder (parity A66): Download PDF's file, handed to the share
 * sheet (`cache/timesheets`), and each export's PDF while its backup copy uploads (`cache/timesheet-export`). They hold pay:
 * what is older than ten minutes goes when User timesheets opens, everything goes when nobody is signed in.
 */
object TimesheetExportFiles {
    private const val CLEAN_AFTER_MS = 10 * 60 * 1000L

    /** More than this after the last space or dash is a piece of a long name, not a date. */
    private const val DATED_ENDING_MAX = 20

    private fun shared(cache: File) = File(cache, "timesheets")

    /** Where an export writes a PDF while it uploads. */
    fun uploads(cache: File) = File(cache, "timesheet-export")

    /**
     * [name] short enough for the phone ([storableFileName]), with the date or time it ends in (" 16.09.2026.pdf", "-1791187620.pdf"):
     * without it, two PDFs of one person would be one file.
     */
    private fun keepable(name: String): String {
        val dated = name.drop(name.lastIndexOfAny(charArrayOf(' ', '-')).coerceAtLeast(0))
        return if (dated.length <= DATED_ENDING_MAX) storableFileName(name, ending = dated) else storableFileName(name)
    }

    /** The PDF in the folder it is shared from, or null when the phone could not keep it (no space left): no half of it, with pay in it, stays behind. A name too long to keep is cut ([keepable]). */
    fun writeOrNull(cache: File, fileName: String, bytes: ByteArray, write: (File, ByteArray) -> Unit = File::writeBytes): File? {
        val file = File(shared(cache).apply { mkdirs() }, keepable(File(fileName).name))
        return try {
            write(file, bytes)
            file
        } catch (_: IOException) {
            file.delete()
            null
        }
    }

    /** Removes what is older than ten minutes: a share sheet or an upload may still be reading a newer one. */
    fun clean(cache: File, nowMs: Long = System.currentTimeMillis()) {
        for (folder in listOf(shared(cache), uploads(cache))) {
            folder.listFiles()?.filter { nowMs - it.lastModified() > CLEAN_AFTER_MS }?.forEach { it.delete() }
        }
    }

    /**
     * Each time [uid] says nobody is signed in, also at app start: every PDF goes. The note of an [unfinished] export goes
     * only when somebody signs out: at app start "nobody" may only mean that the sign-in has not been read yet, and the
     * note is there to be shown after a restart (it is kept per account, so nobody else sees it).
     */
    suspend fun clearWhenSignedOut(uid: Flow<String?>, cache: File, unfinished: UnfinishedExports) {
        var wasSignedIn = false
        uid.distinctUntilChanged().collect { signedIn ->
            if (signedIn == null) withContext(Dispatchers.IO) {
                shared(cache).deleteRecursively()
                uploads(cache).deleteRecursively()
                if (wasSignedIn) unfinished.clear()
            }
            wasSignedIn = signedIn != null
        }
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
