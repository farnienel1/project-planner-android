package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.payeClaimEvidencePath
import us.projectplanner.android.rulebook.payeClaimEvidenceToDelete
import us.projectplanner.android.rulebook.payeClaimEvidenceWriteFields
import us.projectplanner.android.rulebook.personalSiteAuditEvidence

/**
 * The files behind price work and expense evidence, a PAYE claim's ([PayeClaimEditor]) and a timesheet entry's
 * ([OwnTimesheetEntriesSaver]): checked and uploaded into the signed-in person's own claim folder
 * (`payeClaimEvidencePath`), deleted best effort. iOS `uploadPayeClaimEvidence` and `discardPayeClaimEvidence`.
 */
internal class ClaimEvidenceFiles(
    private val engine: RulebookEngine,
    private val uploader: StorageUploader,
    private val nowMs: () -> Long,
    /** Who is signed in now, asked before each delete (known issue #128). Null: not checked (JVM tests). */
    private val signedInUid: (() -> String?)?,
) {
    sealed interface Step {
        data class Done(val entry: JsonObject) : Step

        /** [stalled]: the upload stood still, so there is no signal and the clean-up is not to be waited for. */
        data class Stop(val outcome: ClaimOutcome, val stalled: Boolean = false) : Step
    }

    /** The pick-time check of one evidence file, before its photo is redrawn (`uploadAllowed`, `photoPrepareRefusal`). */
    suspend fun checkPick(source: UploadSource): UploadCheckResult = uploader.checkPick(PAYE_CLAIM_EVIDENCE_KIND, source)

    /** The check of one evidence file as it will be uploaded (`uploadAllowed` for `paye_claim_evidence`, `photoPrepareRefusal`). */
    suspend fun check(source: UploadSource): UploadCheckResult = uploader.check(PAYE_CLAIM_EVIDENCE_KIND, source)

    /**
     * Before a picked file is copied, when the picker told its size: `uploadAllowed` without bytes, so a PDF over the
     * 10 MB cap, or a photo too big to redraw (`photoPrepareRefusal`), is refused before it is copied. Null: go on and copy it.
     */
    suspend fun checkBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        uploader.checkPickBeforeCopy(PAYE_CLAIM_EVIDENCE_KIND, fileName, declaredType, sizeBytes)

    /**
     * Uploads one piece; its path is added to [stored] just before the upload starts (for the clean-up of a failed or
     * cancelled save, which then also tries a path whose upload never landed: that delete fails and is ignored).
     */
    suspend fun upload(session: Session, piece: PendingClaimEvidence, stored: MutableList<String>): Step {
        val unavailable = Step.Stop(ClaimOutcome.RulesUnavailable)
        val outcome = uploader.uploadUnlessStalled(PAYE_CLAIM_EVIDENCE_KIND, piece.source, onStarting = { stored += it }) { extension ->
            engine.payeClaimEvidencePath(session.organizationId, session.uid, uploader.momentFor(nowMs()), extension)?.value
        }
        val (path, type) = when (outcome) {
            is UploadOutcome.Uploaded -> outcome.path to outcome.contentType
            null -> return Step.Stop(ClaimOutcome.Failed(engine.uploadStalledWords(piece.label)), stalled = true)
            is UploadOutcome.Refused -> return Step.Stop(ClaimOutcome.Refused(outcome.message))
            UploadOutcome.RulesUnavailable -> return unavailable
            is UploadOutcome.Failed -> return Step.Stop(ClaimOutcome.Failed(engine.failureSentence(NotSaved.CLAIM, outcome.message)))
        }
        val entry = if (piece.audit != null) {
            engine.personalSiteAuditEvidence(piece.audit, path)?.value
        } else {
            engine.payeClaimEvidenceWriteFields(
                JsonObject(
                    mapOf(
                        "path" to JsonPrimitive(path), "name" to JsonPrimitive(piece.label),
                        "kind" to JsonPrimitive(piece.kind), "contentType" to JsonPrimitive(type),
                    ),
                ),
            )
        }
        return Step.Done(entry ?: return unavailable)
    }

    /** Best effort, as iOS `discardPayeClaimEvidence`: only the paths `payeClaimEvidenceToDelete` gives. */
    suspend fun discard(session: Session, evidence: List<JsonObject>) {
        if (evidence.isEmpty()) return
        delete(session, engine.payeClaimEvidenceToDelete(evidence, session.organizationId, session.uid, nowMs()) ?: return)
    }

    /** [discard] of the objects an unsaved change uploaded. */
    suspend fun discardUploads(session: Session, uploads: List<String>) =
        discard(session, uploads.map { JsonObject(mapOf("path" to JsonPrimitive(it))) })

    /**
     * Deletes [paths] the rulebook already chose, best effort. Asked again just before each delete: a late clean-up may have
     * read the claim for seconds, and someone else may sign in between two files (known issue #128).
     */
    suspend fun delete(session: Session, paths: List<String>) {
        uploader.deleteEach(paths) { stillSignedIn(session) }
    }

    /** The person who saved is still the one signed in (or the check is off). */
    fun stillSignedIn(session: Session): Boolean = signedInUid?.let { it() == session.uid } ?: true
}
