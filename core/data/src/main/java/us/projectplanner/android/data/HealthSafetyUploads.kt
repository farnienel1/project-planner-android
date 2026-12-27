package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.HealthSafetyFolder
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.NewHealthSafetyRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.fileDeletePermission
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.healthSafetyJobFilePath
import us.projectplanner.android.rulebook.newCompanyToolboxTalk
import us.projectplanner.android.rulebook.newOtherHealthSafetyDocument
import us.projectplanner.android.rulebook.newRamsDocument
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.uploadPdfContentType

/** `STORED_FILE_KINDS`: a job's health & safety file (photos and PDF, `uploadAllowed` decides). */
const val HEALTH_SAFETY_UPLOAD_KIND = "health_safety"

/**
 * Online only (iPhone: a save it can't confirm is "not saved"). The rulebook has no row for it, which its
 * `offlineAvailability` answers as online only.
 */
const val HEALTH_SAFETY_UPLOAD_ACTION = "health_safety.upload_document"

/**
 * What the person typed for a new RAMS, H&S document or toolbox talk. [id] is made once, when the form opens, so a save
 * pressed again after a lost answer finds its row already there instead of adding a second one.
 */
sealed interface HsNewDocument {
    val id: String
    val title: String

    /** iOS `HSRamsUploadSheet`: [trade] is "General" for "Unassigned" (iOS `trade ?? "General"`); [reviewDayKey] the review date's day (`YYYY-MM-DD`). */
    data class Rams(override val id: String, override val title: String, val trade: String, val reviewDayKey: String) : HsNewDocument

    /** iOS `HSOtherDocumentUploadSheet`: [category] `trade` or `site_wide`. */
    data class Other(
        override val id: String,
        override val title: String,
        val trade: String?,
        val category: String,
        val issuableToClient: Boolean,
    ) : HsNewDocument

    /** iOS `HSUploadTalkSheet`: the company's own talk. [category] is the trade picked; [trade] the same, null for a general talk. */
    data class Talk(override val id: String, override val title: String, val category: String, val trade: String?, val purpose: String) : HsNewDocument
}

/** What one save came to. The page words each one; none of them is a guess. */
sealed interface HsUploadOutcome {
    /** The server confirmed it. */
    data object Saved : HsUploadOutcome

    /** An earlier press of the same form had already saved it (its answer was lost): nothing written again. */
    data object AlreadySaved : HsUploadOutcome

    /** No connection: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : HsUploadOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : HsUploadOutcome

    /** The rulebook refused the file with [message] (`uploadAllowed`), or the job's page is full. Nothing written. */
    data class Refused(val message: String) : HsUploadOutcome

    /** A toolbox talk needs its PDF (iOS picks `.pdf` only): none was picked, or it is not one. */
    data object PdfNeeded : HsUploadOutcome

    /** The file could not be sent. Nothing written. */
    data object UploadFailed : HsUploadOutcome

    /** The file went up but its link could not be made: nothing written, the file deleted again. */
    data object LinkFailed : HsUploadOutcome

    /** The server refused the row, or it could not be sent; [message] is the reason. The file is deleted again. */
    data class Failed(val message: String?) : HsUploadOutcome

    /** The row was handed over but no answer came back, and the stored list could not be read either. */
    data object Unconfirmed : HsUploadOutcome
}

/**
 * Puts a new RAMS, H&S document or the company's own toolbox talk on a job (parity A54). iOS:
 * `ProjectHealthSafetyViewModel.addRams` / `addOtherDoc` / `addUploadedTalk` → `FirebaseBackend.uploadHealthSafetyFile`
 * and `saveHealthSafetyData`.
 *
 * 1. `offlineAvailability` ([HEALTH_SAFETY_UPLOAD_ACTION]): online only.
 * 2. The file, when one was picked (a talk must have its PDF), through the shared [StorageUploader] (`uploadAllowed`
 *    for `health_safety`) to `healthSafetyFileStoragePath`, then its link.
 * 3. One transaction reads both stored copies (`healthSafetyDocumentIds`) as one list ([mergedHealthSafetyDocuments]) and asks
 *    the rulebook for the row (`newRamsDocument`, `newOtherHealthSafetyDocument`, `newCompanyToolboxTalk`, P709): its version,
 *    status and category words are theirs. Only that row is added to the shared document (the first id, [HsRowChange]) through
 *    `healthSafetyDocumentWriteFields`, with `writeMetadataFields(uid, 'android')`. A row with this id already stored is left
 *    as it is.
 * 4. A row that was not saved has its file deleted again when `fileDeletePermission` allows it. When no answer came, the
 *    stored document is read first; when that fails too, the file is kept (a row whose file is gone is worse).
 *
 * An upload saves the document only: a RAMS goes out to be signed by "Send for signatures" on its page ([ToolboxIssuer.askToSign]).
 */
class HealthSafetyUploads(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val uploader: StorageUploader,
    private val links: FileLinks,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** The checks of a picked and copied file (`health_safety`), whose photo is redrawn before it goes up. */
    val picks: PickChecks = uploader.picks(HEALTH_SAFETY_UPLOAD_KIND)

    /** Before a picked file is copied, when the picker told its size: `uploadAllowed` without bytes. Null: go on. */
    suspend fun checkBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        uploader.checkPickBeforeCopy(HEALTH_SAFETY_UPLOAD_KIND, fileName, declaredType, sizeBytes)

    /** Whether [contentType] (what [picks] answered) is the PDF a toolbox talk needs. Null without an answer. */
    suspend fun isPdf(contentType: String): Boolean? = engine.uploadPdfContentType()?.let { it == contentType }

    /**
     * Saves [document] with its [file] on job [jobId]. Cancelling stops it, its file deleted again, until the row is
     * handed over; from there it runs to its end and answers what became of it, cancelled or not.
     */
    suspend fun save(session: Session, jobId: String, isSmallWorks: Boolean, document: HsNewDocument, file: UploadSource?): HsUploadOutcome {
        when (val g = gate.gate(HEALTH_SAFETY_UPLOAD_ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return HsUploadOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return HsUploadOutcome.RulesUnavailable
        }
        val ids = engine.healthSafetyDocumentIds(jobId, isSmallWorks)?.ifEmpty { null } ?: return HsUploadOutcome.RulesUnavailable
        if (session.organizationId.isBlank() || ids.any { it.isBlank() || '/' in it }) return HsUploadOutcome.Failed(null)
        val ms = if (file == null) nowMs() else uploader.momentFor(nowMs())
        val input = input(session, document, ms) ?: return HsUploadOutcome.RulesUnavailable
        if (document is HsNewDocument.Talk) talkFileRefusal(file)?.let { return it }
        val paths = ids.map { siteDocumentPath(session.organizationId, "settings", it) }
        if (file == null) return withContext(NonCancellable) { saveRow(session, paths, document, input, null, ms) }

        // The path is noted before its bytes are sent: an upload that lands as Cancel is pressed, or whose answer is lost,
        // is in Storage all the same, so it is deleted again.
        var started: String? = null
        val caller = currentCoroutineContext()
        val uploaded = try {
            uploader.uploadUnlessStalled(HEALTH_SAFETY_UPLOAD_KIND, file, onStarting = { started = it }) {
                engine.healthSafetyJobFilePath(session.organizationId, jobId, document.folder, session.uid, file.fileName, ms)
            }
        } catch (e: CancellationException) {
            started?.let { withContext(NonCancellable) { discard(session, it, ms) } }
            throw e
        }
        return when (uploaded) {
            null -> {
                discardStalled(started) { discard(session, it, ms) }
                HsUploadOutcome.UploadFailed
            }
            is UploadOutcome.Refused -> HsUploadOutcome.Refused(uploaded.message)
            UploadOutcome.RulesUnavailable -> HsUploadOutcome.RulesUnavailable
            is UploadOutcome.Failed -> {
                started?.let { withContext(NonCancellable) { discard(session, it, ms) } }
                HsUploadOutcome.UploadFailed
            }
            is UploadOutcome.Uploaded -> withContext(NonCancellable) {
                val url = link(uploaded.path)
                if (url == null || !caller.isActive) {
                    discard(session, uploaded.path, ms)
                    caller.ensureActive()
                    HsUploadOutcome.LinkFailed
                } else {
                    val withFile = JsonObject(input + mapOf("fileURL" to JsonPrimitive(url), "fileName" to JsonPrimitive(file.fileName)))
                    saveRow(session, paths, document, withFile, Sent(uploaded.path, url), ms)
                }
            }
        }
    }

    /** iOS `HSUploadTalkSheet`: Save needs the PDF, "the file people will sign against". */
    private suspend fun talkFileRefusal(file: UploadSource?): HsUploadOutcome? {
        if (file == null) return HsUploadOutcome.PdfNeeded
        return when (val checked = picks.asUploaded(file)) {
            is UploadCheckResult.Allowed -> when (isPdf(checked.contentType)) {
                true -> null
                false -> HsUploadOutcome.PdfNeeded
                null -> HsUploadOutcome.RulesUnavailable
            }
            is UploadCheckResult.Refused -> HsUploadOutcome.Refused(checked.message)
            UploadCheckResult.RulesUnavailable -> HsUploadOutcome.RulesUnavailable
        }
    }

    /** What the rulebook's builder is given of [document]: all but `stored` and the file. Null: no answer. */
    private suspend fun input(session: Session, document: HsNewDocument, ms: Long): JsonObject? {
        val fields = linkedMapOf<String, JsonElement>("id" to JsonPrimitive(document.id), "title" to JsonPrimitive(document.title), "nowMs" to JsonPrimitive(ms))
        when (document) {
            is HsNewDocument.Rams -> {
                fields["trade"] = JsonPrimitive(document.trade)
                fields["reviewDateMs"] = JsonPrimitive(engine.organizationDayStartMs(document.reviewDayKey, session.timeZone) ?: return null)
            }
            is HsNewDocument.Other -> {
                document.trade?.let { fields["trade"] = JsonPrimitive(it) }
                fields["siteWide"] = JsonPrimitive(document.category == SITE_WIDE)
                fields["issuableToClient"] = JsonPrimitive(document.issuableToClient)
            }
            is HsNewDocument.Talk -> {
                fields["category"] = JsonPrimitive(document.category)
                fields["general"] = JsonPrimitive(document.trade == null)
                fields["trades"] = JsonArray(listOfNotNull(document.trade?.let(::JsonPrimitive)))
                fields["purpose"] = JsonPrimitive(document.purpose)
                fields["ownerOrganizationId"] = JsonPrimitive(session.organizationId)
            }
        }
        return JsonObject(fields)
    }

    /** The row [document] is stored with beside the [stored] ones; its value is null when it is one of them already. */
    private suspend fun build(document: HsNewDocument, input: JsonObject, stored: List<JsonObject>): Maybe<NewHealthSafetyRow>? {
        val whole = JsonObject(input + ("stored" to JsonArray(stored.map { row -> JsonObject(row.filterKeys { it in STORED_FIELDS }) })))
        return when (document) {
            is HsNewDocument.Rams -> engine.newRamsDocument(whole)
            is HsNewDocument.Other -> engine.newOtherHealthSafetyDocument(whole)
            is HsNewDocument.Talk -> engine.newCompanyToolboxTalk(whole)
        }
    }

    private val HsNewDocument.field: String get() = when (this) {
        is HsNewDocument.Rams -> "ramsDocuments"
        is HsNewDocument.Other -> "otherDocuments"
        is HsNewDocument.Talk -> "talks"
    }

    private val HsNewDocument.folder: HealthSafetyFolder get() = when (this) {
        is HsNewDocument.Rams -> HealthSafetyFolder.RAMS
        is HsNewDocument.Other -> HealthSafetyFolder.OTHER
        is HsNewDocument.Talk -> HealthSafetyFolder.TALKS
    }

    /** The file this save sent: where it is, and its link. */
    private class Sent(val path: String, val url: String)

    /** The transaction, then what became of the [sent] file when the row was not saved. */
    private suspend fun saveRow(session: Session, paths: List<String>, document: HsNewDocument, input: JsonObject, sent: Sent?, ms: Long): HsUploadOutcome {
        val path = paths.first()
        val uploaded = sent?.path
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            // Every read comes before the write (Firestore's rule for a transaction).
            val copies = paths.map { read(it) }
            val rows = storedHsRows(mergedHealthSafetyDocuments(engine, copies.filterNotNull()) ?: noAnswer(), document.field)
            val new = (build(document, input, rows) ?: noAnswer()).value
            // Firestore may run this again after its answer was lost: true only when the stored row is this save's own.
            if (new == null) return@transaction sent == null || rows.getOrNull(hsRowIndex(engine, rows, document.id))?.text("fileURL") == sent.url
            val row = JsonObject(new.row + new.timestampFields.associateWith { storedInstant(new.row.siteLong(it) ?: noAnswer()) })
            val stored = copies.first()
            val ready = hsDocumentWrite(engine, stored, HsRowChange(document.field, listOf(row)))
            if (ready.write.isEmpty) noAnswer()
            if (stored != null) update(path, ready.write, withMetadata = true, tokens = ready.tokens)
            else setMerge(path, ready.write.set, withMetadata = true, tokens = ready.tokens)
            true
        }
        return when (result) {
            is TransactionResult.Committed -> if (result.value) HsUploadOutcome.Saved else {
                uploaded?.let { discard(session, it, ms) }
                HsUploadOutcome.AlreadySaved
            }
            TransactionResult.RulesUnavailable -> notSaved(session, uploaded, ms, HsUploadOutcome.RulesUnavailable)
            TransactionResult.NotAllowed -> notSaved(session, uploaded, ms, HsUploadOutcome.Failed(null))
            is TransactionResult.Failed ->
                if (result.code in REFUSED) notSaved(
                    session, uploaded, ms,
                    healthSafetyPageFull(engine, result.code, result.serverWords)?.let(HsUploadOutcome::Refused) ?: HsUploadOutcome.Failed(result.message),
                )
                else when (storedRow(path, document, sent?.url)) {
                    StoredRow.There -> HsUploadOutcome.Saved
                    // An earlier press saved it with its own file: this one's is the extra.
                    StoredRow.OtherFile -> notSaved(session, uploaded, ms, HsUploadOutcome.AlreadySaved)
                    StoredRow.NotThere -> notSaved(session, uploaded, ms, HsUploadOutcome.Failed(result.message))
                    StoredRow.Unknown -> HsUploadOutcome.Unconfirmed
                }
        }
    }

    private enum class StoredRow { There, OtherFile, NotThere, Unknown }

    /** Whether the server's copy holds this form's row, with [fileUrl] when this save sent a file, after an answer that never came. */
    private suspend fun storedRow(path: String, document: HsNewDocument, fileUrl: String?): StoredRow = when (val read = reader.serverOnly(path)) {
        is DocumentRead.Found -> {
            val rows = storedHsRows(FirestoreJson.document(read.data), document.field)
            val keys = engine.normalizeDocumentIds(rows.map { it.text("id").orEmpty() } + document.id)
            val at = keys?.dropLast(1)?.indexOf(keys.last())
            when {
                at == null -> StoredRow.Unknown
                at < 0 -> StoredRow.NotThere
                fileUrl == null || rows[at].text("fileURL") == fileUrl -> StoredRow.There
                else -> StoredRow.OtherFile
            }
        }
        DocumentRead.Missing -> StoredRow.NotThere
        else -> StoredRow.Unknown
    }

    private suspend fun notSaved(session: Session, uploaded: String?, ms: Long, outcome: HsUploadOutcome): HsUploadOutcome {
        uploaded?.let { discard(session, it, ms) }
        return outcome
    }

    /** The file's link, asked for up to [LINK_TRIES] times, as iOS (`uploadHealthSafetyFile`), each with a time limit ([ofSentFile]). Null: none. */
    private suspend fun link(path: String): String? {
        repeat(LINK_TRIES) {
            try {
                links.ofSentFile(path)?.takeIf { url -> url.isNotBlank() }?.let { url -> return url }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Asked again below.
            }
        }
        return null
    }

    /** Deletes the file this person just uploaded, when `fileDeletePermission` allows it (best effort). */
    private suspend fun discard(session: Session, path: String, uploadedAtMs: Long) {
        val role = engine.taskViewerRole(session.userDocument) ?: return
        if (engine.fileDeletePermission(path, session.organizationId, session.uid, role, nowMs(), uploadedAtMs) == true) uploader.deleteEach(listOf(path))
    }

    private companion object {
        const val LINK_TRIES = 3

        /** [HsNewDocument.Other.category] of a document for the whole site. */
        const val SITE_WIDE = "site_wide"

        /** What the builders read of a stored row. */
        val STORED_FIELDS = setOf("id", "title", "version")

        /** Firestore's codes for a write the server looked at and refused: it is certainly not stored. */
        val REFUSED = setOf(
            "permission-denied", "unauthenticated", "invalid-argument", "not-found", "already-exists", "failed-precondition", "out-of-range", "unimplemented",
        )
    }
}
