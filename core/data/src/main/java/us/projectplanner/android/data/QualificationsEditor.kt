package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.QualificationMaps
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.fileDeletePermission
import us.projectplanner.android.rulebook.mergeOperativeQualificationWrite
import us.projectplanner.android.rulebook.mergeQualificationCertificateUrls
import us.projectplanner.android.rulebook.newQualificationCertificatePath
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.parseOperatives
import us.projectplanner.android.rulebook.parseQualificationDocument
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.withQualificationExpiry
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException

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

    /** The server refused it or it could not be sent; [message] is the platform's, if any. */
    data class Failed(val message: String?) : QualificationOutcome
}

/**
 * Saves a person's qualifications, expiry dates and certificates, and deletes an entry of the company's library (parity
 * A59, known issue #252; RULEBOOK §5, §21, §24). iOS: `OperativeQualificationsEditorView.saveChanges`,
 * `FirebaseBackend.uploadQualificationCertificate` and `deleteQualification`.
 *
 * - Online only (`offlineAvailability`: [QUALIFICATIONS_SAVE_ACTION], [QUALIFICATIONS_LIBRARY_ACTION]).
 * - A save is ONE transaction on `organizations/{org}/operatives/{id}`: read the row (`parseOperativeDocument`), apply
 *   what the person pressed with `mergeQualificationCertificateUrls`, `withQualificationExpiry` and
 *   `mergeOperativeQualificationWrite`, and write only where the answer differs from the row: the list when an
 *   assignment came or went, and the two maps key by key (web `patchOperativeQualifications`). A row deleted elsewhere is
 *   never made again. The fields are the ones web's rules let a person write on their own row.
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
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** Whether [actionId] may be pressed now. */
    suspend fun gate(actionId: String): ActionGate = gate.gate(actionId, online.value)

    /** A picked and copied file: `uploadAllowed` for a certificate on its bytes. */
    suspend fun check(source: UploadSource): UploadCheckResult = uploader.check(QUALIFICATION_CERTIFICATE_UPLOAD_KIND, source)

    /** Before a picked file is copied, when the picker told its size. Null: go on. */
    suspend fun checkBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        uploader.checkBeforeCopy(QUALIFICATION_CERTIFICATE_UPLOAD_KIND, fileName, declaredType, sizeBytes)

    /** Saves [changes] on the `operatives` row [operativeId]. */
    suspend fun save(session: Session, operativeId: String, changes: QualificationChanges): QualificationOutcome {
        gateOutcome(QUALIFICATIONS_SAVE_ACTION)?.let { return it }
        // The library's own fields and the days' moments, asked before the transaction (Firestore may run it twice).
        val added = changes.added.mapNotNull { entry ->
            // An entry with no name is not one the library shows, so it cannot have been picked.
            (engine.parseQualificationDocument(entry.id, entry.data) ?: return QualificationOutcome.RulesUnavailable).value?.let(::assignment)
        }
        val expiry = changes.expiry.mapValues { (_, day) ->
            day?.let { iso(engine.organizationDayStartMs(it, session.timeZone) ?: return QualificationOutcome.RulesUnavailable) }
        }
        return rowTransaction(session, operativeId) { stored -> planned(stored, changes, added, expiry) }
    }

    /**
     * Uploads [source] as the certificate of [qualificationId] on row [operativeId] and links it. Once the file is in
     * Storage, the link and any clean-up finish even if the caller is cancelled.
     */
    suspend fun uploadCertificate(session: Session, operativeId: String, qualificationId: String, source: UploadSource): QualificationOutcome {
        gateOutcome(QUALIFICATIONS_SAVE_ACTION)?.let { return it }
        val ms = nowMs()
        // Recorded before its bytes are sent, so a cancelled upload that landed is deleted too ([SubcontractorDocumentEditor]).
        var started: String? = null
        val uploaded = try {
            uploader.upload(QUALIFICATION_CERTIFICATE_UPLOAD_KIND, source, onStarting = { started = it }) { extension ->
                engine.newQualificationCertificatePath(session.organizationId, operativeId, qualificationId, session.uid, ms, extension)
            }
        } catch (e: CancellationException) {
            started?.let { withContext(NonCancellable) { discard(session, it, ms) } }
            throw e
        }
        val path = when (uploaded) {
            is UploadOutcome.Uploaded -> uploaded.path
            is UploadOutcome.Refused -> return QualificationOutcome.Refused(uploaded.message)
            UploadOutcome.RulesUnavailable -> return QualificationOutcome.RulesUnavailable
            is UploadOutcome.Failed -> {
                started?.let { withContext(NonCancellable) { discard(session, it, ms) } }
                return QualificationOutcome.Failed(uploaded.message)
            }
        }
        return withContext(NonCancellable) {
            val url = try {
                links.downloadUrl(path)
            } catch (e: Exception) {
                discard(session, path, ms)
                return@withContext QualificationOutcome.Failed(e.message)
            }
            val outcome = rowTransaction(session, operativeId) { stored -> linked(stored, qualificationId, url) }
            when (outcome) {
                QualificationOutcome.Saved -> outcome
                // The answer may be the only thing lost: the server's copy says whether the link is there.
                is QualificationOutcome.Failed -> when (serverHolds(session, operativeId, url)) {
                    true -> QualificationOutcome.Saved
                    false -> outcome.also { discard(session, path, ms) }
                    null -> outcome
                }
                else -> outcome.also { discard(session, path, ms) }
            }
        }
    }

    /**
     * Deletes library entry [id] (`organizations/{org}/qualifications/{id}`). Staff who hold it keep it (iOS's own words
     * on the page). The page offers it only to whom `canManageOrganisationQualifications` allows.
     */
    suspend fun deleteLibraryEntry(session: Session, id: String): QualificationOutcome {
        gateOutcome(QUALIFICATIONS_LIBRARY_ACTION)?.let { return it }
        return writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            delete("organizations/${session.organizationId}/qualifications/$id")
            Unit
        }.let { outcomeOf(it) }
    }

    // MARK: - What a save writes

    /** The stored row's three fields as the rules take them. */
    private fun mapsOf(row: JsonObject) = QualificationMaps(
        qualifications = (row["qualifications"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map(::assignment),
        expiryIso = instants(row).mapValues { iso(it.value) },
        certificateUrls = urls(row),
    )

    private suspend fun planned(
        stored: QualificationMaps,
        changes: QualificationChanges,
        added: List<JsonObject>,
        expiry: Map<String, String?>,
    ): QualificationMaps? {
        // What was taken off goes first, so a qualification taken off and added again starts without its old date and link.
        var dates = stored.expiryIso
        for (id in changes.removed) dates = engine.withQualificationExpiry(dates, id, null) ?: return null
        for ((id, value) in expiry) dates = engine.withQualificationExpiry(dates, id, value) ?: return null
        val certificates = engine.mergeQualificationCertificateUrls(
            stored.certificateUrls, removedIds = (changes.removed + changes.removedCertificates).toList(),
        ) ?: return null
        val kept = stored.qualifications.filterNot { row -> changes.removed.any { it.equals(row.text("id"), ignoreCase = true) } }
        return engine.mergeOperativeQualificationWrite(
            previous = QualificationMaps(kept, dates, certificates),
            next = QualificationMaps(added, dates),
        )
    }

    /** [stored] with [url] as [id]'s certificate: the old link first, under any spelling, then the new one. */
    private suspend fun linked(stored: QualificationMaps, id: String, url: String): QualificationMaps? {
        val without = engine.mergeQualificationCertificateUrls(stored.certificateUrls, removedIds = listOf(id)) ?: return null
        val next = engine.mergeQualificationCertificateUrls(without, uploaded = mapOf(id to url)) ?: return null
        return stored.copy(certificateUrls = next)
    }

    private suspend fun rowTransaction(session: Session, operativeId: String, plan: suspend (QualificationMaps) -> QualificationMaps?): QualificationOutcome {
        val path = rowPath(session, operativeId)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction false
            val row = engine.parseOperatives(listOf(StoredDocument(operativeId, stored)), session.timeZone)?.singleOrNull() ?: noAnswer()
            val before = mapsOf(row)
            writeDifference(path, row, before, plan(before) ?: noAnswer())
            true
        }
        if (result is TransactionResult.Committed && !result.value) return gone()
        return outcomeOf(result)
    }

    /** Writes on [path] only what [after] has different from the stored [row] ([before]). Nothing different: nothing written. */
    private fun TransactionWriter.writeDifference(path: String, row: JsonObject, before: QualificationMaps, after: QualificationMaps) {
        val set = LinkedHashMap<String, JsonElement>()
        val remove = mutableListOf<String>()
        val tokens = LinkedHashMap<String, Any?>()
        fun moment(iso: String): JsonPrimitive {
            val at = Instant.parse(iso)
            val token = "$TIMESTAMP_TOKEN${tokens.size}"
            tokens[token] = timestamp(at.epochSecond, at.nano)
            return JsonPrimitive(token)
        }
        fun map(field: String, old: Map<String, String>, new: Map<String, String>, value: (String) -> JsonPrimitive) {
            val gone = old.keys - new.keys
            val changed = new.filter { (key, text) -> old[key] != text }
            if (gone.isEmpty() && changed.isEmpty()) return
            // A key Firestore cannot take in a field path: the whole map, read in this same transaction.
            if ((gone + changed.keys).any { key -> key.any { it in PATH_RESERVED } }) {
                set[field] = JsonObject(new.mapValues { value(it.value) })
                return
            }
            changed.forEach { (key, text) -> set["$field.$key"] = value(text) }
            gone.forEach { remove += "$field.$it" }
        }
        val held = before.qualifications.map { it.text("id") }
        if (after.qualifications.map { it.text("id") } != held) {
            set[LIST] = JsonArray(after.qualifications.map { q ->
                // The assignment's stored shape on every app: id, name, hasEndDate, and its times as Timestamps.
                JsonObject(buildMap {
                    for ((key, value) in q) when (key) {
                        "createdAtIso", "updatedAtIso", "endDateIso" -> put(key.removeSuffix("Iso"), moment(q.text(key) ?: noAnswer()))
                        else -> put(key, value)
                    }
                })
            })
        }
        map(EXPIRY, instants(row).mapValues { iso(it.value) }, after.expiryIso.mapValues { iso(Instant.parse(it.value).toEpochMilli()) }, ::moment)
        map(CERTIFICATES, urls(row), after.certificateUrls) { JsonPrimitive(it) }
        update(path, RulebookWrite(JsonObject(set), remove), withMetadata = true, tokens = tokens)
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

    private fun outcomeOf(result: TransactionResult<*>): QualificationOutcome = when (result) {
        is TransactionResult.Committed -> QualificationOutcome.Saved
        TransactionResult.RulesUnavailable -> QualificationOutcome.RulesUnavailable
        TransactionResult.NotAllowed -> QualificationOutcome.Failed(null)
        is TransactionResult.Failed -> QualificationOutcome.Failed(result.message)
    }

    private suspend fun gateOutcome(actionId: String): QualificationOutcome? = when (val g = gate(actionId)) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> QualificationOutcome.Offline(g.message)
        ActionGate.RulesUnavailable -> QualificationOutcome.RulesUnavailable
    }

    /** Whether the server's copy of the row holds [url]; null when it could not be read. */
    private suspend fun serverHolds(session: Session, operativeId: String, url: String): Boolean? =
        when (val read = reader.serverOnly(rowPath(session, operativeId))) {
            is DocumentRead.Found -> urls(FirestoreJson.document(read.data)).containsValue(url)
            is DocumentRead.Missing -> false
            else -> null
        }

    /** Deletes the file this person just uploaded, when `fileDeletePermission` allows it (best effort). */
    private suspend fun discard(session: Session, path: String, uploadedAtMs: Long) {
        val role = engine.taskViewerRole(session.userDocument) ?: return
        if (engine.fileDeletePermission(path, session.organizationId, session.uid, role, nowMs(), uploadedAtMs) == true) uploader.deleteEach(listOf(path))
    }

    private companion object {
        const val LIST = "qualifications"
        const val EXPIRY = "qualificationExpiryDates"
        const val CERTIFICATES = "qualificationCertificateURLs"
        const val TIMESTAMP_TOKEN = "\u0000qualificationMoment:"

        /** What Firestore's dotted field paths cannot hold. */
        const val PATH_RESERVED = ".~*/[]"
    }
}
