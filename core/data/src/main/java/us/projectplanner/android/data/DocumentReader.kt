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
     * The server copy, else this phone's cached copy when the server gave no answer: no connection, or none within 8 seconds.
     * A read the server refused stays refused ([DocumentRead.Failed.refused]), whatever the copy says.
     */
    suspend fun serverThenCache(path: String): DocumentRead

    /**
     * [serverThenCache], but this phone's copy also counts after a refusal. Only for who the person signed in is and which
     * companies are theirs, which the rulebook judges itself (RULEBOOK §14: a cached membership counts at any age), for
     * whether a notice this phone wrote is there already, and for whether a claim still names a photo this phone sent up
     * (the read of a claim that is gone is refused). Never for what a page shows. A reader that takes no copy after a refusal
     * answers as [serverThenCache].
     */
    suspend fun serverThenCacheEvenRefused(path: String): DocumentRead = serverThenCache(path)

    /** The server copy only. iOS `sessionProbeDocument`: [PROBE_LIMIT], and a timeout is a failed read. */
    suspend fun serverOnly(path: String): DocumentRead

    companion object {
        val PROBE_LIMIT = 2.5.seconds
    }
}

class FirestoreDocumentReader internal constructor(
    private val serverLimit: Duration = 8.seconds,
    private val probeLimit: Duration = DocumentReader.PROBE_LIMIT,
    /** The cache is on this phone; it answers in milliseconds or not at all. */
    private val cacheLimit: Duration = 2.seconds,
    /** The document at a path as the server, or this phone's cache, has it; throws when that source has no answer. */
    private val get: suspend (path: String, source: Source) -> DocumentRead,
) : DocumentReader {
    constructor(db: FirebaseFirestore) : this(get = { path, source -> db.document(path).get(source).await().toRead(fromCache = source == Source.CACHE) })

    override suspend fun serverThenCache(path: String): DocumentRead = read(path, copyWhenRefused = false)

    override suspend fun serverThenCacheEvenRefused(path: String): DocumentRead = read(path, copyWhenRefused = true)

    private suspend fun read(path: String, copyWhenRefused: Boolean): DocumentRead {
        val server = attempt(serverLimit) { get(path, Source.SERVER) }
        if (server !is DocumentRead.Failed || (server.refused && !copyWhenRefused)) return server
        val cached = attempt(cacheLimit) { get(path, Source.CACHE) }
        return if (cached is DocumentRead.Failed) server else cached
    }

    override suspend fun serverOnly(path: String): DocumentRead = attempt(probeLimit) { get(path, Source.SERVER) }

    /** Runs [block] with a time limit. A failure or timeout is an answer; only the caller's own cancellation is thrown. */
    private suspend fun attempt(limit: Duration, block: suspend () -> DocumentRead): DocumentRead = try {
        withTimeoutOrNull(limit) { block() } ?: DocumentRead.Failed(TimeoutException("took longer than $limit"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DocumentRead.Failed(e)
    }
}

private fun DocumentSnapshot.toRead(fromCache: Boolean): DocumentRead =
    if (exists()) DocumentRead.Found(data.orEmpty(), fromCache) else DocumentRead.Missing
