package us.projectplanner.android.ui.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/*
 * The file picker's plumbing, shared by every screen that copies a picked file into the app's cache before it is
 * checked and uploaded: PAYE claim evidence (`ui/pay/ClaimsScreens.kt`), Insurance & accreditations
 * (`ui/compliance/InsuranceAccreditationsScreen.kt`) and a sub contractor's documents
 * (`ui/subcontractors/SubcontractorsScreens.kt`). No rule lives here: what may be uploaded is `uploadAllowed`'s
 * answer, and what a file with no name is called is the rulebook write builder's.
 */

/**
 * What the picker says of a picked file: its display name, its size when known, and its type. [name] is empty when the
 * picker gives none: each caller passes the empty name on, so the rulebook's builder names the entry itself (never an
 * Android word such as "file").
 */
internal class PickedFacts(val name: String, val size: Long?, val type: String?)

/** Reads the display name and size (`OpenableColumns`) and the type of [uri], off the main thread. Null when it can't be read. */
internal suspend fun pickedFacts(context: Context, uri: Uri): PickedFacts? = withContext(Dispatchers.IO) {
    try {
        val resolver = context.contentResolver
        var name: String? = null
        var size: Long? = null
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getString)
                size = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getLong)
            }
        }
        PickedFacts(name?.trim().orEmpty(), size?.takeIf { it >= 0 }, resolver.getType(uri))
    } catch (e: Exception) {
        null
    }
}

/**
 * Copies [uri] into [folder] off the main thread, as `{prefix}-{random}-{name}` (`{prefix}-{random}` for an empty
 * [name]). [folder] is resolved on the IO thread too, so a caller's `mkdirs()` never runs on the main thread. The
 * cache file keeps at most the last 60 characters of the display name (with its extension); the name the person sees
 * is unchanged. Null, with no part-written copy left behind, when the file cannot be read. Cancelled while it copies
 * (the pick discarded or replaced), the copy is deleted too: it is the file as picked, a photo's location and all.
 */
internal suspend fun copyPicked(context: Context, uri: Uri, folder: () -> File, prefix: String, name: String): File? {
    var made: File? = null
    return try {
        withContext(Dispatchers.IO) {
            val safe = name.replace('/', '-').replace('\\', '-').takeLast(60)
            val file = File(folder(), if (safe.isEmpty()) "$prefix-${UUID.randomUUID()}" else "$prefix-${UUID.randomUUID()}-$safe")
            made = file
            try {
                context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: error("unreadable")
                file
            } catch (e: Exception) {
                file.delete()
                null
            }
        }
    } catch (e: CancellationException) {
        made?.delete()
        throw e
    }
}
