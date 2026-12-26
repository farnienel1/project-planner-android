package us.projectplanner.android.data

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeoutException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One document read: found (with its data), missing, or failed. */
sealed interface DocumentRead {
    data class Found(val data: Map<String, Any?>, val fromCache: Boolean) : DocumentRead
    data object Missing : DocumentRead
    /** [refused]: the security rules said no, as opposed to no answer (no connection). */
    data class Failed(
        val error: Throwable,
        val refused: Boolean = error is FirebaseFirestoreException && error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED,
    ) : DocumentRead
}

/** Single-document reads, timed like iOS. Reading only: what a field means is the rulebook's job. */
interface DocumentReader {
    /**
     * The server copy, else this phone's cached copy. iOS reads `users/{uid}` and `organizations/{id}` this way, with
     * an 8-second server limit.
     */
    suspend fun serverThenCache(path: String): DocumentRead

    /** The server copy only. iOS `sessionProbeDocument`: [PROBE_LIMIT], and a timeout is a failed read. */
    suspend fun serverOnly(path: String): DocumentRead

    companion object {
        val PROBE_LIMIT = 2.5.seconds
    }
}

class FirestoreDocumentReader(
    private val db: FirebaseFirestore,
    private val serverLimit: Duration = 8.seconds,
    private val probeLimit: Duration = DocumentReader.PROBE_LIMIT,
    /** The cache is on this phone; it answers in milliseconds or not at all. */
    private val cacheLimit: Duration = 2.seconds,
) : DocumentReader {
    override suspend fun serverThenCache(path: String): DocumentRead {
        val ref = db.document(path)
        val server = attempt(serverLimit) { ref.get(Source.SERVER).await() }
        server.getOrNull()?.let { return it.toRead(fromCache = false) }
        val cached = attempt(cacheLimit) { ref.get(Source.CACHE).await() }
        cached.getOrNull()?.let { return it.toRead(fromCache = true) }
        return DocumentRead.Failed(server.exceptionOrNull() ?: IllegalStateException("no copy of $path"))
    }

    override suspend fun serverOnly(path: String): DocumentRead {
        val ref = db.document(path)
        val server = attempt(probeLimit) { ref.get(Source.SERVER).await() }
        return server.getOrNull()?.toRead(fromCache = false)
            ?: DocumentRead.Failed(server.exceptionOrNull() ?: IllegalStateException("no answer for $path"))
    }

    private fun DocumentSnapshot.toRead(fromCache: Boolean): DocumentRead =
        if (exists()) DocumentRead.Found(data.orEmpty(), fromCache) else DocumentRead.Missing

    /** Runs [block] with a time limit. A failure or timeout is a result; only the caller's own cancellation is thrown. */
    private suspend fun <T : Any> attempt(limit: Duration, block: suspend () -> T): Result<T> = try {
        withTimeoutOrNull(limit) { block() }?.let { Result.success(it) }
            ?: Result.failure(TimeoutException("took longer than $limit"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}
