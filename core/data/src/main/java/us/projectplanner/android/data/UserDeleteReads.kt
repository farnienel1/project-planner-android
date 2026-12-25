package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.textConstant
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One server read for a person delete: what was found, or why it could not be read. */
sealed interface ServerRead<out T> {
    data class Found<T>(val value: T) : ServerRead<T>

    /** The read failed or took too long; [code] is Firestore's error code text (`permission-denied`, …) when it has one. */
    data class Failed(val code: String?, val message: String) : ServerRead<Nothing> {
        /** The security rules turned the read down: asking again cannot help. */
        val refused: Boolean get() = code == "permission-denied"
    }
}

/**
 * The reads a person delete makes before it plans anything (iOS `UserStore.deleteUser`, web `userStore.deleteUser`):
 * every one from the server (`getDocuments(source: .server)`), never the cache, so the plan is built from what is stored.
 * Reading only: which documents are deleted is the rulebook's `userDeleteWrites`.
 */
interface UserDeleteReads {
    /** The document at [path] as rulebook JSON ([FirestoreJson]); `Found(null)` when it does not exist. */
    suspend fun document(path: String): ServerRead<JsonObject?>

    /**
     * The documents of the collection at [collectionPath] whose fields equal [equals] and, when [inField] is set, whose
     * [inField] is one of [inValues] (at most 30, Firestore's `in` limit; the caller splits). [limit] caps the read.
     */
    suspend fun query(
        collectionPath: String,
        equals: List<Pair<String, String>> = emptyList(),
        inField: String? = null,
        inValues: List<String> = emptyList(),
        limit: Long? = null,
    ): ServerRead<List<StoredDocument>>
}

/** [UserDeleteReads] on Firestore, each read from the server with a time limit. */
class FirestoreUserDeleteReads(
    private val engine: RulebookEngine,
    private val db: FirebaseFirestore,
    private val limit: Duration = 15.seconds,
) : UserDeleteReads {
    override suspend fun document(path: String): ServerRead<JsonObject?> = read {
        val snap = db.document(path).get(Source.SERVER).await()
        if (snap.exists()) FirestoreJson.document(snap.data) else null
    }

    override suspend fun query(
        collectionPath: String,
        equals: List<Pair<String, String>>,
        inField: String?,
        inValues: List<String>,
        limit: Long?,
    ): ServerRead<List<StoredDocument>> = read {
        var query: Query = db.collection(collectionPath)
        for ((field, value) in equals) query = query.whereEqualTo(field, value)
        if (inField != null) query = query.whereIn(inField, inValues)
        if (limit != null) query = query.limit(limit)
        query.get(Source.SERVER).await().documents.map { StoredDocument(it.id, FirestoreJson.document(it.data)) }
    }

    private suspend fun <T> read(body: suspend () -> T): ServerRead<T> = readInTime(engine, limit, body)
}

/** [body]'s answer within [limit]; later than that, why in the rulebook's words (`READ_TIMED_OUT_MESSAGE`). */
internal suspend fun <T> readInTime(engine: RulebookEngine, limit: Duration, body: suspend () -> T): ServerRead<T> = try {
    withTimeoutOrNull(limit) { ServerRead.Found(body()) } ?: ServerRead.Failed(null, engine.textConstant("READ_TIMED_OUT_MESSAGE") ?: "Please try again.")
} catch (e: CancellationException) {
    throw e
} catch (e: FirebaseFirestoreException) {
    ServerRead.Failed(e.code.name.lowercase().replace('_', '-'), e.localizedMessage ?: "Please try again.")
} catch (e: Exception) {
    ServerRead.Failed(null, e.localizedMessage ?: "Please try again.")
}
