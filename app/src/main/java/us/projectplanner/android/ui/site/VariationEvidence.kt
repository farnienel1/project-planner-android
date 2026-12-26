package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import us.projectplanner.android.data.AttachmentOutcome
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.AttachmentUploads
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredFileRemover
import us.projectplanner.android.data.StoredUpload
import us.projectplanner.android.data.VariationEvidenceFile
import us.projectplanner.android.data.VariationEvidenceSaving
import us.projectplanner.android.data.VariationSave
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.files.PickedFile

// The evidence of the variation form (parity A52, RULEBOOK §22 "Evidence", §24): iOS `VariationEditorSheet`'s
// `uploadQueuedEvidence` and `removeEvidence`. A picked file waits on the form until the variation is saved, then goes up
// and is put on the stored variation by the rulebook's builder. Only a file proved not to be on it is deleted again.

/** One row of the Evidence card. */
@Serializable
data class VariationEvidenceRow(
    val id: String,
    val name: String,
    /** Picked on this form and not on the variation yet: "photo.jpg — queued". */
    val queued: Boolean = false,
    /** Where it is in Storage; empty until it has gone up. */
    val storagePath: String = "",
    val uploadedAtMs: Long? = null,
)

/** What the form adds and removes files with (fakes in its tests). */
class VariationEvidenceTools(
    val saving: VariationEvidenceSaving,
    val uploads: AttachmentUploads,
    val remover: StoredFileRemover,
    val intake: AttachmentIntake,
)

/** A picked file waiting for its variation. */
internal class QueuedEvidence(val id: String, val file: PickedFile) {
    /** Once it is up. Kept while it is not known to be on the variation, so another Save only puts it on. */
    @Volatile var stored: VariationEvidenceFile? = null
}

/** What the files waiting for a save came to. */
internal data class EvidenceSent(
    /** Now on the variation. */
    val linked: Set<String> = emptySet(),
    /** Left out by the limit, and deleted again. */
    val dropped: Set<String> = emptySet(),
    /** Null: every file is on it. */
    val error: VariationEditorError? = null,
    /** As [VariationSave.Saved.copyNote]. */
    val copyNote: String? = null,
)

/** Sends the files of one saved variation (iOS `uploadQueuedEvidence`; web `NewVariationSheet`'s background upload). */
internal class VariationEvidenceSender(
    private val tools: VariationEvidenceTools,
    private val session: Session,
    private val errorOf: (VariationSave) -> VariationEditorError?,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun send(variationId: String, jobId: String, files: List<QueuedEvidence>, limit: Int?): EvidenceSent {
        var why: VariationEditorError? = null
        var missed = 0
        for (file in files.filter { it.stored == null }) {
            when (val up = tools.uploads.upload(session, AttachmentPlace.Variation(jobId), file.file.source, stallMs = STALL_MS)) {
                is AttachmentOutcome.Stored -> file.stored = VariationEvidenceFile(
                    file.id, file.file.name, file.file.contentType, file.file.source.file.length(), up.file.path, up.file.url, nowMs(),
                )
                is AttachmentOutcome.Refused -> { missed++; why = why ?: VariationEditorError.Words(up.message) }
                AttachmentOutcome.RulesUnavailable -> { missed++; why = why ?: VariationEditorError.Rules }
                is AttachmentOutcome.Failed -> missed++
            }
        }
        val up = files.filter { it.stored != null }
        val link = if (up.isEmpty()) return EvidenceSent(error = without(missed, why)) else tools.saving.linkEvidence(session, variationId, up.mapNotNull { it.stored }, jobId)
        val (linked, rest) = up.partition { it.stored?.storagePath in link.linked }
        val off = rest.filter { it.stored?.storagePath in link.notLinked }
        tools.uploads.takeBack(session, off.mapNotNull { it.stored }.map { StoredUpload(it.storagePath, it.downloadUrl) })
        off.forEach { it.stored = null }
        missed += rest.size
        why = why ?: if (link.overLimit > 0 && limit != null) VariationEditorError.EvidenceOverLimit(limit, link.overLimit) else link.problem?.let(errorOf)
        return EvidenceSent(
            linked = linked.map { it.id }.toSet(),
            dropped = if (link.overLimit > 0) off.map { it.id }.toSet() else emptySet(),
            error = without(missed, why),
            copyNote = link.copyNote,
        )
    }

    private fun without(missed: Int, why: VariationEditorError?) = if (missed == 0) null else VariationEditorError.SavedWithoutFiles(missed, why)

    /** Takes a file off the stored variation, then deletes it where `fileDeletePermission` allows. */
    suspend fun remove(variationId: String, row: VariationEvidenceRow, jobId: String?): EvidenceRemoved {
        val result = tools.saving.removeEvidence(session, variationId, row.id, jobId)
        errorOf(result)?.let { return EvidenceRemoved.Not(it, result) }
        val deleted = row.storagePath.isBlank() || tools.remover.remove(session, row.storagePath, row.uploadedAtMs)
        return EvidenceRemoved.Off(result, fileKept = !deleted)
    }

    /** Deletes this phone's own copies. */
    fun forget(scope: CoroutineScope, files: List<QueuedEvidence>) {
        if (files.isNotEmpty()) scope.launch { withContext(NonCancellable) { files.forEach { tools.intake.drop(it.file.source) } } }
    }

    private companion object {
        /** iOS `variationUploadStallSeconds`: given up when nothing has gone up for a minute. */
        const val STALL_MS = 60_000L
    }
}

internal sealed interface EvidenceRemoved {
    val result: VariationSave

    data class Off(override val result: VariationSave, val fileKept: Boolean) : EvidenceRemoved
    data class Not(val error: VariationEditorError, override val result: VariationSave) : EvidenceRemoved
}
