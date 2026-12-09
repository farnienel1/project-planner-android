package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.JsonObject

/**
 * One answer of `platformConfig/app` with where it came from: [config] is null when the document is missing or the read
 * failed; [fromCache] is true while only the phone's cache has answered; [failed] is true when the read was refused or
 * broke (then [config] is null).
 */
data class PlatformConfigSnapshot(val config: JsonObject?, val fromCache: Boolean, val failed: Boolean)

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
     * Like [config], but says whether the answer came from the server, the phone's cache or an error, and includes the
     * server's confirmation of an unchanged cached answer (`MetadataChanges.INCLUDE`). For callers that must not take a
     * cache-only "no document" as read (the Annual leave report's private-pay switch, as iOS reads it from the server).
     */
    fun configSnapshots(path: String): Flow<PlatformConfigSnapshot> = callbackFlow {
        val registration = db.document(path).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            trySend(
                when {
                    error != null || snapshot == null -> PlatformConfigSnapshot(null, fromCache = true, failed = true)
                    else -> PlatformConfigSnapshot(
                        if (snapshot.exists()) FirestoreJson.document(snapshot.data) else null,
                        fromCache = snapshot.metadata.isFromCache,
                        failed = false,
                    )
                },
            )
        }
        awaitClose { registration.remove() }
    }
}
