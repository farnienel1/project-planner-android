package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.materialCatalogueWrites
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/** The whole catalogue as read for an upload. */
sealed interface CatalogueRead {
    /** Every stored document of `materialCatalogue`, from the server: `(document id, data)`. */
    data class Found(val documents: List<Pair<String, Map<String, Any?>>>) : CatalogueRead

    /** Firestore answered from this phone's copy, not the server: never used to decide what is deleted. */
    data object FromCache : CatalogueRead

    /** The server could not be read (offline, a time-out, a refusal). */
    data class Failed(val error: Throwable) : CatalogueRead
}

/** Reads `organizations/{orgId}/materialCatalogue` whole from the server only (iOS `getDocuments(source: .server)`). */
fun interface CatalogueServerReads {
    suspend fun readAll(organizationId: String): CatalogueRead
}

/** Which upload (iOS `MaterialCatalogueCSVImportMode`). */
enum class CatalogueUploadMode {
    /** Step 2, "Use this to upload your updated catalogue" (iOS `.updateExisting`). */
    Update,

    /** Step 3, "Replace entire catalogue?" first (iOS `.replaceAll`). */
    Replace,
}

/** The progress overlay's line (iOS `MaterialCatalogueImportProgress.phase`). */
enum class CatalogueUploadPhase {
    /** iOS "Preparing catalogue…". */
    Preparing,

    /** iOS "Saving materials…". */
    Saving,

    /** iOS "Uploading materials…" (Replace, before the first batch). */
    Uploading,
}

/** [completed] of [total] writes and deletes done (iOS `MaterialCatalogueImportProgress`). */
data class CatalogueUploadProgress(val phase: CatalogueUploadPhase, val completed: Int, val total: Int)

/**
 * The result's counts (iOS `MaterialCatalogueCSVImportResult`): [added], [updated] and [removed] are the rulebook's
 * `materialCatalogueWrites` answer (new documents, partial updates, deletes); [duplicatesSkipped] is
 * `parseMaterialCatalogueCsv`'s `duplicateRows`.
 */
data class CatalogueUploadCounts(val added: Int, val updated: Int, val removed: Int, val duplicatesSkipped: Int) {
    val touched: Int get() = added + updated + removed
}

/** What an upload came to. The screen words each one; none of them is a guess. */
sealed interface CatalogueUploadOutcome {
    /** Every write and delete went ("Catalogue updated", or "No changes needed" when [counts] touched nothing). */
    data class Done(val counts: CatalogueUploadCounts) : CatalogueUploadOutcome

    /**
     * A batch was refused or could not be sent: [written] of [total] writes and deletes are in Firestore (the batches
     * before it, each all or nothing), the rest were not made. [message] is Firestore's or the rulebook's reason; null
     * when the rulebook gave no answer mid-way ("Couldn't load the rules — try again").
     */
    data class Stopped(val written: Int, val total: Int, val message: String?) : CatalogueUploadOutcome

    /** Offline: the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was read or written. */
    data class OnlineOnly(val message: String) : CatalogueUploadOutcome

    /**
     * `canManageMaterialCatalogue` says no. Nothing was read or written. [message] is the rulebook's
     * `OFFLINE_SYNC_RESULT_DETAIL_PERMISSION` ("you no longer have permission"), as the editor says it.
     */
    data class NotAllowed(val message: String) : CatalogueUploadOutcome

    /** No rulebook answer before anything was written. */
    data object RulesUnavailable : CatalogueUploadOutcome

    /**
     * The catalogue could not be read whole from the server (or Firestore answered from this phone's copy). Nothing was
     * written: a list built on a partial or cached catalogue could delete items that are still wanted (known issue #68
     * (12)). [message] is Firestore's words, else "Please try again.".
     */
    data class ServerReadFailed(val message: String) : CatalogueUploadOutcome
}

/** The upload as the screens see it, so their controllers are tested with a fake. */
fun interface CatalogueUploading {
    suspend fun save(
        session: Session,
        rows: List<JsonObject>,
        duplicatesSkipped: Int,
        mode: CatalogueUploadMode,
        onProgress: (CatalogueUploadProgress) -> Unit,
    ): CatalogueUploadOutcome
}

/**
 * Saving a catalogue CSV (parity A50; iOS `MaterialCatalogStore.importCSV` → `FirebaseBackend.writeMaterialCatalogue`;
 * web `materialCatalogStore.replaceAllItems`). Both uploads make the catalogue the sheet: rows naming a stored item
 * update it, new rows are added, stored items missing from the sheet are deleted (iOS and web do this for both).
 *
 * - **Who and when**: [MaterialCatalogueEditor.mayManage] (`canManageMaterialCatalogue(taskViewerRole(...))`) and
 *   [MaterialCatalogueEditor.blocked] (`offlineAvailability('catalogue.save')`: online only).
 * - **The safety read**: the whole catalogue is read **from the server** now ([CatalogueServerReads], never the list on
 *   screen, which may be this phone's cached or partial copy: known issue #68 (12)). If it cannot be read, or Firestore
 *   answers from the cache, nothing is written. Only that read is passed to the rulebook, with `loaded: true`.
 * - **Which items**: each row's Catalogue ID is matched to a stored document with the rulebook's `normalizeDocumentId`
 *   (the key `materialCatalogueWrites` matches by). A row without one, or naming no stored item, becomes a new item on a
 *   new id (web: `newUuid()`). Matching by name + product code (iOS `makeImportPlan`, web `duplicateKey`) is Swift and
 *   web code outside the rulebook, so Android does not do it (known issue #69, proposal P83).
 * - **The writes**: `materialCatalogueWrites({ stored, next, loaded: true })` decides every write, delete and count. A
 *   new item is its `set` written whole with the server `createdAt` (as the editor, known issue #68 (2)); a stored one
 *   a partial update of its `{ set, remove }`; both with `writeMetadataFields(uid, 'android')` and the server
 *   `updatedAt`. Writes first, then deletes (iOS and web order), through [FirestoreWriter.batchInChunks] (at most 500
 *   operations a batch; iOS 100, web 400), each batch waited for as iOS awaits `batch.commit()`.
 * - Replace writes the same as Update (web: both modes match by Catalogue ID first). iOS's Replace ignores the
 *   Catalogue ID and counts every row as added (known issue #69).
 *
 * @param newId the id of a new item (lowercase UUID, as the editor).
 */
class MaterialCatalogueUpload(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val editor: MaterialCatalogueEditor,
    private val reads: CatalogueServerReads,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : CatalogueUploading {
    /**
     * Saves [rows] (`parseMaterialCatalogueCsv`'s rows) as the catalogue. [duplicatesSkipped] is the parse's
     * `duplicateRows` count, reported back unchanged.
     */
    override suspend fun save(
        session: Session,
        rows: List<JsonObject>,
        duplicatesSkipped: Int,
        mode: CatalogueUploadMode,
        onProgress: (CatalogueUploadProgress) -> Unit,
    ): CatalogueUploadOutcome {
        onProgress(CatalogueUploadProgress(CatalogueUploadPhase.Preparing, 0, 1))
        when (editor.mayManage(session)) {
            null -> return CatalogueUploadOutcome.RulesUnavailable
            false -> return CatalogueUploadOutcome.NotAllowed(
                engine.textConstant(PERMISSION_MESSAGE) ?: return CatalogueUploadOutcome.RulesUnavailable,
            )
            true -> Unit
        }
        when (val blocked = editor.blocked()) {
            null -> Unit
            is CatalogueSave.OnlineOnly -> return CatalogueUploadOutcome.OnlineOnly(blocked.message)
            else -> return CatalogueUploadOutcome.RulesUnavailable
        }
        val creator = editor.creatorName(session) ?: return CatalogueUploadOutcome.RulesUnavailable

        // The safety read: the server's whole catalogue, never this phone's copy.
        val documents = when (val read = reads.readAll(session.organizationId)) {
            is CatalogueRead.Found -> read.documents
            CatalogueRead.FromCache -> return CatalogueUploadOutcome.ServerReadFailed(RETRY_MESSAGE)
            is CatalogueRead.Failed ->
                return CatalogueUploadOutcome.ServerReadFailed(read.error.localizedMessage?.ifBlank { null } ?: RETRY_MESSAGE)
        }
        val stored = documents.map { (id, data) -> id to FirestoreJson.document(data) }

        // A row's Catalogue ID names a stored item when the rulebook's `normalizeDocumentId` says so; that item keeps its
        // stored id. Otherwise the row is a new item on a new id. A row WITHOUT a Catalogue ID is never matched to a
        // stored item by name and product code here (iOS `makeImportPlan` and web do): that matching is a business rule,
        // asked of web as P83 (owner question Q27). Until then a sheet without IDs makes new items and removes the
        // stored ones (known issue #69 (1)).
        val storedKeys = engine.normalizeDocumentIds(stored.map { it.first }) ?: return CatalogueUploadOutcome.RulesUnavailable
        val storedByKey = LinkedHashMap<String, String>()
        // Last one wins, as the rulebook's own `storedByKey` (a `Map.set` per stored item).
        storedKeys.zip(stored.map { it.first }).forEach { (key, id) -> storedByKey[key] = id }
        val rowIds = rows.map { it.text("id")?.trim().orEmpty() }
        val named = rowIds.filter(String::isNotEmpty)
        val namedKeys = engine.normalizeDocumentIds(named) ?: return CatalogueUploadOutcome.RulesUnavailable
        val keyOf = named.zip(namedKeys).toMap()
        val next = rows.mapIndexed { index, row ->
            val id = keyOf[rowIds[index]]?.let(storedByKey::get) ?: newId()
            JsonObject(
                row.filterKeys { it != ROW_NUMBER } + mapOf(
                    "id" to JsonPrimitive(id),
                    "createdByUserId" to JsonPrimitive(session.uid),
                    "createdByName" to JsonPrimitive(creator),
                ),
            )
        }

        val plan = engine.materialCatalogueWrites(stored, next, loaded = true) ?: return CatalogueUploadOutcome.RulesUnavailable
        val counts = CatalogueUploadCounts(
            added = plan.write.count { it.create },
            updated = plan.write.count { !it.create },
            removed = plan.remove.size,
            duplicatesSkipped = duplicatesSkipped,
        )
        val ops = plan.write.map { row ->
            val path = MaterialCatalogueEditor.path(session, row.id)
            if (row.create) {
                BatchWrite.SetDocument(path, row.set, withMetadata = true, serverTimeFields = listOf(CREATED_AT))
            } else {
                BatchWrite.UpdateDocument(path, RulebookWrite(row.set, row.remove), withMetadata = true)
            }
        } + plan.remove.map { BatchWrite.DeleteDocument(MaterialCatalogueEditor.path(session, it)) }
        if (ops.isEmpty()) return CatalogueUploadOutcome.Done(counts)

        val first = if (mode == CatalogueUploadMode.Replace) CatalogueUploadPhase.Uploading else CatalogueUploadPhase.Saving
        onProgress(CatalogueUploadProgress(first, 0, ops.size))
        val result = writer.batchInChunks(ops, session.uid, SyncWriteTrigger.USER_ACTION, wait = null) { written ->
            onProgress(CatalogueUploadProgress(CatalogueUploadPhase.Saving, written, ops.size))
        }
        return when (val stopped = result.stoppedWith) {
            null -> CatalogueUploadOutcome.Done(counts)
            WriteResult.RulesUnavailable -> CatalogueUploadOutcome.Stopped(result.written, result.total, null)
            is WriteResult.Refused -> CatalogueUploadOutcome.Stopped(result.written, result.total, stopped.message)
            is WriteResult.Failed -> CatalogueUploadOutcome.Stopped(result.written, result.total, stopped.message)
            else -> CatalogueUploadOutcome.Stopped(result.written, result.total, RETRY_MESSAGE)
        }
    }

    private companion object {
        const val CREATED_AT = "createdAt"
        const val ROW_NUMBER = "rowNumber"
        const val PERMISSION_MESSAGE = "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION"
        /** The writer's own fallback words when Firestore gives none ([FirestoreWriter]). */
        const val RETRY_MESSAGE = "Please try again."
    }
}

/**
 * One catalogue upload at a time, for the whole app: it runs on the app's scope, so turning the phone or leaving the page
 * never stops it half way (iOS runs `importCSV` on the app's `MaterialCatalogStore`, and its page cannot be closed while
 * it runs). The page shows [run]; a second start while one runs is refused (a double tap).
 */
class CatalogueUploadRunner(private val upload: CatalogueUploading, private val scope: CoroutineScope) {
    /** The upload under way or just finished, for [organizationId]. */
    sealed interface Run {
        val organizationId: String
        val mode: CatalogueUploadMode

        data class Running(
            override val organizationId: String,
            override val mode: CatalogueUploadMode,
            val progress: CatalogueUploadProgress,
        ) : Run

        data class Finished(
            override val organizationId: String,
            override val mode: CatalogueUploadMode,
            val outcome: CatalogueUploadOutcome,
        ) : Run
    }

    private val _run = MutableStateFlow<Run?>(null)
    val run: StateFlow<Run?> = _run.asStateFlow()

    private val lock = Any()

    /** Starts an upload; false (nothing started) when one is already running. */
    fun start(session: Session, rows: List<JsonObject>, duplicatesSkipped: Int, mode: CatalogueUploadMode): Boolean {
        val org = session.organizationId
        synchronized(lock) {
            if (_run.value is Run.Running) return false
            _run.value = Run.Running(org, mode, CatalogueUploadProgress(CatalogueUploadPhase.Preparing, 0, 1))
        }
        scope.launch {
            var last = CatalogueUploadProgress(CatalogueUploadPhase.Preparing, 0, 1)
            val outcome = try {
                upload.save(session, rows, duplicatesSkipped, mode) { progress ->
                    last = progress
                    _run.value = Run.Running(org, mode, progress)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CatalogueUploadOutcome.Stopped(
                    if (last.phase == CatalogueUploadPhase.Preparing) 0 else last.completed,
                    if (last.phase == CatalogueUploadPhase.Preparing) 0 else last.total,
                    e.localizedMessage?.ifBlank { null } ?: "Please try again.",
                )
            }
            _run.value = Run.Finished(org, mode, outcome)
        }
        return true
    }

    /** Done / OK on the result: forgets a finished upload. A running one is never forgotten. */
    fun dismiss() {
        synchronized(lock) {
            if (_run.value is Run.Finished) _run.value = null
        }
    }
}
