package us.projectplanner.android.data

import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.documentInstantMs
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.parseTimesheetRevisionDocId
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.signedTimesheetActions
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetExportEmailData
import us.projectplanner.android.rulebook.timesheetExportEmailRetry
import us.projectplanner.android.rulebook.timesheetExportFileName
import us.projectplanner.android.rulebook.timesheetExportIsRebuilt
import us.projectplanner.android.rulebook.timesheetExportPayRefusal
import us.projectplanner.android.rulebook.timesheetExportPayWait
import us.projectplanner.android.rulebook.timesheetExportRecipientCheck
import us.projectplanner.android.rulebook.timesheetExportRunGroups
import us.projectplanner.android.rulebook.timesheetExportSkipLines
import us.projectplanner.android.rulebook.timesheetExportSkipReason
import us.projectplanner.android.rulebook.timesheetExportStampDecision
import us.projectplanner.android.rulebook.timesheetExportStoragePath
import us.projectplanner.android.rulebook.timesheetExportSummaryMessage
import us.projectplanner.android.rulebook.timesheetExportTaxNumbersUnreadText
import us.projectplanner.android.rulebook.timesheetExportWriteFields
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetPersonSigned
import us.projectplanner.android.rulebook.timesheetRevisionDocId
import us.projectplanner.android.rulebook.timesheetSelfSignedAll
import us.projectplanner.android.rulebook.timesheetSignedSnapshot
import us.projectplanner.android.rulebook.timesheetSnapshotReady
import us.projectplanner.android.rulebook.timesheetSnapshotStep
import us.projectplanner.android.rulebook.valueOrNull

/** One sheet to export or download: a row of User timesheets ([SheetRow]). */
data class ExportSheet(val documentId: String, val personId: String, val personName: String, val startDayKey: String, val endDayKey: String)

/**
 * The app's own sentences (its strings file). Where the rulebook has the words, they are the rulebook's and not here.
 * Those with a name or a reason take it as an argument.
 */
class TimesheetExportWords(
    /** "Couldn't load the rules — try again". */
    val rules: String,
    /** iOS `TimesheetDraftStore.periodReadFailedMessage`. */
    val readFailed: String,
    /**
     * Someone whose pay could not be read (iOS `PrivatePayOverlayReadiness.exportSkippedMessage`). The rulebook's
     * `TIMESHEET_EXPORT_PAY_UNKNOWN_MESSAGE` names a Retry button that only web has (P654).
     */
    val payUnknown: String,
    /** The same on Download PDF, in place of `timesheetExportPayRefusal`'s words (P654). */
    val payUnread: (name: String) -> String,
    /** iOS "Couldn't export {name}'s timesheet: {reason}". Only when it is certain that nothing was written. */
    val stampFailed: (name: String, reason: String) -> String,
    /** Stamps that were sent without an answer: nobody can say whether they are exported. */
    val unconfirmed: String,
    /** Someone's sheet was exported before, when [unconfirmed] stands in place of the rulebook's summary, which names them. */
    val exportedAlready: String,
    /** iOS "the PDF could not be drawn", inside "{name} (…)". */
    val pdfFailed: String,
    /** iOS "Couldn't build the PDF for {name} (…)." on Download PDF. */
    val downloadFailed: (name: String) -> String,
    /** iOS `AppEmailClient.message` for each answer that is not a send; they follow "the email (". */
    val emailUnconfirmed: String,
    val emailStillSending: String,
    val emailNoConnection: String,
    val emailNotSignedIn: String,
    val emailNotConfigured: String,
    /** iOS: an old export with no signed copy whose person is no longer in the organisation. */
    val personGone: String,
)

/** What pressing "Email and export" came to. */
sealed interface ExportOutcome {
    /** Nothing was exported: why, in one sentence. */
    data class Stopped(val message: String) : ExportOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was exported. */
    data object RulesUnavailable : ExportOutcome

    /** An export is already running: this press did nothing. */
    data object AlreadyRunning : ExportOutcome

    /**
     * The run ended. [message] is `timesheetExportSummaryMessage`, null when the rulebook gave none after sheets were
     * stamped (the screen then says how many were exported). [left] names who was left out and why.
     */
    data class Done(
        val message: String?,
        val left: List<String>,
        val stamped: Int,
        /** Every sheet was stamped or left out by the rules, and each stamped one went in an email that was confirmed. */
        val allSent: Boolean,
        /** A sheet could not be stamped as exported, or nobody can say whether it was. Says nothing about the emails. */
        val stampFailed: Boolean = false,
    ) : ExportOutcome
}

/** What Download PDF came to. */
sealed interface ExportDownload {
    class Ready(
        val fileName: String, val bytes: ByteArray,
        /** The tax numbers were asked for and could not be read (`timesheetExportTaxNumbersUnreadText`): said beside the PDF. */
        val note: String? = null,
    ) : ExportDownload

    /** An old export with no signed copy: `TIMESHEET_EXPORT_REBUILT_CONFIRM` is asked first. */
    data class ConfirmRebuild(val message: String) : ExportDownload
    data class Stopped(val message: String) : ExportDownload
    data object RulesUnavailable : ExportDownload
}

/**
 * "Email and export N timesheets" and Download PDF (parity A66, RULEBOOK §8 1.142.0; iOS
 * `OperativeTimesheetsView.exportSignedTimesheets` and `TimesheetExportHelper.deliver`, web `runTimesheetExport`). Online
 * only, one export at a time.
 *
 * 1. Nothing is written until every sheet has been prepared: the exporter's own sign-in email
 *    (`timesheetExportRecipientCheck`), everyone's pay (`timesheetExportPayWait`), then each sheet read fresh from the
 *    server and asked the rules ([check]). Someone whose inputs are missing, or whose sheet the rules hold back, is named and
 *    left out; a rule without an answer stops the whole export.
 * 2. Each prepared sheet is stamped in its own transaction. It reads the sheet again and asks the same rules of that copy, so
 *    a sheet that changed meanwhile is stamped with the signed copy of how it stands now, or left out in the rulebook's words;
 *    figures from the older copy are never written. `timesheetExportStampDecision` decides last. Only the signed copy and the
 *    export fields are written (`timesheetExportWriteFields`, `writeMetadataFields`). A failed stamp stops the rest; the
 *    sheets already stamped are still sent. When the server's answer is lost, the stamp may be saved all the same: this
 *    export's own stamp, found by the transaction's next run, by a look at the server or by the next press ([Doubt]), counts
 *    as exported by it, so its PDF, backup copy and email follow, once. One that nobody can confirm is said to be so, and the
 *    others go on. "Not exported" is said only when it is certain.
 * 3. Then, for each pay run (`timesheetExportRunGroups`): the PDFs, their backup copies (`timesheetExportStoragePath`) and one
 *    email (`timesheetExportEmailData`) with one request id, tried once more when `timesheetExportEmailRetry` says so. An email that was not
 *    confirmed is reported as not sent, never as sent.
 *
 * From the first stamp on the run finishes even if the screen closes ([NonCancellable]): a stamped sheet is always sent. If
 * the app itself is closed on the way, [UnfinishedExports] still holds the run, and the page says so when it opens again.
 */
class TimesheetExporter(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val reader: DocumentReader,
    private val uploader: StorageUploader,
    private val links: FileLinks,
    private val email: TimesheetExportEmailTransport,
    private val pdf: TimesheetPdfMaker,
    /** A private folder for a PDF while its backup copy uploads; each file is deleted straight after. */
    private val folder: () -> File,
    private val unfinished: UnfinishedExports,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newRequestId: () -> String = { java.util.UUID.randomUUID().toString() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val pages = TimesheetExportPages(engine, reader)
    private val running = AtomicBoolean(false)

    /** A stamp that was sent at [at] without an answer: nobody has its PDF yet, whether or not it was saved. */
    private class Doubt(val uid: String, val at: Long, val row: ExportSheet)

    /** By the sheet's path, until the stamp is found saved or its sheet is stamped again. */
    private val doubts = ConcurrentHashMap<String, Doubt>()

    /** Whether the button may be pressed (`offlineAvailability('timesheets.export')`: online only). */
    suspend fun mayStart(online: Boolean): ActionGate = gate.gate(ACTION, online)

    /** Ends a run before anything is stamped, with what it came to. */
    private class Stop(val outcome: ExportOutcome) : Exception()

    private fun stop(message: String): Nothing = throw Stop(ExportOutcome.Stopped(message))
    private fun rulesGone(): Nothing = throw Stop(ExportOutcome.RulesUnavailable)

    /** One person's sheet ready to stamp: everything that does not depend on the sheet itself. */
    private class Prepared(
        val row: ExportSheet,
        val person: ExportPerson,
        val exporterName: String,
        val linesInput: JsonObject,
        /** `timesheetPayrollLines`: today's, which the comparison with what was signed is asked of. */
        val lines: JsonArray,
        val policyState: JsonObject,
        val selfSigned: Boolean,
        /** The next version's document id (REV N+1), or null when there can be none. */
        val nextId: String?,
        val earlier: List<Pair<String, JsonObject>>,
        val taxIds: PdfTaxIds?,
        /** Their name, with the pay run when the export holds several. */
        val label: String,
    )

    /** What the rules say about one copy of a sheet. */
    private sealed interface Checked {
        /** [signed] is `timesheetSignedSnapshot`'s `{ override, timestampFields, unchanged, signedCopy }`, [lines] the sheet's as they were signed ([linesAsSigned]). */
        class Ready(val stored: JsonObject, val sheet: JsonObject, val signed: JsonObject, val lines: JsonArray) : Checked

        /** Stamped by this app's own export, whose answer was lost. */
        class Mine(val stored: JsonObject, val sheet: JsonObject, val lines: JsonArray) : Checked
        data object AlreadyExported : Checked
        data object NotSigned : Checked

        /** The sheet is not there any more. */
        data object Missing : Checked

        /** `timesheetLoadedSheet`'s `datesUnread`: a day on the sheet is on no calendar, so it has no figures (1.190.0). */
        data object DatesUnread : Checked

        /** `timesheetExportSkipReason`. */
        data class Held(val reason: String) : Checked
    }

    /** One exported sheet and what its PDF is drawn from. */
    private class Stamped(
        val row: ExportSheet,
        val label: String,
        /** Null: they left the organisation since (only a sheet of an earlier press). */
        val person: ExportPerson?,
        /** The sheet's lines as they were signed ([Checked]); none for a sheet of an earlier press, drawn from its signed copy alone. */
        val lines: JsonArray,
        val taxIds: PdfTaxIds?,
        val earlier: List<Pair<String, JsonObject>>,
        val stored: JsonObject,
        /** With the signed copy it carries. */
        val sheet: JsonObject,
    ) {
        val name get() = person?.name ?: row.personName
    }

    private fun Prepared.stamped(checked: Checked.Ready) =
        Stamped(row, label, person, checked.lines, taxIds, earlier, checked.stored, JsonObject(checked.sheet + (OVERRIDE_FIELD to checked.signed.getValue("signedCopy"))))

    /** As the server has it: the copy it was stamped with. */
    private fun Prepared.stamped(checked: Checked.Mine) = Stamped(row, label, person, checked.lines, taxIds, earlier, checked.stored, checked.sheet)

    /** Who was left out, as the messages name them. */
    private class LeftOut {
        val exportedAlready = mutableListOf<String>()
        val reasons = mutableListOf<Pair<String, String>>()
        val messages = LinkedHashMap<String, MutableList<String>>()
        fun say(message: String, name: String) { messages.getOrPut(message) { mutableListOf() } += name }
    }

    suspend fun export(
        session: Session, sheets: List<ExportSheet>, includeTaxIds: Boolean, source: TimesheetExportSource, words: TimesheetExportWords,
    ): ExportOutcome {
        if (!running.compareAndSet(false, true)) return ExportOutcome.AlreadyRunning
        return try {
            val left = LeftOut()
            checkGate()
            val recipient = recipient(session)
            val ready = prepare(session, sheets, includeTaxIds, source, words, left)
            // Once more, straight before anything is written.
            checkGate()
            withContext(NonCancellable) { stampAndSend(session, recipient, ready, words, left) }
        } catch (e: Stop) {
            e.outcome
        } finally {
            running.set(false)
        }
    }

    private suspend fun checkGate() {
        when (val g = mayStart(online.value)) {
            is ActionGate.Disabled -> stop(g.message)
            ActionGate.RulesUnavailable -> rulesGone()
            ActionGate.Enabled -> Unit
        }
    }

    /** The exporter's own sign-in address: the only one the email may go to. Without one nothing is exported. */
    private suspend fun recipient(session: Session): String {
        val check = engine.timesheetExportRecipientCheck(session.email, session.email) ?: rulesGone()
        return if (check.flag("allowed") == true) check.text("recipient") ?: rulesGone() else stop(check.text("message") ?: rulesGone())
    }

    // MARK: - 1. Prepare: nothing is written here

    private class Work(val inputs: ExportInputs.Ready, val prepared: List<Prepared>, val resumed: List<Stamped>)

    private suspend fun prepare(
        session: Session, listed: List<ExportSheet>, includeTaxIds: Boolean, source: TimesheetExportSource, words: TimesheetExportWords, left: LeftOut,
    ): Work {
        val found = foundSaved(session)
        val sheets = listed.filter { row -> found.none { (doubt, _) -> doubt.row.documentId == row.documentId } }
        val runs = runNames(sheets + found.map { (doubt, _) -> doubt.row })
        val inputs = when (val read = source.read(sheets.map { it.personId } + found.map { (doubt, _) -> doubt.row.personId }, labour = true)) {
            is ExportInputs.Ready -> read
            ExportInputs.RulesUnavailable -> rulesGone()
            ExportInputs.NotLoaded -> stop(notLoaded())
        }
        val pay = sheets.map { inputs.people[it.personId]?.pay ?: ExportPayStatus.FAILED }
        val wait = engine.timesheetExportPayWait(pay) ?: rulesGone()
        if (wait.flag("wait") ?: rulesGone()) stop(wait.text("message") ?: rulesGone())
        val policyState = engine.parsePayrollTimePolicyState(inputs.organization, session.timeZone) ?: rulesGone()
        val exporter = engine.personSignatureName(session.user)?.ifBlank { null } ?: session.uid
        val prepared = sheets.mapNotNull { row ->
            val person = inputs.people[row.personId]
            if (person == null || person.pay != ExportPayStatus.READY) {
                left.say(words.payUnknown, person?.name ?: row.personName)
                null
            } else {
                prepareOne(session, row, person, inputs, policyState, exporter, runs[row.documentId], includeTaxIds, words, left)
            }
        }
        return Work(inputs, prepared, found.map { (doubt, stored) -> resume(session, doubt, stored, inputs, runs[doubt.row.documentId], includeTaxIds, words) })
    }

    /** By document, its pay run (`timesheetExportRunGroups`), when [rows] are of several: web then puts it after each name. */
    private suspend fun runNames(rows: List<ExportSheet>): Map<String, String> {
        val groups = engine.timesheetExportRunGroups(JsonArray(rows.map(::runOf)))?.map { it as? JsonObject ?: rulesGone() } ?: rulesGone()
        if (groups.size < 2) return emptyMap()
        return groups.flatMap { group ->
            val period = group.text("periodText") ?: rulesGone()
            (group["indexes"] as? JsonArray ?: rulesGone()).map { (rows.getOrNull((it as? JsonPrimitive)?.intOrNull ?: -1) ?: rulesGone()).documentId to period }
        }.toMap()
    }

    private fun labelled(name: String, run: String?) = if (run == null) name else "$name ($run)"

    /**
     * The sheets an earlier press stamped without hearing so: the server has that very stamp now. They have left Signed off
     * by then, so they are looked for here, not among the page's rows. One that cannot be read now stays in doubt for the
     * next press; the others go on.
     */
    private suspend fun foundSaved(session: Session): List<Pair<Doubt, JsonObject>> =
        doubts.entries.filter { (path, doubt) -> doubt.uid == session.uid && path == path(session, doubt.row.documentId) }.mapNotNull { (_, doubt) ->
            val read = reader.serverThenCache(path(session, doubt.row.documentId)) as? DocumentRead.Found
            val stored = read?.takeIf { !it.fromCache }?.let { FirestoreJson.of(it.data) as? JsonObject } ?: return@mapNotNull null
            (doubt to stored).takeIf { (exportedAt(stored) ?: rulesGone()).value == doubt.at }
        }

    /** What such a sheet's PDF is drawn from: its signed copy, as Download PDF draws it. */
    private suspend fun resume(
        session: Session, doubt: Doubt, stored: JsonObject, inputs: ExportInputs.Ready, run: String?, includeTaxIds: Boolean, words: TimesheetExportWords,
    ): Stamped {
        val row = doubt.row
        val person = inputs.people[row.personId]
        val sheet = engine.timesheetLoadedSheet(stored, row.documentId, session.timeZone, person?.ownerUserIds.orEmpty(), nowMs()) ?: rulesGone()
        val earlier = pages.earlier(session, row.documentId) ?: stop(words.readFailed)
        val taxIds = person?.let { (pages.taxIds(session, inputs.viewerRole, it.id, it.inputs.person, includeTaxIds) ?: rulesGone()) }
        return Stamped(row, labelled(person?.name ?: row.personName, run), person, JsonArray(emptyList()), taxIds, earlier, stored, sheet)
    }

    /** The server's copy of [row]; null when it is gone. */
    private suspend fun stored(session: Session, row: ExportSheet, words: TimesheetExportWords): JsonObject? =
        when (val read = reader.serverThenCache(path(session, row.documentId))) {
            is DocumentRead.Found -> if (read.fromCache) stop(words.readFailed) else FirestoreJson.of(read.data) as? JsonObject ?: stop(words.readFailed)
            DocumentRead.Missing -> null
            is DocumentRead.Failed -> stop(words.readFailed)
        }

    /** When the sheet in [stored] was exported, to the millisecond ([Doubt.at]): the read sheet's own time has lost them. Null: no answer. */
    private suspend fun exportedAt(stored: JsonObject): Answered<Long>? = engine.documentInstantMs(stored["exportedAt"] ?: JsonNull)

    private suspend fun notLoaded(): String =
        engine.timesheetSnapshotReady(bookingsLoaded = false, bookingsFailed = false, payProfileLoaded = true, rateHistoryLoaded = true)
            ?.text("message") ?: rulesGone()

    /** One sheet's inputs, with its copy on the server asked the rules once; null when it is left out (named in [left]). */
    private suspend fun prepareOne(
        session: Session, row: ExportSheet, person: ExportPerson, inputs: ExportInputs.Ready, policyState: JsonObject, exporter: String,
        run: String?, includeTaxIds: Boolean, words: TimesheetExportWords, left: LeftOut,
    ): Prepared? {
        val labour = person.inputs
        val ready = engine.timesheetSnapshotReady(
            bookingsLoaded = labour.bookingsLoaded && labour.bookingsFromServer,
            bookingsFailed = labour.bookingsFailed,
            payProfileLoaded = labour.payProfileLoaded,
            rateHistoryLoaded = labour.rateHistoryLoaded,
        ) ?: rulesGone()
        if (ready.flag("ready") != true) {
            left.say(ready.text("message") ?: rulesGone(), person.name)
            return null
        }
        val stored = stored(session, row, words)
        val linesInput = OwnTimesheetLabour(engine, session.timeZone).linesInput(labour, policyState, row.startDayKey, row.endDayKey)
        val worked = engine.timesheetPayrollLines(linesInput) ?: rulesGone()
        if (worked.flag("calculationFailed") != false) {
            left.say(engine.textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: rulesGone(), person.name)
            return null
        }
        val taxIds = (pages.taxIds(session, inputs.viewerRole, person.id, labour.person, includeTaxIds) ?: rulesGone())
        val ref = engine.parseTimesheetRevisionDocId(row.documentId) ?: rulesGone()
        val revision = (ref["revision"] as? JsonPrimitive)?.intOrNull ?: rulesGone()
        val nextId = engine.timesheetRevisionDocId(ref.text("baseDocumentId") ?: rulesGone(), revision + 1) ?: rulesGone()
        val prepared = Prepared(
            row, person, exporter, linesInput,
            lines = worked["lines"] as? JsonArray ?: rulesGone(),
            policyState = policyState,
            selfSigned = engine.timesheetSelfSignedAll(listOf(labour.person))?.single() ?: rulesGone(),
            nextId = nextId.ifBlank { null },
            earlier = pages.earlier(session, row.documentId) ?: stop(words.readFailed),
            taxIds = taxIds,
            label = labelled(person.name, run),
        )
        val checked = check(session, prepared, stored, nowMs()) ?: rulesGone()
        // Saved in the moment since [foundSaved] looked: the transaction finds it too.
        if (checked is Checked.Ready || checked is Checked.Mine) return prepared
        leaveOut(checked, prepared, words, left)
        return null
    }

    /**
     * What the rules say about the copy of the sheet in [stored]: read (`timesheetLoadedSheet`), not exported yet, signed
     * (`timesheetPersonSigned`), still what was signed against the live bookings and pay (`signedTimesheetChangeForPeriod`,
     * `signedTimesheetActions.mayExport`, `timesheetExportSkipReason`), and its signed copy (`timesheetSnapshotStep`,
     * `timesheetSignedSnapshot`). An export time of this very press ([at], saved by this person), or of an earlier press that
     * heard no answer, is this app's own stamp. Null: a rule did not answer.
     */
    private suspend fun check(session: Session, p: Prepared, stored: JsonObject?, at: Long): Checked? {
        if (stored == null) return Checked.Missing
        val sheet = engine.timesheetLoadedSheet(stored, p.row.documentId, session.timeZone, p.person.ownerUserIds, at) ?: return null
        val exportedAtStored = (sheet["exportedAtStored"] as? JsonPrimitive)?.booleanOrNull ?: return null
        val lines = engine.linesAsSigned(p.person.inputs, p.lines, sheet) ?: return null
        if (exportedAtStored) {
            val exportedAt = (exportedAt(stored) ?: return null).value
            // Not `updatedBy` for an earlier press: anyone may have saved the sheet since.
            val mine = exportedAt == at && stored.text("updatedBy") == session.uid ||
                doubts[path(session, p.row.documentId)]?.let { it.uid == session.uid && it.at == exportedAt } == true
            return if (mine) Checked.Mine(stored, sheet, lines) else Checked.AlreadyExported
        }
        if (!(engine.timesheetPersonSigned(sheet) ?: return null)) return Checked.NotSigned
        if (sheet.flag("datesUnread") == true) return Checked.DatesUnread
        val change = engine.signedTimesheetChangeForPeriod(JsonObject(p.linesInput + mapOf(
            "sheet" to sheet,
            "liveLoaded" to JsonPrimitive(true),
            "payLoaded" to JsonPrimitive(true),
            "selfSigned" to JsonPrimitive(p.selfSigned),
            "exportedAtStored" to JsonPrimitive(false),
        ))) ?: return null
        val actions = engine.signedTimesheetActions(change) ?: return null
        if (!actions.mayExport) return Checked.Held(engine.timesheetExportSkipReason(change, sheet) ?: return null)

        val step = engine.timesheetSnapshotStep(sheet, SNAPSHOT_SAVE, bookingsReopened = false, selfSigned = p.selfSigned) ?: return null
        val signed = engine.timesheetSignedSnapshot(JsonObject(mapOf(
            "sheet" to sheet,
            "lines" to if (step.collectLines) lines else JsonArray(emptyList()),
            "approver" to JsonObject(mapOf("userId" to JsonPrimitive(session.uid), "name" to JsonPrimitive(p.exporterName))),
            "person" to JsonObject(mapOf("id" to JsonPrimitive(p.person.id), "name" to JsonPrimitive(p.person.name))),
            "approvedAtMs" to JsonPrimitive(at),
            "selfSigned" to JsonPrimitive(p.selfSigned),
            "policyState" to p.policyState,
            "timeZone" to JsonPrimitive(session.timeZone),
            "exportedAtStored" to JsonPrimitive(false),
            "rebuildSnapshot" to JsonPrimitive(step.rebuildSnapshot),
            "refreshSignedMoney" to JsonPrimitive(step.refreshSignedMoney),
        ))) ?: return null
        // The rule's own null: the sheet is not signed by everyone who must sign it.
        if (signed is JsonNull) return Checked.NotSigned
        val copy = signed as? JsonObject ?: return null
        if (copy["override"] !is JsonObject || copy["signedCopy"] !is JsonObject || copy.flag("unchanged") == null) return null
        return Checked.Ready(stored, sheet, copy, lines)
    }

    private fun leaveOut(checked: Checked, p: Prepared, words: TimesheetExportWords, left: LeftOut) {
        when (checked) {
            Checked.AlreadyExported -> left.exportedAlready += p.label
            is Checked.Held -> left.reasons += p.person.name to checked.reason
            // 1.190.0, point 10: named with the rulebook's own reason.
            Checked.NotSigned -> left.reasons += p.label to "notSigned"
            Checked.Missing -> left.reasons += p.label to "missing"
            Checked.DatesUnread -> left.say(words.payUnknown, p.label)
            is Checked.Ready, is Checked.Mine -> Unit
        }
    }

    // MARK: - 2. Stamp

    /** What the runs of one sheet's transaction came to so far (Firestore runs it again when the answer is lost). */
    private class Runs {
        @Volatile var started = 0

        /** Runs that handed the stamp to the server. */
        @Volatile var sent = 0
    }

    private suspend fun stampAndSend(
        session: Session, recipient: String, work: Work, words: TimesheetExportWords, left: LeftOut,
    ): ExportOutcome {
        val owner = UnfinishedExports.owner(session)
        val everyone = work.resumed.map { it.label } + work.prepared.map { it.label }
        if (everyone.isNotEmpty()) withContext(io) { unfinished.start(owner, everyone) }
        val at = nowMs()
        val stamped = work.resumed.toMutableList()
        val unconfirmed = mutableListOf<String>()
        var stopped: String? = null
        for (p in work.prepared) {
            val runs = Runs()
            val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { stamp(session, p, at, runs) }
            if (result is TransactionResult.Committed) {
                when (val checked = result.value) {
                    is Checked.Ready -> stamped += p.stamped(checked)
                    is Checked.Mine -> stamped += p.stamped(checked)
                    else -> leaveOut(checked, p, words, left)
                }
                continue
            }
            val refused = result is TransactionResult.Failed && result.code in REFUSED
            if (runs.sent == 0 || runs.started == 1 && refused) {
                // Never sent, or sent once and turned down: nothing was written. The rest stop, as on iOS and web.
                stopped = words.stampFailed(p.label, (result as? TransactionResult.Failed)?.message ?: words.rules)
                break
            }
            doubts[path(session, p.row.documentId)] = Doubt(session.uid, at, p.row)
            val mine = savedAfterAll(session, p, at)
            if (mine != null) stamped += p.stamped(mine) else unconfirmed += p.label
        }
        // Their PDFs go out now, or the summary says why not: never a second time.
        stamped.forEach { doubts.remove(path(session, it.row.documentId)) }
        val delivery = if (stamped.isEmpty()) Delivery() else deliver(session, recipient, work.inputs, stamped, words)
        return outcome(recipient, stamped, unconfirmed, stopped, delivery, left, words).also { withContext(io) { unfinished.end(owner) } }
    }

    /** The answer was lost: the sheet as the server has it, when it carries this press's own stamp. */
    private suspend fun savedAfterAll(session: Session, p: Prepared, at: Long): Checked.Mine? {
        val read = reader.serverThenCache(path(session, p.row.documentId)) as? DocumentRead.Found
        val stored = read?.takeIf { !it.fromCache }?.let { FirestoreJson.of(it.data) as? JsonObject } ?: return null
        return check(session, p, stored, at) as? Checked.Mine
    }

    /** One sheet, read again and asked the rules again ([check]); `timesheetExportStampDecision` decides the stamp. */
    private suspend fun TransactionWriter.stamp(session: Session, p: Prepared, at: Long, runs: Runs): Checked {
        runs.started++
        val path = path(session, p.row.documentId)
        val stored = read(path)
        val next = p.nextId?.let { read(path(session, it)) }
        val checked = check(session, p, stored, at) ?: noAnswer()
        if (checked !is Checked.Ready) return checked
        val override = checked.signed["override"] as? JsonObject ?: noAnswer()
        val decision = engine.timesheetExportStampDecision(JsonObject(mapOf(
            "stored" to checked.stored,
            "nextVersionExists" to JsonPrimitive(next != null),
            "weeklyReportOverride" to override,
            "sheetDocId" to JsonPrimitive(p.row.documentId),
        ))) ?: noAnswer()
        when (decision) {
            "stamped" -> Unit
            // Exported meanwhile, or a newer version of the sheet took over (iOS and web count both as already exported).
            "already-exported", "superseded" -> return Checked.AlreadyExported
            "late-extras-waiting" -> return Checked.Held("lateExtras")
            "missing" -> return Checked.Missing
            else -> noAnswer()
        }
        val fields = engine.timesheetExportWriteFields(at) ?: noAnswer()
        val set = fields["set"] as? JsonObject ?: noAnswer()
        val times = fields["timestampFields"] as? JsonArray ?: noAnswer()
        // `unchanged`: the stored signed copy stays as it is, so only the export fields are written.
        val keep = checked.signed.flag("unchanged") ?: noAnswer()
        val copyTimes = (checked.signed["timestampFields"] as? JsonArray ?: noAnswer()).map { field ->
            JsonPrimitive("$OVERRIDE_FIELD.${(field as? JsonPrimitive)?.takeIf { it.isString }?.content ?: noAnswer()}")
        }
        val plan = JsonObject(mapOf(
            "update" to if (keep) set else JsonObject(set + (OVERRIDE_FIELD to override)),
            "timestampFields" to if (keep) times else JsonArray(times + copyTimes),
            "deleteKeys" to JsonArray(emptyList()),
            "serverTimestampFields" to (fields["serverTimestampFields"] ?: noAnswer()),
        ))
        val write = SavePlanWrite.from(plan, { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
        runs.sent++
        update(path, write.write, withMetadata = true, tokens = write.tokens, serverTimeFields = write.serverTimeFields)
        return checked
    }

    // MARK: - 3. PDFs, backup copies and the emails

    private class Delivery {
        /** "{name} (reason)" of each PDF that could not be made. */
        val notSent = mutableListOf<String>()
        val backupSkipped = mutableListOf<String>()

        /** Storage gave no answer for one backup copy: the rest are not waited for, so the email goes soon. */
        var backupGaveUp = false
        val runs = mutableListOf<JsonObject>()

        /** The whole delivery could not start: no answer about the pay runs. */
        var problem: String? = null
        val allSent get() = problem == null && notSent.isEmpty() && runs.isNotEmpty() && runs.all { it.flag("sent") == true }
    }

    private class Built(val fileName: String, val bytes: ByteArray, val url: String?)

    private suspend fun deliver(
        session: Session, recipient: String, inputs: ExportInputs.Ready, stamped: List<Stamped>, words: TimesheetExportWords,
    ): Delivery {
        val delivery = Delivery()
        val groups = engine.timesheetExportRunGroups(JsonArray(stamped.map { runOf(it.row) }))?.map { it as? JsonObject }
        val indexes = groups?.map { group -> (group?.get("indexes") as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.intOrNull } }
        // Every stamped sheet must be in a pay run, once: otherwise nobody can say which were sent.
        if (groups == null || indexes == null || indexes.flatten().sortedBy { it ?: -1 } != stamped.indices.toList()) {
            delivery.problem = words.rules
            return delivery
        }
        for ((i, group) in groups.withIndex()) {
            val period = group?.text("periodText")
            val stamp = group?.text("paymentRunStamp")
            val rows = indexes[i].map { stamped[it!!] }
            if (period == null || stamp == null) {
                delivery.runs += run(period.orEmpty(), false, rows.size, words.rules)
                continue
            }
            try {
                val built = rows.map { build(session, inputs, it, stamp, words, delivery) }
                sendRun(session, recipient, period, stamp, built, words)?.let(delivery.runs::add)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Stamped, and something broke on the way out: never said to be sent.
                delivery.runs += run(period, false, rows.size, words.emailUnconfirmed)
            }
        }
        return delivery
    }

    private fun runOf(row: ExportSheet) =
        JsonObject(mapOf("startDayKey" to JsonPrimitive(row.startDayKey), "endDayKey" to JsonPrimitive(row.endDayKey)))

    private fun run(period: String, sent: Boolean, count: Int, reason: String?) = JsonObject(mapOf(
        "run" to JsonPrimitive(period),
        "sent" to JsonPrimitive(sent),
        "count" to JsonPrimitive(count),
        "reason" to (reason?.let(::JsonPrimitive) ?: JsonNull),
    ))

    /** One stamped sheet's PDF and its backup copy; null when the PDF could not be made (named in [delivery]). */
    private suspend fun build(
        session: Session, inputs: ExportInputs.Ready, stamped: Stamped, stamp: String, words: TimesheetExportWords, delivery: Delivery,
    ): Built? {
        val row = stamped.row
        val name = stamped.name
        val fileName = engine.timesheetExportFileName(name, stamp)
        val document = pages.document(session, ExportPage(
            documentId = row.documentId,
            sheet = stamped.sheet,
            startDayKey = row.startDayKey,
            endDayKey = row.endDayKey,
            personName = name,
            inputs = stamped.person?.inputs,
            organization = inputs.organization,
            currency = inputs.currency,
            lines = stamped.lines,
            taxIds = stamped.taxIds?.ids,
            versions = stamped.earlier + (row.documentId to stamped.stored),
            generatedAtMs = nowMs(),
        ))
        if (fileName == null || document == null) { delivery.notSent += "${stamped.label} (${words.rules})"; return null }
        val bytes = drawn(document)
        if (bytes == null) { delivery.notSent += "${stamped.label} (${words.pdfFailed})"; return null }
        val url = if (delivery.backupGaveUp) null else backup(session, fileName, bytes, delivery)
        if (url == null) delivery.backupSkipped += stamped.label
        return Built(fileName, bytes, url)
    }

    private suspend fun drawn(document: JsonObject): ByteArray? = try {
        pdf.draw(document)?.takeIf { it.isNotEmpty() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private var lastStampSeconds = 0L

    /** The backup copy in Storage and its download link; null when either could not be had in time (the email still goes). */
    private suspend fun backup(session: Session, fileName: String, bytes: ByteArray, delivery: Delivery): String? {
        // Two people can have the same name: each file has its own second, so one never takes the other's place.
        lastStampSeconds = maxOf(lastStampSeconds + 1, nowMs() / 1000)
        val seconds = lastStampSeconds
        val file = File(folder(), "export-$seconds.pdf")
        return try {
            withContext(io) { file.parentFile?.mkdirs(); file.writeBytes(bytes) }
            var answered = false
            withTimeoutOrNull(BACKUP_WAIT_MS) {
                val outcome = uploader.upload(BACKUP_KIND, UploadSource(file, fileName, "application/pdf", photo = false), pathFor = {
                    engine.timesheetExportStoragePath(session.organizationId, fileName, seconds, session.uid)
                })
                (outcome as? UploadOutcome.Uploaded)?.let { links.downloadUrl(it.path) }?.ifBlank { null }.also { answered = true }
            }.also { delivery.backupGaveUp = !answered }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            file.delete()
        }
    }

    /** One pay run's email; null when none of its PDFs could be made (each is already named). */
    private suspend fun sendRun(
        session: Session, recipient: String, period: String, stamp: String, files: List<Built?>, words: TimesheetExportWords,
    ): JsonObject? {
        val built = files.count { it != null }
        val answer: JsonElement? = engine.timesheetExportEmailData(JsonObject(mapOf(
            "run" to JsonObject(mapOf("periodText" to JsonPrimitive(period), "paymentRunStamp" to JsonPrimitive(stamp))),
            "files" to JsonArray(files.map { file ->
                if (file == null) JsonNull else JsonObject(buildMap {
                    put("fileName", JsonPrimitive(file.fileName))
                    file.url?.let { put("downloadUrl", JsonPrimitive(it)) }
                    put("byteLength", JsonPrimitive(file.bytes.size))
                })
            }),
        )))
        if (answer is JsonNull) return null
        val noRule = run(period, false, built, words.rules)
        val rule = answer as? JsonObject ?: return noRule
        val data = TimesheetExportEmailPayload.data(rule) ?: return noRule
        val attached = when (rule.text("delivery")) {
            "attach" -> {
                val names = (rule["attachmentNames"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { n -> n.isString }?.content } ?: return noRule
                val positions = (rule["fileIndexes"] as? JsonArray)?.map { (it as? JsonPrimitive)?.intOrNull } ?: return noRule
                if (names.size != positions.size) return noRule
                names.zip(positions).map { (name, position) ->
                    TimesheetEmailFile(name ?: return noRule, (position?.let(files::getOrNull) ?: return noRule).bytes)
                }
            }
            "linksOnly" -> emptyList()
            "tooLarge" -> return run(period, false, built, engine.textConstant("TIMESHEET_EXPORT_TOO_LARGE_REASON") ?: words.rules)
            else -> return noRule
        }
        val problem = send(TimesheetExportEmail(session.organizationId, session.uid, recipient, data, attached, newRequestId()), words)
        return run(period, problem == null, built, problem)
    }

    /**
     * Sends [message], once more when `timesheetExportEmailRetry` says so (1.190.0, point 13; iOS `TimesheetExportHelper.deliver`),
     * after the wait it gives: the same words, files and request id, so the function never emails it twice. Null: sent and
     * confirmed; else why not.
     */
    private suspend fun send(message: TimesheetExportEmail, words: TimesheetExportWords): String? {
        val first = email.send(message)
        val retry = if (first is MaterialEmailAnswer.Sent) null else engine.timesheetExportEmailRetry(
            status = when (first) {
                is MaterialEmailAnswer.Refused -> first.status
                MaterialEmailAnswer.StillSending -> 409
                else -> null
            },
            retryAfter = (first as? MaterialEmailAnswer.Refused)?.retryAfter, sends = 1, nowMs = nowMs(),
        )
        val again = retry?.askAgain == true
        if (again) delay(retry!!.waitMs)
        return when (val answer = if (again) email.send(message) else first) {
            // One address: when the provider refused it or nobody was sent to, it did not go.
            is MaterialEmailAnswer.Sent -> if (answer.failed.isEmpty() && (answer.sentCount > 0 || answer.deduped)) null else words.emailUnconfirmed
            is MaterialEmailAnswer.Refused -> answer.reason
            MaterialEmailAnswer.Unconfirmed -> words.emailUnconfirmed
            MaterialEmailAnswer.StillSending -> words.emailStillSending
            // Nothing went this time, but the first try may have: that one is the doubt to tell.
            MaterialEmailAnswer.NoConnection -> if (first is MaterialEmailAnswer.Unconfirmed) words.emailUnconfirmed else words.emailNoConnection
            MaterialEmailAnswer.NotSignedIn -> words.emailNotSignedIn
            MaterialEmailAnswer.NotConfigured -> words.emailNotConfigured
        }
    }

    // MARK: - 4. What is said

    private suspend fun outcome(
        recipient: String, stamped: List<Stamped>, unconfirmed: List<String>, stopped: String?, delivery: Delivery, left: LeftOut, words: TimesheetExportWords,
    ): ExportOutcome {
        fun texts(list: List<String>) = JsonArray(list.map(::JsonPrimitive))
        // With nothing else exported the rulebook's summary would say "Nothing was exported" or "Nothing to export", which
        // nobody knows: the doubt is the message, and what the summary would have added stands under it.
        val onlyDoubt = unconfirmed.isNotEmpty() && stamped.isEmpty()
        if (onlyDoubt) left.exportedAlready.forEach { left.say(words.exportedAlready, it) } else unconfirmed.forEach { left.say(words.unconfirmed, it) }
        val message = if (onlyDoubt) "${words.unconfirmed} (${unconfirmed.joinToString()})" else engine.timesheetExportSummaryMessage(JsonObject(mapOf(
            "stamped" to texts(stamped.map { it.name }),
            "notSent" to texts(delivery.notSent),
            "emailProblem" to (delivery.problem?.let(::JsonPrimitive) ?: JsonNull),
            "recipientEmail" to JsonPrimitive(recipient),
            "sentCount" to JsonPrimitive(0),
            "backupSkipped" to texts(delivery.backupSkipped),
            "skipped" to texts(left.exportedAlready),
            "taxNumbersUnread" to texts(stamped.filter { it.taxIds?.unread == true }.map { it.name }),
            "stampError" to (stopped?.let(::JsonPrimitive) ?: JsonNull),
            "emailRuns" to JsonArray(delivery.runs),
        )))
        if (message == null && stamped.isEmpty()) return ExportOutcome.RulesUnavailable
        val reasons = if (left.reasons.isEmpty()) emptyList() else engine.timesheetExportSkipLines(JsonArray(left.reasons.map { (name, reason) ->
            JsonObject(mapOf("name" to JsonPrimitive(name), "reason" to JsonPrimitive(reason)))
        })) ?: listOf("${words.rules} (${left.reasons.joinToString { it.first }})")
        return ExportOutcome.Done(
            message = message,
            left = listOfNotNull(stopped.takeIf { onlyDoubt }) + reasons + left.messages.map { (said, names) -> "$said (${names.joinToString()})" },
            stamped = stamped.size,
            allSent = stopped == null && unconfirmed.isEmpty() && delivery.allSent,
            stampFailed = stopped != null || unconfirmed.isNotEmpty(),
        )
    }

    // MARK: - Download PDF

    /**
     * An exported sheet's PDF again (iOS `downloadExportedPDF`, web `downloadExportedPdf`): from its stored signed copy,
     * never stamped or priced again. An export from before signed copies were kept (`timesheetExportIsRebuilt`) is rebuilt from
     * today's bookings and rates, after the person says yes ([confirmedRebuild]), and says so on the page. Either way it
     * waits for their pay, as web and the iPhone do (`timesheetExportPayRefusal`), though a signed copy holds its own figures.
     */
    suspend fun download(
        session: Session, row: ExportSheet, includeTaxIds: Boolean, confirmedRebuild: Boolean, source: TimesheetExportSource, words: TimesheetExportWords,
    ): ExportDownload = try {
        downloadOnce(session, row, includeTaxIds, confirmedRebuild, source, words)
    } catch (e: Stop) {
        (e.outcome as? ExportOutcome.Stopped)?.let { ExportDownload.Stopped(it.message) } ?: ExportDownload.RulesUnavailable
    }

    private suspend fun downloadOnce(
        session: Session, row: ExportSheet, includeTaxIds: Boolean, confirmedRebuild: Boolean, source: TimesheetExportSource, words: TimesheetExportWords,
    ): ExportDownload {
        checkGate()
        val at = nowMs()
        val stored = (reader.serverThenCache(path(session, row.documentId)) as? DocumentRead.Found)?.let { FirestoreJson.of(it.data) as? JsonObject }
            ?: stop(words.readFailed)
        val rebuilt = engine.timesheetExportIsRebuilt(stored) ?: rulesGone()
        val inputs = when (val read = source.read(listOf(row.personId), labour = rebuilt)) {
            is ExportInputs.Ready -> read
            ExportInputs.RulesUnavailable -> rulesGone()
            ExportInputs.NotLoaded -> stop(notLoaded())
        }
        val person = inputs.people[row.personId]
        if (person == null && rebuilt) stop(words.personGone)
        person?.let { payRefusal(it, words) }?.let { stop(it) }
        val sheet = engine.timesheetLoadedSheet(stored, row.documentId, session.timeZone, person?.ownerUserIds.orEmpty(), at) ?: rulesGone()
        // Un-exported meanwhile (reopened): there is no exported PDF to give.
        if ((sheet["exportedAtStored"] as? JsonPrimitive)?.booleanOrNull != true) stop(words.readFailed)
        // As web's `sheetPayStatus`: with a day no calendar has on it there are no figures to put on a PDF.
        if (sheet.flag("datesUnread") == true) stop(words.payUnread(person?.name ?: row.personName))
        if (rebuilt && !confirmedRebuild) {
            return ExportDownload.ConfirmRebuild(engine.textConstant("TIMESHEET_EXPORT_REBUILT_CONFIRM") ?: rulesGone())
        }
        val lines = if (rebuilt && person != null) liveLines(session, row, person, inputs, sheet) else JsonArray(emptyList())
        val taxIds = person?.let { (pages.taxIds(session, inputs.viewerRole, it.id, it.inputs.person, includeTaxIds) ?: rulesGone()) }
        val name = person?.name ?: row.personName
        val group = engine.timesheetExportRunGroups(JsonArray(listOf(runOf(row))))?.singleOrNull() as? JsonObject ?: rulesGone()
        val fileName = engine.timesheetExportFileName(name, group.text("paymentRunStamp") ?: rulesGone()) ?: rulesGone()
        val earlier = pages.earlier(session, row.documentId) ?: stop(words.readFailed)
        val document = pages.document(session, ExportPage(
            documentId = row.documentId,
            sheet = sheet,
            startDayKey = row.startDayKey,
            endDayKey = row.endDayKey,
            personName = name,
            inputs = person?.inputs,
            organization = inputs.organization,
            currency = inputs.currency,
            lines = lines,
            taxIds = taxIds?.ids,
            versions = earlier + (row.documentId to stored),
            generatedAtMs = at,
            rebuilt = rebuilt,
        )) ?: rulesGone()
        val note = if (taxIds?.unread == true) engine.timesheetExportTaxNumbersUnreadText(listOf(name)) ?: rulesGone() else null
        return ExportDownload.Ready(fileName, drawn(document) ?: stop(words.downloadFailed(name)), note)
    }

    /** Why [person]'s PDF cannot be made yet, or null: `timesheetExportPayRefusal` decides. */
    private suspend fun payRefusal(person: ExportPerson, words: TimesheetExportWords): String? {
        val refusal = engine.timesheetExportPayRefusal(person.pay, person.name).valueOrNull() ?: rulesGone()
        if (refusal is JsonNull) return null
        val said = (refusal as? JsonPrimitive)?.takeIf { it.isString }?.content ?: rulesGone()
        return if (person.pay == ExportPayStatus.LOADING) said else words.payUnread(person.name)
    }

    /** Today's lines of a [sheet] exported before signed copies were kept, at what was signed ([linesAsSigned]). */
    private suspend fun liveLines(session: Session, row: ExportSheet, person: ExportPerson, inputs: ExportInputs.Ready, sheet: JsonObject): JsonArray {
        val labour = person.inputs
        val ready = engine.timesheetSnapshotReady(
            labour.bookingsLoaded && labour.bookingsFromServer, labour.bookingsFailed, labour.payProfileLoaded, labour.rateHistoryLoaded,
        ) ?: rulesGone()
        if (ready.flag("ready") != true) stop(ready.text("message") ?: rulesGone())
        val policyState = engine.parsePayrollTimePolicyState(inputs.organization, session.timeZone) ?: rulesGone()
        val worked = engine.timesheetPayrollLines(OwnTimesheetLabour(engine, session.timeZone).linesInput(labour, policyState, row.startDayKey, row.endDayKey))
            ?: rulesGone()
        if (worked.flag("calculationFailed") != false) stop(engine.textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: rulesGone())
        return engine.linesAsSigned(labour, worked["lines"] as? JsonArray ?: rulesGone(), sheet) ?: rulesGone()
    }

    private fun path(session: Session, documentId: String) = "organizations/${session.organizationId}/settings/$documentId"

    companion object {
        /** `OFFLINE_ACTIONS`: online only. */
        const val ACTION = "timesheets.export"

        /** `STORED_FILE_KINDS`: a PDF of at most 10 MB. */
        const val BACKUP_KIND = "timesheet_export"

        /** `timesheetSnapshotStep`'s action for a save that signs nothing (web `applyWeeklyReportOverride` before an export). */
        private const val SNAPSHOT_SAVE = "save"
        private const val OVERRIDE_FIELD = "weeklyReportOverride"

        /** One small PDF: longer than this and the email goes without its backup copy. */
        private const val BACKUP_WAIT_MS = 30_000L

        /** Firestore's answers that say the commit was turned down (as [OwnTimesheetSaver]). Any other failure leaves it open. */
        private val REFUSED = setOf(
            "invalid-argument", "not-found", "already-exists", "permission-denied", "failed-precondition", "aborted", "out-of-range", "unimplemented",
        )
    }
}
