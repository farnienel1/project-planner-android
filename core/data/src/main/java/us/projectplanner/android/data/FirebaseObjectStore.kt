package us.projectplanner.android.data

import android.net.Uri
import com.google.firebase.Firebase
import com.google.firebase.storage.StorageMetadata
import com.google.firebase.storage.storage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [ObjectStore] on Firebase Storage. [put] uploads the file with its content type and cancels the Storage task when the
 * calling coroutine is cancelled (the screen closed or the person pressed Cancel). iOS: `putPayeClaimData`, whose
 * no-progress watch is a Swift timer (known issue #71: Android leaves a stalled claim upload to Storage's own retry limit
 * and the person's Cancel; a task's files are watched by [AttachmentUploader]). An upload that completes at the moment Cancel lands can lose its success answer here, so callers
 * learn the path before [put] starts ([StorageUploader.upload]'s `onStarting`) and clean up from that.
 */
class FirebaseObjectStore : ObjectStore {
    override suspend fun put(path: String, file: File, contentType: String) = put(path, file, contentType) {}

    override suspend fun put(path: String, file: File, contentType: String, onSent: (Long) -> Unit) {
        val metadata = StorageMetadata.Builder().setContentType(contentType).build()
        val task = Firebase.storage.reference.child(path).putFile(Uri.fromFile(file), metadata)
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { task.cancel() }
            task.addOnProgressListener { onSent(it.bytesTransferred) }
            task.addOnSuccessListener { if (continuation.isActive) continuation.resume(Unit) }
            task.addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
            task.addOnCanceledListener { continuation.cancel() }
        }
    }

    override suspend fun delete(path: String) {
        Firebase.storage.reference.child(path).delete().await()
    }
}
