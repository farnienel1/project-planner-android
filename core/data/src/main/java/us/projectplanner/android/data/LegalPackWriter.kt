package us.projectplanner.android.data

import com.google.firebase.Timestamp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.LEGAL_PACK_ACCEPTED_AT_TOKEN
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.legalPackAcceptanceWriteFields

/**
 * Records that the person accepted the legal pack: one partial update of `users/{uid}`, as web `LegalPackGate` and
 * iOS `recordLegalPackAcceptance` write it. The fields come from the rulebook (`legalPackAcceptanceWriteFields`, which
 * already carries `updatedBy` / `updatedFrom`); `legalAcceptances` is the record of what was ticked, as both apps add
 * it; [FirestoreWriter] adds the write metadata and the server `updatedAt`.
 */
class LegalPackWriter(private val engine: RulebookEngine, private val writer: FirestoreWriter) {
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
        val set = JsonObject(fields + ("legalAcceptances" to JsonObject(mapOf(
            "saas" to JsonPrimitive(true),
            "dpa" to JsonPrimitive(true),
            "aup" to JsonPrimitive(true),
            "privacy" to JsonPrimitive(true),
            "authorisedToBind" to JsonPrimitive(authorisedToBind),
            "organizationName" to JsonPrimitive(organizationName),
            "email" to JsonPrimitive(email ?: ""),
            "userId" to JsonPrimitive(userId),
        ))))
        val result = writer.update(
            path = "users/$userId",
            write = RulebookWrite(set),
            uid = userId,
            trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = true,
            tokens = mapOf(LEGAL_PACK_ACCEPTED_AT_TOKEN to Timestamp.now()),
            // As iOS (plain `updateData`): the gate stays until the server confirms or refuses.
            wait = null,
        )
        return when (result) {
            WriteResult.Saved, WriteResult.NothingToWrite -> Result.Saved
            // Never with `wait = null`; listed so every result has an answer.
            WriteResult.PendingSync -> Result.Saved
            WriteResult.RulesUnavailable -> Result.RulesUnavailable
            is WriteResult.Refused -> Result.Failed(result.message)
            is WriteResult.Failed -> Result.Failed(result.message)
            WriteResult.NotAllowed -> Result.Failed("Please try again.")
        }
    }
}
