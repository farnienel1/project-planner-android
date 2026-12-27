package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.UploadCheck
import us.projectplanner.android.rulebook.detectUploadContentType
import us.projectplanner.android.rulebook.imageDimensionsFromHeader
import us.projectplanner.android.rulebook.photoPrepareRefusal
import us.projectplanner.android.rulebook.uploadAllowed
import us.projectplanner.android.rulebook.uploadDimensionHeadBytes
import us.projectplanner.android.rulebook.uploadFileExtension
import us.projectplanner.android.rulebook.uploadHeadBytes
import us.projectplanner.android.rulebook.uploadMaxBytes
import us.projectplanner.android.rulebook.uploadRefusalMessage
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min

/**
 * Where uploaded bytes go: Firebase Storage in the app ([FirebaseObjectStore]), a fake in tests. Both calls throw on
 * failure; cancelling the calling coroutine cancels a running [put].
 */
interface ObjectStore {
    suspend fun put(path: String, file: File, contentType: String)

    /** As [put], telling [onSent] how many bytes have gone up each time more do (a store that can't say just uploads). */
    suspend fun put(path: String, file: File, contentType: String, onSent: (Long) -> Unit) = put(path, file, contentType)

    suspend fun delete(path: String)
}

/**
 * One file to upload: the bytes on disk ([file]), the name the person sees or the picker gave ([fileName], whose
 * extension `uploadFileExtension` reads), the type the picker claimed ([declaredType], null for a camera photo) and
 * whether it is a photo ([photo]: also checked against `photoPrepareRefusal`). [takenAtMs]: when this phone's camera took
 * it, for the stamp of a proof photo; null for a file picked from the phone and for a photo stamped already.
 */
data class UploadSource(val file: File, val fileName: String, val declaredType: String?, val photo: Boolean, val takenAtMs: Long? = null)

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

    /** Storage refused or failed it; [message] is why in the rulebook's words, null when it has none. Nothing is stored. */
    data class Failed(val message: String?) : UploadOutcome
}

/**
 * The rulebook's part of making a picked file ready to upload (`preparePick`): a photo is drawn again first, so where it
 * was taken never goes up, and the kind's cap is for the bytes that do (RULEBOOK §24).
 */
interface PickChecks {
    /** [picked] as the picker gave it: null, it is no photo and goes as it is; else whether it may be redrawn, and its cap. */
    suspend fun photo(picked: UploadSource): LogoPhotoCheck?

    /** The words for a photo still over the cap once redrawn. Null without an answer. */
    suspend fun tooLarge(): String?

    /** The file as it will be uploaded. */
    suspend fun asUploaded(source: UploadSource): UploadCheckResult
}

/**
 * The shared Storage upload helper (wave 5 claim evidence; wave 6 reuses it). Every decision is the rulebook's
 * (RULEBOOK §24 "What may be uploaded"):
 *
 * 1. a photo is checked with `photoPrepareRefusal` on its size and the dimensions `imageDimensionsFromHeader` reads
 *    from its first `UPLOAD_DIMENSION_HEAD_BYTES` (`UPLOAD_PHOTO_PICK_MAX_BYTES`, `UPLOAD_PHOTO_MAX_PIXELS`);
 * 2. the type is read from the first `UPLOAD_HEAD_BYTES` with `detectUploadContentType` when the picker claimed none;
 * 3. `uploadAllowed({ kind, fileName, contentType, sizeBytes, headBytes })` decides: the kind's cap (10 MB for
 *    `paye_claim_evidence`), the types it takes, the bytes. Its type is the one uploaded;
 * 4. the object path comes from the caller's rulebook export ([upload]'s `pathFor`, e.g. `payeClaimEvidencePath`),
 *    given the `uploadFileExtension` of [UploadSource.fileName];
 * 5. the upload is cancelled with the calling coroutine.
 *
 * iOS: `StorageUploadPolicy.checkedUploadContentType` and `FirebaseBackend.uploadPayeClaimEvidence` /
 * `putPayeClaimData`. Every photo is drawn again before it comes here, as on iOS, so it carries no location ([picks];
 * claims, proof of work and site audits: [checkPick]). iOS names the object by the detected type, Android by the file's name.
 */
class StorageUploader(
    private val engine: RulebookEngine,
    private val store: ObjectStore,
    /** Where the file's first bytes are read ([Dispatchers.IO]; tests may run it in place). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val named = HashSet<Long>()

    /**
     * The moment (UTC ms) a new file is named with: [nowMs], or the next one that no other file has had since the app was opened. A
     * stored name is the person and the millisecond (`storedFileObjectName`), so of two files that start in one the second would take
     * the first's place, and the clean-up of the one would delete the other. The whole app has one uploader, so this holds between
     * pages too.
     */
    fun momentFor(nowMs: Long): Long = synchronized(named) {
        var moment = nowMs
        while (!named.add(moment)) moment++
        moment
    }

    /**
     * The pick-time check of [source] for upload [kind] (`STORED_FILE_KINDS`). Reads only the file's first bytes, on
     * [Dispatchers.IO]. A file that is gone or cannot be read (e.g. swept from a cache) is checked as an empty file, so
     * the refusal is `uploadAllowed`'s own "This file is empty." words; it never throws for I/O.
     */
    suspend fun check(kind: String, source: UploadSource): UploadCheckResult = withContext(io) {
        try {
            checkReadable(kind, source)
        } catch (e: IOException) {
            unreadable(kind, source)
        } catch (e: SecurityException) {
            unreadable(kind, source)
        }
    }

    /**
     * A check before the bytes are copied, when only the picker's [sizeBytes] and [declaredType] are known (no head
     * bytes): `uploadAllowed` without `headBytes`. Returns its refusal (e.g. "This file is too large."), or null to go on
     * and copy the file, then [check] it in full.
     */
    suspend fun checkBeforeCopy(kind: String, fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? {
        val decision = engine.uploadAllowed(kind, fileName, declaredType?.takeIf { it.isNotBlank() }, sizeBytes, null)
            ?: return UploadCheckResult.RulesUnavailable
        if (decision.allowed) return null
        return refusal(kind, decision)
    }

    /**
     * [check] of a pick whose photos are redrawn before they are uploaded (iOS `StorageUploadPolicy.prepareFileData`): a
     * photo is judged on its type, its first bytes and `photoPrepareRefusal`, not on the kind's cap, which [check] judges
     * once it is redrawn. Any other file is [check]ed in full.
     */
    suspend fun checkPick(kind: String, source: UploadSource): UploadCheckResult = withContext(io) {
        try {
            if (!source.file.isFile) return@withContext unreadable(kind, source)
            val size = source.file.length()
            val typed = decided(kind, source, min(size, 1L))
            when {
                typed !is UploadCheckResult.Allowed -> typed
                isPhoto(typed.contentType) -> photoRefusal(source.file, size) ?: typed
                else -> checkReadable(kind, source)
            }
        } catch (e: IOException) {
            unreadable(kind, source)
        } catch (e: SecurityException) {
            unreadable(kind, source)
        }
    }

    /** [PickChecks] of upload [kind]: [checkPick] on the file as picked, [check] on the file to upload. */
    fun picks(kind: String): PickChecks = object : PickChecks {
        override suspend fun photo(picked: UploadSource): LogoPhotoCheck? = when (val pick = checkPick(kind, picked)) {
            is UploadCheckResult.Refused -> LogoPhotoCheck.Refused(pick.message)
            UploadCheckResult.RulesUnavailable -> LogoPhotoCheck.RulesUnavailable
            is UploadCheckResult.Allowed ->
                if (!isPhoto(pick.contentType)) null
                else engine.uploadMaxBytes(kind)?.let { LogoPhotoCheck.Ready(pick.contentType, it) } ?: LogoPhotoCheck.RulesUnavailable
        }

        override suspend fun tooLarge(): String? = engine.uploadRefusalMessage(kind, "too_large")

        override suspend fun asUploaded(source: UploadSource): UploadCheckResult = check(kind, source)
    }

    /** [checkBeforeCopy] for the same picks: a photo's size is `photoPrepareRefusal`'s, any other file's the kind's cap. */
    suspend fun checkPickBeforeCopy(kind: String, fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? {
        val typed = engine.uploadAllowed(kind, fileName, declaredType?.takeIf { it.isNotBlank() }, min(sizeBytes, 1L), null)
            ?: return UploadCheckResult.RulesUnavailable
        if (!typed.allowed) return refusal(kind, typed)
        if (!isPhoto(typed.contentType.orEmpty())) return checkBeforeCopy(kind, fileName, declaredType, sizeBytes)
        val refusal = engine.photoPrepareRefusal(sizeBytes, null, null) ?: return UploadCheckResult.RulesUnavailable
        return refusal.value?.let { UploadCheckResult.Refused(it) }
    }

    private fun isPhoto(contentType: String) = contentType.startsWith("image/")

    /**
     * Only the photo half of [check]: `photoPrepareRefusal` on [file]'s size and the dimensions `imageDimensionsFromHeader`
     * reads from its header, before the photo is decoded and redrawn (iOS `StorageUploadPolicy.pickerPhotoRefusal`, the
     * 40 MB / 50 MP check on a picked photo). Null: it may be prepared. A file that cannot be read gives null too: the
     * decode that follows fails and says so.
     */
    suspend fun photoPrepareCheck(file: File): UploadCheckResult? = withContext(io) {
        try {
            if (!file.isFile) null else photoRefusal(file, file.length())
        } catch (e: IOException) {
            null
        } catch (e: SecurityException) {
            null
        }
    }

    /**
     * The type `detectUploadContentType` reads from [file]'s first `UPLOAD_HEAD_BYTES` (e.g. `image/jpeg`, `image/heic`),
     * before a photo is redrawn; `.value` null when it reads none or the file cannot be read. Null without an answer.
     */
    suspend fun detectedType(file: File): Answered<String>? = withContext(io) {
        val headSize = engine.uploadHeadBytes() ?: return@withContext null
        val head = try {
            head(file, headSize)
        } catch (e: IOException) {
            return@withContext Answered(null)
        } catch (e: SecurityException) {
            return@withContext Answered(null)
        }
        engine.detectUploadContentType(head)
    }

    private suspend fun photoRefusal(file: File, size: Long): UploadCheckResult? {
        val dimensionHead = engine.uploadDimensionHeadBytes() ?: return UploadCheckResult.RulesUnavailable
        val dimensions = engine.imageDimensionsFromHeader(head(file, dimensionHead)) ?: return UploadCheckResult.RulesUnavailable
        val refusal = engine.photoPrepareRefusal(size, dimensions.value?.first, dimensions.value?.second)
            ?: return UploadCheckResult.RulesUnavailable
        return refusal.value?.let { UploadCheckResult.Refused(it) }
    }

    private suspend fun checkReadable(kind: String, source: UploadSource): UploadCheckResult {
        if (!source.file.isFile) return unreadable(kind, source)
        val size = source.file.length()
        if (source.photo) photoRefusal(source.file, size)?.let { return it }
        return decided(kind, source, size)
    }

    /** `uploadAllowed` on [source]'s first bytes, judged as [size] bytes. */
    private suspend fun decided(kind: String, source: UploadSource, size: Long): UploadCheckResult {
        val headSize = engine.uploadHeadBytes() ?: return UploadCheckResult.RulesUnavailable
        val head = head(source.file, headSize)
        val declared = source.declaredType?.takeIf { it.isNotBlank() }
            ?: (engine.detectUploadContentType(head) ?: return UploadCheckResult.RulesUnavailable).value
        val decision = engine.uploadAllowed(kind, source.fileName, declared, size, head) ?: return UploadCheckResult.RulesUnavailable
        val type = decision.contentType
        if (decision.allowed) return if (type.isNullOrBlank()) UploadCheckResult.RulesUnavailable else UploadCheckResult.Allowed(type)
        return refusal(kind, decision)
    }

    /** A gone or unreadable file, as the rulebook words an empty one (`uploadAllowed` with no bytes). */
    private suspend fun unreadable(kind: String, source: UploadSource): UploadCheckResult {
        val decision = engine.uploadAllowed(kind, source.fileName, source.declaredType?.takeIf { it.isNotBlank() }, 0, ByteArray(0))
            ?: return UploadCheckResult.RulesUnavailable
        return if (decision.allowed) UploadCheckResult.RulesUnavailable else refusal(kind, decision)
    }

    private suspend fun refusal(kind: String, decision: UploadCheck): UploadCheckResult {
        val message = decision.message
            ?: decision.reason?.let { engine.uploadRefusalMessage(kind, it) }
            ?: return UploadCheckResult.RulesUnavailable
        return UploadCheckResult.Refused(message)
    }

    /**
     * Checks [source] ([check]) and uploads it to the path [pathFor] gives for its extension. [pathFor] null is "no
     * path" (the rulebook gave none): [UploadOutcome.RulesUnavailable]. Cancelling the caller cancels the upload.
     *
     * [onStarting] hears the path just before the bytes are sent, so a caller that cleans up after a failed or
     * cancelled save always tries that path too: an upload that completes at the moment Cancel lands can lose its
     * success answer (iOS `putPayeClaimData` has the same race), yet the object is in Storage. Deleting a path that was
     * never written fails and is ignored ([deleteEach]). [onSent] hears how many bytes have gone up.
     */
    suspend fun upload(
        kind: String,
        source: UploadSource,
        onStarting: (path: String) -> Unit = {},
        onSent: (Long) -> Unit = {},
        pathFor: suspend (extension: String) -> String?,
    ): UploadOutcome {
        val type = when (val checked = check(kind, source)) {
            is UploadCheckResult.Allowed -> checked.contentType
            is UploadCheckResult.Refused -> return UploadOutcome.Refused(checked.message)
            UploadCheckResult.RulesUnavailable -> return UploadOutcome.RulesUnavailable
        }
        val extension = engine.uploadFileExtension(source.fileName) ?: return UploadOutcome.RulesUnavailable
        val path = pathFor(extension) ?: return UploadOutcome.RulesUnavailable
        onStarting(path)
        return try {
            store.put(path, source.file, type, onSent)
            UploadOutcome.Uploaded(path, type)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UploadOutcome.Failed(engine.failureReason(e))
        }
    }

    /**
     * Deletes each of [paths], best effort (iOS `discardPayeClaimEvidence`): a refused or failed delete keeps the file
     * (RULEBOOK §24: Storage allows it only to the uploader within 15 minutes, or an admin). Returns the paths deleted.
     *
     * [mayDelete] is asked again just before each delete; each file is kept while it says no (a late clean-up stops
     * when someone else has signed in meanwhile, known issue #128).
     */
    suspend fun deleteEach(paths: List<String>, mayDelete: () -> Boolean = { true }): List<String> = paths.filter { path ->
        if (!mayDelete()) return@filter false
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
