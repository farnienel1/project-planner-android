package us.projectplanner.android.data

import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.detectUploadContentType
import us.projectplanner.android.rulebook.imageDimensionsFromHeader
import us.projectplanner.android.rulebook.photoPrepareRefusal
import us.projectplanner.android.rulebook.uploadAllowed
import us.projectplanner.android.rulebook.uploadDimensionHeadBytes
import us.projectplanner.android.rulebook.uploadFileExtension
import us.projectplanner.android.rulebook.uploadHeadBytes
import us.projectplanner.android.rulebook.uploadRefusalMessage
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Where uploaded bytes go: Firebase Storage in the app ([FirebaseObjectStore]), a fake in tests. Both calls throw on
 * failure; cancelling the calling coroutine cancels a running [put].
 */
interface ObjectStore {
    suspend fun put(path: String, file: File, contentType: String)

    suspend fun delete(path: String)
}

/**
 * One file to upload: the bytes on disk ([file]), the name the person sees or the picker gave ([fileName], whose
 * extension `uploadFileExtension` reads), the type the picker claimed ([declaredType], null for a camera photo) and
 * whether it is a photo ([photo]: also checked against `photoPrepareRefusal`).
 */
data class UploadSource(val file: File, val fileName: String, val declaredType: String?, val photo: Boolean)

/** What a pick-time check came to ([StorageUploader.check]). */
sealed interface UploadCheckResult {
    /** May be uploaded, as [contentType] (the type `uploadAllowed` read from the bytes). */
    data class Allowed(val contentType: String) : UploadCheckResult

    /** Refused with the rulebook's words (`uploadAllowed`'s message, else `uploadRefusalMessage`, or `photoPrepareRefusal`). */
    data class Refused(val message: String) : UploadCheckResult

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : UploadCheckResult
}

/** What one upload came to ([StorageUploader.upload]). */
sealed interface UploadOutcome {
    data class Uploaded(val path: String, val contentType: String) : UploadOutcome

    data class Refused(val message: String) : UploadOutcome

    data object RulesUnavailable : UploadOutcome

    /** Storage refused or failed it; [message] is the platform's. Nothing is stored. */
    data class Failed(val message: String?) : UploadOutcome
}

/**
 * The shared Storage upload helper (wave 5 claim evidence; wave 6 reuses it). Every decision is the rulebook's
 * (RULEBOOK §24 "What may be uploaded"):
 *
 * 1. a photo is checked with `photoPrepareRefusal` on its size and the dimensions `imageDimensionsFromHeader` reads
 *    from its first `UPLOAD_DIMENSION_HEAD_BYTES` (`UPLOAD_PHOTO_PICK_MAX_BYTES`, `UPLOAD_PHOTO_MAX_PIXELS`). It is
 *    never re-encoded or shrunk here (wave 5 plan, P92 interim);
 * 2. the type is read from the first `UPLOAD_HEAD_BYTES` with `detectUploadContentType` when the picker claimed none;
 * 3. `uploadAllowed({ kind, fileName, contentType, sizeBytes, headBytes })` decides: the kind's cap (10 MB for
 *    `paye_claim_evidence`), the types it takes, the bytes. Its type is the one uploaded;
 * 4. the object path comes from the caller's rulebook export ([upload]'s `pathFor`, e.g. `payeClaimEvidencePath`),
 *    given the `uploadFileExtension` of [UploadSource.fileName];
 * 5. the upload is cancelled with the calling coroutine.
 *
 * iOS: `StorageUploadPolicy.checkedUploadContentType` and `FirebaseBackend.uploadPayeClaimEvidence` /
 * `putPayeClaimData`. iOS redraws photos as JPEG first and names the object by the detected type; Android uploads the
 * picked bytes as they are (known issue #71).
 */
class StorageUploader(
    private val engine: RulebookEngine,
    private val store: ObjectStore,
) {
    /** The pick-time check of [source] for upload [kind] (`STORED_FILE_KINDS`). Reads only the file's first bytes. */
    suspend fun check(kind: String, source: UploadSource): UploadCheckResult {
        val size = source.file.length()
        if (source.photo) {
            val dimensionHead = engine.uploadDimensionHeadBytes() ?: return UploadCheckResult.RulesUnavailable
            val dimensions = engine.imageDimensionsFromHeader(head(source.file, dimensionHead)) ?: return UploadCheckResult.RulesUnavailable
            val refusal = engine.photoPrepareRefusal(size, dimensions.value?.first, dimensions.value?.second)
                ?: return UploadCheckResult.RulesUnavailable
            refusal.value?.let { return UploadCheckResult.Refused(it) }
        }
        val headSize = engine.uploadHeadBytes() ?: return UploadCheckResult.RulesUnavailable
        val head = head(source.file, headSize)
        val declared = source.declaredType?.takeIf { it.isNotBlank() }
            ?: (engine.detectUploadContentType(head) ?: return UploadCheckResult.RulesUnavailable).value
        val decision = engine.uploadAllowed(kind, source.fileName, declared, size, head) ?: return UploadCheckResult.RulesUnavailable
        val type = decision.contentType
        if (decision.allowed) return if (type.isNullOrBlank()) UploadCheckResult.RulesUnavailable else UploadCheckResult.Allowed(type)
        val message = decision.message
            ?: decision.reason?.let { engine.uploadRefusalMessage(kind, it) }
            ?: return UploadCheckResult.RulesUnavailable
        return UploadCheckResult.Refused(message)
    }

    /**
     * Checks [source] ([check]) and uploads it to the path [pathFor] gives for its extension. [pathFor] null is "no
     * path" (the rulebook gave none): [UploadOutcome.RulesUnavailable]. Cancelling the caller cancels the upload.
     */
    suspend fun upload(kind: String, source: UploadSource, pathFor: suspend (extension: String) -> String?): UploadOutcome {
        val type = when (val checked = check(kind, source)) {
            is UploadCheckResult.Allowed -> checked.contentType
            is UploadCheckResult.Refused -> return UploadOutcome.Refused(checked.message)
            UploadCheckResult.RulesUnavailable -> return UploadOutcome.RulesUnavailable
        }
        val extension = engine.uploadFileExtension(source.fileName) ?: return UploadOutcome.RulesUnavailable
        val path = pathFor(extension) ?: return UploadOutcome.RulesUnavailable
        return try {
            store.put(path, source.file, type)
            UploadOutcome.Uploaded(path, type)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UploadOutcome.Failed(e.message)
        }
    }

    /**
     * Deletes each of [paths], best effort (iOS `discardPayeClaimEvidence`): a refused or failed delete keeps the file
     * (RULEBOOK §24: Storage allows it only to the uploader within 15 minutes, or an admin). Returns the paths deleted.
     */
    suspend fun deleteEach(paths: List<String>): List<String> = paths.filter { path ->
        try {
            store.delete(path)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    private fun head(file: File, count: Int): ByteArray = file.inputStream().use { input ->
        val buffer = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buffer, read, count - read)
            if (n < 0) break
            read += n
        }
        buffer.copyOf(read)
    }
}
