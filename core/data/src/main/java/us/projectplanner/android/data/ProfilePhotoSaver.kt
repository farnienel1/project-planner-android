package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.ProfilePhotoWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.detailsKeptHere
import us.projectplanner.android.rulebook.fileDeletePermission
import us.projectplanner.android.rulebook.homeCompanyEditRefusal
import us.projectplanner.android.rulebook.profilePhotoStoragePath
import us.projectplanner.android.rulebook.profilePhotoWriteFields
import us.projectplanner.android.rulebook.text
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
    /** The photo is in Storage and the server confirmed the person's new `profilePhotoURL`. */
    data object Saved : ProfilePhotoOutcome

    /** The photo is in Storage; Firestore holds the `users/{uid}` change and sends it when it can ("Pending sync"). */
    data object PendingSync : ProfilePhotoOutcome

    /** No connection and the change is online only: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing sent. */
    data class Offline(val message: String) : ProfilePhotoOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : ProfilePhotoOutcome

    /** The rulebook refused it (`uploadAllowed`, `photoPrepareRefusal`, `homeCompanyEditRefusal`) with [message]. Nothing sent. */
    data class Refused(val message: String) : ProfilePhotoOutcome

    /** Storage or Firestore refused it or it could not be sent; [message] is why in the rulebook's words, if it has any. */
    data class Failed(val message: String?) : ProfilePhotoOutcome
}

/**
 * Whose photo is changed: their id, the company their account names ([homeOrganizationOf]) and their first name as shown.
 * [byAdministrator]: whether the page saves as an administrator, the company's creator included; null asks the session's level.
 */
data class PhotoOwner(val id: String, val homeOrganizationId: JsonElement?, val firstName: String?, val byAdministrator: Boolean? = null) {
    companion object {
        /** The signed-in person, on My Profile. */
        fun self(session: Session) = PhotoOwner(session.uid, homeOrganizationOf(session.userDocument), session.user.text("firstName"))

        /** The person on Edit user. */
        fun of(loaded: EditUserState.Ready) =
            PhotoOwner(loaded.stored.text("id").orEmpty(), homeOrganizationOf(loaded.stored), loaded.person.text("firstName"), loaded.sections.adminMembershipWrite)
    }
}

/** What a page that changes a profile photo asks for ([ProfilePhotoSaver] in the app; canned answers in tests). */
interface ProfilePhotoSaving {
    /** Whether a photo may be changed now (online only). */
    suspend fun gate(): ActionGate

    /** A picked photo before it is decoded. Null: go on and prepare it. */
    suspend fun checkPicked(file: File): ProfilePhotoOutcome?

    /** Uploads the prepared JPEG [jpeg] as [owner]'s profile photo and stores its link, as [session]'s person. */
    suspend fun save(session: Session, jpeg: File, owner: PhotoOwner = PhotoOwner.self(session)): ProfilePhotoOutcome
}

/**
 * Whether [session]'s person may put a new photo in [personId]'s place (Edit user, parity A56). §24: "the profile photo
 * (`profile.jpg`, replaced by the person or an admin)", and `fileDeletePermission` on that very path is the packed
 * function that answers "the person or an admin". `storage.rules` and `firestore.rules` let the same people do it.
 * The rulebook has no answer of its own for changing one (proposal P779). [viewerRole] is `taskViewerRole(user)`. Null: no answer.
 */
internal suspend fun mayReplaceProfilePhoto(engine: RulebookEngine, session: Session, personId: String, viewerRole: JsonObject, nowMs: Long): Boolean? {
    val path = engine.profilePhotoStoragePath(session.organizationId, personId) ?: return null
    return engine.fileDeletePermission(path, session.organizationId, session.uid, viewerRole, nowMs, null)
}

/**
 * Changes a person's profile photo: the signed-in person's own (My Profile, parity A18) or somebody else's (Edit user,
 * parity A56); RULEBOOK §12 "Profile photo" P58, §24. The order is iOS's (`UserStore.updateUserProfilePhoto` →
 * `FirebaseBackend.uploadUserProfilePhoto`, `updateUserProfilePhotoURL`):
 *
 * 1. online only: `offlineAvailability` ([PROFILE_PHOTO_ACTION]) and `OFFLINE_ONLINE_ONLY_MESSAGE`; then
 *    `homeCompanyEditRefusal` on what a new photo writes on the account and on what this person may not write here: of somebody
 *    whose own company is another one the photo is this company's own of them (1.195.0), an admin's or their own to change;
 * 2. the photo, already redrawn as JPEG on the phone, goes through the shared [StorageUploader] (`photoPrepareRefusal`,
 *    `uploadAllowed('profile_photo')` on its bytes, the detected type) to `profilePhotoStoragePath(orgId, personId)`, which
 *    replaces the old photo (a fixed name);
 * 3. its Storage download link is read ([FileLinks], iOS `storageRef.downloadURL()`); none in time ([ofSentFile]) is a link that failed;
 * 4. `users/{personId}` gets `profilePhotoWriteFields(url)` as a partial update: its `set` / `remove`, its `serverTimeFields`
 *    as the server time, and `writeMetadataFields(uid, 'android')` when it says so. The write waits for the server's
 *    own answer, as iOS awaits `updateData` (at most [FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS], then Pending sync).
 *    Of somebody whose details this company keeps (`detailsKeptHere`) they go on its own record of them instead
 *    (`memberDetailsWrites`, [memberDetailsSplit]; web `ownDetailsSave.ts`), and their account is not written.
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
) : ProfilePhotoSaving {
    /** Whether Change may be used now. */
    override suspend fun gate(): ActionGate = gate.gate(PROFILE_PHOTO_ACTION, online.value)

    /**
     * A picked photo before it is decoded: `photoPrepareRefusal` (40 MB / 50 megapixels; iOS `pickerPhotoRefusal`).
     * Null: go on and prepare it.
     */
    override suspend fun checkPicked(file: File): ProfilePhotoOutcome? = when (val checked = uploader.photoPrepareCheck(file)) {
        null, is UploadCheckResult.Allowed -> null
        is UploadCheckResult.Refused -> ProfilePhotoOutcome.Refused(checked.message)
        UploadCheckResult.RulesUnavailable -> ProfilePhotoOutcome.RulesUnavailable
    }

    /** Uploads the prepared JPEG [jpeg] as [owner]'s profile photo and stores its link (the steps above). */
    override suspend fun save(session: Session, jpeg: File, owner: PhotoOwner): ProfilePhotoOutcome {
        val personId = owner.id
        when (val g = gate()) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return ProfilePhotoOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return ProfilePhotoOutcome.RulesUnavailable
        }
        val kept = engine.detailsKeptHere(session.organizationId, owner.homeOrganizationId) ?: return ProfilePhotoOutcome.RulesUnavailable
        val changed = if (!kept) listOf(PROFILE_PHOTO_URL) else {
            val asked = ProfilePhotoWrite(JsonObject(mapOf(PROFILE_PHOTO_URL to JsonPrimitive(""))), emptyList(), emptyList(), withWriteMetadata = true)
            val split = split(session, owner, asked) ?: return ProfilePhotoOutcome.RulesUnavailable
            split.account.set.keys + split.account.remove + split.refused
        }
        if (changed.isNotEmpty()) {
            val refusal = engine.homeCompanyEditRefusal(
                session.organizationId, owner.homeOrganizationId, changed, owner.firstName, privatePay = null, isSelf = personId == session.uid,
            ) ?: return ProfilePhotoOutcome.RulesUnavailable
            refusal.value?.let { return ProfilePhotoOutcome.Refused(it) }
            if (kept) return ProfilePhotoOutcome.Failed(null)
        }
        val path = engine.profilePhotoStoragePath(session.organizationId, personId) ?: return ProfilePhotoOutcome.RulesUnavailable
        // The object's own name (`PROFILE_PHOTO_OBJECT_NAME`, "profile.jpg") is the file name `uploadAllowed` checks.
        val source = UploadSource(jpeg, path.substringAfterLast('/'), JPEG, photo = true)
        when (val uploaded = uploader.uploadUnlessStalled(PROFILE_PHOTO_UPLOAD_KIND, source) { path }) {
            is UploadOutcome.Uploaded -> Unit
            // Nothing is deleted: the photo there now goes by the same name.
            null -> return ProfilePhotoOutcome.Failed(engine.uploadStalledWords(source.fileName))
            is UploadOutcome.Refused -> return ProfilePhotoOutcome.Refused(uploaded.message)
            UploadOutcome.RulesUnavailable -> return ProfilePhotoOutcome.RulesUnavailable
            is UploadOutcome.Failed -> return ProfilePhotoOutcome.Failed(uploaded.message)
        }
        return withContext(NonCancellable) { storeLink(session, owner, kept, path) }
    }

    /** [fields] split between the account and this company's record of [owner], whose own company is another one. */
    private suspend fun split(session: Session, owner: PhotoOwner, fields: ProfilePhotoWrite): MemberDetailsSplit? = memberDetailsSplit(
        engine, writer, session.organizationId, owner.homeOrganizationId, owner.id, fields.set, fields.remove, fields.serverTimeFields,
        writerUserId = session.uid, writerIsAdmin = owner.byAdministrator ?: (session.permissionLevel == ADMIN),
    )

    private suspend fun storeLink(session: Session, owner: PhotoOwner, kept: Boolean, path: String): ProfilePhotoOutcome {
        val url = try {
            links.ofSentFile(path) ?: return ProfilePhotoOutcome.Failed(engine.uploadStalledWords(path.substringAfterLast('/')))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ProfilePhotoOutcome.Failed(engine.failureReason(e))
        }
        val fields = engine.profilePhotoWriteFields(url) ?: return ProfilePhotoOutcome.RulesUnavailable
        val result = if (kept) {
            val split = split(session, owner, fields) ?: return ProfilePhotoOutcome.RulesUnavailable
            if (split.refused.isNotEmpty()) return ProfilePhotoOutcome.Failed(null)
            writer.batch(split.ops(owner.id), session.uid, SyncWriteTrigger.USER_ACTION, wait = null)
        } else writer.update(
            path = "users/${owner.id}",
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

        /** The field of `users/{uid}` a photo change writes (`profilePhotoWriteFields`). */
        const val PROFILE_PHOTO_URL = "profilePhotoURL"
        const val ADMIN = "admin"
    }
}
