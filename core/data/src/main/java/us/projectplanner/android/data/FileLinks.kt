package us.projectplanner.android.data

import com.google.firebase.Firebase
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * A stored file's download link, read only (iOS `FirebaseBackend.orgComplianceDownloadURL`: Storage `downloadURL()`).
 * Plumbing: the caller opens the answer only after the rulebook's `safeExternalUrl` accepts it.
 */
fun interface FileLinks {
    /**
     * The link for the Storage object at [path]. Throws [FileLinkUnreachable] when there is no connection, and another
     * exception when the file can't be read (missing, no access). The caller sets its own time limit.
     */
    suspend fun downloadUrl(path: String): String
}

/**
 * The link of a file that has just gone up to [path], or null when none has come within [SENT_LINK_MILLIS]: Storage itself goes on
 * trying for minutes once the signal has dropped (known issue #1748). A failure is thrown, as [FileLinks.downloadUrl] throws it.
 */
internal suspend fun FileLinks.ofSentFile(path: String): String? = withTimeoutOrNull(SENT_LINK_MILLIS) { downloadUrl(path) }

private const val SENT_LINK_MILLIS = 15_000L

/**
 * The download link Storage gives now for the file that a stored download [link] is of (iOS
 * `ProfilePhotoAvatar.currentDownloadURL`): the same file sent again gets a new link, so an older copy of it no longer
 * opens. The Storage SDK reads the file out of the link itself. Null for a link that is not to this app's Storage, and
 * when Storage gives none (no connection, no access, file gone) within [CURRENT_LINK_MILLIS].
 */
suspend fun currentStorageLink(link: String): String? = try {
    withTimeoutOrNull(CURRENT_LINK_MILLIS) { Firebase.storage.getReferenceFromUrl(link).downloadUrl.await().toString() }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

private const val CURRENT_LINK_MILLIS = 10_000L

/** No connection to Storage: the page says "check your connection" rather than "cannot be opened". */
class FileLinkUnreachable(cause: Throwable? = null) : Exception(cause)

/** [FileLinks] on Firebase Storage. */
class StorageFileLinks : FileLinks {
    override suspend fun downloadUrl(path: String): String = try {
        Firebase.storage.reference.child(path).downloadUrl.await().toString()
    } catch (e: StorageException) {
        // Storage retries a dropped connection until its limit, then gives this code (or an IOException cause).
        if (e.errorCode == StorageException.ERROR_RETRY_LIMIT_EXCEEDED || e.cause is IOException) throw FileLinkUnreachable(e)
        throw e
    }
}
