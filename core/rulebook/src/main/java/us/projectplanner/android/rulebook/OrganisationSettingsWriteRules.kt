package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// Organisation settings saves (wave 6 slice 1, parity A70–A76; RULEBOOK §4.1 company details, §4.2 currency, §4.3
// working hours, §4.5 invoicing and PAYE payday, §16 material cut-off, §20 schedule options). Each wrapper names the iOS
// wrapper it mirrors. Kotlin passes the inputs as iOS does and returns the answer; nothing is worked out here. A null
// return means the engine had no answer: the page says "Couldn't load the rules — try again". [Answered] tells a rule
// that answered "nothing" (no error, nothing to write) from no answer at all.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

/** A string or null answer: `Answered(text)` or `Answered(null)`; no answer (or another shape) is null. */
private suspend fun RulebookEngine.message(function: String, vararg values: JsonElement): Answered<String>? =
    when (val v = answer(function, *values)) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }

/** An object or null answer. */
private suspend fun RulebookEngine.optionalObject(function: String, vararg values: JsonElement): Answered<JsonObject>? =
    when (val v = answer(function, *values)) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(v)
        else -> null
    }

// MARK: - Company details (iOS CompanyDetailsEditView, FirebaseBackend.updateOrganizationCompanyDetails)

/**
 * `launchCountryOptions(storedCountryCode)`: `[{ code, title }]`, the launch countries plus a stored other one, so the
 * picker never loses the saved country. iOS: `CanonicalBusinessEngine.launchCountryOptions(storedCountryCode:)`
 * (`Rulebook+OrganisationSettings.swift`).
 */
suspend fun RulebookEngine.launchCountryOptions(storedCountryCode: String?): List<JsonObject>? =
    answer("launchCountryOptions", str(storedCountryCode)).objects()

/**
 * `bankHolidayRegionsForCountry(code)`: `[{ id, title, countryCode, … }]`, only that country's regions. iOS:
 * `CanonicalBusinessEngine.bankHolidayRegionsForCountry` (`Rulebook+BankHolidays.swift`).
 */
suspend fun RulebookEngine.bankHolidayRegionsForCountry(countryCode: String): List<JsonObject>? =
    answer("bankHolidayRegionsForCountry", JsonPrimitive(countryCode)).objects()

/** `defaultBankHolidayRegionForCountry(code)`: a region id, or null. iOS: same name (`Rulebook+BankHolidays.swift`). */
suspend fun RulebookEngine.defaultBankHolidayRegionForCountry(countryCode: String): Answered<String>? =
    message("defaultBankHolidayRegionForCountry", JsonPrimitive(countryCode))

/** `normalizeBankHolidayRegionId(id)`: the listed id, or null. iOS: same name (`Rulebook+BankHolidays.swift`). */
suspend fun RulebookEngine.normalizeBankHolidayRegionId(regionId: String?): Answered<String>? =
    message("normalizeBankHolidayRegionId", str(regionId))

/**
 * `companyDetailsRegionPrompt(previous, next)`: `{ required, choices?, defaultRegionId?, message? }` — a country change
 * asks for a region of the new country. [previous] is `{ countryCode, bankHolidayRegionId }` as saved, [next]
 * `{ countryCode }`. iOS: `CanonicalBusinessEngine.companyDetailsRegionPrompt(previousCountryCode:
 * previousBankHolidayRegionId:countryCode:)` (`Rulebook+BankHolidays.swift`).
 */
suspend fun RulebookEngine.companyDetailsRegionPrompt(previous: JsonObject, next: JsonObject): JsonObject? =
    answer("companyDetailsRegionPrompt", previous, next) as? JsonObject

/**
 * `companyDetailsValidationError(input)`: the sentence that stops a save, or null when it may be saved. [input] is the
 * `CompanyDetailsInput` iOS builds in `CanonicalBusinessEngine.companyDetailsInput` (`Rulebook+OrganisationSettings.swift`).
 */
suspend fun RulebookEngine.companyDetailsValidationError(input: JsonObject): Answered<String>? =
    message("companyDetailsValidationError", input)

/**
 * `companyDetailsWriteFields(input)`: `{ set, remove }` for a partial update of `organizations/{orgId}`. iOS:
 * `CanonicalBusinessEngine.companyDetailsWriteFields` (`Rulebook+OrganisationSettings.swift`).
 */
suspend fun RulebookEngine.companyDetailsWriteFields(input: JsonObject): JsonObject? =
    answer("companyDetailsWriteFields", input) as? JsonObject

/**
 * `companyMapCentreStays(details, stored)`: true when a save leaves the company's map where it is, with nothing looked up
 * and nothing written. [details] is the `CompanyDetailsInput` of the save, [stored] `parseCompanyDetails` of the live
 * organisation. iOS: none yet, it looks the address up on every save (`CompanyDetailsEditView.resolveMapCenter`).
 */
suspend fun RulebookEngine.companyMapCentreStays(details: JsonObject, stored: JsonObject): Boolean? =
    (answer("companyMapCentreStays", details, stored) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `companyMapCentreQuery(details)`: the address to look up for the company's map; none without an office address. iOS: `resolveMapCenter`'s `query`. */
suspend fun RulebookEngine.companyMapCentreQuery(details: JsonObject): Answered<String>? =
    message("companyMapCentreQuery", details)

/**
 * `companyMapCentre({ geocoded, countryCode })`: `{ latitude, longitude }` to store: the place found, else the capital of
 * the company's country. iOS: `CompanyDetailsEditView.resolveMapCenter`.
 */
suspend fun RulebookEngine.companyMapCentre(geocoded: JsonObject?, countryCode: String): JsonObject? =
    answer("companyMapCentre", JsonObject(mapOf("geocoded" to (geocoded ?: JsonNull), "countryCode" to JsonPrimitive(countryCode)))) as? JsonObject

/**
 * `companyMapDefaultText(countryCode)`: "Map default: Dublin, Ireland", where the map opens without an office address
 * (§4.1, 1.185.0, P837). iOS: `CountryCapitalDirectory.fallbackDescription` in its own list, the same words.
 */
suspend fun RulebookEngine.companyMapDefaultText(countryCode: String): String? =
    answer("companyMapDefaultText", JsonPrimitive(countryCode)).asText()

// MARK: - Currency (iOS OrganisationCurrencyView, FirebaseBackend.updateOrganizationCurrencyCode)

/** `CURRENCY_OPTIONS`: `[{ code, title, symbol }]` in the rulebook's order. iOS: `OrganizationCurrencyCatalog.all` (`RulebookFoundation.swift`). */
suspend fun RulebookEngine.currencyOptions(): List<JsonObject>? =
    constant("CURRENCY_OPTIONS").valueOrNull().objects()

/**
 * `organizationCurrencyWriteFields(code)`: `{ currencyCode, currency, "settings.currencyCode" }`, or null for a code the
 * rulebook does not list. iOS: `CanonicalBusinessEngine.organizationCurrencyWriteFields` (`Rulebook+OrganisationSettings.swift`).
 */
suspend fun RulebookEngine.organizationCurrencyWriteFields(code: String): Answered<JsonObject>? =
    optionalObject("organizationCurrencyWriteFields", JsonPrimitive(code))

// MARK: - Working hours & overtime (iOS OrganisationWorkingHoursView, FirebaseBackend.runPayrollPolicyTransaction)

/** `withDerivedWeekdayPaidHours(policy)`: the policy as it will be saved. iOS: same name (`Rulebook+WeekdayPaidDay.swift`). */
suspend fun RulebookEngine.withDerivedWeekdayPaidHours(policy: JsonObject): JsonObject? =
    answer("withDerivedWeekdayPaidHours", policy) as? JsonObject

/**
 * `validatePayrollTimePolicy(policy, previous)`: the sentence that stops a save, or null. [previous] is the policy the
 * page loaded, so a stored time off the 30-minute step passes until it is changed (Q42). iOS:
 * `CanonicalBusinessEngine.validateDerivedPayrollTimePolicy` calls it with [withDerivedWeekdayPaidHours] first
 * (`Rulebook+WeekdayPaidDay.swift`, `Rulebook+OrganisationSettings.swift`).
 */
suspend fun RulebookEngine.validatePayrollTimePolicy(policy: JsonObject, previous: JsonObject?): Answered<String>? =
    message("validatePayrollTimePolicy", policy, previous ?: JsonNull)

/**
 * `payrollTimePolicySaveConflict(base, live, timeZone)`: `PAYROLL_POLICY_STALE_SAVE_MESSAGE` when the working hours
 * changed since the page loaded [base], else null. iOS: `CanonicalBusinessEngine.payrollTimePolicySaveConflict`
 * (`Rulebook+PayrollPolicyState.swift`).
 */
suspend fun RulebookEngine.payrollTimePolicySaveConflict(base: JsonObject, live: JsonObject, timeZone: String): Answered<String>? =
    message("payrollTimePolicySaveConflict", base, live, JsonPrimitive(timeZone))

/**
 * `payrollTimePolicyApplyNowWriteFields({ orgDoc, policy, todayKey, timeZone })`: the working-hours fields of the
 * organisation document (history appended, revision bumped). iOS: `CanonicalBusinessEngine.payrollTimePolicyApplyNowWriteFields`
 * (`Rulebook+OrganisationSettings.swift`).
 */
suspend fun RulebookEngine.payrollTimePolicyApplyNowWriteFields(organization: JsonObject, policy: JsonObject, todayKey: String, timeZone: String): JsonObject? =
    answer("payrollTimePolicyApplyNowWriteFields", JsonObject(mapOf(
        "orgDoc" to organization,
        "policy" to policy,
        "todayKey" to JsonPrimitive(todayKey),
        "timeZone" to JsonPrimitive(timeZone),
    ))) as? JsonObject

/**
 * `payrollTimePolicyScheduleWriteFields({ orgDoc, policy, effectiveFrom, todayKey, timeZone })`: the fields, or null when
 * [effectiveFrom] (`YYYY-MM-DD`) is refused. iOS: `CanonicalBusinessEngine.payrollTimePolicyScheduleWriteFields`.
 */
suspend fun RulebookEngine.payrollTimePolicyScheduleWriteFields(
    organization: JsonObject,
    policy: JsonObject,
    effectiveFrom: String,
    todayKey: String,
    timeZone: String,
): Answered<JsonObject>? =
    optionalObject("payrollTimePolicyScheduleWriteFields", JsonObject(mapOf(
        "orgDoc" to organization,
        "policy" to policy,
        "effectiveFrom" to JsonPrimitive(effectiveFrom),
        "todayKey" to JsonPrimitive(todayKey),
        "timeZone" to JsonPrimitive(timeZone),
    )))

/** `payrollTimePolicyCancelScheduleWriteFields({ orgDoc, todayKey, timeZone })`. iOS: same name (`Rulebook+OrganisationSettings.swift`). */
suspend fun RulebookEngine.payrollTimePolicyCancelScheduleWriteFields(organization: JsonObject, todayKey: String, timeZone: String): JsonObject? =
    answer("payrollTimePolicyCancelScheduleWriteFields", JsonObject(mapOf(
        "orgDoc" to organization,
        "todayKey" to JsonPrimitive(todayKey),
        "timeZone" to JsonPrimitive(timeZone),
    ))) as? JsonObject

/** `payrollTimePolicyScheduleDateError(effectiveFrom, todayKey)`: the sentence, or null. iOS: same name. */
suspend fun RulebookEngine.payrollTimePolicyScheduleDateError(effectiveFrom: String, todayKey: String): Answered<String>? =
    message("payrollTimePolicyScheduleDateError", JsonPrimitive(effectiveFrom), JsonPrimitive(todayKey))

// MARK: - Schedule options (iOS MyScheduleGeneralOptionsView, FirebaseBackend.updateOrganizationMyScheduleOptions)

/**
 * `scheduleOptionsWriteFields(options)`: exactly the list given (trimmed, case-insensitive de-dupe), never merged with
 * the stored list. Written whole at `settings.myScheduleOptions`. iOS: `CanonicalBusinessEngine.scheduleOptionsWriteFields`.
 */
suspend fun RulebookEngine.scheduleOptionsWriteFields(options: JsonObject): JsonObject? =
    answer("scheduleOptionsWriteFields", options) as? JsonObject

// MARK: - Material cut-off (iOS OrganisationMaterialCutOffSettingsView, FirebaseBackend.updateOrganizationMaterialCutOff)

/** `parseMaterialCutOff(raw)`: `{ materialOrderCutOff, materialCutOffHour, materialCutOffMinute, …OnSaturday, …OnSunday }`. iOS: `OrgMaterialCutOff` (`AppModels.swift`). */
suspend fun RulebookEngine.parseMaterialCutOff(raw: JsonObject?): JsonObject? =
    answer("parseMaterialCutOff", raw ?: JsonNull) as? JsonObject

/** `materialCutOffToFirestore(prefs)`: the map stored at `settings.materialCutOff`. iOS: `OrgMaterialCutOff.asFirestoreDictionary`. */
suspend fun RulebookEngine.materialCutOffToFirestore(prefs: JsonObject): JsonObject? =
    answer("materialCutOffToFirestore", prefs) as? JsonObject

/** `materialCutOffClockMinutes(clock)`: the cut-off as minutes of the day. iOS: `CanonicalBusinessEngine.materialCutOffClockMinutes`. */
suspend fun RulebookEngine.materialCutOffClockMinutes(clock: JsonObject): Int? =
    (answer("materialCutOffClockMinutes", clock) as? JsonPrimitive)?.intOrNull

/** `formatMaterialCutOffClock(clock)` for each of [clocks], in order: "14:30". iOS: `refreshOptionLabels`, one by one. */
suspend fun RulebookEngine.formatMaterialCutOffClocks(clocks: List<JsonObject>): List<String>? {
    if (clocks.isEmpty()) return emptyList()
    return batchInTrips(clocks.map { RuleCall("formatMaterialCutOffClock", args(it)) }).map { it.valueOrNull().asText() ?: return null }
}

/**
 * `SETTINGS_CLOCK_OPTIONS` (P677): the times the settings pages offer for the material cut-off and the timesheet
 * reminders, as minutes of the day. Null without an answer. iOS: `materialCutOffTimeOptions` (its own list, in Swift).
 */
suspend fun RulebookEngine.settingsClockOptions(): List<Int>? =
    (constant("SETTINGS_CLOCK_OPTIONS").valueOrNull() as? JsonArray)?.map { (it as? JsonPrimitive)?.intOrNull ?: return null }

// MARK: - Annual leave defaults (iOS OrganisationAnnualLeaveDefaultsView, FirebaseBackend.updateOrganizationAnnualLeaveSettings)

/** [annualLeaveDefaultsWriteFields]' answer: the fields to save, or the sentence that refuses them. */
sealed interface LeaveDefaultsWrite {
    data class Fields(val set: JsonObject) : LeaveDefaultsWrite
    data class Refused(val message: String) : LeaveDefaultsWrite
}

/**
 * `annualLeaveDefaultsWriteFields(defaults, bankHolidayRegionId)` (1.154.0, P111 (a)): `annualLeaveDefaults` whole, with the
 * region under both its keys (a blank one leaves the stored region alone), or the reason it is refused
 * (`validateAnnualLeaveDefaults`: a leave year is 12 months). iOS: `CanonicalBusinessEngine.annualLeaveDefaultsError`,
 * then the fields in `updateOrganizationAnnualLeaveSettings`.
 */
suspend fun RulebookEngine.annualLeaveDefaultsWriteFields(defaults: JsonObject, bankHolidayRegionId: String): LeaveDefaultsWrite? {
    val write = answer("annualLeaveDefaultsWriteFields", defaults, JsonPrimitive(bankHolidayRegionId)) as? JsonObject ?: return null
    return when ((write["ok"] as? JsonPrimitive)?.booleanOrNull) {
        true -> LeaveDefaultsWrite.Fields(write["set"] as? JsonObject ?: return null)
        false -> LeaveDefaultsWrite.Refused(write["message"].asText() ?: return null)
        null -> null
    }
}

/** [annualLeaveDaysPerYearCheck]'s and [addUserLeaveDaysCheck]'s answer: the days, or the sentence that refuses them. */
sealed interface LeaveDaysCheck {
    data class Days(val days: Double) : LeaveDaysCheck
    data class Refused(val message: String) : LeaveDaysCheck
}

/**
 * `annualLeaveDaysPerYearCheck(typed)` (1.175.0, P678): the days a year typed in the company's leave defaults, asked before
 * [annualLeaveDefaultsWriteFields], which does not check them. A comma reads as a point; blank, words, 0, below 0 and over
 * `LEAVE_DAYS_PER_YEAR_MAX` are refused in the rulebook's words. A person's own days are [addUserLeaveDaysCheck], not this. iOS
 * has no wrapper yet: `OrganisationAnnualLeaveDefaultsView.save` checks "above zero" in Swift and stores 366 at most.
 */
suspend fun RulebookEngine.annualLeaveDaysPerYearCheck(typed: String): LeaveDaysCheck? {
    return readLeaveDaysCheck(answer("annualLeaveDaysPerYearCheck", JsonPrimitive(typed)))
}

internal fun readLeaveDaysCheck(answer: JsonElement?): LeaveDaysCheck? {
    val check = answer as? JsonObject ?: return null
    check["message"].asText()?.let { return LeaveDaysCheck.Refused(it) }
    return (check["days"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.let(LeaveDaysCheck::Days)
}

/** `leaveYearStartMonth(endMonth)`: the month a 12-month leave year ending in [endMonth] starts. iOS: `leaveYearStartMonth(endingIn:)`. */
suspend fun RulebookEngine.leaveYearStartMonth(endMonth: Int): Int? =
    (answer("leaveYearStartMonth", JsonPrimitive(endMonth)) as? JsonPrimitive)?.intOrNull

/** `parseMaxCarryOverDays(value)`: the cap on days carried over (half days, 0 to 365), or null for no cap. iOS: same name. */
suspend fun RulebookEngine.parseMaxCarryOverDays(value: String): Answered<Double>? =
    when (val v = answer("parseMaxCarryOverDays", JsonPrimitive(value))) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.let { Answered(it) }
    }

/** `SUGGESTED_MAX_CARRY_OVER_DAYS`: shown, never saved. iOS: `suggestedMaxCarryOverDays`. */
suspend fun RulebookEngine.suggestedMaxCarryOverDays(): Double? =
    (constant("SUGGESTED_MAX_CARRY_OVER_DAYS").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

// MARK: - Payment runs & timesheets (iOS OrganisationInvoicingSettingsView, FirebaseBackend.updateOrganizationInvoicingSettings)

/** `validateInvoicingSettings(settings)`: the sentence that stops a save, or null. iOS: `CanonicalBusinessEngine.validateInvoicingSettings`. */
suspend fun RulebookEngine.validateInvoicingSettings(settings: JsonObject): Answered<String>? =
    message("validateInvoicingSettings", settings)

/** `invoicingToFirestore(settings)`: the `invoicing` keys to write. iOS: `CanonicalBusinessEngine.invoicingToFirestore`. */
suspend fun RulebookEngine.invoicingToFirestore(settings: JsonObject): JsonObject? =
    answer("invoicingToFirestore", settings) as? JsonObject

/**
 * What `paymentRunSettingsAfterModeChange` answers (1.146.0, P116; RULEBOOK §4.5): whole settings. [draft] is what the
 * page keeps while editing (the timesheet reminders as they were, so switching back before Save loses nothing);
 * [saved] is what Save writes with `invoicingToFirestore`, the reminders rebuilt for the mode.
 */
data class PaymentRunModeSwitch(val draft: JsonObject, val saved: JsonObject)

/**
 * `paymentRunSettingsAfterModeChange(settings, nextMode)` (1.146.0, P116): the settings after the payment run mode is
 * switched to [nextMode] (`date_ranges` or `recurring_timeframe`). The payment date goes with the mode
 * (`paymentRunModeChange`): `recurring_date` with a set period, `specific_dates` with two date ranges, which get the
 * default ranges and two empty payment dates when there are not two. The mode already in use changes nothing but the
 * rebuilt reminders in [PaymentRunModeSwitch.saved]. iOS: `OrganisationInvoicingSettingsView`'s
 * `.onChange(of: draft.paymentRunMode)` with `ensureTwoDateRanges` and `parseTimesheetSubmissionList` (Swift; no wrapper
 * yet). Null: no answer.
 */
suspend fun RulebookEngine.paymentRunSettingsAfterModeChange(settings: JsonObject, nextMode: String): PaymentRunModeSwitch? {
    val o = answer("paymentRunSettingsAfterModeChange", settings, JsonPrimitive(nextMode)) as? JsonObject ?: return null
    return PaymentRunModeSwitch(o["draft"] as? JsonObject ?: return null, o["saved"] as? JsonObject ?: return null)
}

/**
 * `paymentRunHistoryAfterChange({ previous, next, existingHistory, recordedAtDayKey })`: the history to save. [previous]
 * and [next] are `{ paymentRunMode, ranges, recurringRunStartDay, recurringRunEndDay }` (iOS `paymentRunWindow()`).
 * iOS: `CanonicalBusinessEngine.paymentRunHistoryAfterChange` (`CanonicalBusinessEngine.swift`).
 */
suspend fun RulebookEngine.paymentRunHistoryAfterChange(previous: JsonObject, next: JsonObject, existingHistory: JsonArray, recordedAtDayKey: String): JsonArray? =
    answer("paymentRunHistoryAfterChange", JsonObject(mapOf(
        "previous" to previous,
        "next" to next,
        "existingHistory" to existingHistory,
        "recordedAtDayKey" to JsonPrimitive(recordedAtDayKey),
    ))) as? JsonArray

/** `LINE_MANAGER_REMINDER_DAYS_OPTIONS`: the days before payday offered (1, 2, 3). iOS: `lineManagerReminderDaysOptions` (`Rulebook+SignOffReminder.swift`). */
suspend fun RulebookEngine.lineManagerReminderDaysOptions(): List<Int>? =
    (constant("LINE_MANAGER_REMINDER_DAYS_OPTIONS").valueOrNull() as? JsonArray)?.map { (it as? JsonPrimitive)?.intOrNull ?: return null }

/** `lineManagerReminderDaysValidationError(days)`: the sentence, or null. Not wrapped on iOS (its picker offers only the options). */
suspend fun RulebookEngine.lineManagerReminderDaysValidationError(days: Int): Answered<String>? =
    message("lineManagerReminderDaysValidationError", JsonPrimitive(days))

/**
 * `lineManagerReminderWriteFields(storedInvoicing, days)`: `{ "invoicing.lineManagerReminderDaysBeforePayday" }`, or
 * `{}` when unchanged. iOS: `CanonicalBusinessEngine.lineManagerReminderWriteFields` (`Rulebook+SignOffReminder.swift`).
 */
suspend fun RulebookEngine.lineManagerReminderWriteFields(storedInvoicing: JsonObject?, days: Int): JsonObject? =
    answer("lineManagerReminderWriteFields", storedInvoicing ?: JsonNull, JsonPrimitive(days)) as? JsonObject

/** `payePayday({ invoicing })`: the PAYE payday in force last, or null when none is set. iOS: `CanonicalBusinessEngine.payePayday` (`Rulebook+PayeOvertime.swift`). */
suspend fun RulebookEngine.payePayday(source: JsonObject): Answered<Int>? =
    when (val v = answer("payePayday", source)) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.let { Answered(it) }
    }

/** `payePaydayValidationError(day)`: `PAYE_PAYDAY_INVALID_MESSAGE` or null. [day] goes in as typed. iOS: same name. */
suspend fun RulebookEngine.payePaydayValidationError(day: JsonElement): Answered<String>? =
    message("payePaydayValidationError", day)

/**
 * `payePaydayWriteFields({ invoicing }, day, todayKey)`: `{ "invoicing.payePayday", "invoicing.payePaydayHistory" }`,
 * or null when nothing changes (already this payday) or [day] is refused. iOS: `CanonicalBusinessEngine.payePaydayWriteFields`.
 */
suspend fun RulebookEngine.payePaydayWriteFields(source: JsonObject, day: Int, todayKey: String): Answered<JsonObject>? =
    optionalObject("payePaydayWriteFields", source, JsonPrimitive(day), JsonPrimitive(todayKey))

/** `timesheetSubmissionAfterPaymentDayChange(row, day)`: the row's deadline and notice moved with the payment date, unless customised. iOS: same name. */
suspend fun RulebookEngine.timesheetSubmissionAfterPaymentDayChange(row: JsonObject, paymentDay: Int): JsonObject? =
    answer("timesheetSubmissionAfterPaymentDayChange", row, JsonPrimitive(paymentDay)) as? JsonObject

/** `timesheetSubmissionAfterPaymentWeekdayChange(row, weekday)`. iOS: same name. */
suspend fun RulebookEngine.timesheetSubmissionAfterPaymentWeekdayChange(row: JsonObject, paymentWeekday: String): JsonObject? =
    answer("timesheetSubmissionAfterPaymentWeekdayChange", row, JsonPrimitive(paymentWeekday)) as? JsonObject

/**
 * `parseTimesheetSubmissionList({ paymentRunMode, paymentDates, recurringPaymentDay, timesheetSubmission })`: the deadline
 * and notice rows the draft has, one for a weekly run, one for each payment run otherwise. iOS: same name.
 */
suspend fun RulebookEngine.parseTimesheetSubmissionList(input: JsonObject): List<JsonObject>? =
    (answer("parseTimesheetSubmissionList", input) as? JsonArray)?.map { it as? JsonObject ?: return null }

/** `defaultTimesheetSubmissionFromPaymentDay(day)`: the row worked out from a payment date ("Reset"). iOS: same name. */
suspend fun RulebookEngine.defaultTimesheetSubmissionFromPaymentDay(paymentDay: Int): JsonObject? =
    answer("defaultTimesheetSubmissionFromPaymentDay", JsonPrimitive(paymentDay)) as? JsonObject

/** `defaultTimesheetSubmissionFromPaymentWeekday(weekday)`. iOS: same name. */
suspend fun RulebookEngine.defaultTimesheetSubmissionFromPaymentWeekday(paymentWeekday: String): JsonObject? =
    answer("defaultTimesheetSubmissionFromPaymentWeekday", JsonPrimitive(paymentWeekday)) as? JsonObject

/** `timesheetSubmissionNoticeCopy(input)`: what operatives will be sent, or "" while a day is missing. iOS: same name. */
suspend fun RulebookEngine.timesheetSubmissionNoticeCopy(input: JsonObject): String? =
    answer("timesheetSubmissionNoticeCopy", input).asText()

// MARK: - Warnings (iOS OrganisationWarningsSettingsView, FirebaseBackend.updateOrganizationWarningDetectionSettings)

/**
 * `warningDetectionToFirestore(settings)`: the `warningDetection` keys to write (the days clamped to 1–365; the whole
 * `weekendCoverage` map when [settings] has one). Written as `warningDetection.{key}` paths. iOS:
 * `CanonicalBusinessEngine.warningDetectionToFirestore` (`FirebaseBackend.warningDetectionFirestoreMap`).
 */
suspend fun RulebookEngine.warningDetectionToFirestore(settings: JsonObject): JsonObject? =
    answer("warningDetectionToFirestore", settings) as? JsonObject

/**
 * `parseWeekendCoverage(value, includeWeekends)`: `{ saturday, sunday }`, each `{ enabled, start, end }` with the times
 * as `HH:MM` (a window whose end is not after its start, or a time that is not one, is left out). iOS:
 * `CanonicalBusinessEngine.parseWeekendCoverage(_:includeWeekends:)` (`Rulebook+PayrollPolicyState.swift`).
 */
suspend fun RulebookEngine.parseWeekendCoverage(value: JsonObject?, includeWeekends: Boolean): JsonObject? =
    answer("parseWeekendCoverage", value ?: JsonNull, JsonPrimitive(includeWeekends)) as? JsonObject

/**
 * `resolveWeekendCoverageDay(coverage, includeWeekends, policy, weekday)`: `{ enabled, start, end }`, the hours a weekend
 * day is checked against (the saved "Hours to cover", else that day's working-hours window, else the standard day).
 * iOS: `CanonicalBusinessEngine.resolveWeekendCoverageDay` (`Rulebook+PayrollPolicyState.swift`).
 */
suspend fun RulebookEngine.resolveWeekendCoverageDay(coverage: JsonObject?, includeWeekends: Boolean, policy: JsonObject?, weekday: String): JsonObject? =
    answer("resolveWeekendCoverageDay", coverage ?: JsonNull, JsonPrimitive(includeWeekends), policy ?: JsonNull, JsonPrimitive(weekday)) as? JsonObject
