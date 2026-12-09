package us.projectplanner.android.data

import com.google.firebase.Firebase
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storage
import kotlinx.coroutines.tasks.await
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
