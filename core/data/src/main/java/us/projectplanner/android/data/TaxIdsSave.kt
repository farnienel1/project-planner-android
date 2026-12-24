package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.sensitiveProfileFields

/**
 * One person's VAT number and UTR, in two writes and always in this order (known issue #718), as web `saveTaxIds`
 * (`taxIdsService.ts`) and iOS `FirebaseBackend.saveSensitiveProfile`:
 *
 * 1. the private document `users/{personId}/private/taxIds`, whole, with no write metadata (its rules allow only its own
 *    keys);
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
    /** Writes [fields] (`sensitiveProfileWriteFields`) whole at [path] (`sensitiveProfileDocPath`), then [removeOldCopies]. */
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
        /** The server-time field the rules ask for on the private document. */
        const val UPDATED_AT = "updatedAt"
    }
}
