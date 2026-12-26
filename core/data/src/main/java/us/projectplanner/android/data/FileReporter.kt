package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.FileReportInput
import us.projectplanner.android.rulebook.FileReportWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.fileReportAllowed
import us.projectplanner.android.rulebook.fileReportCollectionPath
import us.projectplanner.android.rulebook.fileReportDetailsMax
import us.projectplanner.android.rulebook.fileReportLinkLabel
import us.projectplanner.android.rulebook.fileReportReasonCopy
import us.projectplanner.android.rulebook.fileReportReasons
import us.projectplanner.android.rulebook.fileReportSentCopy
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.fileReportStoragePath
import us.projectplanner.android.rulebook.fileReportWriteFields
import java.util.UUID

/**
 * Where a reported file is shown and what it belongs to. iOS: `FileReportTarget` (Core/FirebaseBackend+FileReports.swift).
 * [surface] is a `FILE_REPORT_SURFACES` code, [parentId] the record the file belongs to (audit, task, H&S document,
 * deadline, variation or operative id), [fileRef] the stored reference as the record holds it (a download URL, a `gs://`
 * URL or a Storage path; `fileReportStoragePath` turns it into the path), [fileName] the stored name ("" lets the rulebook
 * take the path's last part).
 */
data class FileReportTarget(val surface: String, val parentId: String, val fileRef: String, val fileName: String = "")

/**
 * Whose file it is and who looks at it, for the two surfaces where that decides whether it may be reported: variation
 * evidence ([uploadedByUserId]) and a certificate ([ownerUserId], the person's sign-in id, not their operatives row).
 */
data class FileReportPeople(val viewerUserId: String?, val uploadedByUserId: String? = null, val ownerUserId: String? = null)

/** What one "Send report" came to. The sheet words each one. */
sealed interface FileReportOutcome {
    /** The server confirmed the report. */
    data object Sent : FileReportOutcome

    /** The writer said Firestore holds the report ("Pending sync"). Not given today: [FileReporter.send] waits for the server. */
    data object PendingSync : FileReportOutcome

    /** No connection and the rulebook says this is online only; [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : FileReportOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : FileReportOutcome

    /**
     * Not sent: the reference names no Storage object, the rulebook refused the input ([code], e.g. `bad_path`), or the
     * server refused it or it could not be sent ([code] the Firestore code, e.g. `permission-denied`). iOS shows "The
     * report could not be sent. Try again." for every one of these.
     */
    data class NotSent(val code: String?) : FileReportOutcome

    /**
     * The server did not answer within `FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS` (known issue #128): saved on this
     * phone, waiting for the server. [confirmation] gives [Sent] or [NotSent] when it answers.
     */
    data class WaitingForServer(val confirmation: ServerConfirmation<FileReportOutcome>) : FileReportOutcome
}

/** One reason the sheet offers: its code (`FILE_REPORT_REASONS`) and its words (`fileReportReasonCopy`). */
data class FileReportReason(val code: String, val copy: String)

/**
 * What the report sheet shows, all from the rulebook: the reasons in its order, the details limit
 * (`FILE_REPORT_DETAILS_MAX`), the sent message (`FILE_REPORT_SENT_COPY`) and "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`).
 */
data class FileReportForm(val reasons: List<FileReportReason>, val detailsMax: Int, val sentCopy: String, val pendingLabel: String)

/** The report sheet's way to the rulebook and the writer ([FileReporter]; a fake in tests). */
interface FileReports {
    val online: StateFlow<Boolean>

    /** The link's words for [target], or null when no link shows ([FileReporter.linkLabel]). */
    suspend fun linkLabel(target: FileReportTarget, people: FileReportPeople? = null): String?

    /** The sheet's words and limit; null when the engine had no answer. */
    suspend fun form(): FileReportForm?

    /** Whether Send report may be pressed now. */
    suspend fun sendGate(online: Boolean): ActionGate

    suspend fun send(organizationId: String, uid: String, target: FileReportTarget, reason: String, details: String): FileReportOutcome
}

/**
 * "Report a problem with this file" (parity A24 / D1 "File report sheet"), the twin of iOS
 * `FirebaseBackend.submitFileReport` (Core/FirebaseBackend+FileReports.swift). Every answer is the rulebook's
 * (web `lib/canonical/fileReports.ts`): whether a file may be reported ([linkLabel]: `FILE_REPORT_LINK_LABEL`,
 * `fileReportAllowed`, `fileReportStoragePath`), the document (`fileReportWriteFields`) and where it goes
 * (`fileReportCollectionPath`). This class only routes the answer to [FirestoreWriter].
 *
 * The write: one create of `organizations/{orgId}/fileReports/{new id}` with exactly the builder's fields plus
 * `createdAt` as the server's time (`FieldValue.serverTimestamp()`), and **no write metadata**. This is the one exception
 * to "every write carries `writeMetadataFields(uid, 'android')`": web `firestore.rules` (`match /fileReports/{reportId}`,
 * line 2324 at web main d0cb6ea) allows only the keys `organizationId, storagePath, surface, parentId, fileName, reason,
 * details, reportedByUserId, status, createdAt`, and requires `createdAt == request.time`, so metadata or a phone time
 * is refused. iOS writes the same (`fields["createdAt"] = FieldValue.serverTimestamp()`, no metadata). The server time
 * is the owner's decision Q13 (11 Dec) until web proposal P62 lists `createdAt` in the builder's answer.
 *
 * Online only: the rulebook has no `OFFLINE_ACTIONS` id for it, and an unknown id answers `onlineOnly`
 * ([OfflineGate]); proposal P71 asks web to list `files.report`. iOS does not check: it awaits Firestore, which holds
 * the write until the connection returns (known issue #66).
 */
class FileReporter(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    override val online: StateFlow<Boolean>,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : FileReports {
    /**
     * The link's words for [target], or null when no link shows: the rulebook has no label, this person may not report
     * this file (`fileReportAllowed`: not their own evidence, not a place it does not list; their own certificate they may), or the
     * reference names no Storage object (iOS `FileReportMenuButton`: hidden "when the rulebook has no label or the file
     * reference is not a Storage file"). With no rulebook answer there is no link either, as on iOS.
     */
    override suspend fun linkLabel(target: FileReportTarget, people: FileReportPeople?): String? {
        val label = engine.fileReportLinkLabel() ?: return null
        if (engine.fileReportAllowed(target.surface, people?.viewerUserId, people?.uploadedByUserId, people?.ownerUserId) != true) return null
        engine.fileReportStoragePath(target.fileRef)?.value ?: return null
        return label
    }

    /** Whether Send report may be pressed now ([OfflineGate] for [ACTION_ID]). */
    override suspend fun sendGate(online: Boolean): ActionGate = gate.gate(ACTION_ID, online)

    /**
     * The sheet's reasons with their words, the details limit, the sent message and "Pending sync", as iOS
     * `FileReportSheet` reads `fileReportReasons`, `fileReportReasonCopy`, `fileReportDetailsMax`, `fileReportSentCopy`.
     * Null when any of them has no answer (iOS shows an empty list or no limit; Android says "Couldn't load the rules").
     */
    override suspend fun form(): FileReportForm? {
        val codes = engine.fileReportReasons()?.takeIf { it.isNotEmpty() } ?: return null
        val reasons = codes.map { code -> FileReportReason(code, engine.fileReportReasonCopy(code) ?: return null) }
        val max = engine.fileReportDetailsMax()?.takeIf { it > 0 } ?: return null
        val sent = engine.fileReportSentCopy() ?: return null
        val pending = engine.offlinePendingSyncLabel() ?: return null
        return FileReportForm(reasons, max, sent, pending)
    }

    /**
     * Sends one report of [target] with the chosen [reason] code and [details] (as typed; the rulebook trims and caps
     * them). [organizationId] and [uid] are the session's.
     */
    override suspend fun send(organizationId: String, uid: String, target: FileReportTarget, reason: String, details: String): FileReportOutcome {
        when (val allowed = gate.gate(ACTION_ID, online.value)) {
            ActionGate.RulesUnavailable -> return FileReportOutcome.RulesUnavailable
            is ActionGate.Disabled -> return FileReportOutcome.Offline(allowed.message)
            ActionGate.Enabled -> Unit
        }
        val storagePath = engine.fileReportStoragePath(target.fileRef) ?: return FileReportOutcome.RulesUnavailable
        val path = storagePath.value ?: return FileReportOutcome.NotSent(NOT_A_FILE)
        val input = FileReportInput(
            organizationId = organizationId,
            storagePath = path,
            surface = target.surface,
            parentId = target.parentId,
            fileName = target.fileName,
            reason = reason,
            details = details,
            reportedByUserId = uid,
        )
        val fields = when (val answer = engine.fileReportWriteFields(input)) {
            null -> return FileReportOutcome.RulesUnavailable
            is FileReportWrite.Refused -> return FileReportOutcome.NotSent(answer.code)
            is FileReportWrite.Fields -> answer.fields
        }
        val collection = engine.fileReportCollectionPath(organizationId) ?: return FileReportOutcome.RulesUnavailable
        // No write metadata and the server's createdAt: web firestore.rules `fileReports` (line 2324) lists the only keys
        // and requires `createdAt == request.time` (see the class comment). Owner decision Q13; proposal P62.
        val late = LateServerAnswer()
        val result = writer.create(
            path = "$collection/${newId()}",
            fields = fields,
            uid = uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = false,
            serverTimeFields = listOf(CREATED_AT),
            // Wait for the server, as iOS awaits `setData`: a refusal after any bounded wait would otherwise show as sent.
            // Send is online only, so the wait is normally short; while it lasts the sheet shows "Sending…" (as iOS).
            // At most 15 s (known issue #128): then the sheet says it is waiting and shows the server's late answer.
            wait = null,
            onSettledAfterTimeout = late.onSettled,
        )
        if (result == WriteResult.PendingSync) {
            return FileReportOutcome.WaitingForServer(
                ServerConfirmation { late.await()?.let { outcome(writer.outcomeOf(it, isCreate = true)) } ?: FileReportOutcome.Sent },
            )
        }
        return outcome(result)
    }

    private fun outcome(result: WriteResult): FileReportOutcome {
        return when (result) {
            WriteResult.Saved -> FileReportOutcome.Sent
            WriteResult.PendingSync -> FileReportOutcome.PendingSync
            WriteResult.RulesUnavailable -> FileReportOutcome.RulesUnavailable
            is WriteResult.Failed -> FileReportOutcome.NotSent(result.code)
            is WriteResult.Refused -> FileReportOutcome.NotSent(null)
            WriteResult.NotAllowed, WriteResult.NothingToWrite -> FileReportOutcome.NotSent(null)
        }
    }

    companion object {
        /**
         * The offline action id proposal P71 asks web to list (`files.report`). Today the rulebook does not list it, so
         * `offlineAvailability` answers `onlineOnly` for it, the rulebook's own default.
         */
        const val ACTION_ID = "files.report"

        /** The field web's rules require as `request.time` (the server's save time). */
        const val CREATED_AT = "createdAt"

        /** [FileReportOutcome.NotSent]'s code when the reference names no Storage object (iOS `FileReportError.notAFile`). */
        const val NOT_A_FILE = "not_a_file"
    }
}
