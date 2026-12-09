package us.projectplanner.android.data.offline

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * One change made while the phone was offline, saved on the phone until it is sent (parity A81). The twin of iOS
 * `OfflineOutboxEntry` (Core/OfflineOutboxStore.swift). Only actions the rulebook allows offline are queued
 * (`offlineAvailability(actionId) == allowedOffline`, RULEBOOK §2).
 *
 * @property actionId the rulebook's offline action id (`profile.own_fields`, `notifications.own_toggles`, …).
 * @property operation how it is replayed ([OutboxOperation]).
 * @property userId the account that queued it: it replays only for that account (iOS `mayReplay`).
 * @property entityId the document or record it changes, so a later change of the same one joins it.
 * @property payload the operation's data ([PartialUpdatePayload] for [OutboxOperation.PARTIAL_UPDATE]).
 * @property attemptCount failed replays so far; at [OutboxReplayer.MAX_ATTEMPTS] it waits for Retry or Discard.
 */
@Serializable
data class OutboxEntry(
    val id: String,
    val actionId: String,
    val operation: String,
    val organizationId: String,
    val userId: String,
    val entityId: String,
    val payload: JsonObject,
    val createdAtMs: Long,
    val attemptCount: Int = 0,
    val lastError: String? = null,
)

/** How an entry is replayed. Bookings (create, edit, delete, Replace) join in wave 3 with their own operations. */
object OutboxOperation {
    /**
     * A partial update of one existing document, from a rulebook write builder (iOS `OfflinePartialUpdatePayload`
     * for `saveOwnProfileFields`, `saveOwnNotificationToggles`), or the whole of one document when its payload says
     * [PartialUpdatePayload.replacesDocument].
     */
    const val PARTIAL_UPDATE = "partialUpdate"
}

/**
 * The fields of one queued partial update, as the rulebook's write builder gave them when the person made the change.
 *
 * @property withMetadata false only where the rulebook says the write carries no metadata (see [FirestoreWriter]).
 * @property replacesDocument true when [set] is the whole document, replayed as a `set` without merge
 *   ([FirestoreWriter.setDocument]); only `users/{uid}/private/taxIds` (`taxIdsDocumentFields`, "written whole"). iOS
 *   `OfflinePartialUpdatePayload.isCreate` (`enqueueOwnProfileFields(replacesDocument:)`); a refused replay is read as
 *   a create's (`replayRefusedIsFinal({ code, isCreate: true })`).
 * @property serverTimeFields fields written as the server time when the change is sent (iOS `.serverTimestamp`), for
 *   example the tax ids' `updatedAt`.
 */
@Serializable
data class PartialUpdatePayload(
    val documentPath: String,
    val set: JsonObject,
    val remove: List<String> = emptyList(),
    val withMetadata: Boolean = true,
    val replacesDocument: Boolean = false,
    val serverTimeFields: List<String> = emptyList(),
)
