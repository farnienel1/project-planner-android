package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.JsonObject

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
}
