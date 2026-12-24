package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.DeadlineReminderRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.deadlineReminderRowPlan

/** What the reminder lines of one job's deadlines are made from, as the server has it. */
data class DeadlineReminderJob(
    /** "site · job number", or the one there is. */
    val jobName: String,
    /** Every deadline of the job (`parseDeadlineItem`), whoever is looking: the iPhone writes everybody's. */
    val deadlines: List<JsonObject>,
    val roster: List<JsonObject>,
    /** The `operatives` rows, for somebody put on a deadline under one of those ids. */
    val catalogue: List<JsonObject>,
)

/**
 * The lines "Deadline reminder" and "Deadline due today" in Notifications (parity A77, RULEBOOK §13; iOS
 * `NotificationService.syncDeadlineInboxNotifications`): written ahead for everybody on a deadline when a job's Deadlines
 * open and after each change to them, and hidden until their moment. Who, when, the words and the row's id are
 * `deadlineReminderRowPlan`, so two phones write one line. These rows never go through the notice writer
 * ([BookingLeaveNotices]): that one names who caused a notice and stamps the server's time; these have neither.
 *
 * A row already stored is left alone, read or not. One the server will not show this person is written, and the security
 * rules refuse that when it is there already (§13). One that could not be read for any other reason (no signal, no answer in
 * time) waits for the next change or visit: written blind, a line this person has read would be unread again.
 *
 * Best effort, as on the iPhone: it runs in the app's scope, never holds up a save, and a row not written is only logged.
 */
class DeadlineReminderRows(
    private val engine: RulebookEngine,
    private val reader: DocumentReader,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    /** The account signed in on this phone now. */
    private val signedIn: () -> String?,
    /** The security rules said no to a read, as opposed to no answer. */
    private val refused: (DocumentRead.Failed) -> Boolean = { it.refused },
    private val log: (String) -> Unit = {},
) {
    /** One job at a time, one row at a time. */
    private val turn = Mutex()

    /** The rows found, written or refused since the app started, so none is read twice. */
    private val settled = mutableSetOf<String>()

    fun write(session: Session, job: DeadlineReminderJob) {
        scope.launch {
            try {
                val left = turn.withLock { writeNow(session, job) }
                if (left != 0) log(if (left == null) "deadline reminders: no rulebook answer; not written" else "deadline reminders: $left not written")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("deadline reminders: not written (${e.javaClass.simpleName})")
            }
        }
    }

    /** How many rows are still to be written. Null: no rulebook answer, and nothing was written. */
    private suspend fun writeNow(session: Session, job: DeadlineReminderJob): Int? {
        if (!online.value) return 0
        val rows = engine.deadlineReminderRowPlan(session.organizationId, job.deadlines, job.jobName, session.timeZone, job.roster, job.catalogue) ?: return null
        val todo = rows.filter { it.path !in settled }
        todo.forEachIndexed { index, row ->
            // Offline, or signed out, meanwhile: the rest waits.
            if (!online.value || signedIn() != session.uid) return todo.size - index
            val done = when (val read = reader.serverOnly(row.path)) {
                is DocumentRead.Found -> true
                DocumentRead.Missing -> written(session, row)
                is DocumentRead.Failed -> refused(read) && written(session, row)
            }
            if (done) settled += row.path
        }
        return todo.count { it.path !in settled }
    }

    /** Written, or refused by the security rules: it is there already, or never may be. Asking again would change neither. */
    private suspend fun written(session: Session, row: DeadlineReminderRow): Boolean =
        when (val result = writer.createDocument(row.path, row.document, session.uid, SyncWriteTrigger.USER_ACTION)) {
            WriteResult.Saved, WriteResult.PendingSync -> true
            is WriteResult.Failed -> result.code == PERMISSION_DENIED
            else -> false
        }

    private companion object {
        const val PERMISSION_DENIED = "permission-denied"
    }
}
