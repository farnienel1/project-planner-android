package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.KeptBefore
import us.projectplanner.android.rulebook.KeptChangeDecision
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SensitiveProfileWrite
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.keptChangeDecision
import us.projectplanner.android.rulebook.sensitiveProfileChangeFields
import us.projectplanner.android.rulebook.sensitiveProfileFields

/** What [TaxIdsSave.change] came to. */
internal sealed interface TaxIdsChange {
    data object Saved : TaxIdsChange

    /** `sensitiveProfileChangeFields` refused it with this code (`too_long`, `missing_user`). Nothing was written. */
    data class Refused(val error: String) : TaxIdsChange

    /** A change kept through a sign-out, and the numbers changed (or went) since. Nothing was written. */
    data class Overtaken(val decision: KeptChangeDecision) : TaxIdsChange
    data object RulesUnavailable : TaxIdsChange
    data object NotAllowed : TaxIdsChange
    data class Failed(val message: String, val code: String?) : TaxIdsChange
}

/**
 * One person's VAT number and UTR, in two writes and always in this order (known issue #718), as web `saveTaxIds`
 * (`taxIdsService.ts`) and iOS `FirebaseBackend.saveSensitiveProfile`:
 *
 * 1. the private document `users/{personId}/private/taxIds`, whole, with no write metadata (its rules allow only its own
 *    keys). A number that was not touched stays as it is stored now ([change], 1.190.0, point 43);
 * 2. only once the server has that one, the copies older apps kept on `users/{personId}` (`SENSITIVE_PROFILE_FIELDS`)
 *    are removed: anyone who may read that document could read them.
 *
 * The second write never decides the answer. When it fails the save is still saved: the private document already wins
 * on every read, and the next save tries again. When the first one is refused nothing is removed.
 *
 * @param lateScope where a first write the server confirms after its wait (or after its page closed) is followed by the
 *   second.
 */
internal class TaxIdsSave(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val lateScope: CoroutineScope,
) {
    /**
     * Changes [vatNumber] and [utrNumber] of a person who is stored already (null: not touched; "": taken off), in one
     * transaction: the document at [path] (`sensitiveProfileDocPath`), or the older copies on `users/{personId}` when there
     * is none, then `sensitiveProfileChangeFields` written whole. Then [removeOldCopies]. Online only, as every transaction.
     *
     * [kept]: the change waited on this phone through a sign-out; what the phone had then. `keptChangeDecision` is asked first.
     * [stillHere]: asked before the old copies go; false once [uid] is signed out, whose write that would no longer be.
     */
    suspend fun change(
        personId: String, path: String, vatNumber: String?, utrNumber: String?, uid: String, trigger: String, kept: KeptBefore? = null, stillHere: () -> Boolean = { true },
    ): TaxIdsChange {
        val result = writer.transaction<TaxIdsChange>(uid, trigger) {
            val privateDoc = read(path)
            val legacy = if (privateDoc == null) read("users/$personId") else null
            if (kept != null) {
                // Both numbers as they are stored now, in the shape a save writes them.
                val now = engine.sensitiveProfileChangeFields(privateDoc, legacy, null, null, uid) ?: noAnswer()
                val after = JsonObject(listOfNotNull(vatNumber?.let { VAT to JsonPrimitive(it) }, utrNumber?.let { UTR to JsonPrimitive(it) }).toMap())
                val live = (now as? SensitiveProfileWrite.Fields)?.fields ?: JsonObject(emptyMap())
                when (val decision = engine.keptChangeDecision(kept, after, live, tombstoned = false) ?: noAnswer()) {
                    KeptChangeDecision.SEND -> Unit
                    KeptChangeDecision.ALREADY_SAVED -> return@transaction TaxIdsChange.Saved
                    KeptChangeDecision.REFUSE_CHANGED, KeptChangeDecision.GONE -> return@transaction TaxIdsChange.Overtaken(decision)
                }
            }
            when (val built = engine.sensitiveProfileChangeFields(privateDoc, legacy, utrNumber, vatNumber, uid) ?: noAnswer()) {
                is SensitiveProfileWrite.Refused -> TaxIdsChange.Refused(built.error)
                is SensitiveProfileWrite.Fields -> {
                    set(path, built.fields, withMetadata = false, serverTimeFields = listOf(UPDATED_AT))
                    TaxIdsChange.Saved
                }
            }
        }
        return when (result) {
            is TransactionResult.Committed -> {
                if (result.value == TaxIdsChange.Saved && stillHere()) removeOldCopies(personId, uid, trigger)
                result.value
            }
            TransactionResult.RulesUnavailable -> TaxIdsChange.RulesUnavailable
            TransactionResult.NotAllowed -> TaxIdsChange.NotAllowed
            is TransactionResult.Failed -> TaxIdsChange.Failed(result.message, result.code)
        }
    }

    /**
     * Writes a new person's [fields] (`sensitiveProfileWriteFields`) whole at [path] (`sensitiveProfileDocPath`), then
     * [removeOldCopies].
     */
    suspend fun save(personId: String, path: String, fields: JsonObject, uid: String): WriteResult {
        val result = writer.setDocument(
            path = path,
            fields = fields,
            uid = uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = false,
            serverTimeFields = listOf(UPDATED_AT),
            onSettledAfterTimeout = { error ->
                if (error == null) lateScope.launch { removeOldCopies(personId, uid, SyncWriteTrigger.USER_ACTION) }
            },
        )
        if (result == WriteResult.Saved) removeOldCopies(personId, uid, SyncWriteTrigger.USER_ACTION)
        return result
    }

    /**
     * Removes `SENSITIVE_PROFILE_FIELDS` from `users/{personId}`, a partial update with the write metadata (RULEBOOK §1).
     * Asked for only after the private document is confirmed. With no rulebook answer nothing is written.
     */
    suspend fun removeOldCopies(personId: String, uid: String, trigger: String): WriteResult {
        val fields = engine.sensitiveProfileFields() ?: return WriteResult.RulesUnavailable
        return writer.update(
            path = "users/$personId",
            write = RulebookWrite(JsonObject(emptyMap()), remove = fields),
            uid = uid,
            trigger = trigger,
            withMetadata = true,
        )
    }

    private companion object {
        const val VAT = "vatNumber"
        const val UTR = "utrNumber"

        /** The server-time field the rules ask for on the private document. */
        const val UPDATED_AT = "updatedAt"
    }
}
