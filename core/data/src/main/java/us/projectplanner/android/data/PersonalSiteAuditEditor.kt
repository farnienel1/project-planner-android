package us.projectplanner.android.data

import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.fileDeletePermission
import us.projectplanner.android.rulebook.personalSiteAuditValidationError
import us.projectplanner.android.rulebook.personalSiteAuditWriteFields
import us.projectplanner.android.rulebook.personalSiteAuditsCollection
import us.projectplanner.android.rulebook.siteAuditFieldLimitError
import us.projectplanner.android.rulebook.siteAuditPhotoObjectPath
import us.projectplanner.android.rulebook.siteAuditPhotoStampTexts
import us.projectplanner.android.rulebook.taskViewerRole

/** The Storage upload kind of a personal site audit photo (`STORED_FILE_KINDS`): photos only, 10 MB. */
const val PERSONAL_SITE_AUDIT_KIND = "personal_site_audit"

/** `siteAuditPhotoObjectPath`'s kind for a personal audit's photos. */
internal const val PERSONAL_PHOTO_PATH_KIND = "personal"

/**
 * One photo of a new personal audit (iOS `PersonalSiteAuditDraftPhoto`): the picked bytes on disk ([source], location
 * already removed), its id, title, location and comments, and the moment it was added ([takenAtMs], UTC ms from the
 * phone's clock, as iOS `takenAt: Date()`; owner Q97 = Q30).
 */
data class PersonalAuditPhoto(
    val id: String,
    val source: UploadSource,
    val title: String = "",
    val location: String = "",
    val comments: String = "",
    val takenAtMs: Long,
)

/**
 * What is typed into Create Personal Site Audit (iOS `PersonalSiteAuditCreateView`'s fields). [date] is the
 * organisation's day (`YYYY-MM-DD`).
 */
data class PersonalAuditDraft(
    val jobNumber: String = "",
    val jobName: String = "",
    val customTitle: String = "",
    val date: String = "",
    val authorName: String = "",
    val photos: List<PersonalAuditPhoto> = emptyList(),
    /** One of `SITE_AUDIT_TYPES` (known issue #78 (1)). Blank: the builder stores "General". */
    val type: String = "",
)

/** Where a save is (iOS `saving`: "Uploading photo i of n", then "Saving audit"). */
sealed interface PersonalAuditProgress {
    /** Uploading photo [number] (from 1) of [total]. */
    data class Uploading(val number: Int, val total: Int) : PersonalAuditProgress

    data object Saving : PersonalAuditProgress
}

/** What Save came to. The screen words each one. */
sealed interface PersonalAuditOutcome {
    /** Saved as `personalSiteAudits/{id}`. */
    data class Saved(val id: String) : PersonalAuditOutcome

    /** No signal: kept on this phone with its photos, and sent when there is one ([SiteAuditSender.keepPersonal]). */
    data object Kept : PersonalAuditOutcome

    /** No signal, and the phone could not keep it (no space). Nothing uploaded or written. */
    data object NotKept : PersonalAuditOutcome

    /** Offline and the rulebook says online only: [message] is its words. Nothing uploaded or written. */
    data class Offline(val message: String) : PersonalAuditOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : PersonalAuditOutcome

    /** Refused with the rulebook's words (a check, a field limit, an upload refusal). */
    data class Refused(val message: String) : PersonalAuditOutcome

    /**
     * `personalSiteAuditWriteFields` gave no document (iOS "This audit cannot be saved.", Swift words: P130 (e)). The
     * uploaded photos were deleted where allowed.
     */
    data object NotSaveable : PersonalAuditOutcome

    /** Storage or Firestore refused or failed it; [message] is why in the rulebook's words, if it has any. */
    data class Failed(val message: String?) : PersonalAuditOutcome

    /**
     * The server did not answer within `FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS` (known issue #128): saved on this
     * phone, waiting for the server. The photos stay until it answers; [confirmation] gives the final answer, and a late
     * refusal deletes the photos where the rulebook allows (`fileDeletePermission`), as a refusal in time does.
     */
    data class WaitingForServer(val confirmation: ServerConfirmation<PersonalAuditOutcome>) : PersonalAuditOutcome
}

/**
 * Create Personal Site Audit (RULEBOOK §26 "Personal site audits", §24, §29 field limits; parity A53). Every decision is
 * the rulebook's; this class passes inputs and writes the answers. iOS: `PersonalSiteAuditCreateView.submit`
 * (`PersonalSiteAuditViews.swift` :452–495) and `FirebaseBackend+PayeClaims.swift` (`uploadPersonalSiteAuditPhoto`,
 * `discardPersonalSiteAuditPhotos`, `savePersonalSiteAudit`).
 *
 * 1. `offlineAvailability("site_audit.submit")`, the one name for a new audit, a job's or a personal one (§2, 1.190.0 point
 *    64). Without a signal it is checked, then kept on this phone and sent by [SiteAuditSender]; the rest is with one.
 * 2. Before any upload: `personalSiteAuditValidationError` on the shape (items as `{ id, title }`), then
 *    `siteAuditFieldLimitError` of the title and of each photo's title, location and comments.
 * 3. A new random id for the audit and one created moment ([nowMs], UTC); each photo goes to
 *    `siteAuditPhotoObjectPath({ kind: 'personal', … index })` through [StorageUploader] (`uploadAllowed` for
 *    `personal_site_audit`, `photoPrepareRefusal`). Photos are uploaded as the form drew them again (`SITE_AUDIT_PHOTO_SPEC`, 1.187.0).
 * 4. `personalSiteAuditValidationError` with the owner's context, then `personalSiteAuditWriteFields`, written once as
 *    a new document with `createdAt` as server time and `writeMetadataFields(uid, 'android')`, waiting for the server.
 * 5. A refused, failed or cancelled save deletes the photos it uploaded where `fileDeletePermission` allows (the
 *    uploader's 15-minute undo window); once the document write is sent, they are kept.
 *
 * No notice is sent (iOS sends none).
 */
class PersonalSiteAuditEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val uploader: StorageUploader,
    private val gate: OfflineGate,
    val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /**
     * App-wide: follows a held audit's late answer (known issue #128) even when the form is closed, or its view model
     * cleared, before the server answers, so a late refusal still deletes the photos.
     */
    private val afterwards: CoroutineScope = afterwardsScope(),
    /**
     * Who is signed in now (Firebase Auth's uid), read before a late answer's photo clean-up: it runs only for the
     * person who saved (known issue #128). Null: not checked (JVM tests).
     */
    private val signedInUid: (() -> String?)? = null,
    /** [SiteAuditSender.keepPersonal]: keeps an audit, with each item's photo file, until there is a signal; false when it could not. */
    private val keep: suspend (session: Session, audit: SiteAuditDraft, photos: Map<String, File>) -> Boolean = { _, _, _ -> false },
) {
    /** Whether Save may be pressed now. */
    suspend fun gate(): ActionGate = gate.gate(SiteAuditSender.OFFLINE_ACTION, online.value)

    /**
     * The pick-time check of one photo, which is redrawn before it is kept: its type and bytes (`uploadAllowed` for
     * `personal_site_audit`) and `photoPrepareRefusal`. The cap is for the photo as it is sent ([StorageUploader.upload]).
     */
    suspend fun checkPhoto(source: UploadSource): UploadCheckResult = uploader.checkPick(PERSONAL_SITE_AUDIT_KIND, source)

    /** Before a picked photo is copied, when the picker told its size: `uploadAllowed` without bytes. Null: go on. */
    suspend fun checkPhotoBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        uploader.checkPickBeforeCopy(PERSONAL_SITE_AUDIT_KIND, fileName, declaredType, sizeBytes)

    /**
     * The checks before any upload, as iOS `submit`: `personalSiteAuditValidationError` of the shape (no path context),
     * then `siteAuditFieldLimitError` of the title, then of each photo's title, location and comments. `.value` null
     * when the draft may be saved; null when the engine had no answer.
     */
    suspend fun draftError(draft: PersonalAuditDraft): Answered<String>? {
        val shape = shape(draft, draft.photos.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "title" to JsonPrimitive(it.title))) })
        val refusal = engine.personalSiteAuditValidationError(shape, null, null) ?: return null
        if (refusal.value != null) return refusal
        val title = engine.siteAuditFieldLimitError(mapOf("customTitle" to draft.customTitle)) ?: return null
        if (title.value != null) return title
        for (photo in draft.photos) {
            val limit = engine.siteAuditFieldLimitError(mapOf("title" to photo.title, "location" to photo.location, "comments" to photo.comments))
                ?: return null
            if (limit.value != null) return limit
        }
        return Answered(null)
    }

    /** Save: checks, uploads each photo in order ([onProgress]), then writes the audit. */
    suspend fun save(session: Session, draft: PersonalAuditDraft, onProgress: (PersonalAuditProgress) -> Unit = {}): PersonalAuditOutcome {
        when (val g = gate()) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return PersonalAuditOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return PersonalAuditOutcome.RulesUnavailable
        }
        val check = draftError(draft) ?: return PersonalAuditOutcome.RulesUnavailable
        check.value?.let { return PersonalAuditOutcome.Refused(it) }
        if (!online.value) return keepForLater(session, draft)
        val collection = engine.personalSiteAuditsCollection()?.takeIf { it.isNotBlank() } ?: return PersonalAuditOutcome.RulesUnavailable
        val org = session.organizationId
        val uid = session.uid
        val auditId = newId()
        val createdAtMs = nowMs()
        // Every object this save may have put in Storage, recorded just before its upload starts (an upload that
        // finishes as Cancel lands can lose its success answer).
        val stored = mutableListOf<String>()
        // A photo stood still: with no signal the deletes are left to the app, not waited for.
        var stalled = false
        var sent = false
        // The writer answered (in time, or "waiting for the server"); a sent write without an answer was cancelled.
        var answered = false
        val late = LateServerAnswer()
        try {
            val items = mutableListOf<JsonObject>()
            for ((index, photo) in draft.photos.withIndex()) {
                onProgress(PersonalAuditProgress.Uploading(index + 1, draft.photos.size))
                val outcome = uploader.uploadUnlessStalled(PERSONAL_SITE_AUDIT_KIND, photo.source, onStarting = { stored += it }) { extension ->
                    engine.siteAuditPhotoObjectPath(PERSONAL_PHOTO_PATH_KIND, org, uid, auditId, createdAtMs, index, extension)?.value
                }
                val path = when (outcome) {
                    is UploadOutcome.Uploaded -> outcome.path
                    null -> {
                        stalled = true
                        return PersonalAuditOutcome.Failed(engine.uploadStalledWords(photo.title.ifBlank { photo.source.fileName }))
                    }
                    is UploadOutcome.Refused -> return PersonalAuditOutcome.Refused(outcome.message)
                    UploadOutcome.RulesUnavailable -> return PersonalAuditOutcome.RulesUnavailable
                    is UploadOutcome.Failed -> return PersonalAuditOutcome.Failed(engine.failureSentence(NotSaved.AUDIT, outcome.message))
                }
                items += personalAuditItem(photo.id, photo.title, photo.location, photo.comments, path, photo.takenAtMs)
            }
            onProgress(PersonalAuditProgress.Saving)
            val full = shape(draft, items)
            val refusal = engine.personalSiteAuditValidationError(full, org, uid) ?: return PersonalAuditOutcome.RulesUnavailable
            refusal.value?.let { return PersonalAuditOutcome.Refused(it) }
            val answer = engine.personalSiteAuditWriteFields(uid, full, org) ?: return PersonalAuditOutcome.RulesUnavailable
            val fields = answer.value ?: return PersonalAuditOutcome.NotSaveable
            // iOS awaits `setData`: the answer is the server's (online only anyway). The photos are kept from the
            // moment the sink has the write (`onSending`): a cancel before that still discards them.
            // Here for at most 15 s (known issue #128); then the page waits for the server's late answer.
            val result = writer.create(
                "organizations/$org/$collection/$auditId", fields, uid, SyncWriteTrigger.USER_ACTION,
                withMetadata = true, serverTimeFields = listOf("createdAt"), wait = null,
                onSettledAfterTimeout = late.onSettled, onSending = { sent = true },
            )
            answered = true
            if (result == WriteResult.PendingSync) {
                // Firestore holds the audit that names the photos: they are kept (`sent` stays true) until it answers.
                val photos = stored.toList()
                return PersonalAuditOutcome.WaitingForServer(ServerConfirmation.following(afterwards) { lateOutcome(late, session, auditId, photos) })
            }
            val settled = outcome(result, auditId)
            if (settled !is PersonalAuditOutcome.Saved) sent = false
            return settled
        } finally {
            if (!sent && stored.isNotEmpty()) {
                val left = stored.toList()
                if (stalled) afterwards.launch { discard(session, left) } else withContext(NonCancellable) { discard(session, left) }
            }
            // Cancelled (form closed) after the audit was sent: Firestore still holds it, so its late answer is followed
            // app-wide and a late refusal deletes the photos.
            if (sent && !answered && stored.isNotEmpty()) {
                val photos = stored.toList()
                afterwards.launch { lateOutcome(late, session, auditId, photos) }
            }
        }
    }

    /** Kept under the id and the moment it will be saved with, so sending it twice can only write the same audit. */
    private suspend fun keepForLater(session: Session, draft: PersonalAuditDraft): PersonalAuditOutcome {
        val now = nowMs()
        val audit = SiteAuditDraft(
            newId(), draft.type, draft.date, draft.authorName, SiteAuditDraftJob("", PERSONAL_AUDIT, draft.jobNumber, draft.jobName), draft.customTitle,
            draft.photos.mapIndexed { index, photo ->
                SiteAuditDraftItem(
                    photo.id, photo = "", fileName = photo.source.fileName, declaredType = photo.source.declaredType, takenAtMs = photo.takenAtMs,
                    place = index, title = photo.title, comments = photo.comments, location = photo.location,
                )
            },
            nextPlace = draft.photos.size, updatedAtMs = now, createdAtMs = now, submittedAtMs = now,
        )
        return if (keep(session, audit, draft.photos.associate { it.id to it.source.file })) PersonalAuditOutcome.Kept else PersonalAuditOutcome.NotKept
    }

    /**
     * The server's late answer to a held audit; a refusal deletes its photos where `fileDeletePermission` allows. The
     * answer is returned first and the photos dealt with after it, app-wide.
     */
    private suspend fun lateOutcome(late: LateServerAnswer, session: Session, auditId: String, photos: List<String>): PersonalAuditOutcome {
        val final = late.await()?.let { outcome(writer.outcomeOf(it, isCreate = true), auditId) } ?: PersonalAuditOutcome.Saved(auditId)
        if (final !is PersonalAuditOutcome.Saved && photos.isNotEmpty()) afterwards.launch { discard(session, photos) }
        return final
    }

    /** The person who saved is still the one signed in (or the check is off): a delete would otherwise run as someone else. */
    private fun stillSignedIn(session: Session): Boolean = signedInUid?.let { it() == session.uid } ?: true

    /** The writer's answer as the page reads it. */
    private suspend fun outcome(result: WriteResult, auditId: String): PersonalAuditOutcome = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite, WriteResult.PendingSync -> PersonalAuditOutcome.Saved(auditId)
        is WriteResult.Refused -> PersonalAuditOutcome.Refused(result.message)
        WriteResult.RulesUnavailable -> PersonalAuditOutcome.RulesUnavailable
        is WriteResult.Failed -> PersonalAuditOutcome.Failed(engine.failureWords(NotSaved.AUDIT, result))
        WriteResult.NotAllowed -> PersonalAuditOutcome.Failed(null)
    }

    /** Best effort, as iOS `discardPersonalSiteAuditPhotos`: only the paths `fileDeletePermission` allows. */
    private suspend fun discard(session: Session, paths: List<String>) {
        val role = engine.taskViewerRole(session.userDocument) ?: return
        val now = nowMs()
        val allowed = paths.filter { engine.fileDeletePermission(it, session.organizationId, session.uid, role, now, null) == true }
        // Checked just before each delete (known issue #128): a late answer may come after someone else signed in, or
        // they may sign in between two photos.
        uploader.deleteEach(allowed) { stillSignedIn(session) }
    }

    private fun shape(draft: PersonalAuditDraft, items: List<JsonObject>): JsonObject =
        personalAuditShape(draft.jobNumber, draft.jobName, draft.type, draft.customTitle, draft.date, draft.authorName, items)
}

/** The draft as the rulebook reads it (iOS `draft(_:)`). */
internal fun personalAuditShape(jobNumber: String, jobName: String, type: String, customTitle: String, date: String, authorName: String, items: List<JsonObject>) = JsonObject(
    mapOf(
        "jobNumber" to JsonPrimitive(jobNumber), "jobName" to JsonPrimitive(jobName),
        "type" to JsonPrimitive(type), "customTitle" to JsonPrimitive(customTitle), "date" to JsonPrimitive(date),
        "authorName" to JsonPrimitive(authorName), "items" to JsonArray(items),
    ),
)

/** One uploaded photo of it. */
internal fun personalAuditItem(id: String, title: String, location: String, comments: String, imagePath: String, takenAtMs: Long) = JsonObject(
    mapOf(
        "id" to JsonPrimitive(id), "title" to JsonPrimitive(title), "location" to JsonPrimitive(location), "comments" to JsonPrimitive(comments),
        "imagePath" to JsonPrimitive(imagePath), "takenAtMs" to JsonPrimitive(takenAtMs),
    ),
)

/**
 * The "Taken" text of each moment (UTC ms; null for none), "11 Dec 2026, 14:05": `siteAuditPhotoStampText`, the words
 * printed on the photo itself, as the website says beside it (iOS `takenText`, "d MMM yyyy, HH:mm" in the organisation's
 * zone). Blank for null. Null when the engine had no answer for any moment (never a blank "Taken" for one it could not read).
 */
suspend fun personalAuditTakenTexts(engine: RulebookEngine, takenAtMs: List<Long?>, timeZone: String): List<String>? {
    val texts = engine.siteAuditPhotoStampTexts(takenAtMs.filterNotNull(), timeZone) ?: return null
    var at = 0
    return takenAtMs.map { if (it == null) "" else texts[at++] }
}
