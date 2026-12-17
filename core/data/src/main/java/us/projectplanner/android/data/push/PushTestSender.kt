package us.projectplanner.android.data.push

import java.util.UUID
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.NotificationStored
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.notificationCreateDocument
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.pushTestNoticeType
import us.projectplanner.android.rulebook.pushTestRecipients

/** What one "Send test notification" came to (iOS returns these as plain words). */
sealed interface PushTestResult {
    /** The server confirmed the row: iOS "Sent — check your phone in a minute." */
    data object Sent : PushTestResult

    /**
     * The server did not confirm in time; Firestore holds the row and sends it when it can. [label] is the rulebook's
     * `OFFLINE_PENDING_SYNC_LABEL` ("Pending sync").
     */
    data class PendingSync(val label: String) : PushTestResult

    /** Offline, and the rulebook keeps it online only: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class OnlineOnly(val message: String) : PushTestResult

    /** iOS "Not sent: no organisation is open." */
    data object NoOrganisation : PushTestResult

    /** iOS "Not sent: you are not signed in." */
    data object NotSignedIn : PushTestResult

    /**
     * The loaded profile is not the signed-in Firebase Auth account (iOS "Account mismatch: …"): the row would go where
     * no token is, so nothing is written.
     */
    data class AccountMismatch(val authUid: String, val profileId: String) : PushTestResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : PushTestResult

    /** The write failed or was refused; [message] is Firestore's or the rulebook's, null when there is none. */
    data class Failed(val message: String?) : PushTestResult
}

/**
 * My notifications › Notifications check › "Send test notification" (parity A19; RULEBOOK §13 "Push test", rulebook
 * 1.4.0 / 1.125.0). The twin of iOS `NotificationService.sendTemporaryPushDiagnosticToCurrentUser` and web
 * `lib/notifications/pushTest.ts` `sendPushTestToSelf`:
 *
 * - **Who**: `pushTestRecipients(actor)` with the signed-in Firebase Auth uid: the signed-in user only. As iOS, a loaded
 *   profile under another id is refused ([PushTestResult.AccountMismatch]), and the rulebook's one recipient must be
 *   that uid.
 * - **Type**: `PUSH_TEST_NOTICE_TYPE` (`push_test`): pushed to its own sender (`notificationPushesToActor`), no toggle
 *   turns it off; `relatedId` none (`NOTIFICATION_RELATED_ID`).
 * - **Words**: [TITLE] and [MESSAGE], the text iOS (`NotificationService.swift`) and web (`PUSH_TEST_TITLE`,
 *   `PUSH_TEST_MESSAGE`) both write; the rulebook exports no words for this row yet (proposal P270).
 * - **When**: online only: `offlineAvailability('notifications.push_test')` (not in `OFFLINE_ACTIONS`, so `onlineOnly`;
 *   an Android addition: iOS writes it offline too, where it is pushed only once the phone reconnects).
 * - **The row**: this phone's token is saved again first ([PushTokenRegistrar.reregisterIfAvailable], as iOS), then
 *   `notificationCreateDocument(input, 'missing')` (1.125.0, P190: a new upper-case UUID, so nothing is stored at it)
 *   written whole by [FirestoreWriter.createDocument]: `createdAt` the server time, and write metadata only if the
 *   rulebook's answer says so (`withWriteMetadata`; inbox rows carry none, RULEBOOK §13 / `WRITE_METADATA_BY_BUILDER`).
 *
 * @param currentUid the Firebase Auth uid signed in now.
 * @param online the phone's connection ([us.projectplanner.android.data.offline.Connectivity.isOnline]).
 */
class PushTestSender(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val registrar: PushTokenRegistrar?,
    private val online: StateFlow<Boolean>,
    private val currentUid: () -> String?,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) {
    private val gate = OfflineGate(engine)

    /**
     * Writes one `push_test` row to the signed-in user in [organizationId] (the open organisation). [profileId] is the
     * session's account id (the loaded profile, iOS `userStore.currentUser.id`).
     */
    suspend fun send(organizationId: String?, profileId: String?): PushTestResult {
        val org = organizationId?.trim().orEmpty()
        if (org.isEmpty() || '/' in org) return PushTestResult.NoOrganisation
        val authUid = currentUid()?.trim().orEmpty()
        val profile = profileId?.trim().orEmpty()
        if (authUid.isEmpty() || profile.isEmpty()) return PushTestResult.NotSignedIn
        if (profile != authUid) return PushTestResult.AccountMismatch(authUid, profile)
        val recipients = engine.pushTestRecipients(authUid) ?: return PushTestResult.RulesUnavailable
        val target = recipients.firstOrNull()
        // The rulebook names the signed-in user; anything else is not a row this phone may write (iOS guards the same).
        if (target != authUid) return PushTestResult.RulesUnavailable
        when (val g = gate.gate(OFFLINE_ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return PushTestResult.OnlineOnly(g.message)
            ActionGate.RulesUnavailable -> return PushTestResult.RulesUnavailable
        }
        val type = engine.pushTestNoticeType() ?: return PushTestResult.RulesUnavailable

        // Make sure this phone's token is on the account before the push function looks for it (iOS does the same).
        registrar?.reregisterIfAvailable()

        val id = newId()
        if (id.isBlank() || '/' in id) return PushTestResult.Failed(null)
        val input = JsonObject(
            mapOf(
                "id" to JsonPrimitive(id),
                "organizationId" to JsonPrimitive(org),
                "type" to JsonPrimitive(type),
                "title" to JsonPrimitive(TITLE),
                "message" to JsonPrimitive(MESSAGE),
                "userId" to JsonPrimitive(target),
                "actorUserId" to JsonPrimitive(authUid),
                // `push_test` carries no relatedId (`NOTIFICATION_RELATED_ID`); never a made-up id.
                "relatedId" to JsonNull,
            ),
        )
        val document = when (val answer = engine.notificationCreateDocument(input, NotificationStored.MISSING)) {
            null -> return PushTestResult.RulesUnavailable
            is CreateDocumentAnswer.Refused -> return PushTestResult.Failed(answer.errors.joinToString(", ").ifBlank { null })
            is CreateDocumentAnswer.Ok -> answer.document
        }
        val path = "organizations/$org/$NOTIFICATIONS/${document.documentId}"
        return when (val result = writer.createDocument(path, document, authUid, SyncWriteTrigger.USER_ACTION)) {
            WriteResult.Saved -> PushTestResult.Sent
            WriteResult.PendingSync -> engine.offlinePendingSyncLabel()?.let { PushTestResult.PendingSync(it) } ?: PushTestResult.RulesUnavailable
            WriteResult.RulesUnavailable -> PushTestResult.RulesUnavailable
            is WriteResult.Refused -> PushTestResult.Failed(result.message)
            is WriteResult.Failed -> PushTestResult.Failed(result.message)
            WriteResult.NothingToWrite, WriteResult.NotAllowed -> PushTestResult.Failed(null)
        }
    }

    companion object {
        /**
         * The row's words, as iOS `sendTemporaryPushDiagnosticToCurrentUser` and web `PUSH_TEST_TITLE` /
         * `PUSH_TEST_MESSAGE` write them. Not a rule: the same literal text in both apps; P270 asks web to export them.
         */
        const val TITLE = "Test notification"
        const val MESSAGE = "If you can read this on your phone, notifications are working."

        /** The `offlineAvailability` action id. Not in `OFFLINE_ACTIONS`, so the rulebook answers `onlineOnly`. */
        const val OFFLINE_ACTION = "notifications.push_test"

        private const val NOTIFICATIONS = "notifications"
    }
}
