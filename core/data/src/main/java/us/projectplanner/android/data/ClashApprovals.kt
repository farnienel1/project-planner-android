package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canViewStaffWarnings
import us.projectplanner.android.rulebook.clashApprovalWrites
import us.projectplanner.android.rulebook.clashDocumentsToRemove
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.parseWarningResolutionDocument
import us.projectplanner.android.rulebook.taskViewerRole

/** What one approve, un-approve or dismissal ([WarningDismissals]) came to. The screen words each one (iOS's messages). */
sealed interface ClashApprovalResult {
    /** The server confirmed it. */
    data object Saved : ClashApprovalResult

    /** Firestore holds it and sends it when it can (its wait ran out); the documents show Pending sync. */
    data object PendingSync : ClashApprovalResult

    /** Not an admin or manager (`canViewStaffWarnings`), or the rulebook gave nothing to write. Nothing was written. */
    data object NotAllowed : ClashApprovalResult

    /** Offline: approving and dismissing are online only (`offlineAvailability`). Nothing was written. */
    data object OnlineOnly : ClashApprovalResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : ClashApprovalResult

    /** The server refused it, or it could not be sent ([code]: the Firestore error code text). */
    data class Failed(val message: String, val code: String?) : ClashApprovalResult
}

/**
 * Warnings' clash writes (wave 4 slice 2, parity A34; RULEBOOK §10). The twin of iOS `WarningResolutionStore`'s
 * `approve(_:)` / `commitClashApproval` and `unapprove(_:completion:)`, each written as ONE
 * batch ([FirestoreWriter.batch]). Every document, id and field is the rulebook's:
 *
 * - **Approve for weekly report**: for every pair of the card ([ClashCard.pairs]: each overlapping pair of an operative
 *   cluster, or a manager clash's own pair with its own key), `clashApprovalWrites` →
 *   `organizations/{org}/acceptedBookingClashes/{clashPairKey}` (`{ bookingAId, bookingBId, acceptedByUserId }` + write
 *   metadata + server `acceptedAt`) and `organizations/{org}/warningResolutions/{key}` (`{ resolutionKey, status:
 *   'approved', resolvedByUserId }` + write metadata + server `resolvedAt`). Plain sets (iOS `setData`, web
 *   `batch.set`). `resolvedAt` must be a timestamp (web `firestore.rules` `warningResolutions`); the rulebook gives none,
 *   so Android writes the server's time (owner Q13, 11 Dec; iOS writes the phone's, web the server's; proposal P62).
 *   `acceptedAt` is not in the builder either: web writes the server's time (`acceptedClashStorage.ts`), iOS the phone's;
 *   Android the server's (P62).
 * - **Un-approve**: `clashDocumentsToRemove` for every pair (and, for an operative cluster, the card's own key, as iOS
 *   deletes it too) over the stored `acceptedBookingClashes` rows and `warningResolutions` rows
 *   (`parseWarningResolutionDocument`): every id in both collections deleted.
 *
 * Both are staff only (`taskViewerRole` → `canViewStaffWarnings`, as iOS `canWrite`) and online only
 * (`offlineAvailability('approvals.clash')`, iOS `smartCache.isOnline` guard). Neither sends a notice (iOS
 * `WarningsService.approveWarning` / `unapproveWarning` send none).
 *
 * Not here: the trash on a clash row (delete the booking, then the permanent dismissal, owner Q15). The delete is ready
 * with its notices, the overtime reopen notice included ([BookingEditor.delete]); the trash itself is not built (known
 * issue #67).
 */
class ClashApprovals(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
) {
    /**
     * Approve the clash [card] for the weekly report. [sending] is called once it may be sent, before the server has answered:
     * the phone's own lists show it approved from then on (iOS `approveWarning` returns true there and does not wait).
     */
    suspend fun approve(session: Session, card: ClashCard, sending: () -> Unit = {}): ClashApprovalResult {
        staffWarningWriteRefusal(engine, online, session, APPROVE_ACTION)?.let { return it }
        val ops = LinkedHashMap<String, BatchWrite>()
        for (pair in card.pairs) {
            val writes = engine.clashApprovalWrites(pair.bookingAId, pair.bookingBId, card.ownKey, session.uid)
                ?: return ClashApprovalResult.RulesUnavailable
            writes.acceptedClash?.let { w ->
                val path = path(session, ACCEPTED_CLASHES, w.documentId)
                ops.putIfAbsent(path, BatchWrite.SetDocument(path, w.fields, withMetadata = true, serverTimeFields = listOf(ACCEPTED_AT)))
            }
            writes.resolution?.let { w ->
                val path = path(session, RESOLUTIONS, w.documentId)
                ops.putIfAbsent(path, BatchWrite.SetDocument(path, w.fields, withMetadata = true, serverTimeFields = listOf(RESOLVED_AT)))
            }
        }
        // iOS `commitClashApproval` returns false when nothing was written ("Only admins and managers can approve clashes.").
        if (ops.isEmpty()) return ClashApprovalResult.NotAllowed
        sending()
        return clashApprovalOutcome(writer.batch(ops.values.toList(), session.uid, SyncWriteTrigger.USER_ACTION))
    }

    /**
     * Un-approve the approved clash [card]: deletes every approval document of it in both collections, as stored in
     * [decisions] (the screen's live `acceptedBookingClashes` and `warningResolutions`).
     */
    suspend fun unapprove(session: Session, card: ClashCard, decisions: DecisionsState.Ready): ClashApprovalResult {
        staffWarningWriteRefusal(engine, online, session, APPROVE_ACTION)?.let { return it }
        val resolutions = decisions.resolutionDocuments.mapNotNull { doc ->
            val parsed = engine.parseWarningResolutionDocument(doc.id, doc.data, session.timeZone)
                ?: return ClashApprovalResult.RulesUnavailable
            val row = parsed.value ?: return@mapNotNull null
            JsonObject(mapOf("id" to JsonPrimitive(doc.id), "resolutionKey" to (row["resolutionKey"] ?: JsonPrimitive(doc.id))))
        }
        val accepted = decisions.acceptedClashes
        val acceptedIds = LinkedHashSet<String>()
        val resolutionIds = LinkedHashSet<String>()
        for (pair in card.pairs) {
            val docs = engine.clashDocumentsToRemove(pair.bookingAId, pair.bookingBId, card.ownKey, accepted, resolutions)
                ?: return ClashApprovalResult.RulesUnavailable
            acceptedIds += docs.acceptedClash
            resolutionIds += docs.resolution
        }
        // An operative cluster's own key (its first two bookings') is approved on older devices too: iOS deletes it as
        // well (`unapprove`'s `keys`). The rulebook names that key's documents; only the resolution side is taken (the
        // pair's accepted-clash ids are already in the list).
        val first = card.pairs.firstOrNull()
        if (card.ownKey == null && card.kind == OPERATIVE && first != null && card.key.isNotEmpty()) {
            val docs = engine.clashDocumentsToRemove(first.bookingAId, first.bookingBId, card.key, accepted, resolutions)
                ?: return ClashApprovalResult.RulesUnavailable
            resolutionIds += docs.resolution
        }
        val ops = acceptedIds.map { BatchWrite.DeleteDocument(path(session, ACCEPTED_CLASHES, it)) } +
            resolutionIds.map { BatchWrite.DeleteDocument(path(session, RESOLUTIONS, it)) }
        if (ops.isEmpty()) return ClashApprovalResult.Saved
        return clashApprovalOutcome(writer.batch(ops, session.uid, SyncWriteTrigger.USER_ACTION))
    }

    private fun path(session: Session, collection: String, id: String) = "organizations/${session.organizationId}/$collection/$id"

    companion object {
        /** `OFFLINE_ACTIONS` id of clash approval (online only). iOS `OfflinePolicy` `approvals.clash`. */
        const val APPROVE_ACTION = "approvals.clash"

        const val ACCEPTED_CLASHES = "acceptedBookingClashes"
        const val RESOLUTIONS = "warningResolutions"
        const val RESOLVED_AT = "resolvedAt"
        const val ACCEPTED_AT = "acceptedAt"
        private const val OPERATIVE = "operative"
    }
}

/**
 * May this person make a Warnings write now ([ClashApprovals], [WarningDismissals])? Staff only (`taskViewerRole` →
 * `canViewStaffWarnings`, iOS `WarningResolutionStore.canWrite`), then `offlineAvailability(`[actionId]`)`: null when the
 * write may go ahead.
 */
internal suspend fun staffWarningWriteRefusal(
    engine: RulebookEngine,
    online: StateFlow<Boolean>,
    session: Session,
    actionId: String,
): ClashApprovalResult? {
    val role = engine.taskViewerRole(session.userDocument) ?: return ClashApprovalResult.RulesUnavailable
    val staff = engine.canViewStaffWarnings(role) ?: return ClashApprovalResult.RulesUnavailable
    if (!staff) return ClashApprovalResult.NotAllowed
    val availability = engine.offlineAvailability(actionId) ?: return ClashApprovalResult.RulesUnavailable
    if (!online.value && availability != OfflineAvailability.ALLOWED_OFFLINE) return ClashApprovalResult.OnlineOnly
    return null
}

internal fun clashApprovalOutcome(result: WriteResult): ClashApprovalResult = when (result) {
    WriteResult.Saved, WriteResult.NothingToWrite -> ClashApprovalResult.Saved
    WriteResult.PendingSync -> ClashApprovalResult.PendingSync
    WriteResult.RulesUnavailable -> ClashApprovalResult.RulesUnavailable
    WriteResult.NotAllowed -> ClashApprovalResult.NotAllowed
    is WriteResult.Refused -> ClashApprovalResult.Failed(result.message, null)
    is WriteResult.Failed -> ClashApprovalResult.Failed(result.message, result.code)
}
