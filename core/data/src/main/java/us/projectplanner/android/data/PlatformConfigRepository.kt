package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.JsonObject

/**
 * One answer for `platformConfig/app`: [document] null when it is missing or could not be read. [answered] false while
 * only the phone's cache has spoken and it had no copy: the switches are then unknown, not off.
 */
data class PlatformConfigRead(val document: JsonObject?, val answered: Boolean)

/**
 * The `platformConfig/app` document (rulebook §18), live. Anyone may read it, signed out too, so the forced-update gate
 * runs before sign-in. Emits null when the document is missing or can't be read: the rulebook never blocks on that.
 * The path is the rulebook's `PLATFORM_CONFIG_APP_PATH`, passed in by the caller.
 */
class PlatformConfigRepository(private val db: FirebaseFirestore) {
    fun config(path: String): Flow<JsonObject?> = callbackFlow {
        val registration = db.document(path).addSnapshotListener { snapshot, error ->
            trySend(if (error != null || snapshot == null || !snapshot.exists()) null else FirestoreJson.document(snapshot.data))
        }
        awaitClose { registration.remove() }
    }

    /**
     * As [config], but saying whether the answer is known: a cache miss (no copy on the phone, the server not heard
     * from yet) is `answered = false`; a cached copy, the server's answer or a refused read is `answered = true`.
     */
    fun read(path: String): Flow<PlatformConfigRead> = callbackFlow {
        val registration = db.document(path).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            trySend(when {
                error != null || snapshot == null -> PlatformConfigRead(null, answered = true)
                snapshot.exists() -> PlatformConfigRead(FirestoreJson.document(snapshot.data), answered = true)
                else -> PlatformConfigRead(null, answered = !snapshot.metadata.isFromCache)
            })
        }
        awaitClose { registration.remove() }
    }
}
