package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.profilePhotoStoragePath
import us.projectplanner.android.rulebook.profilePhotoWriteFields
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * The offline action id of changing one's profile photo. The rulebook does not list it in `OFFLINE_ACTIONS`, so
 * `offlineAvailability` answers online only (an upload cannot be queued; proposal P263 asks web to list it).
 */
const val PROFILE_PHOTO_ACTION = "profile.photo"

/** The Storage upload kind of a profile photo (`UPLOAD_ALLOWED_TYPES`: photos only, 2 MB). */
const val PROFILE_PHOTO_UPLOAD_KIND = "profile_photo"

/** What one profile photo change came to. The page words each one; none of them is a guess. */
sealed interface ProfilePhotoOutcome {
    /** The photo is in Storage and the server confirmed `users/{uid}`'s new `profilePhotoURL`. */
    data object Saved : ProfilePhotoOutcome

    /** The photo is in Storage; Firestore holds the `users/{uid}` change and sends it when it can ("Pending sync"). */
    data object PendingSync : ProfilePhotoOutcome

    /** No connection and the change is online only: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing sent. */
    data class Offline(val message: String) : ProfilePhotoOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : ProfilePhotoOutcome

    /** The rulebook refused the photo (`uploadAllowed`, `photoPrepareRefusal`) with [message]. Nothing sent. */
    data class Refused(val message: String) : ProfilePhotoOutcome

    /** Storage or Firestore refused it or it could not be sent; [message] is the platform's, if any. */
    data class Failed(val message: String?) : ProfilePhotoOutcome
}

/**
 * Changes the signed-in person's own profile photo (parity A18; RULEBOOK §12 "Profile photo" P58, §24). The order is
 * iOS's (`UserStore.updateUserProfilePhoto` → `FirebaseBackend.uploadUserProfilePhoto`, `updateUserProfilePhotoURL`):
 *
 * 1. online only: `offlineAvailability` ([PROFILE_PHOTO_ACTION]) and `OFFLINE_ONLINE_ONLY_MESSAGE`;
 * 2. the photo, already redrawn as JPEG on the phone, goes through the shared [StorageUploader] (`photoPrepareRefusal`,
 *    `uploadAllowed('profile_photo')` on its bytes, the detected type) to `profilePhotoStoragePath(orgId, uid)`, which
 *    replaces the old photo (a fixed name);
 * 3. its Storage download link is read ([FileLinks], iOS `storageRef.downloadURL()`);
 * 4. `users/{uid}` gets `profilePhotoWriteFields(url)` as a partial update: its `set` / `remove`, its `serverTimeFields`
 *    as the server time, and `writeMetadataFields(uid, 'android')` when it says so. The write waits for the server's
 *    own answer, as iOS awaits `updateData` (at most [FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS], then Pending sync).
 *
 * A failed upload writes nothing; a failed link or write after a good upload leaves the new file in Storage and the
 * stored URL as it was, as iOS (no clean-up: the next photo replaces the same object). Once the bytes are in Storage the
 * rest finishes even if the caller is cancelled, so the stored URL never points at a replaced object's old link.
 */
class ProfilePhotoSaver(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val uploader: StorageUploader,
    private val links: FileLinks,
    private val gate: OfflineGate,
    val online: StateFlow<Boolean>,
) {
    /** Whether Change may be used now. */
    suspend fun gate(): ActionGate = gate.gate(PROFILE_PHOTO_ACTION, online.value)

    /**
     * A picked photo before it is decoded: `photoPrepareRefusal` (40 MB / 50 megapixels; iOS `pickerPhotoRefusal`).
     * Null: go on and prepare it.
     */
    suspend fun checkPicked(file: File): ProfilePhotoOutcome? = when (val checked = uploader.photoPrepareCheck(file)) {
        null, is UploadCheckResult.Allowed -> null
        is UploadCheckResult.Refused -> ProfilePhotoOutcome.Refused(checked.message)
        UploadCheckResult.RulesUnavailable -> ProfilePhotoOutcome.RulesUnavailable
    }

    /** Uploads the prepared JPEG [jpeg] as [session]'s profile photo and stores its link (the steps above). */
    suspend fun save(session: Session, jpeg: File): ProfilePhotoOutcome {
        when (val g = gate()) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return ProfilePhotoOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return ProfilePhotoOutcome.RulesUnavailable
        }
        val path = engine.profilePhotoStoragePath(session.organizationId, session.uid) ?: return ProfilePhotoOutcome.RulesUnavailable
        // The object's own name (`PROFILE_PHOTO_OBJECT_NAME`, "profile.jpg") is the file name `uploadAllowed` checks.
        val source = UploadSource(jpeg, path.substringAfterLast('/'), JPEG, photo = true)
        when (val uploaded = uploader.upload(PROFILE_PHOTO_UPLOAD_KIND, source) { path }) {
            is UploadOutcome.Uploaded -> Unit
            is UploadOutcome.Refused -> return ProfilePhotoOutcome.Refused(uploaded.message)
            UploadOutcome.RulesUnavailable -> return ProfilePhotoOutcome.RulesUnavailable
            is UploadOutcome.Failed -> return ProfilePhotoOutcome.Failed(uploaded.message)
        }
        return withContext(NonCancellable) { storeLink(session, path) }
    }

    private suspend fun storeLink(session: Session, path: String): ProfilePhotoOutcome {
        val url = try {
            links.downloadUrl(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ProfilePhotoOutcome.Failed(e.message)
        }
        val fields = engine.profilePhotoWriteFields(url) ?: return ProfilePhotoOutcome.RulesUnavailable
        val result = writer.update(
            path = "users/${session.uid}",
            write = RulebookWrite(fields.set, fields.remove),
            uid = session.uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = fields.withWriteMetadata,
            serverTimeFields = fields.serverTimeFields,
            wait = null,
        )
        return when (result) {
            WriteResult.Saved -> ProfilePhotoOutcome.Saved
            WriteResult.PendingSync -> ProfilePhotoOutcome.PendingSync
            WriteResult.RulesUnavailable -> ProfilePhotoOutcome.RulesUnavailable
            // The builder always sets or removes the URL, so "nothing to write" never happens; read as not saved.
            WriteResult.NothingToWrite, WriteResult.NotAllowed -> ProfilePhotoOutcome.Failed(null)
            is WriteResult.Refused -> ProfilePhotoOutcome.Failed(result.message)
            is WriteResult.Failed -> ProfilePhotoOutcome.Failed(result.message)
        }
    }

    private companion object {
        /** The type the phone's redraw writes (iOS `PreparedStorageUpload.contentType`); `uploadAllowed` checks the bytes. */
        const val JPEG = "image/jpeg"
    }
}
