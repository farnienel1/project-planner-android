package us.projectplanner.android.data

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.TIMESHEET_REVISION_NOTICE_MESSAGE
import us.projectplanner.android.rulebook.TIMESHEET_REVISION_NOTICE_TITLE
import us.projectplanner.android.rulebook.TIMESHEET_REVISION_NOTICE_TYPE
import us.projectplanner.android.rulebook.notificationDocumentId
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.parseTimesheetRevisionDocId
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetRevisionCancelOutcome
import us.projectplanner.android.rulebook.timesheetRevisionCreateFields
import us.projectplanner.android.rulebook.timesheetRevisionDraftSendWriteFields
import us.projectplanner.android.rulebook.timesheetRevisionIsDraft
import us.projectplanner.android.rulebook.timesheetRevisionNoticeKey
import us.projectplanner.android.rulebook.timesheetRevisionToSignRecipients

/** What creating, sending or cancelling a revision came to. */
sealed interface RevisionOutcome {
    /**
     * The page shows [documentId] now: the new draft, or the version before a cancelled one. [message]: what the reviewer is
     * told. [alreadyOpen]: the draft was there before this press, which made nothing.
     */
    data class Open(val documentId: String, val message: String? = null, val alreadyOpen: Boolean = false) : RevisionOutcome

    /** The page stays, and says [message]. [kept]: a draft that was not cancelled, as something in it could not go back. */
    data class Told(val message: String, val kept: Boolean = false) : RevisionOutcome

    /** Nothing came of it, and why. */
    data class Stopped(val outcome: ManagerSaveOutcome) : RevisionOutcome
}

/**
 * A reviewer's revision of an exported timesheet (parity A67, RULEBOOK §8 1.55.0, 1.90.0, 1.98.0; web `createTimesheetRevision`,
 * `sendTimesheetRevisionDraft`, `cancelTimesheetRevisionDraft` in `lib/timesheets/timesheetStorage.ts`; iOS the
 * `FirebaseBackend` functions of the same names). Each is one transaction that reads the sheet again first:
 *
 * - [create] writes the next version as a draft (`timesheetRevisionCreateFields`): what is copied is written exactly as it is
 *   stored, because the security rules compare every copied field with the version it corrects. One that is there already is
 *   opened. Nobody is told;
 * - [send] ends the draft (`timesheetRevisionDraftSendWriteFields`) and only then tells the person;
 * - [cancel] puts the reviewer's changes back first ([ReviewerChangesUndo]) and deletes the draft only when all of them went
 *   back (`timesheetRevisionCancelOutcome`), and only while it still is one.
 *
 * Online only, one at a time. The work and its notice run in [scope] (the app's), so leaving the page loses neither.
 */
class TimesheetRevisions(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val changes: ReviewerChangesUndo,
    private val notices: TimesheetRevisionNotices = TimesheetRevisionNotices.None,
) {
    private val running = AtomicBoolean(false)

    private sealed interface Step {
        data class Done(val documentId: String) : Step
        data object Gone : Step
        data object NotNow : Step
    }

    private fun path(session: Session, documentId: String) = "organizations/${session.organizationId}/settings/$documentId"

    suspend fun create(session: Session, request: ManagerSheetRequest): RevisionOutcome = once(request) {
        val lines = when (val read = engine.reviewLines(request, session.timeZone)) {
            is ReviewLinesRead.Not -> return@once RevisionOutcome.Stopped(read.outcome)
            is ReviewLinesRead.Ready -> read.lines.lines
        }
        var created = false
        val result = writer.transaction<Step>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val previous = read(path(session, request.documentId)) ?: return@transaction Step.Gone
            // A decision is kept on a day as the exported version shows it: a person of another company's stays at what they
            // signed (RULEBOOK §8, 1.189.0; web passes the lines of the page, `payrollAsSigned`). Nobody else's is read for this.
            val asSigned = if (!request.inputs.otherCompanyPerson) lines else {
                val sheet = engine.timesheetLoadedSheet(previous, request.documentId, session.timeZone, request.ownerUserIds, System.currentTimeMillis()) ?: noAnswer()
                engine.linesAsSigned(request.inputs, lines, sheet) ?: noAnswer()
            }
            val made = (engine.timesheetRevisionCreateFields(request.documentId, previous, session.uid, asSigned) ?: noAnswer()).value ?: return@transaction Step.NotNow
            val target = path(session, made.documentId)
            // Made meanwhile, by another reviewer or by this press when its answer was lost: that one is opened.
            if (read(target) == null) {
                createAgain(target, made.fields, made.serverTimeFields)
                created = true
            }
            Step.Done(made.documentId)
        }
        ended(result, NotSaved.REVISION_CREATE) { RevisionOutcome.Open(it.documentId, alreadyOpen = !created) }
    }

    /** [ManagerSaveOutcome.NotNow] when it is no longer a draft: sent, or cancelled, on another device. */
    suspend fun send(session: Session, request: ManagerSheetRequest): RevisionOutcome = once(request) {
        val told = engine.textConstant("TIMESHEET_REVISION_DRAFT_SENT_MESSAGE") ?: return@once RevisionOutcome.Stopped(ManagerSaveOutcome.RulesUnavailable)
        var sent = false
        val result = writer.transaction<Step>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path(session, request.documentId)) ?: return@transaction Step.Gone
            val write = (engine.timesheetRevisionDraftSendWriteFields(versioned(request.documentId, stored)) ?: noAnswer()).value
            when {
                write != null -> {
                    update(path(session, request.documentId), RulebookWrite(write.first, write.second), withMetadata = true)
                    sent = true
                }
                // This press ended the draft in a run whose answer was lost.
                !sent -> return@transaction Step.NotNow
            }
            Step.Done(request.documentId)
        }
        ended(result, NotSaved.REVISION_SEND) {
            notices.toSign(session, RevisionToSign(request.inputs.person, request.documentId, request.startDayKey))
            RevisionOutcome.Told(told)
        }
    }

    /** [previousId]: the exported version the draft corrects, shown again once the draft is gone. */
    suspend fun cancel(session: Session, request: ManagerSheetRequest, previousId: String): RevisionOutcome = once(request) {
        val undone = when (val undo = changes.undo(session, request)) {
            is ReviewerUndoOutcome.Stopped -> return@once RevisionOutcome.Stopped(undo.outcome)
            is ReviewerUndoOutcome.Done -> undo.refused
        }
        val outcome = engine.timesheetRevisionCancelOutcome(undone.size) ?: return@once RevisionOutcome.Stopped(ManagerSaveOutcome.RulesUnavailable)
        if (!outcome.deleteDraft) return@once RevisionOutcome.Told((listOf(outcome.message) + undone).joinToString(" "), kept = true)
        var deleted = false
        val result = writer.transaction<Step>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path(session, request.documentId)) ?: return@transaction if (deleted) Step.Done(previousId) else Step.Gone
            if (!(engine.timesheetRevisionIsDraft(versioned(request.documentId, stored)) ?: noAnswer())) return@transaction Step.NotNow
            delete(path(session, request.documentId))
            deleted = true
            Step.Done(previousId)
        }
        ended(result, NotSaved.REVISION_CANCEL) { RevisionOutcome.Open(it.documentId, outcome.message) }
    }

    /** The stored sheet with its number, which an older one keeps only in its id (web `parseTimesheetRevisionDocId`). */
    private suspend fun TransactionWriter.versioned(documentId: String, stored: JsonObject): JsonObject {
        if (stored["revision"] != null && stored["revision"] !is JsonNull) return stored
        val number = engine.parseTimesheetRevisionDocId(documentId)?.get("revision") ?: noAnswer()
        return JsonObject(stored + ("revision" to number))
    }

    private suspend fun once(request: ManagerSheetRequest, act: suspend () -> RevisionOutcome): RevisionOutcome {
        when (val g = gate.gate(TimesheetEntryReviewer.ACTION, online.value)) {
            is ActionGate.Disabled -> return RevisionOutcome.Stopped(ManagerSaveOutcome.Offline(g.message))
            ActionGate.RulesUnavailable -> return RevisionOutcome.Stopped(ManagerSaveOutcome.RulesUnavailable)
            ActionGate.Enabled -> Unit
        }
        if (!request.who.reviewer) return RevisionOutcome.Stopped(ManagerSaveOutcome.NotNow)
        if (!running.compareAndSet(false, true)) return RevisionOutcome.Stopped(ManagerSaveOutcome.Busy)
        return scope.async {
            try {
                act()
            } finally {
                running.set(false)
            }
        }.await()
    }

    private suspend fun ended(result: TransactionResult<Step>, sentence: String, done: (Step.Done) -> RevisionOutcome): RevisionOutcome {
        val unavailable = ManagerSaveOutcome.RulesUnavailable
        return when (result) {
            is TransactionResult.Committed -> when (val step = result.value) {
                is Step.Done -> done(step)
                Step.NotNow -> RevisionOutcome.Stopped(ManagerSaveOutcome.NotNow)
                Step.Gone -> RevisionOutcome.Stopped(engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE")?.let(ManagerSaveOutcome::Gone) ?: unavailable)
            }
            is TransactionResult.Failed -> RevisionOutcome.Stopped(
                if (result.code == "unavailable") engine.offlineOnlineOnlyMessage()?.let(ManagerSaveOutcome::Offline) ?: unavailable
                else ManagerSaveOutcome.Failed(engine.failureWords(sentence, result)),
            )
            else -> RevisionOutcome.Stopped(unavailable)
        }
    }
}

/** A revision its reviewer has just sent to be signed. */
data class RevisionToSign(
    /** The person whose sheet it is (`parseUserDocument`). */
    val person: JsonObject,
    val documentId: String,
    /** The pay run's first day, organisation day. */
    val startDayKey: String,
)

/** Tells the person a revision of their timesheet is ready to sign. Returns at once and never holds up or fails the send. */
fun interface TimesheetRevisionNotices {
    fun toSign(session: Session, revision: RevisionToSign)

    companion object {
        val None = TimesheetRevisionNotices { _, _ -> }
    }
}

/**
 * [TimesheetRevisionNotices] through the rulebook (RULEBOOK §13; web and iOS `notifyTimesheetRevisionToSign`): who
 * (`timesheetRevisionToSignRecipients`), the words (`TIMESHEET_REVISION_NOTICE_TITLE` / `_MESSAGE`) and one row per person per
 * revision (`timesheetRevisionNoticeKey`, then `notificationDocumentId`), written as every other notice ([NoticeRowWriter]).
 * Best effort, as [TimesheetSignedNotifier].
 */
class TimesheetRevisionNotifier(
    private val engine: RulebookEngine,
    private val rosters: NoticeRosterSource,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
) : TimesheetRevisionNotices {

    override fun toSign(session: Session, revision: RevisionToSign) {
        scope.launch {
            try {
                send(session, revision)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort, as web and iOS: the revision is sent; its notice is not retried.
            }
        }
    }

    /** The rows for one revision, written; what was written. */
    suspend fun send(session: Session, revision: RevisionToSign): NoticeReport {
        val org = session.organizationId
        val unavailable = NoticeReport(rulesUnavailable = true)
        val key = (engine.timesheetRevisionNoticeKey(revision.documentId) ?: return unavailable).value ?: return NoticeReport()
        val roster = rosters.roster(org) ?: return NoticeReport(notWritten = 1)
        val recipients = engine.timesheetRevisionToSignRecipients(revision.person, session.user, roster) ?: return unavailable
        if (recipients.isEmpty()) return NoticeReport()
        val type = engine.textConstant(TIMESHEET_REVISION_NOTICE_TYPE) ?: return unavailable
        val title = engine.textConstant(TIMESHEET_REVISION_NOTICE_TITLE) ?: return unavailable
        val message = engine.textConstant(TIMESHEET_REVISION_NOTICE_MESSAGE) ?: return unavailable
        val weekStart = engine.organizationDayStartMs(revision.startDayKey, session.timeZone) ?: return unavailable
        var report = NoticeReport()
        for (recipient in recipients) {
            val id = engine.notificationDocumentId("$key|$recipient") ?: return unavailable
            report += rows.rows(org, session.uid, listOf(JsonObject(mapOf(
                "id" to JsonPrimitive(id),
                "type" to JsonPrimitive(type),
                "title" to JsonPrimitive(title),
                "message" to JsonPrimitive(message),
                "userId" to JsonPrimitive(recipient),
                "deepLinkUserId" to JsonPrimitive(revision.person.text("id").orEmpty()),
                "deepLinkWeekStartMs" to JsonPrimitive(weekStart),
                "dayKey" to JsonPrimitive(revision.startDayKey),
                "organizationId" to JsonPrimitive(org),
                "actorUserId" to JsonPrimitive(session.uid),
            ))), SyncWriteTrigger.USER_ACTION)
        }
        return report
    }
}
