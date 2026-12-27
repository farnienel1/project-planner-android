package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.OrgComplianceDetails
import us.projectplanner.android.rulebook.OrgComplianceFile
import us.projectplanner.android.rulebook.OrgComplianceWritePlan
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.orgComplianceAddWriteFields
import us.projectplanner.android.rulebook.orgComplianceDetailsError
import us.projectplanner.android.rulebook.orgComplianceDocumentPath
import us.projectplanner.android.rulebook.orgComplianceFileName
import us.projectplanner.android.rulebook.orgCompliancePathLinked
import us.projectplanner.android.rulebook.orgComplianceRemoveWriteFields
import us.projectplanner.android.rulebook.orgComplianceReplaceWriteFields
import us.projectplanner.android.rulebook.orgComplianceStoragePath
import us.projectplanner.android.rulebook.orgComplianceTodayKey
import us.projectplanner.android.rulebook.orgComplianceUpdateWriteFields

/**
 * The offline action ids of insurance & accreditations. The rulebook's `OFFLINE_ACTIONS` does not list them yet, so
 * `offlineAvailability` answers online only (web P113 lists `compliance.save`; `compliance.zip` is proposal P118).
 */
object ComplianceActions {
    const val SAVE = "compliance.save"
    const val ZIP = "compliance.zip"

    /** Making and turning off a share link ([ComplianceSharer]). */
    const val SHARE = "compliance.share"
}

/** The Storage upload kind of an insurance or accreditation file (`STORED_FILE_KINDS`). */
const val ORG_COMPLIANCE_DOCUMENT_KIND = "org_compliance_document"

/** What one insurance & accreditations save came to. The screen words each one. */
sealed interface ComplianceOutcome {
    data object Saved : ComplianceOutcome

    /** Offline and online only: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : ComplianceOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : ComplianceOutcome

    /** The rulebook refused it; [message] is its words (a form check, "removed on another device", a full section, a file). */
    data class Refused(val message: String) : ComplianceOutcome

    /** The server refused it or it could not be sent; [message] is why in the rulebook's words, if it has any. */
    data class Failed(val message: String?) : ComplianceOutcome
}

/**
 * Adds, edits, replaces and removes the organisation's insurance & accreditations (RULEBOOK §31, §24; parity A47). The
 * twin of iOS `FirebaseBackend+OrgCompliance.swift` (`addOrgComplianceDocument`, `updateOrgComplianceDocument`,
 * `replaceOrgComplianceFile`, `removeOrgComplianceDocument`). Every decision is the rulebook's:
 *
 * - online only: `offlineAvailability("compliance.save")` with `OFFLINE_ONLINE_ONLY_MESSAGE`, and each save waits for
 *   the server (a transaction is never held for later);
 * - the form is checked with `orgComplianceDetailsError` before any upload;
 * - the file is checked and uploaded by the shared [StorageUploader] (`uploadAllowed` for `org_compliance_document`) to
 *   `orgComplianceStoragePath`, its stored name from `orgComplianceFileName`;
 * - each write is ONE Firestore transaction on `orgComplianceDocumentPath`: read the stored document, ask the builder
 *   (`orgComplianceAddWriteFields`, `…UpdateWriteFields`, `…ReplaceWriteFields`, `…RemoveWriteFields`) against it, and
 *   merge-set exactly `orgComplianceMergePayload(set)` plus `writeMetadataFields(uid, 'android')` and the server
 *   `updatedAt` (web `firestore.rules` `orgCompliance/{docId}`: only `documents`, `updatedAt`, `updatedBy`,
 *   `updatedFrom`). So an entry another admin added meanwhile is kept: Firestore reruns the body on a conflict;
 * - Edit details and Replace file pass the document as the form opened it (`opened`, 1.198.0): only what this person changed
 *   is saved, so what another admin changed on the same document meanwhile stays;
 * - a new file whose write did not go through is deleted only when `orgCompliancePathLinked` says no entry names it on
 *   a fresh server read (iOS `deleteUnlinkedComplianceObject`); the old file of a replace or remove is deleted the same
 *   way (iOS deletes it at once; see known issue #75). A failed or refused delete keeps the file.
 * - No notices (iOS sends none).
 */
class ComplianceEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val uploader: StorageUploader,
    private val gate: OfflineGate,
    val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** Whether [action] (a [ComplianceActions] id) may be pressed now. */
    suspend fun gate(action: String): ActionGate = gate.gate(action, online.value)

    /** `orgComplianceTodayKey(now, organisation zone)`; null without an answer. */
    suspend fun todayKey(session: Session): String? = engine.orgComplianceTodayKey(nowMs(), session.timeZone)

    /** The form's check (`orgComplianceDetailsError`): the rulebook's words, `Answered(null)` when it may be saved. */
    suspend fun detailsError(section: String, details: OrgComplianceDetails, todayKey: String): Answered<String>? =
        engine.orgComplianceDetailsError(section, details, todayKey)

    /** The checks of a picked file (`org_compliance_document`), whose photo is redrawn before it goes up. */
    val picks: PickChecks = uploader.picks(ORG_COMPLIANCE_DOCUMENT_KIND)

    /** Before a picked file is copied, when the picker told its size: `uploadAllowed` without bytes. Null: go on and copy. */
    suspend fun checkFileBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        uploader.checkPickBeforeCopy(ORG_COMPLIANCE_DOCUMENT_KIND, fileName, declaredType, sizeBytes)

    /**
     * Upload: [source] to a new object, then `orgComplianceAddWriteFields` in one transaction. [pickedName]: what the picker
     * called it, "" when it did not say (a redrawn photo's own name is the app's). iOS `addOrgComplianceDocument`.
     */
    suspend fun add(session: Session, section: String, details: OrgComplianceDetails, source: UploadSource, pickedName: String = source.fileName): ComplianceOutcome =
        withNewFile(session, section, details, source, pickedName, replacing = null)

    /** The document a new file takes the place of: its id, and its details as the form [opened] them. */
    private class Replaced(val entryId: String, val opened: OrgComplianceDetails)

    /**
     * Replace file: [source] to a new object, then `orgComplianceReplaceWriteFields` (same entry, new file and details).
     * The old file (`replacedPath`) is deleted when no entry names it any more. [opened]: the details as the form opened
     * them. iOS `replaceOrgComplianceFile`.
     */
    suspend fun replace(
        session: Session, section: String, entryId: String, details: OrgComplianceDetails, opened: OrgComplianceDetails, source: UploadSource, pickedName: String = source.fileName,
    ): ComplianceOutcome = withNewFile(session, section, details, source, pickedName, replacing = Replaced(entryId, opened))

    /**
     * Edit details (no file change): `orgComplianceUpdateWriteFields` in one transaction. [opened]: the details as the form
     * opened them. iOS `updateOrgComplianceDocument`.
     */
    suspend fun update(session: Session, section: String, entryId: String, details: OrgComplianceDetails, opened: OrgComplianceDetails): ComplianceOutcome {
        gateOutcome()?.let { return it }
        val today = todayKey(session) ?: return ComplianceOutcome.RulesUnavailable
        checkDetails(section, details, today)?.let { return it }
        val docPath = engine.orgComplianceDocumentPath(session.organizationId) ?: return ComplianceOutcome.RulesUnavailable
        val updatedAt = nowMs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val plan = engine.orgComplianceUpdateWriteFields(
                read(docPath), section, session.organizationId, entryId, today, details, opened, updatedAt, session.uid,
            ) ?: noAnswer()
            plan.payload?.let { setMerge(docPath, it, withMetadata = true) }
            plan
        }
        val plan = when (result) {
            is TransactionResult.Committed -> result.value
            else -> return failure(result)
        }
        return when (plan.outcome) {
            "changed", "unchanged" -> ComplianceOutcome.Saved
            else -> refusal(plan)
        }
    }

    /**
     * Remove (after the screen's confirm): `orgComplianceRemoveWriteFields` in one transaction, then the file
     * (`removedPath`) when no entry names it any more. A document already gone saves nothing and is not an error (as
     * iOS). iOS `removeOrgComplianceDocument`.
     */
    suspend fun remove(session: Session, section: String, entryId: String): ComplianceOutcome {
        gateOutcome()?.let { return it }
        val docPath = engine.orgComplianceDocumentPath(session.organizationId) ?: return ComplianceOutcome.RulesUnavailable
        // Sent from here: the transaction and the old file's clean-up finish even if the page closes.
        return withContext(NonCancellable) {
            val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
                val plan = engine.orgComplianceRemoveWriteFields(read(docPath), section, session.organizationId, entryId) ?: noAnswer()
                plan.payload?.let { setMerge(docPath, it, withMetadata = true) }
                plan
            }
            when (result) {
                is TransactionResult.Committed -> {
                    result.value.oldPath?.let { deleteIfUnlinked(docPath, it) }
                    ComplianceOutcome.Saved
                }
                else -> failure(result, NotSaved.COMPLIANCE_REMOVE)
            }
        }
    }

    // MARK: - Plumbing

    private suspend fun withNewFile(
        session: Session,
        section: String,
        details: OrgComplianceDetails,
        source: UploadSource,
        pickedName: String,
        replacing: Replaced?,
    ): ComplianceOutcome {
        gateOutcome()?.let { return it }
        val today = todayKey(session) ?: return ComplianceOutcome.RulesUnavailable
        checkDetails(section, details, today)?.let { return it }
        val docPath = engine.orgComplianceDocumentPath(session.organizationId) ?: return ComplianceOutcome.RulesUnavailable
        val uploadedAt = uploader.momentFor(nowMs())
        // The path is noted before its bytes are sent: an upload that lands as it is stopped, or whose answer is lost, is in
        // Storage all the same, so it is deleted again (as `SubcontractorDocumentEditor`).
        var started: String? = null
        val uploaded = try {
            uploader.uploadUnlessStalled(ORG_COMPLIANCE_DOCUMENT_KIND, source, onStarting = { started = it }) { extension ->
                engine.orgComplianceStoragePath(session.organizationId, session.uid, uploadedAt, extension)?.value
            }
        } catch (e: CancellationException) {
            discardStalled(started) { uploader.deleteEach(listOf(it)) }
            throw e
        }
        val (path, type) = when (uploaded) {
            null -> {
                discardStalled(started) { uploader.deleteEach(listOf(it)) }
                return ComplianceOutcome.Failed(engine.uploadStalledWords(pickedName))
            }
            is UploadOutcome.Uploaded -> uploaded.path to uploaded.contentType
            is UploadOutcome.Refused -> return ComplianceOutcome.Refused(uploaded.message)
            UploadOutcome.RulesUnavailable -> return ComplianceOutcome.RulesUnavailable
            is UploadOutcome.Failed -> {
                discardStalled(started) { uploader.deleteEach(listOf(it)) }
                return ComplianceOutcome.Failed(engine.failureSentence(NotSaved.COMPLIANCE, uploaded.message))
            }
        }
        // From here the new object exists. Until the transaction is sent, any way out (a refusal, no answer, the person
        // closing the form) deletes it; once sent, it may still land, so it is kept unless the server says it is unlinked.
        var sent = false
        try {
            val fileName = engine.orgComplianceFileName(pickedName, path) ?: return ComplianceOutcome.RulesUnavailable
            val file = OrgComplianceFile(path, fileName, type, source.file.length(), uploadedAt, session.uid)
            sent = true
            // Sent: the transaction and its clean-up finish even if the person closes the form now (known issue #75).
            return withContext(NonCancellable) { commitNewFile(session, section, docPath, today, details, file, replacing) }
        } finally {
            if (!sent) withContext(NonCancellable) { uploader.deleteEach(listOf(path)) }
        }
    }

    /** The transaction of an upload or replace and its clean-up, once the new file exists. Called without cancellation. */
    private suspend fun commitNewFile(
        session: Session,
        section: String,
        docPath: String,
        today: String,
        details: OrgComplianceDetails,
        file: OrgComplianceFile,
        replacing: Replaced?,
    ): ComplianceOutcome {
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(docPath)
            val plan = if (replacing == null) {
                engine.orgComplianceAddWriteFields(stored, section, session.organizationId, today, details, file)
            } else {
                engine.orgComplianceReplaceWriteFields(stored, section, session.organizationId, replacing.entryId, today, details, replacing.opened, file)
            } ?: noAnswer()
            plan.payload?.let { setMerge(docPath, it, withMetadata = true) }
            plan
        }
        val plan = when (result) {
            is TransactionResult.Committed -> result.value
            else -> {
                // The write may still have committed (a lost answer): delete the file only when no entry names it.
                deleteIfUnlinked(docPath, file.path)
                return failure(result)
            }
        }
        val linked = if (replacing == null) plan.outcome == "added" || plan.outcome == "alreadyLinked" else plan.outcome == "replaced" || plan.outcome == "alreadyLinked"
        if (!linked) {
            // The builder wrote nothing (full section, missing entry, invalid): the new file is nobody's.
            uploader.deleteEach(listOf(file.path))
            return refusal(plan)
        }
        plan.oldPath?.let { deleteIfUnlinked(docPath, it) }
        return ComplianceOutcome.Saved
    }

    /**
     * Deletes [path] only when a fresh server read of the document says no entry names it (`orgCompliancePathLinked`
     * false). A failed read or no answer keeps the file (iOS `deleteUnlinkedComplianceObject`).
     */
    private suspend fun deleteIfUnlinked(docPath: String, path: String) = withContext(NonCancellable) {
        val stored = when (val read = reader.serverOnly(docPath)) {
            is DocumentRead.Found -> FirestoreJson.document(read.data)
            DocumentRead.Missing -> null
            is DocumentRead.Failed -> return@withContext
        }
        if (engine.orgCompliancePathLinked(stored, path) == false) uploader.deleteEach(listOf(path))
    }

    private suspend fun checkDetails(section: String, details: OrgComplianceDetails, today: String): ComplianceOutcome? {
        val error = engine.orgComplianceDetailsError(section, details, today) ?: return ComplianceOutcome.RulesUnavailable
        return error.value?.let { ComplianceOutcome.Refused(it) }
    }

    /** The builder's refusal in its own words; one without words is a failure the screen words. */
    private fun refusal(plan: OrgComplianceWritePlan): ComplianceOutcome =
        plan.error?.let { ComplianceOutcome.Refused(it) } ?: ComplianceOutcome.Failed(null)

    private suspend fun failure(result: TransactionResult<*>, sentence: String = NotSaved.COMPLIANCE): ComplianceOutcome = when (result) {
        is TransactionResult.Committed -> ComplianceOutcome.Saved
        TransactionResult.RulesUnavailable -> ComplianceOutcome.RulesUnavailable
        TransactionResult.NotAllowed -> ComplianceOutcome.Failed(sentence)
        is TransactionResult.Failed -> ComplianceOutcome.Failed(engine.failureWords(sentence, result))
    }

    private suspend fun gateOutcome(): ComplianceOutcome? = when (val g = gate(ComplianceActions.SAVE)) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> ComplianceOutcome.Offline(g.message)
        ActionGate.RulesUnavailable -> ComplianceOutcome.RulesUnavailable
    }
}
