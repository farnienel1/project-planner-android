package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.materialCatalogueImportPlan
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
 * `materialCatalogueImportPlan` answer (`added`, `updated`, the length of `remove`); [duplicatesSkipped] is
 * `parseMaterialCatalogueCsv`'s `duplicateRows`.
 */
data class CatalogueUploadCounts(val added: Int, val updated: Int, val removed: Int, val duplicatesSkipped: Int) {
    val touched: Int get() = added + updated + removed
}

/** Why an upload stopped part way ([CatalogueUploadOutcome.Stopped]). */
enum class CatalogueStopReason {
    /** The server refused a batch or it could not be sent ([CatalogueUploadOutcome.Stopped.message], when Firestore gave words). */
    Refused,

    /** The server did not confirm a batch in time: nothing after it was sent, so no delete went before its writes. */
    NotConfirmed,

    /** The writer refused the batch itself (its create guard or `syncWriteAllowed`). */
    NotAllowed,

    /** No rulebook answer mid-way ("Couldn't load the rules — try again"). */
    RulesUnavailable,
}

/** What an upload came to. The screen words each one; none of them is a guess. */
sealed interface CatalogueUploadOutcome {
    /** Every write and delete went ("Catalogue updated", or "No changes needed" when [counts] touched nothing). */
    data class Done(val counts: CatalogueUploadCounts) : CatalogueUploadOutcome

    /**
     * A batch was refused, could not be sent or was not confirmed: [written] of [total] writes and deletes are confirmed
     * by the server (the batches before it, each all or nothing), the rest were not made. [message] is Firestore's or
     * the rulebook's reason when there is one; the screen words [reason] otherwise.
     */
    data class Stopped(
        val written: Int,
        val total: Int,
        val message: String?,
        val reason: CatalogueStopReason = CatalogueStopReason.Refused,
    ) : CatalogueUploadOutcome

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
     * The rulebook's plan refused to write anything: [message] is its sentence. The catalogue could not be read whole
     * from the server (or Firestore answered from this phone's copy: `loaded: false`,
     * `MATERIAL_CATALOGUE_IMPORT_NOT_LOADED_MESSAGE`), or the file has no material (`MATERIAL_CATALOGUE_IMPORT_EMPTY_MESSAGE`).
     */
    data class NothingWritten(val message: String) : CatalogueUploadOutcome
}

/** The upload as the screens see it, so their controllers are tested with a fake. */
fun interface CatalogueUploading {
    suspend fun save(
        session: Session,
        rows: List<JsonObject>,
        unreadRows: Int,
        duplicatesSkipped: Int,
        mode: CatalogueUploadMode,
        onProgress: (CatalogueUploadProgress) -> Unit,
    ): CatalogueUploadOutcome
}

/**
 * Saving a catalogue CSV (parity A50; RULEBOOK §28 "Uploading a catalogue file", 1.127.0 P83; iOS
 * `MaterialCatalogStore.importCSV` → `FirebaseBackend.writeMaterialCatalogue`; web 1.127.0 P201–P213). "Upload updated
 * catalogue" and "Replace entire catalogue" do the same thing: the catalogue becomes the file.
 *
 * - **Who and when**: [MaterialCatalogueEditor.mayManage] (`canManageMaterialCatalogue(taskViewerRole(...))`) and
 *   [MaterialCatalogueEditor.blocked] (`offlineAvailability('catalogue.save')`: the rulebook lists no catalogue id, so
 *   it answers `onlineOnly`, its answer for an id it does not list).
 * - **The safety read**: the whole catalogue is read **from the server** now ([CatalogueServerReads], never the list on
 *   screen, which may be this phone's cached or partial copy). Only a full server answer is passed as `loaded: true`;
 *   otherwise the rulebook's plan refuses with `MATERIAL_CATALOGUE_IMPORT_NOT_LOADED_MESSAGE` and nothing is written.
 * - **The plan**: `materialCatalogueImportPlan({ rows, stored, loaded, newIds, createdByUserId, createdByName,
 *   unreadRows })` decides which row keeps which item (Catalogue ID, else name and product code), every write and
 *   delete, and the counts. Kotlin matches nothing. [unreadRows] is the number of rows the parser refused: with any,
 *   the rulebook removes nothing.
 * - **The writes**: a new item is its `set` written whole with the server `createdAt` (as the editor); a stored one a
 *   partial update of its `{ set, remove }`; both with `writeMetadataFields(uid, 'android')` and the server
 *   `updatedAt`. Writes first, then deletes (iOS and web order), through [FirestoreWriter.batchInChunks] (at most 500
 *   operations a batch; iOS 100), each batch waited for as iOS awaits `batch.commit()`.
 *
 * @param newId the id of a new item (lowercase UUID, as the editor). One is made per row; the rulebook uses those it needs.
 */
class MaterialCatalogueUpload(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val editor: MaterialCatalogueEditor,
    private val reads: CatalogueServerReads,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : CatalogueUploading {
    /**
     * Saves [rows] (`parseMaterialCatalogueCsv`'s rows, as it gave them) as the catalogue. [unreadRows] is the number of
     * refused rows (its `errors`); [duplicatesSkipped] its `duplicateRows` count, reported back unchanged.
     */
    override suspend fun save(
        session: Session,
        rows: List<JsonObject>,
        unreadRows: Int,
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

        // The safety read: the server's whole catalogue, never this phone's copy. Anything else is `loaded: false`, and
        // the rulebook's plan then refuses with its own sentence.
        val stored = (reads.readAll(session.organizationId) as? CatalogueRead.Found)
            ?.documents?.map { (id, data) -> id to FirestoreJson.document(data) }

        val plan = engine.materialCatalogueImportPlan(
            rows = rows,
            stored = stored.orEmpty(),
            loaded = stored != null,
            newIds = List(rows.size) { newId() },
            createdByUserId = session.uid,
            createdByName = creator,
            unreadRows = unreadRows,
        ) ?: return CatalogueUploadOutcome.RulesUnavailable
        plan.error?.let { return CatalogueUploadOutcome.NothingWritten(it) }
        val counts = CatalogueUploadCounts(
            added = plan.added,
            updated = plan.updated,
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
        // Each batch must be confirmed by the server before the next is sent (iOS awaits each `batch.commit()`): a batch
        // still waiting would otherwise let the deletes go first, and a later refusal of the writes would leave items
        // removed without their replacements.
        val result = writer.batchInChunks(ops, session.uid, SyncWriteTrigger.USER_ACTION, wait = null, stopOnPendingSync = true) { written ->
            onProgress(CatalogueUploadProgress(CatalogueUploadPhase.Saving, written, ops.size))
        }
        fun stopped(message: String?, reason: CatalogueStopReason) =
            CatalogueUploadOutcome.Stopped(result.written, result.total, message, reason)
        return when (val stop = result.stoppedWith) {
            null -> CatalogueUploadOutcome.Done(counts)
            WriteResult.PendingSync -> stopped(null, CatalogueStopReason.NotConfirmed)
            WriteResult.RulesUnavailable -> stopped(null, CatalogueStopReason.RulesUnavailable)
            is WriteResult.Refused -> stopped(stop.message, CatalogueStopReason.Refused)
            is WriteResult.Failed -> stopped(stop.message, CatalogueStopReason.Refused)
            WriteResult.NotAllowed, WriteResult.Saved, WriteResult.NothingToWrite -> stopped(null, CatalogueStopReason.NotAllowed)
        }
    }

    private companion object {
        const val CREATED_AT = "createdAt"
        const val PERMISSION_MESSAGE = "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION"
    }
}

/**
 * One catalogue upload at a time, for the whole app: it runs on the app's scope, so turning the phone or leaving the page
 * never stops it half way (iOS runs `importCSV` on the app's `MaterialCatalogStore`, and its page cannot be closed while
 * it runs). The page shows [run]; a second start while one runs is refused (a double tap).
 */
class CatalogueUploadRunner(private val upload: CatalogueUploading, private val scope: CoroutineScope) {
    /** The upload under way or just finished, for [organizationId], started by the account [uid]. */
    sealed interface Run {
        val organizationId: String
        val uid: String
        val mode: CatalogueUploadMode

        /** Shown and told only to who started it, in the company it was for: another account can sign in on this phone meanwhile. */
        fun isOf(session: Session?): Boolean = session != null && session.organizationId == organizationId && session.uid == uid

        data class Running(
            override val organizationId: String,
            override val uid: String,
            override val mode: CatalogueUploadMode,
            val progress: CatalogueUploadProgress,
        ) : Run

        data class Finished(
            override val organizationId: String,
            override val uid: String,
            override val mode: CatalogueUploadMode,
            val outcome: CatalogueUploadOutcome,
        ) : Run
    }

    private val _run = MutableStateFlow<Run?>(null)
    val run: StateFlow<Run?> = _run.asStateFlow()

    private val lock = Any()

    /** Starts an upload; false (nothing started) when one is already running. */
    fun start(session: Session, rows: List<JsonObject>, unreadRows: Int, duplicatesSkipped: Int, mode: CatalogueUploadMode): Boolean {
        val org = session.organizationId
        synchronized(lock) {
            if (_run.value is Run.Running) return false
            _run.value = Run.Running(org, session.uid, mode, CatalogueUploadProgress(CatalogueUploadPhase.Preparing, 0, 1))
        }
        scope.launch {
            var last = CatalogueUploadProgress(CatalogueUploadPhase.Preparing, 0, 1)
            val outcome = try {
                upload.save(session, rows, unreadRows, duplicatesSkipped, mode) { progress ->
                    last = progress
                    _run.value = Run.Running(org, session.uid, mode, progress)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CatalogueUploadOutcome.Stopped(
                    if (last.phase == CatalogueUploadPhase.Preparing) 0 else last.completed,
                    if (last.phase == CatalogueUploadPhase.Preparing) 0 else last.total,
                    // No words of its own: the screen says "Please try again." (a string resource).
                    e.localizedMessage?.ifBlank { null },
                )
            }
            _run.value = Run.Finished(org, session.uid, mode, outcome)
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
