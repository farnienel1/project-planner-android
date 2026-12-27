package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.watch
import us.projectplanner.android.data.write.CreateDocumentFields
import us.projectplanner.android.data.write.CreateFields
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.QualificationMaps
import us.projectplanner.android.rulebook.QualificationNameCheck
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.fileDeletePermission
import us.projectplanner.android.rulebook.lateRefusalTitle
import us.projectplanner.android.rulebook.mergeOperativeQualificationWrite
import us.projectplanner.android.rulebook.mergeQualificationCertificateUrls
import us.projectplanner.android.rulebook.newQualificationCertificatePath
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.parseOperatives
import us.projectplanner.android.rulebook.parseQualificationDocument
import us.projectplanner.android.rulebook.parseRemovedQualification
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.photoPrepareRefusal
import us.projectplanner.android.rulebook.qualificationLibraryWrite
import us.projectplanner.android.rulebook.qualificationNameCheck
import us.projectplanner.android.rulebook.qualificationRowCreateDocument
import us.projectplanner.android.rulebook.removedQualificationCertificateIds
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.starterQualificationWrites
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.uploadMaxBytes
import us.projectplanner.android.rulebook.uploadRefusalMessage
import us.projectplanner.android.rulebook.visitingOperativesManagerAccess
import us.projectplanner.android.rulebook.withQualificationExpiry
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import us.projectplanner.android.rulebook.qualificationLibraryDelete

/** The offline action ids of a person's qualifications and of the company's library (RULEBOOK §2: both online only). */
const val QUALIFICATIONS_SAVE_ACTION = "qualifications.save"
const val QUALIFICATIONS_LIBRARY_ACTION = "qualifications.library"

/** The Storage upload kind of a certificate (`STORED_FILE_KINDS`: photos and PDFs, 10 MB). */
const val QUALIFICATION_CERTIFICATE_UPLOAD_KIND = "qualification_certificate"

/**
 * What the person pressed on the form and has not saved: only these are applied to the stored row, so a change made on
 * another phone in between is kept. Ids are the qualification ids as the row, or the library, has them.
 */
data class QualificationChanges(
    /** Library entries added: the document id and its stored fields. */
    val added: List<StoredDocument> = emptyList(),
    /** Qualifications taken off the person (their expiry date and certificate link go with them). */
    val removed: Set<String> = emptySet(),
    /** Expiry dates set (`YYYY-MM-DD`) or cleared (null). */
    val expiry: Map<String, String?> = emptyMap(),
    val removedCertificates: Set<String> = emptySet(),
) {
    val isEmpty: Boolean get() = added.isEmpty() && removed.isEmpty() && expiry.isEmpty() && removedCertificates.isEmpty()
}

/** What one save came to. The page words each one; none of them is a guess. */
sealed interface QualificationOutcome {
    /** The server confirmed it. */
    data object Saved : QualificationOutcome

    /** No connection: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : QualificationOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : QualificationOutcome

    /** The rulebook refused it with [message]: the file (`uploadAllowed`), or the row deleted elsewhere. Nothing written. */
    data class Refused(val message: String) : QualificationOutcome

    /**
     * Saved, but for the expiry date or certificate of [ids]: those qualifications were taken off the person on another
     * device meanwhile, so nothing was written for them.
     */
    data class SavedExcept(val ids: Set<String>) : QualificationOutcome

    /** The server has not answered yet and still may: [answer] gives how it ended, never this again. */
    data class Waiting(val answer: ServerConfirmation<QualificationOutcome>) : QualificationOutcome

    /** The server refused it or it could not be sent; [message] is why in the rulebook's words, if it has any. */
    data class Failed(val message: String?) : QualificationOutcome
}

/**
 * Saves a person's qualifications, expiry dates and certificates, and fills, adds to, renames and deletes from the company's library (parity
 * A59, known issue #252; RULEBOOK §5, §21, §24). iOS: `OperativeQualificationsEditorView.saveChanges`,
 * `FirebaseBackend.uploadQualificationCertificate` and `deleteQualification`.
 *
 * - Online only (`offlineAvailability`: [QUALIFICATIONS_SAVE_ACTION], [QUALIFICATIONS_LIBRARY_ACTION]).
 * - A save is ONE transaction on `organizations/{org}/operatives/{id}`: read the row (`parseOperativeDocument`), apply
 *   what the person pressed with `mergeQualificationCertificateUrls`, `withQualificationExpiry` and
 *   `mergeOperativeQualificationWrite`, and write only where the answer differs from the row: the list when an
 *   assignment came or went, and the two maps key by key (web `patchOperativeQualifications`). A row deleted elsewhere is
 *   never made again. The fields are the ones web's rules let a person write on their own row. Somebody with no row yet
 *   gets one from their first save ([newRow]; web `newQualificationRow`).
 * - A date or certificate of a qualification no longer on the row is not written ([QualificationOutcome.SavedExcept]);
 *   one added again starts without the date and link an old removal may have left behind.
 * - A save waits [waitMs] (iOS `writeWaitSeconds`), then says so ([QualificationOutcome.Waiting]) and goes on in
 *   [afterwards]. One that failed is looked up on the server first: what is already there was saved.
 * - An expiry day is stored as the start of that day in the organisation's zone (`organizationDayStartMs`), as iOS.
 * - A certificate goes through [StorageUploader] to `qualificationCertificateStoragePath`, a new object every time; then
 *   its download link is written the same way. A file that could not be linked is deleted when `fileDeletePermission`
 *   allows. Removing a certificate takes the link off and keeps the file, as iOS and web.
 */
class QualificationsEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val uploader: StorageUploader,
    private val links: FileLinks,
    private val gate: OfflineGate,
    val online: StateFlow<Boolean>,
    private val afterwards: CoroutineScope = afterwardsScope(),
    private val waitMs: Long = WRITE_WAIT_MS,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** `NEW_DOCUMENT_ID_FORM`: an upper-case UUID, as iOS (`UUID().uuidString`). */
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) {
    /** `LATE_REFUSAL_TITLE` ("Change not saved"): what heads a change refused once its form had closed; null without an answer. */
    suspend fun refusalTitle(): String? = engine.lateRefusalTitle()

    /** Whether [actionId] may be pressed now. */
    suspend fun gate(actionId: String): ActionGate = gate.gate(actionId, online.value)

    /** [gate] as the connection changes, and again on a Try again ([asked]) while it had no answer. */
    fun gates(actionId: String, asked: Flow<Unit>?): Flow<ActionGate> = gate.watch(actionId, online, asked)

    /** A picked and copied file: `uploadAllowed` for a certificate on its bytes. */
    suspend fun check(source: UploadSource): UploadCheckResult = uploader.check(QUALIFICATION_CERTIFICATE_UPLOAD_KIND, source)

    /**
     * Before a picked file is copied, when the picker told its size. Null: go on. A photo, or a file with no type, is
     * asked with `photoPrepareRefusal` only: a photo is redrawn before the certificate's own cap is checked (iOS).
     */
    suspend fun checkBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? {
        if (declaredType?.startsWith(PHOTO_TYPE) == false) return uploader.checkBeforeCopy(QUALIFICATION_CERTIFICATE_UPLOAD_KIND, fileName, declaredType, sizeBytes)
        val refusal = engine.photoPrepareRefusal(sizeBytes, null, null) ?: return UploadCheckResult.RulesUnavailable
        return refusal.value?.let { UploadCheckResult.Refused(it) }
    }

    /**
     * A picked copy before it is redrawn, as a logo's: `photoPrepareRefusal`, the type read from its bytes, and the
     * certificate's cap. Null: not a photo.
     */
    suspend fun photoCheck(file: File): LogoPhotoCheck? {
        val type = (uploader.detectedType(file) ?: return LogoPhotoCheck.RulesUnavailable).value
        if (type?.startsWith(PHOTO_TYPE) != true) return null
        when (val refused = uploader.photoPrepareCheck(file)) {
            is UploadCheckResult.Refused -> return LogoPhotoCheck.Refused(refused.message)
            UploadCheckResult.RulesUnavailable -> return LogoPhotoCheck.RulesUnavailable
            null, is UploadCheckResult.Allowed -> Unit
        }
        return LogoPhotoCheck.Ready(type, engine.uploadMaxBytes(QUALIFICATION_CERTIFICATE_UPLOAD_KIND) ?: return LogoPhotoCheck.RulesUnavailable)
    }

    /** `uploadRefusalMessage('qualification_certificate', 'too_large')`: a redrawn photo still over the cap. */
    suspend fun tooLarge(): String? = engine.uploadRefusalMessage(QUALIFICATION_CERTIFICATE_UPLOAD_KIND, "too_large")

    /**
     * Saves [changes] on the `operatives` row [operativeId]. [newRowFor]: the person has no row yet (`qualificationRowPlan`),
     * so this save makes it ([newRow]) with the changes on it, whole and in the same transaction; a row somebody else made
     * meanwhile is changed like any other.
     */
    suspend fun save(session: Session, operativeId: String, changes: QualificationChanges, newRowFor: JsonObject? = null): QualificationOutcome {
        gateOutcome(QUALIFICATIONS_SAVE_ACTION)?.let { return it }
        // The library's own fields and the days' moments, asked before the transaction (Firestore may run it twice).
        val added = changes.added.mapNotNull { entry ->
            // An entry with no name is not one the library shows, so it cannot have been picked.
            (engine.parseQualificationDocument(entry.id, entry.data) ?: return QualificationOutcome.RulesUnavailable).value?.let(::assignment)
        }
        val expiry = changes.expiry.mapValues { (_, day) ->
            day?.let { iso(engine.organizationDayStartMs(it, session.timeZone) ?: return QualificationOutcome.RulesUnavailable) }
        }
        val create = newRowFor?.let {
            when (val made = newRow(session, it)) {
                is NewRow.Ready -> made.document
                is NewRow.Stopped -> return made.outcome
            }
        }
        return bounded { settled(session, operativeId, create) { stored -> planned(stored, changes, added, expiry) } }
    }

    private sealed interface NewRow {
        class Ready(val document: CreateDocument) : NewRow
        class Stopped(val outcome: QualificationOutcome) : NewRow
    }

    /**
     * `qualificationRowCreateDocument` for [person], with the company's currency and its `privatePay` switch as they are now.
     * While pay is not private, `canChangePersonPay` says whether this viewer may put it on the row; for somebody who may not
     * it is left out, as on the iPhone (`UserStore.ensureOperativeProfileForAppUser`; owner, 25 Dec 2026, known issue #864).
     */
    private suspend fun newRow(session: Session, person: JsonObject): NewRow {
        val noRules = NewRow.Stopped(QualificationOutcome.RulesUnavailable)
        suspend fun document(path: String): Result<JsonObject?> = when (val read = reader.serverThenCache(path)) {
            is DocumentRead.Found -> Result.success(FirestoreJson.document(read.data))
            DocumentRead.Missing -> Result.success(null)
            is DocumentRead.Failed -> Result.failure(read.error)
        }
        // Not known is not "off": pay is never put on a row by a guess.
        val config = document("platformConfig/app").getOrElse { return NewRow.Stopped(QualificationOutcome.Failed(engine.failureReason(it))) }
        val organization = document("organizations/${session.organizationId}").getOrElse { return NewRow.Stopped(QualificationOutcome.Failed(engine.failureReason(it))) }
        val privatePay = engine.securitySwitchOn(config, session.organizationId, "privatePay") ?: return noRules
        val currency = engine.resolveOrganizationCurrency(organization) ?: return noRules
        val withoutPay = privatePay || !(mayPutPayOn(session, person) ?: return noRules)
        val made = engine.qualificationRowCreateDocument(person, session.organizationId, currency, withoutPay, nowMs()) as? CreateDocumentAnswer.Ok ?: return noRules
        return NewRow.Ready(made.document)
    }

    private suspend fun mayPutPayOn(session: Session, person: JsonObject): Boolean? {
        val level = engine.permissionLevelOf(person) ?: return null
        if (!(engine.mayChangePay(session, person.text("id").orEmpty(), level, ownCompanyOf(session, person)) ?: return null)) return false
        // A manager with Operatives whose own company is another one makes the row without pay (web `newQualificationRow`, 1.201.1, P968).
        val viewer = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))
        return !(engine.visitingOperativesManagerAccess(viewer, null, session.organizationId, creatorUserId = null) ?: return null).visiting
    }

    /**
     * Uploads [source] as the certificate of [qualificationId] on row [operativeId] and links it. Once the file is in
     * Storage, the link and any clean-up finish even if the caller is cancelled or has stopped waiting.
     */
    suspend fun uploadCertificate(session: Session, operativeId: String, qualificationId: String, source: UploadSource): QualificationOutcome {
        gateOutcome(QUALIFICATIONS_SAVE_ACTION)?.let { return it }
        val ms = uploader.momentFor(nowMs())
        // Recorded before its bytes are sent, so a cancelled upload that landed is deleted too ([SubcontractorDocumentEditor]).
        var started: String? = null
        val uploaded = try {
            uploader.uploadUnlessStalled(QUALIFICATION_CERTIFICATE_UPLOAD_KIND, source, onStarting = { started = it }) { extension ->
                engine.newQualificationCertificatePath(session.organizationId, operativeId, qualificationId, session.uid, ms, extension)
            }
        } catch (e: CancellationException) {
            started?.let { withContext(NonCancellable) { discard(session, it, ms) } }
            throw e
        }
        val path = when (uploaded) {
            null -> {
                discardStalled(started) { discard(session, it, ms) }
                return QualificationOutcome.Failed(engine.uploadStalledWords(source.fileName))
            }
            is UploadOutcome.Uploaded -> uploaded.path
            is UploadOutcome.Refused -> return QualificationOutcome.Refused(uploaded.message)
            UploadOutcome.RulesUnavailable -> return QualificationOutcome.RulesUnavailable
            is UploadOutcome.Failed -> {
                started?.let { withContext(NonCancellable) { discard(session, it, ms) } }
                return QualificationOutcome.Failed(uploaded.message)
            }
        }
        return bounded {
            val url = try {
                links.downloadUrl(path)
            } catch (e: Exception) {
                discard(session, path, ms)
                return@bounded QualificationOutcome.Failed(engine.failureReason(e))
            }
            // A failed link whose row could not be read back keeps its file: the link may be there.
            settled(session, operativeId, create = null, onUnlinked = { discard(session, path, ms) }) { stored -> linked(stored, qualificationId, url) }
        }
    }

    /**
     * Deletes library entry [id] (`organizations/{org}/qualifications/{id}`). Staff who hold it keep it (iOS's own words
     * on the page). The page offers it only to whom `canManageOrganisationQualifications` allows. A ready-made one leaves
     * `qualificationLibraryDelete`'s mark in its place, the whole document, so [fillStarterLibrary] does not bring it back; one
     * that is a mark already stays as it is.
     */
    suspend fun deleteLibraryEntry(session: Session, id: String): QualificationOutcome {
        gateOutcome(QUALIFICATIONS_LIBRARY_ACTION)?.let { return it }
        val path = "organizations/${session.organizationId}/qualifications/$id"
        return writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path)
            if (stored != null && (engine.parseRemovedQualification(id, stored) ?: noAnswer()).value != null) return@transaction
            val mark = (engine.qualificationLibraryDelete(id, stored?.text("name"), nowMs()) ?: noAnswer()).value ?: return@transaction delete(path)
            val (fields, tokens) = libraryEntryFields(mark)
            create(path, fields, withMetadata = false, tokens = tokens)
        }.let { outcomeOf(it) }
    }

    /** Whether [name] may be saved, over the whole [library]; [id] is the entry being renamed (null: a new one). Null: no answer. */
    suspend fun libraryNameCheck(name: String, library: List<QualificationRecord>, id: String?): QualificationNameCheck? =
        engine.qualificationNameCheck(name, library.map { it.id to it.record.text("name").orEmpty() }, id)

    /**
     * Adds a library entry called [name] ([id] null), or renames entry [id] (iOS `AddQualificationView`,
     * `EditOrganisationQualificationView`): [libraryNameCheck], then `qualificationLibraryWrite` as a merge write. A rename is
     * built from the entry as the server has it, so nothing saved meanwhile is dropped, and one deleted meanwhile, its mark
     * left or not, is not made again. The page offers it only to whom `canManageOrganisationQualifications` allows.
     */
    suspend fun saveLibraryEntry(session: Session, id: String?, name: String, library: List<QualificationRecord>): QualificationOutcome {
        gateOutcome(QUALIFICATIONS_LIBRARY_ACTION)?.let { return it }
        val check = libraryNameCheck(name, library, id) ?: return QualificationOutcome.RulesUnavailable
        check.message?.let { return QualificationOutcome.Refused(it) }
        val entryId = id ?: newId()
        val path = "organizations/${session.organizationId}/qualifications/$entryId"
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = if (id == null) null else {
                val server = read(path) ?: return@transaction null
                if ((engine.parseRemovedQualification(id, server) ?: noAnswer()).value != null) return@transaction null
                (engine.parseQualificationDocument(id, server) ?: noAnswer()).value
            }
            val write = engine.qualificationLibraryWrite(entryId, name, stored, nowMs()) ?: noAnswer()
            val (fields, tokens) = libraryEntryFields(write)
            setMerge(path, fields, withMetadata = false, tokens = tokens)
            entryId
        }
        if (result is TransactionResult.Committed && result.value == null) return gone()
        return outcomeOf(result)
    }

    /** One fill at a time: the library's page and a person's may both be open. */
    private val filling = Mutex()

    /**
     * Fills the company's library with the ready-made entries it does not have (`starterQualificationWrites`, P751; iOS
     * `seedStarterQualificationLibraryIfEmpty`), once [serverIds] ([QualificationLibraryData.serverIds]) says what the server
     * holds: never from the phone's own copy or a failed read. [STARTER_GROUP] at a time, each group whole or not at all, so
     * the first entries show soon and a fill that broke off goes on at the next opening. Asked for only by a page of somebody
     * `canManageOrganisationQualifications` allows, always an admin or a manager. True: the library is whole. False is never
     * said to anybody, as on web and the iPhone: offline, no rulebook answer, or the server refused.
     *
     * Nothing is written on the organisation (`starterQualificationLibraryVersion`: nothing reads it).
     */
    suspend fun fillStarterLibrary(session: Session, serverIds: Flow<Set<String>?>): Boolean {
        serverIds.filterNotNull().first()
        return filling.withLock {
            val existing = serverIds.first() ?: return@withLock false
            if (gate(QUALIFICATIONS_LIBRARY_ACTION) != ActionGate.Enabled) return@withLock false
            val missing = engine.starterQualificationWrites(existing, nowMs()) ?: return@withLock false
            missing.chunked(STARTER_GROUP).all { writer.createMissingQualifications(session.uid, session.organizationId, it) is TransactionResult.Committed }
        }
    }

    // MARK: - What a save writes

    /** The stored row's three fields as the rules take them. */
    private fun mapsOf(row: JsonObject) = QualificationMaps(
        qualifications = (row["qualifications"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map(::assignment),
        expiryIso = instants(row).mapValues { iso(it.value) },
        certificateUrls = urls(row),
    )

    /** What a save leaves the row's fields as, and the ids it could not touch because they are no longer on the row. */
    private class Plan(val maps: QualificationMaps, val skipped: Set<String> = emptySet())

    private suspend fun planned(
        stored: QualificationMaps,
        changes: QualificationChanges,
        added: List<JsonObject>,
        expiry: Map<String, String?>,
    ): Plan? {
        fun key(row: JsonObject) = row.text("id").orEmpty().lowercase()
        val removed = changes.removed.map { it.lowercase() }.toSet()
        val dates = expiry.mapKeys { it.key.lowercase() }
        val unlinked = changes.removedCertificates.map { it.lowercase() }.toSet()

        // What was taken off goes with its date and link.
        var keptDates = stored.expiryIso
        for (id in changes.removed) keptDates = engine.withQualificationExpiry(keptDates, id, null) ?: return null
        val keptLinks = engine.mergeQualificationCertificateUrls(stored.certificateUrls, removedIds = changes.removed.toList()) ?: return null
        val kept = stored.qualifications.filterNot { key(it) in removed }
        // One somebody else added meanwhile stays as it is stored, with its date and link.
        val held = kept.map(::key).toSet()
        val fresh = added.filterNot { key(it) in held }

        // The assignments this save edits: the builder drops their old date, and sets the one given.
        val edited = kept.filter { key(it) in dates } + fresh
        val cleared = engine.removedQualificationCertificateIds(
            keptLinks, nextUrls = emptyMap(), assignedIds = (kept.filter { key(it) in unlinked } + fresh).mapNotNull { it.text("id") },
        ) ?: return null
        val maps = engine.mergeOperativeQualificationWrite(
            previous = QualificationMaps(kept, keptDates, keptLinks),
            next = QualificationMaps(edited, edited.mapNotNull { row -> dates[key(row)]?.let { row.text("id").orEmpty() to it } }.toMap()),
            removedCertificateIds = cleared,
        ) ?: return null
        val known = held + fresh.map(::key)
        return Plan(maps, (expiry.keys + changes.removedCertificates).filterNot { it.lowercase() in known }.toSet())
    }

    /** [stored] with [url] as [id]'s certificate: the old link first, under any spelling, then the new one. */
    private suspend fun linked(stored: QualificationMaps, id: String, url: String): Plan? {
        if (stored.qualifications.none { it.text("id").equals(id, ignoreCase = true) }) return Plan(stored, setOf(id))
        val without = engine.mergeQualificationCertificateUrls(stored.certificateUrls, removedIds = listOf(id)) ?: return null
        val next = engine.mergeQualificationCertificateUrls(without, uploaded = mapOf(id to url)) ?: return null
        return Plan(stored.copy(certificateUrls = next))
    }

    /** Runs [work] to its end in [afterwards], whatever becomes of the caller, and waits [waitMs] for it. */
    private suspend fun bounded(work: suspend () -> QualificationOutcome): QualificationOutcome {
        val answer = ServerConfirmation.following(afterwards, work)
        return withTimeoutOrNull(waitMs) { answer.outcome() } ?: QualificationOutcome.Waiting(answer)
    }

    /**
     * [rowTransaction], and for one that failed the server's own copy: when the plan has nothing left to change there, it
     * was saved and only the answer was lost. [onUnlinked]: nothing of it was written, for certain.
     */
    private suspend fun settled(
        session: Session,
        operativeId: String,
        create: CreateDocument?,
        onUnlinked: suspend () -> Unit = {},
        plan: suspend (QualificationMaps) -> Plan?,
    ): QualificationOutcome {
        val outcome = rowTransaction(session, operativeId, create, plan)
        if (outcome is QualificationOutcome.Failed) return when (val landed = landed(session, operativeId, plan)) {
            is Landed.Yes -> landed.outcome.also { if (it != QualificationOutcome.Saved) onUnlinked() }
            Landed.No -> outcome.also { onUnlinked() }
            Landed.Unknown -> outcome
        }
        if (outcome != QualificationOutcome.Saved) onUnlinked()
        return outcome
    }

    private sealed interface Landed {
        class Yes(val outcome: QualificationOutcome) : Landed
        data object No : Landed
        data object Unknown : Landed
    }

    private suspend fun landed(session: Session, operativeId: String, plan: suspend (QualificationMaps) -> Plan?): Landed =
        when (val read = reader.serverOnly(rowPath(session, operativeId))) {
            is DocumentRead.Found -> {
                val row = parsedRow(session, operativeId, FirestoreJson.document(read.data))
                val before = row?.let(::mapsOf)
                val after = before?.let { plan(it) }
                when {
                    after == null -> Landed.Unknown
                    difference(row, before, after.maps).isEmpty -> Landed.Yes(outcomeOf(after))
                    else -> Landed.No
                }
            }
            is DocumentRead.Missing -> Landed.No
            else -> Landed.Unknown
        }

    private fun outcomeOf(plan: Plan) = if (plan.skipped.isEmpty()) QualificationOutcome.Saved else QualificationOutcome.SavedExcept(plan.skipped)

    private suspend fun parsedRow(session: Session, operativeId: String, stored: JsonObject): JsonObject? =
        engine.parseOperatives(listOf(StoredDocument(operativeId, stored)), session.timeZone)?.singleOrNull()

    /** [create]: the row to make when there is none; null: a row that is gone stays gone. */
    private suspend fun rowTransaction(session: Session, operativeId: String, create: CreateDocument?, plan: suspend (QualificationMaps) -> Plan?): QualificationOutcome {
        val path = rowPath(session, operativeId)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path)
            if (stored == null && create == null) return@transaction null
            val row = if (stored == null) JsonObject(emptyMap()) else parsedRow(session, operativeId, stored) ?: noAnswer()
            val before = mapsOf(row)
            val after = plan(before) ?: noAnswer()
            val changed = difference(row, before, after.maps)
            if (stored == null) createRow(path, create ?: noAnswer(), changed) else writeDifference(path, changed)
            after
        }
        if (result is TransactionResult.Committed) return result.value?.let { outcomeOf(it) } ?: gone()
        return outcomeOf(result)
    }

    /** What [after] has different from the stored row: map keys to set (moments as ISO) and to take away, and the list. */
    private class Difference(
        val list: List<JsonObject>?,
        val expiry: MapDifference,
        val certificates: MapDifference,
    ) {
        val isEmpty get() = list == null && expiry.isEmpty && certificates.isEmpty
    }

    private class MapDifference(old: Map<String, String>, val new: Map<String, String>) {
        val gone = old.keys - new.keys
        val changed = new.filter { (key, text) -> old[key] != text }
        val isEmpty get() = gone.isEmpty() && changed.isEmpty()
    }

    private fun difference(row: JsonObject, before: QualificationMaps, after: QualificationMaps) = Difference(
        after.qualifications.takeIf { list -> list.map { it.text("id") } != before.qualifications.map { it.text("id") } },
        MapDifference(before.expiryIso, after.expiryIso.mapValues { iso(Instant.parse(it.value).toEpochMilli()) }),
        MapDifference(urls(row), after.certificateUrls),
    )

    /** Moments written as Timestamps: each stands in the fields as a token of [tokens]. */
    private class Moments(private val writer: TransactionWriter) {
        val tokens = LinkedHashMap<String, Any?>()

        fun of(iso: String): JsonPrimitive {
            val at = Instant.parse(iso)
            val token = "$TIMESTAMP_TOKEN${tokens.size}"
            tokens[token] = writer.timestamp(at.epochSecond, at.nano)
            return JsonPrimitive(token)
        }
    }

    /** Assignments in their stored shape on every app: id, name, hasEndDate, and their times as Timestamps. */
    private fun TransactionWriter.storedList(list: List<JsonObject>, moments: Moments) = JsonArray(list.map { q ->
        JsonObject(buildMap {
            for ((key, value) in q) when (key) {
                "createdAtIso", "updatedAtIso", "endDateIso" -> put(key.removeSuffix("Iso"), moments.of(q.text(key) ?: noAnswer()))
                else -> put(key, value)
            }
        })
    })

    /** Makes the row at [path]: [document] with what this save put on it ([difference]). Nothing put on it: no row. */
    private fun TransactionWriter.createRow(path: String, document: CreateDocument, difference: Difference) {
        if (difference.isEmpty) return
        CreateDocumentFields.problem(document, path)?.let { if (it == CreateFields.NoAnswer) noAnswer() else notAllowed() }
        val moments = Moments(this)
        val set = LinkedHashMap<String, JsonElement>(document.set)
        for (field in document.timestampFields) (document.set[field] as? JsonPrimitive)?.longOrNull?.let { set[field] = moments.of(iso(it)) }
        difference.list?.let { set[LIST] = storedList(it, moments) }
        set[EXPIRY] = JsonObject(difference.expiry.new.mapValues { moments.of(it.value) })
        set[CERTIFICATES] = JsonObject(difference.certificates.new.mapValues { JsonPrimitive(it.value) })
        create(path, JsonObject(set), withMetadata = true, serverTimeFields = document.serverTimeFields, tokens = moments.tokens)
    }

    /** Writes [difference] on [path]. Nothing different: nothing written. */
    private fun TransactionWriter.writeDifference(path: String, difference: Difference) {
        val set = LinkedHashMap<String, JsonElement>()
        val remove = mutableListOf<String>()
        val moments = Moments(this)
        fun map(field: String, difference: MapDifference, value: (String) -> JsonPrimitive) {
            if (difference.isEmpty) return
            // A key Firestore cannot take in a field path: the whole map, read in this same transaction.
            if ((difference.gone + difference.changed.keys).any { key -> key.any { it in PATH_RESERVED } }) {
                set[field] = JsonObject(difference.new.mapValues { value(it.value) })
                return
            }
            difference.changed.forEach { (key, text) -> set["$field.$key"] = value(text) }
            difference.gone.forEach { remove += "$field.$it" }
        }
        difference.list?.let { set[LIST] = storedList(it, moments) }
        map(EXPIRY, difference.expiry, moments::of)
        map(CERTIFICATES, difference.certificates) { JsonPrimitive(it) }
        update(path, RulebookWrite(JsonObject(set), remove), withMetadata = true, tokens = moments.tokens)
    }

    /** A reader's row (`parseOperativeDocument`, `parseQualificationDocument`) as `assignedQualificationWriteFields` reads one. */
    private fun assignment(row: JsonObject) = JsonObject(buildMap {
        for (key in listOf("id", "name", "hasEndDate")) row[key]?.let { put(key, it) }
        for (key in listOf("createdAt", "updatedAt", "endDate")) {
            (row["${key}Ms"] as? JsonPrimitive)?.longOrNull?.let { put("${key}Iso", JsonPrimitive(iso(it))) }
        }
    })

    private fun instants(row: JsonObject): Map<String, Long> = (row[EXPIRY] as? JsonObject).orEmpty()
        .mapNotNull { (key, value) -> (value as? JsonPrimitive)?.longOrNull?.let { key to it } }.toMap()

    private fun urls(row: JsonObject): Map<String, String> = (row[CERTIFICATES] as? JsonObject).orEmpty()
        .mapNotNull { (key, value) -> (value as? JsonPrimitive)?.takeIf { it.isString }?.let { key to it.content } }.toMap()

    private fun iso(ms: Long) = DailyOverviewInput.iso(ms)

    // MARK: - Plumbing

    private fun rowPath(session: Session, operativeId: String) = "organizations/${session.organizationId}/operatives/$operativeId"

    private suspend fun gone(): QualificationOutcome =
        engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE")?.let { QualificationOutcome.Refused(it) } ?: QualificationOutcome.RulesUnavailable

    /** A write the security rules refused reads the rulebook's words for it (never the server's own text), as a sentence. */
    private suspend fun outcomeOf(result: TransactionResult<*>): QualificationOutcome = when (result) {
        is TransactionResult.Committed -> QualificationOutcome.Saved
        TransactionResult.RulesUnavailable -> QualificationOutcome.RulesUnavailable
        TransactionResult.NotAllowed -> QualificationOutcome.Failed(null)
        is TransactionResult.Failed -> QualificationOutcome.Failed(
            if (result.code != PERMISSION_DENIED) result.message else engine.textConstant(PERMISSION_MESSAGE)?.replaceFirstChar { it.uppercase() },
        )
    }

    private suspend fun gateOutcome(actionId: String): QualificationOutcome? = when (val g = gate(actionId)) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> QualificationOutcome.Offline(g.message)
        ActionGate.RulesUnavailable -> QualificationOutcome.RulesUnavailable
    }

    /** Deletes the file this person just uploaded, when `fileDeletePermission` allows it (best effort). */
    private suspend fun discard(session: Session, path: String, uploadedAtMs: Long) {
        val role = engine.taskViewerRole(session.userDocument) ?: return
        if (engine.fileDeletePermission(path, session.organizationId, session.uid, role, nowMs(), uploadedAtMs) == true) uploader.deleteEach(listOf(path))
    }

    private companion object {
        /** iOS `OperativeQualificationsEditorView.writeWaitSeconds`. */
        const val WRITE_WAIT_MS = 20_000L
        const val PHOTO_TYPE = "image/"
        const val PERMISSION_DENIED = "permission-denied"

        /** "you no longer have permission": the words of every other editor's refused write ([ClientEditor], [JobTypesEditor]). */
        const val PERMISSION_MESSAGE = "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION"
        const val LIST = "qualifications"
        const val EXPIRY = "qualificationExpiryDates"
        const val CERTIFICATES = "qualificationCertificateURLs"
        const val TIMESTAMP_TOKEN = "\u0000qualificationMoment:"

        /** Entries in one transaction of [fillStarterLibrary], which reads them one after another. Firestore takes 500. */
        const val STARTER_GROUP = 50

        /** What Firestore's dotted field paths cannot hold. */
        const val PATH_RESERVED = ".~*/[]"
    }
}
