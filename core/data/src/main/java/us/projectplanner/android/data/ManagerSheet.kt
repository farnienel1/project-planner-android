package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TimesheetLineAmount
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
import us.projectplanner.android.rulebook.signedTimesheetActions
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetEntryEffectiveAmount
import us.projectplanner.android.rulebook.timesheetEntryFingerprintMap
import us.projectplanner.android.rulebook.timesheetLabourLineReviewActions
import us.projectplanner.android.rulebook.timesheetLateExtraReviewable
import us.projectplanner.android.rulebook.timesheetLateExtrasPending
import us.projectplanner.android.rulebook.timesheetLineAmountsShown
import us.projectplanner.android.rulebook.timesheetLineReviewActionsAllowed
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetSnapshotMoneyRowsCurrent
import us.projectplanner.android.rulebook.timesheetSnapshotReady
import us.projectplanner.android.rulebook.timesheetTotals

/** The sheet a reviewer decides on or signs off, and the inputs its figures came from. The sheet itself is read fresh by the saver. */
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
    /** The person's signature on the page (`timesheetLoadedSheet`'s `operativeSignedAt`): a sign-off stands only beside this one. */
    val shownPersonSignedAt: String?,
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
    /** Late extras may be decided (each still asks `timesheetLateExtraReviewable`). */
    val lateExtrasOpen: Boolean,
    val signedEntriesChanged: Boolean,
    /** The sheet waits for the line manager because its pay changed. */
    val payChanged: Boolean,
    /** What changed, in the reviewer's words. */
    val message: String?,
)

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
    return ReviewStanding(
        canReview = canReview,
        managerSigned = managerSigned,
        waitingForLineManager = forLineManager,
        waitingForPerson = actions.personMaySignAgain,
        lateExtrasOnly = lateOnly,
        reopened = reopened,
        bookingsReopened = actions.rebuildSnapshot && bookingsChanged != false,
        mayCounterSign = canReview && actions.lineManagerMayCounterSign,
        lateExtrasOpen = open && managerSigned,
        signedEntriesChanged = entriesChanged,
        payChanged = forLineManager && (row["payChangedBookingIds"] as? JsonArray)?.isNotEmpty() == true,
        message = row.text("reviewerMessage")?.takeIf(String::isNotBlank),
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
    /** `timesheetLabourLineReviewActions`, while the sheet is open for review. */
    val canApprove: Boolean,
    val canRemoveBooking: Boolean,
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
)

/**
 * Works out [ManagerSheet] (parity A67; iOS `OperativeTimesheetReviewView`). The lines are the ones the person's own sheet
 * shows ([OwnTimesheetLabour]); the decisions, the totals and what may be pressed are the rulebook's. Until the pay run's
 * bookings and pay have come from the server nothing may be decided or signed: whether the bookings changed since the person
 * signed is not known yet, and not known never counts as unchanged. Null: no rulebook answer.
 */
class ManagerSheetBuilder(private val engine: RulebookEngine, private val timeZone: String, private val currency: String) {

    /**
     * [stored] is the document as stored, [sheet] it with its entries as `parseTimesheetEntries` reads them, [loaded]
     * `timesheetLoadedSheet` of it, [viewer] the reviewer's users row.
     */
    suspend fun build(
        request: ManagerSheetRequest, stored: JsonObject, sheet: JsonObject, loaded: JsonObject, viewer: JsonObject, isRevision: Boolean,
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
        if (ready.flag("ready") != true) return notYet(ManagerWait(ready.text("message") ?: return null, failed = ready.flag("failed") == true))
        val policyState = engine.parsePayrollTimePolicyState(inputs.organization, timeZone) ?: return null
        val labourRules = OwnTimesheetLabour(engine, timeZone)
        val linesInput = labourRules.linesInput(inputs, policyState, request.startDayKey, request.endDayKey)
        val worked = engine.timesheetPayrollLines(linesInput) ?: return null
        if (worked.flag("calculationFailed") != false) {
            return notYet(ManagerWait(engine.textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: return null, failed = true))
        }
        val payroll = (worked["lines"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
        val change = engine.signedTimesheetChangeForPeriod(changeInput(linesInput, loaded, request.who.subjectSelfSigned)) ?: return null
        val standing = engine.reviewStanding(stored, change, request.who) ?: return null

        // The line manager's decisions count here once they have signed and while they review (iOS `applyLiveReview`).
        val decisionsApply = managerSigned || standing.canReview
        val labour = labourRules.build(
            inputs, sheet, request.startDayKey, request.endDayKey, currency,
            managerSigned = decisionsApply, operativeSigned = true, selfSigned = request.who.subjectSelfSigned, isRevision = isRevision,
        ) ?: return null
        // The same inputs were ready and worked out just above.
        if (labour !is SheetLabour.Ready) return null
        val late = lateExtras(loaded, standing.lateExtrasOpen, exportedAtStored) ?: return null
        return ManagerSheet(
            wait = null,
            lines = lines(labour.lines, payroll, stored, decisionsApply, standing) ?: return null,
            totals = totals(
                request, stored, sheet, payroll, standing, decided = decisionsApply || isRevision, exportedAtStored,
                shiftCount = (worked["shiftCount"] as? JsonPrimitive)?.intOrNull ?: return null,
            ) ?: return null,
            notices = buildList {
                standing.message?.let { add(SheetNotice("change", it)) }
                if (payroll.any { it.flag("isOverlapping") == true }) add(SheetNotice("overlap", engine.overlappingBookingNote(true) ?: return null))
            },
            canReview = standing.canReview,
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
            waitingForPerson = standing.waitingForPerson,
        )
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
        val multiplied = engine.parseMultipliedHoursTexts(rows.map { it.text("details").orEmpty() }) ?: return null
        var next = 0
        return shown.mapIndexed { i, line ->
            ManagerLabourLine(
                id = line.id,
                dayKey = line.dayKey,
                title = line.title,
                times = line.times,
                calculation = if (rows[i].flag("isOvertimeLine") == true && multiplied[i] != null) line.hours else "",
                overlapping = line.overlapping,
                removed = line.removed || amounts[i].decision == TimesheetEntryDecisions.DECLINED,
                decision = amounts[i].decision.orEmpty(),
                amount = money[next++],
                amountWas = if (shownAmounts[i].was != null) money[next++] else null,
                canApprove = standing.canReview && actions[i].approve,
                canRemoveBooking = standing.canReview && actions[i].removeBooking,
            )
        }
    }

    private suspend fun totals(
        request: ManagerSheetRequest, stored: JsonObject, sheet: JsonObject, payroll: List<JsonObject>, standing: ReviewStanding,
        decided: Boolean, exportedAtStored: Boolean, shiftCount: Int,
    ): ManagerTotals? {
        val copy = sheet["weeklyReportOverride"] as? JsonObject
        val figures = when {
            copy == null -> sheet
            // Its bookings changed since it was signed: priced from the live bookings, never the old signed copy.
            standing.bookingsReopened -> JsonObject(sheet - "weeklyReportOverride")
            else -> {
                val current = MONEY_LISTS.filter { copy[it] is JsonArray }.associateWith { name ->
                    engine.timesheetSnapshotMoneyRowsCurrent(stored, copy.getValue(name) as JsonArray, request.documentId, exportedAtStored) ?: return null
                }
                JsonObject(sheet + ("weeklyReportOverride" to JsonObject(copy + current)))
            }
        }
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
                    evidenceCount = engine.claimEvidenceCountText((row["evidence"] as? JsonArray)?.size ?: 0) ?: return null,
                    decidedAmount = money[1],
                    editAmount = revised ?: own,
                    editAmountText = money[2],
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

        private val MONEY_LISTS = listOf("priceWork", "expenses")
        private val ENTRY_LISTS = listOf("priceWorkEntries", "expenseEntries")
        private val MONEY_FIGURES = listOf("standardLabour", "overtimeLabour", "labour", "priceWork", "expenses", "total")
    }
}

private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
