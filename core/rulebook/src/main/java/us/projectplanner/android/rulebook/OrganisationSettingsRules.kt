package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

// Organisation settings, read only (RULEBOOK §4.3 working hours, §4.4 invoicing, §4.5 PAYE payday, §5 warnings, §9 leave
// defaults, §16 material cut-off, §24 company details). iOS: `Rulebook+OrganisationSettings.swift`,
// `Rulebook+PayrollPolicyState.swift`, `Rulebook+Warnings.swift`, `Rulebook+PayeOvertime.swift`. The organisation
// document goes in as stored; Kotlin reads nothing out of it by itself.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

/** `parseCompanyDetails(orgDocument)`: name, address, country, abbreviation, logo, region. iOS: `CanonicalBusinessEngine.parseCompanyDetails`. */
suspend fun RulebookEngine.parseCompanyDetails(organization: JsonObject): JsonObject? =
    answer("parseCompanyDetails", organization) as? JsonObject

/** `normalizeDocumentAbbreviation(text)`: up to 3 letters or digits, upper case. iOS: `OrganizationDocumentAbbreviation.normalizeForTyping` (Swift). */
suspend fun RulebookEngine.normalizeDocumentAbbreviation(text: String): String? =
    answer("normalizeDocumentAbbreviation", str(text)).asText()

/** `bankHolidayCountryTitle(code)`: "United Kingdom". iOS: `CountryCapitalDirectory` / `launchCountryOptions`. */
suspend fun RulebookEngine.bankHolidayCountryTitle(countryCode: String?): String? =
    answer("bankHolidayCountryTitle", str(countryCode)).asText()

/** `bankHolidayRegionLabel(id)`: "England & Wales". iOS: `CanonicalBusinessEngine.bankHolidayRegionLabel`. */
suspend fun RulebookEngine.bankHolidayRegionLabel(regionId: String?): String? =
    answer("bankHolidayRegionLabel", str(regionId)).asText()

/**
 * `payrollTimePolicyTimeline(orgDocument, todayKey, timeZone)`: `{ current, prior, scheduled… }` with a due scheduled
 * change counted from its day. iOS: `CanonicalBusinessEngine.payrollTimePolicyTimeline` (`applyPayrollPolicyFields`).
 */
suspend fun RulebookEngine.payrollTimePolicyTimeline(organization: JsonObject, todayKey: String, timeZone: String): JsonObject? =
    answer("payrollTimePolicyTimeline", organization, JsonPrimitive(todayKey), JsonPrimitive(timeZone)) as? JsonObject

/**
 * One Working hours history row (`PayrollPolicyHistoryRow`): the start day key, the rulebook's dates and day lines, and
 * its two badges. iOS: `RulebookPayrollPolicyHistoryRow` (`Rulebook+WeeklyReport.swift`).
 */
data class PayrollPolicyHistoryRow(
    val effectiveFrom: String,
    val dates: String,
    val weekday: String,
    val overtime: String,
    val saturday: String,
    val sunday: String,
    val inEffectToday: Boolean,
    val scheduled: Boolean,
) {
    /** iOS `id`: a start day can carry a row and its scheduled row. */
    val id: String get() = "$effectiveFrom|$scheduled"
}

/**
 * The script's `payrollPolicyHistoryRows` answer read as iOS reads it: a field that is not text is "", a badge that is
 * not `true` is off. Null when the answer is not a list of objects (no answer; iOS shows no card then).
 */
internal fun payrollPolicyHistoryRowsOf(answer: JsonElement?): List<PayrollPolicyHistoryRow>? =
    answer.objects()?.map { row ->
        fun text(name: String) = row[name].asText().orEmpty()
        fun flag(name: String) = (row[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content == "true"
        PayrollPolicyHistoryRow(
            effectiveFrom = text("effectiveFrom"),
            dates = text("dates"),
            weekday = text("weekday"),
            overtime = text("overtime"),
            saturday = text("saturday"),
            sunday = text("sunday"),
            inEffectToday = flag("inEffectToday"),
            scheduled = flag("scheduled"),
        )
    }

/**
 * RULEBOOK §4.3 `payrollPolicyHistoryRows({ state, todayKey })`: the read-only Working hours history, newest first.
 * [state] is the organisation's policy state (`payrollTimePolicyTimeline(orgDocument, todayKey, timeZone)`), [todayKey]
 * the organisation-zone day. iOS: `CanonicalBusinessEngine.payrollPolicyHistoryRows(state:todayKey:)`, given
 * `openOrganizationPayrollPolicyState` and `OrganizationRulebookContext.dayKey(Date())`. Null when the script did not
 * answer (iOS: empty).
 */
suspend fun RulebookEngine.payrollPolicyHistoryRows(state: JsonObject, todayKey: String): List<PayrollPolicyHistoryRow>? =
    payrollPolicyHistoryRowsOf(answer("payrollPolicyHistoryRows", JsonObject(mapOf("state" to state, "todayKey" to JsonPrimitive(todayKey)))))

/** `weekdayPaidHours(policy)`. iOS: `CanonicalBusinessEngine.weekdayPaidHours`. */
suspend fun RulebookEngine.weekdayPaidHours(policy: JsonObject): Double? =
    (answer("weekdayPaidHours", policy) as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()

/** `weekdayPaidDayPreview(policy)`: `{ start, end, paidHours, line }`. iOS: `CanonicalBusinessEngine.weekdayPaidDayPreview`. */
suspend fun RulebookEngine.weekdayPaidDayPreview(policy: JsonObject): JsonObject? =
    answer("weekdayPaidDayPreview", policy) as? JsonObject

/** `weekdayDayRateNote(policy)`. iOS: `CanonicalBusinessEngine.weekdayDayRateNote`. */
suspend fun RulebookEngine.weekdayDayRateNote(policy: JsonObject): String? =
    answer("weekdayDayRateNote", policy).asText()

/** `weekendDayPreview(policy, "saturday" | "sunday", timeZone)`: `{ summary, rows }`. iOS: `CanonicalBusinessEngine.weekendDayPreview`. */
suspend fun RulebookEngine.weekendDayPreview(policy: JsonObject, weekday: String, timeZone: String): JsonObject? =
    answer("weekendDayPreview", policy, JsonPrimitive(weekday), JsonPrimitive(timeZone)) as? JsonObject

/** `weekendLunchBreakCopy(policy, weekday)`: `{ title, detail }`. iOS: `CanonicalBusinessEngine.weekendLunchBreakCopy`. */
suspend fun RulebookEngine.weekendLunchBreakCopy(policy: JsonObject, weekday: String): JsonObject? =
    answer("weekendLunchBreakCopy", policy, JsonPrimitive(weekday)) as? JsonObject

/**
 * The warning settings map of an organisation document, for [parseWarningDetection]:
 * `resolveWarningDetectionRaw(warningDetection, settings.warningDetection)` (rulebook 1.157.0, P26). The rulebook is
 * asked only when the older place has a map; without one there is nothing to choose between. Null: no answer.
 * iOS: `FirebaseBackend.resolveWarningDetectionRaw` (Swift).
 */
suspend fun RulebookEngine.storedWarningDetection(organization: JsonObject): Answered<JsonObject>? {
    val top = organization["warningDetection"] as? JsonObject
    val nested = (organization["settings"] as? JsonObject)?.get("warningDetection") as? JsonObject ?: return Answered(top)
    return (answer("resolveWarningDetectionRaw", top ?: JsonNull, nested) as? JsonObject)?.let { Answered(it) }
}

/** `parseWarningDetection` of [storedWarningDetection]: the company's warning settings. Null: no answer. */
suspend fun RulebookEngine.organizationWarningDetection(organization: JsonObject): JsonObject? =
    parseWarningDetection((storedWarningDetection(organization) ?: return null).value)

/** `parseWarningDetection(raw)`. iOS: `OrgWarningDetectionSettings(firestoreRaw:)` through `parseWarningDetection`. */
suspend fun RulebookEngine.parseWarningDetection(raw: JsonObject?): JsonObject? =
    answer("parseWarningDetection", raw ?: JsonNull) as? JsonObject

/** `resolveMaterialCutOffClock({ organizationSettings })`. iOS: `OrgMaterialCutOff.resolve`. */
suspend fun RulebookEngine.resolveMaterialCutOffClock(organizationSettings: JsonObject?): JsonObject? =
    answer("resolveMaterialCutOffClock", JsonObject(mapOf("organizationSettings" to (organizationSettings ?: JsonNull)))) as? JsonObject

/** `formatMaterialCutOffClock(clock)`: "14:30". iOS: `CanonicalBusinessEngine.formatMaterialCutOffClock`. */
suspend fun RulebookEngine.formatMaterialCutOffClock(clock: JsonObject): String? =
    answer("formatMaterialCutOffClock", clock).asText()

/** `parseInvoicing(raw)`. iOS: `organizationInvoicingFromFirestore`. */
suspend fun RulebookEngine.parseInvoicing(raw: JsonObject?): JsonObject? =
    answer("parseInvoicing", raw ?: JsonNull) as? JsonObject

/**
 * `activePaymentRunSummary(invoicing, now, timeZone)`: `{ notConfigured, start, end, payDate, label }`. Now is the moment as
 * ISO-8601 UTC, as iOS passes it (`CanonicalBusinessEngine.activePaymentRunSummary`, `isoString(from: now)`; known issue #113).
 */
suspend fun RulebookEngine.activePaymentRunSummary(invoicing: JsonObject?, nowIso: String, timeZone: String): JsonObject? =
    answer("activePaymentRunSummary", invoicing ?: JsonNull, JsonPrimitive(nowIso), JsonPrimitive(timeZone)) as? JsonObject

/** `paymentRunLabel({ startDayKey, endDayKey }, payDate)`: "Mon 9 Feb – Sun 15 Feb · paid Fri 20 Feb", as [activePaymentRunSummary]'s label. */
suspend fun RulebookEngine.paymentRunLabel(startDayKey: String, endDayKey: String, payDate: String?): String? {
    val period = JsonObject(mapOf("startDayKey" to JsonPrimitive(startDayKey), "endDayKey" to JsonPrimitive(endDayKey)))
    return (answer("paymentRunLabel", period, payDate?.let(::JsonPrimitive) ?: JsonNull) as? JsonPrimitive)?.takeIf { it.isString }?.content
}

/** One payment run as the Weekly report lists it: "Period 1", "1st – 15th of each month". */
data class PaymentRunRow(val label: String, val text: String)

/**
 * `paymentRunScheduleRows(settings)`: a row for each payment run that has its days, or one for a weekly run. An empty list
 * is an answer (no days set yet); null is none. iOS still does this in Swift (`InvoicingPeriodResolver.scheduleRows`).
 */
suspend fun RulebookEngine.paymentRunScheduleRows(settings: JsonObject): List<PaymentRunRow>? =
    answer("paymentRunScheduleRows", settings).objects()?.map { PaymentRunRow(it["label"].asText() ?: return null, it["text"].asText() ?: return null) }

/**
 * `paymentRunGlanceLines(settings)`: "Run 1: work from the 1st–15th, paid on the 20th" for each run, or a weekly run's two
 * lines. iOS still does this in Swift (`glanceLines`).
 */
suspend fun RulebookEngine.paymentRunGlanceLines(settings: JsonObject): List<String>? =
    (answer("paymentRunGlanceLines", settings) as? JsonArray)?.map { it.asText() ?: return null }

/** One day of the month under the two payment runs: [state] is one of [PAYMENT_RUN_DAY_STATES], as the rulebook writes it. */
data class PaymentRunDay(val day: Int, val state: String)

const val PAYMENT_RUN_DAY_ONE = "one"
const val PAYMENT_RUN_DAY_TWO = "two"
const val PAYMENT_RUN_DAY_BOTH = "both"
const val PAYMENT_RUN_DAY_NONE = "none"
private val PAYMENT_RUN_DAY_STATES = setOf(PAYMENT_RUN_DAY_ONE, PAYMENT_RUN_DAY_TWO, PAYMENT_RUN_DAY_BOTH, PAYMENT_RUN_DAY_NONE)

/** The month strip: each day's run, the words under them ("✓ Every day covered once") and whether every day is in just one run. */
data class PaymentRunCoverage(val days: List<PaymentRunDay>, val text: String, val complete: Boolean)

/**
 * `paymentRunMonthCoverage(settings)` (1.178.0, P788): the days 1–31 under the two date ranges as they are being chosen.
 * Answered(null) for weekly runs, which have no strip. iOS still does this in Swift (`PaymentRunMonthCoverage`).
 */
suspend fun RulebookEngine.paymentRunMonthCoverage(settings: JsonObject): Answered<PaymentRunCoverage>? {
    val given = answer("paymentRunMonthCoverage", settings) ?: return null
    if (given == JsonNull) return Answered(null)
    val strip = given as? JsonObject ?: return null
    val days = strip["days"].objects()?.map { row ->
        PaymentRunDay(
            day = (row["day"] as? JsonPrimitive)?.intOrNull ?: return null,
            state = row["state"].asText()?.takeIf { it in PAYMENT_RUN_DAY_STATES } ?: return null,
        )
    } ?: return null
    return Answered(PaymentRunCoverage(days, strip.text("text") ?: return null, strip.flag("complete") ?: return null))
}

/** `monthDayOrdinal(day)`: "15th". iOS: `CanonicalBusinessEngine.monthDayOrdinal`. */
suspend fun RulebookEngine.monthDayOrdinal(day: JsonElement): String? =
    answer("monthDayOrdinal", day).asText()

/** `monthDayOrdinal(day)` for each of [days], in order: "1st", "2nd"… iOS: `ordinalDay`, one by one. */
suspend fun RulebookEngine.monthDayOrdinals(days: List<Int>): List<String>? {
    if (days.isEmpty()) return emptyList()
    return batchInTrips(days.map { RuleCall("monthDayOrdinal", args(JsonPrimitive(it))) }).map { it.valueOrNull().asText() ?: return null }
}

/** `capitalizeTimesheetWeekday(day)`: "Monday". iOS: `CanonicalBusinessEngine.capitalizeTimesheetWeekday`. */
suspend fun RulebookEngine.capitalizeTimesheetWeekday(day: String): String? =
    answer("capitalizeTimesheetWeekday", JsonPrimitive(day)).asText()

/** `lineManagerReminderSummary(days)`. iOS: `CanonicalBusinessEngine.lineManagerReminderSummary`. */
suspend fun RulebookEngine.lineManagerReminderSummary(days: JsonElement?): String? =
    answer("lineManagerReminderSummary", days ?: JsonNull).asText()

/** The words of the line manager sign-off reminder's card (RULEBOOK §4.5, 1.78.0). */
data class LineManagerReminderWords(val label: String, val daysLabel: String, val help: String, val adminNote: String)

/**
 * `LINE_MANAGER_REMINDER_LABEL`, `…_DAYS_LABEL`, `…_HELP` and `…_ADMIN_NOTE`; null without all four. iOS:
 * `CanonicalBusinessEngine.lineManagerReminderLabel`, `…DaysLabel`, `…Help`, `…AdminNote`.
 */
suspend fun RulebookEngine.lineManagerReminderWords(): LineManagerReminderWords? = LineManagerReminderWords(
    label = textConstant("LINE_MANAGER_REMINDER_LABEL") ?: return null,
    daysLabel = textConstant("LINE_MANAGER_REMINDER_DAYS_LABEL") ?: return null,
    help = textConstant("LINE_MANAGER_REMINDER_HELP") ?: return null,
    adminNote = textConstant("LINE_MANAGER_REMINDER_ADMIN_NOTE") ?: return null,
)

/** `payePayrunPeriod(orgDocument, dayKey)`: today's PAYE payrun `{ start, end, payDate }`, or null when no payday is set. */
suspend fun RulebookEngine.payePayrunPeriod(organization: JsonObject, dayKey: String): Answered<JsonObject>? =
    when (val v = answer("payePayrunPeriod", organization, JsonPrimitive(dayKey))) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonObject)?.let { Answered(it) }
    }

/** `payePayrunLabel(payrun)`: "PAYE payrun: 29 Nov – 28 Dec · paid 28 Dec". iOS: `CanonicalBusinessEngine.payePayrunLabel`. */
suspend fun RulebookEngine.payePayrunLabel(payrun: JsonObject): String? =
    answer("payePayrunLabel", payrun).asText()

/** `PAYE_PAYDAY_HELP`. */
suspend fun RulebookEngine.payePaydayHelp(): String? =
    constant("PAYE_PAYDAY_HELP").valueOrNull().asText()

/** `PAYE_PAYDAY_CONTROL_LABEL`: "Set PAYE payday". iOS: `CanonicalBusinessEngine.overtimeText("PAYE_PAYDAY_CONTROL_LABEL")`. */
suspend fun RulebookEngine.payePaydayControlLabel(): String? = textConstant("PAYE_PAYDAY_CONTROL_LABEL")

/** The days a PAYE payday may be: `PAYE_PAYDAY_MIN` to `PAYE_PAYDAY_MAX`. iOS writes 1 to 31 on the page. */
suspend fun RulebookEngine.payePaydayDays(): List<Int>? {
    fun RuleAnswer.day(): Int? = (valueOrNull() as? JsonPrimitive)?.intOrNull
    val first = constant("PAYE_PAYDAY_MIN").day() ?: return null
    val last = constant("PAYE_PAYDAY_MAX").day() ?: return null
    return (first..last).toList()
}

/** A PAYE payday that is saved and not in force yet: the day of the month, and the first day it counts from. */
data class PaydayChange(val day: Int, val fromDayKey: String)

/**
 * `payePaydayPendingChange(orgDocument, todayKey)` (1.178.0, P788): the change that has not started yet, the last one when
 * several wait; Answered(null) when none does. iOS reads it out of `payePaydayHistory` on the page.
 */
suspend fun RulebookEngine.payePaydayPendingChange(organization: JsonObject, todayKey: String): Answered<PaydayChange>? {
    val given = answer("payePaydayPendingChange", organization, JsonPrimitive(todayKey)) ?: return null
    if (given == JsonNull) return Answered(null)
    val change = given as? JsonObject ?: return null
    return Answered(PaydayChange((change["day"] as? JsonPrimitive)?.intOrNull ?: return null, change.text("effectiveFromDayKey") ?: return null))
}

/**
 * `payePaydayShortMonthNote(day)` (1.178.0, P788) for each of [days]: the line under a payday that not every month has, by
 * day; a day that every month has is not in the map. iOS writes the line on the page.
 */
suspend fun RulebookEngine.payePaydayShortMonthNotes(days: List<Int>): Map<Int, String>? {
    if (days.isEmpty()) return emptyMap()
    val answers = batchInTrips(days.map { RuleCall("payePaydayShortMonthNote", args(JsonPrimitive(it))) })
    val notes = mutableMapOf<Int, String>()
    days.zip(answers) { day, answer ->
        val note = answer.valueOrNull() ?: return null
        if (note != JsonNull) notes[day] = note.asText() ?: return null
    }
    return notes
}

/** `enabledScheduleLocations(options)`: `[{ id, title, locationType }]`. iOS: `CanonicalBusinessEngine.enabledScheduleLocations`. */
suspend fun RulebookEngine.enabledScheduleLocations(options: JsonObject?): List<JsonObject>? =
    answer("enabledScheduleLocations", options ?: JsonNull).objects()
