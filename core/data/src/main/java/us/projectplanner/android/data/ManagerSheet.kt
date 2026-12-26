package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RevisionDraft
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.TimesheetDecisionsApply
import us.projectplanner.android.rulebook.TimesheetLineAmount
import us.projectplanner.android.rulebook.TimesheetMakeChanges
import us.projectplanner.android.rulebook.canCreateTimesheetRevision
import us.projectplanner.android.rulebook.claimEvidenceCountText
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMoneyEach
import us.projectplanner.android.rulebook.formatTimesheetHours
import us.projectplanner.android.rulebook.isTimesheetAwaitingSignOff
import us.projectplanner.android.rulebook.isTimesheetExported
import us.projectplanner.android.rulebook.isTimesheetFullySigned
import us.projectplanner.android.rulebook.isTimesheetManagerSigned
import us.projectplanner.android.rulebook.overlappingBookingNote
import us.projectplanner.android.rulebook.parseMultipliedHoursTexts
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.parseTimesheetStatusFields
import us.projectplanner.android.rulebook.payrollLineReviews
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.priceWorkJobNumberText
import us.projectplanner.android.rulebook.reviewedLateExtraLabel
import us.projectplanner.android.rulebook.roundPennies
import us.projectplanner.android.rulebook.signedTimesheetActions
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetCorrectionOption
import us.projectplanner.android.rulebook.timesheetEntryEffectiveAmount
import us.projectplanner.android.rulebook.timesheetEntryFingerprintMap
import us.projectplanner.android.rulebook.timesheetLabourLineReviewActions
import us.projectplanner.android.rulebook.timesheetLateExtraReviewable
import us.projectplanner.android.rulebook.timesheetLateExtrasDecidable
import us.projectplanner.android.rulebook.timesheetLateExtrasPending
import us.projectplanner.android.rulebook.timesheetLineAmountsShown
import us.projectplanner.android.rulebook.timesheetLineReviewActionsAllowed
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetMakeChangesAction
import us.projectplanner.android.rulebook.timesheetMakeChangesHelp
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetReviewerCancelChangesConfirmMessage
import us.projectplanner.android.rulebook.timesheetReviewerCancelChangesOffered
import us.projectplanner.android.rulebook.timesheetReviewerSessionRecords
import us.projectplanner.android.rulebook.timesheetRevisionCancelConfirmMessage
import us.projectplanner.android.rulebook.timesheetRevisionDraft
import us.projectplanner.android.rulebook.timesheetRevisionDue
import us.projectplanner.android.rulebook.timesheetRevisionIsDraft
import us.projectplanner.android.rulebook.timesheetRevisionLabel
import us.projectplanner.android.rulebook.timesheetRevisionReviewerMayEditBookings
import us.projectplanner.android.rulebook.timesheetSnapshotReady
import us.projectplanner.android.rulebook.timesheetTotals
import us.projectplanner.android.rulebook.timesheetVersionsForPeriod

/** The sheet a reviewer decides on or signs off, and the inputs its figures came from. The stored sheet is read fresh by the saver. */
data class ManagerSheetRequest(
    val documentId: String,
    /** The person whose sheet it is (their users id). */
    val personId: String,
    /** Every id the person goes by (`personIdSet`). */
    val ownerUserIds: List<String>,
    val startDayKey: String,
    val endDayKey: String,
    val inputs: OwnLabourInputs,
    val who: SheetReviewer,
    /**
     * The sheet as the page showed it (`timesheetLoadedSheet`): a save is made on this one, and the rulebook compares it with
     * what is stored, so nothing another device stored since is lost or paid unseen (`timesheetSavePlan`, RULEBOOK §8 1.171.0).
     */
    val shown: JsonObject,
    /** The sign-off ([ManagerCorrection.signedOff]) the reviewer pressed Make changes on ([ReviewStanding.reopenable]); null: not pressed. */
    val makingChangesOn: String? = null,
    /** When [shown] was read: `timesheetLoadedSheet`'s `nowMs`, which it reads a date that is not stored as ([sheetMark]). */
    val readAtMs: Long? = null,
)

/**
 * Where a sheet stands for its reviewer (iOS `OperativeTimesheetReviewView`: `canManagerReview`, `canReviewLateExtra`,
 * `rebuildSnapshotOnSave`; web `TimesheetPeriodPage`), every part a rulebook answer. How the parts are put together is each
 * app's own code today, the same on both (proposal P670).
 */
data class ReviewStanding(
    /** ✓ ✕ ⚙ on the labour, price work and expenses, and signing off. */
    val canReview: Boolean,
    val managerSigned: Boolean,
    /** Signed off before, and changed since: the line manager signs again. */
    val waitingForLineManager: Boolean,
    /** `signedTimesheetActions(…).personMaySignAgain`: signed, and changed since, so it is back with the person to sign again. */
    val waitingForPerson: Boolean,
    /** Only late extras wait: each decision is saved by itself, with no new signature. */
    val lateExtrasOnly: Boolean,
    val reopened: Boolean,
    /** `timesheetSnapshotStep`'s `bookingsReopened`: a new signature builds the signed copy from the live bookings. */
    val bookingsReopened: Boolean,
    /** `signedTimesheetActions(…).lineManagerMayCounterSign`, on a sheet open for review. */
    val mayCounterSign: Boolean,
    /** Late extras may be decided (`timesheetLateExtrasDecidable`; each still asks `timesheetLateExtraReviewable`). */
    val lateExtrasOpen: Boolean,
    val signedEntriesChanged: Boolean,
    /** The sheet waits for the line manager because its pay changed. */
    val payChanged: Boolean,
    /** What changed, in the reviewer's words. */
    val message: String?,
    /** Signed off and not exported: Make changes opens the review again (`timesheetMakeChangesAction` `reopenReview`). */
    val reopenable: Boolean = false,
    /** ⚙ and ✕, no ✓, on the bookings of a revision the person has not signed yet (`timesheetRevisionReviewerMayEditBookings`). */
    val revisionBookingsOpen: Boolean = false,
    /**
     * ✓ ✕ ⚙ on an entry its person changed after it was declined (`timesheetEntryDeclinedWaiting`) on the sheet of somebody who
     * signs their own: nobody counter-signs it, so it is decided here until it is exported (RULEBOOK §8, 1.167.0).
     */
    val declinedOpen: Boolean = false,
) {
    /** Make changes is on, and [sheet] (`timesheetLoadedSheet` of the stored one) still has the sign-off it was pressed on. */
    fun makingChanges(request: ManagerSheetRequest, sheet: JsonObject): Boolean =
        reopenable && request.makingChangesOn != null && request.makingChangesOn == signOffOf(sheet)

    /** ⚙ and ✕ on the labour lines. */
    fun bookingsOpen(request: ManagerSheetRequest, sheet: JsonObject): Boolean = canReview || revisionBookingsOpen || makingChanges(request, sheet)
}

/** The line manager's signature on [sheet] (`timesheetLoadedSheet`), by its moment: the page and the saver tell one from the next by it. */
private fun signOffOf(sheet: JsonObject): String = sheet.text("managerSignedAt").orEmpty()

/**
 * [ReviewStanding] of [stored] for [who], where [change] is `signedTimesheetChangeForPeriod` over the pay run's live bookings
 * ([JsonNull]: nobody signed). Null: no rulebook answer.
 */
suspend fun RulebookEngine.reviewStanding(stored: JsonObject, change: JsonElement, who: SheetReviewer): ReviewStanding? {
    val fields = parseTimesheetStatusFields(stored) ?: return null
    val exported = isTimesheetExported(fields) ?: return null
    val actionsAllowed = timesheetLineReviewActionsAllowed(stored) ?: return null
    val managerSigned = isTimesheetManagerSigned(fields) ?: return null
    val personSigned = (isTimesheetFullySigned(fields, false) ?: return null) || (isTimesheetAwaitingSignOff(fields, true) ?: return null)
    val actions = signedTimesheetActions(change) ?: return null
    val row = change as? JsonObject ?: JsonObject(emptyMap())
    val forPerson = row.text("waitingFor") == "person"
    val forLineManager = row.text("waitingFor") == "lineManager"
    val reopened = row.flag("reopened") == true
    val bookingsChanged = row.flag("bookingsChanged")
    val entriesChanged = row.flag("signedEntriesChanged") == true
    val lateOnly = reopened && bookingsChanged == false && !entriesChanged
    val open = who.reviewer && actionsAllowed && !exported && !forPerson
    val canReview = open && !who.subjectSelfSigned && personSigned && (!managerSigned || forLineManager && !lateOnly)
    val makeChanges = if (!who.reviewer) null else (timesheetMakeChangesAction(stored, who.subjectSelfSigned, reopened, revisionAllowed = false) ?: return null).value
    return ReviewStanding(
        canReview = canReview,
        managerSigned = managerSigned,
        waitingForLineManager = forLineManager,
        waitingForPerson = actions.personMaySignAgain,
        lateExtrasOnly = lateOnly,
        reopened = reopened,
        bookingsReopened = actions.rebuildSnapshot && bookingsChanged != false,
        mayCounterSign = canReview && actions.lineManagerMayCounterSign,
        lateExtrasOpen = timesheetLateExtrasDecidable(stored, who.reviewer, row.text("waitingFor")) ?: return null,
        signedEntriesChanged = entriesChanged,
        payChanged = forLineManager && (row["payChangedBookingIds"] as? JsonArray)?.isNotEmpty() == true,
        message = row.text("reviewerMessage")?.takeIf(String::isNotBlank),
        reopenable = makeChanges == TimesheetMakeChanges.REOPEN_REVIEW,
        revisionBookingsOpen = who.reviewer && timesheetRevisionReviewerMayEditBookings(stored) ?: return null,
        declinedOpen = who.reviewer && who.subjectSelfSigned && actionsAllowed && !exported,
    )
}

/**
 * Whether anything on the sheet still waits for ✓ ✕ ⚙, so it cannot be signed off (iOS and web `extrasPendingReview`): the
 * rulebook's counts, `timesheetTotals(…).pendingEntries` and `timesheetLateExtrasSummary(…).pending`. Null: no answer.
 */
suspend fun RulebookEngine.decisionsPending(stored: JsonObject, documentId: String, timeZone: String, exportedAtStored: Boolean): Boolean? {
    val totals = timesheetTotals(JsonObject(mapOf(
        "sheet" to stored,
        "payrollLines" to JsonArray(emptyList()),
        "extrasMode" to JsonPrimitive("decided"),
        "timeZone" to JsonPrimitive(timeZone),
    ))) ?: return null
    val entries = (totals["pendingEntries"] as? JsonPrimitive)?.intOrNull ?: return null
    return entries > 0 || (timesheetLateExtrasPending(stored, documentId, exportedAtStored) ?: return null) > 0
}

/** One labour line on Review Timesheet (iOS `managerPayrollLineRow`). */
data class ManagerLabourLine(
    val id: String,
    val dayKey: String,
    /** `timesheetLineDisplay`: its title and its own times ('' when none). */
    val title: String,
    val times: String,
    /** The hours an overtime line's stored text multiplies ("6.5h × 2 − 0.5h break = 12.5h"; no rate, as iOS `lineOvertimeText`), else ''. */
    val calculation: String,
    val overlapping: Boolean,
    /** Drawn struck through: declined, or the empty standard part beside a declined overtime line. */
    val removed: Boolean,
    /** `payrollLineReview`'s decision; '' for none. */
    val decision: String,
    /** `timesheetLineAmountShown`: what it pays, and the old amount struck through beside it. */
    val amount: String,
    val amountWas: String?,
    /** `timesheetLabourLineReviewActions`: ✓ while the sheet is open for review, ✕ and ⚙ also where [ManagerSheet.changes] says. */
    val canApprove: Boolean,
    val canRemoveBooking: Boolean,
    val canEditBooking: Boolean = false,
)

/** The Breakdown card's figures (iOS `reviewTotals`, `timesheetTotals`), formatted. */
data class ManagerTotals(
    val shiftCount: Int,
    /** `formatTimesheetHours` of the weighted hours. */
    val hours: String,
    val standardLabour: String,
    val overtimeLabour: String,
    val labour: String,
    val priceWork: String,
    val expenses: String,
    val total: String,
    /** `timesheetLateExtrasSummary(…).pending`. */
    val latePending: Int,
)

/** One late extra on Review Timesheet (iOS `lateExtraReviewRow`). */
data class ManagerLateExtra(
    val entry: SheetEntry,
    /** ✓ ✕ ⚙ are offered: `timesheetLateExtraReviewable`, on the first row of its id. */
    val reviewable: Boolean,
    /** Where it stands when it cannot be decided (`timesheetLateExtraLabel`), or null. */
    val label: String?,
)

/** What stands at the bottom of Review Timesheet (iOS `reviewSignOffSection`). */
sealed interface ManagerSignOff {
    /** Nothing: only late extras wait, or the sheet waits for the person. */
    data object None : ManagerSignOff

    /** "Signed off", with its note. */
    data object Done : ManagerSignOff

    /** "Sign off & finalise", or "Counter-sign again" ([again]). */
    data class Open(
        val again: Boolean,
        /** False until the person has signed and the bookings check has answered. */
        val enabled: Boolean,
        /** Something still needs ✓ ✕ ⚙: the button says so instead of opening the signing page. */
        val decisionsPending: Boolean,
    ) : ManagerSignOff
}

/** When ⚙ and ✕ show on the labour lines (and, while making changes, on the signed price work and expenses). */
enum class BookingChanges {
    NONE,

    /** Now: the sheet is open for review, or it is a revision the person has not signed yet. */
    OPEN,

    /** Once the reviewer presses Make changes. */
    AFTER_MAKE_CHANGES,
}

/** "Correct this timesheet" on a signed-off sheet (`timesheetCorrectionOption`), in the rulebook's words. */
data class ManagerCorrection(
    val label: String,
    val help: String?,
    /** What pressing it opens; null: only [help], which says why nothing can be corrected here. */
    val action: String?,
    /** While making changes: `TIMESHEET_MAKE_CHANGES_ACTIVE_NOTE` and `TIMESHEET_MAKE_CHANGES_CANCEL_LABEL`. */
    val activeNote: String,
    val stopLabel: String,
    /** The sign-off it is offered on: Make changes ends when the sheet has another one. */
    val signedOff: String,
)

/** "Cancel changes": what the reviewer changed since the sheet was signed off goes back ([ReviewerChangesUndo]). */
data class ManagerCancelChanges(
    val label: String,
    /** `timesheetReviewerCancelChangesConfirmMessage`. */
    val question: String,
)

/** A revision its reviewer is still preparing (`timesheetRevisionDraftState`): "Save changes and send" and "Cancel revision". */
data class ManagerDraftRevision(
    val draft: RevisionDraft,
    /** `timesheetRevisionCancelConfirmMessage`. */
    val question: String,
    /** The exported version it corrects. */
    val previousId: String,
)

/** What the reviewer's page knows beyond the sheet itself. */
data class SheetReviewContext(
    /**
     * The pay run's stored versions, from the original to the one after this sheet. Null while they are read or when that
     * failed: whether a revision is due, open or allowed is then not known, and nothing about one is shown.
     */
    val versions: List<StoredDocument>?,
    /** `timesheetWriterIsReviewer`'s input for this reviewer. */
    val reviewer: JsonObject,
    /** Every users row of the organisation (`parseUserDocument`). */
    val roster: List<JsonObject>,
    /** `seesEveryUserTimesheet`: an admin. */
    val viewerIsAdmin: Boolean,
    /** `timesheetRevisionLabel` of this sheet, '' for the original. */
    val revisionLabel: String,
    val nowMs: Long,
)

/** Why no labour is shown yet: `timesheetSnapshotReady`'s words, or `TIMESHEET_LINES_FAILED_MESSAGE` ([failed]). */
data class ManagerWait(val message: String, val failed: Boolean)

/** Review Timesheet's parts that need the pay run's bookings and pay ([ManagerSheetBuilder]). */
data class ManagerSheet(
    /** Null once the bookings and pay are in and worked out. */
    val wait: ManagerWait?,
    val lines: List<ManagerLabourLine>,
    /** Null while the bookings or pay load, or could not be worked out: [wait] then says why. */
    val totals: ManagerTotals?,
    /** The change note and the overlap note (iOS `reviewNotices`). */
    val notices: List<SheetNotice>,
    val canReview: Boolean,
    val lateExtras: List<ManagerLateExtra>,
    /** `TIMESHEET_LATE_EXTRAS_REVIEWER_MESSAGE`, while one may be decided. */
    val lateExtrasNote: String?,
    val signOff: ManagerSignOff,
    /** `personSignatureName` of the reviewer. */
    val signerName: String,
    /** The organisation's currency (`resolveOrganizationCurrency`). */
    val currency: String,
    val request: ManagerSheetRequest,
    /** [ReviewStanding.waitingForPerson]; false until the bookings are in. */
    val waitingForPerson: Boolean = false,
    val changes: BookingChanges = BookingChanges.NONE,
    /** [ReviewStanding.declinedOpen]. */
    val declinedOpen: Boolean = false,
    val correction: ManagerCorrection? = null,
    val cancelChanges: ManagerCancelChanges? = null,
    /** Make changes is on ([making]). */
    val making: Boolean = false,
    val draft: ManagerDraftRevision? = null,
    /** Whose turn it is, what changed since the person signed, and the versions before this one ([ManagerSheetCards]). */
    val cards: ManagerCards? = null,
    /**
     * The signed copy was frozen with no labour lines ([signedCopyNeedsRebuild]) and this reviewer's visit saves it built
     * again from the live bookings, the signatures as they are ([ManagerAction.RebuildSignedCopy]).
     */
    val rebuildsSignedCopy: Boolean = false,
    /** [SheetLabour.Ready.rateNote]: read before signing off; it stops nothing. */
    val rateNote: String? = null,
)

/** This page while the reviewer makes changes on the sign-off of [signedOff]; unchanged once the sheet has another one. */
fun ManagerSheet.making(signedOff: String?): ManagerSheet =
    if (signedOff == null || changes != BookingChanges.AFTER_MAKE_CHANGES || correction?.signedOff != signedOff) this
    else copy(changes = BookingChanges.OPEN, making = true, request = request.copy(makingChangesOn = signedOff))

/**
 * Works out [ManagerSheet] (parity A67; iOS `OperativeTimesheetReviewView`). The lines are the ones the person's own sheet
 * shows ([OwnTimesheetLabour]); the decisions, the totals and what may be pressed are the rulebook's. Until the pay run's
 * bookings and pay have come from the server nothing may be decided or signed: whether the bookings changed since the person
 * signed is not known yet, and not known never counts as unchanged. Null: no rulebook answer.
 */
class ManagerSheetBuilder(private val engine: RulebookEngine, private val timeZone: String, private val currency: String) {

    /**
     * [stored] is the document as stored, [sheet] it with its entries as `parseTimesheetEntries` reads them, [loaded]
     * `timesheetLoadedSheet` of it, [viewer] the reviewer's users row, [decisions] `timesheetDecisionsApply` of [stored], asked for a reviewer.
     */
    suspend fun build(
        request: ManagerSheetRequest, stored: JsonObject, sheet: JsonObject, loaded: JsonObject, viewer: JsonObject, decisions: TimesheetDecisionsApply,
        context: SheetReviewContext? = null,
    ): ManagerSheet? {
        val inputs = request.inputs
        val signerName = engine.personSignatureName(viewer) ?: return null
        val exportedAtStored = (loaded["exportedAtStored"] as? JsonPrimitive)?.booleanOrNull ?: return null
        val fields = engine.parseTimesheetStatusFields(stored) ?: return null
        val managerSigned = engine.isTimesheetManagerSigned(fields) ?: return null
        val pending = engine.decisionsPending(stored, request.documentId, timeZone, exportedAtStored) ?: return null
        val closed = when {
            managerSigned || exportedAtStored -> ManagerSignOff.Done
            request.who.subjectSelfSigned -> ManagerSignOff.None
            else -> null
        }
        suspend fun notYet(wait: ManagerWait): ManagerSheet? = ManagerSheet(
            wait = wait, lines = emptyList(), totals = null, notices = emptyList(), canReview = false,
            lateExtras = lateExtras(loaded, open = false, exportedAtStored) ?: return null, lateExtrasNote = null,
            signOff = closed ?: ManagerSignOff.Open(again = false, enabled = false, decisionsPending = pending),
            signerName = signerName, currency = currency, request = request,
        )

        val ready = engine.timesheetSnapshotReady(
            bookingsLoaded = inputs.bookingsLoaded && inputs.bookingsFromServer,
            bookingsFailed = inputs.bookingsFailed,
            payProfileLoaded = inputs.payProfileLoaded,
            rateHistoryLoaded = inputs.rateHistoryLoaded,
        ) ?: return null
        if (ready.flag("ready") != true) return notYet(ManagerWait(engine.payWaitMessage(ready.text("message"), inputs.payFailed) ?: return null, failed = ready.flag("failed") == true))
        val policyState = engine.parsePayrollTimePolicyState(inputs.organization, timeZone) ?: return null
        val labourRules = OwnTimesheetLabour(engine, timeZone)
        val linesInput = labourRules.linesInput(inputs, policyState, request.startDayKey, request.endDayKey)
        val worked = engine.timesheetPayrollLines(linesInput) ?: return null
        if (worked.flag("calculationFailed") != false) {
            return notYet(ManagerWait(engine.textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: return null, failed = true))
        }
        // Today's lines: what the comparison with what was signed is asked of.
        val today = (worked["lines"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
        val change = engine.signedTimesheetChangeForPeriod(changeInput(linesInput, loaded, request.who.subjectSelfSigned)) ?: return null
        val standing = engine.reviewStanding(stored, change, request.who) ?: return null

        // The line manager's decisions count on the lines while they review (iOS `applyLiveReview`), else as on the person's own
        // sheet; in a reviewer's totals always (1.190.0, point 8).
        val applied = TimesheetDecisionsApply(decisions.onLines || standing.canReview, decisions.inTotals)
        val labour = labourRules.build(
            inputs, sheet, request.startDayKey, request.endDayKey, currency,
            managerSigned = managerSigned || standing.canReview, operativeSigned = true, selfSigned = request.who.subjectSelfSigned, decisions = applied,
            documentId = null,
        ) ?: return null
        // The same inputs were ready and worked out just above.
        if (labour !is SheetLabour.Ready) return null
        // The lines as they were signed ([linesAsSigned]): the page, its totals and the sign-off are of these.
        val payroll = labour.payrollLines
        val figures = engine.sheetForFigures(stored, sheet, request.documentId, exportedAtStored, standing.bookingsReopened, liveLines = JsonArray(payroll)) ?: return null
        val late = lateExtras(loaded, standing.lateExtrasOpen, exportedAtStored) ?: return null
        val personName = engine.personSignatureName(inputs.person) ?: return null
        val versions = if (context?.versions == null) null else versions(request, stored, change, exportedAtStored, context, context.versions) ?: return null
        return ManagerSheet(
            wait = null,
            lines = lines(labour.lines, payroll, stored, applied.onLines, standing) ?: return null,
            totals = totals(
                request, stored, sheet, figures.sheet, payroll, standing, decided = applied.inTotals, exportedAtStored,
                shiftCount = (worked["shiftCount"] as? JsonPrimitive)?.intOrNull ?: return null,
            ) ?: return null,
            notices = buildList {
                val due = versions?.due?.takeIf { it.flag("due") == true }?.text("reviewerMessage")
                // An exported sheet's change is worded by whether a revision of it is due: not known while the versions are read,
                // and never of a version that has a later one.
                val message = if (context != null && versions?.latest != true && exportedAtStored) null else standing.message
                (due ?: message)?.let { add(SheetNotice("change", it)) }
                if (standing.revisionBookingsOpen && !standing.canReview && !standing.reopenable) {
                    add(SheetNotice("revedit", engine.textConstant("TIMESHEET_REVISION_REVIEWER_EDIT_NOTE") ?: return null, info = true))
                }
                if (payroll.any { it.flag("isOverlapping") == true }) add(SheetNotice("overlap", engine.overlappingBookingNote(true) ?: return null))
            },
            canReview = standing.canReview,
            changes = when {
                standing.canReview || standing.revisionBookingsOpen -> BookingChanges.OPEN
                standing.reopenable -> BookingChanges.AFTER_MAKE_CHANGES
                else -> BookingChanges.NONE
            },
            declinedOpen = standing.declinedOpen,
            correction = (correction(request, stored, loaded, standing, personName, versions?.next) ?: return null).value,
            cancelChanges = (cancelChanges(request, stored) ?: return null).value,
            lateExtras = late,
            lateExtrasNote = if (late.any { it.reviewable }) engine.textConstant("TIMESHEET_LATE_EXTRAS_REVIEWER_MESSAGE") ?: return null else null,
            signOff = when {
                standing.lateExtrasOnly -> ManagerSignOff.None
                standing.waitingForLineManager -> ManagerSignOff.Open(again = true, enabled = standing.mayCounterSign, decisionsPending = pending)
                standing.reopened -> ManagerSignOff.None
                else -> closed ?: ManagerSignOff.Open(again = false, enabled = standing.mayCounterSign, decisionsPending = pending)
            },
            signerName = signerName,
            currency = currency,
            request = request,
            draft = if (versions == null || context == null) null else (draft(request, stored, linesInput, versions, context, personName) ?: return null).value,
            cards = if (versions == null || context == null) null
            else ManagerSheetCards(engine, timeZone, currency).build(request, stored, loaded, today, change, versions, context, personName) ?: return null,
            waitingForPerson = standing.waitingForPerson,
            rebuildsSignedCopy = figures.beingRebuilt && request.who.reviewer,
            rateNote = labour.rateNote,
        )
    }

    /** The pay run's versions as the page needs them. */
    internal class Versions(
        /** `timesheetVersionsForPeriod`: this sheet's own chain, the original first. */
        val chain: JsonArray,
        /** This sheet is the pay run's latest version: only that one can need a revision or be revised. */
        val latest: Boolean,
        /** `timesheetRevisionDue(chain, change)`, whose change is the latest version's. */
        val due: JsonObject,
        /** The label of the revision this reviewer may create now ("REV 1"); null: none. */
        val next: String?,
    ) {
        /** The chain as it was when [documentId] was the latest: a version is drawn from the ones before it. */
        fun upTo(documentId: String): JsonArray = JsonArray(chain.take(at(documentId) + 1))

        fun at(documentId: String): Int = chain.indexOfFirst { (it as? JsonObject)?.text("documentId") == documentId }
    }

    private suspend fun versions(
        request: ManagerSheetRequest, stored: JsonObject, change: JsonElement, exported: Boolean, context: SheetReviewContext, read: List<StoredDocument>,
    ): Versions? {
        val documents = read.filter { it.id != request.documentId }.map { it.id to it.data } + (request.documentId to stored)
        val chain = (engine.timesheetVersionsForPeriod(documents) ?: return null)
            .firstOrNull { versions -> versions.any { (it as? JsonObject)?.text("documentId") == request.documentId } } ?: JsonArray(emptyList())
        val latest = (chain.lastOrNull() as? JsonObject)?.text("documentId") == request.documentId
        val check = if (exported && latest) engine.canCreateTimesheetRevision(context.reviewer, chain) ?: return null else null
        return Versions(
            chain = chain,
            latest = latest,
            due = engine.timesheetRevisionDue(chain, if (latest) change else JsonNull) ?: return null,
            next = check?.takeIf { it.allowed }?.let { engine.timesheetRevisionLabel(it.nextRevision ?: return null) ?: return null },
        )
    }

    /** The buttons of a revision this reviewer has not sent yet; none on any other sheet. */
    private suspend fun draft(
        request: ManagerSheetRequest, stored: JsonObject, linesInput: JsonObject, versions: Versions, context: SheetReviewContext, personName: String,
    ): Answered<ManagerDraftRevision>? {
        if (!request.who.reviewer || !(engine.timesheetRevisionIsDraft(stored) ?: return null)) return Answered(null)
        val previous = versions.chain.getOrNull(versions.at(request.documentId) - 1) as? JsonObject ?: return Answered(null)
        val previousId = previous.text("documentId") ?: return null
        val data = previous["data"] as? JsonObject ?: return null
        // The same comparison that makes a revision due: the exported version against the bookings now (web
        // `storedVersionBookingsChanged`, which compares no pay).
        val exported = engine.timesheetLoadedSheet(data, previousId, timeZone, request.ownerUserIds, context.nowMs) ?: return null
        val since = engine.signedTimesheetChangeForPeriod(JsonObject(changeInput(linesInput, exported, request.who.subjectSelfSigned) + ("payLoaded" to JsonPrimitive(false))))
            ?: return null
        val state = (engine.timesheetRevisionDraft(stored, data, personName, context.revisionLabel, liveDiffers = (since as? JsonObject)?.flag("bookingsChanged") == true)
            ?: return null).value ?: return Answered(null)
        val removed = engine.timesheetReviewerSessionRecords(stored)?.count { it.booking && it.deleted } ?: return null
        return Answered(ManagerDraftRevision(
            draft = state,
            question = engine.timesheetRevisionCancelConfirmMessage(context.revisionLabel, state.bookingEdits, removed) ?: return null,
            previousId = previousId,
        ))
    }

    /** What a reviewer is offered on a signed-off sheet. [nextRevision]: an exported one is corrected in this revision. */
    private suspend fun correction(
        request: ManagerSheetRequest, stored: JsonObject, loaded: JsonObject, standing: ReviewStanding, personName: String, nextRevision: String?,
    ): Answered<ManagerCorrection>? {
        val selfSigned = request.who.subjectSelfSigned
        val allowed = nextRevision != null
        val option = engine.timesheetCorrectionOption(stored, selfSigned, standing.reopened, revisionAllowed = allowed, nextRevisionLabel = nextRevision, personName) ?: return null
        val help = option.help ?: (engine.timesheetMakeChangesHelp(null, stored, selfSigned, standing.reopened, revisionAllowed = allowed) ?: return null).value
        if (option.action == null && help == null) return Answered(null)
        return Answered(ManagerCorrection(
            label = option.label,
            help = help,
            action = option.action.takeIf { option.hasButton },
            activeNote = engine.textConstant("TIMESHEET_MAKE_CHANGES_ACTIVE_NOTE") ?: return null,
            stopLabel = engine.textConstant("TIMESHEET_MAKE_CHANGES_CANCEL_LABEL") ?: return null,
            signedOff = signOffOf(loaded),
        ))
    }

    /** Offered to a reviewer who changed something on the signed-off sheet. A draft revision has Cancel revision instead. */
    private suspend fun cancelChanges(request: ManagerSheetRequest, stored: JsonObject): Answered<ManagerCancelChanges>? {
        val none = Answered<ManagerCancelChanges>(null)
        if (!request.who.reviewer || !(engine.timesheetReviewerCancelChangesOffered(stored) ?: return null)) return none
        if ((engine.timesheetRevisionDraft(stored, null, "", "", liveDiffers = false) ?: return null).value != null) return none
        val count = engine.timesheetReviewerSessionRecords(stored)?.size ?: return null
        return Answered(ManagerCancelChanges(
            label = engine.textConstant("TIMESHEET_REVIEWER_CANCEL_CHANGES_LABEL") ?: return null,
            question = engine.timesheetReviewerCancelChangesConfirmMessage(count) ?: return null,
        ))
    }

    private suspend fun lines(
        shown: List<SheetLabourLine>, payroll: List<JsonObject>, stored: JsonObject, decisionsApply: Boolean, standing: ReviewStanding,
    ): List<ManagerLabourLine>? {
        val byId = payroll.associateBy { it.text("id").orEmpty() }
        val rows = shown.map { byId[it.id] ?: return null }
        val storedReviews = (stored["payrollLineReviews"] as? JsonObject)?.takeIf { decisionsApply && it.isNotEmpty() }
        val decisions = if (storedReviews == null) rows.map { null } else engine.payrollLineReviews(storedReviews, rows)?.map { it as? JsonObject } ?: return null
        val amounts = rows.mapIndexed { i, row ->
            val own = row.number("amount") ?: return null
            val decision = decisions[i]?.text("decision").orEmpty()
            val paid = if (decision.isEmpty()) own else engine.timesheetEntryEffectiveAmount(decision, decisions[i]?.number("revisedAmount"), own) ?: return null
            TimesheetLineAmount(own, paid, decision.ifEmpty { null })
        }
        val shownAmounts = engine.timesheetLineAmountsShown(amounts, decisionsApply) ?: return null
        val money = engine.formatMoneyEach(shownAmounts.flatMap { listOfNotNull(it.amount, it.was) }, currency) ?: return null
        val actions = engine.timesheetLabourLineReviewActions(stored, rows) ?: return null
        val changeable = standing.canReview || standing.revisionBookingsOpen || standing.reopenable
        val multiplied = engine.parseMultipliedHoursTexts(rows.map { it.text("details").orEmpty() }) ?: return null
        var next = 0
        return shown.mapIndexed { i, line ->
            ManagerLabourLine(
                id = line.id,
                dayKey = line.dayKey,
                title = line.title,
                times = line.times,
                calculation = when {
                    // "1.00 day · Rate not set": why the day is at nothing.
                    rows[i].flag("rateMissing") == true -> line.overtimeText.orEmpty()
                    rows[i].flag("isOvertimeLine") == true && multiplied[i] != null -> line.hours
                    else -> ""
                },
                overlapping = line.overlapping,
                removed = line.removed || amounts[i].decision == TimesheetEntryDecisions.DECLINED,
                decision = amounts[i].decision.orEmpty(),
                amount = money[next++],
                amountWas = if (shownAmounts[i].was != null) money[next++] else null,
                canApprove = standing.canReview && actions[i].approve,
                canRemoveBooking = changeable && actions[i].removeBooking,
                canEditBooking = changeable && actions[i].editBooking,
            )
        }
    }

    private suspend fun totals(
        request: ManagerSheetRequest, stored: JsonObject, sheet: JsonObject, figures: JsonObject, payroll: List<JsonObject>, standing: ReviewStanding,
        decided: Boolean, exportedAtStored: Boolean, shiftCount: Int,
    ): ManagerTotals? {
        val entries = ENTRY_LISTS.flatMap { (sheet[it] as? JsonArray).orEmpty() }.mapNotNull { it as? JsonObject }
        val fingerprints = engine.timesheetEntryFingerprintMap(entries) ?: return null
        val days = OwnTimesheetLabour(engine, timeZone).days(request.inputs, request.startDayKey, request.endDayKey) ?: return null
        val totals = engine.timesheetTotals(JsonObject(buildMap {
            put("sheet", figures)
            put("payrollLines", JsonArray(payroll))
            put("extrasMode", JsonPrimitive(if (decided) "decided" else "raw"))
            put("timeZone", JsonPrimitive(timeZone))
            // While they review, the total is the one their signature will produce.
            put("applyLabourReviews", if (standing.canReview) JsonPrimitive(true) else JsonNull)
            put("timesheetDays", JsonArray(days.map(::JsonPrimitive)))
            if (fingerprints.isNotEmpty()) put("entryFingerprints", fingerprints)
        })) ?: return null
        val money = engine.formatMoneyEach(MONEY_FIGURES.map { totals.number(it) ?: return null }, currency) ?: return null
        return ManagerTotals(
            shiftCount = shiftCount,
            hours = engine.formatTimesheetHours(totals.number("hours") ?: return null) ?: return null,
            standardLabour = money[0], overtimeLabour = money[1], labour = money[2], priceWork = money[3], expenses = money[4], total = money[5],
            latePending = engine.timesheetLateExtrasPending(stored, request.documentId, exportedAtStored) ?: return null,
        )
    }

    /** The late extras as stored; [open] is [ReviewStanding.lateExtrasOpen]. */
    private suspend fun lateExtras(loaded: JsonObject, open: Boolean, exportedAtStored: Boolean): List<ManagerLateExtra>? {
        val rows = (loaded["lateExtras"] as? JsonArray ?: return emptyList()).map { it as? JsonObject ?: return null }
        val days = engine.dayKeysInOrganizationZone(rows.map { it.text("startDate") ?: it.text("date") ?: return null }, timeZone) ?: return null
        val seen = mutableSetOf<String>()
        return rows.mapIndexed { i, row ->
            val id = row.text("id").orEmpty()
            // A later row with an earlier row's id is never decided: ✓ ✕ ⚙ go by id, so they would decide the first (iOS).
            val first = seen.add(id.trim().lowercase())
            val state = row.text("lateState") ?: return null
            val reviewable = first && open && engine.timesheetLateExtraReviewable(state, exportedAtStored) ?: return null
            val own = row.number("amount") ?: return null
            val revised = row.number("managerRevisedAmount")
            val decision = row.text("managerDecision").orEmpty()
            val paid = engine.timesheetEntryEffectiveAmount(decision, revised, own) ?: return null
            val money = engine.formatMoneyEach(listOf(own, paid, revised ?: own), currency) ?: return null
            val priceWork = row.text("kind") == TimesheetEntryKinds.PRICE_WORK
            val (files, receipt) = entryEvidence(engine, row) ?: return null
            ManagerLateExtra(
                entry = SheetEntry(
                    id = id,
                    title = row.text("title").orEmpty(),
                    details = row.text("details").orEmpty(),
                    dayKey = days[i],
                    amount = money[0],
                    decision = decision,
                    kind = if (priceWork) TimesheetEntryKinds.PRICE_WORK else TimesheetEntryKinds.EXPENSE,
                    jobNumber = if (priceWork) engine.priceWorkJobNumberText(row.text("jobNumber")) ?: return null else row.text("jobNumber").orEmpty(),
                    agreedManagerName = row.text("agreedManagerName").orEmpty(),
                    evidenceCount = engine.claimEvidenceCountText(files.size) ?: return null,
                    decidedAmount = money[1],
                    editAmount = engine.roundPennies(revised ?: own) ?: return null,
                    editAmountText = money[2],
                    evidence = files,
                    legacyReceipt = receipt,
                ),
                reviewable = reviewable,
                label = if (reviewable) null else (engine.reviewedLateExtraLabel(state, row.text("lateReason")) ?: return null).value,
            )
        }
    }

    companion object {
        /** `signedTimesheetChangeForPeriod`'s input for a sheet whose bookings and pay have loaded. */
        internal fun changeInput(linesInput: JsonObject, loaded: JsonObject, selfSigned: Boolean): JsonObject = JsonObject(linesInput + mapOf(
            "sheet" to loaded,
            "liveLoaded" to JsonPrimitive(true),
            "payLoaded" to JsonPrimitive(true),
            "selfSigned" to JsonPrimitive(selfSigned),
            "exportedAtStored" to (loaded["exportedAtStored"] ?: JsonNull),
        ))

        private val ENTRY_LISTS = listOf("priceWorkEntries", "expenseEntries")
        private val MONEY_FIGURES = listOf("standardLabour", "overtimeLabour", "labour", "priceWork", "expenses", "total")
    }
}

private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
