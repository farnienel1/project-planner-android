package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SubcontractorDocument
import us.projectplanner.android.rulebook.SubcontractorDocumentAnswer
import us.projectplanner.android.rulebook.SubcontractorDocumentExpiry
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.fileDeletePermission
import us.projectplanner.android.rulebook.orgComplianceMissingMessage
import us.projectplanner.android.rulebook.parseSubcontractorDocuments
import us.projectplanner.android.rulebook.subcontractorDocumentAddWriteFields
import us.projectplanner.android.rulebook.subcontractorDocumentExpiryState
import us.projectplanner.android.rulebook.subcontractorDocumentExpiryWriteFields
import us.projectplanner.android.rulebook.subcontractorDocumentKinds
import us.projectplanner.android.rulebook.subcontractorDocumentLabels
import us.projectplanner.android.rulebook.subcontractorDocumentRemoveWriteFields
import us.projectplanner.android.rulebook.subcontractorDocumentStoragePath
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.textConstant
import kotlin.coroutines.cancellation.CancellationException

/**
 * The offline action id of a sub contractor's documents (upload, Edit expiry, Remove). The rulebook does not list it
 * yet, so `offlineAvailability` answers online only, as iOS (proposal P113).
 */
const val SUBCONTRACTOR_DOCUMENTS_ACTION = "subcontractors.documents"

/** The Storage upload kind of a sub contractor document (`STORED_FILE_KINDS`: photos and PDFs, 10 MB). */
const val SUBCONTRACTOR_DOCUMENT_UPLOAD_KIND = "subcontractor_document"

/** One document row: the stored [document] and where its expiry stands today ([expiry], the rulebook's label). */
data class FirmDocumentRow(val document: SubcontractorDocument, val expiry: SubcontractorDocumentExpiry)

/** One kind's block ("Insurance", "RAMS") with its rows, in stored order. */
data class FirmDocumentKind(val kind: String, val label: String, val rows: List<FirmDocumentRow>)

/** A firm's documents as the page shows them, with the rulebook's [emptyText] and [expiryLabel] ("Expiry date (optional)"). */
data class FirmDocuments(val kinds: List<FirmDocumentKind>, val emptyText: String, val expiryLabel: String)

/**
 * A firm's Insurance and RAMS documents from its stored document [data] (iOS `SubcontractorDocumentsSection`):
 * `SUBCONTRACTOR_DOCUMENT_KINDS` in order with `SUBCONTRACTOR_DOCUMENT_LABELS`, `parseSubcontractorDocuments`, and for
 * each row `subcontractorDocumentExpiryState` on the organisation's day ([timeZone]). Null when any answer is missing.
 */
suspend fun RulebookEngine.firmDocuments(firmId: String, data: JsonObject, organizationId: String, nowMs: Long, timeZone: String): FirmDocuments? {
    val kinds = subcontractorDocumentKinds() ?: return null
    val labels = subcontractorDocumentLabels() ?: return null
    val parsed = parseSubcontractorDocuments(firmId, data, organizationId) ?: return null
    val emptyText = textConstant("SUBCONTRACTOR_DOCUMENTS_EMPTY_TEXT") ?: return null
    val expiryLabel = textConstant("SUBCONTRACTOR_DOCUMENT_EXPIRY_LABEL") ?: return null
    return FirmDocuments(
        kinds = kinds.map { kind ->
            FirmDocumentKind(
                kind = kind,
                label = labels[kind] ?: return null,
                rows = parsed[kind].orEmpty().map { doc ->
                    FirmDocumentRow(doc, subcontractorDocumentExpiryState(doc.expiresOn, nowMs, timeZone) ?: return null)
                },
            )
        },
        emptyText = emptyText,
        expiryLabel = expiryLabel,
    )
}

/** What one document action came to. The page words each one; none of them is a guess. */
sealed interface DocumentOutcome {
    /** The server confirmed it (or it had already happened: an entry linked by a first attempt, one already removed). */
    data object Saved : DocumentOutcome

    /** Removed from the list, but the file is kept: [message] is `FILE_KEPT_ON_REMOVE_COPY` (null without an answer). */
    data class SavedFileKept(val message: String?) : DocumentOutcome

    /** No connection and the action is online only: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : DocumentOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written (an uploaded file was deleted again). */
    data object RulesUnavailable : DocumentOutcome

    /**
     * The rulebook refused it with [message]: the file (`uploadAllowed`), a full list (`SUBCONTRACTOR_DOCUMENTS_FULL_MESSAGE`),
     * an expiry that is not a date, the firm deleted elsewhere (`EDIT_OF_MISSING_DOCUMENT_MESSAGE`). Nothing written.
     */
    data class Refused(val message: String) : DocumentOutcome

    /** The builder answered `invalid` for an upload: nothing written, the file deleted again (iOS's own words). */
    data object NotSaved : DocumentOutcome

    /** Edit expiry: the document was removed on another device (`missing`), in `ORG_COMPLIANCE_MESSAGES.missing`'s words. */
    data class DocumentGone(val message: String) : DocumentOutcome

    /** The server refused it or it could not be sent; [message] is why in the rulebook's words, if it has any. [named]: it says which file it was. */
    data class Failed(val message: String?, val named: Boolean = false) : DocumentOutcome
}

/**
 * Uploads, re-dates and removes a sub contractor's Insurance and RAMS documents (RULEBOOK §30, §24; parity A46, wave 6
 * slice 4a). Every decision is the rulebook's; this class passes inputs and writes the answers.
 * iOS: `FirebaseBackend+SubcontractorDocuments.swift` (`uploadSubcontractorDocument`, `setSubcontractorDocumentExpiry`,
 * `removeSubcontractorDocument`, `deleteSubcontractorUploadIfUnlinked`).
 *
 * - Every action is gated with `offlineAvailability` ([SUBCONTRACTOR_DOCUMENTS_ACTION]) and `OFFLINE_ONLINE_ONLY_MESSAGE`.
 * - The file goes through the shared [StorageUploader] (`uploadAllowed` for `subcontractor_document`) to
 *   `subcontractorDocumentStoragePath`.
 * - Each list change is ONE transaction on the stored firm (`organizations/{org}/subcontractors/{id}`): read it, ask the
 *   builder (`subcontractorDocumentAddWriteFields`, `…ExpiryWriteFields`, `…RemoveWriteFields`), write its one field path
 *   with `writeMetadataFields(uid, 'android')` and `updatedAt` as server time — one change per write, as web's
 *   `subDocsWrite` rule demands, and an entry another device added meanwhile is kept.
 * - A file uploaded but not linked is deleted again when `fileDeletePermission` allows it (the uploader's undo window);
 *   after a failed link the server copy is read first, and the file is kept when the builder says it is already linked
 *   or the read fails (iOS: an unlinked file is safer than a linked entry whose file is gone).
 * - Remove deletes the Storage object only when `fileDeletePermission` allows it; otherwise it is kept and
 *   `FILE_KEPT_ON_REMOVE_COPY` is shown.
 * - No notices (iOS sends none).
 */
class SubcontractorDocumentEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val uploader: StorageUploader,
    private val gate: OfflineGate,
    val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** Whether the actions may be pressed now. */
    suspend fun gate(): ActionGate = gate.gate(SUBCONTRACTOR_DOCUMENTS_ACTION, online.value)

    /** The checks of a picked and copied file (`subcontractor_document`), whose photo is redrawn before it goes up. */
    val picks: PickChecks = uploader.picks(SUBCONTRACTOR_DOCUMENT_UPLOAD_KIND)

    /** Before a picked file is copied, when the picker told its size: `uploadAllowed` without bytes. Null: go on. */
    suspend fun checkBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        uploader.checkPickBeforeCopy(SUBCONTRACTOR_DOCUMENT_UPLOAD_KIND, fileName, declaredType, sizeBytes)

    /**
     * Uploads [source] as a [kind] document of firm [firmId] and links it with [expiresOn] (`YYYY-MM-DD` or null), as
     * [name]. Once the file is in Storage, the link and any clean-up finish even if the caller is cancelled.
     */
    suspend fun upload(session: Session, firmId: String, kind: String, source: UploadSource, name: String, expiresOn: String?): DocumentOutcome {
        gateOutcome()?.let { return it }
        val org = session.organizationId
        val uid = session.uid
        val ms = uploader.momentFor(nowMs())
        // The path is recorded before its bytes are sent: an upload that finishes as Cancel lands can lose its
        // success answer, yet the object is in Storage (as `PayeClaimEditor`). A cancelled upload deletes it again.
        var started: String? = null
        val uploaded = try {
            uploader.uploadUnlessStalled(SUBCONTRACTOR_DOCUMENT_UPLOAD_KIND, source, onStarting = { started = it }) { extension ->
                engine.subcontractorDocumentStoragePath(org, firmId, uid, ms, extension)?.value
            }
        } catch (e: CancellationException) {
            started?.let { path -> withContext(NonCancellable) { discard(session, path, ms) } }
            throw e
        }
        val (path, type) = when (uploaded) {
            null -> {
                discardStalled(started) { discard(session, it, ms) }
                val words = engine.uploadStalledWords(name)
                return DocumentOutcome.Failed(words, named = words != null)
            }
            is UploadOutcome.Uploaded -> uploaded.path to uploaded.contentType
            is UploadOutcome.Refused -> return DocumentOutcome.Refused(uploaded.message)
            UploadOutcome.RulesUnavailable -> return DocumentOutcome.RulesUnavailable
            is UploadOutcome.Failed -> {
                // A failed put may still have landed (a lost answer): delete it when allowed, as a cancelled one.
                started?.let { path -> withContext(NonCancellable) { discard(session, path, ms) } }
                return DocumentOutcome.Failed(engine.failureSentence(NotSaved.COMPLIANCE, uploaded.message))
            }
        }
        val size = source.file.length()
        return withContext(NonCancellable) {
            suspend fun plan(stored: JsonObject) = engine.subcontractorDocumentAddWriteFields(
                stored, kind, firmId, org, path, name, type, size, ms, uid, expiresOn,
            )
            val result = listTransaction(session, firmId) { stored -> plan(stored) }
            when (result) {
                is ListResult.Done -> when (result.answer.outcome) {
                    "added", "alreadyLinked" -> DocumentOutcome.Saved
                    "refused" -> {
                        discard(session, path, ms)
                        engine.textConstant("SUBCONTRACTOR_DOCUMENTS_FULL_MESSAGE")?.let { DocumentOutcome.Refused(it) } ?: DocumentOutcome.RulesUnavailable
                    }
                    else -> {
                        discard(session, path, ms)
                        DocumentOutcome.NotSaved
                    }
                }
                else -> {
                    if (result is ListResult.Failed) discardIfUnlinked(session, firmId, path, ms) { plan(it) } else discard(session, path, ms)
                    result.outcome()
                }
            }
        }
    }

    /** Edit expiry: one document's expiry ([expiresOn] `YYYY-MM-DD`, or null to clear it). */
    suspend fun setExpiry(session: Session, firmId: String, kind: String, entryId: String, expiresOn: String?): DocumentOutcome {
        gateOutcome()?.let { return it }
        val result = listTransaction(session, firmId) { stored ->
            engine.subcontractorDocumentExpiryWriteFields(stored, kind, firmId, entryId, expiresOn)
        }
        if (result !is ListResult.Done) return result.outcome()
        return when (result.answer.outcome) {
            "changed", "unchanged" -> DocumentOutcome.Saved
            "missing" -> engine.orgComplianceMissingMessage()?.let { DocumentOutcome.DocumentGone(it) } ?: DocumentOutcome.RulesUnavailable
            else -> engine.textConstant("SUBCONTRACTOR_DOCUMENT_EXPIRY_INVALID_MESSAGE")?.let { DocumentOutcome.Refused(it) } ?: DocumentOutcome.RulesUnavailable
        }
    }

    /** Remove: unlinks [document]; its file is deleted only when `fileDeletePermission` allows it. */
    suspend fun remove(session: Session, firmId: String, kind: String, document: SubcontractorDocument): DocumentOutcome {
        gateOutcome()?.let { return it }
        val result = listTransaction(session, firmId, NotSaved.COMPLIANCE_REMOVE) { stored ->
            engine.subcontractorDocumentRemoveWriteFields(stored, kind, firmId, document.id)
        }
        if (result !is ListResult.Done) return result.outcome()
        val removed = result.answer.removedPath ?: return DocumentOutcome.Saved
        return withContext(NonCancellable) {
            if (deleteIfAllowed(session, removed, document.uploadedAtMs)) DocumentOutcome.Saved
            else DocumentOutcome.SavedFileKept(engine.textConstant("FILE_KEPT_ON_REMOVE_COPY"))
        }
    }

    // MARK: - Plumbing

    private sealed interface ListResult {
        data class Done(val answer: SubcontractorDocumentAnswer) : ListResult
        data object Gone : ListResult
        data object RulesUnavailable : ListResult
        data class NotAllowed(val message: String) : ListResult
        data class Failed(val message: String) : ListResult
    }

    private suspend fun ListResult.outcome(): DocumentOutcome = when (this) {
        is ListResult.Done -> DocumentOutcome.Saved
        ListResult.Gone -> engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE")?.let { DocumentOutcome.Refused(it) } ?: DocumentOutcome.RulesUnavailable
        ListResult.RulesUnavailable -> DocumentOutcome.RulesUnavailable
        is ListResult.NotAllowed -> DocumentOutcome.Failed(message)
        is ListResult.Failed -> DocumentOutcome.Failed(message)
    }

    private fun firmPath(session: Session, firmId: String) = "organizations/${session.organizationId}/subcontractors/$firmId"

    /**
     * One transaction: read the stored firm, ask [plan] for the list write, write it (one field path) with write
     * metadata and `updatedAt` as server time. A firm deleted elsewhere is never re-created ([ListResult.Gone]).
     * [sentence]: what the page says before the server's reason.
     */
    private suspend fun listTransaction(
        session: Session, firmId: String, sentence: String = NotSaved.COMPLIANCE, plan: suspend (JsonObject) -> SubcontractorDocumentAnswer?,
    ): ListResult {
        val path = firmPath(session, firmId)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction null
            val answer = plan(stored) ?: noAnswer()
            answer.write?.let { writeList(path, it.fieldPath, it.value) }
            answer
        }
        return when (result) {
            is TransactionResult.Committed -> result.value?.let { ListResult.Done(it) } ?: ListResult.Gone
            TransactionResult.RulesUnavailable -> ListResult.RulesUnavailable
            TransactionResult.NotAllowed -> ListResult.NotAllowed(sentence)
            is TransactionResult.Failed -> ListResult.Failed(engine.failureWords(sentence, result))
        }
    }

    private fun TransactionWriter.writeList(path: String, fieldPath: String, value: JsonArray) =
        update(path, RulebookWrite(JsonObject(mapOf(fieldPath to value))), withMetadata = true)

    /**
     * After a failed link (iOS `deleteSubcontractorUploadIfUnlinked`): reads the firm from the server and deletes the new
     * file only when the builder does not answer `alreadyLinked` for it. A failed read keeps the file.
     */
    private suspend fun discardIfUnlinked(session: Session, firmId: String, path: String, uploadedAtMs: Long, plan: suspend (JsonObject) -> SubcontractorDocumentAnswer?) {
        val read = reader.serverOnly(firmPath(session, firmId))
        if (read is DocumentRead.Found) {
            val answer = plan(FirestoreJson.document(read.data)) ?: return
            if (answer.outcome == "alreadyLinked") return
        } else if (read !is DocumentRead.Missing) {
            return
        }
        discard(session, path, uploadedAtMs)
    }

    /** Deletes the file this person just uploaded, when `fileDeletePermission` allows it (best effort). */
    private suspend fun discard(session: Session, path: String, uploadedAtMs: Long) {
        deleteIfAllowed(session, path, uploadedAtMs)
    }

    /** True when `fileDeletePermission` allowed the delete and Storage did it. */
    private suspend fun deleteIfAllowed(session: Session, path: String, uploadedAtMs: Long?): Boolean {
        val role = engine.taskViewerRole(session.userDocument) ?: return false
        val allowed = engine.fileDeletePermission(path, session.organizationId, session.uid, role, nowMs(), uploadedAtMs) ?: return false
        if (!allowed) return false
        return uploader.deleteEach(listOf(path)).isNotEmpty()
    }

    private suspend fun gateOutcome(): DocumentOutcome? = when (val g = gate()) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> DocumentOutcome.Offline(g.message)
        ActionGate.RulesUnavailable -> DocumentOutcome.RulesUnavailable
    }
}
