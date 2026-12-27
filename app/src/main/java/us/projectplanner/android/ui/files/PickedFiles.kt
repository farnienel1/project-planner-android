package us.projectplanner.android.ui.files

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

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

/** How long a cloud drive has for the first bytes of a picked file: some fetch the whole file before they give any. */
private const val FIRST_BYTES_MS = 15 * 60_000L

/** How long for the next ones, as an upload's (60 seconds). */
private const val NEXT_BYTES_MS = 60_000L

/** The quiet is counted in steps of this ([unlessItHangs]). */
private const val QUIET_STEP_MS = 5_000L

/** Not a small step: the caller is told of each. */
private const val COPIED_AT_ONCE = 64 * 1024

/**
 * [work]'s answer, or null once it has been quiet for [quietMs] (at first for [firstMs]): counted from the last time it said that
 * more had come and not from its start, so a big file on a slow line is never cut off. Counted in short steps: Android freezes the
 * app in the background and the clock goes on, and that time is one step however long it was. It runs apart from the caller, who goes on
 * at once when it is given up or cancelled: a read that hangs in a cloud drive cannot be stopped, and `withContext` would wait
 * for its end. Its `isActive` is false from then on, and [letGo] is told: a drive that listens stops, and gives its thread back.
 */
internal suspend fun <T : Any> unlessItHangs(
    firstMs: Long = FIRST_BYTES_MS, quietMs: Long = NEXT_BYTES_MS, io: CoroutineDispatcher = Dispatchers.IO, letGo: () -> Unit = {},
    work: suspend CoroutineScope.(moreCame: () -> Unit) -> T?,
): T? {
    val signs = Channel<Unit>(Channel.CONFLATED)
    // Counted as well: a sign that comes just as a step ends is taken from [signs] and lost with the step.
    val came = AtomicInteger()
    val apart = CoroutineScope(io).async {
        try {
            this.work {
                came.incrementAndGet()
                signs.trySend(Unit)
            }
        } finally {
            signs.close()
        }
    }
    try {
        var limit = firstMs
        var quiet = 0L
        var counted = 0
        while (true) {
            val step = minOf(QUIET_STEP_MS, limit - quiet)
            val more = withTimeoutOrNull(step) { signs.receiveCatching().isSuccess }
            if (more == false) break
            val now = came.get()
            if (now != counted) {
                counted = now
                quiet = 0
                limit = quietMs
            } else if (more == null) {
                quiet += step
                // Frozen in this last step, the app hears the limit first when it goes on: the finished copy, or a sign, may be there already.
                if (quiet >= limit) {
                    if (signs.tryReceive().isClosed) break
                    if (came.get() == counted) return null
                }
            }
        }
        return apart.await()
    } finally {
        val stillAsking = apart.isActive
        apart.cancel()
        if (stillAsking) letGo()
    }
}

/** Deletes what is over a day old in [folder], left behind when the app was closed; a page's own ([keepForPage]) stays longer. */
internal suspend fun clearDayOld(folder: () -> File) {
    withContext(Dispatchers.IO) {
        val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        folder().listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.delete() }
    }
}

/** Reads the display name and size (`OpenableColumns`) and the type of [uri], off the main thread. Null when it can't be read, or does not answer. */
internal suspend fun pickedFacts(context: Context, uri: Uri): PickedFacts? {
    val asking = CancellationSignal()
    return unlessItHangs(firstMs = NEXT_BYTES_MS, letGo = asking::cancel) {
        try {
            val resolver = context.contentResolver
            var name: String? = null
            var size: Long? = null
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null, asking)?.use { cursor ->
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
}

/**
 * Copies [uri] into [folder] off the main thread, as `{prefix}-{random}-{name}` (`{prefix}-{random}` for an empty
 * [name]). [folder] is resolved on the IO thread too, so a caller's `mkdirs()` never runs on the main thread. The
 * cache file keeps at most the last 60 characters of the display name (with its extension); the name the person sees
 * is unchanged. Null, with no part-written copy left behind, when the file cannot be read or nothing more of it comes
 * ([unlessItHangs]). Cancelled while it copies (the pick discarded or replaced), the copy is deleted too: it is the file as
 * picked, a photo's location and all.
 */
internal suspend fun copyPicked(context: Context, uri: Uri, folder: () -> File, prefix: String, name: String): File? {
    val opening = CancellationSignal()
    // `openInputStream` does the same without a signal: a drive that hangs in opening the file could then not be told to stop.
    return copyWhole({ context.contentResolver.openAssetFileDescriptor(uri, "r", opening)?.createInputStream() }, letGo = opening::cancel) {
        val safe = name.replace('/', '-').replace('\\', '-').takeLast(60)
        File(folder(), if (safe.isEmpty()) "$prefix-${UUID.randomUUID()}" else "$prefix-${UUID.randomUUID()}-$safe")
    }
}

/** All that [open] gives, in the file that [place] names; both are asked off the main thread. Null as [copyPicked]. [letGo] as in [unlessItHangs]. */
internal suspend fun copyWhole(open: () -> InputStream?, letGo: () -> Unit = {}, place: () -> File): File? {
    val made = AtomicReference<File>()
    val reading = AtomicReference<InputStream>()
    var whole: File? = null
    try {
        whole = unlessItHangs(letGo = letGo) { moreCame ->
            val file = place()
            made.set(file)
            val copied = try {
                open()?.use { input ->
                    reading.set(input)
                    file.outputStream().use { out ->
                        val bytes = ByteArray(COPIED_AT_ONCE)
                        while (isActive) {
                            val read = input.read(bytes)
                            if (read < 0) break
                            out.write(bytes, 0, read)
                            moreCame()
                        }
                    }
                } != null
            } catch (e: Exception) {
                false
            }
            // Nobody waits any more, and it only ended now: nobody else deletes it.
            if (!isActive) file.delete()
            file.takeIf { copied }
        }
        return whole
    } finally {
        if (whole == null) {
            made.get()?.delete()
            // Closed, a read that hangs may end, and with it its thread.
            reading.get()?.let { CoroutineScope(Dispatchers.IO).launch { runCatching { it.close() } } }
        }
    }
}
