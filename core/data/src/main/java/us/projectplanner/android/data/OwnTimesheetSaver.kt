package us.projectplanner.android.data

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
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
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.TIMESHEET_REVISION_DRAFT_REFUSED
import us.projectplanner.android.rulebook.TimesheetSnapshotActions
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.signedTimesheetActions
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetBookingDocuments
import us.projectplanner.android.rulebook.timesheetDocumentSubjectId
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetOwnerSignNext
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetPersonMaySign
import us.projectplanner.android.rulebook.timesheetPersonSigned
import us.projectplanner.android.rulebook.timesheetSavePlan
import us.projectplanner.android.rulebook.timesheetSelfSignedAll
import us.projectplanner.android.rulebook.timesheetSignedLiveLines
import us.projectplanner.android.rulebook.timesheetSignedSnapshot
import us.projectplanner.android.rulebook.timesheetSnapshotReady
import us.projectplanner.android.rulebook.timesheetSnapshotStep

/**
 * The person's own sheet exactly as the Sign Timesheet page showed it: what a signature is asked for. The saver works
 * everything out again from it and from the sheet as the server has it.
 */
data class OwnSignRequest(
    val documentId: String,
    /** The person whose sheet it is: the signed-in person (`users/{uid}`). */
    val personId: String,
    /** Every id the person goes by (`personIdSet`). */
    val ownerUserIds: List<String>,
    /** The pay run, organisation days (`resolveTimesheetPeriod`). */
    val startDayKey: String,
    val endDayKey: String,
    /** The bookings, pay and people the page's figures came from. */
    val inputs: OwnLabourInputs,
    /** `timesheetLoadedSheet` of the sheet the page showed ([OwnSheetSigning]). */
    val shown: JsonObject,
    /** That sheet was stored; false: nothing saved for the pay run yet. */
    val stored: Boolean,
    /** What a missing date reads as in [shown]; the fresh copy is read with the same moment, so the two compare. */
    val readAtMs: Long,
)

/** What pressing the sign button came to. The screen words each one. */
sealed interface SignOutcome {
    data object Signed : SignOutcome

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE` (`approvals.timesheet_signing` is online only). Nothing written. */
    data class Offline(val message: String) : SignOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : SignOutcome

    /** The bookings, pay or people behind the figures are not in yet: `timesheetSnapshotReady`'s words. Nothing written. */
    data class NotLoaded(val message: String) : SignOutcome

    /** The rulebook refused it, in its own words (a draft revision, `timesheetSavePlan`'s `refusal`). Nothing written. */
    data class Refused(val message: String) : SignOutcome

    /** The sheet on the server is not the one the person was looking at. Nothing written. */
    data object Changed : SignOutcome

    /** Already signed, or not this person's sheet to sign. Nothing written. */
    data object NotNow : SignOutcome

    /** A signature is already being saved: this press did nothing. */
    data object AlreadySigning : SignOutcome

    /** The server refused it or it could not be sent; [message] is Firestore's. */
    data class Failed(val message: String) : SignOutcome
}

/**
 * The person signs their own timesheet (parity A65, RULEBOOK §8 1.139.0 P490 / P491; web `handleOperativeSign` then
 * `saveTimesheetDraft`, iOS `MyTimesheetView.markTimesheetSigned` then `saveToCloud`). Online only, one press at a time.
 *
 * Before the write, every input must have loaded (`timesheetSnapshotReady`, and the people): otherwise nothing is
 * signed. Then one Firestore transaction on `settings/{documentId}`, in the iPhone's order:
 *
 * 1. the sheet is read fresh (`timesheetLoadedSheet`; nothing stored reads as the empty sheet). When it is not the sheet
 *    the person was shown, nothing is signed: they look at it again first;
 * 2. a line manager's draft revision is refused (`timesheetRevisionDraftState`), and a sheet already signed that does not
 *    wait for them is left alone (`signedTimesheetChangeForPeriod`, `signedTimesheetActions`);
 * 3. `timesheetOwnerSignNext` puts the signature and the bookings signed on it, from `timesheetPayrollLines`;
 * 4. `timesheetSnapshotStep` and `timesheetSignedSnapshot` build, keep or clear the signed copy;
 * 5. `timesheetSavePlan` says what is written, and it is written as it says ([SavePlanWrite]) with
 *    `writeMetadataFields(uid, 'android')`.
 *
 * Once the server has it, [notices] tells the line manager. Any rule without an answer ends it with nothing written.
 */
class OwnTimesheetSaver(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val notices: TimesheetSubmittedNotices = TimesheetSubmittedNotices.None,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val signing = AtomicBoolean(false)

    private sealed interface Step {
        data class Written(val revision: Int) : Step
        data object Changed : Step
        data object NotNow : Step
        data class Refused(val message: String) : Step
    }

    /** Everything worked out before the sheet is read: nothing here depends on it. */
    private class Prepared(
        val linesInput: JsonObject,
        val policyState: JsonObject,
        val lines: JsonArray,
        val liveLines: JsonArray,
        val liveBookings: JsonArray,
        val selfSigned: Boolean,
        val name: String,
        /** The id the document is filed under (web `timesheetSaveTarget`), else the person's own. */
        val subjectId: String,
        val draftRefused: String,
    )

    suspend fun sign(session: Session, request: OwnSignRequest, signaturePngBase64: String): SignOutcome {
        if (!signing.compareAndSet(false, true)) return SignOutcome.AlreadySigning
        return try {
            signOnce(session, request, signaturePngBase64)
        } finally {
            signing.set(false)
        }
    }

    private suspend fun signOnce(session: Session, request: OwnSignRequest, signature: String): SignOutcome {
        when (val g = gate.gate(TimesheetEntryReviewer.ACTION, online.value)) {
            is ActionGate.Disabled -> return SignOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return SignOutcome.RulesUnavailable
            ActionGate.Enabled -> Unit
        }
        val inputs = request.inputs
        if (signature.isBlank() || request.personId != session.uid || inputs.person.text("id") != session.uid) return SignOutcome.NotNow
        val ready = engine.timesheetSnapshotReady(
            bookingsLoaded = inputs.bookingsLoaded && inputs.bookingsFromServer,
            bookingsFailed = inputs.bookingsFailed,
            payProfileLoaded = inputs.payProfileLoaded,
            rateHistoryLoaded = inputs.rateHistoryLoaded,
        ) ?: return SignOutcome.RulesUnavailable
        if (ready.flag("ready") != true) return SignOutcome.NotLoaded(ready.text("message") ?: return SignOutcome.RulesUnavailable)
        if (inputs.roster.isEmpty()) {
            return SignOutcome.NotLoaded(engine.textConstant("TIMESHEET_PAY_INPUTS_LOADING_MESSAGE") ?: return SignOutcome.RulesUnavailable)
        }
        val policyState = engine.parsePayrollTimePolicyState(inputs.organization, session.timeZone) ?: return SignOutcome.RulesUnavailable
        val linesInput = OwnTimesheetLabour(engine, session.timeZone).linesInput(inputs, policyState, request.startDayKey, request.endDayKey)
        val worked = engine.timesheetPayrollLines(linesInput) ?: return SignOutcome.RulesUnavailable
        if (worked.flag("calculationFailed") != false) {
            return SignOutcome.Refused(engine.textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: return SignOutcome.RulesUnavailable)
        }
        val prepared = prepare(session, request, linesInput, policyState, worked["lines"] as? JsonArray) ?: return SignOutcome.RulesUnavailable
        val at = nowMs()
        val path = "organizations/${session.organizationId}/settings/${request.documentId}"
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { signSheet(session, request, prepared, signature, at, path) }
        return when (result) {
            is TransactionResult.Committed -> when (val step = result.value) {
                is Step.Written -> {
                    notices.submitted(session, SubmittedTimesheet(inputs.person, request.startDayKey, step.revision, at))
                    SignOutcome.Signed
                }
                Step.Changed -> SignOutcome.Changed
                Step.NotNow -> SignOutcome.NotNow
                is Step.Refused -> SignOutcome.Refused(step.message)
            }
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> SignOutcome.RulesUnavailable
            is TransactionResult.Failed -> if (result.code == "unavailable") {
                engine.offlineOnlineOnlyMessage()?.let(SignOutcome::Offline) ?: SignOutcome.RulesUnavailable
            } else {
                SignOutcome.Failed(result.message)
            }
        }
    }

    private suspend fun prepare(
        session: Session, request: OwnSignRequest, linesInput: JsonObject, policyState: JsonObject, lines: JsonArray?,
    ): Prepared? {
        val person = request.inputs.person
        return Prepared(
            linesInput = linesInput,
            policyState = policyState,
            lines = lines ?: return null,
            liveLines = engine.timesheetSignedLiveLines(lines) ?: return null,
            liveBookings = engine.timesheetBookingDocuments(
                linesInput["bookings"] as? JsonArray ?: return null,
                linesInput["managerSiteBookings"] as? JsonArray ?: return null,
                session.timeZone,
            ) ?: return null,
            selfSigned = engine.timesheetSelfSignedAll(listOf(person))?.single() ?: return null,
            name = engine.personSignatureName(person) ?: return null,
            subjectId = engine.timesheetDocumentSubjectId(request.documentId)?.takeIf(String::isNotBlank) ?: request.personId,
            draftRefused = engine.textConstant(TIMESHEET_REVISION_DRAFT_REFUSED) ?: return null,
        )
    }

    private suspend fun TransactionWriter.signSheet(
        session: Session, request: OwnSignRequest, prepared: Prepared, signature: String, at: Long, path: String,
    ): Step {
        val stored = read(path)
        val sheet = engine.timesheetLoadedSheet(stored ?: JsonObject(emptyMap()), request.documentId, session.timeZone, request.ownerUserIds, request.readAtMs)
            ?: noAnswer()
        if ((stored != null) != request.stored || sheet != request.shown) return Step.Changed
        if (!(engine.timesheetPersonMaySign(sheet) ?: noAnswer())) return Step.Refused(prepared.draftRefused)
        val exportedAtStored = sheet["exportedAtStored"] as? JsonPrimitive ?: noAnswer()
        val change = engine.signedTimesheetChangeForPeriod(JsonObject(prepared.linesInput + mapOf(
            "sheet" to sheet,
            "liveLoaded" to JsonPrimitive(true),
            "payLoaded" to JsonPrimitive(true),
            "selfSigned" to JsonPrimitive(prepared.selfSigned),
            "exportedAtStored" to exportedAtStored,
        ))) ?: noAnswer()
        val actions = engine.signedTimesheetActions(change) ?: noAnswer()
        if ((engine.timesheetPersonSigned(sheet) ?: noAnswer()) && !actions.personMaySignAgain) return Step.NotNow

        val signed = engine.timesheetOwnerSignNext(
            sheet, at, prepared.name, signature, prepared.liveLines, prepared.liveBookings, prepared.selfSigned,
        ) ?: noAnswer()
        val next = withSignedCopy(session, request, prepared, signed, actions.rebuildSnapshot, exportedAtStored, at)
        val plan = engine.timesheetSavePlan(JsonObject(mapOf(
            "stored" to (stored ?: JsonNull),
            "loaded" to (if (stored == null) JsonNull else sheet),
            "next" to next,
            "writerUserId" to JsonPrimitive(session.uid),
            "writerIsReviewer" to JsonPrimitive(false),
            "subjectHasLineManager" to JsonPrimitive(!prepared.selfSigned),
            "organizationId" to JsonPrimitive(session.organizationId),
            "userId" to JsonPrimitive(prepared.subjectId),
            "documentId" to JsonPrimitive(request.documentId),
            "ownerUserIds" to JsonArray(request.ownerUserIds.map(::JsonPrimitive)),
            "timeZone" to JsonPrimitive(session.timeZone),
            "period" to JsonObject(mapOf("startDayKey" to JsonPrimitive(request.startDayKey), "endDayKey" to JsonPrimitive(request.endDayKey))),
            "nowMs" to JsonPrimitive(at),
            "makingChanges" to JsonPrimitive(false),
        ))) ?: noAnswer()
        val write = when (plan.text("action")) {
            "create", "update" -> SavePlanWrite.from(plan, { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
            "refused" -> return Step.Refused(plan.text("refusal") ?: noAnswer())
            // A new signature always changes the sheet, so `none` is not an answer this save can call signed.
            else -> noAnswer()
        }
        val metadata = (plan["withWriteMetadata"] as? JsonPrimitive)?.booleanOrNull ?: noAnswer()
        if (plan.text("action") == "create") {
            // Nothing is stored, so there is nothing to delete.
            if (write.write.remove.isNotEmpty()) noAnswer()
            create(path, write.write.set, withMetadata = metadata, serverTimeFields = write.serverTimeFields, tokens = write.tokens)
        } else {
            update(path, write.write, withMetadata = metadata, tokens = write.tokens, serverTimeFields = write.serverTimeFields)
        }
        return Step.Written((sheet["revision"] as? JsonPrimitive)?.intOrNull ?: 0)
    }

    /** [signed] with the signed copy this signature leaves (web `applyWeeklyReportOverride`): built, kept or cleared, as the rules say. */
    private suspend fun TransactionWriter.withSignedCopy(
        session: Session, request: OwnSignRequest, prepared: Prepared, signed: JsonObject, reopened: Boolean, exportedAtStored: JsonPrimitive, at: Long,
    ): JsonObject {
        val step = engine.timesheetSnapshotStep(signed, TimesheetSnapshotActions.OWNER_SIGN, reopened, prepared.selfSigned) ?: noAnswer()
        val name = JsonPrimitive(prepared.name.ifBlank { session.uid })
        val snapshot = engine.timesheetSignedSnapshot(JsonObject(mapOf(
            "sheet" to signed,
            "lines" to if (step.collectLines) prepared.lines else JsonArray(emptyList()),
            "approver" to JsonObject(mapOf("userId" to JsonPrimitive(session.uid), "name" to name)),
            "person" to JsonObject(mapOf("id" to JsonPrimitive(request.personId), "name" to name)),
            "approvedAtMs" to JsonPrimitive(at),
            "selfSigned" to JsonPrimitive(prepared.selfSigned),
            "policyState" to prepared.policyState,
            "timeZone" to JsonPrimitive(session.timeZone),
            "exportedAtStored" to exportedAtStored,
            "rebuildSnapshot" to JsonPrimitive(step.rebuildSnapshot),
            "refreshSignedMoney" to JsonPrimitive(step.refreshSignedMoney),
        ))) ?: noAnswer()
        val answer = snapshot as? JsonObject
        return when {
            answer == null -> if (signed["weeklyReportOverride"] is JsonObject) JsonObject(signed + ("weeklyReportOverride" to JsonNull)) else signed
            answer.flag("unchanged") == true -> signed
            else -> JsonObject(signed + ("weeklyReportOverride" to (answer["signedCopy"] as? JsonObject ?: noAnswer())))
        }
    }
}
