package us.projectplanner.android.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.rulebook.LEGAL_PACK_ACCEPTED_AT_TOKEN
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.legalPackAcceptanceWriteFields

/**
 * Records that the person accepted the legal pack: one partial update of `users/{uid}`, as web `LegalPackGate` and
 * iOS `recordLegalPackAcceptance` write it. The fields come from the rulebook (`legalPackAcceptanceWriteFields`);
 * `legalAcceptances` is the record of what was ticked, as both apps add it; `updatedAt` is the server's time.
 */
class LegalPackWriter(private val engine: RulebookEngine, private val db: FirebaseFirestore) {
    sealed interface Result {
        data object Saved : Result
        data object RulesUnavailable : Result
        data class Failed(val message: String) : Result
    }

    suspend fun accept(
        userId: String,
        email: String?,
        organizationName: String,
        version: String,
        authorisedToBind: Boolean,
    ): Result {
        val fields = engine.legalPackAcceptanceWriteFields(userId, version) ?: return Result.RulesUnavailable
        val now = Timestamp.now()
        val write = fields.mapValues { (_, v) -> firestoreValue(v, now) }.toMutableMap()
        write["legalAcceptances"] = mapOf(
            "saas" to true,
            "dpa" to true,
            "aup" to true,
            "privacy" to true,
            "authorisedToBind" to authorisedToBind,
            "organizationName" to organizationName,
            "email" to (email ?: ""),
            "userId" to userId,
        )
        write["updatedAt"] = FieldValue.serverTimestamp()
        return try {
            db.collection("users").document(userId).update(write).await()
            Result.Saved
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Failed(e.localizedMessage?.ifBlank { null } ?: "Please try again.")
        }
    }

    private fun firestoreValue(value: JsonElement, acceptedAt: Timestamp): Any? = when (value) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            value.isString && value.content == LEGAL_PACK_ACCEPTED_AT_TOKEN -> acceptedAt
            value.isString -> value.content
            value.booleanOrNull != null -> value.booleanOrNull
            value.longOrNull != null -> value.longOrNull
            else -> value.doubleOrNull
        }
        is JsonObject -> value.mapValues { (_, v) -> firestoreValue(v, acceptedAt) }
        is JsonArray -> value.map { firestoreValue(it, acceptedAt) }
    }
}
