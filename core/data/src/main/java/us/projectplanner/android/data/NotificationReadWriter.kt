package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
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
 * Offline too when the rulebook allows it: `offlineAvailability('notifications.mark_read')` (RULEBOOK §36 and §2,
 * 1.124.0, P39: allowed offline). Firestore keeps the write on this phone and sends it when the connection returns, as
 * iOS writes it offline. Only an `onlineOnly` answer stops it offline ([Result.Offline]).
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
    private val gate = OfflineGate(engine)

    sealed interface Result {
        /** Sent (or held by Firestore); the row shows read. */
        data object Sending : Result

        /** Already read: nothing written. */
        data object AlreadyRead : Result

        /** Offline and the rulebook keeps it online only: nothing written, the row stays unread. */
        data object Offline : Result

        /** No rulebook answer: nothing written. */
        data object RulesUnavailable : Result

        /** No usable document id: nothing written. */
        data object Invalid : Result
    }

    suspend fun markRead(organizationId: String, notificationId: String, wasRead: Boolean, uid: String): Result {
        val ask = ask(wasRead)
        return ask.write?.let { send(organizationId, notificationId, it, uid) } ?: ask.result
    }

    /**
     * "Mark all read" (web `NotificationsPopover`, iOS `NotificationService.markAllAsRead`): every row of [rows] not read
     * yet, each written as [markRead] writes it. The rulebook is asked once, as its answer is the same for every unread row.
     */
    suspend fun markAllRead(organizationId: String, rows: List<InboxRow>, uid: String): Result {
        val unread = rows.filterNot { it.isRead }.ifEmpty { return Result.AlreadyRead }
        val ask = ask(wasRead = false)
        val write = ask.write ?: return ask.result
        unread.forEach { send(organizationId, it.id, write, uid) }
        return ask.result
    }

    /** What the rulebook lets a row write now: [write], or why there is none ([result]). */
    private class Ask(val result: Result, val write: RulebookWrite? = null)

    private suspend fun ask(wasRead: Boolean): Ask {
        val fields = when (val answer = engine.notificationReadWriteFields(wasRead)) {
            null -> return Ask(Result.RulesUnavailable)
            NotificationReadWrite.AlreadyRead -> return Ask(Result.AlreadyRead)
            is NotificationReadWrite.Write -> answer.fields
        }
        when (gate.gate(MARK_READ_ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return Ask(Result.Offline)
            ActionGate.RulesUnavailable -> return Ask(Result.RulesUnavailable)
        }
        return RulebookWrite.fromAnswer(fields)?.let { Ask(Result.Sending, it) } ?: Ask(Result.RulesUnavailable)
    }

    private fun send(organizationId: String, notificationId: String, write: RulebookWrite, uid: String): Result {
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

    companion object {
        /** The rulebook's offline action id for marking one of your own notifications read (`OFFLINE_ACTIONS`). */
        const val MARK_READ_ACTION = "notifications.mark_read"
    }
}
