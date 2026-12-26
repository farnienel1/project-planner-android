package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.DeadlineReminderBasis
import us.projectplanner.android.rulebook.DeadlineReminderRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.deadlineReminderRowPlan
import us.projectplanner.android.rulebook.deadlineReminderRowsToDelete
import us.projectplanner.android.rulebook.parseNotifications
import us.projectplanner.android.rulebook.stableManagerId
import us.projectplanner.android.rulebook.text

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

/** Where a job's reminder lines go ([DeadlineReminderRows]). */
fun interface DeadlineReminderWriting {
    fun write(session: Session, job: DeadlineReminderJob)
}

/** Told of each deadline this phone has saved, so its reminder lines follow it. Returns at once, never holds up or fails the save. */
fun interface DeadlineReminderSaving {
    /** [deadline] as the server has it now, and as it was before this change ([previous]; null for a new one). */
    fun saved(session: Session, job: DeadlineJob, deadline: JsonObject, previous: JsonObject?)

    companion object {
        val None = DeadlineReminderSaving { _, _, _, _ -> }
    }
}

/** What a save's reminder lines are made from beside the deadline, each read when it is needed. */
class DeadlineReminderPeople(
    val rosters: NoticeRosterSource,
    /** The `operatives` rows; null while they cannot be had: then the people already known get theirs. */
    val operatives: suspend (Session) -> List<JsonObject>?,
    val reads: UserDeleteReads,
)

/**
 * The lines "Deadline reminder" and "Deadline due today" in Notifications (parity A77, RULEBOOK §13; iOS
 * `NotificationService.syncDeadlineInboxNotifications`): written ahead for everybody on a deadline when a job's Deadlines
 * open and after each change to them, and hidden until their moment. Who, when, the words and the row's id are
 * `deadlineReminderRowPlan`, so two phones write one line. These rows never go through the notice writer
 * ([BookingLeaveNotices]): that one names who caused a notice and stamps the server's time; these have neither.
 *
 * Each row is one transaction that looks for it and only then creates it, so none waits on the phone to be sent later, over a
 * line somebody has read by then. A row already stored is left alone, read or not. One the server will not show this person
 * is written, and the security rules refuse that when it is there already (§13). One that could not be looked for (no signal)
 * waits for the next change or visit: written blind, a line this person has read would be unread again.
 *
 * **After a save** ([saved], 1.188.0 point 67; web `saveDeadlineReminderRows`) a line follows a moved deadline to its new day:
 * - an admin's phone takes back the lines about this deadline that are no longer right and were not shown yet
 *   (`deadlineReminderRowsToDelete`, over the rows the server has), waits for the answer, and then makes the new ones. The
 *   security rules let nobody else read or delete them (RULEBOOK §16);
 * - anybody else's makes the new line beside the old one (`ifTaken`) when one stands under its id already. So does an
 *   admin's when the rows could not be read.
 *
 * Best effort, as on the iPhone: it runs in the app's scope, never holds up a save, and a row not written is only logged.
 */
class DeadlineReminderRows(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val people: DeadlineReminderPeople,
    /** The account signed in on this phone now. */
    private val signedIn: () -> String?,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** The security rules said no to a read, as opposed to no answer. */
    private val refused: (DocumentRead.Failed) -> Boolean = { it.refused },
    private val log: (String) -> Unit = {},
) : DeadlineReminderWriting, DeadlineReminderSaving {
    /** One job at a time, one row at a time. */
    private val turn = Mutex()

    /** The rows found, written or refused since the app started, so none is read twice. */
    private val settled = mutableSetOf<String>()

    /** The rows this phone made since the app started, as it made them. */
    private val made = mutableMapOf<String, CreateDocument>()

    override fun write(session: Session, job: DeadlineReminderJob) = inTurn { writeNow(session, job) }

    override fun saved(session: Session, job: DeadlineJob, deadline: JsonObject, previous: JsonObject?) = inTurn { followNow(session, job, deadline, previous) }

    private fun inTurn(work: suspend () -> Int?) {
        scope.launch {
            try {
                val left = turn.withLock { work() }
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
        val basis = DeadlineReminderBasis(session.organizationId, job.jobName, session.timeZone, job.roster, job.catalogue)
        val rows = engine.deadlineReminderRowPlan(basis, job.deadlines, nowMs()) ?: return null
        return each(session, rows.filter { it.path !in settled }) { lay(session, it) }
    }

    /** [work] on each row; how many are still to be written. */
    private suspend fun each(session: Session, rows: List<DeadlineReminderRow>, work: suspend (DeadlineReminderRow) -> Laid): Int {
        var left = 0
        rows.forEachIndexed { index, row ->
            // Offline, or signed out, meanwhile: the rest waits.
            if (!mayGoOn(session)) return left + rows.size - index
            if (work(row) == Laid.NOT_KNOWN) left++
        }
        return left
    }

    private fun mayGoOn(session: Session) = online.value && signedIn() == session.uid

    /** The lines of a deadline just saved, taken back and made again ([DeadlineReminderSaving]). What it returns: as [writeNow]. */
    private suspend fun followNow(session: Session, job: DeadlineJob, deadline: JsonObject, previous: JsonObject?): Int? {
        if (!mayGoOn(session)) return 1
        val basis = DeadlineReminderBasis(
            session.organizationId, job.name, session.timeZone,
            roster = people.rosters.roster(session.organizationId) ?: return 1,
            catalogue = people.operatives(session).orEmpty(),
        )
        val stored = if (session.permissionLevel == ADMIN) standing(session, basis, deadline) else null
        val rows = engine.deadlineReminderRowPlan(basis, listOf(deadline), nowMs(), previous, stored) ?: return null
        return each(session, rows) { row ->
            val first = lay(session, row)
            // The line that stands there is the very one this phone made a moment ago, as the page caught up with the save.
            val ours = made[row.path]?.set?.get(SHOWS_AT) == row.document.set[SHOWS_AT]
            val beside = row.elsewhere()?.takeIf { first == Laid.THERE && !ours } ?: return@each first
            lay(session, beside)
        }
    }

    /**
     * The rows about [deadline] that stand once the ones to take back are gone; one that could not be taken back is still
     * among them. Null when they could not be read: then this goes as for somebody who is not an admin.
     */
    private suspend fun standing(session: Session, basis: DeadlineReminderBasis, deadline: JsonObject): List<JsonObject>? {
        val relatedId = engine.stableManagerId(deadline.text("id") ?: return null) ?: return null
        val inbox = "organizations/${session.organizationId}/notifications"
        val found = people.reads.query(inbox, equals = listOf("relatedId" to relatedId)) as? ServerRead.Found ?: return null
        var rows = engine.parseNotifications(found.value, session.timeZone, session.organizationId) ?: return null
        for (id in engine.deadlineReminderRowsToDelete(basis, deadline, nowMs(), rows) ?: return null) {
            if (!mayGoOn(session)) break
            val gone = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
                val there = read("$inbox/$id") ?: return@transaction true
                // Asked again of the row as it stands at this moment: one shown meanwhile is never taken back.
                val now = engine.parseNotifications(listOf(StoredDocument(id, there)), session.timeZone, session.organizationId) ?: noAnswer()
                val still = engine.deadlineReminderRowsToDelete(basis, deadline, nowMs(), rows.filter { it.text("id") != id } + now) ?: noAnswer()
                (id in still).also { if (it) delete("$inbox/$id") }
            }
            if ((gone as? TransactionResult.Committed)?.value != true) continue
            rows = rows.filter { it.text("id") != id }
            settled -= "$inbox/$id"
            made -= "$inbox/$id"
        }
        return rows
    }

    /** What came of one row. */
    private enum class Laid {
        CREATED,

        /** There already, or refused by the security rules (it is there already, or may not be written now). */
        THERE,

        /** No answer: it waits for the next time. */
        NOT_KNOWN,
    }

    /** Created or there: the page does not ask for it again until the app restarts (known issue #852). */
    private suspend fun lay(session: Session, row: DeadlineReminderRow): Laid {
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val there = try {
                read(row.path) != null
            } catch (e: Exception) {
                if (!refused(DocumentRead.Failed(e))) throw e
                false
            }
            if (!there) createDocument(row.path, row.document)
            !there
        }
        val laid = when {
            result is TransactionResult.Committed -> if (result.value) Laid.CREATED else Laid.THERE
            (result as? TransactionResult.Failed)?.code == PERMISSION_DENIED -> Laid.THERE
            else -> return Laid.NOT_KNOWN
        }
        settled += row.path
        if (laid == Laid.CREATED) made[row.path] = row.document
        return laid
    }

    private companion object {
        const val PERMISSION_DENIED = "permission-denied"

        /** The `permissionLevelOf` answer for an admin (the session's `permissionLevel`). */
        const val ADMIN = "admin"

        /** A row's own moment: it is not shown before (RULEBOOK §13). */
        const val SHOWS_AT = "createdAt"
    }
}
