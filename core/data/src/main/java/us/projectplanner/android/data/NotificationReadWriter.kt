package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.rulebook.NotificationReadWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.notificationReadWriteFields

/**
 * Marks one inbox row read (parity A14), as iOS `NotificationService.markAsRead` → `FirebaseBackend.markNotificationRead`:
 * `notificationReadWriteFields({ isRead })` gives `{ isRead: true }`, written as a partial update of
 * `organizations/{orgId}/notifications/{id}` with no write metadata (RULEBOOK §13: never a rewrite of the row). An
 * already-read row writes nothing.
 *
 * Online only. RULEBOOK §2 has no offline action for it, and an action without an id is online only
 * (`offlineAvailability`); proposal P39 asks web for one (question Q2). iOS writes offline too.
 *
 * The write runs in [scope], which outlives the inbox, so leaving the page never cuts it. Firestore shows the local
 * write to the live inbox at once (the row reads as read), and a refused write goes back to the server's copy, as on
 * iOS, which logs the failure and shows nothing.
 */
class NotificationReadWriter(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
) {
    sealed interface Result {
        /** Sent (or held by Firestore); the row shows read. */
        data object Sending : Result

        /** Already read: nothing written. */
        data object AlreadyRead : Result

        /** Offline: nothing written, the row stays unread. */
        data object Offline : Result

        /** No rulebook answer: nothing written. */
        data object RulesUnavailable : Result

        /** No usable document id: nothing written. */
        data object Invalid : Result
    }

    suspend fun markRead(organizationId: String, notificationId: String, wasRead: Boolean, uid: String): Result {
        val fields = when (val answer = engine.notificationReadWriteFields(wasRead)) {
            null -> return Result.RulesUnavailable
            NotificationReadWrite.AlreadyRead -> return Result.AlreadyRead
            is NotificationReadWrite.Write -> answer.fields
        }
        if (!online.value) return Result.Offline
        val write = RulebookWrite.fromAnswer(fields) ?: return Result.RulesUnavailable
        if (organizationId.isBlank() || notificationId.isBlank() || '/' in notificationId) return Result.Invalid
        scope.launch {
            try {
                writer.update(
                    path = "organizations/$organizationId/notifications/$notificationId",
                    write = write,
                    uid = uid,
                    trigger = SyncWriteTrigger.USER_ACTION,
                    withMetadata = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // As iOS: a failed mark-as-read is not shown; the live inbox shows the stored row.
            }
        }
        return Result.Sending
    }
}
