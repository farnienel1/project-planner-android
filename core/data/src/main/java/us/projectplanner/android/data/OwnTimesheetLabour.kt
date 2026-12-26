package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TimesheetDecisionsApply
import us.projectplanner.android.rulebook.TimesheetLineAmount
import us.projectplanner.android.rulebook.TimesheetTotalsShown
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMoneyEach
import us.projectplanner.android.rulebook.formatOverviewHoursEach
import us.projectplanner.android.rulebook.liveDayRateOvertimeTexts
import us.projectplanner.android.rulebook.multipliedHoursText
import us.projectplanner.android.rulebook.overlappingBookingNote
import us.projectplanner.android.rulebook.overlayPayProfile
import us.projectplanner.android.rulebook.ownTimesheetManagerBookings
import us.projectplanner.android.rulebook.parseMultipliedHoursTexts
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.parseTimesheetStatusFields
import us.projectplanner.android.rulebook.payrollLineReviews
import us.projectplanner.android.rulebook.signedTimesheetActions
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDaysForPerson
import us.projectplanner.android.rulebook.timesheetEntryEffectiveAmount
import us.projectplanner.android.rulebook.timesheetEntryFingerprintMap
import us.projectplanner.android.rulebook.timesheetHoursRateLines
import us.projectplanner.android.rulebook.timesheetLineAmountsShown
import us.projectplanner.android.rulebook.timesheetLineDisplayOrder
import us.projectplanner.android.rulebook.timesheetLineDisplays
import us.projectplanner.android.rulebook.timesheetLineIsEmptyStandardParts
import us.projectplanner.android.rulebook.timesheetLinesAsSigned
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetRateMissingNote
import us.projectplanner.android.rulebook.timesheetSignedLiveLines
import us.projectplanner.android.rulebook.timesheetSnapshotMoneyRowsCurrent
import us.projectplanner.android.rulebook.timesheetSnapshotNeedsRebuild
import us.projectplanner.android.rulebook.timesheetSnapshotReady
import us.projectplanner.android.rulebook.timesheetTotalsShown

/** What a labour line's rate reads as (iOS `InvoiceLineItem.timesheetRateAnnotation`): the words are the screen's. */
sealed interface SheetLineRate {
    data object Paye : SheetLineRate
    data object NotSet : SheetLineRate
    data class PerDay(val money: String) : SheetLineRate
    data class PerHour(val money: String) : SheetLineRate
}

/**
 * One labour line of the person's own sheet as iOS `MyTimesheetView` shows it ("This period"). Every figure is the
 * rulebook's (`timesheetPayrollLines`, `timesheetLineDisplay`, `payrollLineReview`, `timesheetEntryEffectiveAmount`,
 * `timesheetLineAmountShown`, `liveDayRateOvertimeText`, `formatMoney`).
 */
data class SheetLabourLine(
    val id: String,
    val dayKey: String,
    /** `timesheetLineDisplay` title ("J-1 · Station Rd"). */
    val title: String,
    /** `timesheetLineDisplay` times ("Full day 07:30–16:00"), '' when none. */
    val times: String,
    /** The hours part ("8h", "3h × 2 = 6h"); unused when [overtimeText] is set. */
    val hours: String,
    val rate: SheetLineRate,
    /**
     * A day-rate overtime line's whole text (`liveDayRateOvertimeText`), or "1.00 day · Rate not set" on a day this company has no
     * rate for (`timesheetHoursRateLine`), else null (the hours · rate wording).
     */
    val overtimeText: String?,
    /** PAYE or no rate: the rate line is orange (iOS `shouldHighlightRateInOrange`). */
    val rateHighlighted: Boolean,
    val overlapping: Boolean,
    /** `timesheetLineAmountShown`: what the line manager's decision pays once they signed, else the line's own amount. */
    val amount: String,
    /**
     * Struck through: a line the line manager declined, or the 0h / £0 standard part kept beside its booking's declined
     * overtime line (`timesheetLineShownDeclined`, owner choice 6).
     */
    val removed: Boolean,
    /** The line's own amount, struck through above [amount], when the line manager edited or declined it; else null. */
    val amountWas: String? = null,
    /** `declined` or `edited` when [amountWas] is there (iOS colours the new amount by it). */
    val decision: String = "",
)

/** The "This period" figures (`timesheetTotalsShown`), formatted. */
data class SheetLabourTotals(
    val labour: String,
    /** Null when the rulebook's extras and submitted extras are both 0. */
    val extras: String?,
    val total: String,
    /** The extras row's words: "Extras (price work & expenses)", "Approved extras" once the line manager signed. */
    val extrasLabel: String,
    /** Price work and expenses apart, as the Sign Timesheet page lists them (iOS `SignTimesheetView`). */
    val priceWork: String,
    val expenses: String,
    /** The extras as the person entered them, struck through above [extras], when the line manager changed them. */
    val extrasWas: String? = null,
    /** "Includes line manager adjustments", or null when they moved nothing. */
    val note: String? = null,
)

/** A notes-card row of a sheet (iOS `TimesheetNoticeRow`): amber, or blue ([info]). */
data class SheetNotice(val id: String, val text: String, val info: Boolean = false)

/**
 * Which pay input could not be read (iOS `PayInputsLoad.blockMessage`): the pay-rate history, or the person's private pay.
 * [NOT_READ]: the read of what this company pays somebody whose own company is another one failed, which is never "Rate not
 * set" nor a refusal: the rulebook's own words say it (`PAY_NOT_READ_MESSAGE`, RULEBOOK §8, 1.189.0).
 */
enum class PayInputFailed { HISTORY, PROFILE, NOT_READ }

/** What a sheet says while it waits for its pay: [loading] (`timesheetSnapshotReady`'s), or that the read [failed] in the rulebook's words. Null: no answer. */
internal suspend fun RulebookEngine.payWaitMessage(loading: String?, failed: PayInputFailed?): String? =
    if (failed == PayInputFailed.NOT_READ) textConstant("PAY_NOT_READ_MESSAGE") else loading

/** The labour part of the person's own sheet. */
sealed interface SheetLabour {
    /**
     * The pay run's bookings or pay inputs are not in yet (`timesheetSnapshotReady`'s words); [failed]: the bookings' read
     * failed. [payFailed]: a pay input's did, for which the rulebook has only its "loading" words.
     */
    data class Waiting(val message: String, val failed: Boolean, val payFailed: PayInputFailed? = null) : SheetLabour

    /** The rules could not work the lines out (`calculationFailed`): `TIMESHEET_LINES_FAILED_MESSAGE`, never £0 shown as real. */
    data class Failed(val message: String) : SheetLabour

    data class Ready(
        val lines: List<SheetLabourLine>,
        val totals: SheetLabourTotals,
        val notices: List<SheetNotice>,
        /** `signedTimesheetActions` of `signedTimesheetChangeForPeriod`: the person must review and sign again (`personMaySignAgain`). */
        val mustSignAgain: Boolean,
        /**
         * The rule reopened the sheet for its bookings or pay (`reopened`, and not only late extras or signed entries:
         * `bookingsChanged`), so it is priced live and the line manager's old signature no longer stands (iOS hides it).
         */
        val reopened: Boolean = false,
        /** `signedTimesheetChangeForPeriod`'s answer; null when nobody has signed ([OwnSheetCards]). */
        val change: JsonObject? = null,
        /** `timesheetPayrollLines`' lines, as the figures take them ([OwnSheetCards]): what was signed stands ([linesAsSigned]). */
        val payrollLines: List<JsonObject> = emptyList(),
        /**
         * The lines of every booking as they are priced today, the ones that are not on this sheet too
         * ([OwnLabourInputs.ownManagerDays]): only for what changed since it was signed ([OwnSheetCards]).
         */
        val linesOfEveryBooking: List<JsonObject> = payrollLines,
        /**
         * Worked out from the last bookings the phone has, because no signal brought the server's (RULEBOOK §2 "Read-only
         * offline"; the iPhone draws them too): what is still waited for. They are only shown: nothing is signed, saved,
         * corrected or judged "changed since signed" from them (`timesheetSnapshotReady`, §8). [totals] are not even shown:
         * the phone may hold only some days of the pay run, or one of the two kinds of booking, and nothing tells which.
         * Null: the server's own.
         */
        val held: Waiting? = null,
        /** The signed copy was frozen with no labour lines ([signedCopyNeedsRebuild]): the totals are the live bookings'. */
        val copyBeingRebuilt: Boolean = false,
        /** The line manager's decisions count in [totals] (`timesheetDecisionsApply(…).inTotals`); the person's document is made the same way. */
        val decidedInTotals: Boolean = false,
        /**
         * "Rate not set for 2 days, so the total does not include them." (`timesheetRateMissingNote`), read before anybody signs;
         * it stops nothing. Only for somebody whose own company is another one.
         */
        val rateNote: String? = null,
    ) : SheetLabour
}

/** The money lists of a signed copy (`weeklyReportOverride`), beside its labour lines. */
private val SIGNED_MONEY_LISTS = listOf("priceWork", "expenses")

/** The sheet its figures are worked out from ([sheetForFigures]). */
internal data class FiguresSheet(
    val sheet: JsonObject,
    /** Its signed copy was frozen with no labour lines ([signedCopyNeedsRebuild]), so the figures are the live bookings'. */
    val beingRebuilt: Boolean = false,
)

/**
 * Whether the signed [copy] of a sheet was frozen with no labour lines and is to be built again (`timesheetSnapshotNeedsRebuild`,
 * RULEBOOK §8 1.43.0). When it was exported and when the line manager signed are read from the [stored] sheet as everywhere
 * (`parseTimesheetStatusFields`); [liveLines] are `timesheetPayrollLines`' lines, as `timesheetSignedLiveLines` reads them.
 * Null: no rulebook answer.
 */
internal suspend fun RulebookEngine.signedCopyNeedsRebuild(stored: JsonObject, copy: JsonObject, liveLines: JsonArray): Boolean? {
    val fields = parseTimesheetStatusFields(stored) ?: return null
    val sheet = JsonObject(mapOf(
        "weeklyReportOverride" to copy,
        "exportedAt" to (fields["exportedAtMs"] ?: JsonNull),
        "managerSignedAt" to (fields["managerSignedAtMs"] ?: JsonNull),
    ))
    return timesheetSnapshotNeedsRebuild(sheet, timesheetSignedLiveLines(liveLines) ?: return null)
}

/**
 * The [sheet] as its figures are worked out (web `draftForFiguresWithRebuild`, `draftForFigures`). A signed copy frozen with no
 * labour lines ([signedCopyNeedsRebuild]) is never shown: labour would read £0. With [bookingsReopened] (its bookings changed
 * since it was signed) the copy is stale. Both are priced from the [liveLines]. Else the copy counts, with its money rows as
 * they stand now (`timesheetSnapshotMoneyRowsCurrent`): an approved late extra that was deleted or declined since leaves the
 * total at once, not at the line manager's next save. [stored] is the document as stored. Null without an answer.
 */
internal suspend fun RulebookEngine.sheetForFigures(
    stored: JsonObject, sheet: JsonObject, documentId: String, exportedAtStored: Boolean?, bookingsReopened: Boolean, liveLines: JsonArray,
): FiguresSheet? {
    val copy = sheet["weeklyReportOverride"] as? JsonObject ?: return FiguresSheet(sheet)
    val beingRebuilt = signedCopyNeedsRebuild(stored, copy, liveLines) ?: return null
    if (beingRebuilt || bookingsReopened) return FiguresSheet(JsonObject(sheet - "weeklyReportOverride"), beingRebuilt)
    val current = SIGNED_MONEY_LISTS.filter { copy[it] is JsonArray }.associateWith { name ->
        timesheetSnapshotMoneyRowsCurrent(stored, copy.getValue(name) as JsonArray, documentId, exportedAtStored) ?: return null
    }
    return FiguresSheet(JsonObject(sheet + ("weeklyReportOverride" to JsonObject(copy + current))))
}

/**
 * What says which of the person's days from when they were a manager are on their own sheet (`ownTimesheetManagerBookings`,
 * RULEBOOK §8 1.183.0), beside the sheet, its change and the bookings.
 */
data class OwnManagerDays(
    /** The person's account: the rule's `personId`. */
    val accountId: String,
    /** Their other stored timesheets, without the open one and its other versions; null: not read, or it failed. */
    val otherSheets: List<JsonObject>?,
    /** Those are read, or the read failed. Until then nothing is signed: another sheet may already have paid the day. */
    val answered: Boolean,
)

/**
 * The reads behind the person's labour lines, as the rulebook takes them (`timesheetPayrollLines`). Bookings and
 * operatives are the readers' rows (`parseBookings`, `parseManagerSiteBookings`, `parseOperatives`); [person] is the
 * person's users row (`parseUserDocument`).
 */
data class OwnLabourInputs(
    val person: JsonObject,
    /** The person's private pay profile (`parsePayProfileDocument`), or null with `privatePay` off or none stored. */
    val payProfile: JsonObject?,
    /** Every users id on the person's email; null: the rule works them out from [roster]. */
    val aliasUserIds: List<String>?,
    val roster: List<JsonObject>,
    val bookings: List<JsonObject>,
    val managerSiteBookings: List<JsonObject>,
    val operatives: List<JsonObject>,
    val jobs: List<JsonObject>,
    val payRateHistory: List<JsonObject>,
    val organization: JsonObject,
    /** The bookings arrived from the server, and so did an answer about the job of each one in the pay run and [ownManagerDays]'. */
    val bookingsLoaded: Boolean,
    val bookingsFailed: Boolean,
    /** The bookings came from the server ([signedTimesheetChangeForPeriod]'s `liveLoaded`). */
    val bookingsFromServer: Boolean,
    val payProfileLoaded: Boolean,
    val rateHistoryLoaded: Boolean,
    /** Not loaded because its read failed, not because it is still to come. */
    val payFailed: PayInputFailed? = null,
    /**
     * Only on the own sheet of somebody who does not read every booking, when its days hold a manager site booking: the
     * rulebook then says which of [managerSiteBookings] are on the sheet ([OwnTimesheetLabour.ownSheetInput]). Null
     * everywhere else (a manager's sheet, a reviewer's page, the lists, the export): all of them count, as before.
     */
    val ownManagerDays: OwnManagerDays? = null,
    /**
     * The person's own company is another one (`ownCompanyIsAnother`): a day without a rate here is "Rate not set", and a
     * signed sheet keeps the figures it was signed with (RULEBOOK §8, 1.189.0).
     */
    val otherCompanyPerson: Boolean = false,
)

/**
 * [lines] (`timesheetPayrollLines`) as a [sheet] shows, totals, stores, draws and exports them: on somebody whose own company is another one
 * a day keeps the amount it was signed at (`timesheetLinesAsSigned`). [change]: `signedTimesheetChangeForPeriod`'s answer, which
 * is itself always asked of today's lines; null: nobody signed, or the [sheet] is the one being signed now. Null: no answer.
 */
internal suspend fun RulebookEngine.linesAsSigned(inputs: OwnLabourInputs, lines: JsonArray, sheet: JsonObject?, change: JsonObject? = null): JsonArray? =
    if (!inputs.otherCompanyPerson) lines else timesheetLinesAsSigned(lines, sheet, change)

/**
 * The person's own sheet's labour (parity A65; iOS `MyTimesheetView` "This period", its totals and notes card), worked
 * out by the rulebook. Kotlin passes inputs and shapes answers; null means the engine had no answer ("Couldn't load the
 * rules — try again").
 *
 * - Lines: `timesheetPayrollLines` (1.136.0, P232), shown in `timesheetLineDisplayOrder`, worded by `timesheetLineDisplay`.
 * - Reviews: while the line manager's decisions count (`timesheetDecisionsApply(...).onLines`), `payrollLineReview` and `timesheetEntryEffectiveAmount` per line, shown as
 *   `timesheetLineAmountShown` says (the new amount, the old one struck through).
 * - Totals: `timesheetTotalsShown` over `timesheetTotals` (`decided` while the decisions count in the totals, `.inTotals`, else `raw`: RULEBOOK §8), with `timesheetDaysForPerson`
 *   and `timesheetEntryFingerprintMap`; a sheet whose bookings changed since signing, or whose signed copy was frozen with no
 *   labour lines, is priced live ([sheetForFigures]).
 * - Changed since signed: `signedTimesheetChangeForPeriod`; overlaps: `overlappingBookingNote(false)`.
 * - The days of somebody who was a manager and is not any more: `ownTimesheetManagerBookings` ([ownSheetInput], 1.183.0). The
 *   lines, totals, signature and documents are made from its answer; what changed since signing is asked of every booking.
 */
class OwnTimesheetLabour(private val engine: RulebookEngine, private val timeZone: String) {

    /**
     * [sheet] is the stored sheet with its entries as `parseTimesheetEntries` reads them; [start] / [end] the pay run.
     * [managerSigned], [selfSigned] and [decisions] are the sheet's (`isTimesheetManagerSigned`, `timesheetSelfSigned`,
     * `timesheetDecisionsApply`). [documentId] is the sheet's; null on a reviewer's page, which works out its own totals.
     * [lastKnown]: there is no signal, so the lines of the bookings the phone has are shown, [SheetLabour.Ready.held]. Not
     * when it has none for this pay run (never "no bookings" from a phone that cannot know), nor without the person's pay.
     */
    suspend fun build(
        inputs: OwnLabourInputs,
        sheet: JsonObject,
        start: String,
        end: String,
        currency: String,
        managerSigned: Boolean,
        operativeSigned: Boolean,
        selfSigned: Boolean,
        decisions: TimesheetDecisionsApply,
        documentId: String?,
        lastKnown: Boolean = false,
    ): SheetLabour? {
        val ready = engine.timesheetSnapshotReady(
            bookingsLoaded = inputs.bookingsLoaded,
            bookingsFailed = inputs.bookingsFailed,
            payProfileLoaded = inputs.payProfileLoaded,
            rateHistoryLoaded = inputs.rateHistoryLoaded,
        ) ?: return null
        val held = if (ready.flag("ready") == true) null else {
            SheetLabour.Waiting(engine.payWaitMessage(ready.text("message"), inputs.payFailed) ?: return null, failed = ready.flag("failed") == true, payFailed = inputs.payFailed)
        }
        if (held != null && !(lastKnown && inputs.payProfileLoaded && inputs.payFailed == null)) return held
        val policyState = engine.parsePayrollTimePolicyState(inputs.organization, timeZone) ?: return null
        val linesInput = linesInput(inputs, policyState, start, end)
        val everyResult = engine.timesheetPayrollLines(linesInput) ?: return null
        if (everyResult.flag("calculationFailed") == true) {
            return held ?: SheetLabour.Failed(engine.textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: return null)
        }
        val everyLine = (everyResult["lines"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
        if (held != null && everyLine.isEmpty()) return held

        // Changed since signed (1.47.0 / 1.136.0): only once the person or the line manager has signed.
        val change: JsonObject? = if (operativeSigned || managerSigned || sheet["weeklyReportOverride"] is JsonObject) {
            val input = JsonObject(linesInput + mapOf(
                "sheet" to sheet,
                "liveLoaded" to JsonPrimitive(inputs.bookingsFromServer),
                "payLoaded" to JsonPrimitive(held == null),
                "selfSigned" to JsonPrimitive(selfSigned),
            ))
            when (val answer = engine.signedTimesheetChangeForPeriod(input) ?: return null) {
                is JsonObject -> answer
                else -> null
            }
        } else null
        // From here on the bookings that are on the sheet: every one, but for the days of somebody who was a manager (1.183.0).
        val today = if (inputs.ownManagerDays == null) everyLine else {
            val result = engine.timesheetPayrollLines(ownSheetInput(linesInput, inputs.ownManagerDays, sheet, change) ?: return null) ?: return null
            if (result.flag("calculationFailed") == true) {
                return held ?: SheetLabour.Failed(engine.textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: return null)
            }
            (result["lines"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
        }
        if (held != null && today.isEmpty()) return held
        // What was signed stands: asked after the comparison, which is of today's lines.
        val lines = engine.linesAsSigned(inputs, JsonArray(today), sheet, change)?.map { it as? JsonObject ?: return null } ?: return null
        val rateNote = if (inputs.otherCompanyPerson) (engine.timesheetRateMissingNote(JsonArray(lines)) ?: return null).value else null
        val mustSignAgain = change != null && (engine.signedTimesheetActions(change) ?: return null).personMaySignAgain
        val reopened = change?.flag("reopened") == true && change.flag("bookingsChanged") != false
        val figures = if (documentId == null) FiguresSheet(sheet)
        else engine.sheetForFigures(sheet, sheet, documentId, exportedAtStored = null, bookingsReopened = reopened, liveLines = JsonArray(lines)) ?: return null

        // The line manager's labour decisions, while they count here (iOS `TimesheetDraftAdjustments`).
        val storedReviews = sheet["payrollLineReviews"] as? JsonObject
        val reviews: List<JsonElement> = if (decisions.onLines && storedReviews != null && storedReviews.isNotEmpty()) {
            engine.payrollLineReviews(storedReviews, lines) ?: return null
        } else lines.map { JsonNull }
        val effective = lines.mapIndexed { i, line ->
            val review = reviews[i] as? JsonObject ?: return@mapIndexed null
            val amount = line.number("amount") ?: 0.0
            val decision = review.text("decision").orEmpty()
            engine.timesheetEntryEffectiveAmount(decision, review.number("revisedAmount"), amount) ?: return null
        }

        // Display order with each line at the rulebook's effective amount (`timesheetEntryEffectiveAmount`). Empty
        // standard parts are kept back first, then dropped unless their booking's overtime line was declined
        // (`timesheetLineShownDeclined`: empty among every line, not empty once the declined overtime lines are left out).
        val declined = reviews.map { (it as? JsonObject)?.text("decision") == "declined" }
        val orderRows = lines.mapIndexed { i, line -> effective[i]?.let { JsonObject(line + ("amount" to JsonPrimitive(it))) } ?: line }
        val ordered = engine.timesheetLineDisplayOrder(orderRows, hideEmptyStandardParts = false) ?: return null
        val standard = ordered.filter { lines[it].flag("isOvertimeLine") != true }
        val emptyAmongAll = engine.timesheetLineIsEmptyStandardParts(standard, orderRows) ?: return null
        val keptRows = orderRows.filterIndexed { i, line -> !(declined[i] && line.flag("isOvertimeLine") == true) }
        val keptIndex = orderRows.indices.filter { i -> !(declined[i] && orderRows[i].flag("isOvertimeLine") == true) }
        val emptyIgnoringDeclined = engine.timesheetLineIsEmptyStandardParts(standard.map { keptIndex.indexOf(it) }, keptRows) ?: return null
        val shownDeclined = mutableSetOf<Int>()
        val hidden = mutableSetOf<Int>()
        standard.forEachIndexed { k, index ->
            if (emptyAmongAll[k]) { if (emptyIgnoringDeclined[k]) hidden += index else shownDeclined += index }
        }
        val shown = ordered.filter { it !in hidden }.map { lines[it] to it }

        val displays = engine.timesheetLineDisplays(
            shown.map { (line, _) ->
                JsonObject(mapOf(
                    "jobNumber" to (line["jobNumber"] ?: JsonNull),
                    "projectName" to (line["projectName"] ?: JsonNull),
                    "details" to (line["details"] ?: JsonNull),
                    "dayKey" to (line["dayKey"] ?: JsonNull),
                ))
            },
            policyState,
        ) ?: return null
        val multiplied = engine.parseMultipliedHoursTexts(shown.map { (line, _) -> line.text("details").orEmpty() }) ?: return null
        val overtimeRows = shown.mapIndexed { i, (line, _) -> dayRateOvertimeRow(line, multiplied[i]) }
        val overtimeAsked = overtimeRows.filterNotNull()
        val overtimeTexts = engine.liveDayRateOvertimeTexts(overtimeAsked, currency) ?: return null
        var asked = 0
        val noRate = shown.map { (line, _) -> line }.filter { it.flag("rateMissing") == true }
        val noRateTexts = (engine.timesheetHoursRateLines(noRate, currency) ?: return null).iterator()
        val overtimeText = overtimeRows.mapIndexed { i, row ->
            val worked = if (row == null) null else overtimeTexts[asked++]
            if (shown[i].first.flag("rateMissing") == true) noRateTexts.next() else worked
        }

        // iOS `CanonicalBusinessEngine.payLineHoursText`: an overtime line's own sum, else its hours ("8h", "5.25h").
        val paidHours = engine.formatOverviewHoursEach(shown.map { (line, _) -> line.number("paidHours") ?: 0.0 }) ?: return null
        val hours = shown.mapIndexed { i, (line, _) ->
            val parts = multiplied[i]
            if (line.flag("isOvertimeLine") == true && parts != null) engine.multipliedHoursText(parts) ?: return null
            else "${paidHours[i]}h"
        }

        // What each line shows: its own amount, or what the line manager's decision pays with the old amount beside it.
        val amountsShown = engine.timesheetLineAmountsShown(
            shown.map { (line, index) ->
                val own = line.number("amount") ?: 0.0
                TimesheetLineAmount(own, effective[index] ?: own, (reviews[index] as? JsonObject)?.text("decision"))
            },
            decisionsApply = decisions.onLines,
        ) ?: return null

        // Money, formatted in one trip: each line's amounts and rate.
        val amounts = mutableListOf<Double>()
        fun slot(value: Double): Int { amounts += value; return amounts.size - 1 }
        data class Slots(val amount: Int, val was: Int?, val rate: Int?)
        val slots = shown.mapIndexed { i, (line, _) ->
            val hourly = line.text("payrollBasis") == "hourly"
            val rate = if (hourly) line.number("hourlyRate") else line.number("dayRate")
            Slots(slot(amountsShown[i].amount), amountsShown[i].was?.let(::slot), rate?.let(::slot))
        }

        // Totals: `timesheetTotalsShown`, `timesheetTotals` as iOS `TimesheetTotalsSource.totals` with the words beside them.
        val days = days(inputs, start, end) ?: return null
        val entries: List<JsonElement> = (sheet["priceWorkEntries"] as? JsonArray ?: JsonArray(emptyList())) + (sheet["expenseEntries"] as? JsonArray ?: JsonArray(emptyList()))
        val fingerprints = engine.timesheetEntryFingerprintMap(entries.mapNotNull { it as? JsonObject }) ?: return null
        // RULEBOOK §8 "Timesheet totals": `decided` while the decisions count in them, else `raw`.
        val totalsShown = totals(figures.sheet, lines, decisions.inTotals, managerSigned, days, fingerprints) ?: return null
        val owner = totalsShown.totals
        val labour = owner.number("labour") ?: return null
        val priceWork = owner.number("priceWork") ?: return null
        val expenses = owner.number("expenses") ?: return null
        val extras = totalsShown.extras
        val submittedExtras = owner.number("submittedExtras") ?: return null
        val total = owner.number("total") ?: return null
        val labourSlot = slot(labour)
        val priceWorkSlot = slot(priceWork)
        val expensesSlot = slot(expenses)
        val extrasSlot = slot(extras)
        val extrasWasSlot = totalsShown.extrasWas?.let(::slot)
        val totalSlot = slot(total)
        val money = engine.formatMoneyEach(amounts, currency) ?: return null

        val shownLines = shown.mapIndexed { i, (line, index) ->
            val was = slots[i].was?.let(money::get)
            val hasRate = line.flag("hasRate") == true
            val paye = line.flag("isPayeDay") == true
            val rateSlot = slots[i].rate
            val rate = when {
                paye -> SheetLineRate.Paye
                !hasRate || rateSlot == null -> SheetLineRate.NotSet
                line.text("payrollBasis") == "hourly" -> SheetLineRate.PerHour(money[rateSlot])
                else -> SheetLineRate.PerDay(money[rateSlot])
            }
            SheetLabourLine(
                id = line.text("id").orEmpty(),
                dayKey = line.text("dayKey").orEmpty(),
                title = displays[i].text("title").orEmpty(),
                times = displays[i].text("times").orEmpty(),
                hours = hours[i],
                rate = rate,
                overtimeText = overtimeText[i],
                rateHighlighted = paye || !hasRate,
                overlapping = line.flag("isOverlapping") == true,
                amount = money[slots[i].amount],
                removed = index in shownDeclined || declined[index],
                amountWas = was,
                decision = if (was != null) (reviews[index] as? JsonObject)?.text("decision").orEmpty() else "",
            )
        }

        val notices = buildList {
            if (mustSignAgain) {
                val text = change?.text("message") ?: engine.textConstant("SIGNED_TIMESHEET_CHANGED_MESSAGE") ?: return null
                add(SheetNotice("change", text))
            }
            if (lines.any { it.flag("isOverlapping") == true }) add(SheetNotice("overlap", engine.overlappingBookingNote(false) ?: return null))
        }
        return SheetLabour.Ready(
            lines = shownLines,
            totals = SheetLabourTotals(
                labour = money[labourSlot],
                priceWork = money[priceWorkSlot],
                expenses = money[expensesSlot],
                extras = if (extras != 0.0 || submittedExtras != 0.0) money[extrasSlot] else null,
                total = money[totalSlot],
                extrasLabel = totalsShown.extrasLabel,
                extrasWas = extrasWasSlot?.let(money::get),
                note = totalsShown.note,
            ),
            notices = notices,
            mustSignAgain = mustSignAgain,
            reopened = reopened,
            change = change,
            payrollLines = lines,
            linesOfEveryBooking = everyLine,
            // Never saved from what the phone has.
            copyBeingRebuilt = figures.beingRebuilt && held == null,
            held = held,
            decidedInTotals = decisions.inTotals,
            rateNote = rateNote,
        )
    }

    /**
     * The days of the period that count on the person's timesheet (`timesheetDaysForPerson`): labour, price work and expenses
     * dated on another one, a PAYE day, are left out of its totals and its PDF. Pay type is private pay, so the pay profile is
     * laid over their users row first (`overlayPayProfile`), as `timesheetPayrollLines` does itself with the same two inputs;
     * with `privatePay` off, or no profile, there is none to lay (web `userWithPayProfile`).
     */
    internal suspend fun days(inputs: OwnLabourInputs, start: String, end: String): List<String>? {
        val row = timesheetPerson(inputs.person)
        val person = if (inputs.payProfile == null) row else engine.overlayPayProfile(row, inputs.payProfile) ?: return null
        return engine.timesheetDaysForPerson(person, start, end, timeZone)
    }

    private suspend fun totals(
        sheet: JsonObject, lines: List<JsonObject>, decided: Boolean, managerSigned: Boolean, days: List<String>, fingerprints: JsonObject,
    ): TimesheetTotalsShown? =
        engine.timesheetTotalsShown(JsonObject(buildMap {
            put("sheet", sheet)
            put("payrollLines", JsonArray(lines))
            put("extrasMode", JsonPrimitive(if (decided) "decided" else "raw"))
            put("timeZone", JsonPrimitive(timeZone))
            put("applyLabourReviews", JsonNull)
            put("timesheetDays", JsonArray(days.map(::JsonPrimitive)))
            if (fingerprints.isNotEmpty()) put("entryFingerprints", fingerprints)
        }), managerHasSigned = managerSigned)

    /**
     * [linesInput] with only the manager site bookings that are on the person's own sheet (`ownTimesheetManagerBookings`,
     * RULEBOOK §8 1.183.0), for its lines, its signature and its signed copy. [sheet]: the stored sheet, null when nothing is
     * stored. [change]: what changed since it was signed, asked of every booking; null when nobody signed. As it is where the
     * rule does not apply ([days] null). Null without an answer.
     */
    internal suspend fun ownSheetInput(linesInput: JsonObject, days: OwnManagerDays?, sheet: JsonObject?, change: JsonObject?): JsonObject? {
        if (days == null) return linesInput
        val every = (linesInput["managerSiteBookings"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
        val onSheet = engine.ownTimesheetManagerBookings(days.accountId, sheet, change, days.otherSheets, every) ?: return null
        return JsonObject(linesInput + ("managerSiteBookings" to JsonArray(onSheet)))
    }

    /** The `timesheetPayrollLines` input (web `rulebookPayrollLinesInput`): the readers' rows with their instants named as the rule reads them. */
    internal fun linesInput(inputs: OwnLabourInputs, policyState: JsonObject, start: String, end: String): JsonObject = JsonObject(buildMap {
        put("person", timesheetPerson(inputs.person))
        if (inputs.otherCompanyPerson) put("otherCompanyPerson", JsonPrimitive(true))
        inputs.payProfile?.let { put("payProfile", it) }
        inputs.aliasUserIds?.let { ids -> put("aliasUserIds", JsonArray(ids.map(::JsonPrimitive))) }
        put("roster", JsonArray(inputs.roster))
        put("bookings", JsonArray(inputs.bookings.map(::withInstants)))
        put("managerSiteBookings", JsonArray(inputs.managerSiteBookings.map(::withInstants)))
        put("operatives", JsonArray(inputs.operatives.map(::withInstants)))
        put("jobs", JsonArray(inputs.jobs.map { job ->
            JsonObject(mapOf("id" to (job["id"] ?: JsonNull), "jobNumber" to (job["jobNumber"] ?: JsonNull), "siteName" to (job["siteName"] ?: JsonNull)))
        }))
        put("payRateHistory", JsonArray(inputs.payRateHistory))
        put("policyState", policyState)
        put("period", JsonObject(mapOf("startDayKey" to JsonPrimitive(start), "endDayKey" to JsonPrimitive(end))))
        put("timeZone", JsonPrimitive(timeZone))
    })

    companion object {
        /**
         * The readers give instants as `…Ms`; the rule reads `date`, `createdAt`, `updatedAt` (epoch ms is read). Only
         * fields the row does not already carry are added; nothing is worked out.
         */
        internal fun withInstants(row: JsonObject): JsonObject {
            val extra = listOf("date" to "dateMs", "createdAt" to "createdAtMs", "updatedAt" to "updatedAtMs")
                .filter { (name, ms) -> row[name] == null && row[ms] is JsonPrimitive }
                .associate { (name, ms) -> name to row.getValue(ms) }
            return if (extra.isEmpty()) row else JsonObject(row + extra)
        }

        /** The person as the rule reads them: `parseUserDocument` gives the effective instant as `employmentTypeEffectiveAtMs`. */
        internal fun timesheetPerson(person: JsonObject): JsonObject {
            val ms = person["employmentTypeEffectiveAtMs"]
            return if (person["employmentTypeEffectiveAt"] == null && ms is JsonPrimitive) JsonObject(person + ("employmentTypeEffectiveAt" to ms)) else person
        }

        /**
         * The `liveDayRateOvertimeText` input of a day-rate overtime line with its own multiplier, base day rate and
         * divisor (iOS `InvoiceLineItem.applyLiveOvertimeFigures`); null for every other line.
         */
        internal fun dayRateOvertimeRow(line: JsonObject, parsed: JsonObject?): JsonObject? {
            if (line.flag("isOvertimeLine") != true || line.flag("isPayeDay") == true || line.text("payrollBasis") != "dayRate") return null
            val multiplier = line.number("otMultiplier")?.takeIf { it > 0 } ?: return null
            val base = line.number("otBaseRate")?.takeIf { it > 0 } ?: return null
            val divisor = line.number("standardDayHours")?.takeIf { it >= 1 } ?: return null
            return JsonObject(buildMap {
                put("paidHours", line["paidHours"] ?: JsonPrimitive(0))
                parsed?.get("clockHours")?.let { put("clockHours", it) }
                parsed?.get("breakHours")?.let { put("breakHours", it) }
                put("multiplier", JsonPrimitive(multiplier))
                put("dayRate", JsonPrimitive(base))
                put("dayRateHours", JsonPrimitive(divisor))
                put("amount", line["amount"] ?: JsonPrimitive(0))
            })
        }
    }
}

private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
