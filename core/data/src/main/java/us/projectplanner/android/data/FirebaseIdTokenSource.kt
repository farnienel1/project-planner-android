package us.projectplanner.android.data

import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.cancellation.CancellationException

/**
 * [IdTokenSource] on Firebase Auth, as iOS `watchAuthClaimsMarker`'s closures: only while [uid] is still the signed-in
 * person (`current.uid == uid`). The claims go to the rulebook as JSON, shape only ([FirestoreJson.of]).
 */
class FirebaseIdTokenSource(private val auth: FirebaseAuth) : IdTokenSource {
    override suspend fun claims(uid: String): JsonObject? {
        val user = auth.currentUser?.takeIf { it.uid == uid } ?: return null
        return try {
            FirestoreJson.of(user.getIdToken(false).await().claims) as? JsonObject
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun forceRefresh(uid: String) {
        val user = auth.currentUser?.takeIf { it.uid == uid } ?: throw IllegalStateException("$uid is no longer signed in")
        user.getIdToken(true).await()
    }
}
