package us.projectplanner.android.data

import com.google.firebase.Firebase
import com.google.firebase.storage.storage
import kotlinx.coroutines.tasks.await

/**
 * A stored file's download link, read only (iOS `FirebaseBackend.orgComplianceDownloadURL`: Storage `downloadURL()`).
 * Plumbing: the caller opens the answer only after the rulebook's `safeExternalUrl` accepts it.
 */
fun interface FileLinks {
    /** The link for the Storage object at [path]; throws when it can't be read (no access, missing, offline). */
    suspend fun downloadUrl(path: String): String
}

/** [FileLinks] on Firebase Storage. */
class StorageFileLinks : FileLinks {
    override suspend fun downloadUrl(path: String): String =
        Firebase.storage.reference.child(path).downloadUrl.await().toString()
}
