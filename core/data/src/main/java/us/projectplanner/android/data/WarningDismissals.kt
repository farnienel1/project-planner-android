package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.companyActivityRecipients
import us.projectplanner.android.rulebook.annualLeaveAdjustmentAuthorName
import us.projectplanner.android.rulebook.notificationDocumentId
import us.projectplanner.android.rulebook.qualificationDismissWriteFields
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.warningDismissWrites
import us.projectplanner.android.rulebook.warningRemovedNotice
import java.util.UUID

/** Warnings' Dismiss as the page asks for it ([WarningDismissals]; a fake in tests). */
interface WarningDismissing {
    /**
     * Dismisses the card whose question was [ask], for everyone. [resolvedKeys] is every key stored in
     * `warningResolutions` ([DecisionsState.Ready.decisions] `resolvedKeys`).
     */
    suspend fun dismiss(session: Session, ask: NoticeDismiss.Ask, resolvedKeys: List<String>): ClashApprovalResult

    /** Dismisses an expired qualification straight away (`dismissedWarnings`), with no notice, as iOS and web. */
    suspend fun dismissQualification(session: Session, qualification: NoticeDismiss.Qualification): ClashApprovalResult
}

/**
 * Warnings' Dismiss (parity A34, RULEBOOK §5, rulebook 1.149.0 P63): the twin of iOS `WarningResolutionStore.dismiss`,
 * `FirebaseBackend.dismissExpiredQualification` and `NotificationService.notifyWarningRemoved`, and of web
 * `dismissWarningResolutions` / `dismissQualificationWarning`. Every document, id and field is the rulebook's:
 *
 * - **A card with a question** ([dismiss]): `warningDismissWrites` over the card's keys, with every stored key as
 *   `resolvedKeys` (an approval is never turned into a dismissal), all in ONE batch, then, once the server has it,
 *   `warningRemovedNotice` to every admin but the person who dismissed it.
 * - **An expired qualification** ([dismissQualification]): `qualificationDismissWriteFields`, with no notice.
 *
 * Staff only (`taskViewerRole` → `canViewStaffWarnings`, as iOS `canWrite`) and online only
 * (`offlineAvailability(`[DISMISS_ACTION]`)`).
 *
 * The notice is written only once the dismissal is saved: at once when the server answers, or when a write held as
 * Pending sync lands (as iOS `WarningDismissNoticeGate`, which waits for the write's own answer), never for a refused
 * one. The dismissal runs in [scope] (the app's), so closing the page neither stops it nor loses its notice.
 */
class WarningDismissals(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val rosters: NoticeRosterSource,
    private val notices: CompanyActivityNotices,
    private val scope: CoroutineScope,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) : WarningDismissing {
    override suspend fun dismiss(session: Session, ask: NoticeDismiss.Ask, resolvedKeys: List<String>): ClashApprovalResult = scope.async {
        staffWarningWriteRefusal(engine, online, session, DISMISS_ACTION)?.let { return@async it }
        val writes = engine.warningDismissWrites(ask.keys, resolvedKeys, session.uid, PLATFORM)
            ?: return@async ClashApprovalResult.RulesUnavailable
        // The rule's own null: it cannot be dismissed (web throws "This warning cannot be dismissed.").
        val documents = writes.value ?: return@async ClashApprovalResult.Failed(NOT_DISMISSIBLE, null)
        // Every key was dismissed or approved already, on another device say: nothing to write and nobody to tell again.
        if (documents.isEmpty()) return@async ClashApprovalResult.Saved
        write(session, documents) { tell(session, ask.request) }
    }.await()

    override suspend fun dismissQualification(session: Session, qualification: NoticeDismiss.Qualification): ClashApprovalResult = scope.async {
        staffWarningWriteRefusal(engine, online, session, DISMISS_ACTION)?.let { return@async it }
        val write = engine.qualificationDismissWriteFields(
            qualification.operativeId, qualification.qualificationId, qualification.expiryDayKey, session.uid, PLATFORM,
        ) ?: return@async ClashApprovalResult.RulesUnavailable
        write(session, listOf(write.value ?: return@async ClashApprovalResult.Failed(QUALIFICATION_NOT_DISMISSIBLE, null))) {}
    }.await()

    /** The rulebook's [documents] in one batch; [saved] runs once the server has them, now or later. */
    private suspend fun write(session: Session, documents: List<JsonObject>, saved: suspend () -> Unit): ClashApprovalResult {
        val ops = documents.map { operation(session, it) ?: return ClashApprovalResult.RulesUnavailable }
        val result = writer.batch(ops, session.uid, SyncWriteTrigger.USER_ACTION, onSettledAfterTimeout = { error -> if (error == null) scope.launch { saved() } })
        // Not held up by its notice: the question closes as soon as the server has the dismissal.
        if (result == WriteResult.Saved) scope.launch { saved() }
        return clashApprovalOutcome(result)
    }

    /**
     * One of the rulebook's writes `{ collection, documentId, set, serverTimeFields, merge }` as a batch write. `set`
     * already carries the write metadata (`updatedBy`, `updatedFrom`), and `updatedAt` is one of its server times, so
     * the writer adds none. Null when a part is missing.
     */
    private fun operation(session: Session, write: JsonObject): BatchWrite? {
        val collection = write.text("collection")?.takeIf { it.isNotEmpty() && '/' !in it } ?: return null
        val id = write.text("documentId")?.takeIf { it.isNotEmpty() && '/' !in it } ?: return null
        val merge = (write["merge"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
        val times = (write["serverTimeFields"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null } ?: return null
        return BatchWrite.SetDocument(
            "organizations/${session.organizationId}/$collection/$id", write["set"] as? JsonObject ?: return null,
            withMetadata = false, merge = merge, serverTimeFields = times,
        )
    }

    /**
     * The admins' "Warning dismissed by …" (`warningRemovedNotice`, §13): to `companyActivityRecipients`, named as the
     * other notices name their actor (`annualLeaveAdjustmentAuthorName`). Best effort, as iOS: nothing here undoes the
     * dismissal, and no answer writes nothing.
     */
    private suspend fun tell(session: Session, request: JsonObject) {
        try {
            val roster = rosters.roster(session.organizationId) ?: return
            val recipients = engine.companyActivityRecipients(JsonObject(mapOf("id" to JsonPrimitive(session.uid))), roster) ?: return
            if (recipients.isEmpty()) return
            val name = engine.annualLeaveAdjustmentAuthorName(JsonObject(mapOf("createdBy" to JsonPrimitive(session.uid))), roster) ?: return
            val notice = engine.warningRemovedNotice(name, request) ?: return
            val dedupeKey = notice.text("dedupeKey")
            val rows = recipients.map { recipient ->
                // A null `dedupeKey` is a new id of the app's own (§13), never one made from the word "null".
                val id = if (dedupeKey == null) newId() else engine.notificationDocumentId("$dedupeKey|$recipient") ?: return
                JsonObject(mapOf(
                    "id" to JsonPrimitive(id),
                    "organizationId" to JsonPrimitive(session.organizationId),
                    "type" to (notice["type"] ?: JsonNull),
                    "title" to (notice["title"] ?: JsonNull),
                    "message" to (notice["message"] ?: JsonNull),
                    "relatedId" to (notice["relatedId"] ?: JsonNull),
                    "userId" to JsonPrimitive(recipient),
                ))
            }
            notices.companyActivity(rows, session.uid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The dismissal is saved; its notice is not retried, as every other notice.
        }
    }

    companion object {
        /**
         * The action asked of `offlineAvailability`. The rulebook lists no id for a dismissal, and says an unlisted one
         * is online only; `approvals.clash`, the page's other write, is the same.
         */
        const val DISMISS_ACTION = "warnings.dismiss"

        /** The write metadata's `updatedFrom`, as every Android write. */
        private const val PLATFORM = "android"

        private const val NOT_DISMISSIBLE = "This warning cannot be dismissed."

        /** iOS `FirebaseBackend.dismissExpiredQualification`, the rule's own null. */
        private const val QUALIFICATION_NOT_DISMISSIBLE = "This qualification warning cannot be dismissed."
    }
}
