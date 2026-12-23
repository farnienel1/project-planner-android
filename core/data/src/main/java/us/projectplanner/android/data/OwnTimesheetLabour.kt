package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMoneyEach
import us.projectplanner.android.rulebook.liveDayRateOvertimeTexts
import us.projectplanner.android.rulebook.multipliedHoursText
import us.projectplanner.android.rulebook.overlappingBookingNote
import us.projectplanner.android.rulebook.parseMultipliedHoursTexts
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.payrollLineReviews
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDaysForPerson
import us.projectplanner.android.rulebook.timesheetEntryEffectiveAmount
import us.projectplanner.android.rulebook.timesheetEntryFingerprintMap
import us.projectplanner.android.rulebook.timesheetLineDisplayOrder
import us.projectplanner.android.rulebook.timesheetLineDisplays
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetSnapshotReady
import us.projectplanner.android.rulebook.timesheetTotals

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
 * `liveDayRateOvertimeText`, `formatMoney`).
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
    /** A day-rate overtime line's whole text (`liveDayRateOvertimeText`), else null (the hours · rate wording). */
    val overtimeText: String?,
    /** PAYE or no rate: the rate line is orange (iOS `shouldHighlightRateInOrange`). */
    val rateHighlighted: Boolean,
    val overlapping: Boolean,
    val amount: String,
    /** What the line manager's labour review pays ([decision] not approved / pending and a different amount), else null. */
    val adjustedAmount: String?,
    /** `payrollLineReview` decision once the line manager signed, else "approved". */
    val decision: String,
    /** Struck through: the line manager declined it. */
    val removed: Boolean,
)

/** The "This period" figures (`timesheetTotals`), formatted. */
data class SheetLabourTotals(
    val labour: String,
    /** Null when the sheet has no extras ([SheetLabourTotals.extras] and the submitted extras both 0). */
    val extras: String?,
    /** The extras as entered, shown struck through above [extras] when the review changed them; else null. */
    val submittedExtras: String?,
    val total: String,
    /** The line manager has signed: "Approved extras", and [includesAdjustments] may show. */
    val managerSigned: Boolean,
    /** "Includes line manager adjustments" under the total. */
    val includesAdjustments: Boolean,
)

/** A notes-card row of the person's sheet (iOS `TimesheetNoticeRow`, amber). */
data class SheetNotice(val id: String, val text: String)

/** The labour part of the person's own sheet. */
sealed interface SheetLabour {
    /** The pay run's bookings or pay inputs are not in yet (`timesheetSnapshotReady`'s words); [failed]: their read failed. */
    data class Waiting(val message: String, val failed: Boolean) : SheetLabour

    /** The rules could not work the lines out (`calculationFailed`): `TIMESHEET_LINES_FAILED_MESSAGE`, never £0 shown as real. */
    data class Failed(val message: String) : SheetLabour

    data class Ready(
        val lines: List<SheetLabourLine>,
        val totals: SheetLabourTotals,
        val notices: List<SheetNotice>,
        /** `signedTimesheetChangeForPeriod`: the person must review and sign again (`waitingFor` "person"). */
        val mustSignAgain: Boolean,
    ) : SheetLabour
}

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
    /** The bookings arrived (from the server, or the phone's copy after the offline wait). */
    val bookingsLoaded: Boolean,
    val bookingsFailed: Boolean,
    /** The bookings came from the server ([signedTimesheetChangeForPeriod]'s `liveLoaded`). */
    val bookingsFromServer: Boolean,
    val payProfileLoaded: Boolean,
    val rateHistoryLoaded: Boolean,
)

/**
 * The person's own sheet's labour (parity A65; iOS `MyTimesheetView` "This period", its totals and notes card), worked
 * out by the rulebook. Kotlin passes inputs and shapes answers; null means the engine had no answer ("Couldn't load the
 * rules — try again").
 *
 * - Lines: `timesheetPayrollLines` (1.136.0, P232), shown in `timesheetLineDisplayOrder`, worded by `timesheetLineDisplay`.
 * - Reviews: once the line manager signed, `payrollLineReview` and `timesheetEntryEffectiveAmount` per line.
 * - Totals: `timesheetTotals` (`decided` once signed off or on a revision, else `raw`), with `timesheetDaysForPerson`
 *   and `timesheetEntryFingerprintMap`; a sheet whose bookings changed since signing is priced live (iOS `draftForFigures`).
 * - Changed since signed: `signedTimesheetChangeForPeriod`; overlaps: `overlappingBookingNote(false)`.
 */
class OwnTimesheetLabour(private val engine: RulebookEngine, private val timeZone: String) {

    /**
     * [sheet] is the stored sheet with its entries as `parseTimesheetEntries` reads them; [start] / [end] the pay run.
     * [managerSigned], [selfSigned] and [revision] are the sheet's (`isTimesheetManagerSigned`, `timesheetSelfSigned`,
     * the revision number).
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
        revision: Int,
    ): SheetLabour? {
        val ready = engine.timesheetSnapshotReady(
            bookingsLoaded = inputs.bookingsLoaded,
            bookingsFailed = inputs.bookingsFailed,
            payProfileLoaded = inputs.payProfileLoaded,
            rateHistoryLoaded = inputs.rateHistoryLoaded,
        ) ?: return null
        if (ready.flag("ready") != true) {
            val message = ready.text("message") ?: return null
            return SheetLabour.Waiting(message, failed = ready.flag("failed") == true)
        }
        val policyState = engine.parsePayrollTimePolicyState(inputs.organization, timeZone) ?: return null
        val linesInput = linesInput(inputs, policyState, start, end)
        val result = engine.timesheetPayrollLines(linesInput) ?: return null
        if (result.flag("calculationFailed") == true) {
            return SheetLabour.Failed(engine.textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: return null)
        }
        val lines = (result["lines"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null

        // Changed since signed (1.47.0 / 1.136.0): only once the person or the line manager has signed.
        val change: JsonObject? = if (operativeSigned || managerSigned || sheet["weeklyReportOverride"] is JsonObject) {
            val input = JsonObject(linesInput + mapOf(
                "sheet" to sheet,
                "liveLoaded" to JsonPrimitive(inputs.bookingsFromServer),
                "payLoaded" to JsonPrimitive(true),
                "selfSigned" to JsonPrimitive(selfSigned),
            ))
            when (val answer = engine.signedTimesheetChangeForPeriod(input) ?: return null) {
                is JsonObject -> answer
                else -> null
            }
        } else null
        val mustSignAgain = change?.text("waitingFor") == "person"
        // A reopened sheet whose bookings changed is priced from the live bookings, never its stale signed copy (iOS
        // `draftForFigures`, web `draftForFigures`).
        val reopened = change?.flag("reopened") == true && change.flag("bookingsChanged") != false
        val figuresSheet = if (reopened && sheet["weeklyReportOverride"] != null) JsonObject(sheet - "weeklyReportOverride") else sheet

        // The line manager's labour decisions count once they have signed (iOS `TimesheetDraftAdjustments`).
        val storedReviews = sheet["payrollLineReviews"] as? JsonObject
        val reviews: List<JsonElement> = if (managerSigned && storedReviews != null && storedReviews.isNotEmpty()) {
            engine.payrollLineReviews(storedReviews, lines) ?: return null
        } else lines.map { JsonNull }
        val effective = lines.mapIndexed { i, line ->
            val review = reviews[i] as? JsonObject ?: return@mapIndexed null
            val amount = line.number("amount") ?: 0.0
            val decision = review.text("decision").orEmpty()
            engine.timesheetEntryEffectiveAmount(decision, review.number("revisedAmount"), amount) ?: return null
        }

        // Display order: an edited review that pays more keeps its 0h / £0 standard line (iOS `payrollLines(_:draft:)`).
        val orderRows = lines.mapIndexed { i, line ->
            val amount = line.number("amount") ?: 0.0
            val review = reviews[i] as? JsonObject
            val revised = review?.number("revisedAmount")
            if (line.flag("isOvertimeLine") != true && review?.text("decision") == "edited" && revised != null && revised > amount) {
                JsonObject(line + ("amount" to JsonPrimitive(revised)))
            } else line
        }
        val order = engine.timesheetLineDisplayOrder(orderRows) ?: return null
        val shown = order.map { lines[it] to it }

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
        val overtimeText = overtimeRows.map { row -> if (row == null) null else overtimeTexts[asked++] }

        val hours = shown.mapIndexed { i, (line, _) ->
            val parts = multiplied[i]
            if (line.flag("isOvertimeLine") == true && parts != null) engine.multipliedHoursText(parts) ?: return null
            else hoursText(line.number("paidHours") ?: 0.0)
        }

        // Money, formatted in one trip: each line's amount, rate and adjusted amount.
        val amounts = mutableListOf<Double>()
        fun slot(value: Double): Int { amounts += value; return amounts.size - 1 }
        data class Slots(val amount: Int, val rate: Int?, val effective: Int?)
        val slots = shown.map { (line, index) ->
            val hourly = line.text("payrollBasis") == "hourly"
            val rate = if (hourly) line.number("hourlyRate") else line.number("dayRate")
            Slots(slot(line.number("amount") ?: 0.0), rate?.let(::slot), effective[index]?.let(::slot))
        }

        // Totals: `timesheetTotals` as iOS `TimesheetTotalsSource.totals` (owner totals and the as-entered figures).
        val days = engine.timesheetDaysForPerson(timesheetPerson(inputs.person), start, end, timeZone) ?: return null
        val entries: List<JsonElement> = (sheet["priceWorkEntries"] as? JsonArray ?: JsonArray(emptyList())) + (sheet["expenseEntries"] as? JsonArray ?: JsonArray(emptyList()))
        val fingerprints = engine.timesheetEntryFingerprintMap(entries.mapNotNull { it as? JsonObject }) ?: return null
        val decided = managerSigned || revision > 0
        val owner = totals(figuresSheet, lines, decided, days, fingerprints) ?: return null
        val unreviewed = JsonObject(figuresSheet + ("payrollLineReviews" to JsonObject(emptyMap())))
        val submitted = totals(if (revision > 0) figuresSheet else unreviewed, lines, revision > 0, days, fingerprints) ?: return null
        val labour = owner.number("labour") ?: return null
        val extras = owner.number("extras") ?: return null
        val submittedExtras = owner.number("submittedExtras") ?: return null
        val total = owner.number("total") ?: return null
        val submittedTotal = submitted.number("total") ?: return null
        val labourSlot = slot(labour)
        val extrasSlot = slot(extras)
        val submittedExtrasSlot = slot(submittedExtras)
        val totalSlot = slot(total)
        val money = engine.formatMoneyEach(amounts, currency) ?: return null

        val shownLines = shown.mapIndexed { i, (line, index) ->
            val review = reviews[index] as? JsonObject
            val decision = review?.text("decision") ?: "approved"
            val hasRate = line.flag("hasRate") == true
            val paye = line.flag("isPayeDay") == true
            val rateSlot = slots[i].rate
            val rate = when {
                paye -> SheetLineRate.Paye
                !hasRate || rateSlot == null -> SheetLineRate.NotSet
                line.text("payrollBasis") == "hourly" -> SheetLineRate.PerHour(money[rateSlot])
                else -> SheetLineRate.PerDay(money[rateSlot])
            }
            val original = line.number("amount") ?: 0.0
            val adjusted = effective[index]
            // iOS `TimesheetAdjustedAmountText.showsAdjustment`: signed, not approved / pending, and a different amount (or declined).
            val showsAdjustment = adjusted != null && decision != "approved" && decision != "pending" &&
                (original != adjusted || decision == "declined")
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
                adjustedAmount = if (showsAdjustment) slots[i].effective?.let { money[it] } else null,
                decision = decision,
                removed = managerSigned && decision == "declined",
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
                extras = if (extras > 0 || submittedExtras > 0) money[extrasSlot] else null,
                submittedExtras = if (managerSigned && kotlin.math.abs(extras - submittedExtras) >= 0.005) money[submittedExtrasSlot] else null,
                total = money[totalSlot],
                managerSigned = managerSigned,
                includesAdjustments = managerSigned && kotlin.math.abs(total - submittedTotal) >= 0.005,
            ),
            notices = notices,
            mustSignAgain = mustSignAgain,
        )
    }

    private suspend fun totals(sheet: JsonObject, lines: List<JsonObject>, decided: Boolean, days: List<String>, fingerprints: JsonObject): JsonObject? =
        engine.timesheetTotals(JsonObject(buildMap {
            put("sheet", sheet)
            put("payrollLines", JsonArray(lines))
            put("extrasMode", JsonPrimitive(if (decided) "decided" else "raw"))
            put("timeZone", JsonPrimitive(timeZone))
            put("applyLabourReviews", JsonNull)
            put("timesheetDays", JsonArray(days.map(::JsonPrimitive)))
            if (fingerprints.isNotEmpty()) put("entryFingerprints", fingerprints)
        }))

    /** The `timesheetPayrollLines` input (web `rulebookPayrollLinesInput`): the readers' rows with their instants named as the rule reads them. */
    internal fun linesInput(inputs: OwnLabourInputs, policyState: JsonObject, start: String, end: String): JsonObject = JsonObject(buildMap {
        put("person", timesheetPerson(inputs.person))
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

        /** "8h", "5.25h": the line's hours without trailing zeros (iOS `CanonicalBusinessEngine.payLineHoursText`, display only). */
        internal fun hoursText(value: Double): String {
            val text = "%.2f".format(java.util.Locale.UK, value).trimEnd('0').trimEnd('.')
            return "${text}h"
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
