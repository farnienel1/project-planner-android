package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.JobTypesWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.jobTypeDeleteRefusal
import us.projectplanner.android.rulebook.jobTypeNameRefusal
import us.projectplanner.android.rulebook.jobTypesChangeWriteFields
import us.projectplanner.android.rulebook.jobTypesRecoveredFromJobs
import us.projectplanner.android.rulebook.parseJobTypesDocument
import us.projectplanner.android.rulebook.textConstant

/** What adding or removing one job type came to. */
sealed interface JobTypeSave {
    data object Saved : JobTypeSave

    /** `jobTypesChangeWriteFields` had nothing to write: the name is stored already (also in other letters), or was not. */
    data object NothingToSave : JobTypeSave

    /** Offline: online only. [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was written. */
    data class OnlineOnly(val message: String) : JobTypeSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : JobTypeSave

    /**
     * Refused, or it could not be sent; [message] is the rulebook's: a name that may not be added, no permission, or why the server refused it
     * ([us.projectplanner.android.rulebook.serverErrorReason]). [said]: the same where no title says what was not done, so that comes first.
     */
    data class Failed(val message: String, val said: String = message) : JobTypeSave

    /** Not deleted: a standard job type, or one a job still has (`jobTypeDeleteRefusal`), in the rulebook's words. Nothing was written. */
    data class Stays(val title: String, val message: String) : JobTypeSave
}

/** The Job types page's view of [JobTypesEditor], so its controller is tested with a fake. */
interface JobTypesEditing {
    val connection: StateFlow<Boolean>

    /** Null when the list may be changed now; else [JobTypeSave.OnlineOnly] or [JobTypeSave.RulesUnavailable]. */
    suspend fun blocked(): JobTypeSave?

    /** [shown]: the names the page shows now (stored, on a job, or a default). One of them is refused in the rulebook's words. */
    suspend fun add(session: Session, name: String, shown: List<String>): JobTypeSave

    /** [jobs]: the company's jobs as they are now ([WorkCatalogueData.jobsNow]); when they were not read, nothing is deleted. */
    suspend fun remove(session: Session, name: String, jobs: Live?): JobTypeSave
}

/**
 * Adding and removing a job type (parity A45, RULEBOOK §21 1.10.0 and 1.158.0 P567; iOS `ProjectStore.addJobType` /
 * `removeJobType`): `organizations/{orgId}/settings/{JOB_TYPES_DOCUMENT_ID}`, online only
 * (`offlineAvailability('settings.job_types')`).
 *
 * A name to add goes to `jobTypeNameRefusal` with the names shown first (1.175.0, P655; iOS `AddJobTypeView.addJobType`).
 * A name to delete that would only come back, a default or one still on a job, is not deleted and the page says why
 * (`jobTypeDeleteRefusal`, 1.197.0, point 132; RULEBOOK §1). Without the jobs nobody can say, and nothing is deleted
 * ([OFFLINE_MESSAGE]).
 *
 * One transaction: the list as stored now (`parseJobTypesDocument`) goes to `jobTypesChangeWriteFields` with this one
 * name, so a name somebody else saved meanwhile stays. Its `jobTypes` alone is written, with the write metadata; the
 * document is made with `organizationId` when the company has none yet. The names the page shows that are only on jobs are
 * never saved. Who may write is the server's: admins and managers.
 */
class JobTypesEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
) : JobTypesEditing {
    override val connection: StateFlow<Boolean> get() = online

    override suspend fun blocked(): JobTypeSave? = when (val answer = gate.gate(ACTION, online.value)) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> JobTypeSave.OnlineOnly(answer.message)
        ActionGate.RulesUnavailable -> JobTypeSave.RulesUnavailable
    }

    override suspend fun add(session: Session, name: String, shown: List<String>): JobTypeSave {
        val refusal = engine.jobTypeNameRefusal(name, shown) ?: return JobTypeSave.RulesUnavailable
        refusal.value?.let { return JobTypeSave.Failed(it) }
        return change(session, NotSaved.JOB_TYPE_ADD, add = listOf(name))
    }

    override suspend fun remove(session: Session, name: String, jobs: Live?): JobTypeSave {
        blocked()?.let { return it }
        if (jobs is Live.RulesUnavailable) return JobTypeSave.RulesUnavailable
        // Some of the jobs, or the ones this phone kept from before, is not "no job has it": the server has to have answered.
        val read = (jobs as Live.Rows?)?.takeIf { it.failedSources == 0 && it.serverAnswered }
            ?: return engine.textConstant(OFFLINE_MESSAGE)?.let(JobTypeSave::OnlineOnly) ?: JobTypeSave.RulesUnavailable
        val onJobs = engine.jobTypesRecoveredFromJobs(read.stored) ?: return JobTypeSave.RulesUnavailable
        val refusal = engine.jobTypeDeleteRefusal(name, onJobs) ?: return JobTypeSave.RulesUnavailable
        refusal.value?.let { return JobTypeSave.Stays(it.title, it.message) }
        return change(session, NotSaved.JOB_TYPE_DELETE, remove = listOf(name))
    }

    private suspend fun change(session: Session, sentence: String, add: List<String> = emptyList(), remove: List<String> = emptyList()): JobTypeSave {
        blocked()?.let { return it }
        val documentId = engine.textConstant(DOCUMENT_ID)?.takeIf { it.isNotBlank() } ?: return JobTypeSave.RulesUnavailable
        val path = "organizations/${session.organizationId}/settings/$documentId"
        // Firestore runs the body again when a commit's answer is lost, also when that commit was saved: "nothing to
        // write" is then this very change.
        var sent = false
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val document = read(path)
            val stored = engine.parseJobTypesDocument(document, null) ?: noAnswer()
            when (val write = engine.jobTypesChangeWriteFields(stored, add, remove) ?: noAnswer()) {
                JobTypesWrite.Nothing -> sent
                is JobTypesWrite.Change -> {
                    if (document != null) update(path, RulebookWrite(write.set), withMetadata = true)
                    else create(path, JsonObject(write.set + ("organizationId" to JsonPrimitive(session.organizationId))), withMetadata = true)
                    sent = true
                    true
                }
            }
        }
        return when (result) {
            is TransactionResult.Committed -> if (result.value) JobTypeSave.Saved else JobTypeSave.NothingToSave
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> JobTypeSave.RulesUnavailable
            is TransactionResult.Failed ->
                if (result.code != PERMISSION_DENIED) JobTypeSave.Failed(result.message, engine.failureWords(sentence, result))
                else engine.textConstant(PERMISSION_MESSAGE)?.let { JobTypeSave.Failed(it) } ?: JobTypeSave.RulesUnavailable
        }
    }

    companion object {
        /** `OFFLINE_ACTIONS` (1.158.0, P567). */
        const val ACTION = "settings.job_types"
        private const val OFFLINE_MESSAGE = "OFFLINE_ONLINE_ONLY_MESSAGE"
        private const val DOCUMENT_ID = "JOB_TYPES_DOCUMENT_ID"
        private const val PERMISSION_MESSAGE = "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION"
        private const val PERMISSION_DENIED = "permission-denied"
    }
}
